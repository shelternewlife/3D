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
import com.devimpact.gamestudio.core.ParticleEffectKind
import com.devimpact.gamestudio.core.ParticleEffectSystem3D
import com.devimpact.gamestudio.core.ContinuousParticleEmitter3D
import com.devimpact.gamestudio.core.Terrain3D
import com.devimpact.gamestudio.core.TerrainMaterialLayer
import com.devimpact.gamestudio.core.Vec3
import com.devimpact.gamestudio.core.GltfVertex
import com.devimpact.gamestudio.core.Ktx2BasisTranscoder
import com.devimpact.gamestudio.core.Ktx2TextureContainer
import com.devimpact.gamestudio.core.GltfTextureBinding
import com.devimpact.gamestudio.core.GltfSkinning
import com.devimpact.gamestudio.core.WorldEntityType
import com.devimpact.gamestudio.core.LivingWorldSnapshot
import com.devimpact.gamestudio.core.GameObjectSceneDocument
import com.devimpact.gamestudio.core.PlatformSceneBridge
import com.devimpact.gamestudio.core.PlatformSceneConversionResult
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.util.concurrent.atomic.AtomicReference
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.sin

/** Output transfer applied after linear-light tone mapping. */
enum class GlesToneMappingMode(val shaderValue: Int) {
    ACES(0),
    REINHARD(1),
    CLAMP(2)
}

