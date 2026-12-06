package com.devimpact.gamestudio.desktop

import com.devimpact.gamestudio.core.EnvironmentTheme
import com.devimpact.gamestudio.core.GameSpec
import org.lwjgl.glfw.GLFW.*
import org.lwjgl.glfw.GLFWErrorCallback
import org.lwjgl.opengl.GL
import org.lwjgl.opengl.GL11.*
import org.lwjgl.system.MemoryUtil.NULL
import java.awt.EventQueue
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.cos
import kotlin.math.sin

/** A single persistent preview window whose scene updates from the latest editor specification. */
object PreviewWindow {
    private val latestSpec = AtomicReference(GameSpec())
    private val latestStatus = AtomicReference<(String) -> Unit>({})
    @Volatile private var previewThread: Thread? = null

    @Synchronized
    fun open(spec: GameSpec, onStatus: (String) -> Unit = {}) {
        latestSpec.set(spec)
        latestStatus.set(onStatus)
        if (previewThread?.isAlive == true) {
            publish("3D preview updated.")
            return
        }
        previewThread = Thread({
            try {
                runPreview()
                publish("3D preview closed.")
            } catch (error: Throwable) {
                publish("Preview failed: ${error.message?.takeIf { it.isNotBlank() } ?: error::class.java.simpleName}")
            } finally {
                synchronized(this) { previewThread = null }
            }
        }, "game-preview").apply { isDaemon = true; start() }
    }

    /** Replaces the scene data for an already-open preview; it never opens a window itself. */
    fun update(spec: GameSpec) { latestSpec.set(spec) }

    private fun publish(message: String) {
        val callback = latestStatus.get()
        EventQueue.invokeLater { callback(message) }
    }

    private fun runPreview() {
        var initialized = false
        var window = NULL
        val errorCallback = GLFWErrorCallback.createPrint(System.err).set()
        try {
            check(glfwInit()) { "GLFW initialization failed. Check the Windows x64 graphics runtime." }
            initialized = true
            glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 2)
            glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 1)
            glfwWindowHint(GLFW_RESIZABLE, GLFW_TRUE)
            val initial = latestSpec.get()
            window = glfwCreateWindow(1100, 720, "${initial.title} - 3D Preview", NULL, NULL)
            check(window != NULL) { "Could not create the OpenGL preview window. Check the graphics driver." }
            glfwMakeContextCurrent(window)
            glfwSwapInterval(1)
            GL.createCapabilities()
            glEnable(GL_DEPTH_TEST)
            glfwSetKeyCallback(window) { handle, key, _, action, _ ->
                if (key == GLFW_KEY_ESCAPE && action == GLFW_PRESS) glfwSetWindowShouldClose(handle, true)
            }

