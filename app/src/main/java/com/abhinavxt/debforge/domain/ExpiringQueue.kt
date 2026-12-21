package com.abhinavxt.debforge.domain

/** Items waiting for the app to be unlocked; ones older than [maxAgeMs] when it finally is are dropped. Main thread only. */
class ExpiringQueue<T>(private val maxAgeMs: Long = DEFAULT_MAX_AGE_MS) {
    private val items = mutableListOf<Pair<T, Long>>()

    fun add(item: T, nowMs: Long) { items += item to nowMs }

    fun clear() = items.clear()

    /** Everything still fresh at [nowMs], oldest first; the queue is emptied either way. */
    fun drain(nowMs: Long): List<T> {
        val fresh = items.filter { nowMs - it.second <= maxAgeMs }.map { it.first }
        items.clear()
        return fresh
    }

    companion object { const val DEFAULT_MAX_AGE_MS = 3 * 60_000L }
}
