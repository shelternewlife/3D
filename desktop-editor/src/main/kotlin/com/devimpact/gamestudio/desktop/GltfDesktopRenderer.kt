package com.devimpact.gamestudio.desktop

import com.devimpact.gamestudio.core.GltfMaterial
import com.devimpact.gamestudio.core.GltfModel
import com.devimpact.gamestudio.core.GltfPrimitive
import com.devimpact.gamestudio.core.GltfSkinning
import com.devimpact.gamestudio.core.Ktx2BasisTranscoder
import com.devimpact.gamestudio.core.GltfTextureBinding
import org.lwjgl.opengl.GL
import org.lwjgl.system.MemoryUtil.memAddress
import org.lwjgl.opengl.GL13.glCompressedTexImage2D
import org.lwjgl.opengl.GL13.glCompressedTexImage3D
import org.lwjgl.opengl.GL13.GL_TEXTURE_CUBE_MAP
import org.lwjgl.opengl.GL13.GL_TEXTURE_CUBE_MAP_POSITIVE_X
import org.lwjgl.opengl.GL30.GL_TEXTURE_2D_ARRAY
import org.lwjgl.opengl.GL11.*
import org.lwjgl.opengl.GL13.*
import org.lwjgl.opengl.GL15.glBeginQuery
import org.lwjgl.opengl.GL15.glDeleteQueries
import org.lwjgl.opengl.GL15.glEndQuery
import org.lwjgl.opengl.GL15.glGenQueries
import org.lwjgl.opengl.GL15.glGetQueryObjecti
import org.lwjgl.opengl.GL15.GL_QUERY_RESULT
import org.lwjgl.opengl.GL15.GL_QUERY_RESULT_AVAILABLE
import org.lwjgl.opengl.GL33.GL_TIME_ELAPSED
import org.lwjgl.opengl.GL33.glGetQueryObjectui64
import org.lwjgl.opengl.GL12.GL_CLAMP_TO_EDGE
import org.lwjgl.opengl.GL12.GL_TEXTURE_MAX_LEVEL
import org.lwjgl.opengl.GL12.GL_TEXTURE_WRAP_R
import org.lwjgl.opengl.GL30.glGenerateMipmap
import org.lwjgl.opengl.EXTTextureFilterAnisotropic.GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT
import org.lwjgl.opengl.EXTTextureFilterAnisotropic.GL_TEXTURE_MAX_ANISOTROPY_EXT
import org.lwjgl.opengl.GL14.GL_MIRRORED_REPEAT
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.imageio.ImageIO
import java.util.IdentityHashMap

/** Uploads imported glTF geometry and embedded/external images to the desktop OpenGL context. */
internal class GltfDesktopRenderer {
    private val textureCache = DesktopTextureCache(deleteTexture = ::glDeleteTextures)
    private val meshBuffers = DesktopGlBufferPool()
    private val materialTextures = mutableMapOf<String, Int>()
    private val externalTextureIds = mutableSetOf<Int>()
    private val gpuMorphTextures = IdentityHashMap<GltfPrimitive, Pair<Int, Int>>()
    private var gpuJointPaletteTexture = 0
    private var gpuJointPaletteHash = 0
    private var gpuJointPaletteCount = 0
    private val pbrPipeline = GlslPbrPipeline()
    private val gpuQueries = IntArray(3)
    private val gpuQueryPending = BooleanArray(3)
    private var gpuQueryCursor = 0
    @Volatile private var lastGpuFrameNanos = 0L
    private val gpuFrameBudgetNanos = 16_666_667L

    /** Latest non-blocking GPU timer result; zero means timer queries are unavailable or not ready yet. */
    fun gpuFrameTimeNanos(): Long = lastGpuFrameNanos

