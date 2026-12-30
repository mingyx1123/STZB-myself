package com.local.stzb.sync

import java.io.File
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * Talks to our own server: the invite gate for identity, then the whole team snapshot.
 *
 * Two deliberate choices:
 *  - the snapshot is pulled whole (~190 KB for 379 players); a few pulls a day is cheaper than
 *    maintaining an incremental protocol, and the phone only ever keeps the newest copy;
 *  - the ETag is kept and replayed as If-None-Match, so an unchanged snapshot costs a 304 with
 *    an empty body — measured as the difference between 190 KB and 0 bytes per refresh.
 *
 * The device token is persisted plaintext in SharedPreferences for now; move it to the Android
 * Keystore (the app already depends on it for its own login) when the auth flow is finalised.
 */
class SnapshotClient(
    private val baseUrl: HttpUrl,
    private val token: String,
    private val cacheDir: File,
    private val httpClient: OkHttpClient = defaultHttpClient(),
) {
    private val snapshotFile get() = File(cacheDir, "snapshot.json")
    private val etagFile get() = File(cacheDir, "snapshot.etag")

    data class Result(
        val updated: Boolean,
        val generatedAt: Long,
        val players: Map<String, SnapshotPlayer>,
    )

    /** The copy already on disk, or null before the first successful pull. */
    fun loadLocal(): Pair<Long, Map<String, SnapshotPlayer>>? = runCatching {
        SnapshotParser.parse(snapshotFile.readText())
    }.getOrNull()

    /** Apply the on-disk copy to the cache without touching the network (offline start). */
    fun primeFromDisk(): Boolean {
        val local = loadLocal() ?: return false
        SnapshotCache.replace(local.first, local.second)
        return true
    }

    /** Who this token is, and which season it is pinned to. */
    data class Session(
        /** How it authenticated: "device" or "static". */
        val kind: String,
        /** What it may do: "admin" or "user". Only admins may set their own season. */
        val role: String,
        val deviceId: String,
        val label: String,
        val season: String,
        /** Every season this device may read (one per pass). */
        val seasons: List<String>,
        val inviteSeason: String,
        /** 本同盟 attached to this season's pass; empty when the administrator has not set one. */
        val unionName: String = "",
        /** 本同盟 per season, so switching seasons locally needs no second request. */
        val unions: Map<String, String> = emptyMap(),
    )

    fun session(): Session {
        // The model string lets the server keep "which box is this" apart from the nickname an
        // administrator types, so clearing the nickname falls back to something recognisable.
        val url = baseUrl.newBuilder()
            .addPathSegments("v1/session")
            .addQueryParameter("model", android.os.Build.MODEL.orEmpty())
            .build()
        val request = Request.Builder().url(url).header("Authorization", "Bearer $token").build()
        httpClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException(errorMessage(body) ?: "HTTP ${response.code}")
            }
            val json = JSONObject(body)
            return Session(
                kind = json.optString("kind"),
                role = json.optString("role", "user"),
                deviceId = json.optString("deviceId"),
                label = json.optString("label"),
                season = json.optString("season"),
                seasons = json.optJSONArray("seasons")?.let { array ->
                    (0 until array.length()).mapNotNull { index ->
                        array.optString(index).takeIf { it.isNotBlank() }
                    }
                }.orEmpty(),
                inviteSeason = json.optString("inviteSeason"),
                unionName = json.optString("unionName"),
                unions = json.optJSONObject("unions")?.let { obj ->
                    obj.keys().asSequence().associateWith { obj.optString(it) }
                        .filterValues { it.isNotBlank() }
                }.orEmpty(),
            )
        }
    }

    /** Bind this device to a season; the server allows it once for unlabelled devices. */
    fun pinSeason(season: String): String {
        val url = baseUrl.newBuilder().addPathSegments("v1/session/season").build()
        val payload = JSONObject().put("season", season).toString()
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .post(payload.toRequestBody(JSON_MEDIA_TYPE))
            .build()
        httpClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            val json = runCatching { JSONObject(body) }.getOrNull()
            if (!response.isSuccessful || json?.optBoolean("ok") != true) {
                throw IllegalStateException(
                    json?.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                        ?: "HTTP ${response.code}",
                )
            }
            return json.optString("season").ifBlank { season }
        }
    }

    fun refresh(season: String = ""): Result {
        cacheDir.mkdirs()
        val url = baseUrl.newBuilder()
            .addPathSegments("v1/mobile/snapshot")
            .apply { if (season.isNotEmpty()) addQueryParameter("season", season) }
            .build()
        val builder = Request.Builder().url(url).header("Authorization", "Bearer $token")
        val etag = runCatching { etagFile.readText().trim() }.getOrNull()
        if (!etag.isNullOrEmpty()) builder.header("If-None-Match", etag)

        httpClient.newCall(builder.build()).execute().use { response ->
            if (response.code == 304) {
                val local = loadLocal() ?: throw IllegalStateException("304 但本地没有缓存")
                SnapshotCache.replace(local.first, local.second)
                return Result(false, local.first, local.second)
            }
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException(errorMessage(body) ?: "HTTP ${response.code}")
            }
            val parsed = SnapshotParser.parse(body)
            snapshotFile.writeText(body)
            response.header("ETag")?.let { etagFile.writeText(it) }
            SnapshotCache.replace(parsed.first, parsed.second)
            return Result(true, parsed.first, parsed.second)
        }
    }

    companion object {
        private fun errorMessage(body: String): String? = runCatching {
            JSONObject(body).optJSONObject("error")?.optString("message")
                ?.takeIf { it.isNotBlank() }
        }.getOrNull()

        private fun defaultHttpClient() = OkHttpClient.Builder()
            .callTimeout(60, TimeUnit.SECONDS)   // the snapshot is ~190 KB on a phone network
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build()

        /**
         * What the gate hands back: identity, the season of the pass just used, and every season this
         * device may read afterwards (a device can hold several passes).
         */
        data class EnrollResult(
            val deviceId: String,
            val token: String,
            val season: String,
            val seasons: List<String>,
        )

        /** Trade an invite code for a device token. Call once per device. */
        fun enroll(
            baseUrl: HttpUrl,
            code: String,
            deviceName: String,
            token: String? = null,
            deviceId: String? = null,
            httpClient: OkHttpClient = defaultHttpClient(),
        ): EnrollResult {
            val payload = JSONObject().put("code", code).put("deviceName", deviceName)
                .apply { if (!token.isNullOrBlank()) put("token", token) }
                .apply { if (!deviceId.isNullOrBlank()) put("deviceId", deviceId) }
                .toString()
            val request = Request.Builder()
                .url(baseUrl.newBuilder().addPathSegments("v1/gate/enroll").build())
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()
            httpClient.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                val json = runCatching { JSONObject(body) }.getOrNull()
                    ?: throw IllegalStateException("通行证接口返回异常（HTTP ${response.code}）")
                if (!json.optBoolean("ok")) {
                    throw IllegalStateException(
                        json.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                            ?: "通行证无效",
                    )
                }
                return EnrollResult(
                    deviceId = json.getString("deviceId"),
                    token = json.getString("token"),
                    season = json.optString("season"),
                    seasons = json.optJSONArray("seasons")?.let { array ->
                        (0 until array.length()).mapNotNull { index ->
                            array.optString(index).takeIf { it.isNotBlank() }
                        }
                    }.orEmpty(),
                )
            }
        }

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
