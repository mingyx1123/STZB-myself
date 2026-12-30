package com.local.stzb.feature.overlay

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the panel says instead of a stale army list.
 *
 * Capture can stop with the panel still open, and the store then keeps the last world-scene frame. Listing
 * those armies reads as "they are still there" — one report showed a 21:04 army being trusted at 21:40 — so
 * the rows are withheld and this message explains why.
 */
class StaleTextTest {
    @Test
    fun secondsMinutesAndHoursAreAllReadable() {
        assertTrue(staleText(30).contains("30 秒前"))
        assertTrue(staleText(90).contains("1 分钟前"))
        assertTrue(staleText(37 * 60).contains("37 分钟前"))
        assertTrue(staleText(2 * 3600 + 5 * 60).contains("2 小时 5 分钟前"))
    }

    @Test
    fun theMessageSaysWhatToDo() {
        val text = staleText(600)
        assertTrue(text, text.contains("已过期"))
        assertTrue(text, text.contains("重新启动抓包"))
    }
}
