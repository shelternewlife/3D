package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

@Serializable
enum class MarineBehaviorState { FORAGING, SCHOOLING, RESTING, BREEDING, FLEEING, DIVING, MIGRATING }

@Serializable
data class MarineBehaviorProfile(
    val speciesId:String, val cruiseSpeedMetresPerSecond:Float, val maxSpeedMetresPerSecond:Float,
    val dailyEnergyNeed:Float, val feedingEfficiency:Float=0.7f, val socialRadiusMetres:Float=20f,
    val predatorSensitivity:Float=0.5f, val preferredDepthMetres:Float=10f,
    val diveCapacityMetres:Float=100f, val restFraction:Float=0.2f
) {
    init {
        require(speciesId.isNotBlank())
        require(listOf(cruiseSpeedMetresPerSecond,maxSpeedMetresPerSecond,dailyEnergyNeed,feedingEfficiency,
            socialRadiusMetres,predatorSensitivity,preferredDepthMetres,diveCapacityMetres,restFraction).all { it.isFinite() })
        require(cruiseSpeedMetresPerSecond>0f && maxSpeedMetresPerSecond>=cruiseSpeedMetresPerSecond &&
            dailyEnergyNeed>0f && feedingEfficiency in 0f..1f && socialRadiusMetres>=0f &&
            predatorSensitivity in 0f..1f && preferredDepthMetres>=0f && diveCapacityMetres>=preferredDepthMetres &&
            restFraction in 0f..0.9f)
    }
}

@Serializable
data class MarineBehaviorAgent(
    val id:String, val speciesId:String, val x:Float, val y:Float, val z:Float,
    val energy:Float=1f, val state:MarineBehaviorState=MarineBehaviorState.FORAGING,
    val headingRadians:Float=0f, val stateSeconds:Float=0f, val health:Float=1f
) {
    init {
        require(id.isNotBlank() && speciesId.isNotBlank())
        require(listOf(x,y,z,energy,headingRadians,stateSeconds,health).all { it.isFinite() })
        require(energy in 0f..1f && stateSeconds>=0f && health in 0f..1f)
    }
}

@Serializable
data class MarineBehaviorSnapshot(val version:Int=1,val elapsedSeconds:Double=0.0,
    val profiles:List<MarineBehaviorProfile> = emptyList(),val agents:List<MarineBehaviorAgent> = emptyList(),
    val preyBiomassKg:Float=0f,val predatorPressure:Float=0f,val currentX:Float=0f,val currentZ:Float=0f,
    val depthMetres:Float=0f,val disturbance:Float=0f) {
    init {
        require(version==1 && elapsedSeconds.isFinite() && elapsedSeconds>=0.0)
        require(profiles.map { it.speciesId }.distinct().size==profiles.size && agents.map { it.id }.distinct().size==agents.size)
        require(preyBiomassKg.isFinite() && preyBiomassKg>=0f && predatorPressure.isFinite() && predatorPressure in 0f..1f)
        require(listOf(currentX,currentZ,depthMetres,disturbance).all { it.isFinite() } && depthMetres>=0f && disturbance in 0f..1f)
    }
}

data class MarineBehaviorReport(val agentId:String,val state:MarineBehaviorState,val energy:Float,
    val position:Float3,val speedMetresPerSecond:Float,val nearbyGroupMembers:Int)
data class MarineBehaviorAdvanceReport(val secondsAdvanced:Float,val preyConsumedKg:Float,
    val agentsByState:Map<MarineBehaviorState,Int>,val agents:List<MarineBehaviorReport>)

