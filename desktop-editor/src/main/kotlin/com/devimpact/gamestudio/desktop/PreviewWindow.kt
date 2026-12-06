package com.devimpact.gamestudio.desktop

import com.devimpact.gamestudio.core.GameSpec
import org.lwjgl.glfw.GLFW.*
import org.lwjgl.opengl.GL
import org.lwjgl.opengl.GL11.*
import org.lwjgl.system.MemoryUtil.NULL
import kotlin.math.cos
import kotlin.math.sin

object PreviewWindow {
    fun open(spec: GameSpec) {
        Thread({ runPreview(spec) }, "game-preview").apply { isDaemon = true; start() }
    }

    private fun runPreview(spec: GameSpec) {
        check(glfwInit()) { "GLFW initialization failed. The preview currently targets Windows." }
        glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 2)
        glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 1)
        glfwWindowHint(GLFW_RESIZABLE, GLFW_FALSE)
        val window = glfwCreateWindow(1100, 720, "${spec.title} - 3D Preview", NULL, NULL)
        check(window != NULL) { glfwTerminate(); "Could not create OpenGL preview window." }
        glfwMakeContextCurrent(window)
        glfwSwapInterval(1)
        GL.createCapabilities()
        glEnable(GL_DEPTH_TEST)
        glfwSetKeyCallback(window) { handle, key, _, action, _ ->
            if (key == GLFW_KEY_ESCAPE && action == GLFW_PRESS) glfwSetWindowShouldClose(handle, true)
        }
        var t = 0.0
        while (!glfwWindowShouldClose(window)) {
            glViewport(0, 0, 1100, 720)
            glClearColor(0.035f, 0.045f, 0.075f, 1f)
            glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
            glMatrixMode(GL_PROJECTION); glLoadIdentity()
            glFrustum(-0.076, 0.076, -0.05, 0.05, 0.1, 100.0)
            glMatrixMode(GL_MODELVIEW); glLoadIdentity()
            glTranslatef(0f, -1.25f, -8.5f); glRotatef(8f, 1f, 0f, 0f)
            drawTrack(spec.laneCount)
            drawCube(0f, 0.65f, 0f, 0.38f, 0.85f, 0.32f, 0.15f, 0.85f, 0.95f)
            for (i in 0..5) {
                val z = -2.5f - i * 3.4f + ((t * 5.0) % 3.4).toFloat()
                val lane = (i % spec.laneCount) - (spec.laneCount - 1) / 2f
                drawCube(lane * 1.25f, 0.42f, z, 0.55f, 0.8f, 0.55f, 0.95f, 0.32f, 0.22f)
                drawCoin(lane * 1.25f, 1.25f, z - 1.4f, (t * 90.0 + i * 40).toFloat())
            }
            t += 1.0 / 60.0
            glfwSwapBuffers(window); glfwPollEvents()
        }
        glfwDestroyWindow(window); glfwTerminate()
    }

    private fun drawTrack(lanes: Int) {
        drawCube(0f, -0.12f, -9f, lanes * 1.25f + 0.7f, 0.18f, 24f, 0.16f, 0.19f, 0.25f)
        for (i in 1 until lanes) {
            val x = (i - lanes / 2f - 0.5f) * 1.25f
            drawCube(x, -0.015f, -9f, 0.025f, 0.025f, 24f, 0.55f, 0.65f, 0.75f)
        }
    }

    private fun drawCoin(x: Float, y: Float, z: Float, rotation: Float) {
        glPushMatrix(); glTranslatef(x, y, z); glRotatef(rotation, 0f, 1f, 0f)
        glColor3f(1f, 0.78f, 0.12f)
        glBegin(GL_TRIANGLE_FAN); glVertex3f(0f, 0f, 0f)
        for (i in 0..24) {
            val a = i * Math.PI * 2.0 / 24.0
            glVertex3d(cos(a) * 0.22, sin(a) * 0.22, 0.02)
        }
        glEnd(); glPopMatrix()
    }

    private fun drawCube(x: Float, y: Float, z: Float, sx: Float, sy: Float, sz: Float, r: Float, g: Float, b: Float) {
        glPushMatrix(); glTranslatef(x, y, z); glScalef(sx, sy, sz); glColor3f(r, g, b)
        glBegin(GL_QUADS)
        val faces = arrayOf(
            floatArrayOf(-1f,-1f,1f, 1f,-1f,1f, 1f,1f,1f, -1f,1f,1f),
            floatArrayOf(-1f,-1f,-1f, -1f,1f,-1f, 1f,1f,-1f, 1f,-1f,-1f),
            floatArrayOf(-1f,1f,-1f, -1f,1f,1f, 1f,1f,1f, 1f,1f,-1f),
            floatArrayOf(-1f,-1f,-1f, 1f,-1f,-1f, 1f,-1f,1f, -1f,-1f,1f),
            floatArrayOf(1f,-1f,-1f, 1f,1f,-1f, 1f,1f,1f, 1f,-1f,1f),
            floatArrayOf(-1f,-1f,-1f, -1f,-1f,1f, -1f,1f,1f, -1f,1f,-1f)
        )
        faces.forEach { face -> for (i in face.indices step 3) glVertex3f(face[i], face[i+1], face[i+2]) }
        glEnd(); glPopMatrix()
    }
}
