package com.devimpact.gamestudio.core

import kotlin.math.*

/** CPU-side RGBA8 texture owned by the material authoring pipeline. */
data class TextureImageRgba8(val width: Int, val height: Int, val pixels: ByteArray) {
    init {
        require(width in 1..MAX_DIMENSION && height in 1..MAX_DIMENSION) { "Texture dimensions must be between 1 and $MAX_DIMENSION." }
        require(pixels.size == Math.multiplyExact(Math.multiplyExact(width, height), 4)) {
            "RGBA8 pixel buffer size does not match texture dimensions."
        }
    }

    fun pixel(x: Int, y: Int): IntArray {
        require(x in 0 until width && y in 0 until height)
        val offset = (y * width + x) * 4
        return IntArray(4) { pixels[offset + it].toInt() and 255 }
    }

    fun fill(red: Int, green: Int, blue: Int, alpha: Int = 255): TextureImageRgba8 {
        val color = byteArrayOf(red.channel(), green.channel(), blue.channel(), alpha.channel())
        val output = ByteArray(pixels.size)
        for (offset in output.indices step 4) color.copyInto(output, offset)
        return copy(pixels = output)
    }

    /** Paints a soft-edged circular brush into the real RGBA pixel buffer. */
    fun paint(
        centerX: Float,
        centerY: Float,
        radius: Float,
        red: Int,
        green: Int,
        blue: Int,
        opacity: Float = 1f
    ): TextureImageRgba8 {
        require(centerX.isFinite() && centerY.isFinite() && radius.isFinite() && radius > 0f)
        require(opacity.isFinite() && opacity in 0f..1f)
        val output = pixels.copyOf()
        val minX = floor(centerX - radius).toInt().coerceAtLeast(0)
        val maxX = ceil(centerX + radius).toInt().coerceAtMost(width - 1)
        val minY = floor(centerY - radius).toInt().coerceAtLeast(0)
        val maxY = ceil(centerY + radius).toInt().coerceAtMost(height - 1)
        for (y in minY..maxY) for (x in minX..maxX) {
            val distance = hypot(x + 0.5f - centerX, y + 0.5f - centerY)
            if (distance > radius) continue
            val falloff = (1f - distance / radius).coerceIn(0f, 1f)
            val amount = opacity * falloff
            val offset = (y * width + x) * 4
            val target = intArrayOf(red.channel().toInt() and 255, green.channel().toInt() and 255, blue.channel().toInt() and 255)
            for (channel in 0..2) {
                val old = output[offset + channel].toInt() and 255
                output[offset + channel] = (old + (target[channel] - old) * amount).roundToInt().toByte()
            }
        }
        return copy(pixels = output)
    }

    /** Applies brightness and contrast to RGB while preserving alpha. */
    fun adjust(brightness: Float = 0f, contrast: Float = 1f): TextureImageRgba8 {
        require(brightness.isFinite() && brightness in -1f..1f)
        require(contrast.isFinite() && contrast in 0f..4f)
        val output = pixels.copyOf()
        for (offset in output.indices step 4) for (channel in 0..2) {
            val value = (output[offset + channel].toInt() and 255) / 255f
            val adjusted = (((value - 0.5f) * contrast + 0.5f) + brightness).coerceIn(0f, 1f)
            output[offset + channel] = (adjusted * 255f).roundToInt().toByte()
        }
        return copy(pixels = output)
    }

    /** Generates a complete 2x box-filtered mip chain down to 1x1. */
    fun generateMipChain(): List<TextureImageRgba8> {
        val levels = mutableListOf(this)
        var current = this
        while (current.width > 1 || current.height > 1) {
            val nextWidth = (current.width / 2).coerceAtLeast(1)
            val nextHeight = (current.height / 2).coerceAtLeast(1)
            val output = ByteArray(nextWidth * nextHeight * 4)
            for (y in 0 until nextHeight) for (x in 0 until nextWidth) {
                val x0 = x * 2
                val y0 = y * 2
                val samples = listOf(
                    x0.coerceAtMost(current.width - 1) to y0.coerceAtMost(current.height - 1),
                    (x0 + 1).coerceAtMost(current.width - 1) to y0.coerceAtMost(current.height - 1),
                    x0.coerceAtMost(current.width - 1) to (y0 + 1).coerceAtMost(current.height - 1),
                    (x0 + 1).coerceAtMost(current.width - 1) to (y0 + 1).coerceAtMost(current.height - 1)
                )
                val destination = (y * nextWidth + x) * 4
                for (channel in 0..3) {
                    val sum = samples.sumOf { (sx, sy) ->
                        (current.pixels[(sy * current.width + sx) * 4 + channel].toInt() and 255).toLong()
                    }
                    output[destination + channel] = ((sum + 2L) / 4L).toByte()
                }
            }
            current = TextureImageRgba8(nextWidth, nextHeight, output)
            levels += current
        }
        return levels
    }