    private fun beginGpuMeasurement(): Int? {
        if (!GL.getCapabilities().OpenGL33) return null
        if (gpuQueries[0] == 0) for (index in gpuQueries.indices) gpuQueries[index] = glGenQueries()
        gpuQueries.indices.forEach { index ->
            if (gpuQueryPending[index] && glGetQueryObjecti(gpuQueries[index], GL_QUERY_RESULT_AVAILABLE) != 0) {
                lastGpuFrameNanos = glGetQueryObjectui64(gpuQueries[index], GL_QUERY_RESULT).coerceAtLeast(0L)
                gpuQueryPending[index] = false
            }
        }
        val index = gpuQueryCursor
        if (gpuQueryPending[index]) return null
        gpuQueryCursor = (gpuQueryCursor + 1) % gpuQueries.size
        glBeginQuery(GL_TIME_ELAPSED, gpuQueries[index])
        gpuQueryPending[index] = true
        return index
    }

    private fun endGpuMeasurement(queryIndex: Int?) {
        if (queryIndex != null) glEndQuery(GL_TIME_ELAPSED)
    }

    fun setSkyLighting(snapshot: com.devimpact.gamestudio.core.EnvironmentLightingSnapshot) {
        pbrPipeline.setSkyLighting(snapshot)
    }

    fun setToneMapping(exposure: Float, mode: DesktopToneMappingMode) {
        pbrPipeline.setToneMapping(exposure, mode)
    }

    fun setIblEnabled(enabled: Boolean) {
        pbrPipeline.setIblEnabled(enabled)
    }

    fun setEnvironmentIntensity(intensity: Float) {
        pbrPipeline.setEnvironmentIntensity(intensity)
    }

    fun iblStatus(): DesktopIblProcessor.Status = pbrPipeline.iblStatus()

    fun hdrStatus(): String = pbrPipeline.hdrStatus()
    fun setHdrEnabled(enabled: Boolean) = pbrPipeline.setHdrEnabled(enabled)
    fun isHdrEnabled(): Boolean = pbrPipeline.isHdrEnabled()

    /** Uploads/reuses a named dynamic GPU buffer. The caller owns the key until releaseMeshBuffer(). */
    fun uploadMeshBuffer(key: String, target: Int, data: ByteBuffer, usage: Int = org.lwjgl.opengl.GL15.GL_DYNAMIC_DRAW): Int =
        meshBuffers.upload(key, target, data, usage)

    fun releaseMeshBuffer(key: String): Boolean = meshBuffers.release(key)

    /** Texture bytes are a conservative estimate; OpenGL does not expose portable exact VRAM accounting. */
    fun graphicsMemorySnapshot(): GraphicsMemorySnapshot {
        val textures = textureCache.snapshot()
        return GraphicsMemorySnapshot(textures.first, textures.second, 256L * 1024L * 1024L,
            meshBuffers.count(), meshBuffers.allocatedBytes())
    }

    private fun estimatedTextureBytes(bytes: ByteArray): Long =
        (bytes.size.toLong() * 4L).coerceAtLeast(1L)

    /** Loads a linear Radiance HDR environment for image-based lighting. Must be called on the GL thread. */
    fun loadEnvironmentHdr(file: java.io.File) { require(pbrPipeline.initialize()) { "GLSL PBR is unavailable on this GPU." }; pbrPipeline.loadEnvironmentHdr(file) }

