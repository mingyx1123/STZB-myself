package com.local.stzb.sync

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The identity the server reported for this device.
 *
 * Season binding lives on the server (one invite code = one season). A device enrolled before seasons
 * existed has no season yet, in which case the UI asks the user once and the server pins it; after that
 * only an administrator can change it.
 */
object SessionInfo {
    private val mutableSeason = MutableStateFlow("")

    /** Observable so the UI can prompt as soon as the server says "no season". */
    val seasonFlow: StateFlow<String> = mutableSeason.asStateFlow()

    /** "device" or "static": how the caller authenticated. */
    @Volatile
    var kind: String = ""
        private set

    /** "admin" or "user": admins may set/change their own season. */
    @Volatile
    var role: String = ""
        private set

    @Volatile
    var deviceId: String = ""
        private set

    @Volatile
    var label: String = ""
        private set

    /** The season this device is pinned to; empty when the server did not pin one. */
    val season: String get() = mutableSeason.value

    /** Every season this device may read (one per activated pass). */
    val seasons: List<String> get() = mutableSeasons.value

    private val mutableSeasons = MutableStateFlow<List<String>>(emptyList())

    /** Observable season list, so the 我的 page can offer a switcher when there is more than one. */
    val seasonsFlow: StateFlow<List<String>> get() = mutableSeasons.asStateFlow()

    /** Pick which season syncs and uploads use. Selection is local; authorisation stays on the server. */
    @Synchronized
    fun select(season: String) {
        mutableSeason.value = season
    }

    @Synchronized
    fun updateSeasons(list: List<String>) {
        mutableSeasons.value = list
        if (mutableSeason.value !in list) {
            mutableSeason.value = list.firstOrNull().orEmpty()
        }
    }

    /** The season the current invite code grants, useful as a prompt default. */
    @Volatile
    var inviteSeason: String = ""
        private set

    /**
     * 本同盟 for the current season, set by the administrator on the pass.
     *
     * This is what the overlay's 全/友/敌 filter compares a team's alliance against: the alliance is a
     * group property, so it does not need the phone to know which character is signed in.
     */
    private val mutableUnionBySeason = MutableStateFlow<Map<String, String>>(emptyMap())

    val unionBySeasonFlow: StateFlow<Map<String, String>> get() = mutableUnionBySeason.asStateFlow()

    /** 本同盟 of the season this device currently reads; empty when the pass has none set. */
    fun union(): String =
        mutableUnionBySeason.value[mutableSeason.value].orEmpty()

    @Synchronized
    fun updateUnions(map: Map<String, String>) {
        mutableUnionBySeason.value = map.filterValues { it.isNotBlank() }
    }

    @Synchronized
    fun update(
        kind: String,
        role: String,
        deviceId: String,
        label: String,
        season: String,
        inviteSeason: String,
    ) {
        this.kind = kind
        this.role = role
        this.deviceId = deviceId
        this.label = label
        this.inviteSeason = inviteSeason
        mutableSeason.value = season
    }

    /**
     * Only an admin device both lacks a season and is allowed to set one.
     *
     * Ordinary devices are bound by their invite code, so they must never see a "type the season" box.
     */
    fun needsSeason(): Boolean = season.isBlank() && role == "admin"

    /** True when this device may change its season itself. */
    fun isAdmin(): Boolean = role == "admin"

    /** Human-readable season: pinned value first, then the invite's, then "未标注". */
    fun display(): String = season.ifBlank { inviteSeason.ifBlank { "未标注" } }
}
