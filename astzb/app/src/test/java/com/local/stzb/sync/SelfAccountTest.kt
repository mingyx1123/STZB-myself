package com.local.stzb.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Self identification from data we actually capture: our own `Tb_user_*` rows give the id, the world
 * scene gives the name/alliance for that id. The ids below are from real captures (V2338A = 11686 with
 * main city 7921118; PLK110 = 11678).
 */
class SelfAccountTest {
    @Test
    fun onlyTheEntryWhoseKeyIsOursBecomesMe() {
        SelfAccount.reset()
        SelfAccount.noteOwnId(11686L)
        // A neighbour's city: its key and wid are not ours, so it must be ignored entirely.
        assertFalse(SelfAccount.observeSceneEntry(13019L, 7911097L, "承影丨奈落", "炸天丨满江红"))
        assertEquals("", SelfAccount.name)
        assertTrue(SelfAccount.observeSceneEntry(11686L, 7921118L, "嵐乄月下", "炸天丨满江红"))
        assertEquals("嵐乄月下", SelfAccount.name)
        assertEquals(11686L, SelfAccount.userId)
        assertEquals("炸天丨满江红", SelfAccount.unionName)
    }

    @Test
    fun theMainCityWidIsASecondFieldThatAlsoIdentifiesUs() {
        SelfAccount.reset()
        // Tb_user_city only knows the main-city wid, so matching on it alone must still work.
        SelfAccount.noteOwnId(7921118L)
        assertTrue(SelfAccount.observeSceneEntry(11686L, 7921118L, "嵐乄月下", "炸天丨满江红"))
        assertEquals("嵐乄月下", SelfAccount.name)
    }

    @Test
    fun andAbsolutelyNothingIsMeBeforeOurOwnIdIsKnown() {
        SelfAccount.reset()
        assertFalse(SelfAccount.observeSceneEntry(11686L, 7921118L, "嵐乄月下", "炸天丨满江红"))
        assertEquals("", SelfAccount.name)
        assertFalse(SelfAccount.known)
    }

    @Test
    fun replayingTheSameEntryIsNotASecondSighting() {
        SelfAccount.reset()
        SelfAccount.noteOwnId(11686L)
        // Other tests share this process-wide counter, so compare against a baseline instead of 0.
        val before = AccountSightings.peek().firstOrNull { it.first == "嵐乄月下" }?.second ?: 0
        assertTrue(SelfAccount.observeSceneEntry(11686L, 7921118L, "嵐乄月下", "炸天丨满江红"))
        assertEquals(before + 1, AccountSightings.peek().first { it.first == "嵐乄月下" }.second)
        assertFalse(SelfAccount.observeSceneEntry(11686L, 7921118L, "嵐乄月下", "炸天丨满江红"))
        assertEquals(before + 1, AccountSightings.peek().first { it.first == "嵐乄月下" }.second)
    }

    @Test
    fun anEmptyAllianceDoesNotWipeTheOneWeAlreadyKnow() {
        SelfAccount.reset()
        SelfAccount.noteOwnId(11686L)
        SelfAccount.observeSceneEntry(11686L, 7921118L, "嵐乄月下", "炸天丨满江红")
        SelfAccount.observeSceneEntry(11686L, 7921118L, "嵐乄月下", "")
        assertEquals("炸天丨满江红", SelfAccount.unionName)
    }

    @Test
    fun aDifferentAccountReplacesTheNameAndAlliance() {
        SelfAccount.reset()
        SelfAccount.noteOwnId(11686L)
        SelfAccount.observeSceneEntry(11686L, 7921118L, "嵐乄月下", "炸天丨满江红")
        SelfAccount.noteOwnId(11678L)
        SelfAccount.observeSceneEntry(11678L, 8820968L, "嵐乄苟子", "伊克昭盟")
        assertEquals("嵐乄苟子", SelfAccount.name)
        assertEquals("伊克昭盟", SelfAccount.unionName)
    }

    @Test
    fun resetFallsBackToThePassAlliance() {
        SelfAccount.reset()
        SelfAccount.noteOwnId(11686L)
        SelfAccount.observeSceneEntry(11686L, 7921118L, "嵐乄月下", "炸天丨满江红")
        SelfAccount.reset()
        assertEquals("", SelfAccount.unionName)
        assertEquals("", SelfAccount.name)
        assertEquals(0L, SelfAccount.userId)
    }
}
