package com.local.stzb

import android.app.Application
import android.content.Context
import android.util.Log
import com.example.myapplication.BuildConfig
import com.example.myapplication.HeroNameResolver
import com.example.myapplication.LocalBattleSimulator
import com.example.myapplication.LocalStzbCaptureWriter
import com.example.myapplication.LocalStzbRepository
import com.example.myapplication.SkillNameResolver
import com.local.stzb.auth.AndroidAuthSessionStore
import com.local.stzb.auth.AuthAccessGuard
import com.local.stzb.auth.AuthRepository
import com.local.stzb.auth.AuthSessionStore
import com.local.stzb.auth.AuthStartupCoordinator
import com.local.stzb.auth.AuthTransport
import com.local.stzb.auth.AuthViewModel
import com.local.stzb.data.battlefield.AndroidLegacyBattlefieldSource
import com.local.stzb.data.battlefield.LegacyBattlefieldRepository
import com.local.stzb.domain.battlefield.BattlefieldRepository
import com.local.stzb.data.battles.LegacyBattleRepository
import com.local.stzb.domain.battles.BattleRepository
import com.local.stzb.data.alliance.LegacyAllianceRepository
import com.local.stzb.domain.alliance.AllianceRepository
import com.local.stzb.data.intel.LegacyIntelRepository
import com.local.stzb.domain.intel.IntelRepository
import com.local.stzb.data.rankings.LegacyRankingRepository
import com.local.stzb.domain.rankings.RankingRepository
import com.local.stzb.data.teams.LegacyTeamsRepository
import com.local.stzb.domain.teams.TeamsRepository
import com.local.stzb.sync.BattleUploader
import com.local.stzb.sync.SessionInfo
import com.local.stzb.sync.SnapshotCache
import com.local.stzb.sync.SnapshotClient
import hev.sockstun.Preferences
import com.local.stzb.data.capture.AndroidCaptureConsoleController
import com.local.stzb.diagnostics.CrashReporter
import com.local.stzb.feature.capture.CaptureConsoleController
import com.local.stzb.profile.AndroidProfileStorage
import com.local.stzb.profile.ProfileManager
import com.local.stzb.profile.ProfileSnapshot
import com.example.myapplication.LocalSocksCaptureServer
import java.io.File
import okhttp3.HttpUrl.Companion.toHttpUrl

class StzbApplication : Application() {
    val profileManager by lazy {
        ProfileManager(AndroidProfileStorage(this)) {
            Preferences(this).enable || LocalSocksCaptureServer.isRunning()
        }
    }
    val authAccessGuard by lazy { AuthAccessGuard() }
    val authSessionStore: AuthSessionStore by lazy { AndroidAuthSessionStore(this) }
    val authTransport: AuthTransport by lazy {
        AuthRepository(AUTH_BASE_URL.toHttpUrl())
    }
    val battlefieldRepository: BattlefieldRepository get() =
        LegacyBattlefieldRepository(AndroidLegacyBattlefieldSource(Preferences(this)))
    val battleRepository: BattleRepository get() = LegacyBattleRepository()
    val allianceRepository: AllianceRepository get() = LegacyAllianceRepository()
    val intelRepository: IntelRepository get() = LegacyIntelRepository()
    val rankingRepository: RankingRepository get() = LegacyRankingRepository()
    val teamsRepository: TeamsRepository get() = LegacyTeamsRepository()
    val captureConsoleController: CaptureConsoleController get() = AndroidCaptureConsoleController(this)

    fun profileSnapshot(): ProfileSnapshot = profileManager.ensureDefault()

    fun registerLocalProfile(serverAddress: String, roleId: String, displayName: String): Result<ProfileSnapshot> = runCatching {
        profileManager.register(serverAddress, roleId, displayName)
        profileManager.snapshot()
    }

    fun switchLocalProfile(profileId: String): Result<Unit> = profileManager.switchTo(profileId).map { profile ->
        LocalStzbRepository.switchDatabase(this, profile.databaseName)
        LocalStzbCaptureWriter.selectProfile(profile.profileId)
    }

