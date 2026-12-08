package com.devimpact.gamestudio.core

/**
 * Per-character runtime for live hair simulation. Groom data remains the source of truth;
 * particle state is transient and can be rebuilt when the groom changes.
 */
data class HairHeadKinematics(
    val linearAcceleration: Vec3 = Vec3(),
    val angularVelocity: Vec3 = Vec3()
) {
    init {
        require(listOf(linearAcceleration.x,linearAcceleration.y,linearAcceleration.z,
            angularVelocity.x,angularVelocity.y,angularVelocity.z).all { it.isFinite() })
    }
}

/** Pluggable solver contract. A renderer may provide a compute implementation; CPU is the safe default. */
interface HairSimulationBackend {
    fun step(
        previous: HairSimulationState,
        guides: List<HairGroomGuide>,
        deltaSeconds: Float,
        dynamics: HairDynamicsSettings,
        advanced: HairAdvancedSettings,
        collisionSurface: List<HairCollisionTriangle>
    ): HairAdvancedFrame
}

object CpuHairSimulationBackend : HairSimulationBackend {
    override fun step(
        previous: HairSimulationState,
        guides: List<HairGroomGuide>,
        deltaSeconds: Float,
        dynamics: HairDynamicsSettings,
        advanced: HairAdvancedSettings,
        collisionSurface: List<HairCollisionTriangle>
    ): HairAdvancedFrame = HairAdvancedSimulation.step(
        previous, guides, deltaSeconds, dynamics, advanced, collisionSurface
    )
}

/** Contiguous, renderer-friendly particle payload for a GPU storage/vertex-buffer upload. */
data class HairGpuUploadFrame(
    val guideIds: List<String>,
    val pointCounts: IntArray,
    val positions: FloatArray,
    val previousPositions: FloatArray,
    val elapsedSeconds: Float
)

/**
 * Owns the live strand state for one groom. Roots are re-pinned to the latest groom guides
 * every update; head kinematics feed inertial forces; body triangles are solved as contacts;
 * the same simulated paths are consumed by strand/card LOD geometry generation.
 */
class HairSimulationRuntime(
    groom: HairGroomComponent,
    var dynamicsSettings: HairDynamicsSettings = HairDynamicsSettings(),
    var advancedSettings: HairAdvancedSettings = HairAdvancedSettings(),
    var lodSettings: HairLodSettings = HairLodSettings(),
    private val backend: HairSimulationBackend = CpuHairSimulationBackend
) {
    var groom: HairGroomComponent = groom
        private set
    var state: HairSimulationState = HairDynamics.createState(groom.guides)
        private set
    var lastFrame: HairAdvancedFrame? = null
        private set

    fun updateGroom(next: HairGroomComponent) {
        val newIds = next.guides.map { it.id }.toSet()
        val fresh = HairDynamics.createState(next.guides)
        val retained = fresh.strands.toMutableMap()
        state.strands.forEach { (id, strand) -> if (id in newIds) retained[id] = strand }
        state = HairSimulationState(retained, state.elapsedSeconds)
        groom = next
    }

    fun update(
        deltaSeconds: Float,
        head: HairHeadKinematics = HairHeadKinematics(),
        collisionSurface: List<HairCollisionTriangle> = emptyList()
    ): HairAdvancedFrame {
        require(deltaSeconds.isFinite() && deltaSeconds >= 0f)
        if (!groom.visible || !dynamicsSettings.enabled || groom.guides.isEmpty()) {
            val unchanged = HairAdvancedFrame(state, advancedSettings.wetness, 0, 0)
            lastFrame = unchanged
            return unchanged
        }
        val frameDynamics = dynamicsSettings.copy(
            headAcceleration = head.linearAcceleration,
            headAngularVelocity = head.angularVelocity
        )
        val frame = backend.step(
            state, groom.guides, deltaSeconds, frameDynamics, advancedSettings, collisionSurface
        )
        state = frame.simulation
        lastFrame = frame
        return frame
    }

    /** Rebuilds actual strand/card triangles from the current simulated particle paths. */
    fun buildRenderGeometry(distance: Float): HairLodResult {
        if (!groom.visible) return HairLodResult(HairRenderMode.HIDDEN, null, groom.guides.size, 0)
        return HairLodSystem.build(
            groom.guides, groom.settings, distance, HairDynamics.paths(state), lodSettings
        )
    }

    /** Packs all live particles in stable guide order for a GPU buffer upload. */
    fun gpuUploadFrame(): HairGpuUploadFrame {
        val ids = groom.guides.map { it.id }.filter { state.strands.containsKey(it) }
        val pointCounts = IntArray(ids.size)
        val positionValues = ArrayList<Float>()
        val previousValues = ArrayList<Float>()
        ids.forEachIndexed { index, id ->
            val strand = state.strands.getValue(id)
            pointCounts[index] = strand.positions.size
            strand.positions.forEach { p -> positionValues.addAll(listOf(p.x,p.y,p.z)) }
            strand.previousPositions.forEach { p -> previousValues.addAll(listOf(p.x,p.y,p.z)) }
        }
        return HairGpuUploadFrame(
            ids, pointCounts, positionValues.toFloatArray(), previousValues.toFloatArray(), state.elapsedSeconds
        )
    }
}
