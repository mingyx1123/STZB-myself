package com.local.stzb.sync

import org.json.JSONObject

/**
 * The phone only keeps the latest "team snapshot": who plays which three heroes, with red level
 * and a win rate. No history, no incremental sync — one document, replaced as a whole.
 *
 * Field names here must match `stzb_server/snapshot.py`; `tools/verify_gate.py` asserts them
 * from the outside so a rename on either side fails loudly instead of silently showing blanks.
 */

data class SnapshotHero(
    val id: Int,
    val canonicalId: Int = id,
    val variantKind: String = "UNKNOWN",
    val country: String = "",
    val troopType: Int = 0,
    val name: String,
    val level: Int,
    val star: Int,
)

data class SnapshotEquipment(
    val gearId: Int = 0,
    val name: String = "",
    val level: Int = 0,
    val featureId: Int = 0,
    val featureName: String = "",
    val featureLevel: Int = 0,
)

data class SnapshotSkillVersion(
    val skills: List<List<String>>,
    val equipment: List<SnapshotEquipment> = emptyList(),
    val lastUse: Long,
    val games: Int,
)

data class TroopSignature(val bow: Int, val foot: Int, val cavalry: Int) {
    val total: Int get() = bow + foot + cavalry
    val key: String get() = "$bow,$foot,$cavalry"

    companion object {
        fun parse(raw: String): TroopSignature? {
            val values = raw.split(',').mapNotNull { it.trim().toIntOrNull() }
            if (values.size != 3 || values.any { it < 0 }) return null
            return TroopSignature(values[0], values[1], values[2]).takeIf { it.total > 0 }
        }

        fun fromKinds(kinds: List<Int>): TroopSignature? {
            val known = kinds.filter { it in 1..3 }
            if (known.isEmpty()) return null
            return TroopSignature(known.count { it == 1 }, known.count { it == 2 }, known.count { it == 3 })
        }

        fun fromHeroTypes(raw: String): TroopSignature? =
            fromKinds(raw.mapNotNull { char -> char.digitToIntOrNull()?.takeIf { it in 1..3 } })
    }
}

data class SnapshotTeam(
    val identityKey: String = "",
    val familyKey: String = "",
    val heroes: List<SnapshotHero>,
    /** One list of skill names per hero, in 大营 / 中军 / 前锋 order. */
    val skills: List<List<String>>,
    val equipment: List<SnapshotEquipment> = emptyList(),
    val history: List<SnapshotSkillVersion> = emptyList(),
    val red: Int,
    val avgLevel: Double,
    val games: Int,
    val win: Int,
    val draw: Int,
    val lose: Int,
    /** Null when this lineup has no complete three-hero battles yet — show "暂无", not 0%. */
    val winRate: Double?,
    val lastUse: Long = 0L,
    val isMain: Boolean = false,
    val troopSignature: TroopSignature? = null,
    /**
     * Canonical troop kinds per hero, e.g. "223" (1弓 2步 3骑), from the battle's own hero-type
     * string. The army tuple's `army_hero_type` converts to the same string via `troopSlots()`, so an
     * army can be matched to its team with no network call (warroom: 兵种相符).
     */
    val heroType: String = "",
)

data class SnapshotPlayer(
    val name: String,
    val union: String,
    val lastSeen: Long,
    val teams: List<SnapshotTeam>,
)

object SnapshotParser {

    private fun parseEquipment(node: org.json.JSONArray?): List<SnapshotEquipment> {
        if (node == null) return emptyList()
        return (0 until node.length()).map { index ->
            val item = node.optJSONObject(index) ?: JSONObject()
            SnapshotEquipment(
                gearId = item.optInt("gearId"),
                name = item.optString("name"),
                level = item.optInt("level"),
                featureId = item.optInt("featureId"),
                featureName = item.optString("featureName"),
                featureLevel = item.optInt("featureLevel"),
            )
        }
    }

