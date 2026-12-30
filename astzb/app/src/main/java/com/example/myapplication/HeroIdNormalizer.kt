package com.example.myapplication

/**
 * Maps a concrete game hero id to its configured identity family.
 *
 * The old implementation subtracted 30000/40000 from whole number ranges. That happened to work for
 * some season wrappers, but turned 140003 麦子 into 100003 吕布 and mapped 132001 赵云 to the wrong
 * intermediate id. The client table's explicit base_hero_id chain is the only source used now.
 */
object HeroIdNormalizer {
    @Volatile
    private var canonicalIds: Map<Long, Long> = emptyMap()

    fun replace(source: Map<Long, Long>) {
        canonicalIds = source.toMap()
    }

    fun normalize(heroId: Long): Long = canonicalIds[heroId] ?: heroId
}