/** Individual marine locomotion and behavior state transitions; positions are metres in world space. */
class MarineBehaviorSystem(initial:MarineBehaviorSnapshot=MarineBehaviorSnapshot()) {
    private val profiles=linkedMapOf<String,MarineBehaviorProfile>().apply { initial.profiles.forEach { put(it.speciesId,it) } }
    private val agents=linkedMapOf<String,MarineBehaviorAgent>().apply { initial.agents.forEach { put(it.id,it) } }
    private var prey=initial.preyBiomassKg; private var predator=initial.predatorPressure
    private var currentX=initial.currentX; private var currentZ=initial.currentZ
    private var depth=initial.depthMetres; private var disturbance=initial.disturbance
    var elapsedSeconds=initial.elapsedSeconds; private set
    init { require(agents.values.all { it.speciesId in profiles }) }
    fun registerProfile(profile:MarineBehaviorProfile) { require(profile.speciesId !in profiles); profiles[profile.speciesId]=profile }
    fun addAgent(agent:MarineBehaviorAgent) { require(agent.id !in agents && agent.speciesId in profiles); agents[agent.id]=agent }
    fun removeAgent(id:String):Boolean = agents.remove(id)!=null
    fun updateEnvironment(preyBiomassKg:Float?=null,predatorPressure:Float?=null,currentX:Float?=null,
        currentZ:Float?=null,depthMetres:Float?=null,disturbance:Float?=null) {
        preyBiomassKg?.let { require(it.isFinite()&&it>=0f);prey=it }
        predatorPressure?.let { require(it.isFinite()&&it in 0f..1f);predator=it }
        currentX?.let { require(it.isFinite());this.currentX=it };currentZ?.let { require(it.isFinite());this.currentZ=it }
        depthMetres?.let { require(it.isFinite()&&it>=0f);depth=it }
        disturbance?.let { require(it.isFinite()&&it in 0f..1f);this.disturbance=it }
    }
    fun agents()=agents.values.toList()
    fun snapshot()=MarineBehaviorSnapshot(elapsedSeconds=elapsedSeconds,profiles=profiles.values.toList(),agents=agents.values.toList(),
        preyBiomassKg=prey,predatorPressure=predator,currentX=currentX,currentZ=currentZ,depthMetres=depth,disturbance=disturbance)
    fun advance(deltaSeconds:Float):MarineBehaviorAdvanceReport {
        require(deltaSeconds.isFinite()&&deltaSeconds in 0f..3600f)
        var left=deltaSeconds;var eaten=0f
        while(left>0.00001f) {
            val dt=min(left,0.25f)
            val before=agents.values.toList()
            for(a in before) {
                val p=profiles.getValue(a.speciesId)
                val neighbors=before.filter { it.id!=a.id&&it.speciesId==a.speciesId&&distanceSquared(a,it)<=p.socialRadiusMetres*p.socialRadiusMetres }
                val flee=predator*p.predatorSensitivity+disturbance*0.65f
                val nextState=when {
                    flee>0.58f -> MarineBehaviorState.FLEEING
                    depth>p.diveCapacityMetres -> MarineBehaviorState.DIVING
                    a.energy<0.18f -> MarineBehaviorState.FORAGING
                    a.energy>0.82f && neighbors.size>=2 -> MarineBehaviorState.SCHOOLING
                    a.energy<0.35f -> MarineBehaviorState.RESTING
                    else -> MarineBehaviorState.FORAGING
                }
                val state=if(a.state==MarineBehaviorState.FLEEING&&flee>0.25f) MarineBehaviorState.FLEEING else nextState
                val speed=when(state) {
                    MarineBehaviorState.RESTING,MarineBehaviorState.BREEDING -> p.cruiseSpeedMetresPerSecond*0.15f
                    MarineBehaviorState.FLEEING -> p.maxSpeedMetresPerSecond
                    MarineBehaviorState.DIVING -> p.cruiseSpeedMetresPerSecond*0.65f
                    MarineBehaviorState.SCHOOLING -> p.cruiseSpeedMetresPerSecond*0.8f
                    else -> p.cruiseSpeedMetresPerSecond
                }
                var dx=currentX;var dz=currentZ
                if(state==MarineBehaviorState.FLEEING) { dx+=a.x*0.01f;dz+=a.z*0.01f }
                if(state==MarineBehaviorState.SCHOOLING&&neighbors.isNotEmpty()) {
                    dx+=neighbors.map { it.x-a.x }.average().toFloat()*0.08f
                    dz+=neighbors.map { it.z-a.z }.average().toFloat()*0.08f
                }
                val len=sqrt(dx*dx+dz*dz).coerceAtLeast(0.0001f);dx/=len;dz/=len
                val energyUse=(p.dailyEnergyNeed/86400f)*(dt*(if(state==MarineBehaviorState.FLEEING) 2.8f else if(state==MarineBehaviorState.RESTING) 0.35f else 1f))
                var energy=(a.energy-energyUse).coerceIn(0f,1f)
                if(state==MarineBehaviorState.FORAGING&&prey>0f) {
                    val bite=min(prey,p.dailyEnergyNeed*dt/86400f)
                    val gained=bite*p.feedingEfficiency/max(0.001f,p.dailyEnergyNeed)
                    energy=(energy+gained).coerceIn(0f,1f);prey-=bite;eaten+=bite
                }
                val health=(a.health-(if(energy<0.08f) 0.00002f*dt else 0f)-
                    (if(state==MarineBehaviorState.FLEEING) disturbance*0.000002f*dt else 0f)).coerceIn(0f,1f)
                agents[a.id]=a.copy(x=a.x+dx*speed*dt,y=(a.y+((p.preferredDepthMetres-depth).coerceIn(-1f,1f))*0.05f*dt).coerceAtLeast(-p.diveCapacityMetres),
                    z=a.z+dz*speed*dt,energy=energy,state=state,headingRadians=kotlin.math.atan2(dx,dz),
                    stateSeconds=if(state==a.state)a.stateSeconds+dt else 0f,health=health)
            }
            elapsedSeconds+=dt;left-=dt
        }
        val reports=agents.values.map { a ->
            val p=profiles.getValue(a.speciesId)
            MarineBehaviorReport(a.id,a.state,a.energy,Float3(a.x,a.y,a.z),p.cruiseSpeedMetresPerSecond,
                agents.values.count { it.id!=a.id&&it.speciesId==a.speciesId&&distanceSquared(a,it)<=p.socialRadiusMetres*p.socialRadiusMetres })
        }
        return MarineBehaviorAdvanceReport(deltaSeconds,eaten,MarineBehaviorState.values().associateWith { s->agents.values.count { it.state==s } },reports)
    }
    private fun distanceSquared(a:MarineBehaviorAgent,b:MarineBehaviorAgent):Float {
        val x=a.x-b.x;val y=a.y-b.y;val z=a.z-b.z;return x*x+y*y+z*z
    }
}
