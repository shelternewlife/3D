package com.devimpact.gamestudio.desktop

import org.lwjgl.opengl.GL15.*
import java.security.MessageDigest
import java.util.LinkedHashMap

data class GraphicsMemorySnapshot(
    val cachedTextureCount: Int,
    val estimatedTextureBytes: Long,
    val textureBudgetBytes: Long,
    val bufferCount: Int,
    val allocatedBufferBytes: Long
)

private data class TextureCacheKey(val digest: String, val samplerSignature: String)
private data class CachedTexture(val id: Int, val estimatedBytes: Long)

/** GL-thread-only texture cache with content-addressed keys, LRU eviction and an explicit VRAM estimate budget. */
internal class DesktopTextureCache(
    private val budgetBytes: Long = 256L * 1024L * 1024L,
    private val deleteTexture: (Int) -> Unit
) {
    private val entries = LinkedHashMap<TextureCacheKey, CachedTexture>(16, 0.75f, true)
    private var usedBytes = 0L

    init { require(budgetBytes > 0L) }

    fun getOrUpload(bytes: ByteArray, samplerSignature: String, estimatedBytes: Long, upload: () -> Int): Int {
        require(bytes.isNotEmpty() && samplerSignature.isNotBlank() && estimatedBytes > 0L)
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
        val key = TextureCacheKey(digest, samplerSignature)
        entries[key]?.let { return it.id }
        val id = upload()
        if (estimatedBytes > budgetBytes) return id
        while (usedBytes > budgetBytes - estimatedBytes && entries.isNotEmpty()) {
            val eldest = entries.entries.iterator().next()
            entries.remove(eldest.key)
            usedBytes -= eldest.value.estimatedBytes
            deleteTexture(eldest.value.id)
        }
        entries[key] = CachedTexture(id, estimatedBytes)
        usedBytes += estimatedBytes
        return id
    }

    fun snapshot() = Pair(entries.size, usedBytes)

    fun clear() {
        entries.values.forEach { deleteTexture(it.id) }
        entries.clear()
        usedBytes = 0L
    }
}

/** Reusable OpenGL buffer objects. All methods must run while the owning GL context is current. */
internal class DesktopGlBufferPool {
    private data class BufferEntry(val id: Int, var capacityBytes: Long)
    private val buffers = linkedMapOf<String, BufferEntry>()

    fun upload(key: String, target: Int, data: java.nio.ByteBuffer, usage: Int = GL_DYNAMIC_DRAW): Int {
        require(key.isNotBlank() && data.remaining() > 0)
        val required = data.remaining().toLong()
        val entry = buffers[key] ?: BufferEntry(glGenBuffers(), 0L).also { buffers[key] = it }
        glBindBuffer(target, entry.id)
        if (required > entry.capacityBytes) {
            val grown = maxOf(required, maxOf(256L, entry.capacityBytes * 2L))
            glBufferData(target, grown, usage)
            entry.capacityBytes = grown
        }
        glBufferSubData(target, 0L, data)
        glBindBuffer(target, 0)
        return entry.id
    }

    fun release(key: String): Boolean {
        val entry = buffers.remove(key) ?: return false
        glDeleteBuffers(entry.id)
        return true
    }

    fun dispose() {
        buffers.values.forEach { glDeleteBuffers(it.id) }
        buffers.clear()
    }

    fun allocatedBytes(): Long = buffers.values.sumOf { it.capacityBytes }
    fun count(): Int = buffers.size
}
