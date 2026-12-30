package com.local.stzb.sync

/**
 * The game server's clock, learned from its own time sync (message 0x2B6 = 694).
 *
 * The game sends `[millisSinceEpoch]` about once a minute; army arrival times, march countdowns and
 * "has the army arrived" are all in game time. A phone whose clock is minutes off was making armies
 * look arrived/marching wrongly. Kept as an offset from the device clock so it survives device sleep;
 * when the sync has never arrived the device clock is used unchanged.
 *
 * Same idea as the reference client (stzb-warroom upload.py:30-33, 367-374: SYNC_SERVER_TIME = 0x2B6,
 * it even stores the offset in the same way and uses it for countdowns).
 */
object GameClock {
    @Volatile
    private var offsetSeconds: Long = 0L

    /** Device-clock seconds when the offset was last accepted; 0 when never synced. */
    @Volatile
    var syncedAt: Long = 0L
        private set

    /**
     * Apply one time-sync reply. Returns false and changes nothing when the value is not a plausible
     * epoch in milliseconds (2017..2096), so a malformed frame cannot shift every countdown.
     */
    fun noteServerTime(millis: Long, deviceNowMillis: Long = System.currentTimeMillis()): Boolean {
        val game = millis / 1000L
        if (game < 1_500_000_000L || game > 4_000_000_000L) return false
        offsetSeconds = game - deviceNowMillis / 1000L
        syncedAt = deviceNowMillis / 1000L
        return true
    }

    /** Game-server time in seconds; device time when the sync has not been seen yet. */
    fun nowSeconds(deviceNowMillis: Long = System.currentTimeMillis()): Long =
        deviceNowMillis / 1000L + offsetSeconds

    /** Current offset in seconds (game minus device); 0 before the first sync. */
    fun offset(): Long = offsetSeconds

    fun reset() {
        offsetSeconds = 0L
        syncedAt = 0L
    }
}
