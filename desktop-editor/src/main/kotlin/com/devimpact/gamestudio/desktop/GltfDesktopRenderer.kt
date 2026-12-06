package com.devimpact.gamestudio.desktop

import com.devimpact.gamestudio.core.GltfMaterial
import com.devimpact.gamestudio.core.GltfModel
import com.devimpact.gamestudio.core.GltfPrimitive
import com.devimpact.gamestudio.core.GltfSkinning
import com.devimpact.gamestudio.core.Ktx2BasisTranscoder
import org.lwjgl.opengl.GL
import org.lwjgl.opengl.GL13.glCompressedTexImage2D
import org.lwjgl.opengl.GL11.*
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.imageio.ImageIO

/** Uploads imported glTF geometry and embedded/external images to the desktop OpenGL context. */
internal class GltfDesktopRenderer {
    private val textureIds = mutableMapOf<Int, Int>()
    private val materialTextures = mutableMapOf<String, Int>()

    fun draw(
        model: GltfModel,
        elapsedSeconds: Float,
        primaryAnimation: Int = 0,
        secondaryAnimation: Int = -1,
        blendWeight: Float = 0f
    ) {
        val pose = GltfSkinning.evaluate(model, elapsedSeconds, primaryAnimation, secondaryAnimation, blendWeight)
        model.nodes.forEachIndexed { nodeIndex, node ->
            val meshIndex = node.meshIndex ?: return@forEachIndexed
            val matrix = ByteBuffer.allocateDirect(16 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
            matrix.put(pose.worldMatrices[nodeIndex]).flip()
            glPushMatrix()
            glMultMatrixf(matrix)
            val palette = pose.skinMatrices(nodeIndex)
            model.primitives.filter { it.meshIndex == meshIndex }.forEach { primitive ->
                drawPrimitive(primitive, palette)
            }
            glPopMatrix()
        }
    }

    fun dispose() {
        textureIds.values.forEach(::glDeleteTextures)
        textureIds.clear()
        materialTextures.clear()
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

    private fun drawPrimitive(primitive: GltfPrimitive, skinPalette: List<FloatArray> = emptyList()) {
        val vertices = if (skinPalette.isNotEmpty()) GltfSkinning.skinOnCpu(primitive.vertices, skinPalette) else primitive.vertices
        val material = primitive.material
        val texture = material.baseColorImage?.let { image ->
            val key = System.identityHashCode(image)
            textureIds[key] ?: uploadTexture(image).also { textureIds[key] = it }
        }
        if (texture != null) {
            glEnable(GL_TEXTURE_2D)
            glBindTexture(GL_TEXTURE_2D, texture)
        } else {
            glDisable(GL_TEXTURE_2D)
        }
        val c = material.baseColor
        glColor4f(c.x, c.y, c.z, material.alpha)
        glMaterialf(GL_FRONT_AND_BACK, GL_SHININESS, (1f - material.roughness.coerceIn(0.04f, 1f)) * 120f)
        glMaterialfv(GL_FRONT_AND_BACK, GL_SPECULAR, floatBuffer(floatArrayOf(
            0.12f + material.metallic * 0.78f,
            0.12f + material.metallic * 0.78f,
            0.12f + material.metallic * 0.78f, 1f
        )))
        glMaterialfv(GL_FRONT_AND_BACK, GL_EMISSION, floatBuffer(floatArrayOf(
            material.emissive.x, material.emissive.y, material.emissive.z, 1f
        )))
        glBegin(GL_TRIANGLES)
        primitive.indices.forEach { index ->
            val vertex = vertices[index]
            glNormal3f(vertex.normal.x, vertex.normal.y, vertex.normal.z)
            glTexCoord2f(vertex.uv.first, vertex.uv.second)
            glVertex3f(vertex.position.x, vertex.position.y, vertex.position.z)
        }
        glEnd()
        glBindTexture(GL_TEXTURE_2D, 0)
        glDisable(GL_TEXTURE_2D)
    }

    private fun floatBuffer(values: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(values).flip() as FloatBuffer

    private fun uploadTexture(bytes: ByteArray): Int {
        val textureId = glGenTextures()
        glBindTexture(GL_TEXTURE_2D, textureId)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_REPEAT)
        if (Ktx2BasisTranscoder.isKtx2(bytes)) {
            val caps = GL.getCapabilities()
            if (caps.OpenGL43 || caps.GL_ARB_ES3_compatibility) {
                val compressed = Ktx2BasisTranscoder.transcodeEtc2(bytes)
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER,
                    if (compressed.levels.size > 1) GL_LINEAR_MIPMAP_LINEAR else GL_LINEAR)
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
                compressed.levels.forEachIndexed { level, mip ->
                    val blocks = ByteBuffer.allocateDirect(mip.blocks.size).put(mip.blocks).apply { flip() }
                    glCompressedTexImage2D(
                        GL_TEXTURE_2D, level, compressed.glInternalFormat,
                        mip.width, mip.height, 0, blocks
                    )
                }
            } else {
                val decoded = Ktx2BasisTranscoder.decode(bytes)
                val rgba = ByteBuffer.allocateDirect(decoded.pixels.size).put(decoded.pixels).apply { flip() }
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
                glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, decoded.width, decoded.height, 0, GL_RGBA, GL_UNSIGNED_BYTE, rgba)
            }
        } else {
            val image = ImageIO.read(ByteArrayInputStream(bytes)) ?: error("Unsupported glTF image format.")
            val rgba = ByteBuffer.allocateDirect(image.width * image.height * 4).order(ByteOrder.nativeOrder())
            for (y in image.height - 1 downTo 0) for (x in 0 until image.width) {
                val argb = image.getRGB(x, y)
                rgba.put(((argb shr 16) and 255).toByte())
                rgba.put(((argb shr 8) and 255).toByte())
                rgba.put((argb and 255).toByte())
                rgba.put(((argb ushr 24) and 255).toByte())
            }
            rgba.flip()
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, image.width, image.height, 0, GL_RGBA, GL_UNSIGNED_BYTE, rgba)
        }
        glBindTexture(GL_TEXTURE_2D, 0)
        return textureId
    }
}