package com.devimpact.gamestudio.core

import com.badlogic.gdx.utils.SharedLibraryLoader
import com.crashinvaders.basisu.wrapper.BasisuTranscoderTextureFormat
import com.crashinvaders.basisu.wrapper.BasisuWrapper
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class Ktx2RgbaImage(val width: Int, val height: Int, val pixels: ByteArray)
data class Ktx2CompressedLevel(val width: Int, val height: Int, val blocks: ByteArray)
data class Ktx2CompressedTexture(
    val width: Int,
    val height: Int,
    val hasAlpha: Boolean,
    val levels: List<Ktx2CompressedLevel>,
    val glInternalFormat: Int
)
data class Ktx2TextureContainer(
    val width: Int,
    val height: Int,
    val layerCount: Int,
    val faceCount: Int,
    val images: List<Ktx2CompressedTexture>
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
        require(bytes.size >= 40 && ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(36) == 1) {
            "A glTF sampler2D image must be a single-face KTX2 texture."
        }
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

    /** Transcodes every layer and cube face, preserving every supplied mip level. */
    fun transcodeEtc2Container(bytes: ByteArray): Ktx2TextureContainer {
        require(isKtx2(bytes) && bytes.size >= 48) { "Invalid KTX2 container." }
        ensureNativeLoaded()
        val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val declaredLayers = header.getInt(32).coerceAtLeast(0)
        val faces = header.getInt(36)
        require(faces == 1 || faces == 6) { "KTX2 supports only 2D images or six-face cubemaps in this runtime." }
        val layers = if (declaredLayers == 0) 1 else declaredLayers
        val encoded = ByteBuffer.allocateDirect(bytes.size).apply { put(bytes); flip() }
        val info = BasisuWrapper.ktx2GetFileInfo(encoded)
        try {
            val mipCount = info.getTotalMipmapLevels()
            require(mipCount > 0) { "KTX2 file contains no mip levels." }
            val alpha = info.hasAlpha()
            val outputFormat = if (alpha) BasisuTranscoderTextureFormat.ETC2_RGBA else BasisuTranscoderTextureFormat.ETC1_RGB
            val glFormat = if (alpha) GL_COMPRESSED_RGBA8_ETC2_EAC else GL_COMPRESSED_RGB8_ETC2
            val imageCount = Math.multiplyExact(layers, faces)
            val images = ArrayList<Ktx2CompressedTexture>(imageCount)
            for (imageIndex in 0 until imageCount) {
                val levels = ArrayList<Ktx2CompressedLevel>(mipCount)
                var imageWidth = 0
                var imageHeight = 0
                for (level in 0 until mipCount) {
                    val levelInfo = BasisuWrapper.ktx2GetImageLevelInfo(encoded, imageIndex, level)
                    try {
                        if (level == 0) {
                            require(levelInfo.getLayerIndex() == imageIndex / faces &&
                                levelInfo.getFaceIndex() == imageIndex % faces) {
                                "Basis Universal returned an unexpected KTX2 layer/face index."
                            }
                        }
                        val width = levelInfo.getOrigWidth()
                        val height = levelInfo.getOrigHeight()
                        val physicalWidth = levelInfo.getWidth()
                        val physicalHeight = levelInfo.getHeight()
                        require(width > 0 && height > 0 && physicalWidth >= width && physicalHeight >= height) {
                            "KTX2 image $imageIndex mip $level has invalid dimensions."
                        }
                        if (level == 0) { imageWidth = width; imageHeight = height }
                        val blockBytes = if (alpha) 16 else 8
                        val expected = ((physicalWidth + 3) / 4) * ((physicalHeight + 3) / 4) * blockBytes
                        val data = BasisuWrapper.ktx2Transcode(encoded, imageIndex, level, outputFormat)
                            ?: error("Basis Universal failed to transcode KTX2 image $imageIndex mip $level.")
                        try {
                            val source = data.duplicate().apply { position(0) }
                            require(source.remaining() >= expected) { "Truncated KTX2 image $imageIndex mip $level." }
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
                images += Ktx2CompressedTexture(imageWidth, imageHeight, alpha, levels, glFormat)
            }
            if (faces == 6) require(images.all { it.width == images.first().width && it.height == images.first().height && it.width == it.height }) {
                "KTX2 cubemap faces must be square and have matching dimensions."
            }
            return Ktx2TextureContainer(info.getImageWidth(), info.getImageHeight(), layers, faces, images)
        } finally {
            info.close()
            BasisuWrapper.releaseEncodedData(encoded)
        }
    }

    /** Portable fallback for renderers without ETC2 compressed texture support. */
    fun decode(bytes: ByteArray): Ktx2RgbaImage {
        require(isKtx2(bytes)) { "Texture payload is not a KTX2 file." }
        require(bytes.size >= 40 && ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getInt(36) == 1) {
            "A glTF sampler2D image must be a single-face KTX2 texture."
        }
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
