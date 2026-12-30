package com.local.stzb.sync

import com.example.myapplication.BuildConfig
import java.io.File
import java.util.concurrent.TimeUnit
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/**
 * Lineups imported from the purchased query service, read through our own server.
 *
 * Why a second lineup source: `/v1/mobile/snapshot` is built from battle reports this app captured,
 * so it knows "who played what" but nothing about a hero's country, troop kind, tactics or treasure.
 * The query service knows all of it, and `tools/fetch_lineups.py` + `tools/import_lineups.py` move
 * that into our database. This client reads the result.
 *
 * The document is cached to disk as-is: ~700 teams is a few hundred KB, and the phone only needs the
 * newest copy, same reasoning as the snapshot.
 */
class VendorLineupClient(
    private val baseUrl: HttpUrl,
    private val token: String,
    private val cacheDir: File,
    private val httpClient: OkHttpClient = defaultHttpClient(),
) {
    private val cacheFile get() = File(cacheDir, "lineups.json")

    /** Apply the on-disk copy without touching the network. Returns false when there is none. */
    fun primeFromDisk(): Boolean {
        val parsed = runCatching { VendorLineupParser.parse(cacheFile.readText()) }.getOrNull()
            ?: return false
        VendorLineupCache.replace(parsed)
        return true
    }

    /** Pull the newest document. Returns the parsed value, or throws with a readable message. */
    fun refresh(season: String): VendorLineups {
        cacheDir.mkdirs()
        val url = baseUrl.newBuilder()
            .addPathSegments("v1/lineups")
            .apply { if (season.isNotBlank()) addQueryParameter("season", season) }
            .addQueryParameter("limit", "5000")
            .build()
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $token")
            .header("X-STZB-Client", BuildConfig.VERSION_NAME)
            .build()
        httpClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val message = runCatching {
                    JSONObject(body).optJSONObject("error")?.optString("message")
                }.getOrNull()
                throw IllegalStateException(message?.takeIf { it.isNotBlank() } ?: "HTTP ${response.code}")
            }
            val parsed = VendorLineupParser.parse(body)
            cacheFile.writeText(body)
            VendorLineupCache.replace(parsed)
            return parsed
        }
    }

    companion object {
        private fun defaultHttpClient() = OkHttpClient.Builder()
            .callTimeout(60, TimeUnit.SECONDS)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }
}

data class VendorHero(
    /** "main" | "middle" | "front" — 大营 / 中军 / 前锋. */
    val slot: String,
    val id: Int,
    val name: String,
    val level: Int,
    val red: Int,
    /** 1 弓 / 2 步 / 3 骑, 0 when the vendor did not say. */
    val troop: Int,
    val country: String,
    val tactic: String,
    val treasure: String,
)

data class VendorTeam(
    val heroes: List<VendorHero>,
    val red: Int,
    val completeness: String,
    val tacticLevel: Double,
    val battles: Int,
    val kills: Int,
    val losses: Int,
    val merit: Int,
    val exchange: Double?,
    val lastSeen: Long,
) {
    /**
     * Troop kind per hero **by position**, 0 where the vendor did not say.
     *
     * Positional matters: the old `troops` dropped unknown values, which shifted the list and made a
     * three-hero team compare equal to a two-hero army. Use this for matching, [troops] for display.
     */
    val slots: List<Int> get() = heroes.map { if (it.troop in 1..3) it.troop else 0 }

    /** Known troop kinds, for the troop filter on the lineup page. */
    val troops: List<Int> get() = slots.filter { it in 1..3 }
}

data class VendorPlayer(
    val name: String,
    val alliance: String,
    val teams: List<VendorTeam>,
)

data class VendorLineups(
    val server: String,
    val teamCount: Int,
    val fetchedAt: Long,
    val players: List<VendorPlayer>,
)

object VendorLineupParser {
    fun parse(text: String): VendorLineups {
        val root = JSONObject(text)
        if (!root.optBoolean("ok")) {
            throw IllegalStateException("阵容数据无效")
        }
        val playersNode = root.optJSONArray("players")
        val players = ArrayList<VendorPlayer>(playersNode?.length() ?: 0)
        for (index in 0 until (playersNode?.length() ?: 0)) {
            val node = playersNode?.optJSONObject(index) ?: continue
            val teamsNode = node.optJSONArray("teams")
            val teams = ArrayList<VendorTeam>(teamsNode?.length() ?: 0)
            for (teamIndex in 0 until (teamsNode?.length() ?: 0)) {
                val teamNode = teamsNode?.optJSONObject(teamIndex) ?: continue
                val heroNode = teamNode.optJSONArray("heroes") ?: continue
                val heroes = ArrayList<VendorHero>(heroNode.length())
                for (heroIndex in 0 until heroNode.length()) {
                    val item = heroNode.optJSONObject(heroIndex) ?: continue
                    heroes.add(
                        VendorHero(
                            slot = item.optString("slot"),
                            id = item.optInt("id"),
                            name = item.optString("name"),
                            level = item.optInt("level"),
                            red = item.optInt("red"),
                            troop = item.optInt("troop"),
                            country = item.optString("country"),
                            tactic = item.optString("tactic"),
                            treasure = item.optString("treasure"),
                        ),
                    )
                }
                if (heroes.isEmpty()) continue
                teams.add(
                    VendorTeam(
                        heroes = heroes,
                        red = teamNode.optInt("red"),
                        completeness = teamNode.optString("completeness"),
                        tacticLevel = teamNode.optDouble("tacticLevel", 0.0),
                        battles = teamNode.optInt("battles"),
                        kills = teamNode.optInt("kills"),
                        losses = teamNode.optInt("losses"),
                        merit = teamNode.optInt("merit"),
                        exchange = if (teamNode.isNull("exchange")) null
                        else teamNode.optDouble("exchange"),
                        lastSeen = teamNode.optLong("lastSeen"),
                    ),
                )
            }
            if (teams.isEmpty()) continue
            players.add(
                VendorPlayer(
                    name = node.optString("name"),
                    alliance = node.optString("alliance"),
                    teams = teams,
                ),
            )
        }
        return VendorLineups(
            server = root.optString("server"),
            teamCount = root.optInt("count", players.sumOf { it.teams.size }),
            fetchedAt = root.optLong("fetchedAt"),
            players = players,
        )
    }
}

