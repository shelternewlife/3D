package com.devimpact.gamestudio.desktop

import org.junit.Assert.*
import org.junit.Test

class DesktopGraphicsResourceManagerTest {
    @Test fun textureCacheReusesContentAndSamplerAndAccountsForLruEviction() {
        val deleted = mutableListOf<Int>()
        val cache = DesktopTextureCache(10L, deleted::add)
        var uploads = 0
        val first = cache.getOrUpload(byteArrayOf(1, 2), "linear", 6L) { ++uploads }
        val same = cache.getOrUpload(byteArrayOf(1, 2), "linear", 6L) { ++uploads }
        assertEquals(first, same)
        assertEquals(1, uploads)
        cache.getOrUpload(byteArrayOf(3, 4), "linear", 6L) { ++uploads }
        assertEquals(listOf(first), deleted)
        assertEquals(1, cache.snapshot().first)
        assertEquals(6L, cache.snapshot().second)
        cache.clear()
        assertEquals(0, cache.snapshot().first)
        assertEquals(0L, cache.snapshot().second)
    }

    @Test fun samplerStateIsPartOfTextureIdentity() {
        val cache = DesktopTextureCache(100L) {}
        var uploads = 0
        val a = cache.getOrUpload(byteArrayOf(9), "linear-repeat", 4L) { ++uploads }
        val b = cache.getOrUpload(byteArrayOf(9), "nearest-clamp", 4L) { ++uploads }
        assertNotEquals(a, b)
        assertEquals(2, uploads)
    }
}
