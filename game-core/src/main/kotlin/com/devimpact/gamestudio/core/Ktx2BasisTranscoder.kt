package com.devimpact.gamestudio.core

import com.badlogic.gdx.utils.SharedLibraryLoader
import com.crashinvaders.basisu.wrapper.BasisuTranscoderTextureFormat
import com.crashinvaders.basisu.wrapper.BasisuWrapper
import java.nio.ByteBuffer

/** Decodes BasisLZ/ETC1S and UASTC KTX2 payloads to portable RGBA8 pixels. */
data class Ktx2RgbaImage(val width: Int, val height: Int, val pixels: ByteArray)

object Ktx2BasisTranscoder {
    private const val NATIVE_LIBRARY = "gdx-basis-universal"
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

    fun decode(bytes: ByteArray): Ktx2RgbaImage {
        require(isKtx2(bytes)) { "Texture payload is not a KTX2 file." }
        ensureNativeLoaded()
        val encoded = ByteBuffer.allocateDirect(bytes.size)
        encoded.put(bytes).flip()
        val fileInfo = BasisuWrapper.ktx2GetFileInfo(encoded)
        try {
            require(fileInfo.getTotalLayers() <= 1) {
                "KTX2 texture arrays are not valid for a glTF TEXTURE_2D slot."
            }
            require(fileInfo.getTotalMipmapLevels() > 0) { "KTX2 file contains no mip levels." }
            val levelInfo = BasisuWrapper.ktx2GetImageLevelInfo(encoded, 0, 0)
            try {
                val width = levelInfo.getOrigWidth()
                val height = levelInfo.getOrigHeight()
                val physicalWidth = levelInfo.getWidth()
                val physicalHeight = levelInfo.getHeight()
                require(width > 0 && height > 0 && physicalWidth >= width && physicalHeight >= height) {
                    "KTX2 image dimensions are invalid."
                }
                val expectedBytes = Math.multiplyExact(Math.multiplyExact(width, height), 4)
                val physicalBytes = Math.multiplyExact(Math.multiplyExact(physicalWidth, physicalHeight), 4)
                val transcoded = BasisuWrapper.ktx2Transcode(
                    encoded, 0, 0, BasisuTranscoderTextureFormat.RGBA32
                ) ?: error("Basis Universal failed to transcode the KTX2 image.")
                try {
                    val source = transcoded.duplicate()
                    source.position(0)
                    require(source.remaining() >= expectedBytes) {
                        "Basis Universal returned a truncated RGBA8 image."
                    }
                    val pixels = ByteArray(expectedBytes)
                    if (physicalWidth != width && source.remaining() >= physicalBytes) {
                        for (row in 0 until height) {
                            source.position(row * physicalWidth * 4)
                            source.get(pixels, row * width * 4, width * 4)
                        }
                    } else {
                        source.get(pixels)
                    }
                    return Ktx2RgbaImage(width, height, pixels)
                } finally {
                    BasisuWrapper.disposeNativeBuffer(transcoded)
                }
            } finally {
                levelInfo.close()
            }
        } finally {
            fileInfo.close()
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
