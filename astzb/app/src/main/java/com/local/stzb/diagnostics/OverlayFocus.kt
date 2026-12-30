package com.local.stzb.diagnostics

/**
 * Which tile the player is looking at.
 *
 * `lastCoordinateWid` is what the user typed into the overlay filter.
 *
 * `lastTappedWid` is the important one: when a tile is opened in the game, the client sends a `21`
 * request whose body is `[row,col]` of that tile (captured 2026-12-10: `[822,1167]`, `[820,1168]`,
 * `[819,1167]` ... while tapping around). That is how "点开一格看敌军" works with no typing at all.
 */
object OverlayFocus {
    @Volatile
    var lastCoordinateWid: Int = 0

    @Volatile
    var lastFilterText: String = ""

    @Volatile
    var lastTappedWid: Int = 0

    /**
     * When the player **changed** the selected tile (epoch seconds) — bumped only when [lastTappedWid] changes.
     *
     * This is the "an action happened" clock that decides whether a tap may take the centre away from a typed
     * coordinate. It must not move when the client re-sends `21` for the tile that is already selected: the
     * client does that on its own (returning to the game, refreshing the cell panel), and treating a re-send as
     * a new tap is what wiped a pasted coordinate a second after it was pasted.
     */
    @Volatile
    var lastTappedAt: Long = 0L

    /** When `21` for [lastTappedWid] was last seen — keep-alive, not an action. Drives the 5-minute expiry. */
    @Volatile
    var lastTappedSeenAt: Long = 0L

    /**
     * The clicked-cell detail that came back for the tile we just opened.
     *
     * Opening a tile sends `21 [row,col]` and the server answers with the whole cell:
     * `["瞭望塔","超爆遊龍弓","炸天丨满江红","",150,150,…]` — name, owner, union, durability. Captured on
     * 2026-12-11 for a plain land (`["","承影丨夜伴月",…,100,100]`), a fort (`["广平要塞1",…,201,325]`) and a
     * watchtower (`["瞭望塔",…,150,150]`), so the three are distinguishable.
     */
    @Volatile
    var tileWid: Int = 0

    @Volatile
    var tileName: String = ""

    @Volatile
    var tileOwner: String = ""

    @Volatile
    var tileUnion: String = ""

    @Volatile
    var tileDurability: Int = 0

    @Volatile
    var tileDurabilityMax: Int = 0

    @Volatile
    var tileAt: Long = 0L

    /**
     * Attach one `21` response to the tile the user just opened. The response itself carries no wid, so it is
     * bound to the last tap when that tap is recent — otherwise a broadcast 21 would claim a coordinate it
     * does not describe.
     */
    @Synchronized
    fun rememberTileDetail(
        name: String,
        owner: String,
        union: String,
        durability: Int,
        durabilityMax: Int,
        nowSeconds: Long = System.currentTimeMillis() / 1000,
    ) {
        if (lastTappedWid <= 0 || nowSeconds - lastTappedSeenAt > TAPPED_TTL_SECONDS) return
        tileWid = lastTappedWid
        tileName = name.trim()
        tileOwner = owner.trim()
        tileUnion = union.trim()
        tileDurability = durability
        tileDurabilityMax = durabilityMax
        tileAt = nowSeconds
    }

    fun clearTileDetail() {
        tileWid = 0
        tileName = ""
        tileOwner = ""
        tileUnion = ""
        tileDurability = 0
        tileDurabilityMax = 0
        tileAt = 0L
    }

    /**
     * How long a tapped tile stays the centre. Five minutes: long enough to keep checking the same fight,
     * short enough that the panel never shows half-hour-old armies as if they were still here.
     */
    const val TAPPED_TTL_SECONDS = 5 * 60L

    /**
     * `[822,1167]` -> 8221167. Returns 0 when the body is not a tile coordinate.
     *
     * Only a **change** of tile counts as the player's action ([lastTappedAt]); every `21` for the tile that is
     * already selected merely keeps it alive ([lastTappedSeenAt]). See [lastTappedAt] for why that distinction
     * is what makes a pasted coordinate survive.
     */
    fun rememberTappedTile(
        body: String,
        nowSeconds: Long = System.currentTimeMillis() / 1000,
    ): Int {
        val numbers = Regex("-?\\d+").findAll(body.take(40))
            .mapNotNull { it.value.toIntOrNull() }
            .toList()
        if (numbers.size != 2) return 0
        val row = numbers[0]
        val column = numbers[1]
        if (row !in 1..9999 || column !in 1..9999) return 0
        val wid = row * 10_000 + column
        if (wid != lastTappedWid) {
            lastTappedWid = wid
            lastTappedAt = nowSeconds
        }
        lastTappedSeenAt = nowSeconds
        return wid
    }

    /** Forget the selected tile entirely (test teardown, and when the 5-minute window lapses). */
    fun clearTappedTile() {
        lastTappedWid = 0
        lastTappedAt = 0L
        lastTappedSeenAt = 0L
    }
}
