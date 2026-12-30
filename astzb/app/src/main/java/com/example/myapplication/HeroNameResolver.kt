package com.example.myapplication

import android.content.Context
import org.json.JSONObject

object HeroNameResolver {
    private var loaded = false
    private val names = mutableMapOf<Long, String>()
    private val iconIds = mutableMapOf<Long, Long>()
    private val bestIconByName = mutableMapOf<String, Pair<Long, Int>>()
    /** heroId -> 兵种 as 1 弓 / 2 步 / 3 骑, 0 when the config does not say. */
    private val troops = mutableMapOf<Long, Int>()
    private val countries = mutableMapOf<Long, String>()
    private val canonicalIds = mutableMapOf<Long, Long>()

    @Synchronized
    fun init(context: Context) {
        if (loaded) return
        loaded = true
        runCatching {
            context.assets.open("herocfg.json").bufferedReader(Charsets.UTF_8).use { reader ->
                val root = JSONObject(reader.readText())
                val keys = root.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val id = key.toLongOrNull() ?: continue
                    val obj = root.optJSONObject(key) ?: continue
                    val name = obj.optString("name", "")
                    if (name.isNotBlank()) {
                        names[id] = name
                    }
                    val iconId = obj.optLong("iconId", id)
                    if (iconId > 0L) {
                        iconIds[id] = iconId
                    }
                    // 兵种/阵营 live only here: battle reports carry a hero id and nothing else, so this
                    // table is what lets a battle-report lineup be checked against a packet's troop kinds.
                    val troop = when (obj.optString("type", "").trim()) {
                        "弓" -> 1
                        "步" -> 2
                        "骑" -> 3
                        else -> 0
                    }
                    if (troop > 0) troops[id] = troop
                    obj.optString("country", "").trim().takeIf { it.isNotEmpty() }
                        ?.let { countries[id] = it }
                    val quality = obj.optInt("quality", 0)
                    val canonicalId = obj.optLong("canonicalId", id).takeIf { it > 0L } ?: id
                    canonicalIds[id] = canonicalId
                    if (name.isNotBlank() && iconId > 0L) {
                        val current = bestIconByName[name]
                        if (current == null || quality > current.second) {
                            bestIconByName[name] = iconId to quality
                        }
                    }
                }
                HeroIdNormalizer.replace(canonicalIds)
            }
            PacketLogStore.add("武将名配置已加载：${names.size} 条")
        }.onFailure {
            PacketLogStore.add("未加载武将名配置，使用武将ID兜底：${it.message}")
        }
    }

    @Synchronized
    fun nameOf(heroId: Long): String {
        return names[heroId] ?: names[HeroIdNormalizer.normalize(heroId)] ?: "武将$heroId"
    }

    @Synchronized
    fun iconIdOf(heroId: Long): Long {
        return iconIds[heroId] ?: iconIds[HeroIdNormalizer.normalize(heroId)] ?: heroId
    }

    @Synchronized
    fun iconIdForName(name: String, fallback: Long): Long {
        return bestIconByName[name]?.first ?: fallback
    }

    /** 兵种 of one hero: 1 弓 / 2 步 / 3 骑, 0 when unknown. */
    @Synchronized
    fun troopOf(heroId: Long): Int =
        troops[heroId] ?: troops[HeroIdNormalizer.normalize(heroId)] ?: 0

    @Synchronized
    fun countryOf(heroId: Long): String =
        countries[heroId] ?: countries[HeroIdNormalizer.normalize(heroId)].orEmpty()
}
