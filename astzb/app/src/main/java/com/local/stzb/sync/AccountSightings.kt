package com.local.stzb.sync

/**
 * Character names seen on this device, with how many times each was seen since the last upload.
 *
 * The phone deliberately does not aggregate over time: it keeps a small in-memory counter that is
 * flushed to the server, which owns the retention window and the "top 3 of the last 7 days" query.
 */
object AccountSightings {
    private val counts = LinkedHashMap<String, Int>()

    @Synchronized
    fun record(name: String) {
        val key = name.trim()
        if (key.isEmpty()) return
        counts[key] = (counts[key] ?: 0) + 1
        // Bound the buffer: a device that never uploads must not grow without limit.
        while (counts.size > MAX_NAMES) {
            val oldest = counts.keys.first()
            counts.remove(oldest)
        }
    }

    @Synchronized
    fun peek(): List<Pair<String, Int>> = counts.entries.map { it.key to it.value }

    @Synchronized
    fun clearSent(sent: List<Pair<String, Int>>) {
        for ((name, count) in sent) {
            val current = counts[name] ?: continue
            val remaining = current - count
            if (remaining <= 0) counts.remove(name) else counts[name] = remaining
        }
    }

    @Synchronized
    fun isEmpty(): Boolean = counts.isEmpty()

    private const val MAX_NAMES = 20
}
