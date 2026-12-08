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
    val skullRadii: Vec3 = Vec3(collisionRadius*1.052f,collisionRadius*1.318f,collisionRadius*0.978f),
    val selfCollisionDistance: Float = 0.0065f,
    val clumpRadius: Float = 0.035f,
    val clumpStrength: Float = 0.035f,
    val solverIterations: Int = 5
) {
    init {
        require(gravity.isFinite() && gravity >= 0f)
        require(listOf(wind.x,wind.y,wind.z).all { it.isFinite() })
        require(airDamping.isFinite() && airDamping in 0f..1f)
        require(stiffness.isFinite() && stiffness in 0f..1f)
        require(collisionRadius.isFinite() && collisionRadius > 0f)
        require(listOf(skullRadii.x,skullRadii.y,skullRadii.z).all { it.isFinite() && it > 0f })
        require(selfCollisionDistance.isFinite() && selfCollisionDistance in 0.001f..0.04f)
        require(clumpRadius.isFinite() && clumpRadius in selfCollisionDistance..0.12f)
        require(clumpStrength.isFinite() && clumpStrength in 0f..0.25f)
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
                // Ellipsoidal scalp collision keeps particles outside the head volume.
                for(index in 1 until SEGMENTS) {
                    val point=positions[index]
                    val dx=(point.x-HEAD_X)/settings.skullRadii.x
                    val dy=(point.y-HEAD_Y)/settings.skullRadii.y
                    val dz=(point.z-HEAD_Z)/settings.skullRadii.z
                    val normalizedDistance=sqrt(dx*dx+dy*dy+dz*dz)
                    if(normalizedDistance < 1f) {
                        val scale=1f/normalizedDistance.coerceAtLeast(0.0001f)
                        positions[index]=Vec3(
                            HEAD_X+dx*scale*settings.skullRadii.x,
                            HEAD_Y+dy*scale*settings.skullRadii.y,
                            HEAD_Z+dz*scale*settings.skullRadii.z
                        )
                    }
                }
            }
            positions[0]=root
            next[guide.id]=HairStrandSimulation(guide.id,positions,previous)
        }
        // Spatial-hash self collision and local clump cohesion. Only particles at matching
        // strand depths are paired, avoiding root pinning and keeping the solve bounded.
        val guideRoots = guides.associate { it.id to Vec3(it.rootX,it.rootY,it.rootZ) }
        val mutable = next.mapValuesTo(LinkedHashMap()) { (_, strand) -> strand.positions.toMutableList() }
        val cellSize = maxOf(settings.clumpRadius,settings.selfCollisionDistance)
        fun cell(point: Vec3) = Triple(kotlin.math.floor(point.x/cellSize).toInt(),kotlin.math.floor(point.y/cellSize).toInt(),kotlin.math.floor(point.z/cellSize).toInt())
        repeat(2) {
            for (segment in 1 until SEGMENTS) {
                val buckets = HashMap<Triple<Int,Int,Int>,MutableList<String>>()
                mutable.forEach { (id,points) ->
                    val key=cell(points[segment])
                    buckets.getOrPut(key) { mutableListOf() }.add(id)
                }
                mutable.keys.forEach { idA ->
                    val a=mutable.getValue(idA)[segment]
                    val center=cell(a)
                    for (ox in -1..1) for (oy in -1..1) for (oz in -1..1) {
                        val ids=buckets[Triple(center.first+ox,center.second+oy,center.third+oz)] ?: continue
                        ids.forEach candidate@ { idB ->
                            if(idB <= idA) return@candidate
                            val b=mutable.getValue(idB)[segment]
                            val dx=b.x-a.x; val dy=b.y-a.y; val dz=b.z-a.z
                            val distance=sqrt(dx*dx+dy*dy+dz*dz).coerceAtLeast(0.00001f)
                            if(distance < settings.selfCollisionDistance) {
                                val amount=(settings.selfCollisionDistance-distance)*0.5f/distance
                                val correction=Vec3(dx*amount,dy*amount,dz*amount)
                                mutable.getValue(idA)[segment]=Vec3(a.x-correction.x,a.y-correction.y,a.z-correction.z)
                                mutable.getValue(idB)[segment]=Vec3(b.x+correction.x,b.y+correction.y,b.z+correction.z)
                            } else {
                                val rootA=guideRoots[idA] ?: return@candidate
                                val rootB=guideRoots[idB] ?: return@candidate
                                val rx=rootB.x-rootA.x; val ry=rootB.y-rootA.y; val rz=rootB.z-rootA.z
                                val rootDistance=sqrt(rx*rx+ry*ry+rz*rz)
                                if(rootDistance in settings.selfCollisionDistance..settings.clumpRadius && settings.clumpStrength>0f) {
                                    val amount=settings.clumpStrength*0.5f
                                    mutable.getValue(idA)[segment]=Vec3(a.x+dx*amount,a.y+dy*amount,a.z+dz*amount)
                                    mutable.getValue(idB)[segment]=Vec3(b.x-dx*amount,b.y-dy*amount,b.z-dz*amount)
                                }
                            }
                        }
                    }
                }
            }
        }
        mutable.forEach { (id,points) ->
            val guide=guideRoots[id] ?: return@forEach
            points[0]=guide
            val old=next.getValue(id)
            next[id]=old.copy(positions=points)
        }
        return HairSimulationState(next,state.elapsedSeconds+dt)
    }

    fun paths(state: HairSimulationState): Map<String,List<Vec3>> =
        state.strands.mapValues { it.value.positions }
}
