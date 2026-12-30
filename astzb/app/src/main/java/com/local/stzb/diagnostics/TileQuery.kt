package com.local.stzb.diagnostics

/**
 * The tile the client is asking the **server** about right now (`5042 [wid]`).
 *
 * Opening a tile with armies in the game sends `CMD 5042` (`RequestArmyAssistData`) and the reply is
 * `[{armyId: <32-field army tuple>}, …]` — the same tuple the world-scene slot 6 carries, i.e. the
 * complete army rows for that tile. The reply has no id of its own, so it is attributed to the most
 * recent uplink query; that is exactly the attribution the reference client gets for free by sending
 * the request itself (`enemy_garrison.go:12-30`, which also notes the protocol has no request id).
 */
object TileQuery {
    /** Wid of the last `5042 [wid]` the real client sent, 0 when none. */
    @Volatile
    var lastWid: Int = 0

    @Volatile
    var lastAt: Long = 0L

    /** How long a reply may be attributed to the query: these answers come back in well under a second. */
    const val TTL_SECONDS = 15L

    fun remember(wid: Int, nowSeconds: Long = System.currentTimeMillis() / 1000) {
        if (wid <= 0) return
        lastWid = wid
        lastAt = nowSeconds
    }

    /** The wid of a `5042` request body (`[5000600]`), or 0 when the body is not a tile query. */
    fun rememberRequest(body: String, nowSeconds: Long = System.currentTimeMillis() / 1000): Int {
        val wid = Regex("\\d+").find(body.take(40))?.value?.toIntOrNull() ?: 0
        if (wid <= 0 || wid / 10_000 !in 1..9999 || wid % 10_000 !in 1..9999) return 0
        remember(wid, nowSeconds)
        return wid
    }

    fun recentWid(nowSeconds: Long = System.currentTimeMillis() / 1000): Int? {
        if (lastWid <= 0 || lastAt <= 0L) return null
        if (nowSeconds - lastAt > TTL_SECONDS) return null
        return lastWid
    }

    fun clear() {
        lastWid = 0
        lastAt = 0L
    }
}
