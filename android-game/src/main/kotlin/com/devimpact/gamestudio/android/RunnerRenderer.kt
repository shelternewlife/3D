package com.devimpact.gamestudio.android

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.opengl.GLUtils
import com.devimpact.gamestudio.core.CameraRig
import com.devimpact.gamestudio.core.CompetitiveIntegrityReplayRuntime
import com.devimpact.gamestudio.core.ReplayPlaybackController
import com.devimpact.gamestudio.core.ReplayPosition
import com.devimpact.gamestudio.core.EnvironmentWorldRuntime
import com.devimpact.gamestudio.core.EnvironmentWorldSettings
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
import com.devimpact.gamestudio.core.Ktx2BasisTranscoder
import com.devimpact.gamestudio.core.Ktx2TextureContainer
import com.devimpact.gamestudio.core.GltfTextureBinding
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
    private val skyAtmosphere = GlesSkyAtmosphere()
    private val environmentRuntime = EnvironmentWorldRuntime(EnvironmentWorldSettings())
    private var sunDirectionLocation = -1
    private var sunIntensityLocation = -1
    private var moonDirectionLocation = -1
    private var ambientIntensityLocation = -1
    private var moonIntensityLocation = -1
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
    @Volatile private var replayPlayback: ReplayPlaybackController? = null
    @Volatile private var spectatorRuntime: CompetitiveIntegrityReplayRuntime? = null
    @Volatile private var spectatorId: String? = null
    @Volatile private var spectatorPlayerPositions: Map<String, ReplayPosition> = emptyMap()

    /** Attach/detach a recorded replay. Playback is advanced and rendered on the GL thread. */
    fun setReplayPlayback(controller: ReplayPlaybackController?) {
        replayPlayback = controller
    }

    /** Attach the real spectator session whose camera pose will drive this renderer's view matrix. */
    fun setSpectatorCamera(runtime: CompetitiveIntegrityReplayRuntime?, id: String?) {
        require((runtime == null) == (id == null)) { "Runtime and spectator ID must be set or cleared together." }
        spectatorRuntime = runtime
        spectatorId = id
    }

    /** Supply latest authoritative world positions for live spectators; replay positions take precedence. */
    fun updateSpectatorPlayerPositions(positions: Map<String, ReplayPosition>) {
        spectatorPlayerPositions = positions.toMap()
    }
    private val pendingGltf = AtomicReference<com.devimpact.gamestudio.core.GltfModel?>(null)
    private var activeGltf: com.devimpact.gamestudio.core.GltfModel? = null
    private val gltfMeshes = mutableListOf<GpuGltfPrimitive>()
    private data class GpuGltfPrimitive(val meshIndex: Int, val vertexBuffer: Int, val indexBuffer: Int, val indexCount: Int, val baseColorTexture: Int, val metallicRoughnessTexture: Int, val normalTexture: Int, val occlusionTexture: Int, val emissiveTexture: Int, val color: FloatArray, val metallic: Float, val roughness: Float, val emissive: FloatArray, val normalScale: Float, val occlusionStrength: Float, val sourceVertices: List<GltfVertex>, val sourceVertexData: FloatArray, val textureBindings: List<GltfTextureBinding>, val morphTargets: List<com.devimpact.gamestudio.core.GltfMorphTarget>)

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
        if (!skyAtmosphere.initialize()) android.util.Log.w("GPlatformSky", skyAtmosphere.error ?: "Sky shader unavailable")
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
            layout(location=5) in vec2 aUv1;
            layout(location=6) in vec2 aUv2;
            layout(location=7) in vec2 aUv3;
            layout(location=8) in vec2 aUv4;
            layout(location=9) in vec2 aUv5;
            layout(location=10) in vec2 aUv6;
            layout(location=11) in vec2 aUv7;
            out vec2 vUv0;
            out vec2 vUv1;
            out vec2 vUv2;
            out vec2 vUv3;
            out vec2 vUv4;
            out vec2 vUv5;
            out vec2 vUv6;
            out vec2 vUv7;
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
                vUv0 = aUv; vUv1 = aUv1; vUv2 = aUv2; vUv3 = aUv3;
                vUv4 = aUv4; vUv5 = aUv5; vUv6 = aUv6; vUv7 = aUv7;
                vNormal = normalize(transpose(inverse(mat3(uModel))) * transpose(inverse(mat3(skin))) * aNormal);
                gl_Position = uMvp * localPosition;
            }
        """.trimIndent())
        val fragmentShader = compile(GLES30.GL_FRAGMENT_SHADER, """
            #version 300 es
            precision highp float;
            in vec3 vNormal;
            in vec3 vWorldPosition;
            in vec2 vUv0; in vec2 vUv1; in vec2 vUv2; in vec2 vUv3;
            in vec2 vUv4; in vec2 vUv5; in vec2 vUv6; in vec2 vUv7;
            uniform sampler2D uBaseColorTexture;
            uniform sampler2D uMetallicRoughnessTexture;
            uniform sampler2D uNormalTexture;
            uniform sampler2D uOcclusionTexture;
            uniform sampler2D uEmissiveTexture;
            uniform int uHasBaseColorTexture;
            uniform int uHasMetallicRoughnessTexture;
            uniform int uHasNormalTexture;
            uniform int uHasOcclusionTexture;
            uniform int uHasEmissiveTexture;
            uniform float uNormalScale;
            uniform float uOcclusionStrength;
            uniform vec3 uEmissiveFactor;
            uniform vec4 uColor;
            uniform vec3 uMaterial;
            uniform vec3 uCamera;
            uniform vec3 uSunDirection;
            uniform float uSunIntensity;
            uniform vec3 uMoonDirection;
            uniform float uAmbientIntensity;
            uniform float uMoonIntensity;
            out vec4 fragColor;
            uniform int uTextureUvSet[5];
            uniform mat3 uTextureTransform[5];
            vec2 selectUv(int setIndex) {
                if (setIndex == 1) return vUv1; if (setIndex == 2) return vUv2;
                if (setIndex == 3) return vUv3; if (setIndex == 4) return vUv4;
                if (setIndex == 5) return vUv5; if (setIndex == 6) return vUv6;
                if (setIndex == 7) return vUv7; return vUv0;
            }
            vec2 textureUv(int slot) {
                return (uTextureTransform[slot] * vec3(selectUv(uTextureUvSet[slot]), 1.0)).xy;
            }
            vec3 srgbToLinear(vec3 c) { return pow(max(c, vec3(0.0)), vec3(2.2)); }
            vec3 linearToSrgb(vec3 c) { return pow(max(c, vec3(0.0)), vec3(1.0 / 2.2)); }
            void main() {
                vec4 baseSample = uHasBaseColorTexture == 1 ? texture(uBaseColorTexture, textureUv(0)) : vec4(1.0);
                vec3 base = srgbToLinear(baseSample.rgb) * uColor.rgb;
                float metallic = uMaterial.x;
                float roughness = uMaterial.y;
                if (uHasMetallicRoughnessTexture == 1) {
                    vec4 mr = texture(uMetallicRoughnessTexture, textureUv(1));
                    roughness *= mr.g;
                    metallic *= mr.b;
                }
                roughness = clamp(roughness, 0.04, 1.0);
                metallic = clamp(metallic, 0.0, 1.0);
                vec3 n = normalize(vNormal);
                if (uHasNormalTexture == 1) {
                    vec3 dp1 = dFdx(vWorldPosition);
                    vec3 dp2 = dFdy(vWorldPosition);
                    vec2 normalUv = textureUv(2);
                    vec2 duv1 = dFdx(normalUv);
                    vec2 duv2 = dFdy(normalUv);
                    vec3 tangent = normalize(dp1 * duv2.y - dp2 * duv1.y);
                    vec3 bitangent = normalize(-dp1 * duv2.x + dp2 * duv1.x);
                    vec3 mapped = texture(uNormalTexture, textureUv(2)).xyz * 2.0 - 1.0;
                    mapped.xy *= uNormalScale;
                    n = normalize(mat3(tangent, bitangent, n) * normalize(mapped));
                }
                float occlusion = 1.0;
                if (uHasOcclusionTexture == 1) {
                    float sampledOcclusion = texture(uOcclusionTexture, textureUv(3)).r;
                    occlusion = mix(1.0, sampledOcclusion, clamp(uOcclusionStrength, 0.0, 1.0));
                }
                vec3 lightDir = normalize(uSunDirection);
                vec3 viewDir = normalize(uCamera - vWorldPosition);
                vec3 halfDir = normalize(lightDir + viewDir);
                float ndotl = max(dot(n, lightDir), 0.0);
                float ndotv = max(dot(n, viewDir), 0.001);
                float ndoth = max(dot(n, halfDir), 0.0);
                float vdoth = max(dot(viewDir, halfDir), 0.0);
                float alpha = roughness * roughness;
                float alpha2 = alpha * alpha;
                float denom = ndoth * ndoth * (alpha2 - 1.0) + 1.0;
                float distribution = alpha2 / max(3.14159265 * denom * denom, 0.0001);
                float k = (roughness + 1.0) * (roughness + 1.0) / 8.0;
                float geometry = ndotv / (ndotv * (1.0 - k) + k);
                geometry *= ndotl / (ndotl * (1.0 - k) + k);
                vec3 f0 = mix(vec3(0.04), base, metallic);
                vec3 fresnel = f0 + (1.0 - f0) * pow(1.0 - vdoth, 5.0);
                vec3 specular = distribution * geometry * fresnel / max(4.0 * ndotv * max(ndotl, 0.001), 0.001);
                vec3 diffuse = (1.0 - fresnel) * (1.0 - metallic) * base / 3.14159265;
                vec3 direct = (diffuse + specular) * ndotl * uSunIntensity;
                vec3 ambient = base * (uAmbientIntensity * occlusion);
                vec3 moonLight = base * max(dot(n, normalize(uMoonDirection)), 0.0) * uMoonIntensity * 0.42;
                vec3 emissiveSample = uHasEmissiveTexture == 1
                    ? srgbToLinear(texture(uEmissiveTexture, textureUv(4)).rgb) : vec3(1.0);
                vec3 emissive = uEmissiveFactor * emissiveSample;
                vec3 color = direct + ambient + moonLight + emissive;
                fragColor = vec4(linearToSrgb(color), uColor.a * baseSample.a);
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
        sunDirectionLocation = GLES30.glGetUniformLocation(program, "uSunDirection")
        sunIntensityLocation = GLES30.glGetUniformLocation(program, "uSunIntensity")
        moonDirectionLocation = GLES30.glGetUniformLocation(program, "uMoonDirection")
        ambientIntensityLocation = GLES30.glGetUniformLocation(program, "uAmbientIntensity")
        moonIntensityLocation = GLES30.glGetUniformLocation(program, "uMoonIntensity")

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

    /**
     * Uploads a KTX2 2D texture array. Call only while this renderer's GL context is current.
     * The returned GL_TEXTURE_2D_ARRAY id is owned by the caller.
     */
    fun uploadKtx2TextureArray(bytes: ByteArray): Int {
        val container = Ktx2BasisTranscoder.transcodeEtc2Container(bytes)
        require(container.faceCount == 1 && container.layerCount > 1) {
            "The KTX2 payload is not a multi-layer 2D texture array."
        }
        val id = IntArray(1)
        GLES30.glGenTextures(1, id, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, id[0])
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D_ARRAY, GLES30.GL_TEXTURE_MIN_FILTER,
            if (container.images.first().levels.size > 1) GLES30.GL_LINEAR_MIPMAP_LINEAR else GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D_ARRAY, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D_ARRAY, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_REPEAT)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D_ARRAY, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_REPEAT)
        val mipCount = container.images.first().levels.size
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D_ARRAY, GLES30.GL_TEXTURE_MAX_LEVEL, mipCount - 1)
        for (level in 0 until mipCount) {
            val layerLevels = container.images.map { image ->
                require(image.levels.size == mipCount) { "KTX2 array layers have inconsistent mip counts." }
                image.levels[level]
            }
            val width = layerLevels.first().width
            val height = layerLevels.first().height
            require(layerLevels.all { it.width == width && it.height == height }) {
                "KTX2 array layer mip dimensions do not match."
            }
            val totalBytes = layerLevels.sumOf { it.blocks.size }
            val packed = ByteBuffer.allocateDirect(totalBytes)
            layerLevels.forEach { packed.put(it.blocks) }
            packed.flip()
            GLES30.glCompressedTexImage3D(
                GLES30.GL_TEXTURE_2D_ARRAY, level, container.images.first().glInternalFormat,
                width, height, container.layerCount, 0, totalBytes, packed
            )
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D_ARRAY, 0)
        return id[0]
    }

    /**
     * Uploads all six faces and all mip levels of a KTX2 cubemap.
     * Call only while this renderer's GL context is current; the caller owns the returned id.
     */
    /**
     * Builds a GPU cubemap from six separate 2D KTX2 face images in +X,-X,+Y,-Y,+Z,-Z order.
     * The third-party Basis JNI wrapper currently cannot select faces inside one cubemap KTX2 file.
     * Call only while this renderer's GL context is current; the caller owns the returned id.
     */
    fun uploadKtx2Cubemap(faces: List<ByteArray>): Int {
        require(faces.size == 6) { "A cubemap requires exactly six KTX2 face images." }
        val images = faces.map { Ktx2BasisTranscoder.transcodeEtc2(it) }
        val first = images.first()
        require(first.width == first.height && images.all {
            it.width == first.width && it.height == first.height && it.levels.size == first.levels.size
        }) { "Cubemap KTX2 faces must be square and have identical dimensions and mip counts." }
        val id = IntArray(1)
        GLES30.glGenTextures(1, id, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, id[0])
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_MIN_FILTER,
            if (first.levels.size > 1) GLES30.GL_LINEAR_MIPMAP_LINEAR else GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_WRAP_R, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_MAX_LEVEL, first.levels.size - 1)
        images.forEachIndexed { face, image ->
            image.levels.forEachIndexed { level, mip ->
                val blocks = ByteBuffer.allocateDirect(mip.blocks.size).put(mip.blocks).apply { position(0) }
                GLES30.glCompressedTexImage2D(
                    GLES30.GL_TEXTURE_CUBE_MAP_POSITIVE_X + face, level, image.glInternalFormat,
                    mip.width, mip.height, 0, mip.blocks.size, blocks
                )
            }
        }
        GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, 0)
        return id[0]
    }

    fun deleteKtx2Texture(textureId: Int) {
        if (textureId != 0) GLES30.glDeleteTextures(1, intArrayOf(textureId), 0)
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
        val replayController = replayPlayback
        val replayFrame = replayController?.advance((dt * 1000f).toLong())
        // Freeze the live simulation while a replay is attached; its recorded transforms drive the scene.
        val frame = if (replayController == null) {
            if (dt > 0f) engine.update(dt) else engine.snapshot()
        } else engine.snapshot()
        if (frame.coins < lastCoinCount) particles.clear()
        if (frame.coins > lastCoinCount) particles.burst(frame.player.position + Vec3(0f, 1.1f, 0f), 16 * (frame.coins - lastCoinCount))
        lastCoinCount = frame.coins
        frameCounter++
        if (frameCounter % 8 == 0) onFrame(frame)
        cameraRig.follow(frame)
        val baseCamera = cameraRig.camera
        val spectatorPositions = replayFrame?.positions ?: spectatorPlayerPositions
        val spectatorPose = spectatorRuntime?.let { runtime ->
            spectatorId?.let { id -> runCatching { runtime.resolveSpectatorCameraPose(id, spectatorPositions) }.getOrNull() }
        }
        val camera = if (spectatorPose != null) baseCamera.copy(
            position = Vec3(spectatorPose.position.x.toFloat(), spectatorPose.position.y.toFloat(), spectatorPose.position.z.toFloat()),
            target = Vec3(spectatorPose.lookAt.x.toFloat(), spectatorPose.lookAt.y.toFloat(), spectatorPose.lookAt.z.toFloat())
        ) else baseCamera
        Matrix.perspectiveM(projection, 0, camera.fieldOfViewDegrees, aspectRatio, camera.nearPlane, camera.farPlane)
        Matrix.setLookAtM(
            view, 0,
            camera.position.x, camera.position.y, camera.position.z,
            camera.target.x, camera.target.y, camera.target.z,
            0f, 1f, 0f
        )
        Matrix.multiplyMM(viewProjection, 0, projection, 0, view, 0)

        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        val skyLighting = environmentRuntime.advance(dt)
        skyAtmosphere.draw(skyLighting, camera, aspectRatio, elapsedSeconds)
        GLES30.glUseProgram(program)
        if (sunDirectionLocation >= 0) GLES30.glUniform3f(sunDirectionLocation,
            skyLighting.sunDirection.x, skyLighting.sunDirection.y, skyLighting.sunDirection.z)
        if (sunIntensityLocation >= 0) GLES30.glUniform1f(sunIntensityLocation, skyLighting.sunIntensity)
        if (moonDirectionLocation >= 0) GLES30.glUniform3f(moonDirectionLocation,
            skyLighting.moonDirection.x, skyLighting.moonDirection.y, skyLighting.moonDirection.z)
        if (ambientIntensityLocation >= 0) GLES30.glUniform1f(ambientIntensityLocation,
            (0.08f + skyLighting.ambientIntensity * 0.45f).coerceIn(0.06f, 0.34f))
        if (moonIntensityLocation >= 0) GLES30.glUniform1f(moonIntensityLocation, skyLighting.moonIntensity)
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
                    drawImportedPrimitive(mesh, pose.worldMatrices[nodeIndex], pose.skinMatrices(nodeIndex), pose.morphWeights(nodeIndex))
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

        // Reconstruct every recorded participant as a live 3D scene actor at the sampled replay pose.
        replayFrame?.positions?.forEach { (playerId, position) ->
            val x = position.x.toFloat()
            val y = position.y.toFloat()
            val z = position.z.toFloat()
            val tint = if (playerId == replayFrame.cameraTargetId) floatArrayOf(0.22f, 0.88f, 1f) else floatArrayOf(0.94f, 0.48f, 0.18f)
            drawBox(x, y + 0.78f, z, 0.30f, 0.55f, 0.24f, tint[0], tint[1], tint[2], metallic = 0.32f, roughness = 0.3f)
            drawBox(x, y + 1.43f, z, 0.22f, 0.22f, 0.22f, 0.16f, 0.2f, 0.27f, metallic = 0.5f, roughness = 0.22f)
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
            val interleaved = FloatArray(primitive.vertices.size * 30)
            primitive.vertices.forEachIndexed { index, vertex ->
                val offset = index * 30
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
                for (set in 1..7) {
                    val uv = vertex.uvSet(set)
                    interleaved[offset + 16 + (set - 1) * 2] = uv.first
                    interleaved[offset + 17 + (set - 1) * 2] = uv.second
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
            fun uploadImage(bytes: ByteArray?, binding: GltfTextureBinding): Int {
                if (bytes == null) return 0
                if (Ktx2BasisTranscoder.isKtx2(bytes)) {
                    val compressed = Ktx2BasisTranscoder.transcodeEtc2(bytes)
                    val texture = IntArray(1)
                    GLES30.glGenTextures(1, texture, 0)
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture[0])
                    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, glMinFilter(binding.minFilter))
                    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, glMagFilter(binding.magFilter))
                    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, glWrap(binding.wrapS))
                    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, glWrap(binding.wrapT))
                    GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAX_LEVEL, compressed.levels.size - 1)
                    compressed.levels.forEachIndexed { level, mip ->
                        val blocks = ByteBuffer.allocateDirect(mip.blocks.size).put(mip.blocks).apply { position(0) }
                        GLES30.glCompressedTexImage2D(
                            GLES30.GL_TEXTURE_2D, level, compressed.glInternalFormat,
                            mip.width, mip.height, 0, mip.blocks.size, blocks
                        )
                    }
                    GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
                    return texture[0]
                }
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    ?: error("Could not decode a glTF material texture image.")
                val texture = IntArray(1)
                GLES30.glGenTextures(1, texture, 0)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture[0])
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, glMinFilter(binding.minFilter))
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, glMagFilter(binding.magFilter))
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, glWrap(binding.wrapS))
                GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, glWrap(binding.wrapT))
                GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
                GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
                bitmap.recycle()
                return texture[0]
            }
            gltfMeshes += GpuGltfPrimitive(
                primitive.meshIndex, ids[0], ids[1], primitive.indices.size,
                uploadImage(material.baseColorImage, material.baseColorTextureBinding),
                uploadImage(material.metallicRoughnessImage, material.metallicRoughnessTextureBinding),
                uploadImage(material.normalImage, material.normalTextureBinding),
                uploadImage(material.occlusionImage, material.occlusionTextureBinding),
                uploadImage(material.emissiveImage, material.emissiveTextureBinding),
                floatArrayOf(material.baseColor.x, material.baseColor.y, material.baseColor.z, material.alpha),
                material.metallic, material.roughness,
                floatArrayOf(material.emissive.x, material.emissive.y, material.emissive.z),
                material.normalScale, material.occlusionStrength, primitive.vertices, interleaved,
                listOf(material.baseColorTextureBinding, material.metallicRoughnessTextureBinding,
                    material.normalTextureBinding, material.occlusionTextureBinding, material.emissiveTextureBinding),
                primitive.morphTargets)
        }
        activeGltf = next
    }

    private fun drawImportedPrimitive(mesh: GpuGltfPrimitive, transform: FloatArray, palette: List<FloatArray>, morphWeights: FloatArray) {
        Matrix.multiplyMM(mvp, 0, viewProjection, 0, transform, 0)
        GLES30.glUniformMatrix4fv(mvpLocation, 1, false, mvp, 0)
        GLES30.glUniformMatrix4fv(modelLocation, 1, false, transform, 0)
        GLES30.glUniform4fv(colorLocation, 1, mesh.color, 0)
        GLES30.glUniform3f(materialLocation, mesh.metallic, mesh.roughness, 0f)
        val cpuFallback = palette.size > 48
        val gpuSkinning = palette.isNotEmpty() && !cpuFallback
        GLES30.glUniform1i(skinningLocation, if (gpuSkinning) 1 else 0)
        if (gpuSkinning) {
            val packed = FloatArray(palette.size * 16)
            palette.forEachIndexed { index, matrix -> System.arraycopy(matrix, 0, packed, index * 16, 16) }
            GLES30.glUniformMatrix4fv(jointMatricesLocation, palette.size, false, packed, 0)
        }
        val needsCpuDeformation = cpuFallback || morphWeights.any { it != 0f }
        val upload = if (needsCpuDeformation) {
            val deformed = GltfSkinning.deformOnCpu(mesh.sourceVertices, mesh.morphTargets, morphWeights,
                if (cpuFallback) palette else emptyList())
            mesh.sourceVertexData.copyOf().also { data ->
                deformed.forEachIndexed { index, vertex ->
                    val offset = index * 30
                    data[offset] = vertex.position.x; data[offset + 1] = vertex.position.y; data[offset + 2] = vertex.position.z
                    data[offset + 3] = vertex.normal.x; data[offset + 4] = vertex.normal.y; data[offset + 5] = vertex.normal.z
                }
            }
        } else mesh.sourceVertexData
        val vertexData = ByteBuffer.allocateDirect(upload.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(upload).apply { position(0) }
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, mesh.vertexBuffer)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, upload.size * 4, vertexData, if (needsCpuDeformation) GLES30.GL_STREAM_DRAW else GLES30.GL_DYNAMIC_DRAW)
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
        mesh.textureBindings.forEachIndexed { slot, binding ->
            GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uTextureUvSet[$slot]"), binding.texCoord.coerceIn(0, 7))
            val c = kotlin.math.cos(binding.rotation); val sn = kotlin.math.sin(binding.rotation)
            // UV V is flipped during import for OpenGL image-row orientation;
            // conjugate the glTF transform by that flip so offset/rotation remain spec-correct.
            val matrix = floatArrayOf(
                c * binding.scale.first, -sn * binding.scale.first, 0f,
                sn * binding.scale.second, c * binding.scale.second, 0f,
                binding.offset.first - sn * binding.scale.second,
                1f - binding.offset.second - c * binding.scale.second, 1f
            )
            GLES30.glUniformMatrix3fv(GLES30.glGetUniformLocation(program, "uTextureTransform[$slot]"), 1, false, matrix, 0)
        }
        GLES30.glEnableVertexAttribArray(0); GLES30.glEnableVertexAttribArray(1); GLES30.glEnableVertexAttribArray(2)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 120, 0)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, 120, 12)
        GLES30.glVertexAttribPointer(2, 2, GLES30.GL_FLOAT, false, 120, 24)
        GLES30.glEnableVertexAttribArray(3); GLES30.glEnableVertexAttribArray(4)
        GLES30.glVertexAttribPointer(3, 4, GLES30.GL_FLOAT, false, 120, 32)
        GLES30.glVertexAttribPointer(4, 4, GLES30.GL_FLOAT, false, 120, 48)
        for (set in 1..7) {
            val location = 4 + set
            GLES30.glEnableVertexAttribArray(location)
            GLES30.glVertexAttribPointer(location, 2, GLES30.GL_FLOAT, false, 120, (64 + (set - 1) * 8))
        }
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, mesh.indexBuffer)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, mesh.indexCount, GLES30.GL_UNSIGNED_INT, 0)
        for (location in 5..11) GLES30.glDisableVertexAttribArray(location)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
        for (unit in 0..4) {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0 + unit)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        }
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
    }

    private fun glWrap(value: Int): Int = when (value) {
        33071 -> GLES30.GL_CLAMP_TO_EDGE
        33648 -> GLES30.GL_MIRRORED_REPEAT
        else -> GLES30.GL_REPEAT
    }

    private fun glMagFilter(value: Int): Int =
        if (value == 9728) GLES30.GL_NEAREST else GLES30.GL_LINEAR

    private fun glMinFilter(value: Int): Int = when (value) {
        9728 -> GLES30.GL_NEAREST
        9729 -> GLES30.GL_LINEAR
        9984 -> GLES30.GL_NEAREST_MIPMAP_NEAREST
        9985 -> GLES30.GL_LINEAR_MIPMAP_NEAREST
        9986 -> GLES30.GL_NEAREST_MIPMAP_LINEAR
        else -> GLES30.GL_LINEAR_MIPMAP_LINEAR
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
        GLES30.glUniform3f(GLES30.glGetUniformLocation(program, "uEmissiveFactor"), emissive, emissive, emissive)
        for (name in arrayOf("uHasBaseColorTexture", "uHasMetallicRoughnessTexture", "uHasNormalTexture", "uHasOcclusionTexture", "uHasEmissiveTexture")) {
            GLES30.glUniform1i(GLES30.glGetUniformLocation(program, name), 0)
        }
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
