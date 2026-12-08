package com.devimpact.gamestudio.core

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Tunable real-time strand simulation parameters. Distances are in character-local metres. */
data class HairDynamicsSettings(
    val enabled: Boolean = true,
    val gravity: Float = 9.81f,
    val wind: Vec3 = Vec3(0.7f, 0.05f, 0.15f),
    val airDamping: Float = 0.985f,
    val stiffness: Float = 0.92f,
    val collisionRadius: Float = 0.135f,
    val solverIterations: Int = 5
) {
    init {
        require(gravity.isFinite() && gravity >= 0f)
        require(listOf(wind.x,wind.y,wind.z).all { it.isFinite() })
        require(airDamping.isFinite() && airDamping in 0f..1f)
        require(stiffness.isFinite() && stiffness in 0f..1f)
        require(collisionRadius.isFinite() && collisionRadius > 0f)
        require(solverIterations in 1..12)
    }
}

/** Verlet particles for one strand; first particle is permanently attached to the scalp. */
data class HairStrandSimulation(
    val guideId: String,
    val positions: List<Vec3>,
    val previousPositions: List<Vec3>
)

/** Runtime-only state. It is intentionally separate from serialized grooming guides. */
data class HairSimulationState(
    val strands: Map<String, HairStrandSimulation>,
    val elapsedSeconds: Float = 0f
)

/** Position-based dynamics for guide strands: Verlet integration, length constraints and head collision. */
object HairDynamics {
    private const val SEGMENTS = 7
    private const val HEAD_X = 0f
    private const val HEAD_Y = 1.64f
    private const val HEAD_Z = 0f

    fun createState(guides: List<HairGroomGuide>): HairSimulationState {
        val strands = guides.associate { guide ->
            val length = sqrt(guide.flowX*guide.flowX + guide.flowY*guide.flowY + guide.flowZ*guide.flowZ).coerceAtLeast(0.0001f)
            val dx=guide.flowX/length; val dy=guide.flowY/length; val dz=guide.flowZ/length
            val points = (0 until SEGMENTS).map { index ->
                val t = index.toFloat()/(SEGMENTS-1)
                Vec3(guide.rootX+dx*guide.length*t,guide.rootY+dy*guide.length*t,guide.rootZ+dz*guide.length*t)
            }
            guide.id to HairStrandSimulation(guide.id,points,points)
        }
        return HairSimulationState(strands)
    }

    fun step(
        state: HairSimulationState,
        guides: List<HairGroomGuide>,
        deltaSeconds: Float,
        settings: HairDynamicsSettings = HairDynamicsSettings()
    ): HairSimulationState {
        if (!settings.enabled || guides.isEmpty()) return state
        require(deltaSeconds.isFinite() && deltaSeconds >= 0f)
        val dt = deltaSeconds.coerceIn(0f,1f/30f)
        if (dt <= 0f) return state
        val guideById = guides.associateBy { it.id }
        val next = LinkedHashMap<String,HairStrandSimulation>()
        for (guide in guides) {
            val old = state.strands[guide.id] ?: createState(listOf(guide)).strands.getValue(guide.id)
            if (old.positions.size != SEGMENTS || old.previousPositions.size != SEGMENTS) {
                next[guide.id] = createState(listOf(guide)).strands.getValue(guide.id)
                continue
            }
            val positions = old.positions.toMutableList()
            val previous = old.previousPositions.toMutableList()
            val root = Vec3(guide.rootX,guide.rootY,guide.rootZ)
            positions[0]=root
            previous[0]=root
            val tNow=state.elapsedSeconds
            val gust = 0.65f + 0.35f*sin(tNow*1.7f + guide.rootX*9f + guide.rootZ*7f)
            for (index in 1 until SEGMENTS) {
                val current=positions[index]
                val prior=previous[index]
                val vx=(current.x-prior.x)*settings.airDamping
                val vy=(current.y-prior.y)*settings.airDamping
                val vz=(current.z-prior.z)*settings.airDamping
                val windX=settings.wind.x*gust
                val windY=settings.wind.y*(0.8f+0.2f*cos(tNow*1.2f+index))
                val windZ=settings.wind.z*gust
                val massFactor=1f + index.toFloat()/(SEGMENTS-1)*1.8f
                val accelerationScale=dt*dt/massFactor
                previous[index]=current
                positions[index]=Vec3(
                    current.x+vx+windX*accelerationScale,
                    current.y+vy-settings.gravity*accelerationScale+windY*accelerationScale,
                    current.z+vz+windZ*accelerationScale
                )
            }
            val segmentLength=guide.length/(SEGMENTS-1)
            repeat(settings.solverIterations) {
                positions[0]=root
                for (index in 1 until SEGMENTS) {
                    val a=positions[index-1]
                    val b=positions[index]
                    val dx=b.x-a.x; val dy=b.y-a.y; val dz=b.z-a.z
                    val distance=sqrt(dx*dx+dy*dy+dz*dz).coerceAtLeast(0.00001f)
                    val error=(distance-segmentLength)/distance*settings.stiffness
                    if(index==1) positions[index]=Vec3(b.x-dx*error,b.y-dy*error,b.z-dz*error)
                    else {
                        val correction=Vec3(dx*error*0.5f,dy*error*0.5f,dz*error*0.5f)
                        positions[index-1]=Vec3(a.x+correction.x,a.y+correction.y,a.z+correction.z)
                        positions[index]=Vec3(b.x-correction.x,b.y-correction.y,b.z-correction.z)
                    }
                }
                positions[0]=root
                // Approximate skull collision: strand particles cannot pass through the head volume.
                for(index in 1 until SEGMENTS) {
                    val point=positions[index]
                    val dx=point.x-HEAD_X; val dy=point.y-HEAD_Y; val dz=point.z-HEAD_Z
                    val distance=sqrt(dx*dx+dy*dy+dz*dz)
                    if(distance < settings.collisionRadius) {
                        val inv=1f/(distance.coerceAtLeast(0.0001f))
                        positions[index]=Vec3(
                            HEAD_X+dx*inv*settings.collisionRadius,
                            HEAD_Y+dy*inv*settings.collisionRadius,
                            HEAD_Z+dz*inv*settings.collisionRadius
                        )
                    }
                }
            }
            positions[0]=root
            next[guide.id]=HairStrandSimulation(guide.id,positions,previous)
        }
        return HairSimulationState(next,state.elapsedSeconds+dt)
    }

    fun paths(state: HairSimulationState): Map<String,List<Vec3>> =
        state.strands.mapValues { it.value.positions }
}
