package com.birkneo.Renai.data.web

/** Small synchronized access-order cache with both age and entry-count limits. */
internal class BoundedTtlCache<K : Any, V : Any>(
    private val maxEntries: Int,
    private val ttlMillis: Long,
    private val clockMillis: () -> Long = System::currentTimeMillis
) {
    private data class Entry<V>(val storedAtMillis: Long, val value: V)

    private val entries = LinkedHashMap<K, Entry<V>>(16, 0.75f, true)

    init {
        require(maxEntries > 0) { "Cache capacity must be positive." }
        require(ttlMillis > 0L) { "Cache lifetime must be positive." }
    }

    @Synchronized
    fun get(key: K): V? {
        val now = clockMillis()
        removeExpired(now)
        return entries[key]?.value
    }

    @Synchronized
    fun put(key: K, value: V) {
        val now = clockMillis()
        removeExpired(now)
        entries[key] = Entry(now, value)
        while (entries.size > maxEntries) {
            val oldest = entries.entries.iterator()
            if (!oldest.hasNext()) break
            oldest.next()
            oldest.remove()
        }
    }

    @Synchronized
    fun size(): Int {
        removeExpired(clockMillis())
        return entries.size
    }

    @Synchronized
    fun clear() {
        entries.clear()
    }

    private fun removeExpired(now: Long) {
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next().value
            if (now - entry.storedAtMillis >= ttlMillis) iterator.remove()
        }
    }
}
