package com.devimpact.gamestudio.android

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.graphics.BitmapFactory
import android.opengl.GLUtils
import com.devimpact.gamestudio.core.CameraRig
import com.devimpact.gamestudio.core.EndlessRunnerEngine
import com.devimpact.gamestudio.core.Material3D
import com.devimpact.gamestudio.core.MeshAsset
import com.devimpact.gamestudio.core.MeshPrimitive
import com.devimpact.gamestudio.core.Scene3D
import com.devimpact.gamestudio.core.SceneNode
import com.devimpact.gamestudio.core.Transform3D
import com.devimpact.gamestudio.core.EngineSnapshot
import com.devimpact.gamestudio.core.ParticleEmitter3D
import com.devimpact.gamestudio.core.Vec3
import com.devimpact.gamestudio.core.GltfVertex
import com.devimpact.gamestudio.core.GltfSkinning
import com.devimpact.gamestudio.core.WorldEntityType
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.util.concurrent.atomic.AtomicReference
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.sin

/** OpenGL ES 3 renderer driven by the shared, JVM-tested game simulation. */
class RunnerRenderer(private val engine: EndlessRunnerEngine, private val onFrame: (EngineSnapshot) -> Unit = {}) : GLSurfaceView.Renderer {
    private var program = 0
    private var mvpLocation = 0
    private var modelLocation = 0
    private var colorLocation = 0
    private var materialLocation = 0
    private var cameraLocation = 0
    private var jointMatricesLocation = 0
    private var skinningLocation = 0
    private lateinit var vertices: FloatBuffer
    private val projection = FloatArray(16)
    private val view = FloatArray(16)
    private val model = FloatArray(16)
    private val viewProjection = FloatArray(16)
    private val mvp = FloatArray(16)
    private var lastFrameNanos = 0L
    private var elapsedSeconds = 0f
    @Volatile private var primaryAnimation = 0
    @Volatile private var secondaryAnimation = -1
    @Volatile private var animationBlendWeight = 0f
    private var aspectRatio = 1f
    private var lastCoinCount = 0
    private var frameCounter = 0
    private val particles = ParticleEmitter3D(96, 0.72f, 0x3D5EED)
    private val scene = Scene3D()
    private val cameraRig = CameraRig()
    private val pendingGltf = AtomicReference<com.devimpact.gamestudio.core.GltfModel?>(null)
    private var activeGltf: com.devimpact.gamestudio.core.GltfModel? = null
    private val gltfMeshes = mutableListOf<GpuGltfPrimitive>()
    private data class GpuGltfPrimitive(val meshIndex: Int, val vertexBuffer: Int, val indexBuffer: Int, val indexCount: Int, val baseColorTexture: Int, val metallicRoughnessTexture: Int, val normalTexture: Int, val occlusionTexture: Int, val emissiveTexture: Int, val color: FloatArray, val metallic: Float, val roughness: Float, val emissive: FloatArray, val normalScale: Float, val occlusionStrength: Float, val sourceVertices: List<GltfVertex>, val sourceVertexData: FloatArray)

    init {
        scene.registerAsset(MeshAsset("track", MeshPrimitive.CUBE, Material3D("track surface", engine.settings.groundColor, metallic = 0.22f, roughness = 0.86f)))
        scene.registerAsset(MeshAsset("lane-guide", MeshPrimitive.CUBE, Material3D("lane guide", Vec3(0.25f, 0.72f, 0.86f), metallic = 0.72f, roughness = 0.24f, emissive = Vec3(0.02f, 0.08f, 0.12f))))
        val halfTrack = engine.settings.laneCount * engine.settings.laneWidth * 0.5f + 0.8f
        scene.addNode(SceneNode("track-root", "track", Transform3D(position = Vec3(0f, -0.18f, -75f), scale = Vec3(halfTrack, 0.18f, 100f))))
        for (lane in 1 until engine.settings.laneCount) {
            val x = (lane - engine.settings.laneCount / 2f - 0.5f) * engine.settings.laneWidth
            scene.addNode(SceneNode("lane-guide-$lane", "lane-guide", Transform3D(position = Vec3(x, -0.015f, -75f), scale = Vec3(0.025f, 0.02f, 100f))))
        }
    }

