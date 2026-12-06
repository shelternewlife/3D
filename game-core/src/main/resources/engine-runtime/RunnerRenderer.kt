package com.devimpact.gamestudio.android

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import com.devimpact.gamestudio.core.EndlessRunnerEngine
import com.devimpact.gamestudio.core.WorldEntityType
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/** OpenGL ES 3 renderer driven by the shared, JVM-tested game simulation. */
class RunnerRenderer(private val engine: EndlessRunnerEngine) : GLSurfaceView.Renderer {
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
    private var aspectRatio = 1f

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glClearColor(0.025f, 0.035f, 0.065f, 1f)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glCullFace(GLES30.GL_BACK)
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
        GLES30.glDeleteShader(vertexShader)
        GLES30.glDeleteShader(fragmentShader)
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
        aspectRatio = width.toFloat() / height.coerceAtLeast(1)
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime()
        val frame = if (lastFrameNanos != 0L) {
            engine.update((now - lastFrameNanos) / 1_000_000_000f)
        } else {
            engine.snapshot()
        }
        lastFrameNanos = now
        val camera = frame.camera
        Matrix.perspectiveM(projection, 0, camera.fieldOfViewDegrees, aspectRatio, camera.nearPlane, camera.farPlane)
        Matrix.setLookAtM(
            view, 0,
            camera.position.x, camera.position.y, camera.position.z,
            camera.target.x, camera.target.y, camera.target.z,
            0f, 1f, 0f
        )
        Matrix.multiplyMM(viewProjection, 0, projection, 0, view, 0)

        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        GLES30.glUseProgram(program)
        vertices.position(0)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 12, vertices)

        val halfTrack = engine.settings.laneCount * engine.settings.laneWidth * 0.5f + 0.8f
        drawBox(0f, -0.18f, -75f, halfTrack, 0.18f, 100f, 0.12f, 0.16f, 0.23f)
        for (lane in 1 until engine.settings.laneCount) {
            val x = (lane - engine.settings.laneCount / 2f - 0.5f) * engine.settings.laneWidth
            drawBox(x, -0.015f, -75f, 0.025f, 0.02f, 100f, 0.25f, 0.72f, 0.86f)
        }

        val player = frame.player
        val playerHeight = if (player.isSliding) 0.42f else 1.45f
        val playerY = if (player.isSliding) 0.24f else player.position.y + playerHeight * 0.5f
        drawBox(player.position.x, playerY, 0f, 0.42f, playerHeight * 0.5f, 0.34f, 0.08f, 0.78f, 0.96f)

        frame.entities.forEach { entity ->
            val x = (entity.lane - (engine.settings.laneCount - 1) / 2f) * engine.settings.laneWidth
            when (entity.type) {
                WorldEntityType.BARRIER ->
                    drawBox(x, entity.height * 0.5f, entity.z, entity.width * 0.5f, entity.height * 0.5f, entity.depth * 0.5f, 0.94f, 0.24f, 0.18f)
                WorldEntityType.TRAIN -> {
                    drawBox(x, entity.height * 0.5f, entity.z, entity.width * 0.5f, entity.height * 0.5f, entity.depth * 0.5f, 0.18f, 0.48f, 0.88f)
                    drawBox(x, entity.height * 0.78f, entity.z + entity.depth * 0.08f, entity.width * 0.34f, 0.12f, entity.depth * 0.28f, 0.72f, 0.88f, 0.98f)
                }
                WorldEntityType.TUNNEL -> {
                    drawBox(x, entity.height, entity.z, entity.width * 0.5f, 0.12f, entity.depth * 0.5f, 0.56f, 0.32f, 0.82f)
                    drawBox(x - entity.width * 0.48f, entity.height * 0.5f, entity.z, 0.1f, entity.height * 0.5f, entity.depth * 0.5f, 0.56f, 0.32f, 0.82f)
                    drawBox(x + entity.width * 0.48f, entity.height * 0.5f, entity.z, 0.1f, entity.height * 0.5f, entity.depth * 0.5f, 0.56f, 0.32f, 0.82f)
                }
                WorldEntityType.COIN ->
                    drawBox(x, 0.85f, entity.z, 0.18f, 0.28f, 0.08f, 1f, 0.78f, 0.12f)
            }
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