    companion object {
        const val MAX_DIMENSION = 8192
        fun create8k(red: Int = 128, green: Int = 128, blue: Int = 128, alpha: Int = 255): TextureImageRgba8 {
            val image = TextureImageRgba8(8192, 8192, ByteArray(8192 * 8192 * 4))
            return image.fill(red, green, blue, alpha)
        }
    }
}

private fun Int.channel(): Byte {
    require(this in 0..255) { "Color channels must be between 0 and 255." }
    return toByte()
}

/** A material texture's full mip chain, with level zero representing native resolution. */
data class TextureMipChain(val id: String, val levels: List<TextureImageRgba8>) {
    init {
        require(id.isNotBlank())
        require(levels.isNotEmpty())
        levels.forEachIndexed { index, image ->
            if (index > 0) {
                require(image.width == (levels[index - 1].width / 2).coerceAtLeast(1))
                require(image.height == (levels[index - 1].height / 2).coerceAtLeast(1))
            }
        }
    }
}

/**
 * Budgeted mip streaming cache. A request chooses the coarsest mip that still meets
 * the requested texel density; entries are evicted least-recently-used when over budget.
 * The loader is invoked only for the requested mip, allowing storage/network-backed loaders.
 */
class TextureStreamingManager(
    private val memoryBudgetBytes: Long,
    private val loader: (textureId: String, mipLevel: Int) -> TextureImageRgba8
) {
    data class ResidentMip(val textureId: String, val mipLevel: Int, val image: TextureImageRgba8, val byteSize: Long)
    data class Stats(val residentBytes: Long, val budgetBytes: Long, val residentMipCount: Int, val evictions: Long)

    private val lock = Any()
    private val resident = LinkedHashMap<Pair<String, Int>, ResidentMip>(16, 0.75f, true)
    private var residentBytes = 0L
    private var evictionCount = 0L

    init { require(memoryBudgetBytes > 0L) }

    /** screenPixelsPerTexturePixel selects a mip appropriate to projected on-screen size. */
    fun request(textureId: String, mipCount: Int, screenPixelsPerTexturePixel: Float): ResidentMip {
        require(textureId.isNotBlank())
        require(mipCount > 0)
        require(screenPixelsPerTexturePixel.isFinite() && screenPixelsPerTexturePixel > 0f)
        val mip = floor(log2(1f / screenPixelsPerTexturePixel).coerceAtLeast(0f))
            .toInt().coerceIn(0, mipCount - 1)
        val key = textureId to mip
        synchronized(lock) {
            resident[key]?.let { return it }
        }
        val loaded = loader(textureId, mip)
        val bytes = loaded.pixels.size.toLong()
        require(bytes <= memoryBudgetBytes) { "Requested mip requires $bytes bytes, exceeding texture budget $memoryBudgetBytes." }
        val entry = ResidentMip(textureId, mip, loaded, bytes)
        synchronized(lock) {
            resident[key]?.let { return it }
            while (residentBytes + bytes > memoryBudgetBytes && resident.isNotEmpty()) {
                val eldest = resident.entries.iterator().next()
                residentBytes -= eldest.value.byteSize
                resident.remove(eldest.key)
                evictionCount++
            }
            resident[key] = entry
            residentBytes += bytes
            return entry
        }
    }

    fun release(textureId: String) = synchronized(lock) {
        val keys = resident.keys.filter { it.first == textureId }
        keys.forEach { key -> residentBytes -= resident.remove(key)!!.byteSize }
    }

    fun clear() = synchronized(lock) {
        resident.clear()
        residentBytes = 0L
    }

    fun stats(): Stats = synchronized(lock) {
        Stats(residentBytes, memoryBudgetBytes, resident.size, evictionCount)
    }
}
