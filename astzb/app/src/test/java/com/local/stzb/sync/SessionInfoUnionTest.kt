package com.local.stzb.sync

import org.junit.Assert.assertEquals
import org.junit.Test

/** 本同盟 is per season: a main-alliance account and a branch (二盟) account may live on one phone. */
class SessionInfoUnionTest {
    @Test
    fun theAllianceFollowsTheSelectedSeason() {
        SessionInfo.updateUnions(mapOf("X6271" to "炸天丨满江红", "X6270" to "伊克昭盟"))
        SessionInfo.select("X6271")
        assertEquals("炸天丨满江红", SessionInfo.union())
        SessionInfo.select("X6270")
        assertEquals("伊克昭盟", SessionInfo.union())
    }

    @Test
    fun aPassWithoutAnAllianceYieldsAnEmptyStringNotAFallback() {
        SessionInfo.updateUnions(mapOf("X6271" to "炸天丨满江红"))
        SessionInfo.select("X9999")
        assertEquals("", SessionInfo.union())
    }

    @Test
    fun blankValuesAreDropped() {
        SessionInfo.updateUnions(mapOf("X6271" to "", "X6270" to "伊克昭盟"))
        SessionInfo.select("X6271")
        assertEquals("", SessionInfo.union())
    }
}
