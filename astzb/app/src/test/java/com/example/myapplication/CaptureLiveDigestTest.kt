package com.example.myapplication

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The capture snapshot sent while capturing.
 *
 * It exists because the stop-time digest can be missed entirely (2026-12-13: a whole session produced only a
 * journal), and without any snapshot a question like "did the client send a 5042 when I opened that tile"
 * cannot be answered at all.
 */
class CaptureLiveDigestTest {
    @Test
    fun theSnapshotCarriesTheUplinkTimelineAndTheNewestFrame() {
        val text = CaptureLiveDigest.build(
            nowMillis = 1_796_997_000_000L,
            uplink = listOf(
                "01:24:46  id=21  len=9  [1076,1276]",
                "01:24:47  id=4155  len=66  [6780947]",
            ),
            capturing = true,
        )
        assertTrue(text, text.contains("generated_at=1796997000000"))
        assertTrue(text, text.contains("== uplink (oldest first) =="))
        assertTrue(text, text.contains("id=4155"))
        assertTrue(text, text.contains("== monitor =="))
        assertTrue(text, text.contains("tapped_wid="))
    }
}
