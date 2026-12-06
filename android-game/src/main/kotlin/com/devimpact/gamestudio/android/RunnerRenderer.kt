package com.devimpact.gamestudio.android

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import com.devimpact.gamestudio.core.RunnerState
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

class RunnerRenderer(private val state: RunnerState) : GLSurfaceView.Renderer {
    private var program = 0
    private var mvpLocation = 0
    private var colorLocation = 0
    private lateinit var vertices: FloatBuffer
    private val projection = FloatArray(16)
    private val view = FloatArray(16)
    private val model = FloatArray(16)
    private val viewProjection = FloatArray(16)
    private val mvp = FloatArray(16)
    private var lastFrameNanos = 0L

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0.025f, 0.035f, 0.065f, 1f)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        val vertexShader = compile(GLES30.GL_VERTEX_SHADER, """
            #version 300 es
            layout(location=0) in vec3 aPosition;
            uniform mat4 uMvp;
            void main(){ gl_Position = uMvp * vec4(aPosition,1.0); }
        """.trimIndent())
        val fragmentShader = compile(GLES30.GL_FRAGMENT_SHADER, """
            #version 300 es
            precision mediump float;
            uniform vec4 uColor;
            out vec4 fragColor;
            void main(){ fragColor=uColor; }
        """.trimIndent())
        program = GLES30.glCreateProgram()
        GLES30.glAttachShader(program, vertexShader)
        GLES30.glAttachShader(program, fragmentShader)
        GLES30.glLinkProgram(program)
        val linked = IntArray(1)
        GLES30.glGetProgramiv(program, GLES30.GL_LINK_STATUS, linked, 0)
        check(linked[0] == GLES30.GL_TRUE) { "OpenGL program link failed: " + GLES30.glGetProgramInfoLog(program) }
        GLES30.glDeleteShader(vertexShader); GLES30.glDeleteShader(fragmentShader)
        mvpLocation = GLES30.glGetUniformLocation(program, "uMvp")
        colorLocation = GLES30.glGetUniformLocation(program, "uColor")
        val cube = floatArrayOf(
            -1f,-1f,1f, 1f,-1f,1f, 1f,1f,1f, -1f,-1f,1f, 1f,1f,1f, -1f,1f,1f,
            -1f,-1f,-1f, -1f,1f,-1f, 1f,1f,-1f, -1f,-1f,-1f, 1f,1f,-1f, 1f,-1f,-1f,
            -1f,1f,-1f, -1f,1f,1f, 1f,1f,1f, -1f,1f,-1f, 1f,1f,1f, 1f,1f,-1f,
            -1f,-1f,-1f, 1f,-1f,-1f, 1f,-1f,1f, -1f,-1f,-1f, 1f,-1f,1f, -1f,-1f,1f,
            1f,-1f,-1f, 1f,1f,-1f, 1f,1f,1f, 1f,-1f,-1f, 1f,1f,1f, 1f,-1f,1f,
            -1f,-1f,-1f, -1f,-1f,1f, -1f,1f,1f, -1f,-1f,-1f, -1f,1f,1f, -1f,1f,-1f
        )
        vertices = ByteBuffer.allocateDirect(cube.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        vertices.put(cube).position(0)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES30.glViewport(0, 0, width, height)
        Matrix.perspectiveM(projection, 0, 60f, width.toFloat() / height.coerceAtLeast(1), 0.1f, 100f)
        Matrix.setLookAtM(view, 0, 0f, 3.4f, 8.5f, 0f, 0.4f, -4f, 0f, 1f, 0f)
        Matrix.multiplyMM(viewProjection, 0, projection, 0, view, 0)
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime()
        if (lastFrameNanos != 0L) state.update((now - lastFrameNanos) / 1_000_000_000f)
        lastFrameNanos = now
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        GLES30.glUseProgram(program)
        vertices.position(0)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 12, vertices)
        drawBox(0f, -0.18f, -8f, 2.5f, 0.15f, 14f, 0.16f, 0.2f, 0.27f)
        drawBox(-0.85f, -0.02f, -8f, 0.025f, 0.02f, 14f, 0.65f, 0.72f, 0.8f)
        drawBox(0.85f, -0.02f, -8f, 0.025f, 0.02f, 14f, 0.65f, 0.72f, 0.8f)
        val playerX = (state.lane - 1) * 0.85f
        drawBox(playerX, 0.65f, 0f, 0.28f, 0.62f, 0.25f, 0.1f, 0.78f, 0.95f)
        for (i in 0..4) {
            val z = -2.5f - i * 2.4f
            val laneX = (i % 3 - 1) * 0.85f
            drawBox(laneX, 0.4f, z, 0.34f, 0.42f, 0.34f, 0.92f, 0.27f, 0.18f)
        }
        GLES30.glDisableVertexAttribArray(0)
    }

    private fun drawBox(x: Float, y: Float, z: Float, sx: Float, sy: Float, sz: Float, r: Float, g: Float, b: Float) {
        Matrix.setIdentityM(model, 0)
        Matrix.translateM(model, 0, x, y, z)
        Matrix.scaleM(model, 0, sx, sy, sz)
        Matrix.multiplyMM(mvp, 0, viewProjection, 0, model, 0)
        GLES30.glUniformMatrix4fv(mvpLocation, 1, false, mvp, 0)
        GLES30.glUniform4f(colorLocation, r, g, b, 1f)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 36)
    }

    private fun compile(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        val compiled = IntArray(1)
        GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, compiled, 0)
        check(compiled[0] == GLES30.GL_TRUE) { "OpenGL shader compile failed: " + GLES30.glGetShaderInfoLog(shader) }
        return shader
    }
}