    fun draw(
        model: GltfModel,
        elapsedSeconds: Float,
        primaryAnimation: Int = 0,
        secondaryAnimation: Int = -1,
        blendWeight: Float = 0f
    ) {
        val gpuQuery = beginGpuMeasurement()
        val pose = GltfSkinning.evaluate(model, elapsedSeconds, primaryAnimation, secondaryAnimation, blendWeight)
        val pbrReady = pbrPipeline.initialize()
        val primitivesByMesh = model.primitives.groupBy { it.meshIndex }
        val allowShadows = lastGpuFrameNanos == 0L || lastGpuFrameNanos <= gpuFrameBudgetNanos
        if (pbrReady && allowShadows && pbrPipeline.beginShadowPass()) {
            model.nodes.forEachIndexed { nodeIndex, node ->
                val meshIndex = node.meshIndex ?: return@forEachIndexed
                val matrix = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
                matrix.put(pose.worldMatrices[nodeIndex]).flip()
                glPushMatrix()
                glMultMatrixf(matrix)
                val palette = pose.skinMatrices(nodeIndex)
                primitivesByMesh[meshIndex].orEmpty().filter { it.material.alpha >= 0.999f }.forEach { primitive ->
                    val vertices = GltfSkinning.deformOnCpu(primitive.vertices, primitive.morphTargets, pose.morphWeights(nodeIndex), palette)
                    pbrPipeline.drawDepth(vertices, primitive.indices)
                }
                glPopMatrix()
            }
            pbrPipeline.endShadowPass()
        }
        val hdrActive = if (pbrReady) pbrPipeline.beginHdrScene() else false
        val drawOrder = model.nodes.indices.filter { model.nodes[it].meshIndex != null }.sortedWith(
            compareBy<Int> { index -> primitivesByMesh[model.nodes[index].meshIndex].orEmpty().any { it.material.alpha < 0.999f } }
                .thenByDescending { index -> pose.worldMatrices[index].getOrElse(14) { 0f } }
        )
        try {
            drawOrder.forEach { nodeIndex ->
                val node = model.nodes[nodeIndex]
                val meshIndex = node.meshIndex ?: return@forEach
                val matrix = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
                matrix.put(pose.worldMatrices[nodeIndex]).flip()
                glPushMatrix()
                glMultMatrixf(matrix)
                val palette = pose.skinMatrices(nodeIndex)
                primitivesByMesh[meshIndex].orEmpty().forEach { primitive ->
                    drawPrimitive(primitive, palette, pose.morphWeights(nodeIndex))
                }
                glPopMatrix()
            }
        } finally {
            if (hdrActive) pbrPipeline.endHdrScene()
        }
        endGpuMeasurement(gpuQuery)
    }

    fun dispose() {
        pbrPipeline.dispose()
        gpuQueries.filter { it != 0 }.forEach(::glDeleteQueries)
        gpuQueries.fill(0)
        gpuQueryPending.fill(false)
        textureCache.clear()
        meshBuffers.dispose()
        externalTextureIds.forEach(::glDeleteTextures)
        externalTextureIds.clear()
        gpuMorphTextures.clear()
        gpuJointPaletteTexture = 0
        gpuJointPaletteHash = 0
        gpuJointPaletteCount = 0
        materialTextures.clear()
    }