    fun parse(text: String): Pair<Long, Map<String, SnapshotPlayer>> {
        val root = JSONObject(text)
        if (!root.optBoolean("ok")) {
            val message = root.optJSONObject("error")?.optString("message")
            throw IllegalStateException(message?.takeIf { it.isNotBlank() } ?: "快照无效")
        }
        val generatedAt = root.optLong("generatedAt")
        val playersNode = root.optJSONObject("players") ?: JSONObject()
        val players = LinkedHashMap<String, SnapshotPlayer>(playersNode.length())
        for (name in playersNode.keys()) {
            val node = playersNode.optJSONObject(name) ?: continue
            val teamsNode = node.optJSONArray("teams") ?: continue
            val teams = ArrayList<SnapshotTeam>(teamsNode.length())
            for (index in 0 until teamsNode.length()) {
                val teamNode = teamsNode.optJSONObject(index) ?: continue
                val heroesNode = teamNode.optJSONArray("heroes") ?: continue
                val heroes = ArrayList<SnapshotHero>(heroesNode.length())
                for (h in 0 until heroesNode.length()) {
                    val hero = heroesNode.optJSONObject(h) ?: continue
                    heroes += SnapshotHero(
                        id = hero.optInt("id"),
                        canonicalId = hero.optInt("canonicalId", hero.optInt("id")),
                        variantKind = hero.optString("variantKind", "UNKNOWN"),
                        country = hero.optString("country"),
                        troopType = hero.optInt("troopType"),
                        name = hero.optString("name"),
                        level = hero.optInt("level"),
                        star = hero.optInt("star"),
                    )
                }
                if (heroes.isEmpty()) continue        // keep 2-hero teams: the server sends them on purpose
                val skillsNode = teamNode.optJSONArray("skills") ?: continue
                val skills = ArrayList<List<String>>(skillsNode.length())
                for (s in 0 until skillsNode.length()) {
                    val slot = skillsNode.optJSONArray(s) ?: continue
                    skills += (0 until slot.length()).map { slot.optString(it) }
                }
                val equipment = parseEquipment(teamNode.optJSONArray("equipment"))
                val historyNode = teamNode.optJSONArray("history")
                val history = ArrayList<SnapshotSkillVersion>(historyNode?.length() ?: 0)
                for (versionIndex in 0 until (historyNode?.length() ?: 0)) {
                    val versionNode = historyNode?.optJSONObject(versionIndex) ?: continue
                    val versionSkillsNode = versionNode.optJSONArray("skills") ?: continue
                    val versionSkills = ArrayList<List<String>>(versionSkillsNode.length())
                    for (slotIndex in 0 until versionSkillsNode.length()) {
                        val slot = versionSkillsNode.optJSONArray(slotIndex) ?: continue
                        versionSkills += (0 until slot.length()).map { slot.optString(it) }
                    }
                    history += SnapshotSkillVersion(
                        skills = versionSkills,
                        equipment = parseEquipment(versionNode.optJSONArray("equipment")),
                        lastUse = versionNode.optLong("lastUse"),
                        games = versionNode.optInt("games"),
                    )
                }
                val heroType = teamNode.optString("heroTypes")
                teams += SnapshotTeam(
                    identityKey = teamNode.optString("identityKey"),
                    familyKey = teamNode.optString("familyKey"),
                    heroes = heroes,
                    skills = skills,
                    equipment = equipment,
                    history = history,
                    red = teamNode.optInt("red"),
                    avgLevel = teamNode.optDouble("avgLevel", 0.0),
                    games = teamNode.optInt("games"),
                    win = teamNode.optInt("win"),
                    draw = teamNode.optInt("draw"),
                    lose = teamNode.optInt("lose"),
                    winRate = if (teamNode.isNull("winRate")) null else teamNode.optDouble("winRate"),
                    lastUse = teamNode.optLong("lastUse"),
                    isMain = teamNode.optBoolean("isMain", false),
                    troopSignature = TroopSignature.parse(teamNode.optString("troopSignature"))
                        ?: TroopSignature.fromHeroTypes(heroType),
                    heroType = heroType,
                )
            }
            if (teams.isEmpty()) continue
            players[name] = SnapshotPlayer(
                name = name,
                union = node.optString("union"),
                lastSeen = node.optLong("lastSeen"),
                teams = teams,
            )
        }
        return generatedAt to players
    }
}

/** In-memory view of the current snapshot, swapped wholesale on refresh. */
object SnapshotCache {
    @Volatile
    private var players: Map<String, SnapshotPlayer> = emptyMap()

    @Volatile
    var generatedAt: Long = 0L
        private set

    fun replace(generatedAt: Long, source: Map<String, SnapshotPlayer>) {
        this.generatedAt = generatedAt
        this.players = source
    }

    val size: Int get() = players.size

    fun allPlayers(): List<SnapshotPlayer> = players.values.toList()

    fun find(playerName: String): SnapshotPlayer? {
        if (playerName.isBlank()) return null
        players[playerName]?.let { return it }
        // Capture reports sometimes carry a suffix or a different whitespace spelling.
        val trimmed = playerName.trim()
        players[trimmed]?.let { return it }
        return players.entries.firstOrNull { it.key.trim() == trimmed }?.value
    }

    /** Every team this player has fought with, including two-hero (斯巴达) ones. */
    fun teamsOf(playerName: String): List<SnapshotTeam> = find(playerName)?.teams.orEmpty()

    /** The team a player most likely used against a given hero line, if we recognise it. */
    fun bestTeam(playerName: String): SnapshotTeam? {
        val player = find(playerName) ?: return null
        return player.teams.maxByOrNull { team ->
            (team.winRate ?: 0.0) * 1000.0 + team.games
        }
    }

    /** Everyone in the snapshot, most-played first — the overlay's browse list. */
    fun ranked(limit: Int = 50): List<SnapshotPlayer> = players.values
        .sortedWith(
            compareByDescending<SnapshotPlayer> { player -> player.teams.maxOfOrNull { it.games } ?: 0 }
                .thenByDescending { it.lastSeen },
        )
        .take(limit)

    /** Name or alliance search; blank query returns [ranked] so one code path covers both. */
    fun search(query: String, limit: Int = 50): List<SnapshotPlayer> {
        val needle = query.trim()
        if (needle.isEmpty()) return ranked(limit)
        return players.values
            .filter { player ->
                player.name.contains(needle, ignoreCase = true) ||
                    player.union.contains(needle, ignoreCase = true)
            }
            .sortedWith(
                compareByDescending<SnapshotPlayer> { player -> player.teams.maxOfOrNull { it.games } ?: 0 }
                    .thenByDescending { it.lastSeen },
            )
            .take(limit)
    }
}
