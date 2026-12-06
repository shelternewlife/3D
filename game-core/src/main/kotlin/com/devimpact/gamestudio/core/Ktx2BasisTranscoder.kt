package com.devimpact.gamestudio.core

import com.badlogic.gdx.utils.SharedLibraryLoader
import com.crashinvaders.basisu.wrapper.BasisuTranscoderTextureFormat
import com.crashinvaders.basisu.wrapper.BasisuWrapper
import java.nio.ByteBuffer

data class Ktx2RgbaImage(val width: Int, val height: Int, val pixels: ByteArray)
data class Ktx2CompressedLevel(val width: Int, val height: Int, val blocks: ByteArray)
data class Ktx2CompressedTexture(
    val width: Int,
    val height: Int,
    val hasAlpha: Boolean,
    val levels: List<Ktx2CompressedLevel>,
    val glInternalFormat: Int
)

object Ktx2BasisTranscoder {
    private const val NATIVE_LIBRARY = "gdx-basis-universal"
    const val GL_COMPRESSED_RGBA8_ETC2_EAC = 0x9278
    const val GL_COMPRESSED_RGB8_ETC2 = 0x9274
    private val loadLock = Any()
    @Volatile private var nativeLoaded = false

    fun isKtx2(bytes: ByteArray): Boolean =
        bytes.size >= 12 && bytes[0] == 0xAB.toByte() &&
            bytes[1] == 0x4B.toByte() && bytes[2] == 0x54.toByte() &&
            bytes[3] == 0x58.toByte() && bytes[4] == 0x20.toByte() &&
            bytes[5] == 0x32.toByte() && bytes[6] == 0x30.toByte() &&
            bytes[7] == 0xBB.toByte() && bytes[8] == 0x0D.toByte() &&
            bytes[9] == 0x0A.toByte() && bytes[10] == 0x1A.toByte() &&
            bytes[11] == 0x0A.toByte()

    /** ETC2 block-compressed mip chain; no RGBA expansion or generated mipmaps. */
    fun transcodeEtc2(bytes: ByteArray): Ktx2CompressedTexture {
        require(isKtx2(bytes)) { "Texture payload is not a KTX2 file." }
        ensureNativeLoaded()
        val encoded = ByteBuffer.allocateDirect(bytes.size).apply { put(bytes); flip() }
        val info = BasisuWrapper.ktx2GetFileInfo(encoded)
        try {
            require(info.getTotalLayers() <= 1) {
                "This material path requires a single-layer KTX2 image; array layers need a texture-array binding."
            }
            val count = info.getTotalMipmapLevels()
            require(count > 0) { "KTX2 file contains no mip levels." }
            val alpha = info.hasAlpha()
            val format = if (alpha) BasisuTranscoderTextureFormat.ETC2_RGBA else BasisuTranscoderTextureFormat.ETC1_RGB
            val levels = ArrayList<Ktx2CompressedLevel>(count)
            for (level in 0 until count) {
                val levelInfo = BasisuWrapper.ktx2GetImageLevelInfo(encoded, 0, level)
                try {
                    val width = levelInfo.getOrigWidth()
                    val height = levelInfo.getOrigHeight()
                    val physicalWidth = levelInfo.getWidth()
                    val physicalHeight = levelInfo.getHeight()
                    require(width > 0 && height > 0 && physicalWidth >= width && physicalHeight >= height) {
                        "KTX2 mip level $level has invalid dimensions."
                    }
                    val blockBytes = if (alpha) 16 else 8
                    val expected = ((physicalWidth + 3) / 4) * ((physicalHeight + 3) / 4) * blockBytes
                    val data = BasisuWrapper.ktx2Transcode(encoded, 0, level, format)
                        ?: error("Basis Universal failed to transcode KTX2 mip level $level.")
                    try {
                        val source = data.duplicate().apply { position(0) }
                        require(source.remaining() >= expected) {
                            "Basis Universal returned a truncated ETC2 mip level $level."
                        }
                        val blocks = ByteArray(expected)
                        source.get(blocks)
                        levels += Ktx2CompressedLevel(width, height, blocks)
                    } finally {
                        BasisuWrapper.disposeNativeBuffer(data)
                    }
                } finally {
                    levelInfo.close()
                }
            }
            return Ktx2CompressedTexture(
                info.getImageWidth(), info.getImageHeight(), alpha, levels,
                if (alpha) GL_COMPRESSED_RGBA8_ETC2_EAC else GL_COMPRESSED_RGB8_ETC2
            )
        } finally {
            info.close()
            BasisuWrapper.releaseEncodedData(encoded)
        }
    }

    /** Portable fallback for renderers without ETC2 compressed texture support. */
    fun decode(bytes: ByteArray): Ktx2RgbaImage {
        require(isKtx2(bytes)) { "Texture payload is not a KTX2 file." }
        ensureNativeLoaded()
        val encoded = ByteBuffer.allocateDirect(bytes.size).apply { put(bytes); flip() }
        val info = BasisuWrapper.ktx2GetFileInfo(encoded)
        try {
            require(info.getTotalLayers() <= 1) { "KTX2 arrays require a texture-array target." }
            val levelInfo = BasisuWrapper.ktx2GetImageLevelInfo(encoded, 0, 0)
            try {
                val width = levelInfo.getOrigWidth()
                val height = levelInfo.getOrigHeight()
                val physicalWidth = levelInfo.getWidth()
                val physicalHeight = levelInfo.getHeight()
                val expected = Math.multiplyExact(Math.multiplyExact(width, height), 4)
                val physicalBytes = Math.multiplyExact(Math.multiplyExact(physicalWidth, physicalHeight), 4)
                val data = BasisuWrapper.ktx2Transcode(encoded, 0, 0, BasisuTranscoderTextureFormat.RGBA32)
                    ?: error("Basis Universal failed to transcode KTX2 to RGBA8.")
                try {
                    val source = data.duplicate().apply { position(0) }
                    require(source.remaining() >= expected) { "Truncated RGBA8 KTX2 payload." }
                    val pixels = ByteArray(expected)
                    if (physicalWidth != width && source.remaining() >= physicalBytes) {
                        for (row in 0 until height) {
                            source.position(row * physicalWidth * 4)
                            source.get(pixels, row * width * 4, width * 4)
                        }
                    } else source.get(pixels)
                    return Ktx2RgbaImage(width, height, pixels)
                } finally {
                    BasisuWrapper.disposeNativeBuffer(data)
                }
            } finally {
                levelInfo.close()
            }
        } finally {
            info.close()
            BasisuWrapper.releaseEncodedData(encoded)
        }
    }

    private fun ensureNativeLoaded() {
        if (nativeLoaded) return
        synchronized(loadLock) {
            if (!nativeLoaded) {
                SharedLibraryLoader().load(NATIVE_LIBRARY)
                nativeLoaded = true
            }
        }
    }
}
