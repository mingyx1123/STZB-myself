package com.local.stzb.sync

import android.content.Context
import android.util.Log
import com.example.myapplication.LocalStzbRepository
import com.example.myapplication.UploadPacket
import com.local.stzb.StzbApplication
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.util.concurrent.TimeUnit

/**
 * Hands captured battle bodies to the server.
 *
 * The phone deliberately does not upload parsed rows: `/v1/ingest` re-runs the field mapping, so a
 * parser fix can be applied by reprocessing the fact layer instead of trusting whatever the phone
 * believed at the time. A batch is deleted locally only after the server answers 200, which makes the
 * queue self-healing after a network failure.
 */
/**
 * Battle-report dedup (idea from stzb-warroom `upload.py:154-185`): remember each report by
 * `battle_id` + a digest of its content and only send a report that is new or has changed.
 * Process-scoped on purpose: after a restart everything is sent once more and the server's upsert
 * (keyed by `battle_id`) absorbs duplicates — losing a report to an in-memory "already sent" mark
 * would be far worse than one extra upload.
 */
internal class ReportSeen(private val limit: Int = 5000) {
    private val digests = linkedMapOf<Long, String>()

    /** `(payload to send or null when every report in it was already sent, records to commit)`. */
    @Synchronized
    fun prepare(msgId: Int, payload: Any): Pair<Any?, List<Pair<Long, String>>> {
        val records = ArrayList<Pair<Long, String>>()
        val out = when (msgId) {
            10 -> filterTen(payload, records)
            92 -> filter92(payload, records)
            else -> payload
        }
        return out to records
    }

    /** Call only after the batch was accepted by the server. */
    @Synchronized
    fun commit(records: List<Pair<Long, String>>) {
        for ((battleId, digest) in records) {
            digests.remove(battleId)
            digests[battleId] = digest
        }
        while (digests.size > limit) digests.remove(digests.keys.first())
    }

    @Synchronized
    fun reset() = digests.clear()

    private fun isNew(battle: JSONObject, records: MutableList<Pair<Long, String>>): Boolean {
        val id = battle.optLong("battle_id", 0L)
        if (id <= 0L) return true
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(battle.toString().toByteArray())
            .joinToString("") { "%02x".format(it) }
        if (digests[id] == digest) return false
        records += id to digest
        return true
    }

    /** 10 = `[code, [battle, ...]]` (or `[code, battle]`). Null when everything was already sent. */
    private fun filterTen(payload: Any, records: MutableList<Pair<Long, String>>): Any? {
        if (payload !is JSONArray) return payload
        val body = payload.opt(1)
        if (body is JSONArray) {
            val kept = JSONArray()
            var anyBattle = false
            for (i in 0 until body.length()) {
                val item = body.opt(i)
                if (item is JSONObject && item.has("battle_id")) {
                    anyBattle = true
                    if (isNew(item, records)) kept.put(item)
                } else {
                    kept.put(item)
                }
            }
            if (!anyBattle) return payload
            if (kept.length() == 0) return null
            val copy = JSONArray()
            for (i in 0 until payload.length()) copy.put(if (i == 1) kept else payload.opt(i))
            return copy
        }
        if (body is JSONObject && body.has("battle_id")) return if (isNew(body, records)) payload else null
        return payload
    }

    /** 92 = `[[battle, armyId, joinId, subCount, tag], ...]`. Null when everything was already sent. */
    private fun filter92(payload: Any, records: MutableList<Pair<Long, String>>): Any? {
        if (payload !is JSONArray) return payload
        val kept = JSONArray()
        var anyBattle = false
        for (i in 0 until payload.length()) {
            val tuple = payload.opt(i)
            val battle = (tuple as? JSONArray)?.optJSONObject(0)
            if (battle != null && battle.has("battle_id")) {
                anyBattle = true
                if (isNew(battle, records)) kept.put(tuple)
            } else {
                kept.put(tuple)
            }
        }
        if (!anyBattle) return payload
        return if (kept.length() == 0) null else kept
    }
}

object BattleUploader {
    private val seen = ReportSeen()

    private const val TAG = "StzbUploader"
    private const val BATCH_SIZE = 60
    private const val MAX_BATCHES_PER_PASS = 20

    /**
     * Wakes the uploader as soon as a battle body has been captured.
     *
     * The loop used to sleep a flat five minutes, so a battle fought just before the app was closed could
     * never be uploaded — and battle reports are the only thing that fills the gaps the purchased lineup
     * library leaves.
     */
    private val wakeUp = java.util.concurrent.LinkedBlockingQueue<Unit>()

    fun request() {
        wakeUp.offer(Unit)
    }

