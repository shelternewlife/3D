package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.awt.SwingPanel
import com.devimpact.gamestudio.core.*
import org.lwjgl.opengl.GL
import org.lwjgl.opengl.GL11.*
import org.lwjgl.opengl.awt.AWTGLCanvas
import org.lwjgl.opengl.awt.GLData
import java.awt.BorderLayout
import java.awt.event.KeyAdapter
import java.awt.event.KeyEvent
import java.awt.event.MouseAdapter
import java.awt.event.MouseEvent
import java.awt.event.MouseWheelEvent
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.io.File
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.swing.JPanel
import javax.swing.Timer
import javax.swing.SwingUtilities
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicReference
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Clip
import javax.sound.sampled.FloatControl
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.pow

data class RenderGlError(val code: Int, val name: String, val count: Long)

internal data class GPlatformTouchPointerEvent(val id: Long, val phase: String, val x: Float, val y: Float)
private data class GPlatformTouchPointerState(val startX: Float, val startY: Float, var actionDispatched: Boolean = false)
data class RenderDiagnosticsSnapshot(
    val capturedAt: String,
    val frameNumber: Long,
    val frameTimeMillis: Float,
    val fps: Float,
    val viewportWidth: Int,
    val viewportHeight: Int,
    val depthTestEnabled: Boolean,
    val lightingEnabled: Boolean,
    val fogEnabled: Boolean,
    val blendingEnabled: Boolean,
    val cullingEnabled: Boolean,
    val texturingEnabled: Boolean,
    val sceneObjectCount: Int,
    val activeObjectCount: Int,
    val meshRendererCount: Int,
    val materialCount: Int,
    val cameraCount: Int,
    val lightCount: Int,
    val errorsThisFrame: List<RenderGlError>,
    val cumulativeErrors: List<RenderGlError>,
    val framesWithErrors: Long,
    val totalGlErrors: Long
)

object RenderDiagnosticsRuntime {
    @Volatile
    var latestSnapshot: RenderDiagnosticsSnapshot? = null
        private set
    private val totals = linkedMapOf<Int, Long>()
    private var framesWithErrors = 0L
    private var totalErrors = 0L

    @Synchronized
    fun capture(
        frameNumber: Long, frameTimeMillis: Float, fps: Float, width: Int, height: Int,
        depthTest: Boolean, lighting: Boolean, fog: Boolean, blending: Boolean,
        culling: Boolean, texturing: Boolean, scene: GameObjectSceneDocument,
        errors: List<Int>
    ) {
        val names = mapOf(
            GL_INVALID_ENUM to "GL_INVALID_ENUM",
            GL_INVALID_VALUE to "GL_INVALID_VALUE",
            GL_INVALID_OPERATION to "GL_INVALID_OPERATION",
            GL_STACK_OVERFLOW to "GL_STACK_OVERFLOW",
            GL_STACK_UNDERFLOW to "GL_STACK_UNDERFLOW",
            GL_OUT_OF_MEMORY to "GL_OUT_OF_MEMORY",
            0x0506 to "GL_INVALID_FRAMEBUFFER_OPERATION"
        )
        val frameCounts = errors.groupingBy { it }.eachCount()
        frameCounts.forEach { (code, count) -> totals[code] = (totals[code] ?: 0L) + count }
        if (errors.isNotEmpty()) framesWithErrors++
        totalErrors += errors.size
        fun errorRows(source: Map<Int, Long>) = source.entries.sortedByDescending { it.value }
            .map { RenderGlError(it.key, names[it.key] ?: "UNKNOWN_GL_ERROR", it.value) }
        latestSnapshot = RenderDiagnosticsSnapshot(
            capturedAt = java.time.Instant.now().toString(),
            frameNumber = frameNumber,
            frameTimeMillis = frameTimeMillis,
            fps = fps,
            viewportWidth = width,
            viewportHeight = height,
            depthTestEnabled = depthTest,
            lightingEnabled = lighting,
            fogEnabled = fog,
            blendingEnabled = blending,
            cullingEnabled = culling,
            texturingEnabled = texturing,
            sceneObjectCount = scene.objects.size,
            activeObjectCount = scene.objects.count { it.active },
            meshRendererCount = scene.objects.count { it.meshRenderer != null },
            materialCount = scene.objects.count { it.material != null },
            cameraCount = scene.objects.count { it.camera != null },
            lightCount = scene.objects.count { it.light != null },
            errorsThisFrame = errorRows(frameCounts.mapValues { it.value.toLong() }),
            cumulativeErrors = errorRows(totals),
            framesWithErrors = framesWithErrors,
            totalGlErrors = totalErrors
        )
    }
}

/** GPU capability snapshot populated from the active OpenGL context. */
data class GpuProfileSnapshot(
    val capturedAt: String,
    val vendor: String,
    val renderer: String,
    val version: String,
    val shadingLanguage: String,
    val maxTextureSize: Int,
    val maxFixedFunctionLights: Int,
    val maxTextureUnits: Int,
    val maxVertexAttributes: Int,
    val maxModelViewStackDepth: Int,
    val maxProjectionStackDepth: Int,
    val extensionCount: Int,
    val hasTimerQuery: Boolean,
    val hasDebugOutput: Boolean,
    val frameIntervalMillis: Float,
    val fps: Float,
    val viewportWidth: Int,
    val viewportHeight: Int,
    val msaaSamples: Int
)

object GpuProfilerRuntime {
    @Volatile
    var latestSnapshot: GpuProfileSnapshot? = null
        private set

    fun publish(snapshot: GpuProfileSnapshot) {
        latestSnapshot = snapshot
    }
}

data class CpuThreadProfile(val id: Long, val name: String, val cpuMillis: Double, val cpuPercentOfOneCore: Double)

data class CpuProfileSnapshot(
    val capturedAt: String,
    val processCpuPercent: Double,
    val systemCpuPercent: Double,
    val processCpuTimeMillis: Long,
    val availableProcessors: Int,
    val threadCount: Int,
    val peakThreadCount: Int,
    val daemonThreadCount: Int,
    val totalStartedThreadCount: Long,
    val threadCpuSupported: Boolean,
    val threadCpuEnabled: Boolean,
    val sampledIntervalMillis: Double,
    val topThreads: List<CpuThreadProfile>
)

object CpuProfilerRuntime {
    @Volatile
    var latestSnapshot: CpuProfileSnapshot? = null
        private set
    private val threadBean = java.lang.management.ManagementFactory.getThreadMXBean()
    private val previousThreadCpu = mutableMapOf<Long, Long>()
    private var previousSampleNanos = 0L
    private var previousProcessCpuNanos = -1L

    @Synchronized
    fun sample() {
        val now = System.nanoTime()
        val intervalNanos = if (previousSampleNanos == 0L) 0L else now - previousSampleNanos
        val ids = threadBean.allThreadIds
        val currentCpu = mutableMapOf<Long, Long>()
        val threadSamples = mutableListOf<CpuThreadProfile>()
        val cpuSupported = runCatching { threadBean.isThreadCpuTimeSupported }.getOrDefault(false)
        var cpuEnabled = runCatching { threadBean.isThreadCpuTimeEnabled }.getOrDefault(false)
        if (cpuSupported) {
            if (!cpuEnabled) {
                runCatching { threadBean.isThreadCpuTimeEnabled = true }
                cpuEnabled = runCatching { threadBean.isThreadCpuTimeEnabled }.getOrDefault(false)
            }
            if (cpuEnabled) {
                val infos = threadBean.getThreadInfo(ids, 0)
                ids.forEachIndexed { index, id ->
                    val cpu = runCatching { threadBean.getThreadCpuTime(id) }.getOrDefault(-1L)
                    if (cpu >= 0L) {
                        currentCpu[id] = cpu
                        val previous = previousThreadCpu[id]
                        if (previous != null && intervalNanos > 0L && cpu >= previous) {
                            val delta = cpu - previous
                            val name = infos.getOrNull(index)?.threadName ?: "Thread-$id"
                            threadSamples.add(CpuThreadProfile(id, name, delta / 1_000_000.0, delta.toDouble() * 100.0 / intervalNanos.toDouble()))
                        }
                    }
                }
            }
        }
        val osBean = java.lang.management.ManagementFactory.getOperatingSystemMXBean()
        val extended = osBean as? com.sun.management.OperatingSystemMXBean
        val processCpuNanos = runCatching { extended?.processCpuTime ?: -1L }.getOrDefault(-1L)
        val processPercent = runCatching { extended?.processCpuLoad ?: -1.0 }.getOrDefault(-1.0)
        val systemPercent = runCatching { extended?.systemCpuLoad ?: -1.0 }.getOrDefault(-1.0)
        val processDeltaPercent = if (previousProcessCpuNanos >= 0L && processCpuNanos >= previousProcessCpuNanos && intervalNanos > 0L) {
            (processCpuNanos - previousProcessCpuNanos).toDouble() * 100.0 / intervalNanos.toDouble()
        } else -1.0
        latestSnapshot = CpuProfileSnapshot(
            capturedAt = java.time.Instant.now().toString(),
            processCpuPercent = if (processPercent >= 0.0) processPercent * 100.0 else processDeltaPercent,
            systemCpuPercent = if (systemPercent >= 0.0) systemPercent * 100.0 else -1.0,
            processCpuTimeMillis = if (processCpuNanos >= 0L) processCpuNanos / 1_000_000L else -1L,
            availableProcessors = Runtime.getRuntime().availableProcessors(),
            threadCount = threadBean.threadCount,
            peakThreadCount = threadBean.peakThreadCount,
            daemonThreadCount = threadBean.daemonThreadCount,
            totalStartedThreadCount = threadBean.totalStartedThreadCount,
            threadCpuSupported = cpuSupported,
            threadCpuEnabled = cpuEnabled,
            sampledIntervalMillis = intervalNanos / 1_000_000.0,
            topThreads = threadSamples.sortedByDescending { it.cpuMillis }.take(8)
        )
        previousThreadCpu.clear()
        previousThreadCpu.putAll(currentCpu)
        previousSampleNanos = now
        previousProcessCpuNanos = processCpuNanos
    }
}

/** Real desktop renderer options applied to the AWT OpenGL preview. */
data class DesktopGraphicsSettings(
    val frameLimit: Int = 60,
    val softwareVsync: Boolean = true,
    val msaaSamples: Int = 4
) {
    init {
        require(frameLimit in 1..1000)
        require(msaaSamples in setOf(0, 2, 4, 8))
    }
}

object GraphicsSettingsRuntime {
    @Volatile
    var current: DesktopGraphicsSettings = DesktopGraphicsSettings()
        private set

    fun apply(settings: DesktopGraphicsSettings) {
        current = settings
    }
}

data class DesktopQualitySettings(val preset: String = "high") {
    init { require(preset in setOf("low", "medium", "high", "ultra")) }
}

object QualitySettingsRuntime {
    @Volatile
    var current: DesktopQualitySettings = DesktopQualitySettings()
        private set

    fun apply(settings: DesktopQualitySettings) { current = settings }
}

private fun frameIntervalMillis(settings: DesktopGraphicsSettings): Int {
    val effectiveLimit = if (settings.softwareVsync) minOf(settings.frameLimit, 60) else settings.frameLimit
    return kotlin.math.ceil(1000.0 / effectiveLimit.coerceAtLeast(1)).toInt().coerceAtLeast(1)
}

data class DesktopAudioSettings(val enabled: Boolean = true, val masterVolume: Float = 1f) {
    init { require(masterVolume.isFinite() && masterVolume in 0f..1f) }
}

/** Shared audio bus consumed by every desktop scene preview. */
object AudioSettingsRuntime {
    @Volatile var current: DesktopAudioSettings = DesktopAudioSettings()
        private set
    fun apply(settings: DesktopAudioSettings) { current = settings }
}

/** Camera controls shared by desktop editor preview canvases. */
data class DesktopCameraSettings(
    val orbitSensitivity: Float = 0.45f,
    val zoomSensitivity: Float = 1.12f,
    val invertY: Boolean = false,
    val startDistance: Float = 12f
) {
    init {
        require(orbitSensitivity.isFinite() && orbitSensitivity in 0.05f..3f)
        require(zoomSensitivity.isFinite() && zoomSensitivity in 1.01f..2f)
        require(startDistance.isFinite() && startDistance in 1.5f..500f)
    }
}

object CameraSettingsRuntime {
    @Volatile var current: DesktopCameraSettings = DesktopCameraSettings()
        private set
    fun apply(settings: DesktopCameraSettings) { current = settings }
}

