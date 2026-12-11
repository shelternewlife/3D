package com.devimpact.gamestudio.desktop

import com.devimpact.gamestudio.core.GltfMaterial
import org.lwjgl.opengl.EXTFramebufferObject.*
import org.lwjgl.opengl.GL
import org.lwjgl.opengl.GL11.*
import org.lwjgl.opengl.GL12.*
import org.lwjgl.opengl.GL13.*
import org.lwjgl.opengl.GL14.*
import org.lwjgl.opengl.GL20.*
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Compatibility-profile GLSL 1.20 renderer for the existing AWT OpenGL 2.1 context.
 * It consumes the glTF metallic-roughness material channels and keeps the fixed-function
 * renderer available as a fallback when a driver cannot compile the shaders.
 */
internal enum class DesktopToneMappingMode(val shaderValue: Int) { ACES(0), REINHARD(1), CLAMP(2) }

internal class GlslPbrPipeline {
    private var pbrProgram = 0
    private var depthProgram = 0
    private var shadowFramebuffer = 0
    private var shadowTexture = 0
    private var environmentTexture = 0
    private val iblProcessor = DesktopIblProcessor()
    private val hdrTarget = DesktopHdrRenderTarget()
    private var hdrOutputActive = false
    private var hdrEnabled = true
    private var initialized = false
    private var available = false
    private var shadowAvailable = false
    private var shadowActive = false
    private var shadowFrameValid = false
    private var savedViewport = IntArray(4)
    private var savedProjection = FloatArray(16)
    private var savedModelView = FloatArray(16)
    private var lightViewProjection = identity()
    private var shadowSize = 1024
    private var skySunDirection = floatArrayOf(-0.42f, 0.78f, 0.46f)
    private var skySunWorldDirection = floatArrayOf(-0.42f, 0.78f, 0.46f)
    private var skyMoonDirection = floatArrayOf(0.42f, -0.78f, -0.46f)
    private var skySunIntensity = 1f
    private var skyMoonIntensity = 0f
    private var skyAmbientIntensity = 0.22f
    private var exposure = 1f
    private var toneMappingMode = DesktopToneMappingMode.ACES
    private var iblEnabled = true
    private var environmentIntensity = 0.85f

    val isAvailable: Boolean get() = available
    val hasEnvironment: Boolean get() = environmentTexture != 0

    fun setToneMapping(exposure: Float, mode: DesktopToneMappingMode) {
        require(exposure.isFinite() && exposure in 0f..16f)
        this.exposure = exposure
        toneMappingMode = mode
    }

    fun setIblEnabled(enabled: Boolean) { iblEnabled = enabled }

    fun setEnvironmentIntensity(intensity: Float) {
        require(intensity.isFinite() && intensity in 0f..16f)
        environmentIntensity = intensity
    }

    fun iblStatus(): DesktopIblProcessor.Status = iblProcessor.status()
    fun setHdrEnabled(enabled: Boolean) { hdrEnabled = enabled }
    fun isHdrEnabled(): Boolean = hdrEnabled && hdrTarget.status().startsWith("READY")
    fun beginHdrScene(): Boolean { hdrOutputActive = hdrEnabled && hdrTarget.begin(); return hdrOutputActive }
    fun endHdrScene() { if (hdrOutputActive) hdrTarget.end(exposure, toneMappingMode.shaderValue); hdrOutputActive = false }
    fun hdrStatus(): String = hdrTarget.status()

    fun initialize(): Boolean {
        if (initialized) return available
        initialized = true
        return try {
            pbrProgram = linkProgram(PBR_VERTEX, PBR_FRAGMENT)
            depthProgram = linkProgram(DEPTH_VERTEX, DEPTH_FRAGMENT)
            available = true
            createShadowTarget()
            true
        } catch (_: Throwable) {
            dispose()
            initialized = true
            available = false
            false
        }
    }

