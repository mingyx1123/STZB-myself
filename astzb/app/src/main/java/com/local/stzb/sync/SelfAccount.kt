package com.local.stzb.sync

/**
 * The character signed in on this device, worked out from two things we can actually see.
 *
 * 1. `Tb_user_*` rows (90005) are *our own* user records — resources, main city, boot counters, red
 *    dots. Their first data field is an id that belongs to us: the world player id for most of them,
 *    the main-city wid for `Tb_user_city`. Verified against two devices: V2338A is 11686 on every
 *    session, PLK110 is 11678, so it is an account property, not a per-packet slot number.
 * 2. The world-scene user table (5026/5028 slot 1) is keyed by that same world player id and carries
 *    the name and alliance. Over 17 captures and 166 players the key and the name are one-to-one:
 *    no key ever showed two names, and no name ever showed two keys. So a key match cannot land on
 *    somebody else; the main-city wid gives a second, independent field to agree with.
 *
 * Two rules, both learned the hard way:
 * * nothing else may claim to be "me" — msg 21 turned out to be the clicked-cell detail, so its first
 *   field is a landmark ("广平要塞"), not a character;
 * * the value lives only as long as the process. Playing a branch alliance (分盟/二盟) for one evening
 *   must not rewrite the alliance an administrator put on the pass, so closing the app restores it.
 */
object SelfAccount {
    private const val MAX_UNION = 32
    private const val MAX_OWN_IDS = 32

    /** Ids that provably belong to this device's account (world player id or main-city wid). */
    private val ownIds = LinkedHashSet<Long>()

    @Volatile
    var userId: Long = 0L
        private set

    @Volatile
    var name: String = ""
        private set

    /** Last alliance seen for this process; empty means "fall back to the pass's 本同盟". */
    @Volatile
    var unionName: String = ""
        private set

    @Volatile
    var observedAt: Long = 0L
        private set

    /**
     * Our own main city cell (`Tb_user_city` row, e.g. 7921118 = 792,1118), 0 until captured.
     *
     * The client never asks its server about the player's own tiles, so tapping one produces no `21` and the
     * panel cannot know the coordinate. The main city is the one own cell we can name, so it gets a shortcut.
     */
    @Volatile
    var mainCityWid: Int = 0
        private set

    /** Called with the wid from a `Tb_user_city` row. Returns true when it changed. */
    @Synchronized
    fun noteMainCityWid(wid: Int): Boolean {
        if (wid <= 0 || wid == mainCityWid) return false
        mainCityWid = wid
        return true
    }

    val known: Boolean get() = name.isNotBlank()

    /** Remember one id from a `Tb_user_*` row. Returns true when the account changed. */
    @Synchronized
    fun noteOwnId(id: Long): Boolean {
        if (id <= 0L) return false
        val changed = id != userId
        ownIds.add(id)
        while (ownIds.size > MAX_OWN_IDS) ownIds.remove(ownIds.first())
        return changed
    }

    @Synchronized
    fun isOwnId(id: Long): Boolean = id > 0L && ownIds.contains(id)

    /**
     * One entry of the world-scene user table. Only the entry whose key *or* main-city wid is one of
     * our own ids is accepted; everything else is somebody else's city and is ignored.
     *
     * Returns true when this identified the account (or changed it).
     */
    @Synchronized
    fun observeSceneEntry(key: Long, mainCityWid: Long, name: String, unionName: String): Boolean {
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return false
        val mine = isOwnId(key) || isOwnId(mainCityWid)
        if (!mine) return false
        val cleanUnion = unionName.trim().take(MAX_UNION)
        val changed = userId != key || this.name != cleanName
        if (key > 0L) userId = key
        this.name = cleanName
        if (cleanUnion.isNotBlank()) this.unionName = cleanUnion
        observedAt = System.currentTimeMillis() / 1000
        // One sighting per change: replaying the same packet must not inflate the 7-day count.
        if (changed) AccountSightings.record(cleanName)
        return changed
    }

    /** A different account signed in: forget everything so the pass value is used again. */
    @Synchronized
    fun reset() {
        ownIds.clear()
        userId = 0L
        name = ""
        unionName = ""
        observedAt = 0L
    }
}