/** In-memory copy, replaced as a whole — same contract as [SnapshotCache]. */
object VendorLineupCache {
    @Volatile
    var current: VendorLineups? = null
        private set

    val playerCount: Int get() = current?.players?.size ?: 0
    val teamCount: Int get() = current?.teamCount ?: 0
    val server: String get() = current?.server.orEmpty()
    val fetchedAt: Long get() = current?.fetchedAt ?: 0L

    fun replace(value: VendorLineups) {
        current = value
    }

    /**
     * The player's most-played team, for callers that have no packet to verify against.
     *
     * The overlay does **not** use this any more: it matches per army through [teamFor], because a
     * guess that cannot be checked is what produced heroes next to contradicting troop chips.
     */
    fun bestTeam(playerName: String): VendorTeam? {
        val needle = playerName.trim()
        if (needle.isEmpty()) return null
        val player = current?.players?.firstOrNull { it.name == needle }
            ?: current?.players?.firstOrNull { it.name.trim() == needle }
            ?: return null
        return player.teams.maxWithOrNull(
            compareBy<VendorTeam> { it.exchange ?: 0.0 }.thenBy { it.battles },
        )
    }

    /**
     * The team whose troop kinds fit the packet, or null when nothing does.
     *
     * `pattern` is per hero: 1 弓 / 2 步 / 3 骑, and 0 for a slot the army does not fill (`-1,-1` in
     * `army_hero_type`). Those zeros mean **no hero**, not "unknown": a 斯巴达 (two-hero scout team)
     * sends `3,3;3,3;-1,-1;`, and treating the empty slot as a wildcard made a two-hero scout wear the
     * player's three-hero main lineup. So the hero **count** is part of the match: a two-hero army can
     * only match a two-hero lineup.
     *
     * Two rules were deliberately removed here:
     *
     * * "one team in the doc, so take it anyway" — measured against 13 captures: 23 of 73 armies were
     *   shown through that fallback and **all 23** had troop chips contradicting the heroes beside
     *   them (e.g. chips 骑骑骑 over 大乔/黄月英/乐进 who are all 步);
     * * "no troop kinds in the packet, take the best team" — that is a guess with nothing behind it.
     *
     * Better an empty lineup than the wrong one.
     */
    fun teamsFor(
        playerName: String,
        pattern: List<Int>,
        excluded: Set<VendorTeam> = emptySet(),
    ): List<VendorTeam> {
        val needle = playerName.trim()
        val drawn = pattern.filter { it in 1..3 }
        if (needle.isEmpty() || drawn.isEmpty()) return emptyList()
        val player = current?.players?.firstOrNull { it.name == needle }
            ?: current?.players?.firstOrNull { it.name.trim() == needle }
            ?: return emptyList()
        return player.teams
            .filter { it !in excluded && fitsDrawn(it, drawn) }
            .sortedWith(compareByDescending<VendorTeam> { it.lastSeen }.thenByDescending { it.exchange ?: 0.0 })
    }

    fun teamFor(
        playerName: String,
        pattern: List<Int>,
        excluded: Set<VendorTeam> = emptySet(),
    ): VendorTeam? = teamsFor(playerName, pattern, excluded).firstOrNull()

    private fun fitsDrawn(team: VendorTeam, drawn: List<Int>): Boolean {
        val observed = TroopSignature.fromKinds(drawn) ?: return false
        val candidate = TroopSignature.fromKinds(team.troops) ?: return false
        return observed == candidate && drawn.size == team.troops.size
    }

    fun search(query: String): List<VendorPlayer> {
        val all = current?.players ?: return emptyList()
        val needle = query.trim()
        if (needle.isEmpty()) return all
        return all.filter {
            it.name.contains(needle, ignoreCase = true) ||
                it.alliance.contains(needle, ignoreCase = true) ||
                it.teams.any { team -> team.heroes.any { hero -> hero.name.contains(needle, ignoreCase = true) } }
        }
    }
}
