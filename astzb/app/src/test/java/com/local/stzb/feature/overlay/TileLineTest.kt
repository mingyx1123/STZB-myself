package com.local.stzb.feature.overlay

import com.local.stzb.diagnostics.OverlayFocus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The clicked cell's own description, from the `21` answer for the tile just opened.
 *
 * Real captures (2026-12-11): a plain land answered `["","承影丨夜伴月","炸天丨满江红","",100,100,…]`, a fort
 * `["广平要塞1","承影丨孤單",…,201,325]`, a watchtower `["瞭望塔","超爆遊龍弓",…,150,150]`.
 */
class TileLineTest {
    private val now = 1_796_997_000L

    @Before
    fun reset() {
        OverlayFocus.clearTileDetail()
        OverlayFocus.clearTappedTile()
    }

    private fun tap(wid: Int) {
        OverlayFocus.rememberTappedTile("[${wid / 10_000},${wid % 10_000}]", nowSeconds = now)
    }

    private fun detail(name: String, owner: String, union: String, dur: Int, durMax: Int) =
        OverlayFocus.rememberTileDetail(name, owner, union, dur, durMax, nowSeconds = now)

    @Test
    fun aWatchtowerShowsItsNameOwnerAndDurability() {
        tap(6860933)
        detail("瞭望塔", "超爆遊龍弓", "炸天丨满江红", 150, 150)
        assertEquals("瞭望塔 · 归属 超爆遊龍弓（炸天丨满江红） · 耐久 150/150", tileLineFor(6860933, now))
    }

    @Test
    fun aPlainLandHasNoNameAndIsStillUseful() {
        tap(6850932)
        detail("", "承影丨夜伴月", "炸天丨满江红", 100, 100)
        assertEquals("地块 · 归属 承影丨夜伴月（炸天丨满江红） · 耐久 100/100", tileLineFor(6850932, now))
    }

    @Test
    fun anUnownedCellSaysSo() {
        tap(7000933)
        detail("沃土", "", "", 0, 0)
        assertEquals("沃土 · 无归属", tileLineFor(7000933, now))
    }

    @Test
    fun theDetailOnlyEverDescribesTheCurrentCentre() {
        tap(6860933)
        detail("瞭望塔", "超爆遊龍弓", "炸天丨满江红", 150, 150)
        // Typing a different coordinate must not inherit the previous tile's answer.
        assertEquals("", tileLineFor(6840929, now))
        assertEquals("", tileLineFor(null, now))
    }

    @Test
    fun aStaleDetailExpiresWithTheCentre() {
        tap(6860933)
        detail("瞭望塔", "超爆遊龍弓", "炸天丨满江红", 150, 150)
        assertEquals("", tileLineFor(6860933, now + 301))
    }

    @Test
    fun aDetailWithNoRecentTapIsNotAttached() {
        // No tap at all: a pushed 21 must not claim a coordinate it does not describe.
        detail("广平要塞1", "承影丨孤單", "炸天丨满江红", 201, 325)
        assertTrue(tileLineFor(6870932, now).isEmpty())
    }

    /**
     * The client never asks its server about a tile it already knows — its own cities and forts — so no `21`
     * arrives for them. The world-scene chunks still carry those cells, so the line falls back to that index
     * instead of going blank.
     */
    @Test
    fun anOwnTileFallsBackToTheLocalCellIndex() {
        assertEquals("广平要塞 · 归属 嵐乄月下", cellLine("要塞", "广平要塞", "嵐乄月下"))
        assertEquals("要塞 · 归属 某人", cellLine("要塞", "", "某人"))
        assertEquals("土地 · 无归属", cellLine("土地", "", ""))
        assertEquals("地块 · 无归属", cellLine("", "", ""))
    }
}