/** OpenGL ES 3 renderer driven by the shared, JVM-tested game simulation. */
class RunnerRenderer(
    private val engine: EndlessRunnerEngine,
    private val onFrame: (EngineSnapshot) -> Unit = {},
    private val onFrameTiming: (Long, Long) -> Unit = { _, _ -> }
) : GLSurfaceView.Renderer {
    private var program = 0
    private var shadowProgram = 0
    private var shadowFramebuffer = 0
    private var shadowDepthTexture = 0
    private var shadowResolution = 1024
    @Volatile private var requestedShadowResolution = 1024
    private var shadowModelLocation = -1
    private var shadowLightVpLocation = -1
    private var shadowSkinningLocation = -1
    private var shadowJointMatricesLocation = -1
    private var lightViewProjection = FloatArray(16)
    private var shadowSamplerLocation = -1
    private var shadowEnabledLocation = -1
    private var shadowTexelLocation = -1
    private var shadowSoftnessLocation = -1
    private var lightVpLocation = -1
    private var environmentSamplerLocation = -1
    private var environmentEnabledLocation = -1
    private var environmentIntensityLocation = -1
    private var exposureLocation = -1
    private var toneMappingModeLocation = -1
    private var hdrOutputLocation = -1
    private val hdrRenderTarget = GlesHdrRenderTarget()
    @Volatile private var requestedHdrEnabled = true

    fun setHdrEnabled(enabled: Boolean) { requestedHdrEnabled = enabled }
    fun isHdrEnabled(): Boolean = requestedHdrEnabled && hdrRenderTarget.status().startsWith("READY")
    fun hdrStatus(): String = if (requestedHdrEnabled) hdrRenderTarget.status() else "DISABLED"
    @Volatile private var requestedExposure = 1f
    @Volatile private var requestedToneMappingMode = GlesToneMappingMode.ACES
    @Volatile private var environmentCubemapTexture = 0
    @Volatile private var environmentReflectionIntensity = 0.65f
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
    private var vertexColorLocation = -1
    private var useVertexColorLocation = -1
    private var terrainVertexBuffer = 0
    private var terrainIndexBuffer = 0
    private var terrainIndexCount = 0
    private var uploadedTerrainRevision = -1L
    @Volatile private var requestedTerrain: Terrain3D? = null
    private val particleEffects = ParticleEffectSystem3D(12000, 0x3DFA71L)
    private val particleEffectLock = Any()
    private lateinit var vertices: FloatBuffer
    private val projection = FloatArray(16)
    private val view = FloatArray(16)
    private val model = FloatArray(16)
    private val viewProjection = FloatArray(16)
    private val mvp = FloatArray(16)
    private var lastFrameNanos = 0L
    @Volatile private var targetFrameIntervalNanos = 0L
    private var elapsedSeconds = 0f
    @Volatile private var primaryAnimation = 0
    @Volatile private var secondaryAnimation = -1
    @Volatile private var animationBlendWeight = 0f
    private var aspectRatio = 1f
    private var surfaceWidth = 1
    private var surfaceHeight = 1
    private var lastCoinCount = 0
    private var frameCounter = 0
    private val particles = ParticleEmitter3D(96, 0.72f, 0x3D5EED)
    private val scene = Scene3D()
    private val pendingEditorScene = AtomicReference<PlatformSceneConversionResult?>(null)
    private val importedEditorAssets = linkedMapOf<String, String>()
    private var editorSceneGeneration = 0L

    /**
     * Converts the shared editor document off the GL thread and queues its real
     * primitive geometry for upload/draw on the renderer thread.
     */
    fun setEditorSceneDocument(document: GameObjectSceneDocument): PlatformSceneConversionResult {
        val converted = PlatformSceneBridge.convert(document)
        pendingEditorScene.set(converted)
        return converted
    }

    private fun applyPendingEditorScene() {
        val converted = pendingEditorScene.getAndSet(null) ?: return
        importedEditorAssets.forEach { (nodeId, assetId) ->
            scene.removeNode(nodeId)
            scene.removeAsset(assetId)
            customAssetGeometry.remove(assetId)
        }
        importedEditorAssets.clear()
        editorSceneGeneration++
        converted.scene.visibleNodes().forEach { (sourceNode, sourceAsset) ->
            val assetId = "editor-${editorSceneGeneration}-${sourceAsset.id}"
            val nodeId = "editor-${editorSceneGeneration}-${sourceNode.id}"
            scene.registerAsset(sourceAsset.copy(id = assetId))
            scene.addNode(sourceNode.copy(id = nodeId, assetId = assetId))
            importedEditorAssets[nodeId] = assetId
        }
    }
    private val cameraRig = CameraRig()
    @Volatile private var replayPlayback: ReplayPlaybackController? = null
    @Volatile private var spectatorRuntime: CompetitiveIntegrityReplayRuntime? = null
    @Volatile private var spectatorId: String? = null
    @Volatile private var spectatorPlayerPositions: Map<String, ReplayPosition> = emptyMap()
    @Volatile private var livingWorldSnapshot: LivingWorldSnapshot? = null

    /** Publish a simulation snapshot; actors are rendered on the GL thread from authoritative state. */
    fun updateLivingWorld(snapshot: LivingWorldSnapshot?) { livingWorldSnapshot = snapshot }

    /** Limit continuous preview rendering to a device-selected frame rate. */
    fun setTargetFrameRate(framesPerSecond: Int) {
        require(framesPerSecond in 15..120)
        targetFrameIntervalNanos = 1_000_000_000L / framesPerSecond
    }

    /** Configure a real depth-texture shadow map. Valid sizes are 512, 1024 and 2048. */
    fun setShadowMapResolution(size: Int) {
        require(size == 512 || size == 1024 || size == 2048)
        requestedShadowResolution = size
    }

    /** Supply an OpenGL cubemap (for example from uploadKtx2Cubemap) for PBR environment reflections. */
    fun setEnvironmentCubemap(textureId: Int, intensity: Float = 0.65f) {
        require(textureId >= 0 && intensity.isFinite() && intensity in 0f..4f)
        environmentCubemapTexture = textureId
        environmentReflectionIntensity = intensity
    }

    /**
     * Configure final linear-light exposure and tone mapping.
     * The values are published safely and applied on the GL render thread.
     * This controls the output transform; it does not claim that the default
     * framebuffer is a floating-point HDR target.
     */
    fun setToneMapping(exposure: Float = 1f, mode: GlesToneMappingMode = GlesToneMappingMode.ACES) {
        require(exposure.isFinite() && exposure in 0f..16f)
        requestedExposure = exposure
        requestedToneMappingMode = mode
    }

    /** Emit a real simulated burst; returned count is the number accepted by the bounded particle pool. */
    fun emitParticleEffect(kind: ParticleEffectKind, origin: Vec3, count: Int): Int =
        synchronized(particleEffectLock) { particleEffects.emit(kind, origin, count) }

    fun startParticleEmitter(emitter: ContinuousParticleEmitter3D) {
        synchronized(particleEffectLock) { particleEffects.startEmitter(emitter) }
    }

    fun moveParticleEmitter(id: String, position: Vec3) {
        synchronized(particleEffectLock) { particleEffects.moveEmitter(id, position) }
    }

    fun stopParticleEmitter(id: String) {
        synchronized(particleEffectLock) { particleEffects.stopEmitter(id) }
    }

    fun setParticleWind(wind: Vec3) {
        synchronized(particleEffectLock) { particleEffects.wind = wind }
    }

    /** Attach an editable height-field terrain; mesh upload/rebuild occurs on the GL render thread. */
    fun setTerrain(terrain: Terrain3D?) {
        requestedTerrain = terrain
    }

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
    private data class PrimitiveGeometry(val buffer: FloatBuffer, val vertexCount: Int)
    private val generatedPrimitiveGeometry = mutableMapOf<MeshPrimitive, PrimitiveGeometry>()
    private val customAssetGeometry = mutableMapOf<String, PrimitiveGeometry>()
    private data class GpuGltfPrimitive(val meshIndex: Int, val vertexBuffer: Int, val indexBuffer: Int, val indexCount: Int, val baseColorTexture: Int, val metallicRoughnessTexture: Int, val normalTexture: Int, val occlusionTexture: Int, val emissiveTexture: Int, val morphPositionTexture: Int, val morphNormalTexture: Int, val color: FloatArray, val metallic: Float, val roughness: Float, val emissive: FloatArray, val normalScale: Float, val occlusionStrength: Float, val sourceVertices: List<GltfVertex>, val sourceVertexData: FloatArray, val textureBindings: List<GltfTextureBinding>, val morphTargets: List<com.devimpact.gamestudio.core.GltfMorphTarget>)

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
        // EGL may recreate the context with new object-name space. Never delete or
        // reuse handles from the lost context; all shadow objects are rebuilt below.
        shadowProgram = 0
        shadowFramebuffer = 0
        shadowDepthTexture = 0
        shadowModelLocation = -1
        shadowLightVpLocation = -1
        shadowSkinningLocation = -1
        shadowJointMatricesLocation = -1
        hdrRenderTarget.contextLost()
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
            layout(location=12) in vec4 aVertexColor;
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
            uniform mat4 uLightVP;
            out vec4 vShadowCoord;
            uniform mat4 uJointMatrices[48];
            uniform int uSkinning;
            uniform sampler2D uMorphPositionTexture;
            uniform sampler2D uMorphNormalTexture;
            uniform int uMorphTargetCount;
            uniform float uMorphWeights[16];
            uniform float uMorphVertexCount;
            out vec3 vNormal;
            out vec3 vWorldPosition;
            out vec4 vVertexColor;
            uniform int uUseVertexColor;
            void main() {
                vec3 morphedPosition = aPosition;
                vec3 morphedNormal = aNormal;
                if (uMorphTargetCount > 0 && uMorphVertexCount > 0.0) {
                    vec2 morphUvX = vec2((float(gl_VertexID) + 0.5) / uMorphVertexCount, 0.0);
                    for (int target = 0; target < 16; ++target) {
                        if (target < uMorphTargetCount && abs(uMorphWeights[target]) > 0.000001) {
                            vec2 morphUv = vec2(morphUvX.x, (float(target) + 0.5) / float(uMorphTargetCount));
                            morphedPosition += texture(uMorphPositionTexture, morphUv).xyz * uMorphWeights[target];
                            morphedNormal += texture(uMorphNormalTexture, morphUv).xyz * uMorphWeights[target];
                        }
                    }
                }
                mat4 skin = mat4(1.0);
                if (uSkinning == 1) {
                    skin = mat4(0.0);
                    for (int i = 0; i < 4; ++i) {
                        int joint = int(aJoints[i] + 0.5);
                        skin += uJointMatrices[joint] * aWeights[i];
                    }
                }
                vec4 localPosition = skin * vec4(morphedPosition, 1.0);
                vec4 world = uModel * localPosition;
                vWorldPosition = world.xyz;
                vShadowCoord = uLightVP * world;
                vUv0 = aUv; vUv1 = aUv1; vUv2 = aUv2; vUv3 = aUv3;
                vUv4 = aUv4; vUv5 = aUv5; vUv6 = aUv6; vUv7 = aUv7;
                vVertexColor = uUseVertexColor == 1 ? aVertexColor : vec4(1.0);
                vNormal = normalize(transpose(inverse(mat3(uModel))) * transpose(inverse(mat3(skin))) * morphedNormal);
                gl_Position = uMvp * localPosition;
            }
        """.trimIndent())
        val fragmentShader = compile(GLES30.GL_FRAGMENT_SHADER, """
            #version 300 es
            precision highp float;
            in vec3 vNormal;
            in vec3 vWorldPosition;
            in vec4 vShadowCoord;
            in vec4 vVertexColor;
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
            uniform sampler2D uShadowMap;
            uniform int uShadowsEnabled;
            uniform float uShadowTexelSize;
            uniform float uShadowSoftness;
            uniform samplerCube uEnvironmentMap;
            uniform int uHasEnvironmentMap;
            uniform float uEnvironmentIntensity;
            uniform float uExposure;
            uniform int uToneMappingMode;
            uniform int uHdrOutput;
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
            vec3 srgbToLinear(vec3 c) {
                c = max(c, vec3(0.0));
                vec3 low = c / 12.92;
                vec3 high = pow((c + 0.055) / 1.055, vec3(2.4));
                return mix(high, low, lessThanEqual(c, vec3(0.04045)));
            }
            vec3 linearToSrgb(vec3 c) {
                c = max(c, vec3(0.0));
                vec3 low = c * 12.92;
                vec3 high = 1.055 * pow(c, vec3(1.0 / 2.4)) - 0.055;
                return mix(high, low, lessThanEqual(c, vec3(0.0031308)));
            }
            vec3 applyToneMapping(vec3 linearColor) {
                vec3 exposed = max(linearColor * uExposure, vec3(0.0));
                if (uToneMappingMode == 0) {
                    // ACES fitted curve, evaluated in linear light.
                    return clamp((exposed * (2.51 * exposed + 0.03)) /
                        (exposed * (2.43 * exposed + 0.59) + 0.14), 0.0, 1.0);
                }
                if (uToneMappingMode == 1) return exposed / (vec3(1.0) + exposed);
                return clamp(exposed, 0.0, 1.0);
            }
            float calculateShadow(vec3 normal, vec3 lightDirection) {
                if (uShadowsEnabled == 0 || vShadowCoord.w <= 0.0) return 1.0;
                vec3 projected = vShadowCoord.xyz / vShadowCoord.w;
                projected = projected * 0.5 + 0.5;
                if (projected.z > 1.0 || projected.x < 0.0 || projected.x > 1.0 || projected.y < 0.0 || projected.y > 1.0) return 1.0;
                float bias = max(0.00035 * (1.0 - dot(normal, lightDirection)), 0.00008);
                float visibility = 0.0;
                float radius = max(uShadowSoftness, 1.0);
                for (int x = -2; x <= 2; ++x) {
                    for (int y = -2; y <= 2; ++y) {
                        vec2 offset = vec2(float(x), float(y)) * uShadowTexelSize * radius * 0.5;
                        float storedDepth = texture(uShadowMap, projected.xy + offset).r;
                        visibility += projected.z - bias <= storedDepth ? 1.0 : 0.0;
                    }
                }
                return visibility / 25.0;
            }
            void main() {
                vec4 baseSample = uHasBaseColorTexture == 1 ? texture(uBaseColorTexture, textureUv(0)) : vec4(1.0);
                vec3 base = srgbToLinear(baseSample.rgb) * uColor.rgb * vVertexColor.rgb;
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
                float shadowVisibility = calculateShadow(n, lightDir);
                vec3 direct = (diffuse + specular) * ndotl * uSunIntensity * shadowVisibility;
                vec3 ambient = base * (uAmbientIntensity * occlusion);
                vec3 moonLight = base * max(dot(n, normalize(uMoonDirection)), 0.0) * uMoonIntensity * 0.42;
                vec3 emissiveSample = uHasEmissiveTexture == 1
                    ? srgbToLinear(texture(uEmissiveTexture, textureUv(4)).rgb) : vec3(1.0);
                vec3 emissive = uEmissiveFactor * emissiveSample;
                vec3 color = direct + ambient + moonLight + emissive;
                if (uHasEnvironmentMap == 1) {
                    vec3 reflectedDirection = reflect(-viewDir, n);
                    vec3 environmentRadiance = srgbToLinear(texture(uEnvironmentMap, reflectedDirection).rgb);
                    vec3 reflectionFresnel = f0 + (1.0 - f0) * pow(1.0 - ndotv, 5.0);
                    color += environmentRadiance * reflectionFresnel * uEnvironmentIntensity * (0.22 + metallic * 0.78);
                }
                if (uHdrOutput == 1) {
                    fragColor = vec4(max(color, vec3(0.0)), uColor.a * baseSample.a * vVertexColor.a);
                } else {
                    vec3 displayLinear = applyToneMapping(color);
                    fragColor = vec4(linearToSrgb(displayLinear), uColor.a * baseSample.a * vVertexColor.a);
                }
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
        vertexColorLocation = GLES30.glGetAttribLocation(program, "aVertexColor")
        useVertexColorLocation = GLES30.glGetUniformLocation(program, "uUseVertexColor")
        sunDirectionLocation = GLES30.glGetUniformLocation(program, "uSunDirection")
        sunIntensityLocation = GLES30.glGetUniformLocation(program, "uSunIntensity")
        moonDirectionLocation = GLES30.glGetUniformLocation(program, "uMoonDirection")
        ambientIntensityLocation = GLES30.glGetUniformLocation(program, "uAmbientIntensity")
        moonIntensityLocation = GLES30.glGetUniformLocation(program, "uMoonIntensity")
        lightVpLocation = GLES30.glGetUniformLocation(program, "uLightVP")
        shadowSamplerLocation = GLES30.glGetUniformLocation(program, "uShadowMap")
        shadowEnabledLocation = GLES30.glGetUniformLocation(program, "uShadowsEnabled")
        shadowTexelLocation = GLES30.glGetUniformLocation(program, "uShadowTexelSize")
        shadowSoftnessLocation = GLES30.glGetUniformLocation(program, "uShadowSoftness")
        environmentSamplerLocation = GLES30.glGetUniformLocation(program, "uEnvironmentMap")
        environmentEnabledLocation = GLES30.glGetUniformLocation(program, "uHasEnvironmentMap")
        environmentIntensityLocation = GLES30.glGetUniformLocation(program, "uEnvironmentIntensity")
        exposureLocation = GLES30.glGetUniformLocation(program, "uExposure")
        toneMappingModeLocation = GLES30.glGetUniformLocation(program, "uToneMappingMode")
        hdrOutputLocation = GLES30.glGetUniformLocation(program, "uHdrOutput")
        createShadowTarget(shadowResolution)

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
        surfaceWidth = width
        surfaceHeight = height
    }

    override fun onDrawFrame(gl: GL10?) {
        applyPendingEditorScene()
        val frameStart = System.nanoTime()
        val interval = targetFrameIntervalNanos
        val remaining = if (lastFrameNanos == 0L || interval == 0L) 0L else interval - (frameStart - lastFrameNanos)
        if (remaining > 0L) {
            try {
                Thread.sleep(remaining / 1_000_000L, (remaining % 1_000_000L).toInt())
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                return
            }
        }
        val now = System.nanoTime()
        val dt = if (lastFrameNanos == 0L) 0f else ((now - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
        val previousFrameNanos = lastFrameNanos
        lastFrameNanos = now
        onFrameTiming(now, if (previousFrameNanos == 0L) 0L else (now - previousFrameNanos).coerceAtLeast(0L))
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

        val hdrFrameActive = requestedHdrEnabled && hdrRenderTarget.begin(surfaceWidth, surfaceHeight)
        if (!hdrFrameActive) GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)
        val skyLighting = environmentRuntime.advance(dt)
        if (requestedShadowResolution != shadowResolution) createShadowTarget(requestedShadowResolution)
        rebuildTerrainIfNeeded()
        renderShadowMap(frame, replayFrame, skyLighting.sunDirection)
        skyAtmosphere.draw(skyLighting, camera, aspectRatio, elapsedSeconds)
        GLES30.glUseProgram(program)
        if (hdrOutputLocation >= 0) GLES30.glUniform1i(hdrOutputLocation, if (hdrFrameActive) 1 else 0)
        if (lightVpLocation >= 0) GLES30.glUniformMatrix4fv(lightVpLocation, 1, false, lightViewProjection, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE5)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, shadowDepthTexture)
        if (shadowSamplerLocation >= 0) GLES30.glUniform1i(shadowSamplerLocation, 5)
        if (shadowEnabledLocation >= 0) GLES30.glUniform1i(shadowEnabledLocation, if (shadowFramebuffer != 0) 1 else 0)
        if (shadowTexelLocation >= 0) GLES30.glUniform1f(shadowTexelLocation, 1f / shadowResolution.toFloat())
        if (shadowSoftnessLocation >= 0) GLES30.glUniform1f(shadowSoftnessLocation, 1.35f)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE6)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_CUBE_MAP, environmentCubemapTexture)
        if (environmentSamplerLocation >= 0) GLES30.glUniform1i(environmentSamplerLocation, 6)
        if (environmentEnabledLocation >= 0) GLES30.glUniform1i(environmentEnabledLocation, if (environmentCubemapTexture != 0) 1 else 0)
        if (environmentIntensityLocation >= 0) GLES30.glUniform1f(environmentIntensityLocation, environmentReflectionIntensity)
        if (exposureLocation >= 0) GLES30.glUniform1f(exposureLocation, requestedExposure)
        if (toneMappingModeLocation >= 0) GLES30.glUniform1i(toneMappingModeLocation, requestedToneMappingMode.shaderValue)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        if (sunDirectionLocation >= 0) GLES30.glUniform3f(sunDirectionLocation,
            skyLighting.sunDirection.x, skyLighting.sunDirection.y, skyLighting.sunDirection.z)
        if (sunIntensityLocation >= 0) GLES30.glUniform1f(sunIntensityLocation, skyLighting.sunIntensity)
        if (moonDirectionLocation >= 0) GLES30.glUniform3f(moonDirectionLocation,
            skyLighting.moonDirection.x, skyLighting.moonDirection.y, skyLighting.moonDirection.z)
        if (ambientIntensityLocation >= 0) GLES30.glUniform1f(ambientIntensityLocation,
            (0.08f + skyLighting.ambientIntensity * 0.45f).coerceIn(0.06f, 0.34f))
        if (moonIntensityLocation >= 0) GLES30.glUniform1f(moonIntensityLocation, skyLighting.moonIntensity)
        syncImportedModel()
        GLES30.glUniform1i(useVertexColorLocation, 0)
        GLES30.glUniform3f(cameraLocation, camera.position.x, camera.position.y, camera.position.z)
        vertices.position(0)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 24, vertices)
        vertices.position(3)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, 24, vertices)

        val transparentGltfDraws = mutableListOf<Pair<Float, () -> Unit>>()
        activeGltf?.let { modelData ->
            val pose = GltfSkinning.evaluate(modelData, elapsedSeconds, primaryAnimation, secondaryAnimation, animationBlendWeight)
            modelData.nodes.forEachIndexed { nodeIndex, node ->
                val meshIndex = node.meshIndex ?: return@forEachIndexed
                gltfMeshes.filter { it.meshIndex == meshIndex }.forEach { mesh ->
                    val transform = pose.worldMatrices[nodeIndex]
                    val palette = pose.skinMatrices(nodeIndex)
                    val morphWeights = pose.morphWeights(nodeIndex)
                    if (mesh.color[3] < 0.999f) {
                        val worldPosition = Vec3(transform[12], transform[13], transform[14])
                        transparentGltfDraws += distanceSquared(worldPosition, camera.position) to {
                            drawImportedPrimitive(mesh, transform, palette, morphWeights)
                        }
                    } else {
                        drawImportedPrimitive(mesh, transform, palette, morphWeights)
                    }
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

        drawTerrain()
        val visibleSceneNodes = scene.visibleNodes()
        visibleSceneNodes.filter { it.second.material.opacity >= 0.999f }
            .sortedWith(compareBy<Pair<SceneNode, MeshAsset>> { it.first.renderOrder }
                .thenBy { distanceSquared(it.first.transform.position, camera.position) })
            .forEach { (node, asset) -> drawSceneNode(node, asset) }

        // Live citizens, remote player avatars, vehicles, the active threat and raid boss
        // are rendered from the same simulation snapshot that drives their state changes.
        livingWorldSnapshot?.let { world ->
            world.citizens.forEachIndexed { index, citizen ->
                val x = (citizen.position.x * 0.12).toFloat().coerceIn(-2.4f, 2.4f)
                val z = (-16.0 - index * 8.0 + citizen.position.z * 0.12).toFloat()
                val tint = when (citizen.profession) {
                    com.devimpact.gamestudio.core.Profession.FARMER -> floatArrayOf(0.24f, 0.68f, 0.31f)
                    com.devimpact.gamestudio.core.Profession.MECHANIC -> floatArrayOf(0.68f, 0.69f, 0.73f)
                    com.devimpact.gamestudio.core.Profession.MERCHANT -> floatArrayOf(0.86f, 0.63f, 0.24f)
                    else -> floatArrayOf(0.36f, 0.62f, 0.82f)
                }
                drawBox(x, 0.78f, z, 0.28f, 0.58f, 0.24f, tint[0], tint[1], tint[2], metallic = 0.12f, roughness = 0.72f)
                drawBox(x, 1.45f, z, 0.21f, 0.21f, 0.21f, 0.72f, 0.55f, 0.39f, roughness = 0.8f)
            }
            world.players.filter { it.online && it.id != "local-player" }.forEachIndexed { index, remote ->
                val x = (remote.position.x * 0.12).toFloat().coerceIn(-2.5f, 2.5f)
                val z = -24f - index * 5f
                drawBox(x, 0.8f, z, 0.3f, 0.58f, 0.25f, 0.18f, 0.72f, 0.96f, metallic = 0.28f)
                drawBox(x, 1.47f, z, 0.22f, 0.22f, 0.22f, 0.12f, 0.2f, 0.27f, metallic = 0.4f)
            }
            world.vehicles.forEachIndexed { index, vehicle ->
                val x = (vehicle.position.x * 0.12).toFloat().coerceIn(-2.3f, 2.3f)
                val z = (-34.0 + vehicle.position.z * 0.08 - index * 8.0).toFloat()
                val length = if (vehicle.kind == com.devimpact.gamestudio.core.VehicleKind.TRUCK || vehicle.kind == com.devimpact.gamestudio.core.VehicleKind.BOAT) 0.95f else 0.65f
                val healthTint = (vehicle.durability / 100f).coerceIn(0.15f, 1f)
                drawBox(x, 0.45f, z, 0.55f, 0.28f, length, 0.18f + (1f-healthTint)*0.65f, 0.42f*healthTint, 0.78f*healthTint, metallic = 0.55f, roughness = 0.3f)
                drawBox(x, 0.72f, z, 0.34f, 0.2f, length*0.42f, 0.12f, 0.18f, 0.22f, metallic = 0.35f)
            }
            world.boss?.takeIf { !it.defeated }?.let { boss ->
                val healthRatio = boss.health.toFloat() / boss.maxHealth.toFloat()
                drawBox(0f, 1.0f, -58f, 0.9f, 1.1f, 0.65f, 0.42f + (1f-healthRatio)*0.45f, 0.08f, 0.1f, metallic = 0.42f, roughness = 0.28f, emissive = 0.18f + (1f-healthRatio)*0.5f)
                drawBox(0f, 2.15f, -58f, 0.52f, 0.45f, 0.48f, 0.24f, 0.06f, 0.08f, metallic = 0.35f, emissive = 0.12f)
            }
            world.threat?.takeIf { it.active }?.let { pursuer ->
                val x = (pursuer.position.x * 0.12).toFloat().coerceIn(-2.6f, 2.6f)
                val z = (-30.0 + pursuer.position.z * 0.08).toFloat().coerceIn(-52f, -8f)
                drawBox(x, 0.9f, z, 0.36f, 0.82f, 0.3f, 0.55f, 0.025f, 0.035f, metallic = 0.2f, roughness = 0.42f, emissive = 0.65f)
                drawBox(x, 1.82f, z, 0.25f, 0.25f, 0.25f, 0.16f, 0.01f, 0.02f, emissive = 0.8f)
            }
            if (world.weather == com.devimpact.gamestudio.core.WeatherKind.RAIN || world.weather == com.devimpact.gamestudio.core.WeatherKind.STORM) {
                repeat(if (world.weather == com.devimpact.gamestudio.core.WeatherKind.STORM) 28 else 14) { index ->
                    val x = kotlin.math.sin(elapsedSeconds * 1.7f + index * 2.1f) * 3.0f
                    val y = 3.4f - ((elapsedSeconds * 5f + index * 0.37f) % 3.8f)
                    val z = -5f - (index % 7) * 7f
                    drawBox(x, y, z, 0.012f, 0.16f, 0.012f, 0.55f, 0.68f, 0.82f, roughness = 0.2f, alpha = 0.42f)
                }
            }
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

        val transparentNodes = visibleSceneNodes.filter { it.second.material.opacity < 0.999f }
            .sortedByDescending { distanceSquared(it.first.transform.position, camera.position) }
        if (transparentNodes.isNotEmpty()) {
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
            GLES30.glDepthMask(false)
            transparentNodes.forEach { (node, asset) -> drawSceneNode(node, asset) }
            GLES30.glDepthMask(true)
        }
        if (transparentGltfDraws.isNotEmpty()) {
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
            GLES30.glDepthMask(false)
            transparentGltfDraws.sortedByDescending { it.first }.forEach { it.second.invoke() }
            GLES30.glDepthMask(true)
        }
        particles.update(dt).forEach { particle ->
            val alpha = (1f - particle.ageSeconds / particle.lifetimeSeconds).coerceIn(0f, 1f)
            drawBox(particle.position.x, particle.position.y, particle.position.z, 0.035f, 0.035f, 0.035f, 1f, 0.68f, 0.16f, emissive = 0.4f * alpha, roughness = 0.4f)
        }
        val activeEffects = synchronized(particleEffectLock) { particleEffects.update(dt) }
        if (activeEffects.isNotEmpty()) {
            GLES30.glEnable(GLES30.GL_BLEND)
            GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
            GLES30.glDepthMask(false)
            activeEffects.forEach { particle ->
                val age = particle.normalizedAge
                val growth = if (particle.kind == ParticleEffectKind.SMOKE || particle.kind == ParticleEffectKind.DUST) 0.65f + age else 1f
                val sx = if (particle.kind == ParticleEffectKind.RAIN) particle.size * 0.32f else particle.size * growth
                val sy = if (particle.kind == ParticleEffectKind.RAIN) particle.size * 5f else particle.size * growth
                val sz = if (particle.kind == ParticleEffectKind.RAIN) particle.size * 0.32f else particle.size * growth
                val emissive = when (particle.kind) {
                    ParticleEffectKind.EXPLOSION, ParticleEffectKind.SPARKS, ParticleEffectKind.METAL_SPARK,
                    ParticleEffectKind.FIRE, ParticleEffectKind.ELECTRIC_ARC, ParticleEffectKind.MAGIC_ENERGY,
                    ParticleEffectKind.EMBER -> 0.75f * particle.alpha
                    else -> 0.05f
                }
                drawBox(
                    particle.position.x, particle.position.y, particle.position.z,
                    sx, sy, sz, particle.color.x, particle.color.y, particle.color.z,
                    metallic = 0.05f, roughness = 0.72f, emissive = emissive,
                    rotationZ = particle.rotationRadians * 57.29578f,
                    alpha = particle.alpha
                )
            }
            GLES30.glDepthMask(true)
        }
        GLES30.glDisableVertexAttribArray(4)
        GLES30.glDisableVertexAttribArray(3)
        GLES30.glDisableVertexAttribArray(2)
        GLES30.glDisableVertexAttribArray(1)
        GLES30.glDisableVertexAttribArray(0)
        if (hdrFrameActive) hdrRenderTarget.end(requestedExposure, requestedToneMappingMode.shaderValue)
    }


    private fun rebuildTerrainIfNeeded() {
        val terrain = requestedTerrain
        if (terrain == null) {
            if (terrainVertexBuffer != 0) GLES30.glDeleteBuffers(1, intArrayOf(terrainVertexBuffer), 0)
            if (terrainIndexBuffer != 0) GLES30.glDeleteBuffers(1, intArrayOf(terrainIndexBuffer), 0)
            terrainVertexBuffer = 0
            terrainIndexBuffer = 0
            terrainIndexCount = 0
            uploadedTerrainRevision = -1L
            return
        }
        if (terrain.revision == uploadedTerrainRevision && terrainVertexBuffer != 0) return
        val mesh = terrain.buildMesh()
        val vertexCount = mesh.positions.size / 3
        val interleaved = FloatArray(vertexCount * 12)
        val layerColors = arrayOf(
            floatArrayOf(0.20f, 0.42f, 0.14f),
            floatArrayOf(0.38f, 0.36f, 0.33f),
            floatArrayOf(0.72f, 0.60f, 0.38f),
            floatArrayOf(0.88f, 0.93f, 0.98f)
        )
        for (i in 0 until vertexCount) {
            val offset = i * 12
            for (axis in 0..2) {
                interleaved[offset + axis] = mesh.positions[i * 3 + axis]
                interleaved[offset + 3 + axis] = mesh.normals[i * 3 + axis]
            }
            interleaved[offset + 6] = mesh.uvs[i * 2]
            interleaved[offset + 7] = mesh.uvs[i * 2 + 1]
            for (channel in 0..2) {
                var color = 0f
                for (layer in 0..3) color += mesh.materialWeights[i * 4 + layer] * layerColors[layer][channel]
                interleaved[offset + 8 + channel] = color
            }
            interleaved[offset + 11] = 1f
        }
        val vertexData = ByteBuffer.allocateDirect(interleaved.size * 4).order(ByteOrder.nativeOrder())
            .asFloatBuffer().put(interleaved).apply { position(0) }
        val indexData = ByteBuffer.allocateDirect(mesh.indices.size * 4).order(ByteOrder.nativeOrder())
            .asIntBuffer().put(mesh.indices).apply { position(0) }
        if (terrainVertexBuffer == 0) {
            val buffers = IntArray(2)
            GLES30.glGenBuffers(2, buffers, 0)
            terrainVertexBuffer = buffers[0]
            terrainIndexBuffer = buffers[1]
        }
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, terrainVertexBuffer)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, interleaved.size * 4, vertexData, GLES30.GL_DYNAMIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, terrainIndexBuffer)
        GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, mesh.indices.size * 4, indexData, GLES30.GL_DYNAMIC_DRAW)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
        terrainIndexCount = mesh.indices.size
        uploadedTerrainRevision = mesh.revision
    }

    private fun drawTerrain() {
        if (terrainVertexBuffer == 0 || terrainIndexCount == 0) return
        Matrix.setIdentityM(model, 0)
        Matrix.multiplyMM(mvp, 0, viewProjection, 0, model, 0)
        GLES30.glUniformMatrix4fv(mvpLocation, 1, false, mvp, 0)
        GLES30.glUniformMatrix4fv(modelLocation, 1, false, model, 0)
        GLES30.glUniform4f(colorLocation, 1f, 1f, 1f, 1f)
        GLES30.glUniform3f(materialLocation, 0f, 0.92f, 0f)
        GLES30.glUniform3f(GLES30.glGetUniformLocation(program, "uEmissiveFactor"), 0f, 0f, 0f)
        GLES30.glUniform1i(useVertexColorLocation, 1)
        for (name in arrayOf("uHasBaseColorTexture", "uHasMetallicRoughnessTexture", "uHasNormalTexture", "uHasOcclusionTexture", "uHasEmissiveTexture")) {
            GLES30.glUniform1i(GLES30.glGetUniformLocation(program, name), 0)
        }
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, terrainVertexBuffer)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glEnableVertexAttribArray(2)
        GLES30.glEnableVertexAttribArray(vertexColorLocation)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 48, 0)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, 48, 12)
        GLES30.glVertexAttribPointer(2, 2, GLES30.GL_FLOAT, false, 48, 24)
        GLES30.glVertexAttribPointer(vertexColorLocation, 4, GLES30.GL_FLOAT, false, 48, 32)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, terrainIndexBuffer)
        GLES30.glDrawElements(GLES30.GL_TRIANGLES, terrainIndexCount, GLES30.GL_UNSIGNED_INT, 0)
        GLES30.glDisableVertexAttribArray(vertexColorLocation)
        GLES30.glDisableVertexAttribArray(2)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
        GLES30.glUniform1i(useVertexColorLocation, 0)
    }

    private fun geometryFor(asset: MeshAsset): PrimitiveGeometry {
        if (asset.customVertices.isEmpty()) return geometryFor(asset.primitive)
        return customAssetGeometry.getOrPut(asset.id) {
            val data = ArrayList<Float>(asset.customIndices.size * 6)
            fun vertex(index: Int, normalX: Float, normalY: Float, normalZ: Float) {
                val point = asset.customVertices[index]
                data += point.x; data += point.y; data += point.z
                data += normalX; data += normalY; data += normalZ
            }
            asset.customIndices.chunked(3).forEach { triangle ->
                val a = asset.customVertices[triangle[0]]
                val b = asset.customVertices[triangle[1]]
                val c = asset.customVertices[triangle[2]]
                val abX = b.x - a.x; val abY = b.y - a.y; val abZ = b.z - a.z
                val acX = c.x - a.x; val acY = c.y - a.y; val acZ = c.z - a.z
                val nx = abY * acZ - abZ * acY
                val ny = abZ * acX - abX * acZ
                val nz = abX * acY - abY * acX
                val length = kotlin.math.sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(0.000001f)
                val normalX = nx / length; val normalY = ny / length; val normalZ = nz / length
                vertex(triangle[0], normalX, normalY, normalZ)
                vertex(triangle[1], normalX, normalY, normalZ)
                vertex(triangle[2], normalX, normalY, normalZ)
            }
            val floats = FloatArray(data.size) { data[it] }
            val buffer = ByteBuffer.allocateDirect(floats.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
            buffer.put(floats).position(0)
            PrimitiveGeometry(buffer, floats.size / 6)
        }
    }

    private fun geometryFor(primitive: MeshPrimitive): PrimitiveGeometry {
        if (primitive == MeshPrimitive.CUBE) return PrimitiveGeometry(vertices, 36)
        return generatedPrimitiveGeometry.getOrPut(primitive) {
            val data = ArrayList<Float>()
            fun vertex(p: FloatArray, n: FloatArray) {
                data += p[0]; data += p[1]; data += p[2]
                data += n[0]; data += n[1]; data += n[2]
            }
            fun tri(a: FloatArray, b: FloatArray, c: FloatArray, na: FloatArray, nb: FloatArray, nc: FloatArray) {
                vertex(a, na); vertex(b, nb); vertex(c, nc)
            }
            when (primitive) {
                MeshPrimitive.PLANE -> {
                    val n = floatArrayOf(0f, 1f, 0f)
                    val a = floatArrayOf(-1f, 0f, -1f)
                    val b = floatArrayOf(1f, 0f, -1f)
                    val c = floatArrayOf(1f, 0f, 1f)
                    val d = floatArrayOf(-1f, 0f, 1f)
                    tri(a, c, b, n, n, n); tri(a, d, c, n, n, n)
                }
                MeshPrimitive.SPHERE -> {
                    val latitudes = 18
                    val longitudes = 28
                    fun point(lat: Float, lon: Float): FloatArray {
                        val ring = kotlin.math.cos(lat)
                        return floatArrayOf(ring * kotlin.math.cos(lon), kotlin.math.sin(lat), ring * kotlin.math.sin(lon))
                    }
                    for (lat in 0 until latitudes) for (lon in 0 until longitudes) {
                        val p00 = point((-Math.PI / 2.0 + Math.PI * lat / latitudes).toFloat(), (2.0 * Math.PI * lon / longitudes).toFloat())
                        val p10 = point((-Math.PI / 2.0 + Math.PI * (lat + 1) / latitudes).toFloat(), (2.0 * Math.PI * lon / longitudes).toFloat())
                        val p11 = point((-Math.PI / 2.0 + Math.PI * (lat + 1) / latitudes).toFloat(), (2.0 * Math.PI * (lon + 1) / longitudes).toFloat())
                        val p01 = point((-Math.PI / 2.0 + Math.PI * lat / latitudes).toFloat(), (2.0 * Math.PI * (lon + 1) / longitudes).toFloat())
                        tri(p00, p10, p11, p00, p10, p11)
                        tri(p00, p11, p01, p00, p11, p01)
                    }
                }
                MeshPrimitive.CYLINDER -> {
                    val segments = 32
                    for (i in 0 until segments) {
                        val a0 = (2.0 * Math.PI * i / segments).toFloat()
                        val a1 = (2.0 * Math.PI * (i + 1) / segments).toFloat()
                        val b0 = floatArrayOf(kotlin.math.cos(a0), -1f, kotlin.math.sin(a0))
                        val b1 = floatArrayOf(kotlin.math.cos(a1), -1f, kotlin.math.sin(a1))
                        val t0 = floatArrayOf(kotlin.math.cos(a0), 1f, kotlin.math.sin(a0))
                        val t1 = floatArrayOf(kotlin.math.cos(a1), 1f, kotlin.math.sin(a1))
                        val n0 = floatArrayOf(kotlin.math.cos(a0), 0f, kotlin.math.sin(a0))
                        val n1 = floatArrayOf(kotlin.math.cos(a1), 0f, kotlin.math.sin(a1))
                        tri(b0, t0, t1, n0, n0, n1); tri(b0, t1, b1, n0, n1, n1)
                        val bottom = floatArrayOf(0f, -1f, 0f)
                        val top = floatArrayOf(0f, 1f, 0f)
                        tri(bottom, b0, b1, bottom, bottom, bottom)
                        tri(top, t1, t0, top, top, top)
                    }
                }
                MeshPrimitive.CAPSULE -> {
                    val segments = 28
                    val profile = mutableListOf<Pair<Float, Float>>()
                    for (i in 0..8) {
                        val angle = (-Math.PI / 2.0 + Math.PI / 2.0 * i / 8.0).toFloat()
                        profile += (-0.5f + kotlin.math.sin(angle)) to kotlin.math.cos(angle)
                    }
                    profile += 0.5f to 1f
                    for (i in 1..8) {
                        val angle = (Math.PI / 2.0 * i / 8.0).toFloat()
                        profile += (0.5f + kotlin.math.sin(angle)) to kotlin.math.cos(angle)
                    }
                    for (row in 0 until profile.lastIndex) for (segment in 0 until segments) {
                        val a0 = (2.0 * Math.PI * segment / segments).toFloat()
                        val a1 = (2.0 * Math.PI * (segment + 1) / segments).toFloat()
                        fun ring(rowIndex: Int, angle: Float): Pair<FloatArray, FloatArray> {
                            val (y, radius) = profile[rowIndex]
                            val normalY = when {
                                rowIndex <= 8 -> kotlin.math.sin((-Math.PI / 2.0 + Math.PI / 2.0 * rowIndex / 8.0).toFloat())
                                rowIndex == 9 -> 0f
                                else -> kotlin.math.sin((Math.PI / 2.0 * (rowIndex - 9) / 8.0).toFloat())
                            }
                            val normalRadius = kotlin.math.sqrt((1f - normalY * normalY).coerceAtLeast(0f))
                            val normal = floatArrayOf(normalRadius * kotlin.math.cos(angle), normalY, normalRadius * kotlin.math.sin(angle))
                            return floatArrayOf(radius * kotlin.math.cos(angle), y, radius * kotlin.math.sin(angle)) to normal
                        }
                        val p00 = ring(row, a0); val p01 = ring(row, a1)
                        val p10 = ring(row + 1, a0); val p11 = ring(row + 1, a1)
                        tri(p00.first, p10.first, p11.first, p00.second, p10.second, p11.second)
                        tri(p00.first, p11.first, p01.first, p00.second, p11.second, p01.second)
                    }
                }
                MeshPrimitive.CUBE -> Unit
            }
            val floats = FloatArray(data.size) { data[it] }
            val buffer = ByteBuffer.allocateDirect(floats.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
            buffer.put(floats).position(0)
            PrimitiveGeometry(buffer, floats.size / 6)
        }
    }

    private fun applyNodeTransform(node: SceneNode) {
        val p = node.transform.position
        val r = node.transform.rotationDegrees
        val scale = node.transform.scale
        Matrix.setIdentityM(model, 0)
        Matrix.translateM(model, 0, p.x, p.y, p.z)
        if (r.x != 0f) Matrix.rotateM(model, 0, r.x, 1f, 0f, 0f)
        if (r.y != 0f) Matrix.rotateM(model, 0, r.y, 0f, 1f, 0f)
        if (r.z != 0f) Matrix.rotateM(model, 0, r.z, 0f, 0f, 1f)
        Matrix.scaleM(model, 0, scale.x, scale.y, scale.z)
    }

    private fun drawSceneNode(node: SceneNode, asset: MeshAsset) {
        val material = asset.material
        applyNodeTransform(node)
        Matrix.multiplyMM(mvp, 0, viewProjection, 0, model, 0)
        GLES30.glUniformMatrix4fv(mvpLocation, 1, false, mvp, 0)
        GLES30.glUniformMatrix4fv(modelLocation, 1, false, model, 0)
        GLES30.glUniform4f(colorLocation, material.baseColor.x, material.baseColor.y, material.baseColor.z, material.opacity)
        GLES30.glUniform3f(materialLocation, material.metallic, material.roughness, 0f)
        GLES30.glUniform3f(GLES30.glGetUniformLocation(program, "uEmissiveFactor"),
            material.emissive.x, material.emissive.y, material.emissive.z)
        for (name in arrayOf("uHasBaseColorTexture", "uHasMetallicRoughnessTexture", "uHasNormalTexture", "uHasOcclusionTexture", "uHasEmissiveTexture")) {
            GLES30.glUniform1i(GLES30.glGetUniformLocation(program, name), 0)
        }
        val geometry = geometryFor(asset)
        geometry.buffer.position(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glEnableVertexAttribArray(0); GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 24, geometry.buffer)
        geometry.buffer.position(3)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, 24, geometry.buffer)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, geometry.vertexCount)
        geometry.buffer.position(0)
    }

    private fun castSceneNode(node: SceneNode, asset: MeshAsset) {
        applyNodeTransform(node)
        GLES30.glUniformMatrix4fv(shadowModelLocation, 1, false, model, 0)
        val geometry = geometryFor(asset)
        geometry.buffer.position(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 24, geometry.buffer)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, geometry.vertexCount)
        geometry.buffer.position(0)
    }

    private fun distanceSquared(a: Vec3, b: Vec3): Float {
        val x = a.x - b.x
        val y = a.y - b.y
        val z = a.z - b.z
        return x * x + y * y + z * z
    }

    private fun createShadowTarget(size: Int) {
        shadowResolution = size
        if (shadowFramebuffer != 0) GLES30.glDeleteFramebuffers(1, intArrayOf(shadowFramebuffer), 0)
        if (shadowDepthTexture != 0) GLES30.glDeleteTextures(1, intArrayOf(shadowDepthTexture), 0)
        shadowFramebuffer = 0
        shadowDepthTexture = 0
        val texture = IntArray(1)
        GLES30.glGenTextures(1, texture, 0)
        shadowDepthTexture = texture[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, shadowDepthTexture)
        GLES30.glTexImage2D(GLES30.GL_TEXTURE_2D, 0, GLES30.GL_DEPTH_COMPONENT24, size, size, 0,
            GLES30.GL_DEPTH_COMPONENT, GLES30.GL_UNSIGNED_INT, null)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        val framebuffer = IntArray(1)
        GLES30.glGenFramebuffers(1, framebuffer, 0)
        shadowFramebuffer = framebuffer[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, shadowFramebuffer)
        GLES30.glFramebufferTexture2D(GLES30.GL_FRAMEBUFFER, GLES30.GL_DEPTH_ATTACHMENT, GLES30.GL_TEXTURE_2D, shadowDepthTexture, 0)
        GLES30.glDrawBuffers(1, intArrayOf(GLES30.GL_NONE), 0)
        GLES30.glReadBuffer(GLES30.GL_NONE)
        val status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        if (status != GLES30.GL_FRAMEBUFFER_COMPLETE) {
            android.util.Log.w("GPlatformShadow", "Depth framebuffer unavailable: 0x" + Integer.toHexString(status))
            GLES30.glDeleteFramebuffers(1, intArrayOf(shadowFramebuffer), 0)
            GLES30.glDeleteTextures(1, intArrayOf(shadowDepthTexture), 0)
            shadowFramebuffer = 0
            shadowDepthTexture = 0
            return
        }
        if (shadowProgram == 0) {
            val vertex = compile(GLES30.GL_VERTEX_SHADER, """
                #version 300 es
                layout(location=0) in vec3 aPosition;
                layout(location=3) in vec4 aJoints;
                layout(location=4) in vec4 aWeights;
                uniform mat4 uLightVP;
                uniform mat4 uModel;
                uniform mat4 uJointMatrices[48];
                uniform int uSkinning;
                void main() {
                    mat4 skin = mat4(1.0);
                    if (uSkinning == 1) {
                        skin = mat4(0.0);
                        for (int i = 0; i < 4; ++i) {
                            int joint = int(aJoints[i] + 0.5);
                            skin += uJointMatrices[joint] * aWeights[i];
                        }
                    }
                    gl_Position = uLightVP * uModel * skin * vec4(aPosition, 1.0);
                }
            """.trimIndent())
            val fragment = compile(GLES30.GL_FRAGMENT_SHADER, """
                #version 300 es
                precision highp float;
                void main() { }
            """.trimIndent())
            shadowProgram = GLES30.glCreateProgram()
            GLES30.glAttachShader(shadowProgram, vertex)
            GLES30.glAttachShader(shadowProgram, fragment)
            GLES30.glLinkProgram(shadowProgram)
            val linked = IntArray(1)
            GLES30.glGetProgramiv(shadowProgram, GLES30.GL_LINK_STATUS, linked, 0)
            check(linked[0] == GLES30.GL_TRUE) { "Shadow shader link failed: " + GLES30.glGetProgramInfoLog(shadowProgram) }
            GLES30.glDeleteShader(vertex)
            GLES30.glDeleteShader(fragment)
            shadowModelLocation = GLES30.glGetUniformLocation(shadowProgram, "uModel")
            shadowLightVpLocation = GLES30.glGetUniformLocation(shadowProgram, "uLightVP")
            shadowSkinningLocation = GLES30.glGetUniformLocation(shadowProgram, "uSkinning")
            shadowJointMatricesLocation = GLES30.glGetUniformLocation(shadowProgram, "uJointMatrices[0]")
        }
    }

    private fun renderShadowMap(frame: EngineSnapshot, replayFrame: com.devimpact.gamestudio.core.ReplayFrame?, sunDirection: Vec3) {
        if (shadowFramebuffer == 0 || shadowProgram == 0) return
        // Preserve the active scene target: the caller may already be rendering
        // into the HDR framebuffer rather than the default surface framebuffer.
        val previousFramebuffer = IntArray(1)
        val previousViewport = IntArray(4)
        GLES30.glGetIntegerv(GLES30.GL_FRAMEBUFFER_BINDING, previousFramebuffer, 0)
        GLES30.glGetIntegerv(GLES30.GL_VIEWPORT, previousViewport, 0)
        try {
        val center = Vec3(frame.player.position.x, frame.player.position.y, frame.player.position.z - 38f)
        val directionLength = kotlin.math.sqrt(sunDirection.x * sunDirection.x + sunDirection.y * sunDirection.y + sunDirection.z * sunDirection.z).coerceAtLeast(0.001f)
        val dx = sunDirection.x / directionLength
        val dy = sunDirection.y / directionLength
        val dz = sunDirection.z / directionLength
        // The lighting vector points from each surface toward the sun, so place the light camera on that side.
        val eye = Vec3(center.x + dx * 90f, center.y + dy * 90f, center.z + dz * 90f)
        val lightView = FloatArray(16)
        val lightProjection = FloatArray(16)
        Matrix.setLookAtM(lightView, 0, eye.x, eye.y, eye.z, center.x, center.y, center.z, 0f, 1f, 0f)
        // Snap the light-space frustum center to shadow texels. This prevents
        // sub-texel player/camera movement from continuously shifting the map.
        val lightCenter = FloatArray(4)
        Matrix.multiplyMV(lightCenter, 0, lightView, 0,
            floatArrayOf(center.x, center.y, center.z, 1f), 0)
        val worldUnitsPerTexel = 68f / shadowResolution.toFloat()
        val snappedX = kotlin.math.round(lightCenter[0] / worldUnitsPerTexel) * worldUnitsPerTexel
        val snappedY = kotlin.math.round(lightCenter[1] / worldUnitsPerTexel) * worldUnitsPerTexel
        lightView[12] += snappedX - lightCenter[0]
        lightView[13] += snappedY - lightCenter[1]
        Matrix.orthoM(lightProjection, 0, -34f, 34f, -34f, 34f, 1f, 190f)
        Matrix.multiplyMM(lightViewProjection, 0, lightProjection, 0, lightView, 0)

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, shadowFramebuffer)
        GLES30.glDepthMask(true)
        GLES30.glViewport(0, 0, shadowResolution, shadowResolution)
        GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glDisable(GLES30.GL_BLEND)
        GLES30.glEnable(GLES30.GL_POLYGON_OFFSET_FILL)
        GLES30.glPolygonOffset(2f, 4f)
        GLES30.glUseProgram(shadowProgram)
        GLES30.glUniformMatrix4fv(shadowLightVpLocation, 1, false, lightViewProjection, 0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glDisableVertexAttribArray(3)
        GLES30.glDisableVertexAttribArray(4)
        GLES30.glUniform1i(shadowSkinningLocation, 0)
        vertices.position(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 24, vertices)

        fun castBox(x: Float, y: Float, z: Float, sx: Float, sy: Float, sz: Float, rotationY: Float = 0f, rotationZ: Float = 0f) {
            Matrix.setIdentityM(model, 0)
            Matrix.translateM(model, 0, x, y, z)
            if (rotationY != 0f) Matrix.rotateM(model, 0, rotationY, 0f, 1f, 0f)
            if (rotationZ != 0f) Matrix.rotateM(model, 0, rotationZ, 0f, 0f, 1f)
            Matrix.scaleM(model, 0, sx, sy, sz)
            GLES30.glUniformMatrix4fv(shadowModelLocation, 1, false, model, 0)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 36)
        }

        if (terrainVertexBuffer != 0 && terrainIndexCount > 0) {
            Matrix.setIdentityM(model, 0)
            GLES30.glUniformMatrix4fv(shadowModelLocation, 1, false, model, 0)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, terrainVertexBuffer)
            GLES30.glEnableVertexAttribArray(0)
            GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 48, 0)
            GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, terrainIndexBuffer)
            GLES30.glDrawElements(GLES30.GL_TRIANGLES, terrainIndexCount, GLES30.GL_UNSIGNED_INT, 0)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
            GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
            vertices.position(0)
            GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 24, vertices)
        }
        scene.visibleNodes().filter { it.second.material.opacity >= 0.999f }.forEach { (node, asset) ->
            castSceneNode(node, asset)
        }
        val replayPositions = replayFrame?.positions
        replayPositions?.values?.forEach { p ->
            castBox(p.x.toFloat(), p.y.toFloat() + 0.78f, p.z.toFloat(), 0.30f, 0.55f, 0.24f)
            castBox(p.x.toFloat(), p.y.toFloat() + 1.43f, p.z.toFloat(), 0.22f, 0.22f, 0.22f)
        }
        if (replayPositions == null) {
            val player = frame.player
            if (player.isSliding) castBox(player.position.x, 0.28f, 0f, 0.68f, 0.25f, 0.34f)
            else {
                castBox(player.position.x, player.position.y + 0.82f, 0f, 0.34f, 0.58f, 0.27f)
                castBox(player.position.x, player.position.y + 1.48f, -0.02f, 0.25f, 0.22f, 0.24f)
            }
        }
        frame.entities.forEach { entity ->
            val x = (entity.lane - (engine.settings.laneCount - 1) / 2f) * engine.settings.laneWidth
            when (entity.type) {
                WorldEntityType.BARRIER, WorldEntityType.TRAIN -> castBox(x, entity.height * 0.5f, entity.z,
                    entity.width * 0.5f, entity.height * 0.5f, entity.depth * 0.5f)
                WorldEntityType.TUNNEL -> {
                    castBox(x, entity.height, entity.z, entity.width * 0.5f, 0.12f, entity.depth * 0.5f)
                    castBox(x - entity.width * 0.48f, entity.height * 0.5f, entity.z, 0.1f, entity.height * 0.5f, entity.depth * 0.5f)
                    castBox(x + entity.width * 0.48f, entity.height * 0.5f, entity.z, 0.1f, entity.height * 0.5f, entity.depth * 0.5f)
                }
                WorldEntityType.COIN -> castBox(x, 0.85f, entity.z, 0.18f, 0.28f, 0.08f, rotationY = (elapsedSeconds * 120f) % 360f)
            }
        }
        activeGltf?.let { modelData ->
            val pose = GltfSkinning.evaluate(modelData, elapsedSeconds, primaryAnimation, secondaryAnimation, animationBlendWeight)
            modelData.nodes.forEachIndexed { nodeIndex, node ->
                val meshIndex = node.meshIndex ?: return@forEachIndexed
                val palette = pose.skinMatrices(nodeIndex)
                val morphWeights = pose.morphWeights(nodeIndex)
                val cpuSkinFallback = palette.size > 48
                val gpuSkinning = palette.isNotEmpty() && !cpuSkinFallback
                gltfMeshes.filter { it.meshIndex == meshIndex }.forEach { mesh ->
                    val needsCpuDeformation = cpuSkinFallback || morphWeights.any { it != 0f }
                    val upload = if (needsCpuDeformation) {
                        val deformed = GltfSkinning.deformOnCpu(
                            mesh.sourceVertices, mesh.morphTargets, morphWeights,
                            if (cpuSkinFallback) palette else emptyList()
                        )
                        mesh.sourceVertexData.copyOf().also { data ->
                            deformed.forEachIndexed { vertexIndex, vertex ->
                                val offset = vertexIndex * 30
                                data[offset] = vertex.position.x
                                data[offset + 1] = vertex.position.y
                                data[offset + 2] = vertex.position.z
                            }
                        }
                    } else mesh.sourceVertexData
                    val vertexData = ByteBuffer.allocateDirect(upload.size * 4)
                        .order(ByteOrder.nativeOrder()).asFloatBuffer().put(upload).apply { position(0) }
                    GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, mesh.vertexBuffer)
                    GLES30.glBufferData(
                        GLES30.GL_ARRAY_BUFFER, upload.size * 4, vertexData,
                        if (needsCpuDeformation) GLES30.GL_STREAM_DRAW else GLES30.GL_DYNAMIC_DRAW
                    )
                    GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, mesh.vertexBuffer)
                    GLES30.glEnableVertexAttribArray(0)
                    GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 120, 0)
                    if (gpuSkinning) {
                        val packed = FloatArray(palette.size * 16)
                        palette.forEachIndexed { jointIndex, matrix ->
                            System.arraycopy(matrix, 0, packed, jointIndex * 16, 16)
                        }
                        GLES30.glUniformMatrix4fv(shadowJointMatricesLocation, palette.size, false, packed, 0)
                        GLES30.glUniform1i(shadowSkinningLocation, 1)
                        GLES30.glEnableVertexAttribArray(3)
                        GLES30.glEnableVertexAttribArray(4)
                        GLES30.glVertexAttribPointer(3, 4, GLES30.GL_FLOAT, false, 120, 32)
                        GLES30.glVertexAttribPointer(4, 4, GLES30.GL_FLOAT, false, 120, 48)
                    } else {
                        GLES30.glUniform1i(shadowSkinningLocation, 0)
                        GLES30.glDisableVertexAttribArray(3)
                        GLES30.glDisableVertexAttribArray(4)
                    }
                    GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, mesh.indexBuffer)
                    GLES30.glUniformMatrix4fv(shadowModelLocation, 1, false, pose.worldMatrices[nodeIndex], 0)
                    GLES30.glDrawElements(GLES30.GL_TRIANGLES, mesh.indexCount, GLES30.GL_UNSIGNED_INT, 0)
                }
            }
        }
        GLES30.glUniform1i(shadowSkinningLocation, 0)
        GLES30.glDisableVertexAttribArray(3)
        GLES30.glDisableVertexAttribArray(4)
        GLES30.glDisable(GLES30.GL_POLYGON_OFFSET_FILL)
        GLES30.glDisableVertexAttribArray(0)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, 0)
        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, 0)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        } finally {
            // Keep the caller's render target (notably the HDR scene FBO) intact
            // even if a caster upload or draw fails part-way through the shadow pass.
            GLES30.glDisable(GLES30.GL_POLYGON_OFFSET_FILL)
            GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, previousFramebuffer[0])
            GLES30.glViewport(previousViewport[0], previousViewport[1], previousViewport[2], previousViewport[3])
        }
    }

    private fun syncImportedModel() {
        val next = pendingGltf.getAndSet(null) ?: return
        gltfMeshes.forEach { mesh ->
            GLES30.glDeleteBuffers(1, intArrayOf(mesh.vertexBuffer), 0)
            GLES30.glDeleteBuffers(1, intArrayOf(mesh.indexBuffer), 0)
            val textureIds = intArrayOf(mesh.baseColorTexture, mesh.metallicRoughnessTexture, mesh.normalTexture, mesh.occlusionTexture, mesh.emissiveTexture, mesh.morphPositionTexture, mesh.morphNormalTexture).filter { it != 0 }.toIntArray()
            if (textureIds.isNotEmpty()) GLES30.glDeleteTextures(textureIds.size, textureIds, 0)
        }
        gltfMeshes.clear()
        next.primitives.forEach { primitive ->
            var morphPositionTexture = uploadMorphDeltaTexture(primitive.vertices.size, primitive.morphTargets) { it.positionDeltas }
            var morphNormalTexture = uploadMorphDeltaTexture(primitive.vertices.size, primitive.morphTargets) { it.normalDeltas }
            if (morphPositionTexture == 0 || morphNormalTexture == 0) {
                intArrayOf(morphPositionTexture, morphNormalTexture).filter { it != 0 }.forEach {
                    GLES30.glDeleteTextures(1, intArrayOf(it), 0)
                }
                morphPositionTexture = 0
                morphNormalTexture = 0
            }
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
                morphPositionTexture, morphNormalTexture,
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

    /** Uploads target-major RGBA32F position/normal delta textures for vertex-shader morph blending. */
    private fun uploadMorphDeltaTexture(
        vertexCount: Int,
        targets: List<com.devimpact.gamestudio.core.GltfMorphTarget>,
        channel: (com.devimpact.gamestudio.core.GltfMorphTarget) -> FloatArray
    ): Int {
        if (vertexCount <= 0 || targets.isEmpty() || targets.size > 16) return 0
        val estimatedBytes = vertexCount.toLong() * targets.size.toLong() * 4L * 4L * 2L
        if (estimatedBytes > 64L * 1024L * 1024L) return 0
        val maximumTextureSize = IntArray(1)
        GLES30.glGetIntegerv(GLES30.GL_MAX_TEXTURE_SIZE, maximumTextureSize, 0)
        if (vertexCount > maximumTextureSize[0] || targets.size > maximumTextureSize[0]) return 0
        val data = ByteBuffer.allocateDirect(vertexCount * targets.size * 4 * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer()
        targets.forEach { target ->
            val deltas = channel(target)
            if (deltas.size != vertexCount * 3) return 0
            for (vertex in 0 until vertexCount) {
                val offset = vertex * 3
                data.put(deltas[offset]).put(deltas[offset + 1]).put(deltas[offset + 2]).put(0f)
            }
        }
        data.position(0)
        val texture = IntArray(1)
        GLES30.glGenTextures(1, texture, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, texture[0])
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA32F, vertexCount, targets.size, 0,
            GLES30.GL_RGBA, GLES30.GL_FLOAT, data
        )
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        return texture[0]
    }

    private fun drawImportedPrimitive(mesh: GpuGltfPrimitive, transform: FloatArray, palette: List<FloatArray>, morphWeights: FloatArray) {
        Matrix.multiplyMM(mvp, 0, viewProjection, 0, transform, 0)
        GLES30.glUniformMatrix4fv(mvpLocation, 1, false, mvp, 0)
        GLES30.glUniformMatrix4fv(modelLocation, 1, false, transform, 0)
        GLES30.glUniform4fv(colorLocation, 1, mesh.color, 0)
        GLES30.glUniform3f(materialLocation, mesh.metallic, mesh.roughness, 0f)
        val cpuFallback = palette.size > 48
        val gpuSkinning = palette.isNotEmpty() && !cpuFallback
        val activeMorphCount = minOf(mesh.morphTargets.size, 16)
        val gpuMorphing = !cpuFallback && mesh.morphTargets.size <= 16 && activeMorphCount > 0 &&
            morphWeights.take(activeMorphCount).any { it != 0f } &&
            mesh.morphPositionTexture != 0 && mesh.morphNormalTexture != 0
        GLES30.glUniform1i(skinningLocation, if (gpuSkinning) 1 else 0)
        if (gpuSkinning) {
            val packed = FloatArray(palette.size * 16)
            palette.forEachIndexed { index, matrix -> System.arraycopy(matrix, 0, packed, index * 16, 16) }
            GLES30.glUniformMatrix4fv(jointMatricesLocation, palette.size, false, packed, 0)
        }
        val morphCountLocation = GLES30.glGetUniformLocation(program, "uMorphTargetCount")
        val morphWeightsLocation = GLES30.glGetUniformLocation(program, "uMorphWeights")
        val morphVertexCountLocation = GLES30.glGetUniformLocation(program, "uMorphVertexCount")
        GLES30.glUniform1i(morphCountLocation, if (gpuMorphing) activeMorphCount else 0)
        if (gpuMorphing) {
            GLES30.glUniform1fv(morphWeightsLocation, 16, FloatArray(16) { morphWeights.getOrElse(it) { 0f } }, 0)
            GLES30.glUniform1f(morphVertexCountLocation, mesh.sourceVertices.size.toFloat())
            GLES30.glActiveTexture(GLES30.GL_TEXTURE7)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, mesh.morphPositionTexture)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uMorphPositionTexture"), 7)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE8)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, mesh.morphNormalTexture)
            GLES30.glUniform1i(GLES30.glGetUniformLocation(program, "uMorphNormalTexture"), 8)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        }
        val needsCpuDeformation = cpuFallback || (morphWeights.any { it != 0f } && !gpuMorphing)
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
        for (unit in 7..8) {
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
        rotationZ: Float = 0f, rotationY: Float = 0f, alpha: Float = 1f
    ) {
        Matrix.setIdentityM(model, 0)
        Matrix.translateM(model, 0, x, y, z)
        if (rotationY != 0f) Matrix.rotateM(model, 0, rotationY, 0f, 1f, 0f)
        if (rotationZ != 0f) Matrix.rotateM(model, 0, rotationZ, 0f, 0f, 1f)
        Matrix.scaleM(model, 0, sx, sy, sz)
        Matrix.multiplyMM(mvp, 0, viewProjection, 0, model, 0)
        GLES30.glUniformMatrix4fv(mvpLocation, 1, false, mvp, 0)
        GLES30.glUniformMatrix4fv(modelLocation, 1, false, model, 0)
        GLES30.glUniform4f(colorLocation, r, g, b, alpha.coerceIn(0f, 1f))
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