            var t = 0.0
            var lastTitle = initial.title
            while (!glfwWindowShouldClose(window)) {
                val spec = latestSpec.get()
                if (spec.title != lastTitle) {
                    glfwSetWindowTitle(window, "${spec.title} - 3D Preview")
                    lastTitle = spec.title
                }
                val width = IntArray(1)
                val height = IntArray(1)
                glfwGetFramebufferSize(window, width, height)
                glViewport(0, 0, width[0].coerceAtLeast(1), height[0].coerceAtLeast(1))
                val sky = skyColor(spec.theme)
                glClearColor(sky[0], sky[1], sky[2], 1f)
                glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
                glMatrixMode(GL_PROJECTION)
                glLoadIdentity()
                val aspect = width[0].toDouble() / height[0].coerceAtLeast(1)
                val halfHeight = 0.052
                val halfWidth = halfHeight * aspect
                glFrustum(-halfWidth, halfWidth, -halfHeight, halfHeight, 0.1, 100.0)
                glMatrixMode(GL_MODELVIEW)
                glLoadIdentity()
                glTranslatef(0f, -1.25f, -8.5f)
                glRotatef(8f, 1f, 0f, 0f)
                drawTrack(spec.laneCount, spec.theme)
                drawCube(0f, 0.65f, 0f, 0.38f, 0.85f, 0.32f, 0.15f, 0.85f, 0.95f)

                val types = spec.obstacles.ifEmpty { listOf("barrier") }
                val spacing = 3.4f
                for (i in 0..7) {
                    val z = -2.5f - i * spacing + ((t * spec.startSpeed) % spacing).toFloat()
                    val lane = (i % spec.laneCount) - (spec.laneCount - 1) / 2f
                    val type = types[i % types.size].lowercase()
                    val c = obstacleColor(spec.theme, type)
                    when {
                        type.contains("train") -> {
                            drawCube(lane * 1.25f, 0.68f, z, 0.52f, 1.15f, 0.9f, c[0], c[1], c[2])
                            drawCube(lane * 1.25f, 1.5f, z, 0.36f, 0.12f, 0.68f, 0.78f, 0.86f, 0.94f)
                        }
                        type.contains("tunnel") -> {
                            drawCube(lane * 1.25f, 1.2f, z, 0.62f, 0.12f, 0.48f, c[0], c[1], c[2])
                            drawCube(lane * 1.25f - 0.52f, 0.55f, z, 0.1f, 0.65f, 0.48f, c[0], c[1], c[2])
                            drawCube(lane * 1.25f + 0.52f, 0.55f, z, 0.1f, 0.65f, 0.48f, c[0], c[1], c[2])
                        }
                        else -> drawCube(lane * 1.25f, 0.42f, z, 0.55f, 0.8f, 0.55f, c[0], c[1], c[2])
                    }
                    if (i % spec.coinFrequency.coerceIn(1, 20) == 0) {
                        drawCoin(lane * 1.25f, 1.25f, z - 1.4f, (t * 90.0 + i * 40).toFloat())
                    }
                }
                t += 1.0 / 60.0
                glfwSwapBuffers(window)
                glfwPollEvents()
            }
        } finally {
            if (window != NULL) glfwDestroyWindow(window)
            if (initialized) glfwTerminate()
            errorCallback.free()
        }
    }

    private fun skyColor(theme: EnvironmentTheme) = when (theme) {
        EnvironmentTheme.JUNGLE -> floatArrayOf(0.035f, 0.16f, 0.10f)
        EnvironmentTheme.DESERT -> floatArrayOf(0.30f, 0.16f, 0.07f)
        EnvironmentTheme.SNOW -> floatArrayOf(0.34f, 0.43f, 0.56f)
        EnvironmentTheme.FUTURISTIC -> floatArrayOf(0.035f, 0.025f, 0.12f)
        EnvironmentTheme.CITY -> floatArrayOf(0.035f, 0.045f, 0.075f)
    }

    private fun obstacleColor(theme: EnvironmentTheme, type: String): FloatArray {
        if (type.contains("train")) return floatArrayOf(0.25f, 0.58f, 0.88f)
        if (type.contains("tunnel")) return floatArrayOf(0.55f, 0.38f, 0.82f)
        return when (theme) {
            EnvironmentTheme.JUNGLE -> floatArrayOf(0.25f, 0.78f, 0.32f)
            EnvironmentTheme.DESERT -> floatArrayOf(0.88f, 0.58f, 0.22f)
            EnvironmentTheme.SNOW -> floatArrayOf(0.72f, 0.86f, 0.96f)
            EnvironmentTheme.FUTURISTIC -> floatArrayOf(0.95f, 0.32f, 0.62f)
            EnvironmentTheme.CITY -> floatArrayOf(0.95f, 0.32f, 0.22f)
        }
    }

    private fun drawTrack(lanes: Int, theme: EnvironmentTheme) {
        val ground = when (theme) {
            EnvironmentTheme.JUNGLE -> floatArrayOf(0.10f, 0.25f, 0.13f)
            EnvironmentTheme.DESERT -> floatArrayOf(0.48f, 0.31f, 0.16f)
            EnvironmentTheme.SNOW -> floatArrayOf(0.65f, 0.72f, 0.80f)
            EnvironmentTheme.FUTURISTIC -> floatArrayOf(0.12f, 0.08f, 0.24f)
            EnvironmentTheme.CITY -> floatArrayOf(0.16f, 0.19f, 0.25f)
        }
        drawCube(0f, -0.12f, -9f, lanes * 1.25f + 0.7f, 0.18f, 24f, ground[0], ground[1], ground[2])
        for (i in 1 until lanes) {
            val x = (i - lanes / 2f - 0.5f) * 1.25f
            drawCube(x, -0.015f, -9f, 0.025f, 0.025f, 24f, 0.55f, 0.65f, 0.75f)
        }
    }

    private fun drawCoin(x: Float, y: Float, z: Float, rotation: Float) {
        glPushMatrix(); glTranslatef(x, y, z); glRotatef(rotation, 0f, 1f, 0f)
        glColor3f(1f, 0.78f, 0.12f); glBegin(GL_TRIANGLE_FAN); glVertex3f(0f, 0f, 0f)
        for (i in 0..24) {
            val a = i * Math.PI * 2.0 / 24.0
            glVertex3d(cos(a) * 0.22, sin(a) * 0.22, 0.02)
        }
        glEnd(); glPopMatrix()
    }

    private fun drawCube(x: Float, y: Float, z: Float, sx: Float, sy: Float, sz: Float, r: Float, g: Float, b: Float) {
        glPushMatrix(); glTranslatef(x, y, z); glScalef(sx, sy, sz); glColor3f(r, g, b); glBegin(GL_QUADS)
        val faces = arrayOf(
            floatArrayOf(-1f,-1f,1f, 1f,-1f,1f, 1f,1f,1f, -1f,1f,1f),
            floatArrayOf(-1f,-1f,-1f, -1f,1f,-1f, 1f,1f,-1f, 1f,-1f,-1f),
            floatArrayOf(-1f,1f,-1f, -1f,1f,1f, 1f,1f,1f, 1f,1f,-1f),
            floatArrayOf(-1f,-1f,-1f, 1f,-1f,-1f, 1f,-1f,1f, -1f,-1f,1f),
            floatArrayOf(1f,-1f,-1f, 1f,1f,-1f, 1f,1f,1f, 1f,-1f,1f),
            floatArrayOf(-1f,-1f,-1f, -1f,-1f,1f, -1f,1f,1f, -1f,1f,-1f)
        )
        faces.forEach { face -> for (i in face.indices step 3) glVertex3f(face[i], face[i + 1], face[i + 2]) }
        glEnd(); glPopMatrix()
    }
}