    fun loadGltf(bytes: ByteArray, resourceResolver: (String) -> ByteArray? = { null }) {
        pendingGltf.set(com.devimpact.gamestudio.core.GltfImporter.load(bytes, resourceResolver))
    }

    /** Cross-fades two imported glTF clips; use secondary=-1 to play only the primary clip. */
    fun setAnimationBlend(primary: Int, secondary: Int = -1, weight: Float = 0f) {
        require(primary >= 0 && secondary >= -1) { "Animation indices must be non-negative, or -1 for no secondary clip." }
        primaryAnimation = primary
        secondaryAnimation = secondary
        animationBlendWeight = weight.coerceIn(0f, 1f)
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        val sky = engine.settings.skyColor
        GLES30.glClearColor(sky.x, sky.y, sky.z, 1f)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glCullFace(GLES30.GL_BACK)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        val vertexShader = compile(GLES30.GL_VERTEX_SHADER, """
            #version 300 es
            layout(location=0) in vec3 aPosition;
            layout(location=1) in vec3 aNormal;
            layout(location=2) in vec2 aUv;
            layout(location=3) in vec4 aJoints;
            layout(location=4) in vec4 aWeights;
            out vec2 vUv;
            uniform mat4 uMvp;
            uniform mat4 uModel;
            uniform mat4 uJointMatrices[48];
            uniform int uSkinning;
            out vec3 vNormal;
            out vec3 vWorldPosition;
            void main() {
                mat4 skin = mat4(1.0);
                if (uSkinning == 1) {
                    skin = mat4(0.0);
                    for (int i = 0; i < 4; ++i) {
                        int joint = int(aJoints[i] + 0.5);
                        skin += uJointMatrices[joint] * aWeights[i];
                    }
                }
                vec4 localPosition = skin * vec4(aPosition, 1.0);
                vec4 world = uModel * localPosition;
                vWorldPosition = world.xyz;
                vUv = aUv;
                vNormal = normalize(transpose(inverse(mat3(uModel))) * transpose(inverse(mat3(skin))) * aNormal);
                gl_Position = uMvp * localPosition;
            }
        """.trimIndent())
        val fragmentShader = compile(GLES30.GL_FRAGMENT_SHADER, """
            #version 300 es
            precision highp float;
            in vec3 vNormal;
            in vec3 vWorldPosition;
            in vec2 vUv;
            uniform sampler2D uTexture;
            uniform int uHasTexture;
            uniform vec4 uColor;
            uniform vec3 uMaterial;
            uniform vec3 uCamera;
            out vec4 fragColor;
            void main() {
                vec3 n = normalize(vNormal);
                vec3 lightDir = normalize(vec3(-0.38, 0.82, 0.44));
                vec3 viewDir = normalize(uCamera - vWorldPosition);
                vec3 halfDir = normalize(lightDir + viewDir);
                float diffuse = max(dot(n, lightDir), 0.0);
                float roughness = clamp(uMaterial.y, 0.04, 1.0);
                float shininess = mix(96.0, 5.0, roughness);
                float specular = pow(max(dot(n, halfDir), 0.0), shininess);
                float metallic = clamp(uMaterial.x, 0.0, 1.0);
                float surfaceGrain = sin(vWorldPosition.x * 34.0) * sin(vWorldPosition.y * 29.0) * sin(vWorldPosition.z * 31.0);
                vec4 texel = uHasTexture == 1 ? texture(uTexture, vUv) : vec4(1.0);
                vec3 base = uColor.rgb * texel.rgb * (0.975 + surfaceGrain * 0.025);
                vec3 diffuseColor = base * (0.22 + 0.78 * diffuse);
                vec3 specularColor = mix(vec3(0.32), base, metallic) * specular * (1.0 - roughness * 0.55);
                vec3 lit = diffuseColor + specularColor + base * uMaterial.z;
                fragColor = vec4(lit, uColor.a * texel.a);
            }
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
        modelLocation = GLES30.glGetUniformLocation(program, "uModel")
        colorLocation = GLES30.glGetUniformLocation(program, "uColor")
        materialLocation = GLES30.glGetUniformLocation(program, "uMaterial")
        cameraLocation = GLES30.glGetUniformLocation(program, "uCamera")
        jointMatricesLocation = GLES30.glGetUniformLocation(program, "uJointMatrices[0]")
        skinningLocation = GLES30.glGetUniformLocation(program, "uSkinning")

        val cube = floatArrayOf(
            -1f,-1f,1f, 1f,-1f,1f, 1f,1f,1f, -1f,-1f,1f, 1f,1f,1f, -1f,1f,1f,
            -1f,-1f,-1f, -1f,1f,-1f, 1f,1f,-1f, -1f,-1f,-1f, 1f,1f,-1f, 1f,-1f,-1f,
            -1f,1f,-1f, -1f,1f,1f, 1f,1f,1f, -1f,1f,-1f, 1f,1f,1f, 1f,1f,-1f,
            -1f,-1f,-1f, 1f,-1f,-1f, 1f,-1f,1f, -1f,-1f,-1f, 1f,-1f,1f, -1f,-1f,1f,
            1f,-1f,-1f, 1f,1f,-1f, 1f,1f,1f, 1f,-1f,-1f, 1f,1f,1f, 1f,-1f,1f,
            -1f,-1f,-1f, -1f,-1f,1f, -1f,1f,1f, -1f,-1f,-1f, -1f,1f,1f, -1f,1f,-1f
        )
        val faceNormals = arrayOf(
            floatArrayOf(0f,0f,1f), floatArrayOf(0f,0f,-1f),
            floatArrayOf(0f,1f,0f), floatArrayOf(0f,-1f,0f),
            floatArrayOf(1f,0f,0f), floatArrayOf(-1f,0f,0f)
        )
        val interleaved = FloatArray(36 * 6)
        for (vertex in 0 until 36) {
            val face = vertex / 6
            for (axis in 0..2) {
                interleaved[vertex * 6 + axis] = cube[vertex * 3 + axis]
                interleaved[vertex * 6 + 3 + axis] = faceNormals[face][axis]
            }
        }
        vertices = ByteBuffer.allocateDirect(interleaved.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        vertices.put(interleaved).position(0)
        activeGltf?.let { pendingGltf.set(it) }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES30.glViewport(0, 0, width, height)
        aspectRatio = width.toFloat() / height.coerceAtLeast(1)
    }

    override fun onDrawFrame(gl: GL10?) {
        val now = System.nanoTime()
        val dt = if (lastFrameNanos == 0L) 0f else ((now - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
        lastFrameNanos = now
        elapsedSeconds += dt
        val frame = if (dt > 0f) engine.update(dt) else engine.snapshot()
        if (frame.coins < lastCoinCount) particles.clear()
        if (frame.coins > lastCoinCount) particles.burst(frame.player.position + Vec3(0f, 1.1f, 0f), 16 * (frame.coins - lastCoinCount))
        lastCoinCount = frame.coins
        frameCounter++
        if (frameCounter % 8 == 0) onFrame(frame)
        cameraRig.follow(frame)
        val camera = cameraRig.camera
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
        syncImportedModel()
        GLES30.glUniform3f(cameraLocation, camera.position.x, camera.position.y, camera.position.z)
        vertices.position(0)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 24, vertices)
        vertices.position(3)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, 24, vertices)

        activeGltf?.let { modelData ->
            val pose = GltfSkinning.evaluate(modelData, elapsedSeconds, primaryAnimation, secondaryAnimation, animationBlendWeight)
            modelData.nodes.forEachIndexed { nodeIndex, node ->
                val meshIndex = node.meshIndex ?: return@forEachIndexed
                gltfMeshes.filter { it.meshIndex == meshIndex }.forEach { mesh ->
                    drawImportedPrimitive(mesh, pose.worldMatrices[nodeIndex], pose.skinMatrices(nodeIndex))
                }
            }
        }
        GLES30.glUniform1i(skinningLocation, 0)
        GLES30.glDisableVertexAttribArray(3)
        GLES30.glDisableVertexAttribArray(4)
        GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uHasTexture"), 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        vertices.position(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 24, vertices)
        vertices.position(3)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, 24, vertices)
        GLES30.glDisableVertexAttribArray(2)

        scene.visibleNodes().forEach { (node, asset) ->
            val p = node.transform.position
            val s = node.transform.scale
            val material = asset.material
            drawBox(p.x, p.y, p.z, s.x, s.y, s.z, material.baseColor.x, material.baseColor.y, material.baseColor.z,
                metallic = material.metallic, roughness = material.roughness,
                emissive = maxOf(material.emissive.x, material.emissive.y, material.emissive.z))
        }

        val player = frame.player
        if (player.isSliding) {
            drawBox(player.position.x, 0.28f, 0f, 0.68f, 0.25f, 0.34f, engine.settings.playerColor.x, engine.settings.playerColor.y, engine.settings.playerColor.z, metallic = 0.25f, roughness = 0.32f)
        } else {
            val bob = sin(elapsedSeconds * 13f) * 0.045f
            drawBox(player.position.x, player.position.y + 0.82f + bob, 0f, 0.34f, 0.58f, 0.27f, engine.settings.playerColor.x, engine.settings.playerColor.y, engine.settings.playerColor.z, metallic = 0.25f, roughness = 0.32f)
            drawBox(player.position.x, player.position.y + 1.48f + bob, -0.02f, 0.25f, 0.22f, 0.24f, 0.12f, 0.18f, 0.28f, metallic = 0.6f, roughness = 0.18f)
            val armSwing = sin(elapsedSeconds * 13f) * 0.22f
            drawBox(player.position.x - 0.42f, player.position.y + 0.78f + bob, 0f, 0.09f, 0.32f, 0.1f, 0.92f, 0.34f, 0.16f, rotationZ = armSwing)
            drawBox(player.position.x + 0.42f, player.position.y + 0.78f - bob, 0f, 0.09f, 0.32f, 0.1f, 0.92f, 0.34f, 0.16f, rotationZ = -armSwing)
        }

        frame.entities.forEach { entity ->
            val x = (entity.lane - (engine.settings.laneCount - 1) / 2f) * engine.settings.laneWidth
            when (entity.type) {
                WorldEntityType.BARRIER ->
                    drawBox(x, entity.height * 0.5f, entity.z, entity.width * 0.5f, entity.height * 0.5f, entity.depth * 0.5f, engine.settings.obstacleColor.x, engine.settings.obstacleColor.y, engine.settings.obstacleColor.z, metallic = 0.12f, roughness = 0.42f)
                WorldEntityType.TRAIN -> {
                    drawBox(x, entity.height * 0.5f, entity.z, entity.width * 0.5f, entity.height * 0.5f, entity.depth * 0.5f, 0.18f, 0.48f, 0.88f, metallic = 0.82f, roughness = 0.2f)
                    drawBox(x, entity.height * 0.78f, entity.z + entity.depth * 0.08f, entity.width * 0.34f, 0.12f, entity.depth * 0.28f, 0.72f, 0.88f, 0.98f, metallic = 0.5f, roughness = 0.12f, emissive = 0.22f)
                }
                WorldEntityType.TUNNEL -> {
                    drawBox(x, entity.height, entity.z, entity.width * 0.5f, 0.12f, entity.depth * 0.5f, 0.56f, 0.32f, 0.82f, metallic = 0.55f, roughness = 0.28f)
                    drawBox(x - entity.width * 0.48f, entity.height * 0.5f, entity.z, 0.1f, entity.height * 0.5f, entity.depth * 0.5f, 0.56f, 0.32f, 0.82f, metallic = 0.55f, roughness = 0.28f)
                    drawBox(x + entity.width * 0.48f, entity.height * 0.5f, entity.z, 0.1f, entity.height * 0.5f, entity.depth * 0.5f, 0.56f, 0.32f, 0.82f, metallic = 0.55f, roughness = 0.28f)
                }
                WorldEntityType.COIN ->
                    drawBox(x, 0.85f, entity.z, 0.18f, 0.28f, 0.08f, engine.settings.coinColor.x, engine.settings.coinColor.y, engine.settings.coinColor.z, metallic = 0.95f, roughness = 0.14f, emissive = 0.25f, rotationY = (elapsedSeconds * 120f) % 360f)
            }
        }

        particles.update(dt).forEach { particle ->
            val alpha = (1f - particle.ageSeconds / particle.lifetimeSeconds).coerceIn(0f, 1f)
            drawBox(particle.position.x, particle.position.y, particle.position.z, 0.035f, 0.035f, 0.035f, 1f, 0.68f, 0.16f, emissive = 0.4f * alpha, roughness = 0.4f)
        }
        GLES30.glDisableVertexAttribArray(4)
        GLES30.glDisableVertexAttribArray(3)
        GLES30.glDisableVertexAttribArray(2)
        GLES30.glDisableVertexAttribArray(1)
        GLES30.glDisableVertexAttribArray(0)
    }


    private fun syncImportedModel() {
        val next = pendingGltf.getAndSet(null) ?: return
        gltfMeshes.forEach { mesh ->
            GLES30.glDeleteBuffers(1, intArrayOf(mesh.vertexBuffer), 0)
            GLES30.glDeleteBuffers(1, intArrayOf(mesh.indexBuffer), 0)
            val textureIds = intArrayOf(mesh.baseColorTexture, mesh.metallicRoughnessTexture, mesh.normalTexture, mesh.occlusionTexture, mesh.emissiveTexture).filter { it != 0 }.toIntArray()
            if (textureIds.isNotEmpty()) GLES30.glDeleteTextures(textureIds.size, textureIds, 0)
        }
        gltfMeshes.clear()
        next.primitives.forEach { primitive ->
            val interleaved = FloatArray(primitive.vertices.size * 16)
            primitive.vertices.forEachIndexed { index, vertex ->
                val offset = index * 16
                interleaved[offset] = vertex.position.x
                interleaved[offset + 1] = vertex.position.y
                interleaved[offset + 2] = vertex.position.z
                interleaved[offset + 3] = vertex.normal.x
                interleaved[offset + 4] = vertex.normal.y
                interleaved[offset + 5] = vertex.normal.z
                interleaved[offset + 6] = vertex.uv.first
                interleaved[offset + 7] = vertex.uv.second
                for (k in 0..3) {
                    interleaved[offset + 8 + k] = vertex.joints[k].toFloat()
                    interleaved[offset + 12 + k] = vertex.weights[k]
                }
            }
            val vertexData = ByteBuffer.allocateDirect(interleaved.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(interleaved).apply { position(0) }
            val indexData = ByteBuffer.allocateDirect(primitive.indices.size * 4).order(ByteOrder.nativeOrder()).asIntBuffer().put(primitive.indices).apply { position(0) }
            val ids = IntArray(2)
            GLES30.glGenBuffers(2, ids, 0)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, ids[0])
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, interleaved.size * 4, vertexData, GLES30.GL_STATIC_DRAW)
            GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ids[1])
            GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, primitive.indices.size * 4, indexData, GLES30.GL_STATIC_DRAW)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
            GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
            val material = primitive.material
            fun uploadImage(bytes: ByteArray?): Int {
                if (bytes == null) return 0
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    ?: error("Could not decode a glTF material texture image.")
                val texture = IntArray(1)
                GLES30.glGenTextures(1, texture, 0)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture[0])
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR_MIPMAP_LINEAR)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_REPEAT)
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_REPEAT)
                GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
                GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
                bitmap.recycle()
                return texture[0]
            }
            gltfMeshes += GpuGltfPrimitive(
                primitive.meshIndex, ids[0], ids[1], primitive.indices.size,
                uploadImage(material.baseColorImage), uploadImage(material.metallicRoughnessImage),
                uploadImage(material.normalImage), uploadImage(material.occlusionImage), uploadImage(material.emissiveImage),
                floatArrayOf(material.baseColor.x, material.baseColor.y, material.baseColor.z, material.alpha),
                material.metallic, material.roughness,
                floatArrayOf(material.emissive.x, material.emissive.y, material.emissive.z),
                material.normalScale, material.occlusionStrength, primitive.vertices, interleaved)
        }
        activeGltf = next
    }

    private fun drawImportedPrimitive(mesh: GpuGltfPrimitive, transform: FloatArray, palette: List<FloatArray>) {
        Matrix.multiplyMM(mvp, 0, viewProjection, 0, transform, 0)
        GLES30.glUniformMatrix4fv(mvpLocation, 1, false, mvp, 0)
        GLES30.glUniformMatrix4fv(modelLocation, 1, false, transform, 0)
        GLES30.glUniform4fv(colorLocation, 1, mesh.color, 0)
        GLES30.glUniform3f(materialLocation, mesh.metallic, mesh.roughness, mesh.emissive)
        val cpuFallback = palette.size > 48
        val gpuSkinning = palette.isNotEmpty() && !cpuFallback
        GLES30.glUniform1i(skinningLocation, if (gpuSkinning) 1 else 0)
        if (gpuSkinning) {
            val packed = FloatArray(palette.size * 16)
            palette.forEachIndexed { index, matrix -> System.arraycopy(matrix, 0, packed, index * 16, 16) }
            GLES30.glUniformMatrix4fv(jointMatricesLocation, palette.size, false, packed, 0)
        }
        val upload = if (cpuFallback) {
            val deformed = GltfSkinning.skinOnCpu(mesh.sourceVertices, palette)
            FloatArray(deformed.size * 16).also { data ->
                deformed.forEachIndexed { index, vertex ->
                    val offset = index * 16
                    data[offset] = vertex.position.x; data[offset + 1] = vertex.position.y; data[offset + 2] = vertex.position.z
                    data[offset + 3] = vertex.normal.x; data[offset + 4] = vertex.normal.y; data[offset + 5] = vertex.normal.z
                    data[offset + 6] = vertex.uv.first; data[offset + 7] = vertex.uv.second
                    data[offset + 12] = 1f
                }
            }
        } else mesh.sourceVertexData
        val vertexData = ByteBuffer.allocateDirect(upload.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(upload).apply { position(0) }
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, mesh.vertexBuffer)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, upload.size * 4, vertexData, if (cpuFallback) GLES30.GL_STREAM_DRAW else GLES30.GL_DYNAMIC_DRAW)
        val textureBindings = intArrayOf(mesh.baseColorTexture, mesh.metallicRoughnessTexture, mesh.normalTexture, mesh.occlusionTexture, mesh.emissiveTexture)
        val samplerNames = arrayOf("uBaseColorTexture", "uMetallicRoughnessTexture", "uNormalTexture", "uOcclusionTexture", "uEmissiveTexture")
        val presenceNames = arrayOf("uHasBaseColorTexture", "uHasMetallicRoughnessTexture", "uHasNormalTexture", "uHasOcclusionTexture", "uHasEmissiveTexture")
        textureBindings.forEachIndexed { index, texture ->
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + index)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(program, samplerNames[index]), index)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(program, presenceNames[index]), if (texture != 0) 1 else 0)
        }
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uNormalScale"), mesh.normalScale)
        GLES30.glUniform1f(GLES30.glGetUniformLocation(program, "uOcclusionStrength"), mesh.occlusionStrength)
        GLES30.glUniform3fv(GLES30.glGetUniformLocation(program, "uEmissiveFactor"), 1, mesh.emissive, 0)
        GLES30.glEnableVertexAttribArray(0); GLES30.glEnableVertexAttribArray(1); GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 64, 0)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, 64, 12)
        GLES30.glVertexAttribPointer(2, 2, GLES30.GL_FLOAT, false, 64, 24)
        GLES30.glEnableVertexAttribArray(3); GLES30.glEnableVertexAttribArray(4)
        GLES30.glVertexAttribPointer(3, 4, GLES30.GL_FLOAT, false, 64, 32)
        GLES30.glVertexAttribPointer(4, 4, GLES30.GL_FLOAT, false, 64, 48)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, mesh.indexBuffer)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, mesh.indexCount, GLES30.GL_UNSIGNED_INT, 0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
        for (unit in 0..4) {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        }
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
    }

    private fun drawBox(
        x: Float, y: Float, z: Float, sx: Float, sy: Float, sz: Float,
        r: Float, g: Float, b: Float,
        metallic: Float = 0.18f, roughness: Float = 0.58f, emissive: Float = 0f,
        rotationZ: Float = 0f, rotationY: Float = 0f
    ) {
        Matrix.setIdentityM(model, 0)
        Matrix.translateM(model, 0, x, y, z)
        if (rotationY != 0f) Matrix.rotateM(model, 0, rotationY, 0f, 1f, 0f)
        if (rotationZ != 0f) Matrix.rotateM(model, 0, rotationZ, 0f, 0f, 1f)
        Matrix.scaleM(model, 0, sx, sy, sz)
        Matrix.multiplyMM(mvp, 0, viewProjection, 0, model, 0)
        GLES30.glUniformMatrix4fv(mvpLocation, 1, false, mvp, 0)
        GLES30.glUniformMatrix4fv(modelLocation, 1, false, model, 0)
        GLES30.glUniform4f(colorLocation, r, g, b, 1f)
        GLES30.glUniform3f(materialLocation, metallic, roughness, emissive)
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
