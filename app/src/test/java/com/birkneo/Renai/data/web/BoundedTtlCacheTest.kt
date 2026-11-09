package com.birkneo.Renai.data.web

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BoundedTtlCacheTest {
    @Test
    fun evictsLeastRecentlyUsedEntriesWhenCapacityIsReached() {
        val cache = BoundedTtlCache<String, String>(maxEntries = 2, ttlMillis = 1_000)
        cache.put("first", "one")
        cache.put("second", "two")
        assertEquals("one", cache.get("first"))
        cache.put("third", "three")

        assertNull(cache.get("second"))
        assertEquals("one", cache.get("first"))
        assertEquals("three", cache.get("third"))
        assertEquals(2, cache.size())
    }

    @Test
    fun evictsEntriesAtTheTtlBoundary() {
        var now = 10L
        val cache = BoundedTtlCache<String, String>(
            maxEntries = 2,
            ttlMillis = 50,
            clockMillis = { now }
        )
        cache.put("page", "cached")
        now = 59L
        assertEquals("cached", cache.get("page"))
        now = 60L
        assertNull(cache.get("page"))
    }

    @Test
    fun replacingAnEntryRefreshesItsAgeAndLruPosition() {
        var now = 0L
        val cache = BoundedTtlCache<String, String>(
            maxEntries = 2,
            ttlMillis = 100,
            clockMillis = { now }
        )
        cache.put("first", "old")
        now = 20L
        cache.put("second", "two")
        now = 60L
        cache.put("first", "new")
        now = 70L
        cache.put("third", "three")

        assertNull(cache.get("second"))
        assertEquals("new", cache.get("first"))
        now = 160L

        assertNull(cache.get("first"))
    }
}