    /**
     * Block until a battle arrives or the periodic tick expires. Returns true when a battle triggered this
     * one, so the caller can let a burst accumulate before uploading.
     */
    fun awaitTrigger(timeoutMs: Long): Boolean =
        wakeUp.poll(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS) != null

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .callTimeout(90, TimeUnit.SECONDS)
            .build()
    }

    data class Result(
        val uploaded: Int = 0,
        val batches: Int = 0,
        val season: String = "",
        /** Packets dropped because their body could not be decoded as JSON. */
        val skipped: Int = 0,
        val error: String? = null,
    ) {
        fun summary(): String = when {
            error != null -> "失败（$error），本地保留待重试"
            uploaded == 0 && skipped == 0 -> "无待上传"
            else -> buildString {
                append("$uploaded 条 / $batches 批")
                if (skipped > 0) append("，丢弃 $skipped 条无法解析的包")
                append("，赛季=${season.ifBlank { "未标注" }}")
            }
        }
    }

    fun pendingCount(): Int = runCatching { LocalStzbRepository.countUploadablePackets() }.getOrDefault(0)

    /**
     * Flush the account this device signed in as; the server aggregates one sighting per change.
     *
     * The name comes from the world-scene entry whose key matched our own `Tb_user_*` id — never from a
     * clicked cell, which says who owns that cell, not who is playing.
     */
    fun uploadAccounts(context: Context): Int {
        val application = context.applicationContext as? StzbApplication ?: return 0
        val token = application.deviceTokenOrEmpty()
        val pending = AccountSightings.peek()
        if (token.isEmpty() || pending.isEmpty()) return 0
        val items = JSONArray()
        for ((name, count) in pending) {
            val item = JSONObject().put("name", name).put("count", count)
            if (SelfAccount.name == name && SelfAccount.userId > 0L) {
                item.put("uid", SelfAccount.userId)
            }
            items.put(item)
        }
        val request = Request.Builder()
            .url(StzbApplication.SERVER_BASE_URL + "/v1/device/accounts")
            .header("Authorization", "Bearer $token")
            .post(JSONObject().put("items", items).toString().toRequestBody(JSON))
            .build()
        val ok = runCatching {
            client.newCall(request).execute().use { response -> response.isSuccessful }
        }.getOrDefault(false)
        if (ok) AccountSightings.clearSent(pending)
        return if (ok) pending.size else 0
    }

    fun uploadPending(context: Context): Result {
        val application = context.applicationContext as? StzbApplication
            ?: return Result(error = "应用上下文不可用")
        val token = application.deviceTokenOrEmpty()
        if (token.isEmpty()) return Result(error = "无设备令牌")
        val season = application.seasonLabel()

        var uploaded = 0
        var batches = 0
        var skipped = 0
        while (batches < MAX_BATCHES_PER_PASS) {
            val batch = runCatching { LocalStzbRepository.loadUploadablePackets(BATCH_SIZE) }
                .getOrElse { return Result(uploaded, batches, season, skipped, "读取本地包失败：${it.message}") }
            if (batch.isEmpty()) return Result(uploaded, batches, season, skipped)

            val records = ArrayList<Pair<Long, String>>()
            val (items, ids) = buildItems(batch, seen, records)
            if (items.length() == 0) {
                // Nothing in this batch could be decoded locally. Dropping it keeps the queue moving, but
                // the loss is now counted and reported instead of happening silently.
                skipped += ids.size
                LocalStzbRepository.deletePackets(ids)
                continue
            }
            val failure = post(token, season, items)
            if (failure != null) return Result(uploaded, batches, season, skipped, failure)
            seen.commit(records)
            skipped += ids.size - items.length()
            LocalStzbRepository.deletePackets(ids)
            uploaded += items.length()
            batches += 1
        }
        return Result(uploaded, batches, season, skipped)
    }

    /** Exposed for tests: which packets make it into a request, and which ids the queue may drop. */
    internal fun buildItems(
        batch: List<UploadPacket>,
        seen: ReportSeen? = null,
        records: MutableList<Pair<Long, String>>? = null,
    ): Pair<JSONArray, List<Long>> {
        val items = JSONArray()
        val ids = ArrayList<Long>(batch.size)
        for (packet in batch) {
            ids += packet.id
            val msgId = packet.msgId.toIntOrNull() ?: continue
            if (msgId != 10 && msgId != 92) continue
            val payload = runCatching { JSONTokener(packet.decodedText).nextValue() }.getOrNull()
            // No per-packet Log.w here: the count travels back in Result.skipped and shows up in the
            // uploaded diagnostic, which is where this is actually readable.
            if (payload !is JSONArray && payload !is JSONObject) continue
            var toSend: Any = payload
            if (seen != null && records != null) {
                val (filtered, pending) = seen.prepare(msgId, payload)
                if (filtered == null) continue        // every report in this packet was already sent
                toSend = filtered
                records += pending
            }
            items.put(
                JSONObject()
                    .put("msg_id", msgId)
                    .put("payload", toSend)
                    .put("source", "android"),
            )
        }
        return items to ids
    }

    /** Returns null on success, or a short error string. */
    private fun post(token: String, season: String, items: JSONArray): String? {
        val body = JSONObject()
            .put("season", season)
            .put("items", items)
            .toString()
        val request = Request.Builder()
            .url(StzbApplication.SERVER_BASE_URL + "/v1/ingest")
            .header("Authorization", "Bearer $token")
            .post(body.toRequestBody(JSON))
            .build()
        return runCatching {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return "HTTP ${response.code}"
                }
                val text = response.body?.string().orEmpty()
                val payload = runCatching { JSONObject(text) }.getOrNull()
                if (payload?.optBoolean("ok") == false) {
                    return payload.optJSONObject("error")?.optString("message") ?: "服务端拒绝"
                }
                Log.i(TAG, "batch accepted: ${payload?.optInt("inserted")} new, ${payload?.optInt("duplicate")} dup")
                null
            }
        }.getOrElse { "网络错误：${it.message}" }
    }

    private val JSON = "application/json; charset=utf-8".toMediaType()
}