    /** Uploads a KTX2 2D texture array; the returned GL id is tracked for dispose(). */
    fun uploadKtx2TextureArray(bytes: ByteArray): Int {
        val caps = GL.getCapabilities()
        require(caps.OpenGL43 || caps.GL_ARB_ES3_compatibility) {
            "Desktop GPU does not expose ETC2 compressed texture support."
        }
        val container = Ktx2BasisTranscoder.transcodeEtc2Container(bytes)
        require(container.faceCount == 1 && container.layerCount > 1) { "KTX2 resource is not a 2D texture array." }
        val id = glGenTextures()
        glBindTexture(GL_TEXTURE_2D_ARRAY, id)
        val mipCount = container.images.first().levels.size
        glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_MIN_FILTER, if (mipCount > 1) GL_LINEAR_MIPMAP_LINEAR else GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_MAX_LEVEL, mipCount - 1)
        glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_WRAP_S, GL_REPEAT)
        glTexParameteri(GL_TEXTURE_2D_ARRAY, GL_TEXTURE_WRAP_T, GL_REPEAT)
        for (level in 0 until mipCount) {
            val mipLayers = container.images.map { it.levels[level] }
            val width = mipLayers.first().width; val height = mipLayers.first().height
            require(mipLayers.all { it.width == width && it.height == height }) { "KTX2 array mip dimensions differ between layers." }
            val size = mipLayers.sumOf { it.blocks.size }
            val data = ByteBuffer.allocateDirect(size)
            mipLayers.forEach { data.put(it.blocks) }
            data.flip()
            glCompressedTexImage3D(GL_TEXTURE_2D_ARRAY, level, container.images.first().glInternalFormat,
                width, height, container.layerCount, 0, size, memAddress(data))
        }
        glBindTexture(GL_TEXTURE_2D_ARRAY, 0)
        externalTextureIds += id
        return id
    }

    /** Uploads all six cubemap faces and all supplied mip levels. */
    /** Builds a cubemap from six separate KTX2 faces in +X,-X,+Y,-Y,+Z,-Z order. */
    fun uploadKtx2Cubemap(faces: List<ByteArray>): Int {
        val caps = GL.getCapabilities()
        require(caps.OpenGL43 || caps.GL_ARB_ES3_compatibility) {
            "Desktop GPU does not expose ETC2 compressed texture support."
        }
        require(faces.size == 6) { "A cubemap requires exactly six KTX2 face images." }
        val images = faces.map { Ktx2BasisTranscoder.transcodeEtc2(it) }
        val first = images.first()
        require(first.width == first.height && images.all {
            it.width == first.width && it.height == first.height && it.levels.size == first.levels.size
        }) { "Cubemap KTX2 faces must be square and have identical dimensions and mip counts." }
        val id = glGenTextures()
        glBindTexture(GL_TEXTURE_CUBE_MAP, id)
        glTexParameteri(GL_TEXTURE_CUBE_MAP, GL_TEXTURE_MIN_FILTER, if (first.levels.size > 1) GL_LINEAR_MIPMAP_LINEAR else GL_LINEAR)
        glTexParameteri(GL_TEXTURE_CUBE_MAP, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_CUBE_MAP, GL_TEXTURE_MAX_LEVEL, first.levels.size - 1)
        glTexParameteri(GL_TEXTURE_CUBE_MAP, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_CUBE_MAP, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_CUBE_MAP, GL_TEXTURE_WRAP_R, GL_CLAMP_TO_EDGE)
        images.forEachIndexed { face, image ->
            image.levels.forEachIndexed { level, mip ->
                val data = ByteBuffer.allocateDirect(mip.blocks.size).put(mip.blocks).apply { flip() }
                glCompressedTexImage2D(GL_TEXTURE_CUBE_MAP_POSITIVE_X + face, level, image.glInternalFormat,
                    mip.width, mip.height, 0, data.remaining(), memAddress(data))
            }
        }
        glBindTexture(GL_TEXTURE_CUBE_MAP, 0)
        externalTextureIds += id
        return id
    }


    private fun drawNode(model: GltfModel, nodeIndex: Int, elapsedSeconds: Float) {
        val node = model.nodes[nodeIndex]
        var tx = node.translation.x; var ty = node.translation.y; var tz = node.translation.z
        var sx = node.scale.x; var sy = node.scale.y; var sz = node.scale.z
        var q = node.rotation
        val animation = model.animations.firstOrNull()
        if (animation != null && animation.durationSeconds > 0f) {
            val time = elapsedSeconds % animation.durationSeconds
            animation.channels.filter { it.nodeIndex == nodeIndex }.forEach { channel ->
                val value = channel.sample(time)
                when (channel.path) {
                    "translation" -> { tx = value[0]; ty = value[1]; tz = value[2] }
                    "scale" -> { sx = value[0]; sy = value[1]; sz = value[2] }
                    "rotation" -> q = value
                }
            }
        }
        glPushMatrix()
        if (node.matrix != null) {
            val matrixBuffer = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
            matrixBuffer.put(node.matrix).flip()
            glMultMatrixf(matrixBuffer)
        } else {
            glTranslatef(tx, ty, tz)
            val angle = Math.toDegrees((2.0 * kotlin.math.acos(q[3].coerceIn(-1f, 1f))).toDouble()).toFloat()
            val axisLength = kotlin.math.sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2])
            if (axisLength > 0.00001f && angle.isFinite()) glRotatef(angle, q[0] / axisLength, q[1] / axisLength, q[2] / axisLength)
            glScalef(sx, sy, sz)
        }
        node.meshIndex?.let { meshIndex ->
            model.primitives.filter { it.meshIndex == meshIndex }.forEach { drawPrimitive(it) }
        }
        node.children.forEach { drawNode(model, it, elapsedSeconds) }
        glPopMatrix()
    }

    /** Uploads the current joint matrices and inverse-transpose normal matrices for vertex-shader skinning. */
    private fun ensureGpuJointPaletteTexture(palette: List<FloatArray>): Int {
        if (palette.isEmpty()) return 0
        if (palette.size > 256) return 0
        val hash = palette.fold(1) { acc, matrix -> 31 * acc + matrix.contentHashCode() }
        if (hash == gpuJointPaletteHash && palette.size == gpuJointPaletteCount && gpuJointPaletteTexture != 0) {
            return gpuJointPaletteTexture
        }
        val maximumTextureSize = IntArray(1)
        glGetIntegerv(GL_MAX_TEXTURE_SIZE, maximumTextureSize)
        if (palette.size * 2 > maximumTextureSize[0]) return 0
        val data = ByteBuffer.allocateDirect(4 * palette.size * 2 * 4 * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
        fun appendMatrix(matrix: FloatArray) {
            require(matrix.size == 16)
            for (column in 0..3) for (row in 0..3) data.put(matrix[column * 4 + row])
        }
        palette.forEach(::appendMatrix)
        palette.forEach { matrix ->
            val inverse = GltfSkinning.inverse(matrix)
            val inverseTranspose = FloatArray(16) { index ->
                val row = index % 4
                val column = index / 4
                inverse[row * 4 + column]
            }
            appendMatrix(inverseTranspose)
        }
        data.flip()
        if (gpuJointPaletteTexture == 0) {
            gpuJointPaletteTexture = glGenTextures()
            externalTextureIds += gpuJointPaletteTexture
        }
        glActiveTexture(GL_TEXTURE0)
        glBindTexture(GL_TEXTURE_2D, gpuJointPaletteTexture)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        glTexImage2D(GL_TEXTURE_2D, 0, 0x8814, 4, palette.size * 2, 0, GL_RGBA, GL_FLOAT, data)
        glBindTexture(GL_TEXTURE_2D, 0)
        gpuJointPaletteHash = hash
        gpuJointPaletteCount = palette.size
        return gpuJointPaletteTexture
    }

    /** Creates immutable RGBA32F delta textures indexed by (vertex, target) for GLSL 1.20 vertex sampling. */
    private fun ensureGpuMorphTextures(primitive: GltfPrimitive): Pair<Int, Int>? {
        gpuMorphTextures[primitive]?.let { return it }
        val vertexCount = primitive.vertices.size
        val targetCount = primitive.morphTargets.size
        if (vertexCount <= 0 || targetCount !in 1..16) return null
        val estimatedBytes = vertexCount.toLong() * targetCount.toLong() * 4L * 4L * 2L
        if (estimatedBytes > 128L * 1024L * 1024L) return null
        val maximumTextureSize = IntArray(1)
        glGetIntegerv(GL_MAX_TEXTURE_SIZE, maximumTextureSize)
        if (vertexCount > maximumTextureSize[0] || targetCount > maximumTextureSize[0]) return null

        fun upload(channel: (com.devimpact.gamestudio.core.GltfMorphTarget) -> FloatArray): Int {
            val data = ByteBuffer.allocateDirect(vertexCount * targetCount * 4 * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer()
            primitive.morphTargets.forEach { target ->
                val deltas = channel(target)
                if (deltas.size != vertexCount * 3) return 0
                for (vertex in 0 until vertexCount) {
                    val offset = vertex * 3
                    data.put(deltas[offset]).put(deltas[offset + 1]).put(deltas[offset + 2]).put(0f)
                }
            }
            data.flip()
            val texture = glGenTextures()
            glActiveTexture(GL_TEXTURE0)
            glBindTexture(GL_TEXTURE_2D, texture)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
            glTexImage2D(GL_TEXTURE_2D, 0, 0x8814, vertexCount, targetCount, 0, GL_RGBA, GL_FLOAT, data)
            glBindTexture(GL_TEXTURE_2D, 0)
            externalTextureIds += texture
            return texture
        }

        val positions = upload { it.positionDeltas }
        if (positions == 0) return null
        val normals = upload { it.normalDeltas }
        if (normals == 0) {
            glDeleteTextures(positions)
            externalTextureIds.remove(positions)
            return null
        }
        return (positions to normals).also { gpuMorphTextures[primitive] = it }
    }

    private fun drawPrimitive(primitive: GltfPrimitive, skinPalette: List<FloatArray> = emptyList(), morphWeights: FloatArray = FloatArray(0)) {
        // GPU morph blending and optional GPU skinning are used when vertex texture fetch is available.
        // Unsupported GPUs, oversized palettes, or malformed target buffers retain the CPU reference path.
        val activeMorphWeights = FloatArray(minOf(16, primitive.morphTargets.size)) { morphWeights.getOrElse(it) { 0f } }
        val gpuMorphTexturesForPrimitive = if (
            activeMorphWeights.any { it != 0f } &&
            primitive.morphTargets.isNotEmpty() && primitive.morphTargets.size <= 16 &&
            pbrPipeline.supportsGpuMorphTargets()
        ) ensureGpuMorphTextures(primitive) else null
        val gpuJointTexture = if (gpuMorphTexturesForPrimitive != null && skinPalette.isNotEmpty())
            ensureGpuJointPaletteTexture(skinPalette) else 0
        val gpuMorphActive = gpuMorphTexturesForPrimitive != null &&
            (skinPalette.isEmpty() || gpuJointTexture != 0)
        var vertices = if (gpuMorphActive) primitive.vertices else
            GltfSkinning.deformOnCpu(primitive.vertices, primitive.morphTargets, morphWeights, skinPalette)
        val material = primitive.material
        val translucent = material.alpha < 0.999f
        if (translucent) {
            glEnable(GL_BLEND)
            glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA)
            glDepthMask(false)
        }
        if (pbrPipeline.isAvailable) {
            fun texture(image: ByteArray?, binding: GltfTextureBinding): Int {
                if (image == null) return 0
                return textureCache.getOrUpload(image, binding.toString(), estimatedTextureBytes(image)) {
                    uploadTexture(image, binding)
                }
            }
            val base = texture(material.baseColorImage, material.baseColorTextureBinding)
            val metallicRoughness = texture(material.metallicRoughnessImage, material.metallicRoughnessTextureBinding)
            val normal = texture(material.normalImage, material.normalTextureBinding)
            val occlusion = texture(material.occlusionImage, material.occlusionTextureBinding)
            val emissive = texture(material.emissiveImage, material.emissiveTextureBinding)
            pbrPipeline.bindMaterial(material, base, metallicRoughness, normal, occlusion, emissive)
            val morphBound = gpuMorphActive && pbrPipeline.bindGpuMorphTargets(
                gpuMorphTexturesForPrimitive!!.first,
                gpuMorphTexturesForPrimitive.second,
                primitive.vertices.size,
                activeMorphWeights,
                gpuJointTexture,
                skinPalette.size
            )
            val useGpuMorphForDraw = gpuMorphActive && morphBound
            if (gpuMorphActive && !morphBound) {
                vertices = GltfSkinning.deformOnCpu(primitive.vertices, primitive.morphTargets, morphWeights, skinPalette)
            }
            val bindings = listOf(
                material.baseColorTextureBinding,
                material.metallicRoughnessTextureBinding,
                material.normalTextureBinding,
                material.occlusionTextureBinding,
                material.emissiveTextureBinding
            )
            glBegin(GL_TRIANGLES)
            primitive.indices.forEach { index ->
                val vertex = vertices[index]
                glNormal3f(vertex.normal.x, vertex.normal.y, vertex.normal.z)
                bindings.forEachIndexed { unit, binding ->
                    val uv = vertex.uvSet(binding.texCoord.coerceIn(0, 7))
                    val c = kotlin.math.cos(binding.rotation); val sn = kotlin.math.sin(binding.rotation)
                    val u = binding.offset.first + c * binding.scale.first * uv.first +
                        sn * binding.scale.second * uv.second - sn * binding.scale.second
                    val v = 1f - binding.offset.second - sn * binding.scale.first * uv.first -
                        c * binding.scale.second + c * binding.scale.second * uv.second
                    glMultiTexCoord2f(GL_TEXTURE0 + unit, u, v)
                }
                if (useGpuMorphForDraw) {
                    glMultiTexCoord1f(GL_TEXTURE7, (index.toFloat() + 0.5f) / vertices.size.toFloat())
                    if (skinPalette.isNotEmpty()) {
                        glMultiTexCoord4f(GL_TEXTURE5, vertex.joints[0].toFloat(), vertex.joints[1].toFloat(), vertex.joints[2].toFloat(), vertex.joints[3].toFloat())
                        glMultiTexCoord4f(GL_TEXTURE6, vertex.weights[0], vertex.weights[1], vertex.weights[2], vertex.weights[3])
                    }
                }
                glVertex3f(vertex.position.x, vertex.position.y, vertex.position.z)
            }
            glEnd()
            pbrPipeline.endMaterial()
            if (translucent) {
                glDepthMask(true)
                glDisable(GL_BLEND)
            }
            return
        }
        val texture = material.baseColorImage?.let { image ->
            textureCache.getOrUpload(image, material.baseColorTextureBinding.toString(), estimatedTextureBytes(image)) {
                uploadTexture(image, material.baseColorTextureBinding)
            }
        }
        if (texture != null) {
            glEnable(GL_TEXTURE_2D)
            glBindTexture(GL_TEXTURE_2D, texture)
        } else {
            glDisable(GL_TEXTURE_2D)
        }
        val c = material.baseColor
        glColor4f(c.x, c.y, c.z, material.alpha)
        val roughness = material.roughness.coerceIn(0.04f, 1f)
        val metallic = material.metallic.coerceIn(0f, 1f)
        glMaterialf(GL_FRONT_AND_BACK, GL_SHININESS, (1f - roughness) * 120f)
        val specular = (0.22f * (1f - roughness * 0.72f) + metallic * 0.72f).coerceIn(0.035f, 0.95f)
        glMaterialfv(GL_FRONT_AND_BACK, GL_SPECULAR, floatBuffer(floatArrayOf(specular, specular, specular, 1f)))
        glMaterialfv(GL_FRONT_AND_BACK, GL_EMISSION, floatBuffer(floatArrayOf(
            material.emissive.x, material.emissive.y, material.emissive.z, 1f
        )))
        glBegin(GL_TRIANGLES)
        primitive.indices.forEach { index ->
            val vertex = vertices[index]
            glNormal3f(vertex.normal.x, vertex.normal.y, vertex.normal.z)
            val binding = material.baseColorTextureBinding
            val uv = vertex.uvSet(binding.texCoord.coerceIn(0, 7))
            val c = kotlin.math.cos(binding.rotation); val sn = kotlin.math.sin(binding.rotation)
            val u = binding.offset.first + c * binding.scale.first * uv.first +
                sn * binding.scale.second * uv.second - sn * binding.scale.second
            val v = 1f - binding.offset.second - sn * binding.scale.first * uv.first -
                c * binding.scale.second + c * binding.scale.second * uv.second
            glTexCoord2f(u, v)
            glVertex3f(vertex.position.x, vertex.position.y, vertex.position.z)
        }
        glEnd()
        glBindTexture(GL_TEXTURE_2D, 0)
        glDisable(GL_TEXTURE_2D)
        if (translucent) {
            glDepthMask(true)
            glDisable(GL_BLEND)
        }
    }

    private fun glWrap(value: Int): Int = when (value) {
        33071 -> GL_CLAMP_TO_EDGE
        33648 -> GL_MIRRORED_REPEAT
        else -> GL_REPEAT
    }

    private fun glMagFilter(value: Int): Int = if (value == 9728) GL_NEAREST else GL_LINEAR

    private fun glMinFilter(value: Int): Int = when (value) {
        9728 -> GL_NEAREST
        9729 -> GL_LINEAR
        9984 -> GL_NEAREST_MIPMAP_NEAREST
        9985 -> GL_LINEAR_MIPMAP_NEAREST
        9986 -> GL_NEAREST_MIPMAP_LINEAR
        else -> GL_LINEAR_MIPMAP_LINEAR
    }

    private fun floatBuffer(values: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(values).flip() as FloatBuffer

    private fun uploadTexture(bytes: ByteArray, sampler: GltfTextureBinding): Int {
        val textureId = glGenTextures()
        glBindTexture(GL_TEXTURE_2D, textureId)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, glWrap(sampler.wrapS))
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, glWrap(sampler.wrapT))
        if (Ktx2BasisTranscoder.isKtx2(bytes)) {
            val caps = GL.getCapabilities()
            if (caps.OpenGL43 || caps.GL_ARB_ES3_compatibility) {
                val compressed = Ktx2BasisTranscoder.transcodeEtc2(bytes)
                validateTextureSize(compressed.width, compressed.height)
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, glMinFilter(sampler.minFilter))
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, glMagFilter(sampler.magFilter))
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAX_LEVEL, compressed.levels.size - 1)
                compressed.levels.forEachIndexed { level, mip ->
                    val blocks = ByteBuffer.allocateDirect(mip.blocks.size).put(mip.blocks).apply { flip() }
                    glCompressedTexImage2D(
                        GL_TEXTURE_2D, level, compressed.glInternalFormat,
                        mip.width, mip.height, 0, blocks
                    )
                }
            } else {
                val decoded = Ktx2BasisTranscoder.decode(bytes)
                validateTextureSize(decoded.width, decoded.height)
                val rgba = ByteBuffer.allocateDirect(decoded.pixels.size).put(decoded.pixels).apply { flip() }
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, glMinFilter(sampler.minFilter))
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, glMagFilter(sampler.magFilter))
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, decoded.width, decoded.height, 0, GL_RGBA, GL_UNSIGNED_BYTE, rgba)
                glGenerateMipmap(GL_TEXTURE_2D)
            }
        } else {
            val image = ImageIO.read(ByteArrayInputStream(bytes)) ?: error("Unsupported glTF image format.")
            validateTextureSize(image.width, image.height)
            val rgba = ByteBuffer.allocateDirect(image.width * image.height * 4).order(ByteOrder.nativeOrder())
            for (y in image.height - 1 downTo 0) for (x in 0 until image.width) {
                val argb = image.getRGB(x, y)
                rgba.put(((argb shr 16) and 255).toByte())
                rgba.put(((argb shr 8) and 255).toByte())
                rgba.put((argb and 255).toByte())
                rgba.put(((argb ushr 24) and 255).toByte())
            }
            rgba.flip()
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, glMinFilter(sampler.minFilter))
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, glMagFilter(sampler.magFilter))
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, image.width, image.height, 0, GL_RGBA, GL_UNSIGNED_BYTE, rgba)
            glGenerateMipmap(GL_TEXTURE_2D)
        }
        applyTextureAnisotropy()
        glBindTexture(GL_TEXTURE_2D, 0)
        return textureId
    }

    private fun validateTextureSize(width: Int, height: Int) {
        val maximum = IntArray(1)
        glGetIntegerv(GL_MAX_TEXTURE_SIZE, maximum)
        require(width > 0 && height > 0 && width <= maximum[0] && height <= maximum[0]) {
            "PBR texture exceeds this GPU's GL_MAX_TEXTURE_SIZE (" + maximum[0] + ")."
        }
    }

    private fun applyTextureAnisotropy() {
        if (!GL.getCapabilities().GL_EXT_texture_filter_anisotropic) return
        val maximum = FloatArray(1)
        glGetFloatv(GL_MAX_TEXTURE_MAX_ANISOTROPY_EXT, floatBuffer(maximum))
        glTexParameterf(GL_TEXTURE_2D, GL_TEXTURE_MAX_ANISOTROPY_EXT, maximum[0].coerceIn(1f, 8f))
    }
}