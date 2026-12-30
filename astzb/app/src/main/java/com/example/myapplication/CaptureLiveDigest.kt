package com.example.myapplication

import android.content.Context
import com.local.stzb.StzbApplication
import com.local.stzb.diagnostics.CrashReporter
import com.local.stzb.diagnostics.OverlayFocus

/**
 * A small, periodic snapshot of what the capture is seeing — uploaded while capture runs.
 *
 * The full digest is written when capture stops (`capture-stop`), but that path can be missed: the process
 * may be killed, the overlay's ✕ may tear the service down first, or the phone may lose the network. When it
 * is missed there is **no** data at all to answer questions like "did the client send a `5042` when I opened
 * that tile", which happened on 2026-12-13 (only a journal arrived, no report).
 *
 * This snapshot is deliberately small: measured in single-digit KB, it carries the uplink timeline and the
 * newest monitor frame, which is what those questions need.
 */
object CaptureLiveDigest {
    /** Upload at most this often; also skips the upload when nothing new arrived. */
    private const val MIN_INTERVAL_MS = 60_000L

    /** World-scene slot that maps `armyId -> army tuple` (same index as LocalBattleMonitorParser). */
    private const val ARMY_SLOT_INDEX = 6

    private var lastUploadAt = 0L
    private var lastUplink = ""

    fun maybeUpload(context: Context, nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (nowMillis - lastUploadAt < MIN_INTERVAL_MS) return false
        val uplink = UpstreamSniffer.lines()
        // Nothing new since the last snapshot: sending the same bytes again helps nobody.
        if (uplink.joinToString("\n") == lastUplink) return false
        val capturing = (context.applicationContext as? StzbApplication)?.isCapturing() == true
        val text = build(nowMillis, uplink, capturing)
        val ok = CrashReporter.uploadText(context, "capture-live", text)
        if (ok) {
            lastUploadAt = nowMillis
            lastUplink = uplink.joinToString("\n")
        }
        return ok
    }

    internal fun build(nowMillis: Long, uplink: List<String>, capturing: Boolean): String = buildString {
        appendLine("ASTZB 抓包快照（运行中）")
        appendLine("generated_at=$nowMillis")
        appendLine("app_version=${BuildConfig.VERSION_NAME}")
        appendLine("device=${android.os.Build.MODEL}")
        appendLine("capturing=$capturing")
        appendLine("tapped_wid=${OverlayFocus.lastTappedWid}")
        appendLine("tile=${OverlayFocus.tileName}/${OverlayFocus.tileOwner}")
        appendLine("forts=${com.local.stzb.sync.WorldForts.size()}")
        appendLine()
        appendLine("== monitor ==")
        val snapshot = LocalBattleMonitorStore.latest()
        if (snapshot == null) {
            appendLine("empty")
        } else {
            appendLine("captured_at=${snapshot.capturedAt} source=${snapshot.sourceMessageId}")
            appendLine("teams=${snapshot.teamIds.size} moves=${snapshot.moves.size} area=${snapshot.observedArea}")
            snapshot.moves.take(40).forEach { move ->
                appendLine(
                    "move team=${move.teamId} owner=${move.ownerName} state=${move.moveType} " +
                        "from=${move.fromXy} to=${move.toXy} begin=${move.startTime} arrive=${move.arriveTime} " +
                        "heroType=${move.armyHeroType} speed=${move.speedCellsPerHour}(${move.speedSource})",
                )
            }
        }
        appendLine()
        // The 2026-12-16 game update made the army tuple's field 16 (`army_hero_type`) empty for every
        // army. The phone is the only place the raw payload still exists (its slot JSON is saved to the
        // local DB), so put the newest scene's slot 6 and a full sample tuple in the live digest: that
        // is what tells us whether the field moved, changed shape, or another slot carries it now.
        val scene = snapshot
        if (scene != null) {
            val slots = scene.slotPayloads
            appendLine("== scene raw slots (newest ${scene.sourceMessageId}, slots=${slots.size}) ==")
            slots.toSortedMap().forEach { (index, value) ->
                if (value.isNotBlank() && value != "null") {
                    appendLine("slot$index len=${value.length} head=${value.take(80)}")
                }
            }
            val armiesRaw = slots[ARMY_SLOT_INDEX]
            if (!armiesRaw.isNullOrBlank() && armiesRaw != "null") {
                appendLine("-- slot6 armies raw --")
                appendLine("slot6_length=${armiesRaw.length}")
                appendLine("slot6_head=${armiesRaw.take(1500)}")
                runCatching {
                    val armies = org.json.JSONObject(armiesRaw)
                    scene.moves.take(2).forEach { move ->
                        val tuple = armies.optJSONArray(move.teamId.toString())
                        if (tuple != null) {
                            appendLine(
                                "raw_move team=${move.teamId} fields=${tuple.length()} json=${tuple.toString().take(1200)}",
                            )
                        }
                    }
                }.onFailure { appendLine("slot6_decode_error=${it.message}") }
            }
        }
        appendLine()
        appendLine("== uplink (oldest first) ==")
        uplink.forEach { appendLine(it) }
    }
}