/** Desktop preview driven by the same Engine3D simulation used by the Android renderer. */
@Composable
fun EmbeddedPreview(spec: GameSpec?, gameObjectScene: GameObjectSceneDocument, characterCommand: Triple<String, String, Long>?, audioCommand: Triple<String, String, Long>?, viewportCommand: Triple<String, String?, Long>?, runCommand: Triple<String, String?, Long>?, onRuntimeMetrics: (RuntimeMetrics) -> Unit = {}, showDebugOverlay: Boolean = false, sceneOnly: Boolean = false, editorCameraControls: Boolean = false, selectedObjectId: String? = null, onSceneChange: (GameObjectSceneDocument) -> Unit = {}, onSelectObject: (String?) -> Unit = {}, touchControls: Set<String> = emptySet(), enableMultiTouchInput: Boolean = false) {
    val graphicsSettings = GraphicsSettingsRuntime.current
    val canvas = remember(sceneOnly, editorCameraControls, graphicsSettings) {
        EmbeddedGameCanvas(sceneOnly, editorCameraControls, graphicsSettings)
    }
    var dynamicTopologyUi by remember(canvas) { androidx.compose.runtime.mutableStateOf(canvas.isDynamicTopologyEnabled()) }
    var sculptSymmetryUi by remember(canvas) { androidx.compose.runtime.mutableStateOf(false) }
    var sculptHardnessUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.15") }
    var sculptFalloffUi by remember(canvas) { androidx.compose.runtime.mutableStateOf(SculptFalloff.SMOOTH) }
    var sculptTargetFacesUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("2000") }
    var brushRadiusUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.42") }
    var brushStrengthUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.28") }
    var brushSettingsError by remember(canvas) { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var garmentKindUi by remember(canvas) { androidx.compose.runtime.mutableStateOf(GarmentKind.TOP) }
    var garmentChestUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.96") }
    var garmentWaistUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.78") }
    var garmentHipUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.98") }
    var garmentLengthUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.62") }
    var garmentWaistShapeUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.0") }
    var garmentFlareUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.0") }
    var garmentFitReportUi by remember(canvas) { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var garmentFitEaseUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.06") }
    var accessoryOffsetXUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.0") }
    var accessoryOffsetYUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.0") }
    var accessoryOffsetZUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.0") }
    var accessoryBoneUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("") }
    var accessoryRotationXUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.0") }
    var accessoryRotationYUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.0") }
    var accessoryRotationZUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.0") }
    var clothEnabledUi by remember(canvas) { androidx.compose.runtime.mutableStateOf(false) }
    var clothWindUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.8") }
    var clothGravityUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("9.81") }
    var clothDampingUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.992") }
    var clothBendUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.22") }
    var clothWrinkleIntensityUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.55") }
    var clothWrinkleFrequencyUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("18") }
    var clothWrinkleStiffnessUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.42") }
    var clothIterationsUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("7") }
    var clothStructuralUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.92") }
    var clothShearUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.78") }
    var clothCollisionUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.008") }
    var clothBodyCollisionUi by remember(canvas) { androidx.compose.runtime.mutableStateOf(true) }
    var clothSelfCollisionUi by remember(canvas) { androidx.compose.runtime.mutableStateOf(false) }
    var clothFloorCollisionUi by remember(canvas) { androidx.compose.runtime.mutableStateOf(true) }
    var hairDensityUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("220") }
    var hairBrushRadiusUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.16") }
    var hairBrushStrengthUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.65") }
    var hairDynamicsEnabledUi by remember(canvas) { androidx.compose.runtime.mutableStateOf(true) }
    var hairWindUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("1.0") }
    var hairColorUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("3B2118") }
    var hairRoughnessUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.42") }
    var hairGravityUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("9.81") }
    var hairClumpUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.035") }
    var hairCollisionUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.0065") }
    var hairDampingUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.985") }
    var hairWetnessUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.0") }
    var hairFrictionUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.32") }
    var hairEntanglementUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.12") }
    var hairSurfaceRadiusUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.004") }
    var subdivisionLevelUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("1") }
    var creaseWeightUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("1.0") }
    var surfaceSmoothnessUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("1.0") }
    var rigSelectedBoneUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("No bone selected") }
    var rigNewBoneNameUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("NewBone") }
    var rigParentIndexUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0") }
    var humanTopologyOffsetUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.003") }
    var humanTopologyInfluencesUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("4") }
    var humanTopologyMaxVerticesUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("100000") }
    var humanTopologyStatusUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("No topology build has been run.") }
    var ikTargetXUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.0") }
    var ikTargetYUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.5") }
    var ikTargetZUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.0") }
    var rigClipNameUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("Idle") }
    var humanMotionAssetUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("walk_forward") }
    var rigClipDurationUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("2.0") }
    var rigTimelineTimeUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.0") }
    var rigTransitionUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.25") }
    var idleClipUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("Idle") }
    var walkClipUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("Walk") }
    var runClipUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("Run") }
    var jumpClipUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("Jump") }
    var motionSpeedUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.0") }
    var controllerMoveXUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.0") }
    var controllerMoveZUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.0") }
    var footIkWeightUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("1.0") }
    var groundedUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("1.0") }
    var ikChainUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("Thigh_L,Shin_L,Foot_L") }
    var ikBindingIndexUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0") }
    var blendLayerNameUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("UpperBody") }
    var blendLayerClipUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("Walk") }
    var blendLayerBonesUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("Spine,Chest,Shoulder_L,UpperArm_L,Forearm_L,Hand_L,Shoulder_R,UpperArm_R,Forearm_R,Hand_R") }
    var blendLayerWeightUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.5") }
    var lipSyncTrackUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("") }
    var lipSyncStatusUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("No speech audio loaded") }
    var facialExpressionIntensityUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("1.0") }
    var facialExpressionTransitionUi by remember(canvas) { androidx.compose.runtime.mutableStateOf("0.25") }
    SideEffect {
        if (spec != null) canvas.update(spec)
        canvas.updateScene(gameObjectScene)
        canvas.updateEditorCallbacks(onSceneChange, onSelectObject, selectedObjectId) { index, name ->
            rigSelectedBoneUi = if (index == null) "No bone selected" else "Bone $index: $name"
        }
        canvas.updateCharacterCommand(characterCommand)
        canvas.updateAudioCommand(audioCommand)
        canvas.updateViewportCommand(viewportCommand)
        canvas.updateRunCommand(runCommand)
        canvas.updateTouchControls(touchControls)
        canvas.updateMetricsListener(onRuntimeMetrics)
        canvas.updateGraphicsSettings(graphicsSettings)
    }
    DisposableEffect(canvas) { onDispose { canvas.stop() } }
    val previewModifier = if (enableMultiTouchInput) Modifier.fillMaxSize().pointerInput(canvas) {
        awaitEachGesture {
            awaitPointerEventScope {
                var tracking = true
                while (tracking) {
                    val event = awaitPointerEvent()
                    event.changes.forEach { change ->
                        val phase = when {
                            change.pressed && !change.previousPressed -> "DOWN"
                            change.pressed -> "MOVE"
                            !change.pressed && change.previousPressed -> "UP"
                            else -> null
                        }
                        if (phase != null) {
                            val width = size.width.coerceAtLeast(1).toFloat()
                            val height = size.height.coerceAtLeast(1).toFloat()
                            canvas.enqueueTouchPointer(GPlatformTouchPointerEvent(
                                change.id.value, phase,
                                (change.position.x / width).coerceIn(0f, 1f),
                                (change.position.y / height).coerceIn(0f, 1f)
                            ))
                        }
                    }
                    tracking = event.changes.any { it.pressed }
                }
            }
        }
    } else Modifier.fillMaxSize()
    Box(previewModifier) {
        key(graphicsSettings) {
            SwingPanel(
                factory = {
                    JPanel(BorderLayout()).apply {
                        background = java.awt.Color(8, 12, 22)
                        add(canvas, BorderLayout.CENTER)
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }
        if (editorCameraControls) {
            Text(
                "RIG: drag yellow end target • Drag purple pole to steer elbow/knee • Green = actual end • Solve 2/3 Targets for multi-limb IK",
                modifier = Modifier.align(Alignment.BottomStart).padding(10.dp),
                color = Color.White,
                style = MaterialTheme.typography.labelSmall
            )
            Column(Modifier.align(Alignment.TopEnd).padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    listOf("OBJECT", "VERTEX", "EDGE", "FACE", "SCULPT", "MOVE", "RIG", "HAIR").forEach { tool ->
                        Button(onClick = { canvas.setEditorTool(tool) }) { Text(tool) }
                    }
                    Button(onClick = { canvas.chooseEnvironmentHdr() }) { Text("Load HDRI") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    listOf(GarmentKind.TOP, GarmentKind.SKIRT, GarmentKind.TROUSERS).forEach { kind ->
                        Button(onClick = { garmentKindUi = kind }) { Text(if (garmentKindUi == kind) "✓ " + kind.name else kind.name) }
                    }
                    androidx.compose.material3.OutlinedTextField(value = garmentChestUi, onValueChange = { garmentChestUi = it }, label = { Text("Chest m") }, singleLine = true, modifier = Modifier.width(88.dp))
                    androidx.compose.material3.OutlinedTextField(value = garmentWaistUi, onValueChange = { garmentWaistUi = it }, label = { Text("Waist m") }, singleLine = true, modifier = Modifier.width(88.dp))
                    androidx.compose.material3.OutlinedTextField(value = garmentHipUi, onValueChange = { garmentHipUi = it }, label = { Text("Hip m") }, singleLine = true, modifier = Modifier.width(82.dp))
                    androidx.compose.material3.OutlinedTextField(value = garmentLengthUi, onValueChange = { garmentLengthUi = it }, label = { Text("Length m") }, singleLine = true, modifier = Modifier.width(88.dp))
                    androidx.compose.material3.OutlinedTextField(value = garmentWaistShapeUi, onValueChange = { garmentWaistShapeUi = it }, label = { Text("Waist shape") }, singleLine = true, modifier = Modifier.width(96.dp))
                    androidx.compose.material3.OutlinedTextField(value = garmentFlareUi, onValueChange = { garmentFlareUi = it }, label = { Text("Hem flare") }, singleLine = true, modifier = Modifier.width(88.dp))
                    Button(onClick = {
                        runCatching {
                            canvas.createGarment(
                                GarmentPattern(
                                    kind = garmentKindUi,
                                    chest = garmentChestUi.toFloatOrNull() ?: error("Chest measurement must be a number."),
                                    waist = garmentWaistUi.toFloatOrNull() ?: error("Waist measurement must be a number."),
                                    hip = garmentHipUi.toFloatOrNull() ?: error("Hip measurement must be a number."),
                                    length = garmentLengthUi.toFloatOrNull() ?: error("Garment length must be a number.")
                                ),
                                GarmentShape(
                                    waistTaper = garmentWaistShapeUi.toFloatOrNull() ?: error("Waist shaping must be a number."),
                                    hemFlare = garmentFlareUi.toFloatOrNull() ?: error("Hem flare must be a number.")
                                )
                            )
                            brushSettingsError = null
                        }.onFailure { brushSettingsError = it.message }
                    }) { Text("Create Garment") }
                    Button(onClick = {
                        runCatching {
                            canvas.reshapeSelectedGarment(
                                GarmentShape(
                                    waistTaper = garmentWaistShapeUi.toFloatOrNull() ?: error("Waist shaping must be a number."),
                                    hemFlare = garmentFlareUi.toFloatOrNull() ?: error("Hem flare must be a number.")
                                )
                            )
                            brushSettingsError = null
                        }.onFailure { brushSettingsError = it.message }
                    }) { Text("Apply Shape To Selected") }
                }
                Text("Character Accessories · editable mesh + live bone attachment")
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    listOf(
                        AccessoryKind.HAT to "Hat",
                        AccessoryKind.GLASSES to "Glasses",
                        AccessoryKind.EARRINGS to "Earrings",
                        AccessoryKind.NECKLACE to "Necklace"
                    ).forEach { (kind, label) ->
                        Button(onClick = {
                            runCatching {
                                val accessory = canvas.createAccessoryForSelectedCharacter(kind, accessoryBoneUi.ifBlank { AccessoryModeling.defaultBone(kind) })
                                accessory.accessory?.offset?.let {
                                    accessoryOffsetXUi = it.x.toString()
                                    accessoryOffsetYUi = it.y.toString()
                                    accessoryOffsetZUi = it.z.toString()
                                }
                                accessory.accessory?.rotationDegrees?.let {
                                    accessoryRotationXUi = it.x.toString()
                                    accessoryRotationYUi = it.y.toString()
                                    accessoryRotationZUi = it.z.toString()
                                }
                                brushSettingsError = null
                            }.onFailure { brushSettingsError = it.message }
                        }) { Text(label) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    listOf(
                        AccessoryKind.WATCH to "Watch",
                        AccessoryKind.BELT to "Belt",
                        AccessoryKind.BACKPACK to "Backpack"
                    ).forEach { (kind, label) ->
                        Button(onClick = {
                            runCatching {
                                val accessory = canvas.createAccessoryForSelectedCharacter(kind, accessoryBoneUi.ifBlank { AccessoryModeling.defaultBone(kind) })
                                accessory.accessory?.offset?.let {
                                    accessoryOffsetXUi = it.x.toString()
                                    accessoryOffsetYUi = it.y.toString()
                                    accessoryOffsetZUi = it.z.toString()
                                }
                                accessory.accessory?.rotationDegrees?.let {
                                    accessoryRotationXUi = it.x.toString()
                                    accessoryRotationYUi = it.y.toString()
                                    accessoryRotationZUi = it.z.toString()
                                }
                                brushSettingsError = null
                            }.onFailure { brushSettingsError = it.message }
                        }) { Text(label) }
                    }
                    Button(onClick = {
                        runCatching { canvas.detachSelectedAccessory(); brushSettingsError = null }
                            .onFailure { brushSettingsError = it.message }
                    }) { Text("Detach") }
                    Button(onClick = {
                        runCatching {
                            canvas.reattachSelectedAccessory(accessoryBoneUi.takeIf { it.isNotBlank() })
                            brushSettingsError = null
                        }.onFailure { brushSettingsError = it.message }
                    }) { Text("Reattach") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    androidx.compose.material3.OutlinedTextField(value = accessoryRotationXUi, onValueChange = { accessoryRotationXUi = it }, label = { Text("Rotate X") }, singleLine = true, modifier = Modifier.width(84.dp))
                    androidx.compose.material3.OutlinedTextField(value = accessoryRotationYUi, onValueChange = { accessoryRotationYUi = it }, label = { Text("Rotate Y") }, singleLine = true, modifier = Modifier.width(84.dp))
                    androidx.compose.material3.OutlinedTextField(value = accessoryRotationZUi, onValueChange = { accessoryRotationZUi = it }, label = { Text("Rotate Z") }, singleLine = true, modifier = Modifier.width(84.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    androidx.compose.material3.OutlinedTextField(value = accessoryOffsetXUi, onValueChange = { accessoryOffsetXUi = it }, label = { Text("Offset X") }, singleLine = true, modifier = Modifier.width(76.dp))
                    androidx.compose.material3.OutlinedTextField(value = accessoryOffsetYUi, onValueChange = { accessoryOffsetYUi = it }, label = { Text("Offset Y") }, singleLine = true, modifier = Modifier.width(76.dp))
                    androidx.compose.material3.OutlinedTextField(value = accessoryOffsetZUi, onValueChange = { accessoryOffsetZUi = it }, label = { Text("Offset Z") }, singleLine = true, modifier = Modifier.width(76.dp))
                    androidx.compose.material3.OutlinedTextField(value = accessoryBoneUi, onValueChange = { accessoryBoneUi = it }, label = { Text("Bone") }, singleLine = true, modifier = Modifier.width(100.dp))
                    Button(onClick = {
                        runCatching {
                            canvas.setSelectedAccessoryOffset(
                                accessoryOffsetXUi.toFloatOrNull() ?: error("Accessory X offset must be numeric."),
                                accessoryOffsetYUi.toFloatOrNull() ?: error("Accessory Y offset must be numeric."),
                                accessoryOffsetZUi.toFloatOrNull() ?: error("Accessory Z offset must be numeric."),
                                accessoryRotationXUi.toFloatOrNull() ?: error("Accessory X rotation must be numeric."),
                                accessoryRotationYUi.toFloatOrNull() ?: error("Accessory Y rotation must be numeric."),
                                accessoryRotationZUi.toFloatOrNull() ?: error("Accessory Z rotation must be numeric."),
                                accessoryBoneUi
                            )
                            brushSettingsError = null
                        }.onFailure { brushSettingsError = it.message }
                    }) { Text("Apply Offset") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    androidx.compose.material3.OutlinedTextField(
                        value = garmentFitEaseUi,
                        onValueChange = { garmentFitEaseUi = it },
                        label = { Text("Fit ease m") },
                        singleLine = true,
                        modifier = Modifier.width(100.dp)
                    )
                    Button(onClick = {
                        runCatching {
                            val report = canvas.fitSelectedGarmentToCharacter(
                                GarmentFitSettings(
                                    circumferenceEase = garmentFitEaseUi.toFloatOrNull()
                                        ?: error("Fit ease must be a number.")
                                )
                            )
                            garmentChestUi = "%.3f".format(report.fittedPattern.chest)
                            garmentWaistUi = "%.3f".format(report.fittedPattern.waist)
                            garmentHipUi = "%.3f".format(report.fittedPattern.hip)
                            garmentLengthUi = "%.3f".format(report.fittedPattern.length)
                            garmentFitReportUi = "Measured body (m) — height %.3f · chest %.3f · waist %.3f · hip %.3f · shoulder %.3f | Ease — %.3f / %.3f / %.3f".format(
                                report.measurements.bodyHeight,
                                report.measurements.chestCircumference,
                                report.measurements.waistCircumference,
                                report.measurements.hipCircumference,
                                report.measurements.shoulderWidth,
                                report.chestEase, report.waistEase, report.hipEase
                            )
                            brushSettingsError = null
                        }.onFailure { brushSettingsError = it.message }
                    }) { Text("Measure & Fit To Character") }
                }
                garmentFitReportUi?.let { Text(it) }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Button(onClick = {
                        runCatching { canvas.bindSelectedGarmentToCharacter(); brushSettingsError = null }
                            .onFailure { brushSettingsError = it.message }
                    }) { Text("Bind Skin To Character") }
                    Button(onClick = {
                        runCatching { canvas.rebindSelectedGarmentToCharacter(); brushSettingsError = null }
                            .onFailure { brushSettingsError = it.message }
                    }) { Text("Rebind Skin") }
                    Button(onClick = {
                        runCatching { canvas.unbindSelectedGarmentFromCharacter(); brushSettingsError = null }
                            .onFailure { brushSettingsError = it.message }
                    }) { Text("Unbind Skin") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Button(onClick = {
                        runCatching {
                            val next = !clothEnabledUi
                            canvas.setClothSimulation(next, ClothSimulationSettings(
                                wind = Float3(clothWindUi.toFloatOrNull() ?: error("Cloth wind must be numeric."), 0f, 0.25f),
                                gravity = Float3(0f, -(clothGravityUi.toFloatOrNull() ?: error("Gravity must be numeric.")), 0f),
                                damping = clothDampingUi.toFloatOrNull() ?: error("Damping must be numeric."),
                                structuralStiffness = clothStructuralUi.toFloatOrNull() ?: error("Structural stiffness must be numeric."),
                                shearStiffness = clothShearUi.toFloatOrNull() ?: error("Shear stiffness must be numeric."),
                                bendStiffness = clothBendUi.toFloatOrNull() ?: error("Bend stiffness must be numeric."),
                                wrinkleIntensity = clothWrinkleIntensityUi.toFloatOrNull() ?: error("Wrinkle intensity must be numeric."),
                                wrinkleFrequency = clothWrinkleFrequencyUi.toFloatOrNull() ?: error("Wrinkle frequency must be numeric."),
                                wrinkleStiffness = clothWrinkleStiffnessUi.toFloatOrNull() ?: error("Wrinkle stiffness must be numeric."),
                                collisionRadius = clothCollisionUi.toFloatOrNull() ?: error("Collision radius must be numeric."),
                                bodyCollision = clothBodyCollisionUi,
                                selfCollision = clothSelfCollisionUi,
                                floorCollision = clothFloorCollisionUi,
                                iterations = clothIterationsUi.toIntOrNull() ?: error("Iterations must be an integer.")
                            ))
                            clothEnabledUi = next
                            brushSettingsError = null
                        }.onFailure { brushSettingsError = it.message }
                    }) { Text(if (clothEnabledUi) "Stop Cloth" else "Start Cloth") }
                    androidx.compose.material3.OutlinedTextField(value = clothWindUi, onValueChange = { clothWindUi = it }, label = { Text("Wind") }, singleLine = true, modifier = Modifier.width(78.dp))
                    androidx.compose.material3.OutlinedTextField(value = clothGravityUi, onValueChange = { clothGravityUi = it }, label = { Text("Gravity") }, singleLine = true, modifier = Modifier.width(82.dp))
                    androidx.compose.material3.OutlinedTextField(value = clothDampingUi, onValueChange = { clothDampingUi = it }, label = { Text("Damping") }, singleLine = true, modifier = Modifier.width(82.dp))
                    androidx.compose.material3.OutlinedTextField(value = clothBendUi, onValueChange = { clothBendUi = it }, label = { Text("Bend") }, singleLine = true, modifier = Modifier.width(72.dp))
                    androidx.compose.material3.OutlinedTextField(value = clothIterationsUi, onValueChange = { clothIterationsUi = it }, label = { Text("Solver steps") }, singleLine = true, modifier = Modifier.width(92.dp))
                    Button(onClick = {
                        runCatching {
                            canvas.setClothSimulation(clothEnabledUi, ClothSimulationSettings(
                                wind = Float3(clothWindUi.toFloatOrNull() ?: error("Cloth wind must be numeric."), 0f, 0.25f),
                                gravity = Float3(0f, -(clothGravityUi.toFloatOrNull() ?: error("Gravity must be numeric.")), 0f),
                                damping = clothDampingUi.toFloatOrNull() ?: error("Damping must be numeric."),
                                structuralStiffness = clothStructuralUi.toFloatOrNull() ?: error("Structural stiffness must be numeric."),
                                shearStiffness = clothShearUi.toFloatOrNull() ?: error("Shear stiffness must be numeric."),
                                bendStiffness = clothBendUi.toFloatOrNull() ?: error("Bend stiffness must be numeric."),
                                collisionRadius = clothCollisionUi.toFloatOrNull() ?: error("Collision radius must be numeric."),
                                bodyCollision = clothBodyCollisionUi,
                                selfCollision = clothSelfCollisionUi,
                                floorCollision = clothFloorCollisionUi,
                                iterations = clothIterationsUi.toIntOrNull() ?: error("Iterations must be an integer.")
                            ))
                            brushSettingsError = null
                        }.onFailure { brushSettingsError = it.message }
                    }) { Text("Apply Physics") }
                    Button(onClick = {
                        runCatching { canvas.resetClothSimulation(); brushSettingsError = null }
                            .onFailure { brushSettingsError = it.message }
                    }) { Text("Reset Cloth") }
                    Text("Fixed-step PBD · compression-driven dynamic folds · character triangle collision", color = Color(0xFF9AA9C2), style = MaterialTheme.typography.labelSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        androidx.compose.material3.OutlinedTextField(value = clothWrinkleIntensityUi, onValueChange = { clothWrinkleIntensityUi = it }, label = { Text("Wrinkle amount 0–1") }, singleLine = true, modifier = Modifier.width(130.dp))
                        androidx.compose.material3.OutlinedTextField(value = clothWrinkleFrequencyUi, onValueChange = { clothWrinkleFrequencyUi = it }, label = { Text("Fold frequency 2–80") }, singleLine = true, modifier = Modifier.width(130.dp))
                        androidx.compose.material3.OutlinedTextField(value = clothWrinkleStiffnessUi, onValueChange = { clothWrinkleStiffnessUi = it }, label = { Text("Fold response 0–1") }, singleLine = true, modifier = Modifier.width(130.dp))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    androidx.compose.material3.Checkbox(checked = clothBodyCollisionUi, onCheckedChange = { clothBodyCollisionUi = it })
                    Text("Character mesh collision (auto)")
                    androidx.compose.material3.Checkbox(checked = clothSelfCollisionUi, onCheckedChange = { clothSelfCollisionUi = it })
                    Text("Self collision")
                    androidx.compose.material3.Checkbox(checked = clothFloorCollisionUi, onCheckedChange = { clothFloorCollisionUi = it })
                    Text("Floor")
                    androidx.compose.material3.OutlinedTextField(value = clothStructuralUi, onValueChange = { clothStructuralUi = it }, label = { Text("Structural") }, singleLine = true, modifier = Modifier.width(92.dp))
                    androidx.compose.material3.OutlinedTextField(value = clothShearUi, onValueChange = { clothShearUi = it }, label = { Text("Shear") }, singleLine = true, modifier = Modifier.width(78.dp))
                    androidx.compose.material3.OutlinedTextField(value = clothCollisionUi, onValueChange = { clothCollisionUi = it }, label = { Text("Collision m") }, singleLine = true, modifier = Modifier.width(92.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    androidx.compose.material3.OutlinedTextField(
                        value = brushRadiusUi,
                        onValueChange = { brushRadiusUi = it },
                        label = { Text("Radius") },
                        singleLine = true,
                        modifier = Modifier.width(92.dp)
                    )
                    androidx.compose.material3.OutlinedTextField(
                        value = brushStrengthUi,
                        onValueChange = { brushStrengthUi = it },
                        label = { Text("Strength") },
                        singleLine = true,
                        modifier = Modifier.width(104.dp)
                    )
                    Button(onClick = {
                        runCatching {
                            canvas.setBrushSettings(
                                brushRadiusUi.toFloatOrNull() ?: error("Invalid brush radius"),
                                brushStrengthUi.toFloatOrNull() ?: error("Invalid brush strength")
                            )
                        }.onSuccess { brushSettingsError = null }
                            .onFailure { brushSettingsError = it.message }
                    }) { Text("Apply Brush") }
                    listOf(
                        "INFLATE" to MeshSculptBrush.INFLATE,
                        "DEFLATE" to MeshSculptBrush.DEFLATE,
                        "SMOOTH" to MeshSculptBrush.SMOOTH,
                        "FLATTEN" to MeshSculptBrush.FLATTEN,
                        "PINCH" to MeshSculptBrush.PINCH,
                        "CLAY" to MeshSculptBrush.CLAY,
                        "CREASE" to MeshSculptBrush.CREASE
                    ).forEach { (label, brush) ->
                        Button(onClick = { canvas.setEditorTool("SCULPT"); canvas.setSculptBrush(brush) }) { Text(label) }
                    }
                    Button(onClick = { canvas.toggleDynamicTopology(); dynamicTopologyUi = canvas.isDynamicTopologyEnabled() }) {
                        Text(if (dynamicTopologyUi) "DYN TOPO ON" else "DYN TOPO OFF")
                    }
                    Text(
                        if (dynamicTopologyUi) "Dynamic topology: local triangles are added; quad control faces are converted for this stroke."
                        else "Topology-preserving sculpt: vertex positions change while quad faces and crease data remain intact.",
                        color = Color(0xFF9AA9C2),
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    listOf(
                        "DRAW" to ProfessionalSculptBrush.DRAW,
                        "DRAW SHARP" to ProfessionalSculptBrush.DRAW_SHARP,
                        "CLAY STRIPS" to ProfessionalSculptBrush.CLAY_STRIPS,
                        "BLOB" to ProfessionalSculptBrush.BLOB,
                        "LAYER" to ProfessionalSculptBrush.LAYER,
                        "SCRAPE" to ProfessionalSculptBrush.SCRAPE,
                        "GRAB" to ProfessionalSculptBrush.GRAB,
                        "ELASTIC" to ProfessionalSculptBrush.ELASTIC_DEFORM,
                        "SNAKE HOOK" to ProfessionalSculptBrush.SNAKE_HOOK,
                        "MUSCLE" to ProfessionalSculptBrush.MUSCLE_DEFINITION,
                        "RELAX" to ProfessionalSculptBrush.MUSCLE_RELAX,
                        "FACIAL" to ProfessionalSculptBrush.FACIAL_VOLUME
                    ).forEach { (label, brush) ->
                        Button(onClick = { canvas.setEditorTool("SCULPT"); canvas.setProfessionalBrush(brush) }) { Text(label) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.material3.Checkbox(checked = sculptSymmetryUi, onCheckedChange = {
                        sculptSymmetryUi = it
                        canvas.setProfessionalSculptOptions(sculptHardnessUi.toFloatOrNull() ?: 0.15f, sculptFalloffUi, it)
                    })
                    Text("X Symmetry")
                    androidx.compose.material3.OutlinedTextField(
                        value = sculptHardnessUi, onValueChange = { sculptHardnessUi = it },
                        label = { Text("Hardness 0–1") }, singleLine = true, modifier = Modifier.width(112.dp)
                    )
                    listOf(SculptFalloff.LINEAR, SculptFalloff.SMOOTH, SculptFalloff.SPHERICAL, SculptFalloff.SHARP).forEach { profile ->
                        Button(onClick = {
                            sculptFalloffUi = profile
                            canvas.setProfessionalSculptOptions(sculptHardnessUi.toFloatOrNull() ?: 0.15f, profile, sculptSymmetryUi)
                        }) { Text(profile.name) }
                    }
                    Button(onClick = {
                        runCatching {
                            canvas.setProfessionalSculptOptions(
                                sculptHardnessUi.toFloatOrNull() ?: error("Hardness must be numeric."),
                                sculptFalloffUi, sculptSymmetryUi
                            )
                        }.onFailure { brushSettingsError = it.message }
                    }) { Text("Apply Falloff") }
                    Button(onClick = { canvas.setEditorTool("SCULPT_MASK") }) { Text("Paint Mask") }
                    Button(onClick = { canvas.invertSculptMask() }) { Text("Invert Mask") }
                    Button(onClick = { canvas.clearSculptMask() }) { Text("Clear Mask") }
                    androidx.compose.material3.OutlinedTextField(
                        value = sculptTargetFacesUi, onValueChange = { sculptTargetFacesUi = it },
                        label = { Text("Target triangles") }, singleLine = true, modifier = Modifier.width(130.dp)
                    )
                    Button(onClick = {
                        runCatching {
                            canvas.setDecimationTargetFaces(sculptTargetFacesUi.toIntOrNull() ?: error("Target triangles must be an integer."))
                            canvas.runTopologyOperation("DECIMATE")
                        }.onFailure { brushSettingsError = it.message }
                    }) { Text("Decimate Mesh") }
                }
                Text(canvas.sculptTopologySummary(), color = Color(0xFF9AA9C2), style = MaterialTheme.typography.labelSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    androidx.compose.material3.OutlinedTextField(
                        value = hairDensityUi,
                        onValueChange = { hairDensityUi = it },
                        label = { Text("Hair density") },
                        singleLine = true,
                        modifier = Modifier.width(112.dp)
                    )
                    Button(onClick = {
                        runCatching { canvas.setHairDensity(hairDensityUi.toIntOrNull() ?: error("Density must be an integer from 24 to 1800.")) }
                            .onSuccess { brushSettingsError = null }
                            .onFailure { brushSettingsError = it.message }
                    }) { Text("Apply Density") }
                    androidx.compose.material3.OutlinedTextField(
                        value = hairBrushRadiusUi,
                        onValueChange = { hairBrushRadiusUi = it },
                        label = { Text("Hair radius") },
                        singleLine = true,
                        modifier = Modifier.width(100.dp)
                    )
                    androidx.compose.material3.OutlinedTextField(
                        value = hairBrushStrengthUi,
                        onValueChange = { hairBrushStrengthUi = it },
                        label = { Text("Hair strength") },
                        singleLine = true,
                        modifier = Modifier.width(110.dp)
                    )
                    Button(onClick = {
                        runCatching {
                            canvas.setHairBrush(
                                HairGroomBrush.COMB,
                                hairBrushRadiusUi.toFloatOrNull() ?: error("Invalid hair brush radius."),
                                hairBrushStrengthUi.toFloatOrNull() ?: error("Invalid hair brush strength.")
                            )
                            canvas.setEditorTool("HAIR")
                        }.onSuccess { brushSettingsError = null }.onFailure { brushSettingsError = it.message }
                    }) { Text("Comb") }
                    listOf(
                        "Lift" to HairGroomBrush.LIFT,
                        "Flatten" to HairGroomBrush.FLATTEN,
                        "Curl" to HairGroomBrush.CURL,
                        "Lengthen" to HairGroomBrush.LENGTHEN,
                        "Shorten" to HairGroomBrush.SHORTEN
                    ).forEach { (label,brush) ->
                        Button(onClick = {
                            runCatching {
                                canvas.setHairBrush(
                                    brush,
                                    hairBrushRadiusUi.toFloatOrNull() ?: error("Invalid hair brush radius."),
                                    hairBrushStrengthUi.toFloatOrNull() ?: error("Invalid hair brush strength.")
                                )
                                canvas.setEditorTool("HAIR")
                            }.onFailure { brushSettingsError = it.message }
                        }) { Text(label) }
                    }
                    Text("Select a guide point, then drag to groom its surrounding strands.", color = Color(0xFF9AA9C2), style = MaterialTheme.typography.labelSmall)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Button(onClick = {
                        val next = !hairDynamicsEnabledUi
                        runCatching { canvas.setHairDynamics(next,hairWindUi.toFloatOrNull() ?: error("Wind must be between 0 and 8.")) }
                            .onSuccess { hairDynamicsEnabledUi = next; brushSettingsError = null }
                            .onFailure { brushSettingsError = it.message }
                    }) { Text(if (hairDynamicsEnabledUi) "Hair Physics ON" else "Hair Physics OFF") }
                    androidx.compose.material3.OutlinedTextField(
                        value = hairWindUi,
                        onValueChange = { hairWindUi = it },
                        label = { Text("Wind strength 0-8") },
                        singleLine = true,
                        modifier = Modifier.width(145.dp)
                    )
                    Button(onClick = {
                        runCatching { canvas.setHairDynamics(hairDynamicsEnabledUi,hairWindUi.toFloatOrNull() ?: error("Wind must be between 0 and 8.")) }
                            .onFailure { brushSettingsError = it.message }
                    }) { Text("Apply Wind") }
                    Text("Verlet · gravity · wind · clumping · strand collision · scalp collision", color = Color(0xFF9AA9C2), style = MaterialTheme.typography.labelSmall)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    androidx.compose.material3.OutlinedTextField(
                        value = hairColorUi,
                        onValueChange = { hairColorUi = it },
                        label = { Text("Hair color HEX") },
                        singleLine = true,
                        modifier = Modifier.width(145.dp)
                    )
                    androidx.compose.material3.OutlinedTextField(
                        value = hairRoughnessUi,
                        onValueChange = { hairRoughnessUi = it },
                        label = { Text("Roughness 0.05-1") },
                        singleLine = true,
                        modifier = Modifier.width(145.dp)
                    )
                    Button(onClick = {
                        runCatching { canvas.setHairAppearance(hairColorUi,hairRoughnessUi.toFloatOrNull() ?: error("Invalid hair roughness.")) }
                            .onFailure { brushSettingsError = it.message }
                    }) { Text("Apply Hair Material") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    androidx.compose.material3.OutlinedTextField(value=hairGravityUi,onValueChange={hairGravityUi=it},label={Text("Gravity")},singleLine=true,modifier=Modifier.width(100.dp))
                    androidx.compose.material3.OutlinedTextField(value=hairClumpUi,onValueChange={hairClumpUi=it},label={Text("Clump 0-0.25")},singleLine=true,modifier=Modifier.width(115.dp))
                    androidx.compose.material3.OutlinedTextField(value=hairCollisionUi,onValueChange={hairCollisionUi=it},label={Text("Collision 0.001-0.04")},singleLine=true,modifier=Modifier.width(150.dp))
                    androidx.compose.material3.OutlinedTextField(value=hairDampingUi,onValueChange={hairDampingUi=it},label={Text("Damping 0-1")},singleLine=true,modifier=Modifier.width(110.dp))
                    Button(onClick = {
                        runCatching {
                            canvas.setHairPhysicsQuality(
                                hairGravityUi.toFloatOrNull() ?: error("Invalid gravity."),
                                hairClumpUi.toFloatOrNull() ?: error("Invalid clump strength."),
                                hairCollisionUi.toFloatOrNull() ?: error("Invalid collision distance."),
                                hairDampingUi.toFloatOrNull() ?: error("Invalid air damping.")
                            )
                        }.onFailure { brushSettingsError = it.message }
                    }) { Text("Apply Physics") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    androidx.compose.material3.OutlinedTextField(value=hairWetnessUi,onValueChange={hairWetnessUi=it},label={Text("Wetness 0-1")},singleLine=true,modifier=Modifier.width(105.dp))
                    androidx.compose.material3.OutlinedTextField(value=hairFrictionUi,onValueChange={hairFrictionUi=it},label={Text("Friction 0-1")},singleLine=true,modifier=Modifier.width(105.dp))
                    androidx.compose.material3.OutlinedTextField(value=hairEntanglementUi,onValueChange={hairEntanglementUi=it},label={Text("Entanglement 0-1")},singleLine=true,modifier=Modifier.width(125.dp))
                    androidx.compose.material3.OutlinedTextField(value=hairSurfaceRadiusUi,onValueChange={hairSurfaceRadiusUi=it},label={Text("Surface radius")},singleLine=true,modifier=Modifier.width(115.dp))
                    Button(onClick={runCatching { canvas.setHairAdvancedPhysics(hairWetnessUi.toFloatOrNull()?:error("Invalid wetness."),hairFrictionUi.toFloatOrNull()?:error("Invalid friction."),hairEntanglementUi.toFloatOrNull()?:error("Invalid entanglement."),hairSurfaceRadiusUi.toFloatOrNull()?:error("Invalid surface collision radius.")) }.onFailure { brushSettingsError=it.message }}) { Text("Apply Advanced") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    Button(onClick={runCatching { brushSettingsError=canvas.chooseAndExportSelectedHairGlb() }.onFailure { brushSettingsError=it.message }}) { Text("Export Hair GLB") }
                    Text("Surface collision uses editable character topology or its rendered primitive; LOD switches from strands to ribbon cards by camera distance.",color=Color(0xFF9AA9C2),style=MaterialTheme.typography.labelSmall)
                }
                if (brushSettingsError != null) Text(brushSettingsError!!, color = Color(0xFFFF8A80), style = MaterialTheme.typography.labelSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    androidx.compose.material3.OutlinedTextField(
                        value = subdivisionLevelUi,
                        onValueChange = { subdivisionLevelUi = it },
                        label = { Text("Subdivision Level (1–4)") },
                        singleLine = true,
                        modifier = Modifier.width(150.dp)
                    )
                    androidx.compose.material3.OutlinedTextField(
                        value = surfaceSmoothnessUi,
                        onValueChange = { surfaceSmoothnessUi = it },
                        label = { Text("Smoothness (0–1)") },
                        singleLine = true,
                        modifier = Modifier.width(125.dp)
                    )
                    Button(onClick = {
                        runCatching {
                            canvas.setSubdivisionLevel(subdivisionLevelUi.toIntOrNull() ?: error("Enter a subdivision level from 1 to 4."))
                            canvas.setSubdivisionSmoothness(surfaceSmoothnessUi.toFloatOrNull() ?: error("Enter smoothness from 0 to 1."))
                            canvas.runTopologyOperation("MODIFIER_ADD")
                            brushSettingsError = null
                        }.onFailure { brushSettingsError = it.message }
                    }) { Text("Add / Update Modifier") }
                    Button(onClick = { canvas.runTopologyOperation("MODIFIER_APPLY") }) { Text("Apply") }
                    Button(onClick = { canvas.runTopologyOperation("MODIFIER_REMOVE") }) { Text("Remove") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    androidx.compose.material3.OutlinedTextField(
                        value = creaseWeightUi,
                        onValueChange = { creaseWeightUi = it },
                        label = { Text("Crease Weight (0–10)") },
                        singleLine = true,
                        modifier = Modifier.width(145.dp)
                    )
                    Button(onClick = {
                        runCatching {
                            canvas.setCreaseWeight(creaseWeightUi.toFloatOrNull() ?: error("Enter a crease weight from 0 to 10."))
                            canvas.runTopologyOperation("CREASE_SET")
                        }.onFailure { brushSettingsError = it.message }
                    }) { Text("Set Edge Crease") }
                    Button(onClick = { canvas.runTopologyOperation("CREASE_CLEAR") }) { Text("Clear Crease") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Button(onClick = { canvas.runTopologyOperation("AUTO_RIG") }) { Text("Generate Auto Skeleton") }
                    Button(onClick = { canvas.runTopologyOperation("AUTO_RIG_REMOVE") }) { Text("Remove Skeleton") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Button(onClick = { runCatching { canvas.generateFacialRig(); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Generate Facial Rig") }
                    Button(onClick = { runCatching { canvas.resetFacialPose(); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Reset Facial Pose") }
                    Button(onClick = { runCatching { canvas.removeFacialRig(); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Remove Facial Rig") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    listOf("jaw_open" to "Jaw", "smile_left" to "Smile L", "smile_right" to "Smile R").forEach { (control,label) ->
                        Button(onClick = { runCatching { canvas.adjustFacialControl(control,0.1f); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("$label +") }
                        Button(onClick = { runCatching { canvas.adjustFacialControl(control,-0.1f); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("$label −") }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    listOf("blink_left" to "Blink L", "blink_right" to "Blink R").forEach { (control,label) ->
                        Button(onClick = { runCatching { canvas.adjustFacialControl(control,0.1f); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("$label +") }
                        Button(onClick = { runCatching { canvas.adjustFacialControl(control,-0.1f); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("$label −") }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    listOf("brow_raise_left" to "Brow L", "brow_raise_right" to "Brow R").forEach { (control,label) ->
                        Button(onClick = { runCatching { canvas.adjustFacialControl(control,0.1f); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("$label +") }
                        Button(onClick = { runCatching { canvas.adjustFacialControl(control,-0.1f); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("$label −") }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Button(onClick = { runCatching { canvas.generateFacialBlendShapes(); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Generate Blend Shapes") }
                    Button(onClick = { runCatching { canvas.resetFacialBlendShapes(); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Reset Expressions") }
                    Button(onClick = { runCatching { canvas.removeFacialBlendShapes(); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Remove Blend Shapes") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    listOf("smile" to "Smile", "frown" to "Frown", "jaw_open" to "Jaw", "surprise" to "Surprise").forEach { (id,label) ->
                        Button(onClick = { runCatching { canvas.adjustFacialBlendShape(id,0.1f); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("$label +") }
                        Button(onClick = { runCatching { canvas.adjustFacialBlendShape(id,-0.1f); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("$label −") }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    listOf("blink_left" to "Blink L", "blink_right" to "Blink R", "brow_raise" to "Brow Up", "brow_furrow" to "Furrow").forEach { (id,label) ->
                        Button(onClick = { runCatching { canvas.adjustFacialBlendShape(id,0.1f); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("$label +") }
                        Button(onClick = { runCatching { canvas.adjustFacialBlendShape(id,-0.1f); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("$label −") }
                    }
                }
                Text("EYE GAZE + EYELID COORDINATION — independent left/right gaze with linked upper/lower lid response")
                listOf("LEFT" to "left", "RIGHT" to "right").forEach { (label, side) ->
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("$label EYE", modifier = Modifier.width(72.dp))
                        Button(onClick = { runCatching { canvas.adjustEyeGaze(side, -1f, 0f); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Look L") }
                        Button(onClick = { runCatching { canvas.adjustEyeGaze(side, 1f, 0f); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Look R") }
                        Button(onClick = { runCatching { canvas.adjustEyeGaze(side, 0f, 1f); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Look Up") }
                        Button(onClick = { runCatching { canvas.adjustEyeGaze(side, 0f, -1f); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Look Down") }
                        Button(onClick = { runCatching { canvas.setEyeBlink(side, 1f); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Blink") }
                        Button(onClick = { runCatching { canvas.setEyeBlink(side, 0f); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Open") }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Button(onClick = { runCatching { canvas.resetEyeGaze(); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Reset Eye Direction") }
                }
                Text("HUMAN EXPRESSION LIBRARY — 20 composable expressions with asymmetric facial controls and timed transitions")
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    androidx.compose.material3.OutlinedTextField(
                        value = facialExpressionIntensityUi,
                        onValueChange = { facialExpressionIntensityUi = it },
                        label = { Text("Intensity 0–1") },
                        singleLine = true,
                        modifier = Modifier.width(130.dp)
                    )
                    androidx.compose.material3.OutlinedTextField(
                        value = facialExpressionTransitionUi,
                        onValueChange = { facialExpressionTransitionUi = it },
                        label = { Text("Transition seconds") },
                        singleLine = true,
                        modifier = Modifier.width(160.dp)
                    )
                    Button(onClick = { runCatching { canvas.resetFacialBlendShapes(); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Neutral Face") }
                }
                listOf(
                    listOf("happy" to "Happy", "joy" to "Joy", "sad" to "Sad", "anger" to "Anger", "fear" to "Fear"),
                    listOf("disgust" to "Disgust", "contempt_left" to "Contempt L", "contempt_right" to "Contempt R", "confused" to "Confused", "skeptical" to "Skeptical"),
                    listOf("tired" to "Tired", "excited" to "Excited", "pain" to "Pain", "relief" to "Relief", "shy" to "Shy"),
                    listOf("smirk_left" to "Smirk L", "smirk_right" to "Smirk R", "determined" to "Determined", "curious" to "Curious", "bored" to "Bored")
                ).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        row.forEach { (expressionId, label) ->
                            Button(onClick = {
                                runCatching {
                                    canvas.applyFacialExpression(
                                        expressionId,
                                        facialExpressionIntensityUi.toFloat(),
                                        facialExpressionTransitionUi.toFloat()
                                    )
                                    brushSettingsError = null
                                }.onFailure { brushSettingsError = it.message }
                            }) { Text(label) }
                        }
                    }
                }
                Text("AUDIO LIP SYNC — WAV/AIFF playback clock, RMS jaw motion and time-coded viseme cues")
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Button(onClick = { runCatching { lipSyncStatusUi = canvas.loadLipSyncAudio(); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Load Speech Audio") }
                    Button(onClick = { runCatching { canvas.setLipSyncVisemeTrack(lipSyncTrackUi); canvas.playLipSyncAudio(); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Play + Sync") }
                    Button(onClick = { canvas.pauseLipSyncAudio(); lipSyncStatusUi = "Speech paused" }) { Text("Pause") }
                    Button(onClick = { canvas.stopLipSyncAudio(); lipSyncStatusUi = "Speech stopped" }) { Text("Stop") }
                }
                androidx.compose.material3.OutlinedTextField(
                    value = lipSyncTrackUi,
                    onValueChange = { lipSyncTrackUi = it },
                    label = { Text("Viseme cues: seconds=MBP/ FV/AA/EE/OH/OO/REST") },
                    placeholder = { Text("0.00=MBP,0.12=AA,0.28=EE,0.42=OH") },
                    singleLine = true,
                    modifier = Modifier.width(620.dp)
                )
                Text(lipSyncStatusUi, color = Color(0xFF8BE9FD), style = MaterialTheme.typography.labelSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(rigSelectedBoneUi, color = Color(0xFF8BE9FD))
                    Button(onClick = { canvas.setRigTransformMode("MOVE") }) { Text("Move Gizmo") }
                    Button(onClick = { canvas.setRigTransformMode("ROTATE") }) { Text("Rotate Gizmo") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    listOf("UpperArm_L", "Forearm_L", "Thigh_L", "Shin_L").forEach { joint ->
                        Button(onClick = {
                            runCatching { canvas.selectRigBoneByName(joint); brushSettingsError = null }
                                .onFailure { brushSettingsError = it.message }
                        }) { Text(joint.replace("_L", " L")) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    listOf("UpperArm_R", "Forearm_R", "Thigh_R", "Shin_R").forEach { joint ->
                        Button(onClick = {
                            runCatching { canvas.selectRigBoneByName(joint); brushSettingsError = null }
                                .onFailure { brushSettingsError = it.message }
                        }) { Text(joint.replace("_R", " R")) }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    listOf("X", "Y", "Z").forEach { axis ->
                        Button(onClick = {
                            runCatching { canvas.adjustSelectedRigJoint(axis, -5f); brushSettingsError = null }
                                .onFailure { brushSettingsError = it.message }
                        }) { Text("$axis −5°") }
                        Button(onClick = {
                            runCatching { canvas.adjustSelectedRigJoint(axis, 5f); brushSettingsError = null }
                                .onFailure { brushSettingsError = it.message }
                        }) { Text("$axis +5°") }
                    }
                    Button(onClick = {
                        runCatching { canvas.resetSelectedRigJoint(); brushSettingsError = null }
                            .onFailure { brushSettingsError = it.message }
                    }) { Text("Reset Joint") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    androidx.compose.material3.OutlinedTextField(
                        value = ikTargetXUi, onValueChange = { ikTargetXUi = it },
                        label = { Text("IK Target X") }, singleLine = true, modifier = Modifier.width(105.dp)
                    )
                    androidx.compose.material3.OutlinedTextField(
                        value = ikTargetYUi, onValueChange = { ikTargetYUi = it },
                        label = { Text("IK Target Y") }, singleLine = true, modifier = Modifier.width(105.dp)
                    )
                    androidx.compose.material3.OutlinedTextField(
                        value = ikTargetZUi, onValueChange = { ikTargetZUi = it },
                        label = { Text("IK Target Z") }, singleLine = true, modifier = Modifier.width(105.dp)
                    )
                    Button(onClick = { runCatching { canvas.setIkPoleSide(-1f); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Bend −Z") }
                    Button(onClick = { runCatching { canvas.setIkPoleSide(1f); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Bend +Z") }
                    Button(onClick = { runCatching { canvas.solveRigMultiTarget(2,
                        ikTargetXUi.toFloatOrNull() ?: error("Enter target X."),
                        ikTargetYUi.toFloatOrNull() ?: error("Enter target Y."),
                        ikTargetZUi.toFloatOrNull() ?: error("Enter target Z.")); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Solve 2 Targets") }
                    Button(onClick = { runCatching { canvas.solveRigMultiTarget(3,
                        ikTargetXUi.toFloatOrNull() ?: error("Enter target X."),
                        ikTargetYUi.toFloatOrNull() ?: error("Enter target Y."),
                        ikTargetZUi.toFloatOrNull() ?: error("Enter target Z.")); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Solve 3 Targets") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    listOf(
                        Triple("Left Arm IK", "UpperArm_L", "Forearm_L") to "Hand_L",
                        Triple("Right Arm IK", "UpperArm_R", "Forearm_R") to "Hand_R",
                        Triple("Left Leg IK", "Thigh_L", "Shin_L") to "Foot_L",
                        Triple("Right Leg IK", "Thigh_R", "Shin_R") to "Foot_R"
                    ).forEach { (chain, endName) ->
                        Button(onClick = {
                            runCatching {
                                canvas.solveRigLimbIk(chain.second, chain.third, endName,
                                    ikTargetXUi.toFloatOrNull() ?: error("Enter a valid IK target X."),
                                    ikTargetYUi.toFloatOrNull() ?: error("Enter a valid IK target Y."),
                                    ikTargetZUi.toFloatOrNull() ?: error("Enter a valid IK target Z."))
                                brushSettingsError = null
                            }.onFailure { brushSettingsError = it.message }
                        }) { Text(chain.first) }
                    }
                }
                Text("HUMAN MOTION LIBRARY — install real keyframed skeletal clips on the selected humanoid rig")
                Text(HumanMotionLibrary.catalog().joinToString("  •  ") { it.id + " (" + it.category + ")" })
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    androidx.compose.material3.OutlinedTextField(value = humanMotionAssetUi, onValueChange = { humanMotionAssetUi = it }, label = { Text("Motion asset ID") }, singleLine = true, modifier = Modifier.width(180.dp))
                    Button(onClick = { runCatching {
                        canvas.installHumanLocomotionSet()
                        rigClipNameUi = "Idle Relaxed"
                        brushSettingsError = null
                    }.onFailure { brushSettingsError = it.message } }) { Text("Install Locomotion Set") }
                    Button(onClick = { runCatching {
                        rigClipNameUi = canvas.installHumanMotion(humanMotionAssetUi)
                        brushSettingsError = null
                    }.onFailure { brushSettingsError = it.message } }) { Text("Install Motion") }
                    Button(onClick = { runCatching {
                        rigClipNameUi = canvas.installAndPlayHumanMotion(humanMotionAssetUi, rigTransitionUi.toFloatOrNull() ?: error("Enter blend duration."))
                        brushSettingsError = null
                    }.onFailure { brushSettingsError = it.message } }) { Text("Install + Play") }
                }
                HumanMotionLibrary.find(humanMotionAssetUi)?.let { asset ->
                    Text(asset.name + " • " + asset.description + " • " + asset.durationSeconds + "s • " + if (asset.loop) "Looping" else "One-shot")
                } ?: Text("Unknown motion ID. Select an ID from the catalog above.")
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    androidx.compose.material3.OutlinedTextField(value = rigClipNameUi, onValueChange = { rigClipNameUi = it }, label = { Text("Clip name") }, singleLine = true, modifier = Modifier.width(120.dp))
                    androidx.compose.material3.OutlinedTextField(value = rigClipDurationUi, onValueChange = { rigClipDurationUi = it }, label = { Text("Duration s") }, singleLine = true, modifier = Modifier.width(90.dp))
                    androidx.compose.material3.OutlinedTextField(value = rigTimelineTimeUi, onValueChange = { rigTimelineTimeUi = it }, label = { Text("Key time s") }, singleLine = true, modifier = Modifier.width(90.dp))
                    androidx.compose.material3.OutlinedTextField(value = rigTransitionUi, onValueChange = { rigTransitionUi = it }, label = { Text("Blend s") }, singleLine = true, modifier = Modifier.width(85.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Button(onClick = { runCatching { canvas.createRigAnimationClip(rigClipNameUi, rigClipDurationUi.toFloatOrNull() ?: error("Enter clip duration.")); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("New Clip") }
                    Button(onClick = { runCatching { canvas.recordRigAnimationKeyframe(rigClipNameUi, rigTimelineTimeUi.toFloatOrNull() ?: error("Enter keyframe time.")); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Record All Bones") }
                    Button(onClick = { runCatching { canvas.playRigAnimation(rigClipNameUi, rigTransitionUi.toFloatOrNull() ?: error("Enter blend duration.")); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Play / Blend") }
                    Button(onClick = { runCatching { canvas.seekRigAnimation(rigClipNameUi, rigTimelineTimeUi.toFloatOrNull() ?: error("Enter timeline time.")); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Preview Time") }
                    Button(onClick = { runCatching { canvas.pauseRigAnimation(); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Pause") }
                    Button(onClick = { runCatching { canvas.stopRigAnimation(false); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Stop") }
                }
                Text("CHARACTER CONTROLLER — live input, gravity, collision and grounded state")
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Button(onClick = { runCatching { canvas.enableSelectedCharacterController(); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Enable Character Controller") }
                    androidx.compose.material3.OutlinedTextField(value = controllerMoveXUi, onValueChange = { controllerMoveXUi = it }, label = { Text("Move X -1..1") }, singleLine = true, modifier = Modifier.width(105.dp))
                    androidx.compose.material3.OutlinedTextField(value = controllerMoveZUi, onValueChange = { controllerMoveZUi = it }, label = { Text("Move Z -1..1") }, singleLine = true, modifier = Modifier.width(105.dp))
                    Button(onClick = { runCatching { canvas.setSelectedCharacterMoveInput(controllerMoveXUi.toFloatOrNull() ?: error("Move X required."),controllerMoveZUi.toFloatOrNull() ?: error("Move Z required.")); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Apply Move Input") }
                    Button(onClick = { runCatching { canvas.requestSelectedCharacterJump(); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Jump") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    androidx.compose.material3.OutlinedTextField(value = footIkWeightUi, onValueChange = { footIkWeightUi = it }, label = { Text("Foot IK weight 0..1") }, singleLine = true, modifier = Modifier.width(145.dp))
                    Button(onClick = { runCatching { canvas.configureSelectedFootIk(footIkWeightUi.toFloatOrNull() ?: error("Foot IK weight required.")); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Apply Foot IK") }
                }
                Text("ANIMATION STATE MACHINE — map clips for all four locomotion states")
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    androidx.compose.material3.OutlinedTextField(value = idleClipUi, onValueChange = { idleClipUi = it }, label = { Text("Idle clip") }, singleLine = true, modifier = Modifier.width(100.dp))
                    androidx.compose.material3.OutlinedTextField(value = walkClipUi, onValueChange = { walkClipUi = it }, label = { Text("Walk clip") }, singleLine = true, modifier = Modifier.width(100.dp))
                    androidx.compose.material3.OutlinedTextField(value = runClipUi, onValueChange = { runClipUi = it }, label = { Text("Run clip") }, singleLine = true, modifier = Modifier.width(100.dp))
                    androidx.compose.material3.OutlinedTextField(value = jumpClipUi, onValueChange = { jumpClipUi = it }, label = { Text("Jump clip") }, singleLine = true, modifier = Modifier.width(100.dp))
                    Button(onClick = { runCatching { canvas.createAnimationStateMachine(idleClipUi,walkClipUi,runClipUi,jumpClipUi); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Create State Machine") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    androidx.compose.material3.OutlinedTextField(value = motionSpeedUi, onValueChange = { motionSpeedUi = it }, label = { Text("Speed") }, singleLine = true, modifier = Modifier.width(90.dp))
                    androidx.compose.material3.OutlinedTextField(value = groundedUi, onValueChange = { groundedUi = it }, label = { Text("Grounded 0/1") }, singleLine = true, modifier = Modifier.width(110.dp))
                    Button(onClick = { runCatching { canvas.setAnimationParameter("speed",motionSpeedUi.toFloatOrNull() ?: error("Enter speed.")); canvas.setAnimationParameter("grounded",groundedUi.toFloatOrNull() ?: error("Enter grounded value.")); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Apply Motion") }
                    Button(onClick = { runCatching { canvas.triggerAnimationJump(); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Trigger Jump") }
                }
                Text("ANIMATED IK — target track is sampled on the active clip timeline and solved after bone animation")
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    androidx.compose.material3.OutlinedTextField(value = ikChainUi, onValueChange = { ikChainUi = it }, label = { Text("Bone chain, comma-separated") }, singleLine = true, modifier = Modifier.width(260.dp))
                    androidx.compose.material3.OutlinedTextField(value = ikBindingIndexUi, onValueChange = { ikBindingIndexUi = it }, label = { Text("IK track #") }, singleLine = true, modifier = Modifier.width(75.dp))
                    androidx.compose.material3.OutlinedTextField(value = ikTargetXUi, onValueChange = { ikTargetXUi = it }, label = { Text("Target X") }, singleLine = true, modifier = Modifier.width(75.dp))
                    androidx.compose.material3.OutlinedTextField(value = ikTargetYUi, onValueChange = { ikTargetYUi = it }, label = { Text("Target Y") }, singleLine = true, modifier = Modifier.width(75.dp))
                    androidx.compose.material3.OutlinedTextField(value = ikTargetZUi, onValueChange = { ikTargetZUi = it }, label = { Text("Target Z") }, singleLine = true, modifier = Modifier.width(75.dp))
                }
                Text("MASKED LIMB BLENDING — override only the named bones using a second clip")
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    androidx.compose.material3.OutlinedTextField(value = blendLayerNameUi, onValueChange = { blendLayerNameUi = it }, label = { Text("Layer name") }, singleLine = true, modifier = Modifier.width(105.dp))
                    androidx.compose.material3.OutlinedTextField(value = blendLayerClipUi, onValueChange = { blendLayerClipUi = it }, label = { Text("Layer clip") }, singleLine = true, modifier = Modifier.width(105.dp))
                    androidx.compose.material3.OutlinedTextField(value = blendLayerWeightUi, onValueChange = { blendLayerWeightUi = it }, label = { Text("Weight 0..1") }, singleLine = true, modifier = Modifier.width(95.dp))
                    Button(onClick = { runCatching { canvas.addAnimationBlendLayer(blendLayerNameUi,blendLayerClipUi,blendLayerBonesUi,blendLayerWeightUi.toFloatOrNull() ?: error("Enter layer weight.")); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Add Blend Layer") }
                    Button(onClick = { runCatching { canvas.setAnimationBlendLayerWeight(blendLayerNameUi,blendLayerWeightUi.toFloatOrNull() ?: error("Enter layer weight.")); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Set Layer Weight") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    androidx.compose.material3.OutlinedTextField(value = blendLayerBonesUi, onValueChange = { blendLayerBonesUi = it }, label = { Text("Bone mask (comma-separated)") }, singleLine = true, modifier = Modifier.width(520.dp))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Button(onClick = { runCatching { canvas.createAnimatedIkBinding(ikChainUi,rigTimelineTimeUi.toFloatOrNull() ?: error("Enter key time."),ikTargetXUi.toFloatOrNull() ?: error("Target X required."),ikTargetYUi.toFloatOrNull() ?: error("Target Y required."),ikTargetZUi.toFloatOrNull() ?: error("Target Z required.")); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Create IK Target Track") }
                    Button(onClick = { runCatching { canvas.recordAnimatedIkTarget(ikBindingIndexUi.toIntOrNull() ?: error("Enter IK track index."),rigTimelineTimeUi.toFloatOrNull() ?: error("Enter key time."),ikTargetXUi.toFloatOrNull() ?: error("Target X required."),ikTargetYUi.toFloatOrNull() ?: error("Target Y required."),ikTargetZUi.toFloatOrNull() ?: error("Target Z required.")); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Record IK Target Key") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    androidx.compose.material3.OutlinedTextField(value = rigNewBoneNameUi, onValueChange = { rigNewBoneNameUi = it }, label = { Text("New bone name") }, singleLine = true, modifier = Modifier.width(130.dp))
                    Button(onClick = { runCatching { canvas.addRigBone(rigNewBoneNameUi); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Add Child Bone") }
                    Button(onClick = { runCatching { canvas.removeSelectedRigBone(); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Delete Bone") }
                }
                Text("HUMAN ANIMATION TOPOLOGY — cut anatomical joint loops, rebuild shared quad faces and rebind up to four bone influences per vertex")
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    androidx.compose.material3.OutlinedTextField(value = humanTopologyOffsetUi, onValueChange = { humanTopologyOffsetUi = it }, label = { Text("Joint offset") }, singleLine = true, modifier = Modifier.width(105.dp))
                    androidx.compose.material3.OutlinedTextField(value = humanTopologyInfluencesUi, onValueChange = { humanTopologyInfluencesUi = it }, label = { Text("Bone influences 1–4") }, singleLine = true, modifier = Modifier.width(130.dp))
                    androidx.compose.material3.OutlinedTextField(value = humanTopologyMaxVerticesUi, onValueChange = { humanTopologyMaxVerticesUi = it }, label = { Text("Vertex limit") }, singleLine = true, modifier = Modifier.width(105.dp))
                    Button(onClick = {
                        runCatching {
                            val report = canvas.buildSelectedHumanAnimationTopology(
                                HumanTopologySettings(
                                    jointLoopOffset = humanTopologyOffsetUi.toFloatOrNull() ?: error("Joint offset must be numeric."),
                                    maxInfluences = humanTopologyInfluencesUi.toIntOrNull() ?: error("Bone influences must be an integer."),
                                    maxVertices = humanTopologyMaxVerticesUi.toIntOrNull() ?: error("Vertex limit must be an integer.")
                                )
                            )
                            humanTopologyStatusUi = "Ready • ${report.vertexCount} vertices • ${report.quadFaceCount} quads • ${report.weightedVertexCount} weighted vertices • loops: ${report.anatomicalLoops.joinToString { it.name }}"
                            brushSettingsError = null
                        }.onFailure { brushSettingsError = it.message }
                    }) { Text("Build Human Animation Topology") }
                }
                Text(humanTopologyStatusUi)
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    androidx.compose.material3.OutlinedTextField(value = rigParentIndexUi, onValueChange = { rigParentIndexUi = it }, label = { Text("New parent #") }, singleLine = true, modifier = Modifier.width(105.dp))
                    Button(onClick = { runCatching { canvas.reparentSelectedRigBone(rigParentIndexUi.toIntOrNull() ?: error("Enter a valid parent index.")); brushSettingsError = null }.onFailure { brushSettingsError = it.message } }) { Text("Reparent Selected") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Button(onClick = { canvas.runTopologyOperation("EXTRUDE") }) { Text("Extrude Face") }
                    Button(onClick = { canvas.runTopologyOperation("BEVEL") }) { Text("Bevel Edge") }
                    Button(onClick = { canvas.runTopologyOperation("LOOP_CUT") }) { Text("Loop Cut") }
                    Button(onClick = { canvas.runTopologyOperation("MERGE") }) { Text("Merge Vertices") }
                    Button(onClick = { canvas.runTopologyOperation("EDGE_LOOP") }) { Text("Select Edge Loop") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                    Button(onClick = { canvas.runTopologyOperation("DISSOLVE") }) { Text("Dissolve") }
                    Button(onClick = { canvas.runTopologyOperation("INSET") }) { Text("Inset Face") }
                    Button(onClick = { canvas.runTopologyOperation("BRIDGE") }) { Text("Bridge Loops") }
                    Button(onClick = { canvas.runTopologyOperation("KNIFE") }) { Text("Knife") }
                    Button(onClick = { canvas.runTopologyOperation("REMESH") }) { Text("Remesh") }
                }
            }
        }
        if (!sceneOnly) {
            Column(Modifier.align(Alignment.TopStart).padding(12.dp)) {
                Button(onClick = { canvas.chooseAndLoadModel() }) { Text("Import glTF / GLB") }
                Text(
                    "HIGH QUALITY  •  CINEMATIC CAMERA  •  SHARED ENGINE",
                    color = Color.White,
                    style = MaterialTheme.typography.labelMedium
                )
                if (!editorCameraControls) {
                    Text(
                        "Click preview to focus  •  ← / → Move  •  ↑ Jump  •  ↓ Slide",
                        color = Color.White,
                        style = MaterialTheme.typography.labelSmall
                    )
                }
                if (showDebugOverlay) Text("DEBUG VIEW • Runtime instrumentation active", color = Color(0xFF8BE9FD), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

private data class EditorRay(val origin: Float3, val direction: Float3)
private data class EditorMeshHit(val objectId: String, val triangleIndex: Int, val distance: Float, val worldPoint: Float3, val localPoint: Float3)

private data class FacialExpressionTransition(
    val from: Map<String, Float>,
    val to: Map<String, Float>,
    val startedAtNanos: Long,
    val durationNanos: Long
)

private class EmbeddedGameCanvas(
    private val sceneOnly: Boolean,
    private val editorCameraControls: Boolean,
    initialGraphicsSettings: DesktopGraphicsSettings
) : AWTGLCanvas(createGlData(initialGraphicsSettings.msaaSamples)) {
    private var activeGraphicsSettings = initialGraphicsSettings
    private var editorTarget = Vec3(0f, 0f, 0f)
    private var editorYaw = 0f
    private var editorPitch = 24f
    private var editorDistance = CameraSettingsRuntime.current.startDistance
    private var dragButton = 0
    private var lastMouseX = 0
    private var lastMouseY = 0
    private val editorTool = AtomicReference("OBJECT")
    private val sceneChangeListener = AtomicReference<(GameObjectSceneDocument) -> Unit>({})
    private val objectSelectionListener = AtomicReference<(String?) -> Unit>({})
    private val selectedObjectRef = AtomicReference<String?>(null)
    private var selectedMeshObjectId: String? = null
    private var selectedBoneIndex: Int? = null
    private val boneSelectionListener = AtomicReference<(Int?, String?) -> Unit>({ _, _ -> })
    private val rigTransformMode = AtomicReference("MOVE")
    private val selectedVertexIndices = linkedSetOf<Int>()
    private var selectedEdge: Pair<Int, Int>? = null
    private val selectedEdgeLoop = linkedSetOf<Pair<Int, Int>>()
    private var selectedFaceTriangle: Int? = null
    private var lastEditorCamera: Camera3D? = null
    private var dragStartX = 0
    private var dragStartY = 0
    private var dragStartDepth = 1f
    private var dragStartMesh: EditableMesh? = null
    private var dragStartVertices: Set<Int> = emptySet()
    private var dragObjectId: String? = null
    private var pendingEditorSceneChange = false
    private var editorBrushRadius = 0.42f
    private var editorBrushStrength = 0.28f
    private var professionalSculptSettings = ProfessionalSculptSettings()
    private var professionalBrush = ProfessionalSculptBrush.INFLATE
    private var decimationTargetFaces = 2000
    private var lastSculptPoint: Float3? = null
    private var lastSculptCursor: Triple<Float3, Float3, Float>? = null
    private val sculptMasks = ConcurrentHashMap<String, Map<Int, Float>>()
    private val editorBrush = AtomicReference(MeshSculptBrush.INFLATE)
    private val dynamicTopologyEnabled = java.util.concurrent.atomic.AtomicBoolean(false)
    private var subdivisionLevel = 1
    private var creaseWeight = 1f
    private var subdivisionSmoothness = 1f
    private val subdivisionPreviewCache = ConcurrentHashMap<String, Triple<EditableMesh, SubdivisionModifierComponent, EditableMesh>>()
    private val hairGroomMeshCache = ConcurrentHashMap<String, Pair<Int, GltfPrimitive>>()
    private val hairDynamicsStates = ConcurrentHashMap<String, Pair<Int, HairSimulationState>>()
    @Volatile private var hairDynamicsSettings = HairDynamicsSettings()
    @Volatile private var hairAdvancedSettings = HairAdvancedSettings()
    private val hairAdvancedFrames = ConcurrentHashMap<String, HairAdvancedFrame>()
    private val hairCollisionSurfaceCache = ConcurrentHashMap<String, Pair<Int, List<HairCollisionTriangle>>>()
    private val clothSimulationStates = ConcurrentHashMap<String, Pair<Int, ClothSimulationState>>()
    private val clothSimulationFrames = ConcurrentHashMap<String, ClothSimulationFrame>()
    private val clothBodyColliderCache = ConcurrentHashMap<String, Pair<Int, ClothBodyCollider>>()
    private val hairFallbackCollisionMeshCache = ConcurrentHashMap<String, Pair<GameObjectType, EditableMesh>>()
    private var selectedHairGuideId: String? = null
    private var hairBrush = HairGroomBrush.COMB
    private var hairBrushRadius = 0.16f
    private var hairBrushStrength = 0.65f
    private val facialExpressionTransitions = ConcurrentHashMap<String, FacialExpressionTransition>()
    private var activeIkChain: Triple<String, String, String>? = null
    private var ikTargetLocal: Float3? = null
    private var ikPoleLocal: Float3? = null
    private var ikPoleSide = 1f
    private var draggingIkTarget = false
    private var draggingIkPole = false
    private var activeMultiIkTargets: List<IkChainTarget> = emptyList()
    private var draggingMultiControl: Pair<Int, Boolean>? = null

    init {
        if (editorCameraControls) {
            addMouseListener(object : MouseAdapter() {
                override fun mousePressed(event: MouseEvent) {
                    dragButton = event.button
                    lastMouseX = event.x
                    lastMouseY = event.y
                    requestFocusInWindow()
                    if (event.button == MouseEvent.BUTTON1 && !event.isAltDown && (!event.isShiftDown || editorTool.get() != "OBJECT")) {
                        handleEditorPress(event)
                    }
                }
                override fun mouseReleased(event: MouseEvent) {
                    if (pendingEditorSceneChange) publishEditorScene()
                    draggingIkTarget = false
                    draggingIkPole = false
                    draggingMultiControl = null
                    dragButton = 0
                    dragStartMesh = null
                    dragObjectId = null
                    lastSculptPoint = null
                }
            })
            addMouseMotionListener(object : MouseAdapter() {
                override fun mouseDragged(event: MouseEvent) {
                    val dx = event.x - lastMouseX
                    val dy = event.y - lastMouseY
                    when {
                        dragButton == MouseEvent.BUTTON1 && !event.isAltDown && !event.isShiftDown -> handleEditorDrag(event)
                        dragButton == MouseEvent.BUTTON1 && event.isAltDown -> {
                            val cameraSettings = CameraSettingsRuntime.current
                            val verticalDirection = if (cameraSettings.invertY) -1f else 1f
                            editorYaw = (editorYaw + dx * cameraSettings.orbitSensitivity) % 360f
                            editorPitch = (editorPitch + dy * cameraSettings.orbitSensitivity * verticalDirection).coerceIn(-80f, 80f)
                            framedCamera = null
                        }
                        dragButton == MouseEvent.BUTTON2 || dragButton == MouseEvent.BUTTON3 ||
                            (dragButton == MouseEvent.BUTTON1 && event.isShiftDown) -> {
                            val scale = editorDistance * 0.0025f
                            val yaw = Math.toRadians(editorYaw.toDouble())
                            editorTarget = Vec3(
                                editorTarget.x - (kotlin.math.cos(yaw) * dx * scale).toFloat(),
                                editorTarget.y + dy * scale,
                                editorTarget.z + (kotlin.math.sin(yaw) * dx * scale).toFloat()
                            )
                            framedCamera = null
                        }
                    }
                    lastMouseX = event.x
                    lastMouseY = event.y
                }
                override fun mouseMoved(event: MouseEvent) {
                    if (editorTool.get() != "SCULPT" && editorTool.get() != "SCULPT_MASK") return
                    val hit = raycast(event.x,event.y)
                    if (hit == null) {
                        lastSculptCursor = null
                        repaint()
                        return
                    }
                    val obj = GameObjectScene(latestGameObjectScene.get()).find(hit.objectId) ?: return
                    val mesh = obj.editableMesh ?: MeshSculpting.createFromPrimitive(sourcePrimitive(obj))
                    val tri = mesh.indices.drop(hit.triangleIndex * 3).take(3)
                    val normals = MeshSculpting.vertexNormals(mesh)
                    val summed = tri.map { normals[it] }.fold(Float3()) { a,b -> add(a,b) }
                    val length = sqrt(summed.x*summed.x+summed.y*summed.y+summed.z*summed.z).coerceAtLeast(0.000001f)
                    val normal = Float3(summed.x/length,summed.y/length,summed.z/length)
                    lastSculptCursor = Triple(hit.localPoint,normal,professionalSculptSettings.radius)
                    selectedMeshObjectId = hit.objectId
                    repaint()
                }
            })
            addMouseWheelListener { event: MouseWheelEvent ->
                editorDistance = (editorDistance * CameraSettingsRuntime.current.zoomSensitivity.pow(event.preciseWheelRotation.toFloat())).coerceIn(1.5f, 500f)
                framedCamera = null
            }
        } else {
            addMouseListener(object : MouseAdapter() {
                override fun mousePressed(event: MouseEvent) {
                    requestFocusInWindow()
                }
            })
            if (!sceneOnly) {
                addKeyListener(object : KeyAdapter() {
                    override fun keyPressed(event: KeyEvent) {
                        if (paused || runtimeStopped || !simulationEnabled) return
                        if (!pressedGameKeys.add(event.keyCode)) return
                        when (event.keyCode) {
                            KeyEvent.VK_LEFT, KeyEvent.VK_A -> engine.moveLeft()
                            KeyEvent.VK_RIGHT, KeyEvent.VK_D -> engine.moveRight()
                            KeyEvent.VK_UP, KeyEvent.VK_W, KeyEvent.VK_SPACE -> engine.jump()
                            KeyEvent.VK_DOWN, KeyEvent.VK_S -> engine.slide()
                            else -> pressedGameKeys.remove(event.keyCode)
                        }
                    }

                    override fun keyReleased(event: KeyEvent) {
                        pressedGameKeys.remove(event.keyCode)
                    }
                })
            }
        }
    }

    fun updateEditorCallbacks(
        onSceneChange: (GameObjectSceneDocument) -> Unit,
        onSelectObject: (String?) -> Unit,
        selectedObjectId: String?,
        onBoneSelection: (Int?, String?) -> Unit = { _, _ -> }
    ) {
        sceneChangeListener.set(onSceneChange)
        objectSelectionListener.set(onSelectObject)
        boneSelectionListener.set(onBoneSelection)
        if (selectedObjectRef.getAndSet(selectedObjectId) != selectedObjectId) {
            selectedMeshObjectId = selectedObjectId
            selectedVertexIndices.clear()
            selectedEdge = null
            selectedEdgeLoop.clear()
            selectedFaceTriangle = null
            activeIkChain = null
            ikTargetLocal = null
            ikPoleLocal = null
            draggingIkTarget = false
            draggingIkPole = false
            activeMultiIkTargets = emptyList()
            draggingMultiControl = null
            selectBone(null)
        }
    }

    fun setEditorTool(tool: String) {
        require(tool in setOf("OBJECT", "VERTEX", "EDGE", "FACE", "SCULPT", "SCULPT_MASK", "MOVE", "RIG", "HAIR"))
        editorTool.set(tool)
        selectedVertexIndices.clear()
        selectedEdge = null
        selectedEdgeLoop.clear()
        selectedFaceTriangle = null
        if (tool != "RIG") selectBone(null)
    }

    fun setRigTransformMode(mode: String) { require(mode in setOf("MOVE", "ROTATE")); rigTransformMode.set(mode) }
    private fun selectBone(index: Int?) {
        selectedBoneIndex = index
        val rig = selectedMeshObjectId?.let { GameObjectScene(latestGameObjectScene.get()).find(it)?.autoRig }
        boneSelectionListener.get().invoke(index, index?.let { rig?.bones?.getOrNull(it)?.name })
    }

    fun setSculptBrush(brush: MeshSculptBrush) {
        editorBrush.set(brush)
        professionalBrush = when (brush) {
            MeshSculptBrush.INFLATE -> ProfessionalSculptBrush.INFLATE
            MeshSculptBrush.DEFLATE -> ProfessionalSculptBrush.DEFLATE
            MeshSculptBrush.SMOOTH -> ProfessionalSculptBrush.SMOOTH
            MeshSculptBrush.FLATTEN -> ProfessionalSculptBrush.FLATTEN
            MeshSculptBrush.PINCH -> ProfessionalSculptBrush.PINCH
            MeshSculptBrush.CLAY -> ProfessionalSculptBrush.CLAY
            MeshSculptBrush.CREASE -> ProfessionalSculptBrush.CREASE
        }
    }
    fun setProfessionalBrush(brush: ProfessionalSculptBrush) { professionalBrush = brush }
    fun setProfessionalSculptOptions(hardness: Float, falloff: SculptFalloff, symmetryX: Boolean) {
        professionalSculptSettings = professionalSculptSettings.copy(hardness = hardness, falloff = falloff, symmetryX = symmetryX)
    }
    fun setDecimationTargetFaces(target: Int) {
        require(target in 2..100_000) { "Decimation target must be between 2 and 100,000 triangles." }
        decimationTargetFaces = target
    }
    fun invertSculptMask() {
        val id = selectedMeshObjectId ?: error("Select a mesh before inverting its sculpt mask.")
        val mesh = GameObjectScene(latestGameObjectScene.get()).find(id)?.editableMesh ?: error("Selected mesh has no editable geometry.")
        sculptMasks[id] = ProfessionalSculpting.invertMask(sculptMasks[id].orEmpty(), mesh.vertices.size)
    }
    fun clearSculptMask() {
        val id = selectedMeshObjectId ?: error("Select a mesh before clearing its sculpt mask.")
        sculptMasks.remove(id)
    }
    fun sculptTopologySummary(): String {
        val id = selectedMeshObjectId ?: selectedObjectRef.get() ?: return "Sculpt diagnostics: no selected mesh."
        val mesh = GameObjectScene(latestGameObjectScene.get()).find(id)?.editableMesh
            ?: return "Sculpt diagnostics: selected object has no editable mesh."
        val report = ProfessionalSculpting.diagnose(mesh)
        return "Topology: V ${report.vertexCount} · E ${report.edgeCount} · F ${report.faceCount} · components ${report.connectedComponents} · boundary ${report.boundaryEdges} · non-manifold ${report.nonManifoldEdges} · degenerate ${report.degenerateTriangles} · isolated ${report.isolatedVertices}"
    }
    fun setBrushSettings(radius: Float, strength: Float) {
        require(radius.isFinite() && radius in 0.01f..10f)
        require(strength.isFinite() && strength in 0f..2f)
        editorBrushRadius = radius
        editorBrushStrength = strength
        professionalSculptSettings = professionalSculptSettings.copy(radius = radius, strength = strength)
    }
    fun toggleDynamicTopology() { dynamicTopologyEnabled.set(!dynamicTopologyEnabled.get()) }
    fun isDynamicTopologyEnabled(): Boolean = dynamicTopologyEnabled.get()
    fun setSubdivisionLevel(level: Int) { require(level in 1..4); subdivisionLevel = level }
    fun setCreaseWeight(weight: Float) { require(weight.isFinite() && weight in 0f..10f); creaseWeight = weight }
    fun setSubdivisionSmoothness(value: Float) { require(value.isFinite() && value in 0f..1f); subdivisionSmoothness = value }
    /** Rebuilds the selected garment from its saved pattern with current fit controls. */
    fun reshapeSelectedGarment(shape: GarmentShape) {
        val id = selectedMeshObjectId ?: error("Select a garment object first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        graph.reshapeGarment(id, shape)
        latestGameObjectScene.set(graph.document())
        subdivisionPreviewCache.remove(id)
        pendingEditorSceneChange = true
        publishEditorScene()
    }

    fun fitSelectedGarmentToCharacter(settings: GarmentFitSettings = GarmentFitSettings()): GarmentFitReport {
        val garmentId = selectedMeshObjectId ?: error("Select a garment first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        val garment = graph.find(garmentId) ?: error("Selected garment no longer exists.")
        val objects = graph.document().objects
        val selectedId = selectedObjectRef.get()
        val character = objects.firstOrNull { it.id == selectedId && it.type == GameObjectType.CHARACTER }
            ?: objects.asSequence().filter { it.active && it.type == GameObjectType.CHARACTER }
                .minByOrNull { candidate ->
                    val dx = candidate.transform.position.x - garment.transform.position.x
                    val dy = candidate.transform.position.y - garment.transform.position.y
                    val dz = candidate.transform.position.z - garment.transform.position.z
                    dx * dx + dy * dy + dz * dz
                } ?: error("No active character exists in the scene.")
        val report = graph.fitGarmentToCharacter(garmentId, character.id, settings)
        latestGameObjectScene.set(graph.document())
        subdivisionPreviewCache.remove(garmentId)
        clothSimulationStates.remove(garmentId)
        clothSimulationFrames.remove(garmentId)
        pendingEditorSceneChange = true
        publishEditorScene()
        return report
    }

    fun bindSelectedGarmentToCharacter() {
        val garmentId = selectedMeshObjectId ?: error("Select a garment first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        val garment = graph.find(garmentId) ?: error("Selected garment no longer exists.")
        val objects = graph.document().objects
        val selectedId = selectedObjectRef.get()
        val character = objects.firstOrNull { it.id == selectedId && it.type == GameObjectType.CHARACTER && it.autoRig != null }
            ?: objects.asSequence().filter { it.active && it.type == GameObjectType.CHARACTER && it.autoRig != null }
                .minByOrNull { candidate ->
                    val dx = candidate.transform.position.x - garment.transform.position.x
                    val dy = candidate.transform.position.y - garment.transform.position.y
                    val dz = candidate.transform.position.z - garment.transform.position.z
                    dx * dx + dy * dy + dz * dz
                } ?: error("No character with a generated skeleton exists. Generate the character rig first.")
        graph.bindGarmentToCharacter(garmentId, character.id)
        latestGameObjectScene.set(graph.document())
        clothSimulationStates.remove(garmentId)
        clothSimulationFrames.remove(garmentId)
        pendingEditorSceneChange = true
        publishEditorScene()
    }

    fun rebindSelectedGarmentToCharacter() {
        val id = selectedMeshObjectId ?: error("Select a garment first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        graph.rebindGarmentToCharacter(id)
        latestGameObjectScene.set(graph.document())
        clothSimulationStates.remove(id)
        clothSimulationFrames.remove(id)
        pendingEditorSceneChange = true
        publishEditorScene()
    }

    fun unbindSelectedGarmentFromCharacter() {
        val id = selectedMeshObjectId ?: error("Select a garment first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        graph.unbindGarmentFromCharacter(id)
        latestGameObjectScene.set(graph.document())
        clothSimulationStates.remove(id)
        clothSimulationFrames.remove(id)
        pendingEditorSceneChange = true
        publishEditorScene()
    }

    fun setClothSimulation(enabled: Boolean, settings: ClothSimulationSettings) {
        val id = selectedMeshObjectId ?: error("Select a generated garment first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        val obj = graph.find(id) ?: error("Selected garment no longer exists.")
        val current = obj.clothSimulation ?: ClothSimulationComponent()
        graph.setClothSimulation(id, current.copy(enabled = enabled, settings = settings))
        latestGameObjectScene.set(graph.document())
        if (!enabled) {
            clothSimulationStates.remove(id)
            clothSimulationFrames.remove(id)
        }
        pendingEditorSceneChange = true
        publishEditorScene()
    }

    fun resetClothSimulation() {
        val id = selectedMeshObjectId ?: error("Select a garment first.")
        clothSimulationStates.remove(id)
        clothSimulationFrames.remove(id)
    }

    /** Creates and selects a dimensioned garment mesh in the active scene. */
    fun createGarment(pattern: GarmentPattern, shape: GarmentShape) {
        val graph = GameObjectScene(latestGameObjectScene.get())
        val garment = graph.createGarment(pattern, shape)
        latestGameObjectScene.set(graph.document())
        selectedObjectRef.set(garment.id)
        selectedMeshObjectId = garment.id
        selectedVertexIndices.clear()
        selectedEdge = null
        selectedEdgeLoop.clear()
        selectedFaceTriangle = null
        objectSelectionListener.get().invoke(garment.id)
        pendingEditorSceneChange = true
        publishEditorScene()
        editorTarget = Vec3(0f, pattern.length * 0.5f, 0f)
        framedCamera = null
    }

    fun createAccessoryForSelectedCharacter(kind: AccessoryKind, boneName: String = AccessoryModeling.defaultBone(kind)): GameObject {
        val graph = GameObjectScene(latestGameObjectScene.get())
        val selected = selectedMeshObjectId?.let { graph.find(it) }
        val characterId = when {
            selected?.type == GameObjectType.CHARACTER -> selected.id
            selected?.accessory?.characterId != null -> selected.accessory!!.characterId!!
            else -> latestGameObjectScene.get().objects.firstOrNull { it.active && it.type == GameObjectType.CHARACTER && it.autoRig != null }?.id
        } ?: error("Select a character with a generated skeleton first.")
        val accessory = graph.createAccessory(characterId, kind, boneName = boneName)
        latestGameObjectScene.set(graph.document())
        selectedObjectRef.set(accessory.id)
        selectedMeshObjectId = accessory.id
        selectedVertexIndices.clear()
        selectedEdge = null
        selectedFaceTriangle = null
        objectSelectionListener.get().invoke(accessory.id)
        pendingEditorSceneChange = true
        publishEditorScene()
        return accessory
    }

    fun setSelectedAccessoryOffset(x: Float, y: Float, z: Float, rotationX: Float, rotationY: Float, rotationZ: Float, boneName: String) {
        val id = selectedMeshObjectId ?: error("Select an accessory first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        val accessory = graph.find(id) ?: error("Selected accessory no longer exists.")
        accessory.accessory ?: error("Selected object is not an accessory.")
        graph.setAccessoryAttachment(id, Float3(x, y, z), Float3(rotationX, rotationY, rotationZ), boneName.takeIf { it.isNotBlank() })
        latestGameObjectScene.set(graph.document())
        pendingEditorSceneChange = true
        publishEditorScene()
    }

    fun detachSelectedAccessory() {
        val id = selectedMeshObjectId ?: error("Select an attached accessory first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        graph.detachAccessory(id)
        latestGameObjectScene.set(graph.document())
        pendingEditorSceneChange = true
        publishEditorScene()
    }

    fun reattachSelectedAccessory(boneName: String? = null) {
        val id = selectedMeshObjectId ?: error("Select an accessory first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        val accessory = graph.find(id) ?: error("Selected accessory no longer exists.")
        val component = accessory.accessory ?: error("Selected object is not an accessory.")
        require(component.characterId == null) { "The selected accessory is already attached. Use Apply Offset to change its bone placement." }
        val character = latestGameObjectScene.get().objects.asSequence()
            .filter { it.active && it.type == GameObjectType.CHARACTER && it.autoRig != null }
            .minByOrNull { candidate ->
                val dx = candidate.transform.position.x - accessory.transform.position.x
                val dy = candidate.transform.position.y - accessory.transform.position.y
                val dz = candidate.transform.position.z - accessory.transform.position.z
                dx * dx + dy * dy + dz * dz
            } ?: error("No active rigged character is available for attachment.")
        graph.attachAccessory(id, character.id, boneName?.takeIf { it.isNotBlank() } ?: component.boneName)
        latestGameObjectScene.set(graph.document())
        pendingEditorSceneChange = true
        publishEditorScene()
    }

    fun addRigBone(name: String) {
        val id = selectedMeshObjectId ?: error("Select a rigged mesh first.")
        val parentIndex = selectedBoneIndex ?: error("Select a parent bone in the viewport first.")
        val rig = GameObjectScene(latestGameObjectScene.get()).find(id)?.autoRig ?: error("Generate an automatic skeleton first.")
        val parent = rig.bones[parentIndex]
        val head = AutoRigging.posedTail(rig, parentIndex)
        val length = sqrt((parent.tail.x-parent.head.x).pow(2)+(parent.tail.y-parent.head.y).pow(2)+(parent.tail.z-parent.head.z).pow(2)).coerceAtLeast(0.08f) * 0.65f
        val tail = Float3(head.x, head.y + length, head.z)
        val graph = GameObjectScene(latestGameObjectScene.get())
        val updated = graph.addBone(id, name, parentIndex, head, tail)
        latestGameObjectScene.set(graph.document())
        selectBone(updated.bones.lastIndex)
        pendingEditorSceneChange = true
        publishEditorScene()
    }

    fun removeSelectedRigBone() {
        val id = selectedMeshObjectId ?: error("Select a rigged mesh first.")
        val index = selectedBoneIndex ?: error("Select a bone in the viewport first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        graph.removeBone(id, index)
        latestGameObjectScene.set(graph.document())
        selectBone(null)
        pendingEditorSceneChange = true
        publishEditorScene()
    }

    fun reparentSelectedRigBone(parentIndex: Int) {
        val id = selectedMeshObjectId ?: error("Select a rigged mesh first.")
        val index = selectedBoneIndex ?: error("Select a bone in the viewport first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        graph.reparentBone(id, index, parentIndex)
        latestGameObjectScene.set(graph.document())
        pendingEditorSceneChange = true
        publishEditorScene()
    }

    fun setBonePose(index: Int, x: Float, y: Float, z: Float) {
        val id = selectedMeshObjectId ?: error("Select the rigged mesh first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        graph.setBoneRotation(id, index, Float3(x, y, z))
        latestGameObjectScene.set(graph.document())
        pendingEditorSceneChange = true
        publishEditorScene()
    }

    fun generateFacialRig() {
        val id = selectedMeshObjectId ?: error("Select a character mesh first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        graph.generateFacialRig(id)
        latestGameObjectScene.set(graph.document())
        subdivisionPreviewCache.remove(id)
        publishEditorScene()
    }

    fun adjustFacialControl(control: String, delta: Float) {
        require(delta.isFinite())
        val id = selectedMeshObjectId ?: error("Select a character mesh first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        val rig = graph.find(id)?.facialRig ?: error("Generate a facial rig first.")
        val current = when(control) {
            "jaw_open" -> rig.jawOpen
            "smile_left" -> rig.smileLeft
            "smile_right" -> rig.smileRight
            "blink_left" -> rig.blinkLeft
            "blink_right" -> rig.blinkRight
            "brow_raise_left" -> rig.browRaiseLeft
            "brow_raise_right" -> rig.browRaiseRight
            else -> error("Unknown facial control: " + control)
        }
        graph.setFacialControl(id,control,(current+delta).coerceIn(0f,1f))
        latestGameObjectScene.set(graph.document())
        subdivisionPreviewCache.remove(id)
        publishEditorScene()
    }

    fun resetFacialPose() {
        val id = selectedMeshObjectId ?: error("Select a character mesh first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        graph.resetFacialPose(id)
        latestGameObjectScene.set(graph.document())
        subdivisionPreviewCache.remove(id)
        publishEditorScene()
    }

    fun removeFacialRig() {
        val id = selectedMeshObjectId ?: error("Select a character mesh first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        graph.removeFacialRig(id)
        latestGameObjectScene.set(graph.document())
        subdivisionPreviewCache.remove(id)
        publishEditorScene()
    }

    private val lipSyncAudio = LipSyncAudioController()
    private var lipSyncTargetObjectId: String? = null

    fun loadLipSyncAudio(): String {
        val id = selectedMeshObjectId ?: error("Select a character mesh first.")
        val chooser = JFileChooser().apply {
            dialogTitle = "Load speech audio for lip sync"
            fileFilter = FileNameExtensionFilter("Speech audio (WAV, AIFF, AU)", "wav", "wave", "aif", "aiff", "au")
        }
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return "Audio selection cancelled"
        val file = chooser.selectedFile
        val graph = GameObjectScene(latestGameObjectScene.get())
        val obj = graph.find(id) ?: error("Selected character no longer exists.")
        val previous = obj.facialBlendShapes
        val requiredTargets = LipSyncAudioController.VISEME_TARGETS.values.toSet()
        if (previous == null || !previous.targetDeltas.keys.containsAll(requiredTargets)) {
            val regenerated = graph.generateFacialBlendShapes(id)
            obj.facialBlendShapes = regenerated.copy(weights = previous?.weights?.filterKeys { it in regenerated.targetDeltas } ?: emptyMap())
            latestGameObjectScene.set(graph.document())
            publishEditorScene()
        }
        lipSyncAudio.load(file)
        lipSyncTargetObjectId = id
        return file.name + " • " + "%.2f".format(lipSyncAudio.durationSeconds()) + " s"
    }

    fun setLipSyncVisemeTrack(track: String) {
        lipSyncAudio.setVisemeTrack(track)
    }

    fun playLipSyncAudio() {
        val id = selectedMeshObjectId ?: error("Select the character that owns the lip-sync track.")
        require(lipSyncTargetObjectId == id) { "Load the speech audio for the currently selected character." }
        val component = GameObjectScene(latestGameObjectScene.get()).find(id)?.facialBlendShapes
            ?: error("Generate facial blend shapes before starting lip sync.")
        require(LipSyncAudioController.VISEME_TARGETS.values.all { it in component.targetDeltas }) {
            "Regenerate facial blend shapes to include the speech viseme targets."
        }
        lipSyncAudio.play()
    }

    fun pauseLipSyncAudio() { lipSyncAudio.pause() }

    fun stopLipSyncAudio() { lipSyncAudio.stop() }

    private fun liveLipSyncWeights(objectId: String): Map<String, Float> {
        if (objectId != lipSyncTargetObjectId) return emptyMap()
        val frame = lipSyncAudio.currentFrame() ?: return emptyMap()
        val weights = mutableMapOf<String, Float>()
        val explicitRest = frame.visemeWeights["REST"] ?: 0f
        weights["jaw_open"] = (frame.amplitude * 0.82f * (1f - explicitRest)).coerceIn(0f, 1f)
        frame.visemeWeights.forEach { (viseme, weight) ->
            LipSyncAudioController.VISEME_TARGETS[viseme]?.let { target -> weights[target] = weight }
        }
        return weights
    }

    fun generateFacialBlendShapes() {
        val id = selectedMeshObjectId ?: error("Select a character mesh first.")
        facialExpressionTransitions.remove(id)
        val graph = GameObjectScene(latestGameObjectScene.get())
        graph.generateFacialBlendShapes(id)
        latestGameObjectScene.set(graph.document())
        subdivisionPreviewCache.remove(id)
        publishEditorScene()
    }

    fun adjustEyeGaze(side: String, horizontal: Float, vertical: Float) {
        require(side == "left" || side == "right")
        require(horizontal.isFinite() && horizontal in -1f..1f && vertical.isFinite() && vertical in -1f..1f)
        require(kotlin.math.abs(horizontal) + kotlin.math.abs(vertical) <= 1.001f) {
            "Choose one gaze direction at a time; gaze magnitude must not exceed 1."
        }
        val id = selectedMeshObjectId ?: error("Select a character mesh first.")
        facialExpressionTransitions.remove(id)
        val graph = GameObjectScene(latestGameObjectScene.get())
        var component = graph.find(id)?.facialBlendShapes ?: graph.generateFacialBlendShapes(id)
        val prefix = if (side == "left") "left_eye" else "right_eye"
        val updated = component.weights.toMutableMap()
        listOf("look_left", "look_right", "look_up", "look_down").forEach { updated.remove(prefix + "_" + it) }
        updated.remove("upper_lid_" + side)
        updated.remove("lower_lid_" + side)
        if (horizontal < 0f) updated[prefix + "_look_left"] = -horizontal
        if (horizontal > 0f) updated[prefix + "_look_right"] = horizontal
        if (vertical > 0f) {
            updated[prefix + "_look_up"] = vertical
            updated["upper_lid_" + side] = (vertical * 0.45f).coerceIn(0f, 1f)
        }
        if (vertical < 0f) {
            updated[prefix + "_look_down"] = -vertical
            updated["lower_lid_" + side] = (-vertical * 0.35f).coerceIn(0f, 1f)
        }
        graph.setFacialExpressionWeights(id, updated)
        latestGameObjectScene.set(graph.document())
        subdivisionPreviewCache.remove(id)
        publishEditorScene()
    }

    fun setEyeBlink(side: String, amount: Float) {
        require(side == "left" || side == "right")
        require(amount.isFinite() && amount in 0f..1f)
        val id = selectedMeshObjectId ?: error("Select a character mesh first.")
        facialExpressionTransitions.remove(id)
        val graph = GameObjectScene(latestGameObjectScene.get())
        var component = graph.find(id)?.facialBlendShapes ?: graph.generateFacialBlendShapes(id)
        val updated = component.weights.toMutableMap()
        val suffix = if (side == "left") "left" else "right"
        val blink = "blink_" + suffix
        val upper = "upper_lid_" + suffix
        val lower = "lower_lid_" + suffix
        if (amount == 0f) {
            updated.remove(blink)
            updated.remove(upper)
            updated.remove(lower)
        } else {
            updated[blink] = amount
            updated[upper] = amount
            updated[lower] = amount * 0.55f
        }
        graph.setFacialExpressionWeights(id, updated)
        latestGameObjectScene.set(graph.document())
        subdivisionPreviewCache.remove(id)
        publishEditorScene()
    }

    fun resetEyeGaze() {
        val id = selectedMeshObjectId ?: error("Select a character mesh first.")
        facialExpressionTransitions.remove(id)
        val graph = GameObjectScene(latestGameObjectScene.get())
        val component = graph.find(id)?.facialBlendShapes ?: error("Generate facial blend shapes first.")
        val updated = component.weights.filterKeys {
            !it.startsWith("left_eye_look_") && !it.startsWith("right_eye_look_") &&
                it !in setOf("upper_lid_left", "lower_lid_left", "upper_lid_right", "lower_lid_right")
        }
        graph.setFacialExpressionWeights(id, updated)
        latestGameObjectScene.set(graph.document())
        subdivisionPreviewCache.remove(id)
        publishEditorScene()
    }

    fun applyFacialExpression(expressionId: String, intensity: Float, transitionSeconds: Float) {
        require(intensity.isFinite() && intensity in 0f..1f) { "Expression intensity must be between 0 and 1." }
        require(transitionSeconds.isFinite() && transitionSeconds in 0f..10f) { "Transition duration must be between 0 and 10 seconds." }
        val id = selectedMeshObjectId ?: error("Select a character mesh first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        var component = graph.find(id)?.facialBlendShapes ?: error("Generate facial blend shapes first.")
        val target = FacialExpressionSystem.weights(expressionId, intensity)
        if (!component.targetDeltas.keys.containsAll(target.keys)) {
            val previousWeights = component.weights
            component = graph.generateFacialBlendShapes(id).copy(
                weights = previousWeights.filterKeys { it in FacialBlendShapes.expressionIds }
            )
            graph.find(id)!!.facialBlendShapes = component
        }
        val from = component.weights
        graph.setFacialExpressionWeights(id, target)
        latestGameObjectScene.set(graph.document())
        if (transitionSeconds <= 0f) {
            facialExpressionTransitions.remove(id)
        } else {
            facialExpressionTransitions[id] = FacialExpressionTransition(
                from = from,
                to = target,
                startedAtNanos = System.nanoTime(),
                durationNanos = (transitionSeconds * 1_000_000_000L).toLong().coerceAtLeast(1L)
            )
        }
        subdivisionPreviewCache.remove(id)
        publishEditorScene()
    }

    fun adjustFacialBlendShape(expressionId: String, delta: Float) {
        require(delta.isFinite())
        val id = selectedMeshObjectId ?: error("Select a character mesh first.")
        facialExpressionTransitions.remove(id)
        val graph = GameObjectScene(latestGameObjectScene.get())
        val component = graph.find(id)?.facialBlendShapes ?: error("Generate facial blend shapes first.")
        val current = component.weights[expressionId] ?: 0f
        graph.setFacialBlendShapeWeight(id, expressionId, (current + delta).coerceIn(0f,1f))
        latestGameObjectScene.set(graph.document())
        subdivisionPreviewCache.remove(id)
        publishEditorScene()
    }

    fun resetFacialBlendShapes() {
        val id = selectedMeshObjectId ?: error("Select a character mesh first.")
        facialExpressionTransitions.remove(id)
        val graph = GameObjectScene(latestGameObjectScene.get())
        graph.resetFacialBlendShapes(id)
        latestGameObjectScene.set(graph.document())
        subdivisionPreviewCache.remove(id)
        publishEditorScene()
    }

    fun removeFacialBlendShapes() {
        val id = selectedMeshObjectId ?: error("Select a character mesh first.")
        facialExpressionTransitions.remove(id)
        val graph = GameObjectScene(latestGameObjectScene.get())
        graph.removeFacialBlendShapes(id)
        latestGameObjectScene.set(graph.document())
        subdivisionPreviewCache.remove(id)
        publishEditorScene()
    }

    fun installHumanMotion(motionId: String): String {
        val id = selectedMeshObjectId ?: error("Select a rigged character first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        val clip = graph.addHumanMotionClip(id, motionId)
        latestGameObjectScene.set(graph.document())
        publishEditorScene()
        return clip.name
    }
    fun installHumanLocomotionSet() {
        val id = selectedMeshObjectId ?: error("Select a rigged character first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        graph.installHumanLocomotionSet(id)
        latestGameObjectScene.set(graph.document())
        publishEditorScene()
    }


    fun installAndPlayHumanMotion(motionId: String, transitionSeconds: Float): String {
        val id = selectedMeshObjectId ?: error("Select a rigged character first.")
        val asset = HumanMotionLibrary.find(motionId) ?: error("Human motion asset was not found: " + motionId)
        val graph = GameObjectScene(latestGameObjectScene.get())
        val clip = graph.addHumanMotionClip(id, motionId)
        graph.playRigAnimation(id, clip.name, transitionSeconds, asset.loop, 1f)
        latestGameObjectScene.set(graph.document())
        publishEditorScene()
        return clip.name
    }

    fun createRigAnimationClip(name: String, durationSeconds: Float) {
        val id = selectedMeshObjectId ?: error("Select a rigged mesh first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        graph.createRigAnimationClip(id, name, durationSeconds)
        latestGameObjectScene.set(graph.document())
        publishEditorScene()
    }

    fun recordRigAnimationKeyframe(name: String, timeSeconds: Float) {
        val id = selectedMeshObjectId ?: error("Select a rigged mesh first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        graph.recordRigAnimationKeyframe(id, name, timeSeconds)
        latestGameObjectScene.set(graph.document())
        publishEditorScene()
    }

    fun playRigAnimation(name: String, transitionSeconds: Float) {
        val id = selectedMeshObjectId ?: error("Select a rigged mesh first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        graph.playRigAnimation(id, name, transitionSeconds)
        latestGameObjectScene.set(graph.document())
        publishEditorScene()
    }

    fun pauseRigAnimation() {
        val id = selectedMeshObjectId ?: error("Select a rigged mesh first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        graph.pauseRigAnimation(id)
        latestGameObjectScene.set(graph.document())
        publishEditorScene()
    }

    fun seekRigAnimation(name: String, timeSeconds: Float) {
        val id = selectedMeshObjectId ?: error("Select a rigged mesh first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        graph.seekRigAnimation(id, name, timeSeconds)
        latestGameObjectScene.set(graph.document())
        publishEditorScene()
    }

    fun stopRigAnimation(restoreRestPose: Boolean) {
        val id = selectedMeshObjectId ?: error("Select a rigged mesh first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        graph.stopRigAnimation(id, restoreRestPose)
        latestGameObjectScene.set(graph.document())
        publishEditorScene()
    }

    fun enableSelectedCharacterController() {
        val id = selectedMeshObjectId ?: error("Select a character object first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        graph.enableCharacterController(id)
        latestGameObjectScene.set(graph.document())
        publishEditorScene()
    }

    fun setSelectedCharacterMoveInput(x: Float, z: Float) {
        val id = selectedMeshObjectId ?: error("Select a character object first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        graph.setCharacterMoveInput(id,x,z)
        latestGameObjectScene.set(graph.document())
        publishEditorScene()
    }

    fun requestSelectedCharacterJump() {
        val id = selectedMeshObjectId ?: error("Select a character object first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        require(graph.requestCharacterJump(id)) { "Jump is available only while grounded." }
        latestGameObjectScene.set(graph.document())
        publishEditorScene()
    }

    fun configureSelectedFootIk(weight: Float) {
        val id = selectedMeshObjectId ?: error("Select a rigged character first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        graph.setFootIkSettings(id,FootIkSettings(enabled=true,weight=weight))
        latestGameObjectScene.set(graph.document())
        publishEditorScene()
    }

    fun createAnimationStateMachine(idle: String, walk: String, run: String, jump: String) {
        val id = selectedMeshObjectId ?: error("Select a rigged mesh first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        graph.createAnimationStateMachine(id,mapOf("Idle" to idle,"Walk" to walk,"Run" to run,"Jump" to jump))
        latestGameObjectScene.set(graph.document())
        publishEditorScene()
    }

    fun setAnimationParameter(name: String, value: Float) {
        val id = selectedMeshObjectId ?: error("Select a rigged mesh first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        graph.setAnimationParameter(id,name,value)
        latestGameObjectScene.set(graph.document())
        publishEditorScene()
    }

    fun triggerAnimationJump() {
        setAnimationParameter("grounded",0f)
        setAnimationParameter("jump",1f)
    }

    fun createAnimatedIkBinding(chainText: String, time: Float, x: Float, y: Float, z: Float) {
        val id = selectedMeshObjectId ?: error("Select a rigged mesh first.")
        val chain = chainText.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val graph = GameObjectScene(latestGameObjectScene.get())
        graph.addAnimatedIkBinding(id,chain,listOf(IkTargetKeyframe(time,Float3(x,y,z))))
        latestGameObjectScene.set(graph.document())
        publishEditorScene()
    }

    fun recordAnimatedIkTarget(index: Int, time: Float, x: Float, y: Float, z: Float) {
        val id = selectedMeshObjectId ?: error("Select a rigged mesh first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        graph.recordAnimatedIkTargetKeyframe(id,index,IkTargetKeyframe(time,Float3(x,y,z)))
        latestGameObjectScene.set(graph.document())
        publishEditorScene()
    }

    fun addAnimationBlendLayer(name: String, clip: String, bonesText: String, weight: Float) {
        val id = selectedMeshObjectId ?: error("Select a rigged mesh first.")
        val bones = bonesText.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val graph = GameObjectScene(latestGameObjectScene.get())
        graph.addAnimationBlendLayer(id,AnimationBlendLayer(name,clip,bones,weight))
        latestGameObjectScene.set(graph.document())
        publishEditorScene()
    }

    fun setAnimationBlendLayerWeight(name: String, weight: Float) {
        val id = selectedMeshObjectId ?: error("Select a rigged mesh first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        graph.setAnimationBlendLayerWeight(id,name,weight)
        latestGameObjectScene.set(graph.document())
        publishEditorScene()
    }

    /** Selects a real rig joint by its semantic bone name, not by a numeric index. */
    fun selectRigBoneByName(name: String) {
        val id = selectedMeshObjectId ?: error("Select a rigged mesh first.")
        val rig = GameObjectScene(latestGameObjectScene.get()).find(id)?.autoRig
            ?: error("Generate an automatic skeleton first.")
        val index = rig.bones.indexOfFirst { it.name.equals(name, ignoreCase = true) }
        require(index >= 0) { "This joint is not present in the current skeleton: $name" }
        selectBone(index)
    }

    /** Applies a constrained angular change to exactly one local joint axis. */
    fun adjustSelectedRigJoint(axis: String, deltaDegrees: Float) {
        require(axis in setOf("X", "Y", "Z") && deltaDegrees.isFinite())
        val id = selectedMeshObjectId ?: error("Select a rigged mesh first.")
        val index = selectedBoneIndex ?: error("Select a bone in the viewport or choose a limb.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        val rig = graph.find(id)?.autoRig ?: error("Generate an automatic skeleton first.")
        val current = rig.bones[index].rotationDegrees
        val next = when (axis) {
            "X" -> current.copy(x = (current.x + deltaDegrees).coerceIn(-180f, 180f))
            "Y" -> current.copy(y = (current.y + deltaDegrees).coerceIn(-180f, 180f))
            else -> current.copy(z = (current.z + deltaDegrees).coerceIn(-180f, 180f))
        }
        graph.setBoneRotation(id, index, next)
        latestGameObjectScene.set(graph.document())
        pendingEditorSceneChange = true
        publishEditorScene()
    }

    fun resetSelectedRigJoint() {
        val id = selectedMeshObjectId ?: error("Select a rigged mesh first.")
        val index = selectedBoneIndex ?: error("Select a bone in the viewport or choose a limb.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        graph.setBoneRotation(id, index, Float3())
        latestGameObjectScene.set(graph.document())
        pendingEditorSceneChange = true
        publishEditorScene()
    }

    private fun poleTargetFor(rig: AutoRigComponent, chain: Triple<String, String, String>): Float3 {
        val rootIndex = rig.bones.indexOfFirst { it.name.equals(chain.first, ignoreCase = true) }
        val endIndex = rig.bones.indexOfFirst { it.name.equals(chain.third, ignoreCase = true) }
        require(rootIndex >= 0 && endIndex >= 0) { "The active IK chain is not present in this skeleton." }
        val root = AutoRigging.posedHead(rig, rootIndex)
        val end = AutoRigging.posedTail(rig, endIndex)
        val length = sqrt((end.x-root.x).pow(2) + (end.y-root.y).pow(2) + (end.z-root.z).pow(2)).coerceAtLeast(0.2f)
        return Float3((root.x+end.x)*0.5f, (root.y+end.y)*0.5f, (root.z+end.z)*0.5f + ikPoleSide*length*0.8f)
    }

    private fun applyActiveIkTarget(target: Float3) {
        val id = selectedMeshObjectId ?: return
        val chain = activeIkChain ?: return
        val graph = GameObjectScene(latestGameObjectScene.get())
        val rig = graph.find(id)?.autoRig ?: error("Generate an automatic skeleton first.")
        val pole = ikPoleLocal ?: poleTargetFor(rig, chain).also { ikPoleLocal = it }
        graph.solveTwoBoneIk(id, chain.first, chain.second, chain.third, target, pole)
        latestGameObjectScene.set(graph.document())
        ikTargetLocal = target
        val updatedRig = graph.find(id)?.autoRig ?: return
        val endIndex = updatedRig.bones.indexOfFirst { it.name.equals(chain.third, ignoreCase = true) }
        if (endIndex >= 0) selectBone(endIndex)
        pendingEditorSceneChange = true
    }

    /** Activates a real 3D IK chain; its target becomes a draggable viewport control. */
    fun solveRigLimbIk(rootName: String, middleName: String, endName: String, targetX: Float, targetY: Float, targetZ: Float) {
        require(listOf(targetX, targetY, targetZ).all { it.isFinite() })
        val id = selectedMeshObjectId ?: error("Select the rigged character first.")
        activeIkChain = Triple(rootName, middleName, endName)
        activeMultiIkTargets = emptyList()
        draggingMultiControl = null
        draggingIkTarget = false
        draggingIkPole = false
        val graph = GameObjectScene(latestGameObjectScene.get())
        val rig = graph.find(id)?.autoRig ?: error("Generate an automatic skeleton first.")
        ikPoleLocal = poleTargetFor(rig, activeIkChain!!)
        applyActiveIkTarget(Float3(targetX, targetY, targetZ))
        publishEditorScene()
    }

    fun setIkPoleSide(side: Float) {
        require(side == -1f || side == 1f)
        ikPoleSide = side
        val target = ikTargetLocal
        if (target != null && activeIkChain != null) {
            ikPoleLocal = ikPoleLocal?.copy(z = ikPoleLocal!!.z + side * 0.1f) ?: run {
                val rig = selectedMeshObjectId?.let { GameObjectScene(latestGameObjectScene.get()).find(it)?.autoRig }
                if (rig != null) poleTargetFor(rig, activeIkChain!!) else null
            }
            applyActiveIkTarget(target)
            publishEditorScene()
        }
    }

    private fun dragIkControlTo(x: Int, y: Int, poleControl: Boolean) {
        val id = selectedMeshObjectId ?: return
        val control = if (poleControl) ikPoleLocal else ikTargetLocal
        val target = ikTargetLocal ?: return
        val current = control ?: return
        val camera = lastEditorCamera ?: return
        val ray = screenRay(x, y) ?: return
        val objects = latestGameObjectScene.get().objects.associateBy { it.id }
        val worldControl = worldPoint(id, current, objects)
        val planeNormal = normalize(sub(Float3(camera.target.x,camera.target.y,camera.target.z), Float3(camera.position.x,camera.position.y,camera.position.z)))
        val denominator = dot(ray.direction, planeNormal)
        if (kotlin.math.abs(denominator) < 0.00001f) return
        val distance = dot(sub(worldControl, ray.origin), planeNormal) / denominator
        if (distance <= 0f || !distance.isFinite()) return
        val localControl = localPoint(id, add(ray.origin, mul(ray.direction, distance)), objects)
        if (poleControl) ikPoleLocal = localControl else applyActiveIkTarget(localControl)
        if (poleControl) applyActiveIkTarget(target)
    }

    private fun dragMultiIkControlTo(x: Int, y: Int, index: Int, poleControl: Boolean) {
        val id = selectedMeshObjectId ?: return
        val request = activeMultiIkTargets.getOrNull(index) ?: return
        val current = if (poleControl) request.poleTarget ?: return else request.target
        val camera = lastEditorCamera ?: return
        val ray = screenRay(x,y) ?: return
        val objects = latestGameObjectScene.get().objects.associateBy { it.id }
        val worldControl = worldPoint(id,current,objects)
        val normal = normalize(sub(Float3(camera.target.x,camera.target.y,camera.target.z),Float3(camera.position.x,camera.position.y,camera.position.z)))
        val denominator = dot(ray.direction,normal)
        if(kotlin.math.abs(denominator)<0.00001f) return
        val distance = dot(sub(worldControl,ray.origin),normal)/denominator
        if(distance<=0f || !distance.isFinite()) return
        val local = localPoint(id,add(ray.origin,mul(ray.direction,distance)),objects)
        val updated = if(poleControl) request.copy(poleTarget=local) else request.copy(target=local)
        activeMultiIkTargets = activeMultiIkTargets.toMutableList().also { it[index]=updated }
        val graph=GameObjectScene(latestGameObjectScene.get())
        graph.solveMultiTargetIk(id,activeMultiIkTargets)
        latestGameObjectScene.set(graph.document())
        pendingEditorSceneChange=true
    }

    fun solveRigMultiTarget(count: Int, x: Float, y: Float, z: Float) {
        require(count in 2..3 && listOf(x,y,z).all { it.isFinite() })
        val id = selectedMeshObjectId ?: error("Select the rigged character first.")
        val chains = listOf(
            listOf("UpperArm_L","Forearm_L","Hand_L"),
            listOf("UpperArm_R","Forearm_R","Hand_R"),
            listOf("Thigh_L","Shin_L","Foot_L")
        ).take(count)
        val graph = GameObjectScene(latestGameObjectScene.get())
        val rig = graph.find(id)?.autoRig ?: error("Generate an automatic skeleton first.")
        val requests = chains.mapIndexed { index, names ->
            val endIndex = rig.bones.indexOfFirst { it.name.equals(names.last(),true) }
            val rootIndex = rig.bones.indexOfFirst { it.name.equals(names.first(),true) }
            require(rootIndex >= 0 && endIndex >= 0) { "A multi-target limb is missing from this rig." }
            val root = AutoRigging.posedHead(rig,rootIndex)
            val end = AutoRigging.posedTail(rig,endIndex)
            val pole = Float3((root.x+end.x)*0.5f,(root.y+end.y)*0.5f,(root.z+end.z)*0.5f + 0.3f)
            val offset = when(index) { 0 -> -0.12f; 1 -> 0.12f; else -> 0f }
            IkChainTarget(names,Float3(x+offset,y,z),pole)
        }
        graph.solveMultiTargetIk(id,requests)
        activeIkChain = null
        ikTargetLocal = null
        ikPoleLocal = null
        activeMultiIkTargets = requests
        latestGameObjectScene.set(graph.document())
        pendingEditorSceneChange = true
        publishEditorScene()
    }

    fun buildSelectedHumanAnimationTopology(settings: HumanTopologySettings = HumanTopologySettings()): HumanTopologyReport {
        val id = selectedMeshObjectId ?: error("Select a CHARACTER object first.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        val report = graph.buildHumanAnimationTopology(id, settings)
        latestGameObjectScene.set(graph.document())
        selectedMeshObjectId = id
        selectedVertexIndices.clear()
        selectedEdge = null
        selectedEdgeLoop.clear()
        selectedFaceTriangle = null
        subdivisionPreviewCache.remove(id)
        pendingEditorSceneChange = true
        publishEditorScene()
        return report
    }

    fun runTopologyOperation(operation: String) {
        runCatching {
            val id = selectedMeshObjectId ?: error("Select a mesh object first.")
            val document = latestGameObjectScene.get()
            val graph = GameObjectScene(document)
            val obj = graph.find(id) ?: error("Selected object no longer exists.")
            val mesh = obj.editableMesh ?: MeshSculpting.createFromPrimitive(sourcePrimitive(obj))
            val quad = QuadMesh.fromEditableMesh(mesh)
            if (operation == "EDGE_LOOP") {
                val edge = selectedEdge ?: error("Select an edge in EDGE mode first.")
                selectedEdgeLoop.clear()
                selectedEdgeLoop.addAll(QuadTopology.selectEdgeLoop(quad, edge.first, edge.second))
                return@runCatching
            }
            if (operation == "HUMAN_ANIMATION_TOPOLOGY") {
                graph.buildHumanAnimationTopology(id)
                latestGameObjectScene.set(graph.document())
                selectedMeshObjectId = id
                selectedVertexIndices.clear()
                selectedEdge = null
                selectedEdgeLoop.clear()
                selectedFaceTriangle = null
                subdivisionPreviewCache.remove(id)
                pendingEditorSceneChange = true
                publishEditorScene()
                return@runCatching
            }
            if (operation == "AUTO_RIG") {
                val rig = graph.generateAutoRig(id)
                latestGameObjectScene.set(graph.document())
                selectedMeshObjectId = id
                pendingEditorSceneChange = true
                publishEditorScene()
                return@runCatching
            }
            if (operation == "AUTO_RIG_REMOVE") {
                graph.removeAutoRig(id)
                latestGameObjectScene.set(graph.document())
                pendingEditorSceneChange = true
                publishEditorScene()
                return@runCatching
            }
            if (operation in setOf("MODIFIER_ADD", "MODIFIER_UPDATE", "MODIFIER_REMOVE", "MODIFIER_APPLY")) {
                when (operation) {
                    "MODIFIER_ADD", "MODIFIER_UPDATE" -> {
                        if (obj.editableMesh == null) graph.setEditableMesh(id, mesh)
                        graph.setSubdivisionModifier(id, SubdivisionModifierComponent(true, subdivisionLevel, subdivisionSmoothness))
                    }
                    "MODIFIER_REMOVE" -> graph.clearSubdivisionModifier(id)
                    "MODIFIER_APPLY" -> {
                        val modifier = obj.subdivisionModifier ?: error("This object has no Subdivision modifier.")
                        require(modifier.enabled) { "Enable the Subdivision modifier before applying it." }
                        val base = obj.editableMesh ?: mesh
                        val baked = SubdivisionSurface.subdivide(QuadMesh.fromEditableMesh(base), modifier.levels, modifier.smoothness).toEditableMesh()
                        graph.setEditableMesh(id, baked)
                        graph.clearSubdivisionModifier(id)
                    }
                }
                latestGameObjectScene.set(graph.document())
                subdivisionPreviewCache.remove(id)
                selectedVertexIndices.clear()
                selectedEdge = null
                selectedEdgeLoop.clear()
                selectedFaceTriangle = null
                pendingEditorSceneChange = true
                publishEditorScene()
                return@runCatching
            }
            val updated = when (operation) {
                "SUBDIVIDE" -> SubdivisionSurface.subdivide(quad, subdivisionLevel, subdivisionSmoothness).toEditableMesh()
                "CREASE_SET", "CREASE_CLEAR" -> {
                    val edge = selectedEdge ?: error("Select an edge in EDGE mode first.")
                    SubdivisionSurface.setCrease(quad, edge.first, edge.second, if (operation == "CREASE_CLEAR") 0f else creaseWeight).toEditableMesh()
                }
                "EXTRUDE" -> MeshSculpting.extrudeFace(mesh, selectedFaceTriangle ?: error("Select a face in FACE mode first."), 0.2f)
                "BEVEL" -> {
                    val edge = selectedEdge ?: error("Select an interior edge in EDGE mode first.")
                    MeshSculpting.bevelEdge(mesh, edge.first, edge.second, 0.16f)
                }
                "LOOP_CUT" -> {
                    val edge = selectedEdge ?: error("Select an edge in EDGE mode first.")
                    QuadTopology.cutEdgeLoop(quad, edge.first, edge.second).toEditableMesh()
                }
                "MERGE" -> MeshSculpting.mergeVertices(mesh, selectedVertexIndices.toSet())
                "DISSOLVE" -> {
                    val edge = selectedEdge ?: error("Select an interior edge in EDGE mode first.")
                    QuadTopology.dissolveEdge(quad, edge.first, edge.second).toEditableMesh()
                }
                "INSET" -> {
                    val triangle = selectedFaceTriangle ?: error("Select a face in FACE mode first.")
                    var cursor = 0
                    val faceIndex = quad.faces.indexOfFirst { face ->
                        val count = face.size - 2
                        val matches = triangle in cursor until (cursor + count)
                        cursor += count
                        matches
                    }
                    require(faceIndex >= 0) { "Could not map the selected triangle to a polygon face." }
                    QuadTopology.insetFace(quad, faceIndex, 0.18f).toEditableMesh()
                }
                "BRIDGE" -> {
                    val ordered = selectedVertexIndices.toList()
                    require(ordered.size >= 6 && ordered.size % 2 == 0) { "Ctrl+click both boundary loops in order: select 3+ vertices per loop." }
                    val half = ordered.size / 2
                    QuadTopology.bridgeLoops(quad, ordered.take(half), ordered.drop(half)).toEditableMesh()
                }
                "KNIFE" -> {
                    val edge = selectedEdge ?: error("Select a cutting edge in EDGE mode first.")
                    val a = mesh.vertices[edge.first]; val b = mesh.vertices[edge.second]
                    val point = Float3((a.x+b.x)*0.5f,(a.y+b.y)*0.5f,(a.z+b.z)*0.5f)
                    val normal = Float3(b.x-a.x,b.y-a.y,b.z-a.z)
                    QuadTopology.knifeCut(quad, point, normal).toEditableMesh()
                }
                "REMESH" -> QuadTopology.remesh(quad, 0.35f, 2).toEditableMesh()
                "DECIMATE" -> {
                    require(mesh.triangleCount > 2) { "The selected mesh is already too small to decimate." }
                    ProfessionalSculpting.decimate(mesh, decimationTargetFaces.coerceAtMost(mesh.triangleCount - 1), preserveBoundary = false)
                }
                else -> error("Unsupported mesh operation.")
            }
            graph.setEditableMesh(id, updated)
            latestGameObjectScene.set(graph.document())
            selectedVertexIndices.clear()
            selectedEdge = null
            selectedEdgeLoop.clear()
            selectedFaceTriangle = null
            pendingEditorSceneChange = true
            publishEditorScene()
        }.onFailure { ConsoleLogStore.error("Mesh Editing", it.message ?: "Mesh operation failed.") }
    }

    private fun publishEditorScene() {
        val document = latestGameObjectScene.get()
        pendingEditorSceneChange = false
        sceneChangeListener.get().invoke(document)
    }

    private fun editScene(action: (GameObjectScene) -> Unit) {
        val graph = GameObjectScene(latestGameObjectScene.get())
        action(graph)
        latestGameObjectScene.set(graph.document())
        pendingEditorSceneChange = true
    }

    private fun normalize(v: Float3): Float3 {
        val length = sqrt(v.x*v.x+v.y*v.y+v.z*v.z).coerceAtLeast(0.000001f)
        return Float3(v.x/length,v.y/length,v.z/length)
    }
    private fun add(a: Float3,b: Float3)=Float3(a.x+b.x,a.y+b.y,a.z+b.z)
    private fun sub(a: Float3,b: Float3)=Float3(a.x-b.x,a.y-b.y,a.z-b.z)
    private fun mul(a: Float3,s: Float)=Float3(a.x*s,a.y*s,a.z*s)
    private fun dot(a: Float3,b: Float3)=a.x*b.x+a.y*b.y+a.z*b.z
    private fun cross(a: Float3,b: Float3)=Float3(a.y*b.z-a.z*b.y,a.z*b.x-a.x*b.z,a.x*b.y-a.y*b.x)

    private fun rotate(point: Float3, rotation: Float3): Float3 {
        val x=Math.toRadians(rotation.x.toDouble()); val y=Math.toRadians(rotation.y.toDouble()); val z=Math.toRadians(rotation.z.toDouble())
        val cz=cos(z).toFloat(); val sz=sin(z).toFloat()
        val rz=Float3(point.x*cz-point.y*sz,point.x*sz+point.y*cz,point.z)
        val cy=cos(y).toFloat(); val sy=sin(y).toFloat()
        val ry=Float3(rz.x*cy+rz.z*sy,rz.y,-rz.x*sy+rz.z*cy)
        val cx=cos(x).toFloat(); val sx=sin(x).toFloat()
        return Float3(ry.x,ry.y*cx-ry.z*sx,ry.y*sx+ry.z*cx)
    }
    private fun inverseRotate(point: Float3, rotation: Float3): Float3 {
        val x=Math.toRadians(-rotation.x.toDouble()); val y=Math.toRadians(-rotation.y.toDouble()); val z=Math.toRadians(-rotation.z.toDouble())
        val cx=cos(x).toFloat(); val sx=sin(x).toFloat()
        val rx=Float3(point.x,point.y*cx-point.z*sx,point.y*sx+point.z*cx)
        val cy=cos(y).toFloat(); val sy=sin(y).toFloat()
        val ry=Float3(rx.x*cy+rx.z*sy,rx.y,-rx.x*sy+rx.z*cy)
        val cz=cos(z).toFloat(); val sz=sin(z).toFloat()
        return Float3(ry.x*cz-ry.y*sz,ry.x*sz+ry.y*cz,ry.z)
    }
    private fun localToParent(obj: GameObject, point: Float3): Float3 {
        val scaled=Float3(point.x*obj.transform.scale.x,point.y*obj.transform.scale.y,point.z*obj.transform.scale.z)
        return add(rotate(scaled,obj.transform.rotationDegrees),obj.transform.position)
    }
    private fun parentToLocal(obj: GameObject, point: Float3): Float3 {
        val unrotated=inverseRotate(sub(point,obj.transform.position),obj.transform.rotationDegrees)
        return Float3(unrotated.x/obj.transform.scale.x,unrotated.y/obj.transform.scale.y,unrotated.z/obj.transform.scale.z)
    }
    private fun worldPoint(id: String, point: Float3, objects: Map<String,GameObject>): Float3 {
        val obj=objects[id] ?: return point
        val parentSpace=localToParent(obj,point)
        return obj.parentId?.let { worldPoint(it,parentSpace,objects) } ?: parentSpace
    }
    private fun localPoint(id: String, point: Float3, objects: Map<String,GameObject>): Float3 {
        val obj=objects[id] ?: return point
        val parentSpace=obj.parentId?.let { localPoint(it,point,objects) } ?: point
        return parentToLocal(obj,parentSpace)
    }
    private fun worldVectorToLocal(id: String, vector: Float3, objects: Map<String,GameObject>): Float3 {
        val obj=objects[id] ?: return vector
        val unrotated=inverseRotate(vector,obj.transform.rotationDegrees)
        val objectLocal=Float3(unrotated.x/obj.transform.scale.x,unrotated.y/obj.transform.scale.y,unrotated.z/obj.transform.scale.z)
        return obj.parentId?.let { worldVectorToLocal(it,objectLocal,objects) } ?: objectLocal
    }

    private fun screenRay(x: Int, y: Int): EditorRay? {
        val camera=lastEditorCamera ?: return null
        val aspect=width.toFloat()/height.coerceAtLeast(1)
        val forward=normalize(sub(Float3(camera.target.x,camera.target.y,camera.target.z),Float3(camera.position.x,camera.position.y,camera.position.z)))
        val right=normalize(cross(forward,Float3(0f,1f,0f)))
        val up=normalize(cross(right,forward))
        val tangent=kotlin.math.tan(Math.toRadians(camera.fieldOfViewDegrees.toDouble()*.5)).toFloat()
        val nx=(2f*x/width.coerceAtLeast(1))-1f
        val ny=1f-(2f*y/height.coerceAtLeast(1))
        val direction=normalize(add(forward,add(mul(right,nx*aspect*tangent),mul(up,ny*tangent))))
        return EditorRay(Float3(camera.position.x,camera.position.y,camera.position.z),direction)
    }

    private fun rayTriangle(ray: EditorRay,a: Float3,b: Float3,c: Float3): Float? {
        val edge1=sub(b,a); val edge2=sub(c,a); val h=cross(ray.direction,edge2)
        val determinant=dot(edge1,h)
        if(kotlin.math.abs(determinant)<0.000001f) return null
        val inverse=1f/determinant; val s=sub(ray.origin,a); val u=inverse*dot(s,h)
        if(u<0f || u>1f) return null
        val q=cross(s,edge1); val v=inverse*dot(ray.direction,q)
        if(v<0f || u+v>1f) return null
        val distance=inverse*dot(edge2,q)
        return distance.takeIf { it>0.001f }
    }

    private fun sourcePrimitive(obj: GameObject): GameObjectType =
        if (obj.type == GameObjectType.TERRAIN) GameObjectType.PLANE
        else obj.meshFilter?.primitive ?: obj.mesh?.primitive ?: obj.type

    private fun raycast(x: Int,y: Int): EditorMeshHit? {
        val ray=screenRay(x,y) ?: return null
        val doc=latestGameObjectScene.get()
        val objects=doc.objects.associateBy { it.id }
        var best: EditorMeshHit?=null
        doc.objects.filter { it.active && it.mesh!=null && it.meshRenderer?.enabled==true && it.meshFilter?.visible!=false }.forEach { obj ->
            val mesh=obj.editableMesh ?: MeshSculpting.createFromPrimitive(sourcePrimitive(obj))
            mesh.indices.chunked(3).forEachIndexed { triangle,indices ->
                val a=worldPoint(obj.id,mesh.vertices[indices[0]],objects)
                val b=worldPoint(obj.id,mesh.vertices[indices[1]],objects)
                val c=worldPoint(obj.id,mesh.vertices[indices[2]],objects)
                val distance=rayTriangle(ray,a,b,c)
                if(distance!=null && (best==null || distance<best!!.distance)) {
                    val hit=add(ray.origin,mul(ray.direction,distance))
                    best=EditorMeshHit(obj.id,triangle,distance,hit,localPoint(obj.id,hit,objects))
                }
            }
        }
        return best
    }

    private fun projectToScreen(point: Float3): Pair<Float,Float>? {
        val camera=lastEditorCamera ?: return null
        val forward=normalize(sub(Float3(camera.target.x,camera.target.y,camera.target.z),Float3(camera.position.x,camera.position.y,camera.position.z)))
        val right=normalize(cross(forward,Float3(0f,1f,0f)))
        val up=normalize(cross(right,forward))
        val relative=sub(point,Float3(camera.position.x,camera.position.y,camera.position.z))
        val depth=dot(relative,forward)
        if(depth<=0.001f) return null
        val tangent=kotlin.math.tan(Math.toRadians(camera.fieldOfViewDegrees.toDouble()*.5)).toFloat()
        val aspect=width.toFloat()/height.coerceAtLeast(1)
        val nx=dot(relative,right)/(depth*tangent*aspect)
        val ny=dot(relative,up)/(depth*tangent)
        return Pair((nx+1f)*width*.5f,(1f-ny)*height*.5f)
    }
    private fun pointSegmentDistance(px: Float,py: Float,a: Pair<Float,Float>,b: Pair<Float,Float>): Float {
        val dx=b.first-a.first; val dy=b.second-a.second
        val t=(((px-a.first)*dx+(py-a.second)*dy)/(dx*dx+dy*dy).coerceAtLeast(.0001f)).coerceIn(0f,1f)
        return sqrt((px-(a.first+t*dx)).pow(2)+(py-(a.second+t*dy)).pow(2))
    }
    private fun selectMeshElement(hit: EditorMeshHit,x: Int,y: Int,shift: Boolean) {
        val obj=GameObjectScene(latestGameObjectScene.get()).find(hit.objectId) ?: return
        val mesh=obj.editableMesh ?: MeshSculpting.createFromPrimitive(sourcePrimitive(obj))
        val triangle=mesh.indices.drop(hit.triangleIndex*3).take(3)
        val objects=latestGameObjectScene.get().objects.associateBy { it.id }
        val projected=triangle.map { projectToScreen(worldPoint(obj.id,mesh.vertices[it],objects)) }
        when(editorTool.get()) {
            "FACE" -> { selectedFaceTriangle=hit.triangleIndex; selectedEdge=null; selectedVertexIndices.clear() }
            "VERTEX","MOVE" -> {
                val nearest=triangle.indices.mapNotNull { i -> projected[i]?.let { i to sqrt((it.first-x).pow(2)+(it.second-y).pow(2)) } }.minByOrNull { it.second }
                val chosen=nearest?.takeIf { it.second<=24f }?.first?.let { triangle[it] } ?: triangle.minByOrNull { index ->
                    val p=projectToScreen(worldPoint(obj.id,mesh.vertices[index],objects)) ?: Pair(Float.MAX_VALUE,Float.MAX_VALUE)
                    (p.first-x).pow(2)+(p.second-y).pow(2)
                } ?: return
                if(shift) {
                    if(!selectedVertexIndices.add(chosen)) selectedVertexIndices.remove(chosen)
                } else if(chosen !in selectedVertexIndices) {
                    selectedVertexIndices.clear()
                    selectedVertexIndices.add(chosen)
                }
                selectedEdge=null; selectedFaceTriangle=null
            }
            "EDGE" -> {
                // Select only authoritative polygon boundary edges; never expose renderer triangulation diagonals.
                val polygon = if (mesh.quadFaces.isEmpty()) triangle else {
                    var cursor = 0
                    val faceIndex = mesh.quadFaces.indexOfFirst { face ->
                        val triangleRange = cursor until (cursor + face.size - 2)
                        cursor += face.size - 2
                        hit.triangleIndex in triangleRange
                    }
                    mesh.quadFaces.getOrNull(faceIndex) ?: triangle
                }
                val pairs=polygon.indices.map { i -> polygon[i] to polygon[(i+1)%polygon.size] }
                selectedEdge=pairs.mapNotNull { edge ->
                    val a=projectToScreen(worldPoint(obj.id,mesh.vertices[edge.first],objects))
                    val b=projectToScreen(worldPoint(obj.id,mesh.vertices[edge.second],objects))
                    if(a==null || b==null) null else edge to pointSegmentDistance(x.toFloat(),y.toFloat(),a,b)
                }.minByOrNull { it.second }?.takeIf { it.second<=28f }?.first
                selectedVertexIndices.clear(); selectedFaceTriangle=null
            }
        }
        selectedMeshObjectId=hit.objectId
        selectedObjectRef.set(hit.objectId)
        objectSelectionListener.get().invoke(hit.objectId)
    }

    private fun handleEditorPress(event: MouseEvent) {
        if (editorTool.get() == "HAIR") {
            val hit = raycast(event.x,event.y)
            val docBefore = latestGameObjectScene.get()
            val selected = selectedMeshObjectId?.let { GameObjectScene(docBefore).find(it) }
            val id = (selected?.takeIf { it.type == GameObjectType.CHARACTER }?.id ?: hit?.objectId) ?: return
            val graph = GameObjectScene(docBefore)
            val obj = graph.find(id) ?: return
            if (obj.type != GameObjectType.CHARACTER) return
            var component = obj.hairGroom
            if (component == null) {
                val settings = HairGroomSettings()
                component = HairGroomComponent(settings, HairGrooming.createGuides(CharacterHairStyle.SHORT, settings))
                graph.setHairGrooming(id, component)
                latestGameObjectScene.set(graph.document())
                pendingEditorSceneChange = true
            }
            val objects = latestGameObjectScene.get().objects.associateBy { it.id }
            var best: HairGroomGuide? = null
            var bestDistance = 18f
            component.guides.forEach { guide ->
                val screen = projectToScreen(worldPoint(id,Float3(guide.rootX,guide.rootY,guide.rootZ),objects))
                if (screen != null) {
                    val distance = sqrt((screen.first-event.x).pow(2)+(screen.second-event.y).pow(2))
                    if (distance < bestDistance) { bestDistance=distance; best=guide }
                }
            }
            val chosen = best ?: return
            selectedMeshObjectId = id
            selectedObjectRef.set(id)
            objectSelectionListener.get().invoke(id)
            selectedHairGuideId = chosen.id
            val updated = HairGrooming.selectGuides(component,setOf(chosen.id))
            val next = GameObjectScene(latestGameObjectScene.get())
            next.updateHairGrooming(id,updated)
            latestGameObjectScene.set(next.document())
            pendingEditorSceneChange = true
            return
        }
        if (editorTool.get() == "RIG") {
            val id = selectedMeshObjectId ?: return
            val doc = latestGameObjectScene.get()
            val obj = GameObjectScene(doc).find(id) ?: return
            val rig = obj.autoRig ?: return
            val objects = doc.objects.associateBy { it.id }
            activeMultiIkTargets.forEachIndexed { index, request ->
                val poleScreen = request.poleTarget?.let { projectToScreen(worldPoint(id,it,objects)) }
                if(poleScreen!=null && sqrt((poleScreen.first-event.x).pow(2)+(poleScreen.second-event.y).pow(2))<=18f) {
                    draggingMultiControl=index to true
                    return
                }
                val targetScreen=projectToScreen(worldPoint(id,request.target,objects))
                if(targetScreen!=null && sqrt((targetScreen.first-event.x).pow(2)+(targetScreen.second-event.y).pow(2))<=18f) {
                    draggingMultiControl=index to false
                    return
                }
            }
            val target = ikTargetLocal
            if (activeIkChain != null && target != null) {
                val poleScreen = ikPoleLocal?.let { projectToScreen(worldPoint(id,it,objects)) }
                if (poleScreen != null && sqrt((poleScreen.first-event.x).pow(2)+(poleScreen.second-event.y).pow(2)) <= 18f) {
                    draggingIkPole = true
                    return
                }
                val screen = projectToScreen(worldPoint(id, target, objects))
                if (screen != null && sqrt((screen.first-event.x).pow(2) + (screen.second-event.y).pow(2)) <= 18f) {
                    draggingIkTarget = true
                    return
                }
            }
            var bestIndex: Int? = null
            var bestDistance = 15f
            rig.bones.forEachIndexed { index, _ ->
                val a = projectToScreen(worldPoint(id, AutoRigging.posedHead(rig, index), objects))
                val b = projectToScreen(worldPoint(id, AutoRigging.posedTail(rig, index), objects))
                if (a != null && b != null) {
                    val distance = pointSegmentDistance(event.x.toFloat(), event.y.toFloat(), a, b)
                    if (distance < bestDistance) { bestDistance = distance; bestIndex = index }
                }
            }
            selectBone(bestIndex)
            return
        }
        val hit=raycast(event.x,event.y)
        if(editorTool.get()=="OBJECT") {
            selectedMeshObjectId=hit?.objectId
            selectedObjectRef.set(hit?.objectId)
            selectedVertexIndices.clear(); selectedEdge=null; selectedFaceTriangle=null
            objectSelectionListener.get().invoke(hit?.objectId)
            return
        }
        if(hit==null) return
        val doc=latestGameObjectScene.get()
        val graph=GameObjectScene(doc)
        val obj=graph.find(hit.objectId) ?: return
        if(obj.editableMesh==null) {
            val primitive=sourcePrimitive(obj)
            graph.setEditableMesh(obj.id,MeshSculpting.createFromPrimitive(primitive))
            latestGameObjectScene.set(graph.document())
            pendingEditorSceneChange=true
            publishEditorScene()
        }
        if(selectedMeshObjectId!=hit.objectId) {
            selectedVertexIndices.clear()
            selectedEdge=null
            selectedFaceTriangle=null
        }
        selectedMeshObjectId=hit.objectId
        selectedObjectRef.set(hit.objectId)
        objectSelectionListener.get().invoke(hit.objectId)
        if(editorTool.get()=="SCULPT" || editorTool.get()=="SCULPT_MASK") {
            sculptAt(event.x,event.y)
            return
        }
        selectMeshElement(hit,event.x,event.y,event.isControlDown)
        if(editorTool.get()=="MOVE" || editorTool.get()=="VERTEX") {
            val mesh=GameObjectScene(latestGameObjectScene.get()).find(hit.objectId)?.editableMesh ?: return
            dragObjectId=hit.objectId
            dragStartMesh=mesh
            dragStartVertices=selectedVertexIndices.toSet()
            dragStartX=event.x; dragStartY=event.y; dragStartDepth=hit.distance
        }
    }

    private fun sculptAt(x: Int,y: Int) {
        try {
            val hit=raycast(x,y)
            if (hit == null) { lastSculptPoint = null; return }
            val doc=latestGameObjectScene.get()
            val graph=GameObjectScene(doc)
            val obj=graph.find(hit.objectId) ?: return
            val source=obj.editableMesh ?: MeshSculpting.createFromPrimitive(sourcePrimitive(obj))
            val triangle=source.indices.drop(hit.triangleIndex*3).take(3)
            val normals=MeshSculpting.vertexNormals(source)
            val hitNormal=if(triangle.size==3) {
                val n=triangle.map { normals[it] }
                Float3(n.sumOf { it.x.toDouble() }.toFloat(),n.sumOf { it.y.toDouble() }.toFloat(),n.sumOf { it.z.toDouble() }.toFloat()).let { value ->
                    val length=sqrt(value.x*value.x+value.y*value.y+value.z*value.z).coerceAtLeast(0.000001f)
                    Float3(value.x/length,value.y/length,value.z/length)
                }
            } else Float3(0f,1f,0f)
            lastSculptCursor=Triple(hit.localPoint,hitNormal,professionalSculptSettings.radius)
            selectedMeshObjectId=obj.id
            selectedObjectRef.set(obj.id)
            if(editorTool.get()=="SCULPT_MASK") {
                sculptMasks[obj.id]=ProfessionalSculpting.paintMask(
                    source,hit.localPoint,professionalSculptSettings.radius,professionalSculptSettings.strength.coerceIn(0f,1f),
                    sculptMasks[obj.id].orEmpty()
                )
                pendingEditorSceneChange=true
                return
            }
            var working=source
            if(dynamicTopologyEnabled.get()) {
                working=MeshSculpting.subdivideNear(source,hit.localPoint,professionalSculptSettings.radius,maxVertices=100_000)
                if(working.vertices.size!=source.vertices.size) sculptMasks.remove(obj.id)
            }
            val previous=lastSculptPoint
            val delta=previous?.let { sub(hit.localPoint,it) } ?: Float3()
            val distance=previous?.let { sqrt(delta.x*delta.x+delta.y*delta.y+delta.z*delta.z) } ?: 0f
            val step=(professionalSculptSettings.radius*professionalSculptSettings.spacing).coerceAtLeast(0.001f)
            val sampleCount=if(previous==null) 1 else kotlin.math.ceil(distance/step).toInt().coerceIn(1,96)
            val samples=(0..sampleCount).map { index ->
                val t=if(previous==null) 1f else index.toFloat()/sampleCount.toFloat()
                val center=if(previous==null) hit.localPoint else add(previous,mul(delta,t))
                SculptStrokePoint(center,hitNormal,delta)
            }
            val result=ProfessionalSculpting.applyStroke(working,samples,professionalBrush,professionalSculptSettings,sculptMasks[obj.id].orEmpty())
            lastSculptPoint=hit.localPoint
            if(result.modifiedVertexIndices.isEmpty() && working==source) return
            graph.setEditableMesh(obj.id,result.mesh)
            latestGameObjectScene.set(graph.document())
            pendingEditorSceneChange=true
        } catch (failure: Throwable) {
            lastSculptPoint = null
            ConsoleLogStore.error("Mesh Sculpting", failure.message ?: "The sculpt stroke could not be applied.")
        }
    }

    private fun handleEditorDrag(event: MouseEvent) {
        draggingMultiControl?.let { (index,pole) ->
            dragMultiIkControlTo(event.x,event.y,index,pole)
            return
        }
        if (draggingIkPole) {
            dragIkControlTo(event.x,event.y,true)
            return
        }
        if (draggingIkTarget) {
            dragIkControlTo(event.x,event.y,false)
            return
        }
        when(editorTool.get()) {
            "HAIR" -> {
                val id = selectedMeshObjectId ?: return
                val guideId = selectedHairGuideId ?: return
                val camera = lastEditorCamera ?: return
                val dx = event.x - lastMouseX
                val dy = event.y - lastMouseY
                if (dx == 0 && dy == 0) return
                val doc = latestGameObjectScene.get()
                val graph = GameObjectScene(doc)
                val component = graph.find(id)?.hairGroom ?: return
                val guide = component.guides.firstOrNull { it.id == guideId } ?: return
                val objects = doc.objects.associateBy { it.id }
                val forward = normalize(sub(Float3(camera.target.x,camera.target.y,camera.target.z),Float3(camera.position.x,camera.position.y,camera.position.z)))
                val right = normalize(cross(forward,Float3(0f,1f,0f)))
                val up = normalize(cross(right,forward))
                val worldRoot = worldPoint(id,Float3(guide.rootX,guide.rootY,guide.rootZ),objects)
                val depth = dot(sub(worldRoot,Float3(camera.position.x,camera.position.y,camera.position.z)),forward).coerceAtLeast(0.1f)
                val perPixel = 2f*depth*kotlin.math.tan(Math.toRadians(camera.fieldOfViewDegrees.toDouble()*.5)).toFloat()/height.coerceAtLeast(1)
                val worldDelta = add(mul(right,dx*perPixel),mul(up,-dy*perPixel))
                val localDirection = worldVectorToLocal(id,worldDelta,objects)
                val updated = HairGrooming.applyBrush(
                    component.guides,
                    Float3(guide.rootX,guide.rootY,guide.rootZ),
                    hairBrushRadius,
                    hairBrushStrength,
                    hairBrush,
                    Float3(localDirection.x,localDirection.y,localDirection.z)
                )
                graph.updateHairGrooming(id,component.copy(guides=updated))
                latestGameObjectScene.set(graph.document())
                hairGroomMeshCache.remove(id)
                pendingEditorSceneChange = true
            }
            "RIG" -> {
                val id = selectedMeshObjectId ?: return
                val index = selectedBoneIndex ?: return
                val camera = lastEditorCamera ?: return
                val dx = event.x - lastMouseX
                val dy = event.y - lastMouseY
                val doc = latestGameObjectScene.get()
                val objects = doc.objects.associateBy { it.id }
                val rig = GameObjectScene(doc).find(id)?.autoRig ?: return
                val graph = GameObjectScene(doc)
                if (rigTransformMode.get() == "ROTATE") {
                    val current = rig.bones[index].rotationDegrees
                    graph.setBoneRotation(id, index, current.copy(x = current.x + dy * 0.7f, y = current.y + dx * 0.7f))
                } else {
                    val forward = normalize(sub(camera.target, camera.position))
                    val right = normalize(cross(forward, Float3(0f,1f,0f)))
                    val up = normalize(cross(right, forward))
                    val worldHead = worldPoint(id, AutoRigging.posedHead(rig,index), objects)
                    val depth = dot(sub(worldHead, Float3(camera.position.x,camera.position.y,camera.position.z)), forward).coerceAtLeast(0.1f)
                    val perPixel = 2f * depth * kotlin.math.tan(Math.toRadians(camera.fieldOfViewDegrees.toDouble() * .5)).toFloat() / height.coerceAtLeast(1)
                    val worldDelta = add(mul(right, dx * perPixel), mul(up, -dy * perPixel))
                    graph.translateBone(id, index, worldVectorToLocal(id, worldDelta, objects))
                }
                latestGameObjectScene.set(graph.document())
                pendingEditorSceneChange = true
            }
            "SCULPT","SCULPT_MASK" -> sculptAt(event.x,event.y)
            "MOVE","VERTEX" -> {
                val id=dragObjectId ?: return
                val start=dragStartMesh ?: return
                if(dragStartVertices.isEmpty()) return
                val camera=lastEditorCamera ?: return
                val forward=normalize(sub(Float3(camera.target.x,camera.target.y,camera.target.z),Float3(camera.position.x,camera.position.y,camera.position.z)))
                val right=normalize(cross(forward,Float3(0f,1f,0f)))
                val up=normalize(cross(right,forward))
                val worldPerPixel=2f*dragStartDepth*kotlin.math.tan(Math.toRadians(camera.fieldOfViewDegrees.toDouble()*.5)).toFloat()/height.coerceAtLeast(1)
                val worldDelta=add(mul(right,(event.x-dragStartX)*worldPerPixel),mul(up,-(event.y-dragStartY)*worldPerPixel))
                val objects=latestGameObjectScene.get().objects.associateBy { it.id }
                val localDelta=worldVectorToLocal(id,worldDelta,objects)
                val vertices=start.vertices.toMutableList()
                dragStartVertices.forEach { index ->
                    val p=start.vertices[index]
                    vertices[index]=add(p,localDelta)
                }
                val graph=GameObjectScene(latestGameObjectScene.get())
                graph.setEditableMesh(id,start.copy(vertices=vertices))
                latestGameObjectScene.set(graph.document())
                pendingEditorSceneChange=true
            }
        }
    }

    fun setHairPhysicsQuality(gravity: Float, clumpStrength: Float, selfCollisionDistance: Float, damping: Float) {
        require(gravity.isFinite() && gravity in 0f..30f)
        require(clumpStrength.isFinite() && clumpStrength in 0f..0.25f)
        require(selfCollisionDistance.isFinite() && selfCollisionDistance in 0.001f..0.04f)
        require(damping.isFinite() && damping in 0f..1f)
        hairDynamicsSettings = hairDynamicsSettings.copy(
            gravity=gravity,
            clumpStrength=clumpStrength,
            selfCollisionDistance=selfCollisionDistance,
            clumpRadius=maxOf(0.035f,selfCollisionDistance),
            airDamping=damping
        )
        hairGroomMeshCache.clear()
    }

    fun setHairAdvancedPhysics(wetness: Float, friction: Float, entanglement: Float, collisionRadius: Float) {
        hairAdvancedSettings = HairAdvancedSettings(wetness=wetness,friction=friction,entanglement=entanglement,collisionRadius=collisionRadius)
    }

    fun chooseAndExportSelectedHairGlb(): String {
        val chooser=JFileChooser().apply {
            dialogTitle="Export groomed hair as glTF binary"
            fileFilter=FileNameExtensionFilter("glTF Binary (*.glb)","glb")
            selectedFile=File("hair-export.glb")
        }
        if(chooser.showSaveDialog(this)!=JFileChooser.APPROVE_OPTION) return "Hair export cancelled."
        var target=chooser.selectedFile
        if(!target.name.endsWith(".glb",ignoreCase=true)) target=File(target.parentFile,target.name+".glb")
        exportSelectedHairGlb(target)
        return "Exported simulated hair mesh: "+target.absolutePath
    }

    fun exportSelectedHairGlb(file: File) {
        require(file.name.endsWith(".glb",ignoreCase=true)) { "Choose a .glb file." }
        val id=selectedMeshObjectId ?: error("Select a character with groomed hair first.")
        val obj=GameObjectScene(latestGameObjectScene.get()).find(id) ?: error("Selected character no longer exists.")
        val groom=obj.hairGroom ?: error("The selected character has no groomed hair.")
        require(groom.guides.isNotEmpty()) { "There are no hair guides to export." }
        val state=hairDynamicsStates[id]?.takeIf { it.first==groom.guides.hashCode() }?.second
        val exportSettings=wetHairSettings(groom.settings)
        val primitive=HairGrooming.generatePrimitive(groom.guides,exportSettings,dynamicPaths=state?.let(HairDynamics::paths).orEmpty())
        val previousPaths=state?.strands?.mapValues { it.value.previousPositions }.orEmpty()
        val previousPrimitive=if(state!=null) HairGrooming.generatePrimitive(groom.guides,exportSettings,dynamicPaths=previousPaths) else null
        file.writeBytes(HairGlbExporter.export(primitive,state,previousPrimitive))
    }

    private fun hairCollisionTriangles(obj: GameObject): List<HairCollisionTriangle> {
        val mesh = obj.editableMesh ?: run {
            val primitive = obj.meshFilter?.primitive ?: obj.mesh?.primitive ?: return emptyList()
            hairFallbackCollisionMeshCache[obj.id]?.takeIf { it.first==primitive }?.second
                ?: MeshSculpting.createFromPrimitive(primitive,16).also { hairFallbackCollisionMeshCache[obj.id]=primitive to it }
        }
        val key=obj.id+":"+mesh.hashCode()
        return hairCollisionSurfaceCache[key]?.takeIf { it.first==mesh.hashCode() }?.second ?: run {
            val vertices=mesh.vertices
            val triangles=mesh.indices.chunked(3).map { tri ->
                HairCollisionTriangle(
                    Vec3(vertices[tri[0]].x,vertices[tri[0]].y,vertices[tri[0]].z),
                    Vec3(vertices[tri[1]].x,vertices[tri[1]].y,vertices[tri[1]].z),
                    Vec3(vertices[tri[2]].x,vertices[tri[2]].y,vertices[tri[2]].z)
                )
            }
            hairCollisionSurfaceCache[key]=mesh.hashCode() to triangles
            triangles
        }
    }

    private fun wetHairSettings(settings: HairGroomSettings): HairGroomSettings {
        val wet=hairAdvancedSettings.wetness
        val darken=1f-wet*0.12f
        return settings.copy(colorR=settings.colorR*darken,colorG=settings.colorG*darken,colorB=settings.colorB*darken,roughness=(settings.roughness+(0.18f-settings.roughness)*wet).coerceIn(0.05f,1f))
    }

    fun setHairAppearance(hexColor: String, roughness: Float) {
        require(roughness.isFinite() && roughness in 0.05f..1f)
        val hex=hexColor.trim().removePrefix("#")
        require(hex.matches(Regex("[0-9a-fA-F]{6}"))) { "Hair color must be a six-digit hex value such as 3B2118." }
        val red=hex.substring(0,2).toInt(16)/255f
        val green=hex.substring(2,4).toInt(16)/255f
        val blue=hex.substring(4,6).toInt(16)/255f
        val id=selectedMeshObjectId ?: error("Select a character before changing hair appearance.")
        val graph=GameObjectScene(latestGameObjectScene.get())
        val obj=graph.find(id) ?: error("Selected character no longer exists.")
        val current=obj.hairGroom ?: error("Generate hair guides before changing hair appearance.")
        graph.updateHairGrooming(id,current.copy(settings=current.settings.copy(colorR=red,colorG=green,colorB=blue,roughness=roughness)))
        latestGameObjectScene.set(graph.document())
        hairGroomMeshCache.remove(id)
        pendingEditorSceneChange=true
        publishEditorScene()
    }

    fun setHairDynamics(enabled: Boolean, windStrength: Float) {
        require(windStrength.isFinite() && windStrength in 0f..8f)
        hairDynamicsSettings = hairDynamicsSettings.copy(
            enabled = enabled,
            wind = Vec3(0.7f*windStrength,0.05f*windStrength,0.15f*windStrength)
        )
        if (!enabled) hairDynamicsStates.clear()
        hairGroomMeshCache.clear()
    }

    fun setHairBrush(brush: HairGroomBrush, radius: Float, strength: Float) {
        require(radius.isFinite() && radius in 0.01f..1.5f)
        require(strength.isFinite() && strength in 0f..1f)
        hairBrush = brush
        hairBrushRadius = radius
        hairBrushStrength = strength
    }

    fun setHairDensity(density: Int) {
        val id = selectedMeshObjectId ?: error("Select a character before editing its hair.")
        val graph = GameObjectScene(latestGameObjectScene.get())
        val obj = graph.find(id) ?: error("Selected character no longer exists.")
        require(obj.type == GameObjectType.CHARACTER) { "Hair grooming requires a CHARACTER object." }
        val current = obj.hairGroom
        val style = CharacterHairStyle.SHORT
        val updated = if (current == null) {
            val settings = HairGroomSettings(density=density)
            HairGroomComponent(settings,HairGrooming.createGuides(style,settings))
        } else HairGrooming.setDensity(current,style,density)
        graph.setHairGrooming(id,updated)
        latestGameObjectScene.set(graph.document())
        hairGroomMeshCache.remove(id)
        selectedHairGuideId = null
        editorTool.set("HAIR")
        pendingEditorSceneChange = true
        publishEditorScene()
    }

    private fun drawHairGroomMesh(primitive: GltfPrimitive, settings: HairGroomSettings) {
        glDisable(GL_TEXTURE_2D)
        val color = Vec3(settings.colorR,settings.colorG,settings.colorB)
        setMaterial(Material3D("groomed hair",color,roughness=settings.roughness))
        glColor3f(color.x,color.y,color.z)
        glBegin(GL_TRIANGLES)
        primitive.indices.forEach { index ->
            val vertex = primitive.vertices[index]
            glNormal3f(vertex.normal.x,vertex.normal.y,vertex.normal.z)
            glVertex3f(vertex.position.x,vertex.position.y,vertex.position.z)
        }
        glEnd()
    }

    private fun drawHairGuideOverlay(obj: GameObject) {
        val component = obj.hairGroom ?: return
        glDisable(GL_LIGHTING)
        glLineWidth(1.25f)
        glBegin(GL_LINES)
        component.guides.forEach { guide ->
            val selected = guide.id == selectedHairGuideId || guide.id in component.selectedGuideIds
            glColor3f(if (selected) 1f else .18f,if (selected) .72f else .78f,if (selected) .12f else 1f)
            glVertex3f(guide.rootX,guide.rootY,guide.rootZ)
            glVertex3f(
                guide.rootX+guide.flowX*guide.length*.22f,
                guide.rootY+guide.flowY*guide.length*.22f,
                guide.rootZ+guide.flowZ*guide.length*.22f
            )
        }
        glEnd()
        glPointSize(5f)
        glBegin(GL_POINTS)
        component.guides.forEach { guide ->
            val selected = guide.id == selectedHairGuideId || guide.id in component.selectedGuideIds
            glColor3f(if (selected) 1f else .95f,if (selected) .65f else .35f,if (selected) .08f else .12f)
            glVertex3f(guide.rootX,guide.rootY,guide.rootZ)
        }
        glEnd()
        glPointSize(1f)
        glLineWidth(1f)
        glEnable(GL_LIGHTING)
    }

    private fun drawMeshSelectionOverlay(obj: GameObject) {
        val mesh=obj.editableMesh ?: return
        glDisable(GL_LIGHTING)
        glLineWidth(2f)
        if(selectedFaceTriangle!=null) {
            val offset=selectedFaceTriangle!!*3
            if(offset+2<mesh.indices.size) {
                glColor3f(1f,.65f,.12f); glBegin(GL_LINE_LOOP)
                repeat(3) { i -> val p=mesh.vertices[mesh.indices[offset+i]]; glVertex3f(p.x,p.y,p.z) }
                glEnd()
            }
        }
        if(selectedEdgeLoop.isNotEmpty()) {
            glColor3f(.95f,.25f,.95f); glBegin(GL_LINES)
            selectedEdgeLoop.forEach { (a,b) -> if(a in mesh.vertices.indices && b in mesh.vertices.indices) {
                val p=mesh.vertices[a]; val q=mesh.vertices[b]
                glVertex3f(p.x,p.y,p.z); glVertex3f(q.x,q.y,q.z)
            } }
            glEnd()
        }
        selectedEdge?.let { (a,b) ->
            if(a in mesh.vertices.indices && b in mesh.vertices.indices) {
                val p=mesh.vertices[a]; val q=mesh.vertices[b]
                glColor3f(.15f,.9f,1f); glBegin(GL_LINES)
                glVertex3f(p.x,p.y,p.z); glVertex3f(q.x,q.y,q.z); glEnd()
            }
        }
        if(selectedVertexIndices.isNotEmpty()) {
            glColor3f(1f,.25f,.2f); glPointSize(11f); glBegin(GL_POINTS)
            selectedVertexIndices.filter { it in mesh.vertices.indices }.forEach { index ->
                val p=mesh.vertices[index]; glVertex3f(p.x,p.y,p.z)
            }
            glEnd(); glPointSize(1f)
        }
        lastSculptCursor?.let { (center, normal, radius) ->
            val n=normalize(normal)
            val reference=if(kotlin.math.abs(n.y)<0.92f) Float3(0f,1f,0f) else Float3(1f,0f,0f)
            val tangent=normalize(cross(n,reference))
            val bitangent=normalize(cross(n,tangent))
            glColor3f(0.25f,0.88f,1f)
            glLineWidth(1.8f)
            glBegin(GL_LINE_LOOP)
            for(i in 0 until 48) {
                val angle=i*Math.PI*2.0/48.0
                val offset=add(mul(tangent,(kotlin.math.cos(angle)*radius).toFloat()),mul(bitangent,(kotlin.math.sin(angle)*radius).toFloat()))
                val point=add(center,offset)
                glVertex3f(point.x,point.y,point.z)
            }
            glEnd()
        }
        glLineWidth(1f)
        glEnable(GL_LIGHTING)
    }

    private fun editorCamera(): Camera3D {
        val yaw = Math.toRadians(editorYaw.toDouble())
        val pitch = Math.toRadians(editorPitch.toDouble())
        val horizontal = (kotlin.math.cos(pitch) * editorDistance).toFloat()
        val position = Vec3(
            editorTarget.x + (kotlin.math.sin(yaw) * horizontal).toFloat(),
            editorTarget.y + (kotlin.math.sin(pitch) * editorDistance).toFloat(),
            editorTarget.z + (kotlin.math.cos(yaw) * horizontal).toFloat()
        )
        return Camera3D(position, editorTarget, 60f, 0.1f, 2000f)
    }
    private val latestSpec = AtomicReference(GameSpec())
    private val latestGameObjectScene = AtomicReference(GameObjectSceneDocument())
    private val latestCharacterCommand = AtomicReference<Triple<String, String, Long>?>(null)
    private val latestAudioCommand = AtomicReference<Triple<String, String, Long>?>(null)
    private val latestViewportCommand = AtomicReference<Triple<String, String?, Long>?>(null)
    private val latestRunCommand = AtomicReference<Triple<String, String?, Long>?>(null)
    private val latestTouchControls = AtomicReference<Set<String>>(emptySet())
    private val activeTouchControls = mutableSetOf<String>()
    private val touchPointerEvents = ConcurrentLinkedQueue<GPlatformTouchPointerEvent>()
    private val activeTouchPointers = mutableMapOf<Long, GPlatformTouchPointerState>()
    private val metricsListener = AtomicReference<(RuntimeMetrics) -> Unit>({})
    private var lastRunCommandSequence = -1L
    private val pressedGameKeys = mutableSetOf<Int>()
    private var paused = true
    private var runtimeStopped = true
    private var simulationEnabled = !sceneOnly
    private var debugMode = false
    private var frameCounter = 0
    private var smoothedFps = 0f
    private var lastViewportCommandSequence = -1L
    private var framedCamera: Camera3D? = null
    private val characterControllers = mutableMapOf<String, CharacterController3D>()
    private val characterControllerSettings = mutableMapOf<String, CharacterComponent>()
    private fun characterController(id: String, settings: CharacterComponent, movementMultiplier: Float = 1f): CharacterController3D {
        if (characterControllerSettings[id] != settings) {
            characterControllers[id] = CharacterController3D(settings)
            characterControllerSettings[id] = settings
        }
        return characterControllers.getValue(id).also { it.movementMultiplier = movementMultiplier.coerceIn(0.1f, 3f) }
    }
    private val sceneRuntime = GameObjectRuntime3D()
    private val gameplayScriptEventBridge = GameplaySceneEventBridge()
    private val audioClips = mutableMapOf<String, Clip>()
    private val startedAudioSources = mutableSetOf<String>()
    private val suppressedAudioSources = mutableSetOf<String>()
    private var lastAudioCommandSequence = -1L
    private var lastCharacterCommandSequence = -1L
    private var activeSpec: GameSpec? = null
    private var engine = createEngine(latestSpec.get())
    private val scene = createScene(latestSpec.get())
    private val runAnimation = Animator3D(
        AnimationClip("runner-run", 0.5f, listOf(
            AnimationKeyframe(0f, Transform3D(position = Vec3(0f, 0f, 0f), rotationDegrees = Vec3(0f, 0f, -5f))),
            AnimationKeyframe(0.25f, Transform3D(position = Vec3(0f, 0.12f, 0f), rotationDegrees = Vec3(0f, 0f, 5f))),
            AnimationKeyframe(0.5f, Transform3D(position = Vec3(0f, 0f, 0f), rotationDegrees = Vec3(0f, 0f, -5f)))
        ))
    )
    private val particles = ParticleEmitter3D(96, 0.7f, 0x3D5EED)
    private val sceneParticleEmitters = mutableMapOf<String, ParticleEmitter3D>()
    private val sceneParticleEmitterSettings = mutableMapOf<String, ParticleSystemComponent>()
    private val sceneParticleEmission = mutableMapOf<String, Float>()
    private fun particleEmitter(id: String, settings: ParticleSystemComponent): ParticleEmitter3D {
        if (sceneParticleEmitterSettings[id] != settings) {
            sceneParticleEmitters[id] = ParticleEmitter3D(settings.capacity, settings.lifetimeSeconds, id.hashCode().toLong(), settings.gravity, settings.startSpeed)
            sceneParticleEmitterSettings[id] = settings
            sceneParticleEmission[id] = 0f
        }
        return sceneParticleEmitters.getValue(id)
    }
    private val cameraRig = CameraRig()
    private val importedModel = AtomicReference<GltfModel?>(null)
    private val generatedCharacterModel = AtomicReference<GltfModel?>(null)
    private val gltfRenderer = GltfDesktopRenderer()
    private val vehicleModelCache = mutableMapOf<String, Pair<Long, GltfModel>>()
    private val skyAtmosphere = GlslSkyAtmosphere()
    private val environmentWorldRuntime = EnvironmentWorldRuntime(EnvironmentWorldSettings()).apply {
        setAssets(listOf(EnvironmentWorldSystem.generateTerrain(settings)))
    }
    private val pendingEnvironmentHdr = AtomicReference<File?>(null)
    private var lastFrameNanos = 0L
    private var elapsedSeconds = 0f
    private var lastCoinCount = 0
    private val renderFailure = AtomicReference<String?>(null)
    private val lastLoggedRenderFailure = AtomicReference<String?>(null)
    private val repaintTimer = Timer(frameIntervalMillis(initialGraphicsSettings)) { renderSafely() }.apply { isRepeats = true }

    init {
        background = java.awt.Color(8, 12, 22)
        isFocusable = true
        addComponentListener(object : ComponentAdapter() {
            override fun componentShown(event: ComponentEvent) {
                requestInitialFrame()
            }

            override fun componentResized(event: ComponentEvent) {
                requestInitialFrame()
            }
        })
    }

    private fun requestInitialFrame() {
        if (!isDisplayable || !isShowing || width <= 0 || height <= 0) return
        SwingUtilities.invokeLater { renderSafely() }
    }

    private fun renderSafely() {
        if (!isDisplayable || !isShowing || width <= 0 || height <= 0) return
        try {
            render()
            renderFailure.set(null)
            lastLoggedRenderFailure.set(null)
        } catch (failure: Throwable) {
            val message = (failure.message ?: failure.javaClass.simpleName).take(500)
            renderFailure.set(message)
            if (lastLoggedRenderFailure.getAndSet(message) != message) {
                ConsoleLogStore.error("3D Preview", "OpenGL preview failed: $message\\n" + failure.stackTraceToString())
            }
            metricsListener.get().invoke(
                RuntimeMetrics(
                    smoothedFps, 0f, elapsedSeconds,
                    latestGameObjectScene.get().objects.size,
                    latestGameObjectScene.get().objects.count { it.active },
                    "RENDER ERROR", "OpenGL initialization/render failure", message
                )
            )
        }
    }

    override fun addNotify() {
        super.addNotify()
        if (!repaintTimer.isRunning) repaintTimer.start()
        requestInitialFrame()
    }

    override fun removeNotify() {
        repaintTimer.stop()
        super.removeNotify()
    }

    fun update(spec: GameSpec) { latestSpec.set(spec) }
    fun updateScene(scene: GameObjectSceneDocument) { latestGameObjectScene.set(scene) }
    fun updateCharacterCommand(command: Triple<String, String, Long>?) { latestCharacterCommand.set(command) }
    fun updateAudioCommand(command: Triple<String, String, Long>?) { latestAudioCommand.set(command) }
    fun updateViewportCommand(command: Triple<String, String?, Long>?) { latestViewportCommand.set(command) }
    fun updateRunCommand(command: Triple<String, String?, Long>?) { latestRunCommand.set(command) }
    fun updateTouchControls(controls: Set<String>) { latestTouchControls.set(controls.toSet()) }
    fun enqueueTouchPointer(event: GPlatformTouchPointerEvent) { touchPointerEvents.add(event) }
    fun updateMetricsListener(listener: (RuntimeMetrics) -> Unit) { metricsListener.set(listener) }
    fun updateGraphicsSettings(settings: DesktopGraphicsSettings) {
        activeGraphicsSettings = settings
        val interval = frameIntervalMillis(settings)
        if (repaintTimer.delay != interval) {
            repaintTimer.delay = interval
            repaintTimer.initialDelay = interval
        }
    }

    private fun resetRuntime(resume: Boolean) {
        engine = createEngine(latestSpec.get())
        scene.clear()
        populateScene(scene, latestSpec.get())
        runAnimation.reset()
        particles.clear()
        sceneRuntime.reset()
        characterControllers.clear()
        characterControllerSettings.clear()
        elapsedSeconds = 0f
        lastCoinCount = 0
        framedCamera = null
        lastFrameNanos = 0L
        paused = !resume
        runtimeStopped = !resume
        simulationEnabled = true
    }

    private var resumeAfterBackground = false
    private var resumeAfterInterruption = false

    private fun processTouchPointers() {
        if (paused || runtimeStopped || !simulationEnabled) {
            touchPointerEvents.clear()
            activeTouchPointers.clear()
            return
        }
        while (true) {
            val event = touchPointerEvents.poll() ?: break
            when (event.phase) {
                "DOWN" -> activeTouchPointers[event.id] = GPlatformTouchPointerState(event.x, event.y)
                "MOVE" -> {
                    val state = activeTouchPointers[event.id] ?: continue
                    if (!state.actionDispatched) {
                        val dx = event.x - state.startX
                        val dy = event.y - state.startY
                        if (kotlin.math.max(kotlin.math.abs(dx), kotlin.math.abs(dy)) >= 0.075f) {
                            if (kotlin.math.abs(dx) > kotlin.math.abs(dy)) {
                                if (dx < 0f) engine.moveLeft() else engine.moveRight()
                            } else {
                                if (dy < 0f) engine.jump() else engine.slide()
                            }
                            state.actionDispatched = true
                        }
                    }
                }
                "UP", "CANCEL" -> activeTouchPointers.remove(event.id)
            }
        }
    }

    private fun processTouchControls() {
        val next = latestTouchControls.get()
        if (paused || runtimeStopped || !simulationEnabled) {
            activeTouchControls.clear()
            return
        }
        val pressed = next - activeTouchControls
        if ("LEFT" in pressed) engine.moveLeft()
        if ("RIGHT" in pressed) engine.moveRight()
        if ("JUMP" in pressed) engine.jump()
        if ("SLIDE" in pressed) engine.slide()
        activeTouchControls.clear()
        activeTouchControls.addAll(next)
    }

    private fun processRunCommand() {
        val command = latestRunCommand.get() ?: return
        if (command.third == lastRunCommandSequence) return
        when (command.first) {
            "PLAY" -> {
                paused = false
                runtimeStopped = false
                simulationEnabled = true
                pressedGameKeys.clear()
                SwingUtilities.invokeLater { requestFocusInWindow() }
                if (AudioSettingsRuntime.current.enabled) audioClips.values.forEach { runCatching { if (it.framePosition < it.frameLength) it.start() } }
            }
            "PAUSE" -> {
                paused = true
                activeTouchControls.clear()
                pressedGameKeys.clear()
                audioClips.values.forEach { runCatching { it.stop() } }
            }
            "BACKGROUND" -> {
                resumeAfterBackground = !paused && !runtimeStopped
                paused = true
                activeTouchControls.clear()
                pressedGameKeys.clear()
                audioClips.values.forEach { runCatching { it.stop() } }
            }
            "FOREGROUND" -> {
                if (resumeAfterBackground && !runtimeStopped) {
                    paused = false
                    if (AudioSettingsRuntime.current.enabled) audioClips.values.forEach { runCatching { if (it.framePosition < it.frameLength) it.start() } }
                }
                resumeAfterBackground = false
            }
            "INTERRUPT_BEGIN" -> {
                resumeAfterInterruption = !paused && !runtimeStopped
                paused = true
                activeTouchControls.clear()
                pressedGameKeys.clear()
                audioClips.values.forEach { runCatching { it.stop() } }
            }
            "INTERRUPT_END" -> {
                if (resumeAfterInterruption && !runtimeStopped) {
                    paused = false
                    if (AudioSettingsRuntime.current.enabled) audioClips.values.forEach { runCatching { if (it.framePosition < it.frameLength) it.start() } }
                }
                resumeAfterInterruption = false
            }
            "STOP" -> {
                runtimeStopped = true
                pressedGameKeys.clear()
                audioClips.values.forEach { runCatching { it.stop(); it.close() } }
                audioClips.clear()
                startedAudioSources.clear()
                suppressedAudioSources.clear()
                suppressedAudioSources.addAll(latestGameObjectScene.get().objects.filter { it.audioSource?.playOnStart == true }.map { it.id })
                resetRuntime(false)
            }
            "RESTART" -> {
                runtimeStopped = false
                resumeAfterBackground = false
                resumeAfterInterruption = false
                audioClips.values.forEach { runCatching { it.stop(); it.close() } }
                audioClips.clear()
                startedAudioSources.clear()
                suppressedAudioSources.clear()
                resetRuntime(true)
            }
            "SIMULATION_ON" -> { simulationEnabled = true; if (!paused && AudioSettingsRuntime.current.enabled) audioClips.values.forEach { runCatching { if (it.framePosition < it.frameLength) it.start() } } }
            "SIMULATION_OFF" -> { simulationEnabled = false; audioClips.values.forEach { runCatching { it.stop() } } }
            "DEBUG_ON" -> debugMode = true
            "DEBUG_OFF" -> debugMode = false
        }
        lastRunCommandSequence = command.third
    }

    fun chooseAndLoadModel() {
        val chooser = JFileChooser().apply {
            dialogTitle = "Import a glTF 2.0 or GLB model"
            fileFilter = FileNameExtensionFilter("glTF / GLB models (*.gltf, *.glb)", "gltf", "glb")
            isAcceptAllFileFilterUsed = false
        }
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return
        val selected = chooser.selectedFile
        try {
            val base = selected.parentFile.canonicalFile
            val model = GltfImporter.load(selected.readBytes()) { uri ->
                val resource = File(base, uri).canonicalFile
                require(resource.toPath().startsWith(base.toPath())) { "External glTF resource escapes the model directory." }
                resource.takeIf { it.isFile }?.readBytes()
            }
            importedModel.set(model)
        } catch (failure: Exception) {
            javax.swing.JOptionPane.showMessageDialog(this, failure.message ?: "Could not import model", "glTF import failed", javax.swing.JOptionPane.ERROR_MESSAGE)
        }
    }

    /** Queues an HDRI file for upload on the OpenGL render thread. */
    fun chooseEnvironmentHdr() {
        val chooser = JFileChooser().apply {
            dialogTitle = "Load Radiance HDR Environment"
            fileFilter = FileNameExtensionFilter("Radiance HDR environment (*.hdr)", "hdr")
            isAcceptAllFileFilterUsed = false
        }
        if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
            pendingEnvironmentHdr.set(chooser.selectedFile)
        }
    }

    fun stop() { pressedGameKeys.clear(); repaintTimer.stop(); lipSyncAudio.close(); audioClips.values.forEach { runCatching { it.stop(); it.close() } }; audioClips.clear(); startedAudioSources.clear(); suppressedAudioSources.clear(); sceneRuntime.reset() }

    override fun initGL() {
        GL.createCapabilities()
        ConsoleLogStore.info("3D Preview", "OpenGL context initialized: " + (glGetString(GL_VERSION) ?: "unknown version"))
        if (skyAtmosphere.initialize()) {
            ConsoleLogStore.info("Sky Atmosphere", "GLSL atmosphere, volumetric cloud raymarch, procedural stars, sun and moon shaders initialized.")
        } else {
            ConsoleLogStore.warning("Sky Atmosphere", "Sky shader unavailable; using scene clear-color fallback: " + (skyAtmosphere.lastError ?: "unknown shader error"))
        }
        glEnable(GL_DEPTH_TEST)
        if (activeGraphicsSettings.msaaSamples > 0) glEnable(org.lwjgl.opengl.GL13.GL_MULTISAMPLE)
        else glDisable(org.lwjgl.opengl.GL13.GL_MULTISAMPLE)
        glEnable(GL_CULL_FACE)
        glCullFace(GL_BACK)
        glEnable(GL_NORMALIZE)
        glEnable(GL_LIGHTING)
        glEnable(GL_LIGHT0)
        glEnable(GL_COLOR_MATERIAL)
        glColorMaterial(GL_FRONT_AND_BACK, GL_AMBIENT_AND_DIFFUSE)
        glShadeModel(GL_SMOOTH)
        glEnable(GL_FOG)
        glFogi(GL_FOG_MODE, GL_LINEAR)
        glFogf(GL_FOG_START, 24f)
        glFogf(GL_FOG_END, 90f)
        glFogfv(GL_FOG_COLOR, floatBuffer(floatArrayOf(0.035f, 0.045f, 0.075f, 1f)))
        glLightfv(GL_LIGHT0, GL_POSITION, floatBuffer(floatArrayOf(-0.35f, 0.85f, 0.45f, 0f)))
        glLightfv(GL_LIGHT0, GL_AMBIENT, floatBuffer(floatArrayOf(0.22f, 0.24f, 0.3f, 1f)))
        glLightfv(GL_LIGHT0, GL_DIFFUSE, floatBuffer(floatArrayOf(0.95f, 0.92f, 0.86f, 1f)))
        glLightfv(GL_LIGHT0, GL_SPECULAR, floatBuffer(floatArrayOf(1f, 1f, 1f, 1f)))
        // Three real fixed-pipeline light sources: warm key, cool fill and warm rim.
        glLightModeli(GL_LIGHT_MODEL_LOCAL_VIEWER, GL_TRUE)
        glLightModeli(GL_LIGHT_MODEL_TWO_SIDE, GL_TRUE)
        glLightModelfv(GL_LIGHT_MODEL_AMBIENT, floatBuffer(floatArrayOf(0.16f, 0.17f, 0.20f, 1f)))
        glEnable(GL_LIGHT1)
        glLightfv(GL_LIGHT1, GL_POSITION, floatBuffer(floatArrayOf(0.65f, 0.25f, 0.45f, 0f)))
        glLightfv(GL_LIGHT1, GL_AMBIENT, floatBuffer(floatArrayOf(0.025f, 0.035f, 0.055f, 1f)))
        glLightfv(GL_LIGHT1, GL_DIFFUSE, floatBuffer(floatArrayOf(0.30f, 0.43f, 0.62f, 1f)))
        glLightfv(GL_LIGHT1, GL_SPECULAR, floatBuffer(floatArrayOf(0.34f, 0.46f, 0.68f, 1f)))
        glEnable(GL_LIGHT2)
        glLightfv(GL_LIGHT2, GL_POSITION, floatBuffer(floatArrayOf(-0.45f, 0.35f, -0.75f, 0f)))
        glLightfv(GL_LIGHT2, GL_AMBIENT, floatBuffer(floatArrayOf(0.018f, 0.012f, 0.008f, 1f)))
        glLightfv(GL_LIGHT2, GL_DIFFUSE, floatBuffer(floatArrayOf(0.58f, 0.34f, 0.20f, 1f)))
        glLightfv(GL_LIGHT2, GL_SPECULAR, floatBuffer(floatArrayOf(0.62f, 0.40f, 0.24f, 1f)))
    }

    override fun paintGL() {
        val spec = latestSpec.get()
        if (activeSpec != spec) {
            activeSpec = spec
            generatedCharacterModel.set(ProceduralCharacterGenerator.create(spec.characterStyle, spec.characterClothing, spec.characterSkinTone, spec.characterHairStyle, spec.characterHairColor, spec.characterOutfitStyle, spec.bodyProportions, spec.morphWeights))
            engine = createEngine(spec)
            scene.clear()
            populateScene(scene, spec)
            runAnimation.reset()
            particles.clear()
            lastCoinCount = 0
            lastFrameNanos = 0L
        }
        processRunCommand()
        processTouchControls()
        processTouchPointers()
        pendingEnvironmentHdr.getAndSet(null)?.let { hdrFile ->
            runCatching { gltfRenderer.loadEnvironmentHdr(hdrFile) }
                .onFailure { renderFailure.set("HDRI load failed: " + (it.message ?: it.javaClass.simpleName)) }
        }
        val now = System.nanoTime()
        val dt = if (lastFrameNanos == 0L) 0f else ((now - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
        lastFrameNanos = now
        val simulationDt = if (paused || !simulationEnabled) 0f else dt
        elapsedSeconds += simulationDt
        val frame = if (simulationDt > 0f) engine.update(simulationDt) else engine.snapshot()
        val animated = runAnimation.update(simulationDt)
        var objectScene = latestGameObjectScene.get()
        val hasWorldPhysics = simulationDt > 0f && objectScene.objects.any {
            it.characterControllerState?.enabled == true ||
                it.infantryEquipment?.items?.any { gear -> gear.kind == InfantryEquipmentKind.HEADLAMP } == true ||
                (it.rigidBody?.isKinematic == false && it.collider?.enabled == true)
        }
        val hasAnimationRuntime = objectScene.objects.any {
            it.rigAnimation?.playing == true || it.animationStateMachine?.enabled == true || it.footIkSettings?.enabled == true
        }
        val advanceEditorAnimation = editorCameraControls && dt > 0f && hasAnimationRuntime
        if (hasWorldPhysics || advanceEditorAnimation) {
            val animationScene = GameObjectScene(objectScene)
            if (hasWorldPhysics) {
                animationScene.attachEnvironmentWorld(environmentWorldRuntime.document())
                animationScene.advanceWorldPhysics(simulationDt)
            }
            val animationDelta = if (hasWorldPhysics) simulationDt else dt
            if (hasAnimationRuntime) animationScene.advanceRigAnimations(animationDelta)
            objectScene = animationScene.document()
            latestGameObjectScene.set(objectScene)
            sceneChangeListener.get().invoke(objectScene)
        }
        frameCounter++
        if (dt > 0f) {
            val instantaneous = 1f / dt
            smoothedFps = if (smoothedFps <= 0f) instantaneous else smoothedFps * 0.9f + instantaneous * 0.1f
        }
        if (frameCounter % 10 == 0) {
            val renderer = runCatching { glGetString(GL_RENDERER) ?: "Unknown GPU" }.getOrDefault("Unknown GPU")
            val version = runCatching { glGetString(GL_VERSION) ?: "Unknown OpenGL" }.getOrDefault("Unknown OpenGL")
            val vendor = runCatching { glGetString(GL_VENDOR) ?: "Unknown vendor" }.getOrDefault("Unknown vendor")
            val shadingLanguage = runCatching { glGetString(org.lwjgl.opengl.GL20.GL_SHADING_LANGUAGE_VERSION) ?: "Unavailable" }.getOrDefault("Unavailable")
            val extensions = runCatching { glGetString(GL_EXTENSIONS).orEmpty() }.getOrDefault("")
            val viewportSize = runCatching {
                org.lwjgl.system.MemoryStack.stackPush().use { stack ->
                    val viewport = stack.mallocInt(4)
                    glGetIntegerv(GL_VIEWPORT, viewport)
                    viewport.get(2) to viewport.get(3)
                }
            }.getOrDefault(0 to 0)
            GpuProfilerRuntime.publish(GpuProfileSnapshot(
                capturedAt = java.time.Instant.now().toString(),
                vendor = vendor,
                renderer = renderer,
                version = version,
                shadingLanguage = shadingLanguage,
                maxTextureSize = runCatching { glGetInteger(GL_MAX_TEXTURE_SIZE) }.getOrDefault(-1),
                maxFixedFunctionLights = runCatching { glGetInteger(GL_MAX_LIGHTS) }.getOrDefault(-1),
                maxTextureUnits = runCatching { glGetInteger(org.lwjgl.opengl.GL13.GL_MAX_TEXTURE_UNITS) }.getOrDefault(-1),
                maxVertexAttributes = runCatching { glGetInteger(org.lwjgl.opengl.GL20.GL_MAX_VERTEX_ATTRIBS) }.getOrDefault(-1),
                maxModelViewStackDepth = runCatching { glGetInteger(GL_MAX_MODELVIEW_STACK_DEPTH) }.getOrDefault(-1),
                maxProjectionStackDepth = runCatching { glGetInteger(GL_MAX_PROJECTION_STACK_DEPTH) }.getOrDefault(-1),
                extensionCount = extensions.split(' ').count { it.isNotBlank() },
                hasTimerQuery = extensions.contains("GL_ARB_timer_query") || extensions.contains("GL_EXT_timer_query"),
                hasDebugOutput = extensions.contains("GL_KHR_debug") || extensions.contains("GL_ARB_debug_output"),
                frameIntervalMillis = dt * 1000f,
                fps = smoothedFps,
                viewportWidth = viewportSize.first,
                viewportHeight = viewportSize.second,
                msaaSamples = activeGraphicsSettings.msaaSamples
            ))
            CpuProfilerRuntime.sample()
            val active = objectScene.objects.count { it.active }
            val diag = (if (debugMode) "DEBUG | " else "") + "GL=" + version + " | GPU=" + renderer + " | context=READY | frame=" + (dt * 1000f) + "ms"
            metricsListener.get().invoke(RuntimeMetrics(smoothedFps, dt * 1000f, elapsedSeconds, objectScene.objects.size, active, if (runtimeStopped) "STOPPED" else if (paused) "PAUSED" else if (!simulationEnabled) "SIMULATION DISABLED" else "PLAYING", renderer, diag))
        }
        val frameCommand = latestViewportCommand.get()
        if (frameCommand != null && frameCommand.third != lastViewportCommandSequence) {
            val targets = if (frameCommand.first == "FRAME_SELECTED") {
                objectScene.objects.filter { it.id == frameCommand.second && it.active }
            } else {
                objectScene.objects.filter { it.active }
            }
            if (targets.isNotEmpty()) {
                // Resolve hierarchy-relative positions and inherited scale before fitting.
                // This prevents Frame All from centering local coordinates when objects
                // are nested beneath transformed parents.
                val objectsById = objectScene.objects.associateBy { it.id }
                val worldCache = mutableMapOf<String, Pair<Float3, Float3>>()
                fun worldTransform(obj: GameObject, visiting: MutableSet<String> = mutableSetOf()): Pair<Float3, Float3> {
                    worldCache[obj.id]?.let { return it }
                    if (!visiting.add(obj.id)) return obj.transform.position to obj.transform.scale
                    val parent = obj.parentId?.let(objectsById::get)
                    val result = if (parent == null) {
                        obj.transform.position to obj.transform.scale
                    } else {
                        val (parentPosition, parentScale) = worldTransform(parent, visiting)
                        Float3(
                            parentPosition.x + obj.transform.position.x * parentScale.x,
                            parentPosition.y + obj.transform.position.y * parentScale.y,
                            parentPosition.z + obj.transform.position.z * parentScale.z
                        ) to Float3(
                            parentScale.x * obj.transform.scale.x,
                            parentScale.y * obj.transform.scale.y,
                            parentScale.z * obj.transform.scale.z
                        )
                    }
                    visiting.remove(obj.id)
                    worldCache[obj.id] = result
                    return result
                }
                val bounds = targets.map { obj ->
                    val (position, scale) = worldTransform(obj)
                    // A conservative spherical half-extent keeps cubes, spheres and
                    // scaled primitives inside the view even when the camera is oblique.
                    val halfExtent = sqrt(
                        scale.x * scale.x + scale.y * scale.y + scale.z * scale.z
                    ).coerceAtLeast(0.15f) * 0.58f
                    Triple(position, halfExtent, obj)
                }
                val minX = bounds.minOf { it.first.x - it.second }
                val minY = bounds.minOf { it.first.y - it.second }
                val minZ = bounds.minOf { it.first.z - it.second }
                val maxX = bounds.maxOf { it.first.x + it.second }
                val maxY = bounds.maxOf { it.first.y + it.second }
                val maxZ = bounds.maxOf { it.first.z + it.second }
                val center = Float3((minX + maxX) * 0.5f, (minY + maxY) * 0.5f, (minZ + maxZ) * 0.5f)
                val radius = sqrt(
                    (maxX - center.x) * (maxX - center.x) +
                    (maxY - center.y) * (maxY - center.y) +
                    (maxZ - center.z) * (maxZ - center.z)
                ).coerceAtLeast(0.75f) * 1.12f
                val aspect = width.toFloat().coerceAtLeast(1f) / height.toFloat().coerceAtLeast(1f)
                val verticalHalfFov = Math.toRadians(30.0)
                val horizontalHalfFov = kotlin.math.atan(kotlin.math.tan(verticalHalfFov) * aspect.toDouble())
                val limitingHalfFov = minOf(verticalHalfFov, horizontalHalfFov).coerceAtLeast(0.05)
                val fitDistance = (radius / kotlin.math.sin(limitingHalfFov)).toFloat() * 1.12f
                if (editorCameraControls) {
                    editorTarget = Vec3(center.x, center.y, center.z)
                    editorDistance = fitDistance.coerceIn(2f, 500f)
                    editorYaw = 0f
                    editorPitch = 18f
                    framedCamera = null
                } else {
                    val distance = fitDistance.coerceIn(2f, 500f)
                    framedCamera = Camera3D(
                        Vec3(center.x, center.y + distance * 0.22f, center.z + distance),
                        Vec3(center.x, center.y, center.z),
                        60f, 0.1f, 2000f
                    )
                }
            }
            lastViewportCommandSequence = frameCommand.third
        }
        val width = width.coerceAtLeast(1)
        val height = height.coerceAtLeast(1)
        glViewport(0, 0, width, height)
        glEnable(GL_LIGHTING)
        glEnable(GL_LIGHT0)
        val quality = QualitySettingsRuntime.current.preset
        val fogEnd = when (quality) {
            "low" -> 65f
            "medium" -> 80f
            "high" -> 90f
            else -> 120f
        }
        glShadeModel(if (quality == "low") GL_FLAT else GL_SMOOTH)
        if (quality == "low") glDisable(GL_FOG) else {
            glEnable(GL_FOG)
            glFogi(GL_FOG_MODE, GL_LINEAR)
            glFogf(GL_FOG_START, 24f)
            glFogf(GL_FOG_END, fogEnd)
        }
        if (quality == "low") {
            glDisable(GL_DITHER)
            glHint(GL_PERSPECTIVE_CORRECTION_HINT, GL_FASTEST)
        } else {
            glEnable(GL_DITHER)
            glHint(GL_PERSPECTIVE_CORRECTION_HINT, if (quality == "ultra" || quality == "high") GL_NICEST else GL_DONT_CARE)
        }
        val sceneSettings = objectScene.settings
        val sky = if (sceneSettings.environmentEnabled) floatArrayOf(sceneSettings.environmentColor.x, sceneSettings.environmentColor.y, sceneSettings.environmentColor.z) else floatArrayOf(0.012f, 0.014f, 0.02f)
        glClearColor(sky[0], sky[1], sky[2], 1f)
        glFogfv(GL_FOG_COLOR, floatBuffer(floatArrayOf(sky[0], sky[1], sky[2], 1f)))
        glLightfv(GL_LIGHT0, GL_AMBIENT, floatBuffer(floatArrayOf(sceneSettings.ambientIntensity, sceneSettings.ambientIntensity, sceneSettings.ambientIntensity, 1f)))
        glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT)
        glPolygonMode(GL_FRONT_AND_BACK, if (debugMode) GL_LINE else GL_FILL)

        glMatrixMode(GL_PROJECTION)
        glLoadIdentity()
        cameraRig.follow(frame)
        val camera = if (editorCameraControls) editorCamera() else framedCamera ?: primarySceneCamera(objectScene) ?: cameraRig.camera
        if (editorCameraControls) lastEditorCamera = camera
        val aspect = width.toDouble() / height.toDouble()
        val halfHeight = kotlin.math.tan(Math.toRadians(camera.fieldOfViewDegrees.toDouble() * 0.5)) * camera.nearPlane
        glFrustum(-halfHeight * aspect, halfHeight * aspect, -halfHeight, halfHeight, camera.nearPlane.toDouble(), camera.farPlane.toDouble())
        glMatrixMode(GL_MODELVIEW)
        glLoadIdentity()
        val dx = camera.target.x - camera.position.x
        val dy = camera.target.y - camera.position.y
        val dz = camera.target.z - camera.position.z
        val horizontal = sqrt(dx * dx + dz * dz).coerceAtLeast(0.0001f)
        val yaw = Math.toDegrees(atan2(dx.toDouble(), (-dz).toDouble())).toFloat()
        val pitch = -Math.toDegrees(atan2(dy.toDouble(), horizontal.toDouble())).toFloat()
        glRotatef(pitch, 1f, 0f, 0f)
        glRotatef(yaw, 0f, 1f, 0f)
        glTranslatef(-camera.position.x, -camera.position.y, -camera.position.z)

        val skyLighting = environmentWorldRuntime.advance(if (paused) 0f else dt)
        gltfRenderer.setSkyLighting(skyLighting)
        if (sceneSettings.environmentEnabled && skyAtmosphere.isAvailable) {
            skyAtmosphere.draw(
                lighting = skyLighting,
                camera = camera,
                viewportWidth = width,
                viewportHeight = height,
                cloudCoverage = environmentWorldRuntime.settings.cloudCoverage,
                timeSeconds = environmentWorldRuntime.elapsedSeconds,
                quality = quality
            )
            // Feed the same astronomical sun/moon directions to scene lighting.
            glLightfv(GL_LIGHT0, GL_POSITION, floatBuffer(floatArrayOf(
                skyLighting.sunDirection.x, skyLighting.sunDirection.y, skyLighting.sunDirection.z, 0f
            )))
            val direct = skyLighting.sunIntensity
            glLightfv(GL_LIGHT0, GL_DIFFUSE, floatBuffer(floatArrayOf(
                1.0f * direct, 0.88f * direct, 0.72f * direct, 1f
            )))
            glLightfv(GL_LIGHT0, GL_AMBIENT, floatBuffer(floatArrayOf(
                0.035f + skyLighting.ambientIntensity * 0.32f,
                0.04f + skyLighting.ambientIntensity * 0.34f,
                0.055f + skyLighting.ambientIntensity * 0.38f, 1f
            )))
            glLightModelfv(GL_LIGHT_MODEL_AMBIENT, floatBuffer(floatArrayOf(
                0.025f + skyLighting.ambientIntensity * 0.18f,
                0.03f + skyLighting.ambientIntensity * 0.19f,
                0.045f + skyLighting.ambientIntensity * 0.22f, 1f
            )))
            glLightfv(GL_LIGHT1, GL_POSITION, floatBuffer(floatArrayOf(
                skyLighting.moonDirection.x, skyLighting.moonDirection.y, skyLighting.moonDirection.z, 0f
            )))
            glLightfv(GL_LIGHT1, GL_DIFFUSE, floatBuffer(floatArrayOf(
                0.34f * skyLighting.moonIntensity, 0.42f * skyLighting.moonIntensity,
                0.62f * skyLighting.moonIntensity, 1f
            )))
            val twilight = (1f - kotlin.math.abs(skyLighting.sunDirection.y) / 0.22f).coerceIn(0f, 1f)
            glLightfv(GL_LIGHT2, GL_POSITION, floatBuffer(floatArrayOf(
                -skyLighting.sunDirection.x, skyLighting.sunDirection.y,
                -skyLighting.sunDirection.z, 0f
            )))
            glLightfv(GL_LIGHT2, GL_DIFFUSE, floatBuffer(floatArrayOf(
                0.58f * twilight, 0.34f * twilight, 0.20f * twilight, 1f
            )))
            glLightfv(GL_LIGHT2, GL_SPECULAR, floatBuffer(floatArrayOf(
                0.62f * twilight, 0.40f * twilight, 0.24f * twilight, 1f
            )))
            glFogfv(GL_FOG_COLOR, floatBuffer(floatArrayOf(
                skyLighting.skyHorizonColor.x, skyLighting.skyHorizonColor.y,
                skyLighting.skyHorizonColor.z, 1f
            )))
        }

        drawSceneGrid(objectScene.settings)
        if (!sceneOnly) drawSceneBase(scene, spec)
        drawGameObjectScene(objectScene, elapsedSeconds, simulationDt, if (editorCameraControls) dt else simulationDt)
        importedModel.get()?.let { gltfRenderer.draw(it, elapsedSeconds) }
        if (!sceneOnly) {
        val player = frame.player
        val playerX = player.position.x
        val playerY = player.position.y + animated.position.y
        generatedCharacterModel.get()?.let { character ->
            glPushMatrix()
            glTranslatef(playerX, playerY + if (player.isSliding) 0.22f else 0f, 0f)
            glRotatef(animated.rotationDegrees.z, 0f, 0f, 1f)
            if (player.isSliding) glScalef(1.0f, 0.62f, 1.0f)
            glEnable(GL_LIGHTING)
            glEnable(GL_LIGHT0)
            gltfRenderer.draw(character, elapsedSeconds)
            glPopMatrix()
        }

        frame.entities.forEach { entity ->
            val x = (entity.lane - (spec.laneCount - 1) / 2f) * 2.5f
            when (entity.type) {
                WorldEntityType.BARRIER -> {
                    setMaterial(themeMaterial(spec.theme, "barrier"))
                    drawBoxAt(x, entity.height * 0.5f, entity.z, entity.width * 0.5f, entity.height * 0.5f, entity.depth * 0.5f)
                    setMaterial(Material3D("warning stripe", Vec3(1f, 0.78f, 0.12f), metallic = 0.1f, roughness = 0.38f))
                    drawBoxAt(x, entity.height * 0.72f, entity.z - entity.depth * 0.52f, entity.width * 0.46f, 0.07f, 0.035f)
                }
                WorldEntityType.TRAIN -> {
                    setMaterial(Material3D("train enamel", Vec3(0.11f, 0.34f, 0.72f), metallic = 0.72f, roughness = 0.2f))
                    drawBoxAt(x, entity.height * 0.5f, entity.z, entity.width * 0.5f, entity.height * 0.5f, entity.depth * 0.5f)
                    setMaterial(Material3D("train windows", Vec3(0.18f, 0.72f, 0.94f), metallic = 0.5f, roughness = 0.12f, emissive = Vec3(0.05f, 0.2f, 0.3f)))
                    drawBoxAt(x, entity.height * 0.72f, entity.z - entity.depth * 0.51f, entity.width * 0.34f, 0.25f, 0.035f)
                }
                WorldEntityType.TUNNEL -> {
                    setMaterial(Material3D("tunnel composite", Vec3(0.32f, 0.22f, 0.55f), metallic = 0.4f, roughness = 0.3f))
                    drawBoxAt(x, entity.height, entity.z, entity.width * 0.5f, 0.12f, entity.depth * 0.5f)
                    drawBoxAt(x - entity.width * 0.48f, entity.height * 0.5f, entity.z, 0.1f, entity.height * 0.5f, entity.depth * 0.5f)
                    drawBoxAt(x + entity.width * 0.48f, entity.height * 0.5f, entity.z, 0.1f, entity.height * 0.5f, entity.depth * 0.5f)
                }
                WorldEntityType.COIN -> {
                    setMaterial(Material3D("gold coin", Vec3(1f, 0.68f, 0.08f), metallic = 0.92f, roughness = 0.16f, emissive = Vec3(0.25f, 0.12f, 0.015f)))
                    glPushMatrix()
                    glTranslatef(x, 0.9f, entity.z)
                    glRotatef((elapsedSeconds * 110f) % 360f, 0f, 1f, 0f)
                    drawCoin(0.22f)
                    glPopMatrix()
                }
            }
        }
        if (frame.coins > lastCoinCount) particles.burst(Vec3(playerX, 1.3f, -0.2f), 18 * (frame.coins - lastCoinCount))
        lastCoinCount = frame.coins
        particles.update(simulationDt).forEach { particle ->
            val alpha = (1f - particle.ageSeconds / particle.lifetimeSeconds).coerceIn(0f, 1f)
            setMaterial(Material3D("particle", Vec3(1f, 0.68f, 0.16f) * alpha, emissive = Vec3(0.3f, 0.12f, 0.02f) * alpha))
            drawBoxAt(particle.position.x, particle.position.y, particle.position.z, 0.035f, 0.035f, 0.035f)
        }
        glDisable(GL_LIGHTING)
        glDisable(GL_FOG)
        glPolygonMode(GL_FRONT_AND_BACK, GL_FILL)
        }
        val glErrors = mutableListOf<Int>()
        repeat(16) {
            val error = runCatching { glGetError() }.getOrDefault(GL_NO_ERROR)
            if (error == GL_NO_ERROR) return@repeat
            glErrors += error
        }
        RenderDiagnosticsRuntime.capture(
            frameNumber = frameCounter.toLong(),
            frameTimeMillis = dt * 1000f,
            fps = smoothedFps,
            width = width,
            height = height,
            depthTest = glIsEnabled(GL_DEPTH_TEST),
            lighting = glIsEnabled(GL_LIGHTING),
            fog = glIsEnabled(GL_FOG),
            blending = glIsEnabled(GL_BLEND),
            culling = glIsEnabled(GL_CULL_FACE),
            texturing = glIsEnabled(GL_TEXTURE_2D),
            scene = objectScene,
            errors = glErrors
        )
        swapBuffers()
        renderFailure.set(null)
    }


    private fun primarySceneCamera(document: GameObjectSceneDocument): Camera3D? {
        val obj = document.objects.firstOrNull { it.active && it.camera?.primary == true } ?: return null
        val p = obj.transform.position; val r = obj.transform.rotationDegrees
        val yaw = Math.toRadians(r.y.toDouble()); val pitch = Math.toRadians(r.x.toDouble())
        val forward = Vec3((kotlin.math.sin(yaw)*kotlin.math.cos(pitch)).toFloat(), (-kotlin.math.sin(pitch)).toFloat(), (-kotlin.math.cos(yaw)*kotlin.math.cos(pitch)).toFloat())
        val c = obj.camera!!
        return Camera3D(Vec3(p.x,p.y,p.z), Vec3(p.x,p.y,p.z)+forward*10f, c.fieldOfViewDegrees,c.nearPlane,c.farPlane)
    }

    private fun drawSceneGrid(settings: SceneSettings) {
        if (!settings.gridVisible) return
        val extent = settings.gridExtent
        val step = settings.gridSize
        val span = extent * step
        glDisable(GL_LIGHTING)
        glColor4f(0.32f, 0.38f, 0.48f, 0.62f)
        glBegin(GL_LINES)
        for (i in -extent..extent) {
            val p = i * step
            glVertex3f(p, 0.002f, -span); glVertex3f(p, 0.002f, span)
            glVertex3f(-span, 0.002f, p); glVertex3f(span, 0.002f, p)
        }
        glEnd()
        glEnable(GL_LIGHTING)
    }

    private fun drawGameObjectScene(document: GameObjectSceneDocument, elapsed: Float, deltaSeconds: Float, hairDeltaSeconds: Float = deltaSeconds) {
        val baseRuntimeDocument = sceneRuntime.update(document, deltaSeconds)
        val runtimeDocument = gameplayScriptEventBridge.update(baseRuntimeDocument, deltaSeconds)
        runtimeDocument.objects.forEach { obj ->
            val cloth = obj.clothSimulation
            val garment = obj.garment
            val restMesh = obj.editableMesh
            if (obj.active && cloth?.enabled == true && garment != null && restMesh != null) {
                val geometryHash = 31 * restMesh.vertices.hashCode() + restMesh.indices.hashCode()
                val existingCloth = clothSimulationStates[obj.id]
                val clothState = if (existingCloth == null || existingCloth.first != geometryHash) {
                    ClothSimulation.createState(restMesh, cloth.settings, garment.pattern).also { clothSimulationStates[obj.id] = geometryHash to it }
                } else existingCloth.second
                val skinBinding = obj.garmentSkinning
                val boundCharacter = skinBinding?.let { binding ->
                    runtimeDocument.objects.firstOrNull { it.id == binding.characterId && it.active && it.autoRig != null }
                }
                if (skinBinding != null && boundCharacter?.autoRig != null) {
                    val posedGarment = GarmentSkinning.deform(
                        restMesh, skinBinding, boundCharacter.autoRig!!, obj.transform, boundCharacter.transform
                    )
                    ClothSimulation.applySkinningPose(clothState, posedGarment)
                }
                val body = runtimeDocument.objects.asSequence()
                    .filter { it.active && it.type == GameObjectType.CHARACTER && it.editableMesh != null && it.id != obj.id }
                    .minByOrNull { candidate ->
                        val dx = candidate.transform.position.x - obj.transform.position.x
                        val dy = candidate.transform.position.y - obj.transform.position.y
                        val dz = candidate.transform.position.z - obj.transform.position.z
                        dx * dx + dy * dy + dz * dz
                    }
                val bodyCollider = body?.let { character ->
                    val bodyMesh = deformObjectMesh(character, character.editableMesh!!)
                    val cacheKey = character.id + ":" + obj.id + ":" + character.transform.hashCode() + ":" + obj.transform.hashCode()
                    clothBodyColliderCache[cacheKey]?.takeIf { it.first == bodyMesh.hashCode() }?.second ?: run {
                        val localBody = meshInObjectSpace(bodyMesh, character.transform, obj.transform)
                        ClothSimulation.createBodyCollider(localBody).also { clothBodyColliderCache[cacheKey] = bodyMesh.hashCode() to it }
                    }
                }
                val frame = ClothSimulation.step(restMesh, clothState, hairDeltaSeconds, garment.pattern, cloth.settings, -obj.transform.position.y, garment.shape, bodyCollider)
                clothSimulationFrames[obj.id] = frame
            } else {
                clothSimulationStates.remove(obj.id)
                clothSimulationFrames.remove(obj.id)
            }
            val groom = obj.hairGroom
            if (obj.type == GameObjectType.CHARACTER && groom != null && groom.visible && hairDynamicsSettings.enabled) {
                val guideHash = groom.guides.hashCode()
                val existing = hairDynamicsStates[obj.id]
                val initial = if (existing == null || existing.first != guideHash) HairDynamics.createState(groom.guides) else existing.second
                val surface = hairCollisionTriangles(obj)
                val frame = HairAdvancedSimulation.step(initial,groom.guides,hairDeltaSeconds,hairDynamicsSettings,hairAdvancedSettings,surface)
                hairDynamicsStates[obj.id] = guideHash to frame.simulation
                hairAdvancedFrames[obj.id] = frame
            } else if (groom == null || !hairDynamicsSettings.enabled) {
                hairDynamicsStates.remove(obj.id)
                hairAdvancedFrames.remove(obj.id)
            }
        }
        val activeAudioIds = runtimeDocument.objects.filter { it.active && it.audioSource?.enabled == true }.map { it.id }.toSet()
        audioClips.keys.filter { it !in activeAudioIds }.toList().forEach { id -> audioClips.remove(id)?.let { runCatching { it.stop(); it.close() } }; startedAudioSources.remove(id); suppressedAudioSources.remove(id) }
        val audioSettings = AudioSettingsRuntime.current
        if (!audioSettings.enabled) {
            audioClips.values.forEach { clip -> runCatching { clip.stop() } }
        }
        val audioCommand = latestAudioCommand.get()
        if (audioCommand != null && audioCommand.third != lastAudioCommandSequence) {
            val target = runtimeDocument.objects.firstOrNull { it.id == audioCommand.first && it.active && it.audioSource?.enabled == true }
            if (target != null) {
                when (audioCommand.second) {
                    "PLAY" -> runCatching {
                        if (!AudioSettingsRuntime.current.enabled) error("Audio is disabled in Audio Settings.")
                        audioClips.remove(target.id)?.let { it.stop(); it.close() }
                        val settings = target.audioSource!!
                        require(settings.filePath.isNotBlank()) { "Set an audio file path before playback." }
                        val clip = AudioSystem.getClip()
                        AudioSystem.getAudioInputStream(File(settings.filePath)).use { stream -> clip.open(stream) }
                        audioClips[target.id] = clip
                        (clip.getControl(FloatControl.Type.MASTER_GAIN) as? FloatControl)?.let { control ->
                            val effectiveVolume = settings.volume * AudioSettingsRuntime.current.masterVolume
                            control.value = if (effectiveVolume <= 0f) control.minimum else (20f * kotlin.math.log10(effectiveVolume)).coerceIn(control.minimum, control.maximum)
                        }
                        if (settings.loop) clip.loop(Clip.LOOP_CONTINUOUSLY) else clip.start()
                        startedAudioSources += target.id
                        suppressedAudioSources.remove(target.id)
                    }
                    "STOP" -> {
                        audioClips.remove(target.id)?.let { it.stop(); it.close() }
                        startedAudioSources.remove(target.id)
                        suppressedAudioSources.add(target.id)
                    }
                }
            }
            lastAudioCommandSequence = audioCommand.third
        }
        if (!paused && simulationEnabled) {
        if (audioSettings.enabled) runtimeDocument.objects.filter { obj -> obj.active && obj.audioSource?.let { audio -> audio.enabled && audio.playOnStart } == true && obj.id !in suppressedAudioSources }.forEach { obj ->
            val audio = obj.audioSource!!
            if (obj.id !in startedAudioSources && audio.filePath.isNotBlank()) runCatching {
                val clip = AudioSystem.getClip()
                AudioSystem.getAudioInputStream(File(audio.filePath)).use { stream -> clip.open(stream) }
                audioClips[obj.id] = clip
                (clip.getControl(FloatControl.Type.MASTER_GAIN) as? FloatControl)?.let { control ->
                    val effectiveVolume = audio.volume * AudioSettingsRuntime.current.masterVolume
                    control.value = if (effectiveVolume <= 0f) control.minimum else (20f * kotlin.math.log10(effectiveVolume)).coerceIn(control.minimum, control.maximum)
                }
                if (audio.loop) clip.loop(Clip.LOOP_CONTINUOUSLY) else clip.start()
                startedAudioSources += obj.id
            }
        }
        if (audioSettings.enabled) {
            runtimeDocument.objects.filter { it.active && it.audioSource?.enabled == true }.forEach { obj ->
                val audio = obj.audioSource!!
                audioClips[obj.id]?.let { clip -> runCatching {
                    (clip.getControl(FloatControl.Type.MASTER_GAIN) as? FloatControl)?.let { control ->
                        val effectiveVolume = audio.volume * AudioSettingsRuntime.current.masterVolume
                        control.value = if (effectiveVolume <= 0f) control.minimum else (20f * kotlin.math.log10(effectiveVolume)).coerceIn(control.minimum, control.maximum)
                    }
                    if (!paused && simulationEnabled && !clip.isRunning && clip.framePosition < clip.frameLength) clip.start()
                } }
            }
        }
        }
        val activeParticleIds = runtimeDocument.objects.filter { it.type == GameObjectType.PARTICLE_SYSTEM }.map { it.id }.toSet()
        sceneParticleEmitters.keys.retainAll(activeParticleIds)
        sceneParticleEmitterSettings.keys.retainAll(activeParticleIds)
        sceneParticleEmission.keys.retainAll(activeParticleIds)
        val characterIds = runtimeDocument.objects.filter { it.type == GameObjectType.CHARACTER }.map { it.id }.toSet()
        characterControllers.keys.retainAll(characterIds)
        characterControllerSettings.keys.retainAll(characterIds)
        val command = latestCharacterCommand.get()
        if (command != null && command.third != lastCharacterCommandSequence) {
            val target = runtimeDocument.objects.firstOrNull { it.id == command.first && it.type == GameObjectType.CHARACTER }
            if (target != null) {
                val bootCondition = target.infantryEquipment?.items?.firstOrNull { it.kind == InfantryEquipmentKind.BOOTS && !it.broken }?.condition ?: 0f
                val controller = characterController(target.id, target.character!!, 1f + 0.12f * bootCondition)
                when (command.second) {
                    "LEFT" -> controller.move(-1f, 0f)
                    "RIGHT" -> controller.move(1f, 0f)
                    "FORWARD" -> controller.move(0f, -1f)
                    "BACK" -> controller.move(0f, 1f)
                    "JUMP" -> controller.jump()
                    "RESET" -> controller.reset()
                }
            }
            lastCharacterCommandSequence = command.third
        }
        val children = runtimeDocument.objects.filter { it.parentId != null }.groupBy { it.parentId }
        // Configure every active scene light, bounded by the OpenGL context's
        // actual hardware limit. This makes added lights affect rendered geometry,
        // rather than merely displaying a decorative gizmo.
        val hardwareLightLimit = glGetInteger(GL_MAX_LIGHTS).coerceAtLeast(1)
        val activeLights = runtimeDocument.objects.filter { it.active && it.light?.enabled == true }.take(hardwareLightLimit)
        activeLights.forEachIndexed { index, obj ->
            val slot = GL_LIGHT0 + index
            val light = obj.light!!
            val p = obj.transform.position
            val rotation = obj.transform.rotationDegrees
            val yaw = Math.toRadians(rotation.y.toDouble())
            val pitch = Math.toRadians(rotation.x.toDouble())
            val direction = floatArrayOf(
                (kotlin.math.sin(yaw) * kotlin.math.cos(pitch)).toFloat(),
                (-kotlin.math.sin(pitch)).toFloat(),
                (-kotlin.math.cos(yaw) * kotlin.math.cos(pitch)).toFloat()
            )
            val directional = light.kind == "DIRECTIONAL"
            glEnable(GL_LIGHTING); glEnable(slot)
            glLightfv(slot, GL_POSITION, floatBuffer(if (directional) floatArrayOf(direction[0], direction[1], direction[2], 0f) else floatArrayOf(p.x,p.y,p.z,1f)))
            glLightfv(slot, GL_DIFFUSE, floatBuffer(floatArrayOf(light.color.x*light.intensity,light.color.y*light.intensity,light.color.z*light.intensity,1f)))
            glLightfv(slot, GL_SPECULAR, floatBuffer(floatArrayOf(light.color.x*light.intensity,light.color.y*light.intensity,light.color.z*light.intensity,1f)))
            glLightfv(slot, GL_SPOT_DIRECTION, floatBuffer(direction))
            glLightf(slot, GL_SPOT_CUTOFF, if (light.kind == "SPOT") light.spotAngleDegrees.coerceIn(1f, 90f) else 180f)
            glLightf(slot, GL_SPOT_EXPONENT, 12f)
            glLightf(slot, GL_CONSTANT_ATTENUATION, 1f)
            glLightf(slot, GL_LINEAR_ATTENUATION, if (directional) 0f else 2f / light.range)
            glLightf(slot, GL_QUADRATIC_ATTENUATION, if (directional) 0f else 0.02f / (light.range * light.range))
        }
        for (index in activeLights.size until hardwareLightLimit) glDisable(GL_LIGHT0 + index)
        fun drawObject(obj: GameObject) {
            if (!obj.active) return
            val t=obj.transform
            glPushMatrix()
            val wa=obj.weaponAttachment
            val aa=obj.accessory?.takeIf{it.characterId!=null}
            val characterId=wa?.characterId?:aa?.characterId
            if(characterId!=null){
                val boneName=wa?.boneName?:aa!!.boneName
                val anchorTail=wa?.anchorAtTail?:aa!!.anchorAtTail
                val offset=wa?.offset?:aa!!.offset
                val rotation=wa?.rotationDegrees?:aa!!.rotationDegrees
                val rig=runtimeDocument.objects.firstOrNull{it.id==characterId}?.autoRig
                val index=rig?.bones?.indexOfFirst{it.name.equals(boneName,true)}?:-1
                if(rig!=null&&index>=0){
                    val head=AutoRigging.posedHead(rig,index);val tail=AutoRigging.posedTail(rig,index)
                    val anchor=if(anchorTail)tail else head
                    val dx=tail.x-head.x;val dy=tail.y-head.y;val dz=tail.z-head.z
                    val len=kotlin.math.sqrt(dx*dx+dy*dy+dz*dz).coerceAtLeast(.00001f)
                    val ax=dz/len;val az=-dx/len;val al=kotlin.math.sqrt(ax*ax+az*az)
                    glTranslatef(anchor.x,anchor.y,anchor.z)
                    if(al>.00001f){val angle=Math.toDegrees(kotlin.math.acos((dy/len).coerceIn(-1f,1f).toDouble())).toFloat();glRotatef(angle,ax/al,0f,az/al)}
                    else if(dy<0f)glRotatef(180f,1f,0f,0f)
                    glTranslatef(offset.x,offset.y,offset.z)
                    glRotatef(rotation.x,1f,0f,0f);glRotatef(rotation.y,0f,1f,0f);glRotatef(rotation.z,0f,0f,1f)
                }
            }
            glTranslatef(t.position.x,t.position.y,t.position.z)
            glRotatef(t.rotationDegrees.x,1f,0f,0f); glRotatef(t.rotationDegrees.y,0f,1f,0f); glRotatef(t.rotationDegrees.z,0f,0f,1f)
            if (wa != null) {
                val recoil = WeaponFeedbackRuntime.recoilFor(wa.characterId ?: "")
                glTranslatef(0f, 0f, -recoil * 0.12f)
                glRotatef(recoil * 8f, 1f, 0f, 0f)
            }
            glScalef(t.scale.x,t.scale.y,t.scale.z)
            obj.vehicle?.let { vehicle ->
                val assetOffset = vehicle.assetOffset
                val assetRotation = vehicle.assetRotationDegrees
                fun drawVehicleAsset(path: String?) {
                    if (path.isNullOrBlank()) return
                    glPushMatrix()
                    try {
                        glTranslatef(assetOffset.x, assetOffset.y, assetOffset.z)
                        glRotatef(assetRotation.x, 1f, 0f, 0f)
                        glRotatef(assetRotation.y, 0f, 1f, 0f)
                        glRotatef(assetRotation.z, 0f, 0f, 1f)
                        glScalef(vehicle.assetScale, vehicle.assetScale, vehicle.assetScale)
                        val file = File(path).canonicalFile
                        require(file.isFile && file.canRead()) { "Vehicle model asset is missing or unreadable: $path" }
                        val stamp = file.lastModified() xor file.length()
                        val model = vehicleModelCache[file.path]?.takeIf { it.first == stamp }?.second ?: run {
                            val base = file.parentFile.canonicalFile
                            val loaded = GltfImporter.load(file.readBytes()) { uri ->
                                val resource = File(base, uri).canonicalFile
                                require(resource.toPath().startsWith(base.toPath())) { "External glTF resource escapes the model directory." }
                                resource.takeIf { it.isFile }?.readBytes()
                            }
                            vehicleModelCache[file.path] = stamp to loaded
                            loaded
                        }
                        gltfRenderer.draw(model, elapsed)
                    } finally {
                        glPopMatrix()
                    }
                }
                drawVehicleAsset(vehicle.exteriorModelPath)
                drawVehicleAsset(vehicle.interiorModelPath)
            }
            // Mesh drawing requires a real Mesh Renderer component that is enabled.
            // Camera, light and particle-system gizmos have their own rendering paths.
            if ((obj.mesh != null && obj.meshRenderer?.enabled == true) ||
                obj.type in setOf(GameObjectType.CAMERA, GameObjectType.LIGHT, GameObjectType.PARTICLE_SYSTEM) || obj.light != null) {
                when(obj.type) {
                GameObjectType.CUBE,GameObjectType.SPHERE,GameObjectType.PLANE,GameObjectType.CYLINDER,GameObjectType.CAPSULE -> {
                    val m=obj.mesh!!; val filter=obj.meshFilter; val material=obj.material; if(filter?.visible != false) { setMaterial(Material3D(obj.name,Vec3(material?.color?.x ?: m.color.x,material?.color?.y ?: m.color.y,material?.color?.z ?: m.color.z),metallic=material?.metallic ?: 0f,roughness=material?.roughness ?: .65f,emissive=material?.emissive?.let { Vec3(it.x,it.y,it.z) } ?: Vec3())); val clothMesh = clothSimulationFrames[obj.id]?.mesh
                    if (clothMesh != null) {
                        drawEditableMesh(clothMesh)
                    } else if (!drawSubdivisionPreview(obj, runtimeDocument.objects)) {
                        val source = obj.editableMesh
                        if (source != null) {
                            val deformed = deformObjectMesh(obj, source, runtimeDocument.objects)
                            if (!drawCharacterMaterialSet(obj.characterMaterialSet, deformed, elapsed)) {
                                drawEditableMesh(deformed)
                            }
                        } else drawPrimitive(filter?.primitive ?: m.primitive)
                    } }
                }
                GameObjectType.TERRAIN -> { val m=obj.mesh!!; val material=obj.material; if(obj.meshFilter?.visible != false) { setMaterial(Material3D(obj.name,Vec3(material?.color?.x ?: m.color.x,material?.color?.y ?: m.color.y,material?.color?.z ?: m.color.z),metallic=material?.metallic ?: 0f,roughness=material?.roughness ?: .95f,emissive=material?.emissive?.let { Vec3(it.x,it.y,it.z) } ?: Vec3())); val source=obj.editableMesh; if(source != null) drawEditableMesh(deformObjectMesh(obj, source)) else drawTerrain(obj.terrain!!) } }
                GameObjectType.CHARACTER -> {
                    if (obj.meshFilter?.visible != false) {
                        val m = obj.mesh!!
                        val settings = obj.character!!
                        val bootCondition = obj.infantryEquipment?.items?.firstOrNull { it.kind == InfantryEquipmentKind.BOOTS && !it.broken }?.condition ?: 0f
                        val controller = characterController(obj.id, settings, 1f + 0.12f * bootCondition)
                        val motion = controller.update(deltaSeconds)
                        glTranslatef(motion.position.x, motion.position.y, motion.position.z)
                        setMaterial(Material3D(obj.name, Vec3(obj.material?.color?.x ?: m.color.x,obj.material?.color?.y ?: m.color.y,obj.material?.color?.z ?: m.color.z), metallic=obj.material?.metallic ?: 0f, roughness=obj.material?.roughness ?: .65f))
                        if (drawSubdivisionPreview(obj)) {
                            Unit
                        } else if (obj.editableMesh != null) {
                            val source = obj.editableMesh!!
                            val deformed = deformObjectMesh(obj, source)
                            if (!drawCharacterMaterialSet(obj.characterMaterialSet, deformed, elapsed)) drawEditableMesh(deformed)
                        } else {
                            val radius = settings.radius
                            val halfCylinder = (settings.height * 0.5f - radius).coerceAtLeast(0.05f)
                            drawCapsule(radius, halfCylinder)
                            setMaterial(Material3D("character head", Vec3(.88f,.66f,.48f)))
                            glPushMatrix()
                            glTranslatef(0f, settings.height * 0.5f - radius * 0.2f, 0f)
                            drawSphere(radius * 0.65f)
                            glPopMatrix()
                        }
                    }
                }
                GameObjectType.CAMERA -> drawCameraGizmo(obj.camera!!)
                GameObjectType.LIGHT -> if (!obj.name.startsWith("runtime-headlamp-")) drawLightGizmo(obj.light!!)
                GameObjectType.PARTICLE_SYSTEM -> {
                    val settings = obj.particleSystem!!
                    val emitter = particleEmitter(obj.id, settings)
                    val accumulated = (sceneParticleEmission[obj.id] ?: 0f) + settings.emissionRate * deltaSeconds
                    val emissionCount = accumulated.toInt()
                    sceneParticleEmission[obj.id] = accumulated - emissionCount
                    if (emissionCount > 0) emitter.burst(Vec3(), emissionCount)
                    val particleColor = obj.material?.color ?: Float3(1f, .58f, .12f)
                    val particleEmission = obj.material?.emissive ?: Float3(.28f, .12f, .02f)
                    setMaterial(Material3D("particle preview", Vec3(particleColor.x, particleColor.y, particleColor.z), roughness = obj.material?.roughness ?: .35f, emissive = Vec3(particleEmission.x, particleEmission.y, particleEmission.z)))
                    emitter.update(deltaSeconds).forEach { particle ->
                        glPushMatrix()
                        glTranslatef(particle.position.x, particle.position.y, particle.position.z)
                        drawSphere(.035f)
                        glPopMatrix()
                    }
                }
                GameObjectType.EMPTY,GameObjectType.EMPTY_PARENT -> Unit
            }
                if (obj.light != null && obj.type != GameObjectType.LIGHT && !obj.name.startsWith("runtime-headlamp-")) drawLightGizmo(obj.light!!)
            }
            if (obj.type == GameObjectType.CHARACTER && obj.hairGroom?.visible == true) {
                val groom = obj.hairGroom!!
                if (groom.guides.isNotEmpty()) {
                    val dynamicState = hairDynamicsStates[obj.id]?.takeIf { it.first == groom.guides.hashCode() }?.second
                    val paths=dynamicState?.let(HairDynamics::paths).orEmpty()
                    val renderSettings=wetHairSettings(groom.settings)
                    val cameraPosition=lastEditorCamera?.position
                    val objectPosition=obj.transform.position
                    val cameraDistance=if(cameraPosition==null) 0f else sqrt((cameraPosition.x-objectPosition.x)*(cameraPosition.x-objectPosition.x)+(cameraPosition.y-objectPosition.y)*(cameraPosition.y-objectPosition.y)+(cameraPosition.z-objectPosition.z)*(cameraPosition.z-objectPosition.z))
                    val lod=HairLodSystem.build(groom.guides,renderSettings,cameraDistance,paths)
                    val primitive=lod.primitive
                    if(primitive!=null) {
                        val meshKey=31*groom.hashCode()+(dynamicState?.hashCode()?:0)+renderSettings.hashCode()+lod.mode.hashCode()
                        val cached=hairGroomMeshCache[obj.id]?.takeIf { it.first==meshKey }?.second ?: primitive.also { hairGroomMeshCache[obj.id]=meshKey to it }
                        drawHairGroomMesh(cached,renderSettings)
                    }
                }
            }
            if (editorCameraControls && obj.id == selectedMeshObjectId) drawHairGuideOverlay(obj)
            if (editorCameraControls && obj.id == selectedMeshObjectId) obj.autoRig?.let(::drawSkeletonGizmo)
            if (editorCameraControls && obj.id == selectedMeshObjectId) drawMeshSelectionOverlay(obj)
            obj.collider?.takeIf { it.enabled && it.showGizmo }?.let(::drawColliderGizmo)
            // An authored exterior glTF replaces the low-detail procedural child graph.
            if (obj.vehicle?.exteriorModelPath.isNullOrBlank()) {
                children[obj.id].orEmpty().forEach(::drawObject)
            }
            glPopMatrix()
        }
        runtimeDocument.objects.filter { it.parentId==null }.forEach(::drawObject)
        WeaponFeedbackRuntime.tickAndRender(deltaSeconds)
    }

    /** Visualizes the actual light type, direction, range and spot cone in local space. */
    private fun drawLightGizmo(light: LightComponent) {
        glDisable(GL_LIGHTING)
        glLineWidth(1.5f)
        glColor3f(if (light.enabled) light.color.x.coerceIn(0f,1f) else .35f, if (light.enabled) light.color.y.coerceIn(0f,1f) else .35f, if (light.enabled) light.color.z.coerceIn(0f,1f) else .35f)
        when (light.kind) {
            "POINT" -> {
                glBegin(GL_LINES)
                for (axis in 0..2) {
                    val d = when(axis) { 0 -> floatArrayOf(.22f,0f,0f); 1 -> floatArrayOf(0f,.22f,0f); else -> floatArrayOf(0f,0f,.22f) }
                    glVertex3f(-d[0],-d[1],-d[2]); glVertex3f(d[0],d[1],d[2])
                    glVertex3f(0f,0f,0f); glVertex3f(d[0]*2.2f,d[1]*2.2f,d[2]*2.2f)
                }
                glEnd()
                drawSphere(.075f)
            }
            "SPOT" -> {
                val length = light.range.coerceAtMost(4f).coerceAtLeast(.25f)
                val radius = kotlin.math.tan(Math.toRadians(light.spotAngleDegrees.toDouble() * .5)).toFloat() * length
                glBegin(GL_LINES)
                for (i in 0 until 24) {
                    val a = Math.PI * 2.0 * i / 24.0
                    val x = kotlin.math.cos(a).toFloat() * radius
                    val y = kotlin.math.sin(a).toFloat() * radius
                    val next = Math.PI * 2.0 * (i + 1) / 24.0
                    val nx = kotlin.math.cos(next).toFloat() * radius
                    val ny = kotlin.math.sin(next).toFloat() * radius
                    glVertex3f(x,y,-length); glVertex3f(nx,ny,-length)
                    if (i % 6 == 0) { glVertex3f(0f,0f,0f); glVertex3f(x,y,-length) }
                }
                glEnd()
                drawSphere(.075f)
            }
            else -> {
                glBegin(GL_LINES)
                glVertex3f(0f,0f,0f); glVertex3f(0f,0f,-.9f)
                glVertex3f(0f,0f,-.9f); glVertex3f(-.12f,.1f,-.68f)
                glVertex3f(0f,0f,-.9f); glVertex3f(.12f,.1f,-.68f)
                glEnd()
                drawSphere(.075f)
            }
        }
        glLineWidth(1f)
        glEnable(GL_LIGHTING)
    }

    /** Draws the collider's actual configured bounds as an editor-only wireframe. */
    private fun drawColliderGizmo(collider: ColliderComponent) {
        glDisable(GL_LIGHTING)
        glLineWidth(1.6f)
        glColor3f(0.18f, 0.95f, 0.52f)
        when (collider.shape) {
            ColliderShape.BOX -> {
                val x = 0.5f; val y = 0.5f; val z = 0.5f
                val corners = arrayOf(
                    floatArrayOf(-x,-y,-z), floatArrayOf(x,-y,-z), floatArrayOf(x,y,-z), floatArrayOf(-x,y,-z),
                    floatArrayOf(-x,-y,z), floatArrayOf(x,-y,z), floatArrayOf(x,y,z), floatArrayOf(-x,y,z)
                )
                val edges = arrayOf(0 to 1, 1 to 2, 2 to 3, 3 to 0, 4 to 5, 5 to 6, 6 to 7, 7 to 4, 0 to 4, 1 to 5, 2 to 6, 3 to 7)
                glBegin(GL_LINES)
                edges.forEach { (a,b) -> glVertex3f(corners[a][0],corners[a][1],corners[a][2]); glVertex3f(corners[b][0],corners[b][1],corners[b][2]) }
                glEnd()
            }
            ColliderShape.SPHERE -> {
                for (plane in 0..2) {
                    glBegin(GL_LINE_LOOP)
                    for (i in 0 until 48) {
                        val angle = i * Math.PI * 2.0 / 48.0
                        val a = (kotlin.math.cos(angle) * collider.radius).toFloat()
                        val b = (kotlin.math.sin(angle) * collider.radius).toFloat()
                        when (plane) {
                            0 -> glVertex3f(a,b,0f)
                            1 -> glVertex3f(a,0f,b)
                            else -> glVertex3f(0f,a,b)
                        }
                    }
                    glEnd()
                }
            }
            ColliderShape.CAPSULE -> {
                val half = (collider.height * 0.5f - collider.radius).coerceAtLeast(0f)
                glBegin(GL_LINES)
                for (i in 0 until 24) {
                    val angle = i * Math.PI * 2.0 / 24.0
                    val x = (kotlin.math.cos(angle) * collider.radius).toFloat()
                    val z = (kotlin.math.sin(angle) * collider.radius).toFloat()
                    glVertex3f(x,-half,z); glVertex3f(x,half,z)
                }
                glEnd()
                for (centerY in listOf(-half, half)) {
                    glPushMatrix(); glTranslatef(0f,centerY,0f)
                    for (plane in 0..2) {
                        glBegin(GL_LINE_LOOP)
                        for (i in 0 until 32) {
                            val angle = i * Math.PI * 2.0 / 32.0
                            val a = (kotlin.math.cos(angle) * collider.radius).toFloat()
                            val b = (kotlin.math.sin(angle) * collider.radius).toFloat()
                            when (plane) {
                                0 -> glVertex3f(a,b,0f)
                                1 -> glVertex3f(a,0f,b)
                                else -> glVertex3f(0f,a,b)
                            }
                        }
                        glEnd()
                    }
                    glPopMatrix()
                }
            }
        }
        glLineWidth(1f)
        glEnable(GL_LIGHTING)
    }

    /** Draws the evaluated modifier result while preserving the original control mesh. */
    /** Displays the actual generated bone segments in the selected mesh's local space. */
    private fun drawSkeletonGizmo(rig: AutoRigComponent) {
        glDisable(GL_LIGHTING)
        glLineWidth(3f)
        glBegin(GL_LINES)
        rig.bones.forEachIndexed { index, bone ->
            if (index == selectedBoneIndex) glColor3f(0.15f, 0.95f, 1f) else glColor3f(1f, 0.72f, 0.12f)
            val head = AutoRigging.posedHead(rig, index)
            val tail = AutoRigging.posedTail(rig, index)
            glVertex3f(head.x, head.y, head.z)
            glVertex3f(tail.x, tail.y, tail.z)
        }
        glEnd()
        val activeChain = activeIkChain
        val target = ikTargetLocal
        if (activeChain != null && target != null && selectedMeshObjectId != null) {
            val endIndex = rig.bones.indexOfFirst { it.name.equals(activeChain.third, ignoreCase = true) }
            if (endIndex >= 0) {
                val actual = AutoRigging.posedTail(rig, endIndex)
                glLineWidth(2f)
                glColor3f(1f, 0.78f, 0.12f)
                glBegin(GL_LINES)
                glVertex3f(actual.x, actual.y, actual.z)
                glVertex3f(target.x, target.y, target.z)
                glEnd()
                glColor3f(0.25f, 1f, 0.45f)
                glPointSize(12f)
                glBegin(GL_POINTS)
                glVertex3f(actual.x, actual.y, actual.z)
                glEnd()
                glPushMatrix()
                glTranslatef(target.x, target.y, target.z)
                glColor3f(1f, 0.72f, 0.08f)
                drawSphere(0.095f)
                glLineWidth(2f)
                for (plane in 0..2) {
                    glBegin(GL_LINE_LOOP)
                    for (step in 0 until 40) {
                        val angle = step * Math.PI * 2.0 / 40.0
                        val a = kotlin.math.cos(angle).toFloat() * 0.15f
                        val b = kotlin.math.sin(angle).toFloat() * 0.15f
                        when (plane) {
                            0 -> glVertex3f(a,b,0f)
                            1 -> glVertex3f(a,0f,b)
                            else -> glVertex3f(0f,a,b)
                        }
                    }
                    glEnd()
                }
                glPopMatrix()
                ikPoleLocal?.let { pole ->
                    glPushMatrix()
                    glTranslatef(pole.x,pole.y,pole.z)
                    glColor3f(0.92f,0.2f,0.95f)
                    drawSphere(0.075f)
                    glPopMatrix()
                    glColor3f(0.92f,0.2f,0.95f)
                    glLineWidth(1.5f)
                    glBegin(GL_LINES)
                    val middleIndex=rig.bones.indexOfFirst { it.name.equals(activeChain.second,true) }
                    if(middleIndex>=0) {
                        val middle=AutoRigging.posedTail(rig,middleIndex)
                        glVertex3f(middle.x,middle.y,middle.z)
                        glVertex3f(pole.x,pole.y,pole.z)
                    }
                    glEnd()
                }
                glPointSize(1f)
            }
        }
        activeMultiIkTargets.forEach { request ->
            val endIndex=rig.bones.indexOfFirst { it.name.equals(request.boneNames.last(),true) }
            if(endIndex>=0) {
                val actual=AutoRigging.posedTail(rig,endIndex)
                glColor3f(0.25f,1f,0.45f)
                glPointSize(11f)
                glBegin(GL_POINTS); glVertex3f(actual.x,actual.y,actual.z); glEnd()
            }
            glPushMatrix()
            glTranslatef(request.target.x,request.target.y,request.target.z)
            glColor3f(1f,0.72f,0.08f)
            drawSphere(0.075f)
            glPopMatrix()
            request.poleTarget?.let { pole ->
                glPushMatrix()
                glTranslatef(pole.x,pole.y,pole.z)
                glColor3f(0.92f,0.2f,0.95f)
                drawSphere(0.065f)
                glPopMatrix()
            }
        }
        glPointSize(6f)
        glBegin(GL_POINTS)
        rig.bones.forEachIndexed { index, bone ->
            if (index == selectedBoneIndex) glColor3f(0.15f, 0.95f, 1f) else glColor3f(1f, 0.72f, 0.12f)
            val p = AutoRigging.posedHead(rig, index); glVertex3f(p.x, p.y, p.z)
        }
        glEnd()
        selectedBoneIndex?.takeIf { it in rig.bones.indices }?.let { index ->
            val pivot = AutoRigging.posedHead(rig, index)
            val size = (sqrt((rig.bones[index].tail.x-rig.bones[index].head.x).pow(2) +
                (rig.bones[index].tail.y-rig.bones[index].head.y).pow(2) +
                (rig.bones[index].tail.z-rig.bones[index].head.z).pow(2)) * 0.45f).coerceIn(0.12f, 0.65f)
            if (rigTransformMode.get() == "MOVE") {
                glLineWidth(2.5f)
                glBegin(GL_LINES)
                glColor3f(1f,0.2f,0.2f); glVertex3f(pivot.x,pivot.y,pivot.z); glVertex3f(pivot.x+size,pivot.y,pivot.z)
                glColor3f(0.2f,1f,0.35f); glVertex3f(pivot.x,pivot.y,pivot.z); glVertex3f(pivot.x,pivot.y+size,pivot.z)
                glColor3f(0.2f,0.55f,1f); glVertex3f(pivot.x,pivot.y,pivot.z); glVertex3f(pivot.x,pivot.y,pivot.z+size)
                glEnd()
            } else {
                glLineWidth(2f)
                for (plane in 0..2) {
                    glBegin(GL_LINE_LOOP)
                    glColor3f(0.25f,0.85f,1f)
                    for (step in 0 until 48) {
                        val angle = step * Math.PI * 2.0 / 48.0
                        val c = kotlin.math.cos(angle).toFloat() * size
                        val sn = kotlin.math.sin(angle).toFloat() * size
                        when (plane) {
                            0 -> glVertex3f(pivot.x+c,pivot.y+sn,pivot.z)
                            1 -> glVertex3f(pivot.x+c,pivot.y,pivot.z+sn)
                            else -> glVertex3f(pivot.x,pivot.y+c,pivot.z+sn)
                        }
                    }
                    glEnd()
                }
            }
        }
        glLineWidth(1f)
        glEnable(GL_LIGHTING)
    }


    /** Converts a character's deformed editable surface into the garment object's local space. */
    private fun meshInObjectSpace(mesh: EditableMesh, source: ObjectTransform, target: ObjectTransform): EditableMesh {
        fun rotate(point: Float3, rotation: Float3): Float3 {
            val rx = Math.toRadians(rotation.x.toDouble())
            val ry = Math.toRadians(rotation.y.toDouble())
            val rz = Math.toRadians(rotation.z.toDouble())
            val cx = kotlin.math.cos(rx).toFloat(); val sx = kotlin.math.sin(rx).toFloat()
            val cy = kotlin.math.cos(ry).toFloat(); val sy = kotlin.math.sin(ry).toFloat()
            val cz = kotlin.math.cos(rz).toFloat(); val sz = kotlin.math.sin(rz).toFloat()
            val x1 = point.x
            val y1 = point.y * cx - point.z * sx
            val z1 = point.y * sx + point.z * cx
            val x2 = x1 * cy + z1 * sy
            val y2 = y1
            val z2 = -x1 * sy + z1 * cy
            return Float3(x2 * cz - y2 * sz, x2 * sz + y2 * cz, z2)
        }
        fun inverseRotate(point: Float3, rotation: Float3): Float3 {
            val rz = Math.toRadians(-rotation.z.toDouble())
            val ry = Math.toRadians(-rotation.y.toDouble())
            val rx = Math.toRadians(-rotation.x.toDouble())
            val cz = kotlin.math.cos(rz).toFloat(); val sz = kotlin.math.sin(rz).toFloat()
            val cy = kotlin.math.cos(ry).toFloat(); val sy = kotlin.math.sin(ry).toFloat()
            val cx = kotlin.math.cos(rx).toFloat(); val sx = kotlin.math.sin(rx).toFloat()
            val x1 = point.x * cz - point.y * sz
            val y1 = point.x * sz + point.y * cz
            val z1 = point.z
            val x2 = x1 * cy + z1 * sy
            val y2 = y1
            val z2 = -x1 * sy + z1 * cy
            return Float3(x2, y2 * cx - z2 * sx, y2 * sx + z2 * cx)
        }
        val transformed = mesh.vertices.map { vertex ->
            val scaled = Float3(vertex.x * source.scale.x, vertex.y * source.scale.y, vertex.z * source.scale.z)
            val rotated = rotate(scaled, source.rotationDegrees)
            val world = Float3(rotated.x + source.position.x, rotated.y + source.position.y, rotated.z + source.position.z)
            val relative = Float3(world.x - target.position.x, world.y - target.position.y, world.z - target.position.z)
            val unrotated = inverseRotate(relative, target.rotationDegrees)
            Float3(unrotated.x / target.scale.x, unrotated.y / target.scale.y, unrotated.z / target.scale.z)
        }
        return mesh.copy(vertices = transformed)
    }

    private fun deformObjectMesh(obj: GameObject, base: EditableMesh, sceneObjects: List<GameObject> = latestGameObjectScene.get().objects): EditableMesh {
        var result = base
        obj.garmentSkinning?.let { binding ->
            val character = sceneObjects.firstOrNull { it.id == binding.characterId && it.autoRig != null }
            if (character?.autoRig != null) {
                result = GarmentSkinning.deform(result, binding, character.autoRig!!, obj.transform, character.transform)
            }
        }
        val anatomicalRig = obj.anatomicalFacialRig
        if (anatomicalRig == null) {
            obj.autoRig?.let { result = AutoRigging.deform(result, it) }
        } else {
            val bind = obj.anatomicalFacialBindMesh ?: result
            val bodyPosed = obj.autoRig?.let { AutoRigging.deform(bind, it) } ?: bind
            val poses = obj.anatomicalFacialPose.ifEmpty { List(anatomicalRig.joints.size) { FacialJointPose() } }
            result = AnatomicalFacialRigging.deform(bodyPosed, anatomicalRig, poses)
        }
        obj.facialRig?.let { result = FacialRigging.deform(result,it) }
        obj.facialBlendShapes?.let { component ->
            val transition = facialExpressionTransitions[obj.id]
            val expressionWeights = if (transition == null) component.weights else {
                val elapsed = (System.nanoTime() - transition.startedAtNanos).coerceAtLeast(0L)
                if (elapsed >= transition.durationNanos) {
                    facialExpressionTransitions.remove(obj.id, transition)
                    transition.to
                } else {
                    val amount = elapsed.toFloat() / transition.durationNanos.toFloat()
                    FacialExpressionSystem.blend(transition.from, transition.to, amount)
                }
            }
            val liveWeights = liveLipSyncWeights(obj.id)
                .filterKeys { it in component.targetDeltas }
            val resolved = FacialPerformanceOrchestrator.resolve(
                listOf(
                    FacialMotionLayer("expression", 20, expressionWeights.filterKeys { it in component.targetDeltas }),
                    FacialMotionLayer("lip-sync", 40, liveWeights)
                ),
                component.targetDeltas.keys
            )
            result = FacialBlendShapes.deform(result, component.copy(weights = resolved.weights))
        }
        return result
    }

    private fun drawSubdivisionPreview(obj: GameObject, sceneObjects: List<GameObject> = latestGameObjectScene.get().objects): Boolean {
        val modifier = obj.subdivisionModifier?.takeIf { it.enabled } ?: return false
        val base = obj.editableMesh ?: return false
        if (obj.autoRig != null || obj.garmentSkinning != null || obj.facialRig != null || obj.anatomicalFacialRig != null || obj.facialBlendShapes != null) {
            val evaluated = SubdivisionSurface.subdivide(QuadMesh.fromEditableMesh(deformObjectMesh(obj,base,sceneObjects)), modifier.levels, modifier.smoothness).toEditableMesh()
            drawEditableMesh(evaluated)
            return true
        }
        val cached = subdivisionPreviewCache[obj.id]
        val evaluated = if (cached != null && cached.first == base && cached.second == modifier) cached.third else {
            val result = SubdivisionSurface.subdivide(QuadMesh.fromEditableMesh(base), modifier.levels, modifier.smoothness).toEditableMesh()
            subdivisionPreviewCache[obj.id] = Triple(base, modifier, result)
            result
        }
        drawEditableMesh(evaluated)
        return true
    }

    /**
     * Rebuilds a transient glTF draw model from the deformed scene mesh and persisted per-primitive
     * material payload. The existing GltfDesktopRenderer then consumes every PBR texture slot.
     */
    private fun drawCharacterMaterialSet(
        materialSet: CharacterMaterialSetComponent?,
        mesh: EditableMesh,
        elapsedSeconds: Float
    ): Boolean {
        if (materialSet == null) return false
        if (materialSet.layers.any { it.indexStart + it.indexCount > mesh.indices.size }) return false
        val normals = MeshSculpting.vertexNormals(mesh)
        val primitives = materialSet.layers.mapIndexed { layerIndex, layer ->
            val vertices = (layer.indexStart until layer.indexStart + layer.indexCount).map { corner ->
                val vertexIndex = mesh.indices[corner]
                val position = mesh.vertices[vertexIndex]
                val normal = normals[vertexIndex]
                val uvSets = (0..7).mapNotNull { channel ->
                    val uv = mesh.cornerUvSets[channel]?.get(corner)
                        ?: mesh.uvSets[channel]?.get(vertexIndex)
                    uv?.let { channel to it }
                }.toMap()
                val uv0 = uvSets[0] ?: (0f to 0f)
                GltfVertex(
                    position = Vec3(position.x, position.y, position.z),
                    normal = Vec3(normal.x, normal.y, normal.z),
                    uv = uv0,
                    uvSets = uvSets.ifEmpty { mapOf(0 to uv0) }
                )
            }
            fun binding(value: CharacterTextureBindingComponent) = GltfTextureBinding(
                texCoord = value.texCoord,
                offset = value.offset,
                scale = value.scale,
                rotation = value.rotation,
                wrapS = value.wrapS,
                wrapT = value.wrapT,
                minFilter = value.minFilter,
                magFilter = value.magFilter
            )
            val material = GltfMaterial(
                name = layer.materialName,
                baseColor = Vec3(layer.color.x, layer.color.y, layer.color.z),
                alpha = layer.alpha,
                metallic = layer.metallic,
                roughness = layer.roughness,
                emissive = Vec3(layer.emissive.x, layer.emissive.y, layer.emissive.z),
                doubleSided = layer.doubleSided,
                baseColorImage = layer.baseColorImage,
                metallicRoughnessImage = layer.metallicRoughnessImage,
                normalImage = layer.normalImage,
                occlusionImage = layer.occlusionImage,
                emissiveImage = layer.emissiveImage,
                normalScale = layer.normalScale,
                occlusionStrength = layer.occlusionStrength,
                emissiveFactor = Vec3(layer.emissiveFactor.x, layer.emissiveFactor.y, layer.emissiveFactor.z),
                baseColorTextureBinding = binding(layer.baseColorTextureBinding),
                metallicRoughnessTextureBinding = binding(layer.metallicRoughnessTextureBinding),
                normalTextureBinding = binding(layer.normalTextureBinding),
                occlusionTextureBinding = binding(layer.occlusionTextureBinding),
                emissiveTextureBinding = binding(layer.emissiveTextureBinding)
            )
            GltfPrimitive(
                name = layer.materialName,
                vertices = vertices,
                indices = IntArray(vertices.size) { it },
                material = material,
                meshIndex = 0
            )
        }
        val model = GltfModel(
            assetVersion = "2.0",
            primitives = primitives,
            nodes = listOf(
                GltfNode(
                    name = "character-materials",
                    meshIndex = 0,
                    translation = Vec3(0f, 0f, 0f),
                    rotation = floatArrayOf(0f, 0f, 0f, 1f),
                    scale = Vec3(1f, 1f, 1f),
                    children = emptyList()
                )
            ),
            sceneRoots = listOf(0),
            warnings = emptyList()
        )
        gltfRenderer.draw(model, elapsedSeconds)
        return true
    }

    /** Draws the selected object's persisted editable triangle mesh using its live vertex positions. */
    private fun drawEditableMesh(mesh: EditableMesh) {
        val normals = MeshSculpting.vertexNormals(mesh)
        glBegin(GL_TRIANGLES)
        mesh.indices.forEach { index ->
            val p = mesh.vertices[index]
            val n = normals[index]
            glNormal3f(n.x, n.y, n.z)
            glVertex3f(p.x, p.y, p.z)
        }
        glEnd()
    }

    private fun drawPrimitive(type: GameObjectType) {
        when(type) {
            GameObjectType.CUBE -> drawBox(.5f,.5f,.5f)
            GameObjectType.SPHERE -> drawSphere(.5f)
            GameObjectType.PLANE -> drawBox(1f,.015f,1f)
            GameObjectType.CYLINDER -> drawCylinder(.5f,.5f)
            GameObjectType.CAPSULE -> drawCapsule(.35f,.5f)
            else -> Unit
        }
    }
    private fun drawSphere(radius: Float) {
        val slices=20; val stacks=14
        for(stack in 0 until stacks) {
            val lat0=-Math.PI/2+Math.PI*stack/stacks; val lat1=-Math.PI/2+Math.PI*(stack+1)/stacks
            glBegin(GL_QUAD_STRIP)
            for(slice in 0..slices) {
                val lon=Math.PI*2*slice/slices
                for(lat in doubleArrayOf(lat0,lat1)) {
                    val nx=kotlin.math.cos(lat)*kotlin.math.cos(lon); val ny=kotlin.math.sin(lat); val nz=kotlin.math.cos(lat)*kotlin.math.sin(lon)
                    glNormal3d(nx,ny,nz); glVertex3d(nx*radius,ny*radius,nz*radius)
                }
            }
            glEnd()
        }
    }
    private fun drawCylinder(radius: Float, halfHeight: Float) {
        val slices=24; glBegin(GL_QUAD_STRIP)
        for(i in 0..slices) { val a=i*Math.PI*2/slices; val x=kotlin.math.cos(a); val z=kotlin.math.sin(a); glNormal3d(x,0.0,z); glVertex3d(x*radius,-halfHeight.toDouble(),z*radius); glVertex3d(x*radius,halfHeight.toDouble(),z*radius) }
        glEnd()
        for(sign in intArrayOf(-1,1)) { glBegin(GL_TRIANGLE_FAN); glNormal3f(0f,sign.toFloat(),0f); glVertex3f(0f,sign*halfHeight,0f); for(i in 0..slices){val a=i*Math.PI*2/slices;glVertex3d(kotlin.math.cos(a)*radius,sign*halfHeight.toDouble(),kotlin.math.sin(a)*radius)};glEnd() }
    }
    private fun drawCapsule(radius: Float, halfCylinder: Float) {
        drawCylinder(radius,halfCylinder)
        glPushMatrix();glTranslatef(0f,halfCylinder,0f);drawSphere(radius);glPopMatrix()
        glPushMatrix();glTranslatef(0f,-halfCylinder,0f);drawSphere(radius);glPopMatrix()
    }
    private fun drawTerrain(t: TerrainComponent) {
        val n = t.resolution.coerceIn(2, 96)
        fun heightAt(x: Float, z: Float): Float =
            ((kotlin.math.sin((x + t.seed) * 0.21f) * kotlin.math.cos((z - t.seed) * 0.17f)) +
                (kotlin.math.sin((x + z) * 0.09f) * 0.35f)) * t.amplitude
        val stepX = t.width / n
        val stepZ = t.depth / n
        fun normalAt(x: Float, z: Float): FloatArray {
            val dx = (heightAt(x + stepX, z) - heightAt(x - stepX, z)) / (2f * stepX)
            val dz = (heightAt(x, z + stepZ) - heightAt(x, z - stepZ)) / (2f * stepZ)
            val length = kotlin.math.sqrt(dx * dx + 1f + dz * dz).coerceAtLeast(0.0001f)
            return floatArrayOf(-dx / length, 1f / length, -dz / length)
        }
        for (row in 0 until n) {
            val z0 = -t.depth / 2f + stepZ * row
            val z1 = z0 + stepZ
            glBegin(GL_TRIANGLE_STRIP)
            for (col in 0..n) {
                val x = -t.width / 2f + stepX * col
                val n0 = normalAt(x, z0)
                glNormal3f(n0[0], n0[1], n0[2])
                glVertex3f(x, heightAt(x, z0), z0)
                val n1 = normalAt(x, z1)
                glNormal3f(n1[0], n1[1], n1[2])
                glVertex3f(x, heightAt(x, z1), z1)
            }
            glEnd()
        }
    }
    /** Draws a camera body plus its configured near/far clipping frustum in local space. */
    private fun drawCameraGizmo(camera: CameraComponent) {
        val farDistance = camera.nearPlane + (camera.farPlane - camera.nearPlane).coerceAtMost(8f)
        val nearDistance = camera.nearPlane
        fun halfHeight(distance: Float) = kotlin.math.tan(Math.toRadians(camera.fieldOfViewDegrees.toDouble() * 0.5)).toFloat() * distance
        fun corners(distance: Float): Array<Float3> {
            val halfH = halfHeight(distance)
            val halfW = halfH * (16f / 9f)
            return arrayOf(
                Float3(-halfW, -halfH, -distance), Float3(halfW, -halfH, -distance),
                Float3(halfW, halfH, -distance), Float3(-halfW, halfH, -distance)
            )
        }
        val near = corners(nearDistance)
        val far = corners(farDistance)
        glDisable(GL_LIGHTING)
        glColor3f(.25f, .82f, 1f)
        glBegin(GL_LINES)
        // Camera body.
        val body = arrayOf(
            Float3(-.22f,-.15f,-.25f), Float3(.22f,-.15f,-.25f),
            Float3(.22f,-.15f,-.25f), Float3(.22f,.15f,-.25f),
            Float3(.22f,.15f,-.25f), Float3(-.22f,.15f,-.25f),
            Float3(-.22f,.15f,-.25f), Float3(-.22f,-.15f,-.25f),
            Float3(-.22f,-.15f,-.25f), Float3(0f,0f,-.85f),
            Float3(.22f,-.15f,-.25f), Float3(0f,0f,-.85f),
            Float3(.22f,.15f,-.25f), Float3(0f,0f,-.85f),
            Float3(-.22f,.15f,-.25f), Float3(0f,0f,-.85f)
        )
        body.forEach { glVertex3f(it.x,it.y,it.z) }
        // Near and far clipping rectangles plus four frustum edges.
        for (i in 0..3) {
            val next = (i + 1) % 4
            glVertex3f(near[i].x,near[i].y,near[i].z); glVertex3f(near[next].x,near[next].y,near[next].z)
            glVertex3f(far[i].x,far[i].y,far[i].z); glVertex3f(far[next].x,far[next].y,far[next].z)
            glVertex3f(near[i].x,near[i].y,near[i].z); glVertex3f(far[i].x,far[i].y,far[i].z)
        }
        glEnd()
        glEnable(GL_LIGHTING)
    }

    private fun createEngine(spec: GameSpec) = EndlessRunnerEngine(
        EngineSettings(laneCount = spec.laneCount, startSpeed = spec.startSpeed, quality = RenderQuality.HIGH, cameraStyle = CameraStyle.CINEMATIC)
    )

    private fun createScene(spec: GameSpec) = Scene3D().also { populateScene(it, spec) }

    private fun populateScene(target: Scene3D, spec: GameSpec) {
        target.registerAsset(MeshAsset("track", MeshPrimitive.CUBE, themeMaterial(spec.theme, "ground")))
        target.registerAsset(MeshAsset("player", MeshPrimitive.CAPSULE, Material3D("runner", Vec3(0.08f, 0.72f, 0.88f), metallic = 0.25f, roughness = 0.32f)))
        target.addNode(SceneNode("track-root", "track", Transform3D(position = Vec3(0f, -0.2f, -45f), scale = Vec3(spec.laneCount * 1.35f, 0.2f, 55f))))
        target.addNode(SceneNode("player-root", "player", Transform3D(position = Vec3(0f, 0.9f, 0f))))
    }

    private fun drawSceneBase(scene: Scene3D, spec: GameSpec) {
        scene.visibleNodes().filter { (node, _) -> node.id == "track-root" }.forEach { (node, asset) ->
            val p = node.transform.position
            val s = node.transform.scale
            setMaterial(asset.material)
            drawBoxAt(p.x, p.y, p.z, s.x, s.y, s.z)
        }
        val sideMaterial = themeMaterial(spec.theme, "side")
        setMaterial(sideMaterial)
        for (i in 0..11) {
            val z = -8f - i * 8f
            val height = 2.4f + (i % 3) * 0.8f
            drawBoxAt(-spec.laneCount * 2.3f, height, z, 0.65f, height, 1.3f)
            drawBoxAt(spec.laneCount * 2.3f, height * 0.8f, z - 2f, 0.65f, height * 0.8f, 1.3f)
        }
        setMaterial(Material3D("lane guide", Vec3(0.22f, 0.68f, 0.82f), metallic = 0.55f, roughness = 0.24f, emissive = Vec3(0.03f, 0.12f, 0.18f)))
        for (i in 1 until spec.laneCount) {
            val x = (i - spec.laneCount / 2f - 0.5f) * 2.5f
            drawBoxAt(x, 0.015f, -45f, 0.025f, 0.025f, 55f)
        }
    }

    private fun themeMaterial(theme: EnvironmentTheme, part: String) = when (part) {
        "ground" -> when (theme) {
            EnvironmentTheme.JUNGLE -> Material3D("moss ground", Vec3(0.10f, 0.25f, 0.13f), roughness = 0.94f)
            EnvironmentTheme.DESERT -> Material3D("sand ground", Vec3(0.48f, 0.31f, 0.16f), roughness = 0.98f)
            EnvironmentTheme.SNOW -> Material3D("ice ground", Vec3(0.65f, 0.72f, 0.80f), metallic = 0.18f, roughness = 0.2f)
            EnvironmentTheme.FUTURISTIC -> Material3D("neon alloy", Vec3(0.12f, 0.08f, 0.24f), metallic = 0.8f, roughness = 0.22f)
            EnvironmentTheme.CITY -> Material3D("asphalt", Vec3(0.12f, 0.15f, 0.2f), roughness = 0.9f)
        }
        "side" -> Material3D("environment structure", Vec3(0.12f, 0.19f, 0.28f), metallic = 0.45f, roughness = 0.35f)
        else -> Material3D("obstacle", Vec3(0.8f, 0.22f, 0.18f))
    }

    private fun themeSky(theme: EnvironmentTheme) = when (theme) {
        EnvironmentTheme.JUNGLE -> floatArrayOf(0.035f, 0.16f, 0.10f)
        EnvironmentTheme.DESERT -> floatArrayOf(0.30f, 0.16f, 0.07f)
        EnvironmentTheme.SNOW -> floatArrayOf(0.34f, 0.43f, 0.56f)
        EnvironmentTheme.FUTURISTIC -> floatArrayOf(0.035f, 0.025f, 0.12f)
        EnvironmentTheme.CITY -> floatArrayOf(0.035f, 0.045f, 0.075f)
    }

    private fun setMaterial(material: Material3D) {
        val base = material.baseColor
        glColor4f(base.x, base.y, base.z, 1f)
        glMaterialf(GL_FRONT_AND_BACK, GL_SHININESS, (1f - material.roughness) * 120f)
        val metal = material.metallic
        glMaterialfv(GL_FRONT_AND_BACK, GL_SPECULAR, floatBuffer(floatArrayOf(0.12f + metal * 0.78f, 0.12f + metal * 0.78f, 0.12f + metal * 0.78f, 1f)))
        val e = material.emissive
        glMaterialfv(GL_FRONT_AND_BACK, GL_EMISSION, floatBuffer(floatArrayOf(e.x, e.y, e.z, 1f)))
    }

    private fun drawCoin(radius: Float) {
        glBegin(GL_TRIANGLE_FAN)
        glNormal3f(0f, 0f, 1f)
        glVertex3f(0f, 0f, 0f)
        for (i in 0..32) {
            val a = i * Math.PI * 2.0 / 32.0
            glVertex3d(cos(a) * radius, sin(a) * radius, 0.025)
        }
        glEnd()
    }

    private fun drawBoxAt(x: Float, y: Float, z: Float, sx: Float, sy: Float, sz: Float) {
        glPushMatrix()
        glTranslatef(x, y, z)
        drawBox(sx, sy, sz)
        glPopMatrix()
    }

    private fun drawBox(sx: Float, sy: Float, sz: Float) {
        glPushMatrix()
        glScalef(sx, sy, sz)
        glBegin(GL_QUADS)
        glNormal3f(0f, 0f, 1f); glVertex3f(-1f,-1f,1f); glVertex3f(1f,-1f,1f); glVertex3f(1f,1f,1f); glVertex3f(-1f,1f,1f)
        glNormal3f(0f, 0f, -1f); glVertex3f(-1f,-1f,-1f); glVertex3f(-1f,1f,-1f); glVertex3f(1f,1f,-1f); glVertex3f(1f,-1f,-1f)
        glNormal3f(0f, 1f, 0f); glVertex3f(-1f,1f,-1f); glVertex3f(-1f,1f,1f); glVertex3f(1f,1f,1f); glVertex3f(1f,1f,-1f)
        glNormal3f(0f, -1f, 0f); glVertex3f(-1f,-1f,-1f); glVertex3f(1f,-1f,-1f); glVertex3f(1f,-1f,1f); glVertex3f(-1f,-1f,1f)
        glNormal3f(1f, 0f, 0f); glVertex3f(1f,-1f,-1f); glVertex3f(1f,1f,-1f); glVertex3f(1f,1f,1f); glVertex3f(1f,-1f,1f)
        glNormal3f(-1f, 0f, 0f); glVertex3f(-1f,-1f,-1f); glVertex3f(-1f,-1f,1f); glVertex3f(-1f,1f,1f); glVertex3f(-1f,1f,-1f)
        glEnd()
        glPopMatrix()
    }

    companion object {
        private fun createGlData(samples: Int) = GLData().apply {
            majorVersion = 2
            minorVersion = 1
            doubleBuffer = true
            depthSize = 24
            this.samples = samples
        }
        private fun floatBuffer(values: FloatArray): FloatBuffer =
            ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(values).flip() as FloatBuffer
    }
}