    fun createAuthViewModel(): AuthViewModel {
        val coordinator = AuthStartupCoordinator(
            transport = authTransport,
            sessionStore = authSessionStore,
            accessGuard = authAccessGuard,
            clientVersion = BuildConfig.VERSION_NAME,
        )
        return AuthViewModel(
            startupCoordinator = coordinator,
            transport = authTransport,
            sessionStore = authSessionStore,
            accessGuard = authAccessGuard,
            clientVersion = BuildConfig.VERSION_NAME,
        )
    }

    override fun onCreate() {
        super.onCreate()
        val profile = profileManager.ensureDefault().current ?: error("默认档案创建失败")
        LocalStzbCaptureWriter.init(this)
        LocalStzbCaptureWriter.selectProfile(profile.profileId)
        HeroNameResolver.init(this)
        SkillNameResolver.init(this)
        LocalStzbRepository.init(this, profile.databaseName)
        // msg 21 is a clicked-cell detail; older builds stored its landmark name as "当前角色".
        runCatching { LocalStzbRepository.clearLegacyPlayerSelf() }
        LocalBattleSimulator.init(this)
        startSnapshotSync()
        CrashReporter.install(this)
        startBattleUploader()
        startCaptureDigest()
        Thread({ CrashReporter.flush(this) }, "diag-flush").start()
    }

    // ---------------------------------------------------------------- team snapshot
    //
    // The phone keeps one copy of "who plays which three heroes", pulled from our server. It is
    // replaced wholesale a few times a day; there is no history and no incremental protocol.
    // Identity comes from the invite gate (device token), not from the author's login server.

    /**
     * Upload captured battles every five minutes while capturing.
     *
     * A plain thread is enough: one HTTP request per batch, no scheduling requirements, and it dies
     * with the process. Failures keep the packets so the next tick retries.
     */
    private fun startBattleUploader() {
        Thread({
            while (true) {
                try {
                    // Wake up as soon as a battle body lands, and fall back to a five-minute tick so a
                    // quiet session still flushes the account sightings.
                    val triggered = BattleUploader.awaitTrigger(UPLOAD_INTERVAL_MS)
                    if (!isCapturing()) continue
                    // A battle report arrives as a burst (attack + defend + list refresh); wait briefly so
                    // they travel in one batch instead of one request each.
                    if (triggered) Thread.sleep(UPLOAD_BURST_DEBOUNCE_MS)
                    runCatching { BattleUploader.uploadAccounts(this) }
                    val result = BattleUploader.uploadPending(this)
                    if (result.uploaded > 0 || result.skipped > 0 || result.error != null) {
                        com.example.myapplication.PacketLogStore.add("战报上传：" + result.summary())
                    }
                } catch (interrupted: InterruptedException) {
                    return@Thread
                } catch (error: Throwable) {
                    Log.w(TAG, "battle upload failed: ${error.message}")
                }
            }
        }, "battle-upload").start()
    }

    /**
     * Upload a small capture snapshot while capturing, once a minute.
     *
     * The full digest only travels when capture stops, and that step is easy to miss — the process gets
     * killed, the overlay's ✕ tears the service down, the phone drops off the network. On 2026-12-13 exactly
     * that happened and a whole session produced nothing but a journal, so a question as simple as "did the
     * client send a 5042 when I opened that tile" had no data behind it.
     */
    private fun startCaptureDigest() {
        Thread({
            while (true) {
                try {
                    Thread.sleep(CAPTURE_DIGEST_INTERVAL_MS)
                    if (!isCapturing()) continue
                    com.example.myapplication.CaptureLiveDigest.maybeUpload(this)
                } catch (interrupted: InterruptedException) {
                    return@Thread
                } catch (error: Throwable) {
                    Log.w(TAG, "capture digest failed: ${error.message}")
                }
            }
        }, "capture-digest").start()
    }

