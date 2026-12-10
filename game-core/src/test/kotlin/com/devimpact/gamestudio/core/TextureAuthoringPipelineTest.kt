package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class TextureAuthoringPipelineTest {
    @Test fun brushChangesOnlyPixelsInsideItsRadius() {
        val base = TextureImageRgba8(5, 5, ByteArray(5 * 5 * 4))
        val painted = base.paint(2.5f, 2.5f, 1.5f, 255, 40, 20)
        assertTrue(painted.pixel(2, 2)[0] > 0)
        assertEquals(0, painted.pixel(0, 0)[0])
        assertEquals(0, base.pixel(2, 2)[0])
    }

    @Test fun colorAdjustPreservesAlphaAndMipChainReachesOneByOne() {
        val image = TextureImageRgba8(4, 4, ByteArray(4 * 4 * 4) { index ->
            if (index % 4 == 3) 255.toByte() else 64.toByte()
        })
        val adjusted = image.adjust(brightness = 0.2f, contrast = 1.2f)
        assertEquals(255, adjusted.pixel(0, 0)[3])
        val mips = adjusted.generateMipChain()
        assertEquals(listOf(4, 2, 1), mips.map { it.width })
        assertEquals(1, mips.last().height)
    }

    @Test fun streamingChoosesMipAndEvictsLeastRecentlyUsed() {
        val loads = mutableListOf<Pair<String, Int>>()
        val manager = TextureStreamingManager(4L * 4L * 4L * 2L) { id, mip ->
            loads += id to mip
            val size = (4 shr mip).coerceAtLeast(1)
            TextureImageRgba8(size, size, ByteArray(size * size * 4))
        }
        val first = manager.request("skin", mipCount = 3, screenPixelsPerTexturePixel = 1f)
        assertEquals(0, first.mipLevel)
        manager.request("armor", mipCount = 3, screenPixelsPerTexturePixel = 1f)
        assertEquals(1, manager.stats().residentMipCount)
        assertEquals(1L, manager.stats().evictions)
        assertEquals(listOf("skin" to 0, "armor" to 0), loads)
    }

    @Test fun releaseReturnsMemoryToBudget() {
        val manager = TextureStreamingManager(1024) { _, _ -> TextureImageRgba8(4, 4, ByteArray(64)) }
        manager.request("albedo", 1, 1f)
        manager.release("albedo")
        assertEquals(0L, manager.stats().residentBytes)
        assertEquals(0, manager.stats().residentMipCount)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTexturesLargerThanEightK() {
        TextureImageRgba8(8193, 1, ByteArray(8193 * 4))
    }
}