    private fun createShadowTarget() {
        if (!GL.getCapabilities().GL_EXT_framebuffer_object) return
        shadowFramebuffer = glGenFramebuffersEXT()
        shadowTexture = glGenTextures()
        glBindTexture(GL_TEXTURE_2D, shadowTexture)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_COMPARE_MODE, GL_NONE)
        glTexImage2D(GL_TEXTURE_2D, 0, GL_DEPTH_COMPONENT24, shadowSize, shadowSize, 0,
            GL_DEPTH_COMPONENT, GL_FLOAT, null as ByteBuffer?)
        glBindFramebufferEXT(GL_FRAMEBUFFER_EXT, shadowFramebuffer)
        glFramebufferTexture2DEXT(GL_FRAMEBUFFER_EXT, GL_DEPTH_ATTACHMENT_EXT, GL_TEXTURE_2D, shadowTexture, 0)
        glDrawBuffer(GL_NONE)
        glReadBuffer(GL_NONE)
        shadowAvailable = glCheckFramebufferStatusEXT(GL_FRAMEBUFFER_EXT) == GL_FRAMEBUFFER_COMPLETE_EXT
        glBindFramebufferEXT(GL_FRAMEBUFFER_EXT, 0)
        glBindTexture(GL_TEXTURE_2D, 0)
        if (!shadowAvailable) {
            glDeleteFramebuffersEXT(shadowFramebuffer)
            glDeleteTextures(shadowTexture)
            shadowFramebuffer = 0
            shadowTexture = 0
        }
    }

    /** Starts a directional-light depth pass in eye space; caller must draw all model meshes. */
    fun beginShadowPass(): Boolean {
        shadowFrameValid = false
        if (!available || !shadowAvailable || shadowActive || skySunIntensity <= 0.02f) return false
        glGetIntegerv(GL_VIEWPORT, savedViewport)
        glGetFloatv(GL_PROJECTION_MATRIX, floatBuffer(savedProjection))
        glGetFloatv(GL_MODELVIEW_MATRIX, floatBuffer(savedModelView))
        glBindFramebufferEXT(GL_FRAMEBUFFER_EXT, shadowFramebuffer)
        glViewport(0, 0, shadowSize, shadowSize)
        glClear(GL_DEPTH_BUFFER_BIT)
        glEnable(GL_DEPTH_TEST)
        glDepthMask(true)
        glColorMask(false, false, false, false)
        glMatrixMode(GL_PROJECTION)
        glLoadIdentity()
        glOrtho(-5.5, 5.5, -5.5, 5.5, 0.1, 30.0)
        glMatrixMode(GL_MODELVIEW)
        glLoadIdentity()
        val sunElevation = Math.toDegrees(kotlin.math.asin(skySunWorldDirection[1].coerceIn(-1f, 1f).toDouble())).toFloat()
        val sunAzimuth = Math.toDegrees(kotlin.math.atan2(skySunWorldDirection[0].toDouble(), skySunWorldDirection[2].toDouble())).toFloat()
        glRotatef(90f - sunElevation, 1f, 0f, 0f)
        glRotatef(-sunAzimuth, 0f, 1f, 0f)
        glTranslatef(0f, 0f, -6f)
        val projection = FloatArray(16)
        val lightView = FloatArray(16)
        glGetFloatv(GL_PROJECTION_MATRIX, floatBuffer(projection))
        glGetFloatv(GL_MODELVIEW_MATRIX, floatBuffer(lightView))
        lightViewProjection = multiply(projection, lightView)
        glMultMatrixf(floatBuffer(savedModelView))
        glUseProgram(depthProgram)
        shadowActive = true
        return true
    }

    fun drawDepth(vertices: List<com.devimpact.gamestudio.core.GltfVertex>, indices: IntArray) {
        if (!shadowActive) return
        glBegin(GL_TRIANGLES)
        indices.forEach { index ->
            val p = vertices[index].position
            glVertex3f(p.x, p.y, p.z)
        }
        glEnd()
    }

    fun endShadowPass() {
        if (!shadowActive) return
        glUseProgram(0)
        glBindFramebufferEXT(GL_FRAMEBUFFER_EXT, 0)
        glViewport(savedViewport[0], savedViewport[1], savedViewport[2], savedViewport[3])
        glColorMask(true, true, true, true)
        glMatrixMode(GL_PROJECTION)
        glLoadMatrixf(floatBuffer(savedProjection))
        glMatrixMode(GL_MODELVIEW)
        glLoadMatrixf(floatBuffer(savedModelView))
        shadowActive = false
        shadowFrameValid = true
    }

    fun setSkyLighting(snapshot: com.devimpact.gamestudio.core.EnvironmentLightingSnapshot) {
        // PBR normals and positions are evaluated in eye space; transform world-space
        // astronomical directions by the current view rotation before uploading uniforms.
        val view = FloatArray(16)
        glGetFloatv(GL_MODELVIEW_MATRIX, floatBuffer(view))
        fun eyeDirection(x: Float, y: Float, z: Float): FloatArray {
            val tx = view[0] * x + view[4] * y + view[8] * z
            val ty = view[1] * x + view[5] * y + view[9] * z
            val tz = view[2] * x + view[6] * y + view[10] * z
            val length = sqrt(tx * tx + ty * ty + tz * tz).coerceAtLeast(0.00001f)
            return floatArrayOf(tx / length, ty / length, tz / length)
        }
        skySunWorldDirection = floatArrayOf(snapshot.sunDirection.x, snapshot.sunDirection.y, snapshot.sunDirection.z)
        skySunDirection = eyeDirection(snapshot.sunDirection.x, snapshot.sunDirection.y, snapshot.sunDirection.z)
        skyMoonDirection = eyeDirection(snapshot.moonDirection.x, snapshot.moonDirection.y, snapshot.moonDirection.z)
        skySunIntensity = snapshot.sunIntensity
        skyMoonIntensity = snapshot.moonIntensity
        skyAmbientIntensity = snapshot.ambientIntensity
    }

    fun bindMaterial(
        material: GltfMaterial,
        baseColor: Int,
        metallicRoughness: Int,
        normal: Int,
        occlusion: Int,
        emissive: Int
    ) {
        if (!available) return
        glUseProgram(pbrProgram)
        uniform1i("uMorphTargetCount", 0)
        uniform1i("uJointCount", 0)
        uniform1i("uHasSkin", 0)
        uniform3f("uBaseColor", material.baseColor.x, material.baseColor.y, material.baseColor.z)
        uniform3f("uSunDirection", skySunDirection[0], skySunDirection[1], skySunDirection[2])
        uniform3f("uMoonDirection", skyMoonDirection[0], skyMoonDirection[1], skyMoonDirection[2])
        uniform1f("uSunIntensity", skySunIntensity)
        uniform1f("uMoonIntensity", skyMoonIntensity)
        uniform1f("uSkyAmbientIntensity", skyAmbientIntensity)
        uniform1f("uAlpha", material.alpha)
        uniform1f("uMetallic", material.metallic.coerceIn(0f, 1f))
        uniform1f("uRoughness", material.roughness.coerceIn(0.04f, 1f))
        uniform1f("uNormalScale", material.normalScale)
        uniform1f("uOcclusionStrength", material.occlusionStrength)
        val skinLike = material.name.contains("skin", true) || material.name.contains("face", true) ||
            material.name.contains("lip", true) || material.name.contains("ear", true)
        uniform1f("uSubsurface", if (skinLike) 0.72f else 0f)
        uniform3f("uSubsurfaceColor",
            (material.baseColor.x * 0.72f + 0.28f).coerceIn(0f, 1f),
            (material.baseColor.y * 0.36f + 0.04f).coerceIn(0f, 1f),
            (material.baseColor.z * 0.25f + 0.025f).coerceIn(0f, 1f))
        uniform3f("uEmissive", material.emissiveFactor.x, material.emissiveFactor.y, material.emissiveFactor.z)
        bindTexture(0, baseColor, "uBaseColorMap", baseColor != 0)
        bindTexture(1, metallicRoughness, "uMetallicRoughnessMap", metallicRoughness != 0)
        bindTexture(2, normal, "uNormalMap", normal != 0)
        bindTexture(3, occlusion, "uOcclusionMap", occlusion != 0)
        bindTexture(4, emissive, "uEmissiveMap", emissive != 0)
        uniform1i("uHasBaseColor", if (baseColor != 0) 1 else 0)
        uniform1i("uHasMetallicRoughness", if (metallicRoughness != 0) 1 else 0)
        uniform1i("uHasNormal", if (normal != 0) 1 else 0)
        uniform1i("uHasOcclusion", if (occlusion != 0) 1 else 0)
        uniform1i("uHasEmissive", if (emissive != 0) 1 else 0)
        bindTexture(5, environmentTexture, "uEnvironmentMap", environmentTexture != 0)
        bindTexture(6, shadowTexture, "uShadowMap", shadowAvailable)
        val iblReady = iblEnabled && iblProcessor.status().ready
        if (iblReady) iblProcessor.bind(10, 11, 12)
        uniform1i("uIrradianceMap", 10)
        uniform1i("uPrefilteredMap", 11)
        uniform1i("uBrdfLut", 12)
        uniform1i("uHasIbl", if (iblReady) 1 else 0)
        uniform1i("uHasEnvironment", if (environmentTexture != 0) 1 else 0)
        uniform1i("uHasShadow", if (shadowAvailable && shadowFrameValid) 1 else 0)
        uniformMatrix4("uLightViewProjection", lightViewProjection)
        uniform1f("uEnvironmentIntensity", if (environmentTexture != 0) environmentIntensity else 0.12f)
        uniform1f("uExposure", exposure)
        uniform1i("uToneMappingMode", toneMappingMode.shaderValue)
        uniform1i("uHdrOutput", if (hdrOutputActive) 1 else 0)
        glActiveTexture(GL_TEXTURE0)
    }

    /** GPU vertex-texture morphing is enabled only when the current GL 2.x driver exposes vertex texture fetch. */
    fun supportsGpuMorphTargets(): Boolean {
        if (!available || !GL.getCapabilities().GL_ARB_texture_float) return false
        val vertexUnits = IntArray(1)
        val combinedUnits = IntArray(1)
        glGetIntegerv(GL_MAX_VERTEX_TEXTURE_IMAGE_UNITS, vertexUnits)
        glGetIntegerv(GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS, combinedUnits)
        return vertexUnits[0] >= 3 && combinedUnits[0] >= 10
    }

    /** Binds precomputed per-vertex morph deltas; the weighted blend itself executes in the vertex shader. */
    fun bindGpuMorphTargets(
        positionTexture: Int,
        normalTexture: Int,
        vertexCount: Int,
        weights: FloatArray,
        jointPaletteTexture: Int = 0,
        jointCount: Int = 0
    ): Boolean {
        if (!supportsGpuMorphTargets() || positionTexture == 0 || normalTexture == 0 ||
            vertexCount <= 0 || weights.isEmpty() || weights.size > MAX_GPU_MORPH_TARGETS ||
            jointCount < 0 || jointCount > 0 && jointPaletteTexture == 0) return false
        glActiveTexture(GL_TEXTURE7)
        glBindTexture(GL_TEXTURE_2D, positionTexture)
        glActiveTexture(GL_TEXTURE8)
        glBindTexture(GL_TEXTURE_2D, normalTexture)
        if (jointCount > 0) {
            glActiveTexture(GL_TEXTURE9)
            glBindTexture(GL_TEXTURE_2D, jointPaletteTexture)
        }
        uniform1i("uMorphPositionMap", 7)
        uniform1i("uMorphNormalMap", 8)
        uniform1i("uJointPaletteMap", 9)
        uniform1i("uMorphTargetCount", weights.size)
        uniform1i("uJointCount", jointCount)
        uniform1i("uHasSkin", if (jointCount > 0) 1 else 0)
        val location = glGetUniformLocation(pbrProgram, "uMorphWeights")
        if (location >= 0) glUniform1fv(location, floatBuffer(FloatArray(MAX_GPU_MORPH_TARGETS) { weights.getOrElse(it) { 0f } }))
        uniform1f("uMorphVertexCount", vertexCount.toFloat())
        return true
    }

    fun endMaterial() {
        if (!available) return
        for (unit in 12 downTo 0) {
            glActiveTexture(GL_TEXTURE0 + unit)
            glBindTexture(GL_TEXTURE_2D, 0)
            glBindTexture(GL_TEXTURE_CUBE_MAP, 0)
        }
        glActiveTexture(GL_TEXTURE0)
        glUseProgram(0)
    }

    /** Loads a Radiance RGBE .hdr equirectangular environment map as a linear RGB16F texture. */
    fun loadEnvironmentHdr(file: File) {
        require(file.isFile && file.extension.equals("hdr", true)) { "Choose a Radiance .hdr environment image." }
        require(GL.getCapabilities().GL_ARB_texture_float) { "This GPU does not support floating-point HDR textures." }
        val decoded = decodeRadianceHdr(file)
        val id = glGenTextures()
        glBindTexture(GL_TEXTURE_2D, id)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT)
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
        val data = ByteBuffer.allocateDirect(decoded.values.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        decoded.values.forEach { data.put(it) }
        data.flip()
        glTexImage2D(GL_TEXTURE_2D, 0, 0x881B, decoded.width, decoded.height, 0, GL_RGB, GL_FLOAT, data)
        glBindTexture(GL_TEXTURE_2D, 0)
        val generated = iblProcessor.generate(id)
        if (environmentTexture != 0) glDeleteTextures(environmentTexture)
        environmentTexture = id
        if (!generated) {
            // Keep the linear HDR equirectangular texture as an explicit legacy fallback;
            // diagnostics expose that the complete split-sum IBL preprocessing failed.
        }
    }

    fun dispose() {
        hdrTarget.close()
        hdrOutputActive = false
        iblProcessor.close()
        if (pbrProgram != 0) glDeleteProgram(pbrProgram)
        if (depthProgram != 0) glDeleteProgram(depthProgram)
        if (shadowFramebuffer != 0 && GL.getCapabilities().GL_EXT_framebuffer_object) glDeleteFramebuffersEXT(shadowFramebuffer)
        if (shadowTexture != 0) glDeleteTextures(shadowTexture)
        if (environmentTexture != 0) glDeleteTextures(environmentTexture)
        pbrProgram = 0
        depthProgram = 0
        shadowFramebuffer = 0
        shadowTexture = 0
        environmentTexture = 0
        shadowAvailable = false
        shadowFrameValid = false
        available = false
    }

    private fun bindTexture(unit: Int, texture: Int, name: String, enabled: Boolean) {
        glActiveTexture(GL_TEXTURE0 + unit)
        glBindTexture(GL_TEXTURE_2D, if (enabled) texture else 0)
        uniform1i(name, unit)
        
    }

    private fun uniform1i(name: String, value: Int) {
        val location = glGetUniformLocation(pbrProgram, name)
        if (location >= 0) glUniform1i(location, value)
    }

    private fun uniform1f(name: String, value: Float) {
        val location = glGetUniformLocation(pbrProgram, name)
        if (location >= 0) glUniform1f(location, value)
    }

    private fun uniform3f(name: String, x: Float, y: Float, z: Float) {
        val location = glGetUniformLocation(pbrProgram, name)
        if (location >= 0) glUniform3f(location, x, y, z)
    }

    private fun uniformMatrix4(name: String, value: FloatArray) {
        val location = glGetUniformLocation(pbrProgram, name)
        if (location >= 0) glUniformMatrix4fv(location, false, floatBuffer(value))
    }

    private fun linkProgram(vertexSource: String, fragmentSource: String): Int {
        val vertex = compileShader(GL_VERTEX_SHADER, vertexSource)
        val fragment = compileShader(GL_FRAGMENT_SHADER, fragmentSource)
        val program = glCreateProgram()
        glAttachShader(program, vertex)
        glAttachShader(program, fragment)
        glLinkProgram(program)
        val linked = glGetProgrami(program, GL_LINK_STATUS) == GL_TRUE
        val log = glGetProgramInfoLog(program)
        glDeleteShader(vertex)
        glDeleteShader(fragment)
        check(linked) { "GLSL program link failed: $log" }
        return program
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = glCreateShader(type)
        glShaderSource(shader, source)
        glCompileShader(shader)
        val compiled = glGetShaderi(shader, GL_COMPILE_STATUS) == GL_TRUE
        val log = glGetShaderInfoLog(shader)
        check(compiled) { "GLSL shader compile failed: $log" }
        return shader
    }

    private data class HdrImage(val width: Int, val height: Int, val values: FloatArray)

    private fun decodeRadianceHdr(file: File): HdrImage {
        BufferedInputStream(FileInputStream(file)).use { input ->
            fun readLine(): String {
                val bytes = ArrayList<Byte>()
                while (true) {
                    val value = input.read()
                    if (value < 0 || value == 10) break
                    if (value != 13) bytes += value.toByte()
                }
                return bytes.toByteArray().toString(Charsets.US_ASCII)
            }
            var line = readLine()
            require(line.startsWith("#?RADIANCE") || line.startsWith("#?RGBE")) { "Invalid Radiance HDR header." }
            while (readLine().isNotEmpty()) Unit
            val resolution = readLine().trim().split(Regex("\\s+"))
            require(resolution.size == 4 && resolution[0] == "-Y" && resolution[2] == "+X") {
                "HDR image must use the standard -Y +X equirectangular orientation."
            }
            val height = resolution[1].toInt()
            val width = resolution[3].toInt()
            require(width in 16..16384 && height in 8..8192) { "HDR dimensions are outside supported limits." }
            val output = FloatArray(width * height * 3)
            val scanline = ByteArray(width * 4)
            for (y in 0 until height) {
                val a = input.read(); val b = input.read(); val hi = input.read(); val lo = input.read()
                if (a == 2 && b == 2 && hi >= 0 && lo >= 0 && (hi shl 8 or lo) == width) {
                    for (channel in 0..3) {
                        var x = 0
                        while (x < width) {
                            val code = input.read()
                            require(code > 0) { "Malformed HDR RLE scanline." }
                            if (code > 128) {
                                val count = code - 128
                                val value = input.read()
                                require(value >= 0 && x + count <= width) { "Malformed HDR RLE run." }
                                repeat(count) { scanline[(x++) * 4 + channel] = value.toByte() }
                            } else {
                                val count = code
                                require(x + count <= width) { "Malformed HDR literal run." }
                                repeat(count) {
                                    val value = input.read()
                                    require(value >= 0) { "Unexpected end of HDR image." }
                                    scanline[(x++) * 4 + channel] = value.toByte()
                                }
                            }
                        }
                    }
                } else {
                    require(a >= 0 && b >= 0 && hi >= 0 && lo >= 0) { "Unexpected end of HDR image." }
                    scanline[0] = a.toByte(); scanline[4] = b.toByte()
                    scanline[8] = hi.toByte(); scanline[12] = lo.toByte()
                    for (x in 1 until width) for (channel in 0..3) {
                        val value = input.read()
                        require(value >= 0) { "Unexpected end of HDR image." }
                        scanline[x * 4 + channel] = value.toByte()
                    }
                }
                for (x in 0 until width) {
                    val r = scanline[x * 4].toInt() and 255
                    val g = scanline[x * 4 + 1].toInt() and 255
                    val bl = scanline[x * 4 + 2].toInt() and 255
                    val e = scanline[x * 4 + 3].toInt() and 255
                    val scale = if (e == 0) 0f else 2.0.pow((e - 136).toDouble()).toFloat()
                    val offset = ((height - 1 - y) * width + x) * 3
                    output[offset] = r * scale
                    output[offset + 1] = g * scale
                    output[offset + 2] = bl * scale
                }
            }
            return HdrImage(width, height, output)
        }
    }

    private fun identity() = floatArrayOf(1f,0f,0f,0f, 0f,1f,0f,0f, 0f,0f,1f,0f, 0f,0f,0f,1f)

    private fun multiply(a: FloatArray, b: FloatArray): FloatArray {
        val result = FloatArray(16)
        for (column in 0..3) for (row in 0..3) {
            var sum = 0f
            for (k in 0..3) sum += a[k * 4 + row] * b[column * 4 + k]
            result[column * 4 + row] = sum
        }
        return result
    }

    private fun floatBuffer(values: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(values).flip() as FloatBuffer

    companion object {
        private const val MAX_GPU_MORPH_TARGETS = 16
        private val DEPTH_VERTEX = """
            #version 120
            void main() { gl_Position = gl_ModelViewProjectionMatrix * gl_Vertex; }
        """.trimIndent()
        private val DEPTH_FRAGMENT = """
            #version 120
            void main() { }
        """.trimIndent()
        private val PBR_VERTEX = """
            #version 120
            uniform mat4 uLightViewProjection;
            varying vec3 vNormal;
            varying vec3 vViewPosition;
            varying vec2 vUvBase;
            varying vec2 vUvMetal;
            varying vec2 vUvNormal;
            varying vec2 vUvOcclusion;
            varying vec2 vUvEmissive;
            varying vec4 vShadowCoord;
            uniform sampler2D uMorphPositionMap;
            uniform sampler2D uMorphNormalMap;
            uniform sampler2D uJointPaletteMap;
            uniform int uMorphTargetCount;
            uniform int uJointCount;
            uniform int uHasSkin;
            uniform float uMorphWeights[16];
            uniform float uMorphVertexCount;
            vec4 paletteTransform(vec4 value, float joint, float normalPalette) {
                float paletteRow = joint + normalPalette * float(uJointCount);
                float paletteHeight = max(2.0 * float(uJointCount), 1.0);
                vec4 c0 = texture2D(uJointPaletteMap, vec2(0.125, (paletteRow + 0.5) / paletteHeight));
                vec4 c1 = texture2D(uJointPaletteMap, vec2(0.375, (paletteRow + 0.5) / paletteHeight));
                vec4 c2 = texture2D(uJointPaletteMap, vec2(0.625, (paletteRow + 0.5) / paletteHeight));
                vec4 c3 = texture2D(uJointPaletteMap, vec2(0.875, (paletteRow + 0.5) / paletteHeight));
                return c0 * value.x + c1 * value.y + c2 * value.z + c3 * value.w;
            }
            void main() {
                vec4 objectVertex = gl_Vertex;
                vec3 objectNormal = gl_Normal;
                if (uMorphTargetCount > 0 && uMorphVertexCount > 0.0) {
                    for (int target = 0; target < 16; target++) {
                        if (target < uMorphTargetCount && abs(uMorphWeights[target]) > 0.000001) {
                            vec2 morphUv = vec2(gl_MultiTexCoord7.x, (float(target) + 0.5) / float(uMorphTargetCount));
                            objectVertex.xyz += texture2D(uMorphPositionMap, morphUv).xyz * uMorphWeights[target];
                            objectNormal += texture2D(uMorphNormalMap, morphUv).xyz * uMorphWeights[target];
                        }
                    }
                }
                if (uHasSkin == 1 && uJointCount > 0) {
                    vec4 skinnedPosition = vec4(0.0);
                    vec3 skinnedNormal = vec3(0.0);
                    float totalWeight = 0.0;
                    for (int influence = 0; influence < 4; influence++) {
                        float influenceWeight = gl_MultiTexCoord6[influence];
                        float jointIndex = gl_MultiTexCoord5[influence];
                        if (influenceWeight > 0.0 && jointIndex >= 0.0 && jointIndex < float(uJointCount)) {
                            skinnedPosition += paletteTransform(objectVertex, jointIndex, 0.0) * influenceWeight;
                            skinnedNormal += paletteTransform(vec4(objectNormal, 0.0), jointIndex, 1.0).xyz * influenceWeight;
                            totalWeight += influenceWeight;
                        }
                    }
                    if (totalWeight > 0.000001) {
                        objectVertex = skinnedPosition / totalWeight;
                        objectNormal = normalize(skinnedNormal);
                    }
                }
                vec4 viewPosition = gl_ModelViewMatrix * objectVertex;
                vViewPosition = viewPosition.xyz;
                vNormal = normalize(gl_NormalMatrix * objectNormal);
                vUvBase = gl_MultiTexCoord0.xy;
                vUvMetal = gl_MultiTexCoord1.xy;
                vUvNormal = gl_MultiTexCoord2.xy;
                vUvOcclusion = gl_MultiTexCoord3.xy;
                vUvEmissive = gl_MultiTexCoord4.xy;
                vShadowCoord = uLightViewProjection * viewPosition;
                gl_Position = gl_ModelViewProjectionMatrix * objectVertex;
            }
        """.trimIndent()
        private val PBR_FRAGMENT = """
            #version 120
            #extension GL_ARB_shader_texture_lod : enable
            uniform vec3 uBaseColor;
            uniform vec3 uEmissive;
            uniform vec3 uSubsurfaceColor;
            uniform vec3 uSunDirection;
            uniform vec3 uMoonDirection;
            uniform float uAlpha;
            uniform float uMetallic;
            uniform float uRoughness;
            uniform float uNormalScale;
            uniform float uOcclusionStrength;
            uniform float uSubsurface;
            uniform float uEnvironmentIntensity;
            uniform float uSunIntensity;
            uniform float uMoonIntensity;
            uniform float uSkyAmbientIntensity;
            uniform float uExposure;
            uniform int uToneMappingMode;
            uniform int uHdrOutput;
            uniform int uHasBaseColor;
            uniform int uHasMetallicRoughness;
            uniform int uHasNormal;
            uniform int uHasOcclusion;
            uniform int uHasEmissive;
            uniform int uHasEnvironment;
            uniform int uHasShadow;
            uniform sampler2D uBaseColorMap;
            uniform sampler2D uMetallicRoughnessMap;
            uniform sampler2D uNormalMap;
            uniform sampler2D uOcclusionMap;
            uniform sampler2D uEmissiveMap;
            uniform sampler2D uEnvironmentMap;
            uniform samplerCube uIrradianceMap;
            uniform samplerCube uPrefilteredMap;
            uniform sampler2D uBrdfLut;
            uniform sampler2D uShadowMap;
            uniform int uHasIbl;
            varying vec3 vNormal;
            varying vec3 vViewPosition;
            varying vec2 vUvBase;
            varying vec2 vUvMetal;
            varying vec2 vUvNormal;
            varying vec2 vUvOcclusion;
            varying vec2 vUvEmissive;
            varying vec4 vShadowCoord;
            const float PI = 3.14159265359;
            vec2 environmentUv(vec3 direction) {
                vec3 d = normalize(direction);
                return vec2(atan(d.z, d.x) / (2.0 * PI) + 0.5, asin(clamp(d.y, -1.0, 1.0)) / PI + 0.5);
            }
            float distributionGGX(vec3 N, vec3 H, float roughness) {
                float a = roughness * roughness;
                float a2 = a * a;
                float nDotH = max(dot(N, H), 0.0);
                float nDotH2 = nDotH * nDotH;
                float denominator = nDotH2 * (a2 - 1.0) + 1.0;
                return a2 / max(PI * denominator * denominator, 0.0001);
            }
            float geometrySchlick(float nDotV, float roughness) {
                float r = roughness + 1.0;
                float k = (r * r) / 8.0;
                return nDotV / max(nDotV * (1.0 - k) + k, 0.0001);
            }
            vec3 fresnelSchlick(float cosTheta, vec3 f0) {
                return f0 + (1.0 - f0) * pow(1.0 - clamp(cosTheta, 0.0, 1.0), 5.0);
            }
            float shadowVisibility() {
                if (uHasShadow == 0) return 1.0;
                vec3 projected = vShadowCoord.xyz / max(vShadowCoord.w, 0.0001);
                projected = projected * 0.5 + 0.5;
                if (projected.x < 0.0 || projected.x > 1.0 || projected.y < 0.0 || projected.y > 1.0 || projected.z > 1.0) return 1.0;
                float currentDepth = projected.z - 0.0018;
                vec2 texel = vec2(1.0 / 1024.0);
                float visibility = 0.0;
                for (int x = -1; x <= 1; x++) for (int y = -1; y <= 1; y++) {
                    float closest = texture2D(uShadowMap, projected.xy + vec2(float(x), float(y)) * texel).r;
                    visibility += currentDepth <= closest ? 1.0 : 0.0;
                }
                return mix(0.28, 1.0, visibility / 9.0);
            }
            void main() {
                vec4 baseSample = uHasBaseColor == 1 ? texture2D(uBaseColorMap, vUvBase) : vec4(1.0);
                vec3 albedo = max(uBaseColor * pow(max(baseSample.rgb, vec3(0.0)), vec3(2.2)), vec3(0.0));
                float metallic = uMetallic;
                float roughness = uRoughness;
                if (uHasMetallicRoughness == 1) {
                    vec4 mr = texture2D(uMetallicRoughnessMap, vUvMetal);
                    roughness *= mr.g;
                    metallic *= mr.b;
                }
                roughness = clamp(roughness, 0.045, 1.0);
                metallic = clamp(metallic, 0.0, 1.0);
                vec3 N = normalize(vNormal);
                if (uHasNormal == 1) {
                    vec3 dp1 = dFdx(vViewPosition);
                    vec3 dp2 = dFdy(vViewPosition);
                    vec2 duv1 = dFdx(vUvNormal);
                    vec2 duv2 = dFdy(vUvNormal);
                    vec3 T = normalize(dp1 * duv2.y - dp2 * duv1.y);
                    vec3 B = normalize(-dp1 * duv2.x + dp2 * duv1.x);
                    mat3 TBN = mat3(T, B, N);
                    vec3 mapNormal = texture2D(uNormalMap, vUvNormal).xyz * 2.0 - 1.0;
                    mapNormal.xy *= uNormalScale;
                    N = normalize(TBN * mapNormal);
                }
                vec3 V = normalize(-vViewPosition);
                vec3 L = normalize(uSunDirection);
                vec3 H = normalize(V + L);
                float nDotL = max(dot(N, L), 0.0);
                float nDotV = max(dot(N, V), 0.001);
                vec3 f0 = mix(vec3(0.04), albedo, metallic);
                vec3 F = fresnelSchlick(max(dot(H, V), 0.0), f0);
                float D = distributionGGX(N, H, roughness);
                float G = geometrySchlick(nDotV, roughness) * geometrySchlick(nDotL, roughness);
                vec3 specular = (D * G * F) / max(4.0 * nDotV * max(nDotL, 0.001), 0.001);
                vec3 kd = (vec3(1.0) - F) * (1.0 - metallic);
                float shadow = shadowVisibility();
                vec3 direct = (kd * albedo / PI + specular) * vec3(3.2, 3.05, 2.8) * nDotL * shadow * uSunIntensity;
                vec3 moonDirection = normalize(uMoonDirection);
                float moonNdotL = max(dot(N, moonDirection), 0.0);
                vec3 moonDirect = albedo * (1.0 - metallic) * vec3(0.22, 0.29, 0.46) * moonNdotL * uMoonIntensity * 0.8;
                float wrap = max((dot(-N, L) + 0.42) / 1.42, 0.0);
                vec3 subsurface = uSubsurfaceColor * pow(wrap, 2.0) * (1.0 - metallic) * uSubsurface * 0.85 * uSunIntensity;
                vec3 ambient = albedo * (0.012 + uSkyAmbientIntensity * 0.065);
                if (uHasIbl == 1) {
                    vec3 diffuseIrradiance = textureCube(uIrradianceMap, N).rgb;
                    vec3 reflected = reflect(-V, N);
                    vec3 prefilteredRadiance = textureCubeLodARB(uPrefilteredMap, reflected, roughness * 4.0).rgb;
                    vec2 integratedBrdf = texture2D(uBrdfLut, vec2(nDotV, roughness)).rg;
                    vec3 viewFresnel = fresnelSchlick(nDotV, f0);
                    vec3 diffuseWeight = (vec3(1.0) - viewFresnel) * (1.0 - metallic);
                    vec3 specularIbl = prefilteredRadiance * (f0 * integratedBrdf.x + integratedBrdf.y);
                    ambient += (diffuseWeight * albedo * diffuseIrradiance / PI + specularIbl) * uEnvironmentIntensity;
                } else if (uHasEnvironment == 1) {
                    vec3 irradianceFallback = texture2D(uEnvironmentMap, environmentUv(N)).rgb;
                    vec3 reflected = reflect(-V, N);
                    vec3 radianceFallback = texture2D(uEnvironmentMap, environmentUv(reflected)).rgb;
                    ambient += (albedo * irradianceFallback * (1.0 - metallic) + radianceFallback * F) * uEnvironmentIntensity;
                }
                float ao = uHasOcclusion == 1 ? texture2D(uOcclusionMap, vUvOcclusion).r : 1.0;
                ambient *= mix(1.0, ao, uOcclusionStrength);
                vec3 emissive = uEmissive;
                if (uHasEmissive == 1) emissive *= pow(max(texture2D(uEmissiveMap, vUvEmissive).rgb, vec3(0.0)), vec3(2.2));
                vec3 color = max(direct + moonDirect + ambient + subsurface + emissive, vec3(0.0));
                if (uHdrOutput == 1) {
                    gl_FragColor = vec4(color, uAlpha * baseSample.a);
                } else {
                    color = max(color * uExposure, vec3(0.0));
                    if (uToneMappingMode == 0) color = clamp((color * (2.51 * color + 0.03)) / (color * (2.43 * color + 0.59) + 0.14), 0.0, 1.0);
                    else if (uToneMappingMode == 1) color = color / (color + vec3(1.0));
                    else color = clamp(color, 0.0, 1.0);
                    vec3 srgbLow = color * 12.92;
                    vec3 srgbHigh = 1.055 * pow(color, vec3(1.0 / 2.4)) - 0.055;
                    vec3 srgb = vec3(color.r <= 0.0031308 ? srgbLow.r : srgbHigh.r,
                        color.g <= 0.0031308 ? srgbLow.g : srgbHigh.g,
                        color.b <= 0.0031308 ? srgbLow.b : srgbHigh.b);
                    gl_FragColor = vec4(srgb, uAlpha * baseSample.a);
                }
            }
        """.trimIndent()
    }
}