    /** Apply one `/v1/session` answer: who we are, which season, and 本同盟 per season. */
    private fun applySession(session: SnapshotClient.Session) {
        SessionInfo.update(session.kind, session.role, session.deviceId, session.label,
            session.season, session.inviteSeason)
        // 本同盟 comes from the pass the administrator filled in; the overlay's 全/友/敌 filter is
        // worthless without it, so store every season's answer at once (switch needs no round trip).
        SessionInfo.updateUnions(session.unions)
        // Merge the server's list with the locally stored selection: a device may hold several
        // passes, and the user's chosen season must survive a restart.
        val stored = seasonLabel()
        SessionInfo.updateSeasons(session.seasons)
        if (stored.isNotBlank() && stored in session.seasons) SessionInfo.select(stored)
        saveSeasonLabel(SessionInfo.season)
        Log.i(TAG, "session: role=${session.role} device=${session.deviceId} " +
            "season=${session.season.ifBlank { "未标注" }} " +
            "union=${session.unionName.ifBlank { "未设置" }}")
    }

    /**
     * Re-read identity without a restart.
     *
     * The administrator can set or change 本同盟 on a pass at any time; the overlay needs it exactly
     * when capture starts, so that is when this is called instead of polling.
     */
    fun refreshSessionAsync() {
        val token = deviceToken()
        if (token.isEmpty()) return
        Thread({
            runCatching {
                applySession(SnapshotClient(SERVER_BASE_URL.toHttpUrl(), token, File(filesDir, "sync"))
                    .session())
            }.onFailure { Log.w(TAG, "session refresh failed: ${it.message}") }
        }, "session-refresh").start()
    }

    private fun startSnapshotSync() {
        val token = deviceToken()
        if (token.isEmpty()) {
            Log.i(TAG, "snapshot: 设备令牌未配置，跳过（需要先走邀请码 enroll）")
            return
        }
        val client = SnapshotClient(SERVER_BASE_URL.toHttpUrl(), token, File(filesDir, "sync"))
        // Offline start: apply whatever was on disk before touching the network.
        val primed = client.primeFromDisk()
        Log.i(TAG, "snapshot: 本地缓存 ${if (primed) "已载入 ${SnapshotCache.size} 名玩家" else "为空"}")
        Thread({
            try {
                // Identity first: the server pins this device to one season, and the snapshot request
                // must use it. The value also gets stored so the UI can show what is being synced.
                val session = runCatching { client.session() }.getOrNull()
                if (session != null) {
                    applySession(session)
                } else {
                    SessionInfo.update("", "user", "", "", seasonLabel(), "")
                }
                val result = client.refresh(SessionInfo.season)
                Log.i(
                    TAG,
                    "snapshot: updated=${result.updated} generatedAt=${result.generatedAt} " +
                        "players=${result.players.size}",
                )
                // The imported lineups carry what our own battles cannot: hero country, troop kind,
                // two tactics and the treasure. The overlay shows them, so pull them here rather than
                // waiting for someone to open the lineup page first.
                val vendor = com.local.stzb.sync.VendorLineupClient(
                    SERVER_BASE_URL.toHttpUrl(), token, File(filesDir, "sync"))
                if (vendor.primeFromDisk()) {
                    Log.i(TAG, "lineups: 本地缓存 ${com.local.stzb.sync.VendorLineupCache.teamCount} 支队伍")
                }
                runCatching { vendor.refresh(SessionInfo.season) }
                    .onSuccess { Log.i(TAG, "lineups: 拉取 ${it.teamCount} 支 / ${it.players.size} 人") }
                    .onFailure { Log.w(TAG, "lineups: 拉取失败 ${it.message}") }
            } catch (error: Exception) {
                Log.w(TAG, "snapshot: 拉取失败 ${error.message}", error)
            }
        }, "snapshot-sync").start()
    }

    /**
     * Season label attached to uploaded battles.
     *
     * Empty means "unlabelled"; the server keeps that as its own bucket instead of mixing it into a
     * real season. The season/permission model will replace this string with a server-provided list.
     */
    fun seasonLabel(): String = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getString(KEY_SEASON, "").orEmpty()

