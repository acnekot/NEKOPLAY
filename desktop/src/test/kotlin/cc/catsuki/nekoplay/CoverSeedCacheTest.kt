package cc.catsuki.nekoplay

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CoverSeedCacheTest {
    @Test fun sharedLoadAndSeparateAlgorithms() = runBlocking {
        val cache = CoverSeedCache(2)
        var calls = 0
        val result = List(8) { async { cache.get("a", 0) { calls++; delay(10); 42 } } }.awaitAll()
        assertEquals(List(8) { 42 }, result)
        assertEquals(1, calls)
        assertEquals(43, cache.get("a", 1) { 43 })
        assertEquals(42, cache.get("a", 0) { error("cache miss") })
        assertEquals(44, cache.get("b", 0) { 44 })
        assertEquals(45, cache.get("a", 1) { 45 })
    }

    @Test fun retryAfterFailure() = runBlocking {
        val cache = CoverSeedCache(2)
        assertNull(cache.get("a", 0) { null })
        assertEquals(12, cache.get("a", 0) { 12 })
    }
}
