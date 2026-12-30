package com.local.stzb.sync

/**
 * A fort the client has just queried: `4155 [wid]` 上行，下行是一整座要塞。
 *
 * Real payload (2026-12-13):
 * `[6780947,11686,"广平要塞2",200,250,2,"嵐乄月下",[],[…驻军…]]` — wid, owning user id, name,
 * durability/durabilityMax, type, owner name, then one row **per hero** of every army stationed inside.
 *
 * The per-hero row layout is taken from the reference client (`stzb_headless_client_go`,
 * `enemy_garrison.go`), which names every field: `[0]` army id, `[2]` owner id, `[3]` player name,
 * `[4]` hero id, `[5]` hero level, `[13]` 红度, `[15]` skills (`"id,lvl;id,lvl;…"`), `[16]` 兵种.
 * Because rows are per hero, the same army id repeats — they are grouped back into one team here.
 */
data class WorldFort(
    val wid: Int,
    val name: String,
    val ownerUserId: Long,
    val ownerName: String,
    val durability: Int,
    val durabilityMax: Int,
    /** Armies stationed inside, each a complete lineup: this is the only source for our own forts. */
    val garrison: List<GarrisonTeam>,
    val updatedAt: Long,
)

data class GarrisonTeam(
    val armyId: Long,
    val playerName: String,
    /** State code at row `[8]`: 待命 / 出征 / 驻守 / 停留 / 屯田 … (see `armyStateName`). */
    val stateCode: Int,
    val heroes: List<GarrisonHero>,
)

data class GarrisonHero(
    val id: Long,
    val level: Int,
    /** 红度 0-5. */
    val red: Int,
    /** 1 弓 / 2 步 / 3 骑, 0 when unknown. */
    val troop: Int,
    /** Skill ids of this hero, in the order the packet lists them. */
    val skills: List<Long>,
)

object WorldForts {
    /** A capture session sees a few dozen forts; the cap only stops a long idle session from growing. */
    private const val LIMIT = 200
    private val byWid = LinkedHashMap<Int, WorldFort>()

    @Synchronized
    fun put(fort: WorldFort) {
        byWid[fort.wid] = fort
        while (byWid.size > LIMIT) byWid.remove(byWid.keys.first())
    }

    @Synchronized
    fun of(wid: Int): WorldFort? = byWid[wid]

    @Synchronized
    fun size(): Int = byWid.size

    @Synchronized
    fun clear() {
        byWid.clear()
    }
}