    fun saveSeasonLabel(label: String) {
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_SEASON, label).apply()
    }

    /**
     * Stable identity for this install.
     *
     * ANDROID_ID is scoped to the app signing key and survives reinstall, so the same phone keeps the
     * same device id; the server then rotates the token instead of creating a duplicate record.
     */
    fun deviceFingerprint(): String {
        val androidId = runCatching {
            android.provider.Settings.Secure.getString(contentResolver, android.provider.Settings.Secure.ANDROID_ID)
        }.getOrNull().orEmpty()
        val raw = androidId.ifBlank { "unknown" } + "|" + packageName
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(raw.toByteArray())
        return digest.joinToString("") { "%02x".format(it) }.take(16)
    }

    /**
     * Add another season pass to this device (same token, one more season in the list).
     */
    fun addPass(code: String): Result<List<String>> = runCatching {
        val trimmed = code.trim()
        require(trimmed.isNotEmpty()) { "通行证不能为空" }
        val token = deviceTokenOrEmpty()
        require(token.isNotEmpty()) { "设备尚未激活" }
        val result = SnapshotClient.enroll(
            SERVER_BASE_URL.toHttpUrl(), trimmed, android.os.Build.MODEL.orEmpty(), token,
        )
        SessionInfo.updateSeasons(result.seasons)
        Log.i(TAG, "pass added, seasons=${result.seasons}")
        result.seasons
    }

    /** Switch the season used by sync and uploads. */
    fun selectSeason(season: String) {
        saveSeasonLabel(season)
        SessionInfo.select(season)
    }

    /**
     * Pin this device's season (one-time). Called by the startup prompt.
     *
     * The server refuses a second change, so the value is authoritative from then on and new uploads
     * are stamped with it.
     */
    fun pinSeason(label: String): Result<String> = runCatching {
        val trimmed = label.trim()
        require(trimmed.isNotEmpty()) { "赛季号不能为空" }
        val token = deviceTokenOrEmpty()
        require(token.isNotEmpty()) { "缺少设备令牌，无法绑定赛季" }
        val client = SnapshotClient(SERVER_BASE_URL.toHttpUrl(), token, File(filesDir, "sync"))
        val pinned = client.pinSeason(trimmed)
        saveSeasonLabel(pinned)
        SessionInfo.update(SessionInfo.kind, SessionInfo.role, SessionInfo.deviceId,
            SessionInfo.label, pinned, SessionInfo.inviteSeason)
        Log.i(TAG, "season pinned: $pinned")
        pinned
    }

    /** True while the capture bridge is up, used to decide whether uploading makes sense. */
    fun isCapturing(): Boolean = Preferences(this).enable || LocalSocksCaptureServer.isRunning()

    /** Device token from the invite gate; empty until the enrolment screen ships. */
    private fun deviceToken(): String = getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getString(KEY_DEVICE_TOKEN, DEVICE_TOKEN_FALLBACK)
        .orEmpty()

    /** True once the invite gate (or the temporary baked token) provided an identity. */
    fun hasDeviceToken(): Boolean = deviceToken().isNotEmpty()

    /** Same identity, for callers that need the value itself (diagnostics upload, sync client). */
    fun deviceTokenOrEmpty(): String = deviceToken()

    /** Called by the enrolment screen once the invite code has been accepted. */
    fun saveDeviceToken(token: String) {
        getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_DEVICE_TOKEN, token).apply()
    }

    companion object {
        private const val TAG = "StzbSnapshot"

        /** Our server. The author's auth backend (152.136.236.184:9080) is no longer used. */
        private const val AUTH_BASE_URL = "http://39.106.188.50:8790"
        const val SERVER_BASE_URL = "http://39.106.188.50:8790"

        private const val PREFS = "stzb.sync"
        private const val UPLOAD_INTERVAL_MS = 5 * 60 * 1000L
        /** How long to let a battle burst accumulate before uploading (ms). */
        private const val UPLOAD_BURST_DEBOUNCE_MS = 8_000L
        /** Snapshot cadence while capturing; the digest itself also rate-limits to one a minute. */
        private const val CAPTURE_DIGEST_INTERVAL_MS = 60_000L
        private const val KEY_DEVICE_TOKEN = "deviceToken"
        private const val KEY_SEASON = "season"

        /**
         * No baked token: a device must present an invite code once and receives its own revocable
         * token. Keeping a constant here would make every install share one identity (and one admin).
         */
        private const val DEVICE_TOKEN_FALLBACK = ""
    }
}
