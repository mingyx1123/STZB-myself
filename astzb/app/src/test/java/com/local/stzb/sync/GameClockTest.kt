package com.local.stzb.sync

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Game time sync (0x2B6): `[millisSinceEpoch]` -> offset from the device clock.
 *
 * Copied from stzb-warroom's idea (SYNC_SERVER_TIME = 0x2B6, upload.py:30-33, 367-374): the game's
 * arrival times and countdowns are in game time, while the phone clock may be off by minutes.
 */
class GameClockTest {

    @After
    fun tearDown() = GameClock.reset()

    @Test
    fun aLaterSyncReplyShiftsTheGameClock() {
        val device = 1_800_000_000_000L          // device clock
        val game = device + 90_000L              // game server is 90 s ahead
        assertTrue(GameClock.noteServerTime(game, device))
        assertEquals(device / 1000 + 90, GameClock.nowSeconds(device))
        assertEquals(90L, GameClock.offset())
        assertEquals(device / 1000, GameClock.syncedAt)
    }

    @Test
    fun withoutAnySyncTheDeviceClockIsUsed() {
        assertEquals(1_800_000_000L, GameClock.nowSeconds(1_800_000_000_000L))
        assertEquals(0L, GameClock.offset())
        assertEquals(0L, GameClock.syncedAt)
    }

    @Test
    fun nonsenseValuesAreIgnored() {
        assertFalse(GameClock.noteServerTime(0L, 1_800_000_000_000L))
        assertFalse(GameClock.noteServerTime(999L, 1_800_000_000_000L))
        assertFalse(GameClock.noteServerTime(9_999_999_999_999L, 1_800_000_000_000L))
        assertEquals(0L, GameClock.offset())
        assertEquals(0L, GameClock.syncedAt)
    }
}
