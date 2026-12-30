package com.example.myapplication

import org.junit.Assert.assertEquals
import org.junit.Test

class HeroIdNormalizerTest {
    @Test
    fun usesConfiguredCanonicalIdsOnly() {
        HeroIdNormalizer.replace(mapOf(130497L to 100497L, 132001L to 100021L, 140003L to 140003L))
        assertEquals(100497L, HeroIdNormalizer.normalize(130497L))
        assertEquals(100021L, HeroIdNormalizer.normalize(132001L))
        assertEquals(140003L, HeroIdNormalizer.normalize(140003L))
    }

    @Test
    fun keepsUnknownIdsUnchanged() {
        HeroIdNormalizer.replace(emptyMap())
        listOf(0L, 100027L, 130497L, 140003L, 150001L, -1L).forEach { id ->
            assertEquals(id, HeroIdNormalizer.normalize(id))
        }
    }
}
