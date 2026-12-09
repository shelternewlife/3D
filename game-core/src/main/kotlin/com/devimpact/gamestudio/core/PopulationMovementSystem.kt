package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import java.util.PriorityQueue
import kotlin.math.*

@Serializable
enum class PopulationAgentKind { RESIDENT, WILDLIFE }

@Serializable
data class PopulationAgentState(
    val objectId: String,
    val kind: PopulationAgentKind,
    val destination: Float3? = null,
    val speed: Float = 1.4f,
    val waypointRadius: Float = 0.7f,
    val route: List<Float3> = emptyList(),
    val routeIndex: Int = 0,
    val waitSeconds: Float = 0f,
    val wanderSeconds: Float = 0f,
    val headingDegrees: Float = 0f,
    val moving: Boolean = false
) {
    init {
        require(objectId.isNotBlank())
        require(speed.isFinite() && speed in 0.1f..15f)
        require(waypointRadius.isFinite() && waypointRadius in 0.1f..5f)
        require(route.size <= 2048 && routeIndex in 0..route.size)
        require(waitSeconds.isFinite() && waitSeconds >= 0f)
        require(wanderSeconds.isFinite() && wanderSeconds >= 0f)
        require(headingDegrees.isFinite())
        destination?.let { require(listOf(it.x,it.y,it.z).all(Float::isFinite)) }
    }
}

@Serializable
data class PopulationMovementSnapshot(
    val agents: List<PopulationAgentState> = emptyList(),
    val vehicleIds: List<String> = emptyList(),
    val simulationTimeSeconds: Float = 0f
) {
    init {
        require(agents.map { it.objectId }.distinct().size == agents.size)
        require(vehicleIds.distinct().size == vehicleIds.size)
        require(simulationTimeSeconds.isFinite() && simulationTimeSeconds >= 0f)
    }
}

data class PopulationMovementReport(
    val movedResidents: Int,
    val movedWildlife: Int,
    val advancedVehicles: Int,
    val blockedAgents: Int,
    val simulationTimeSeconds: Float
)

/**
 * World-level locomotion for autonomous residents, wildlife and traffic.
 * Resident routes use a bounded 8-way A* grid with scene/environment collision checks.
 * Wildlife uses deterministic roaming, group cohesion and separation.
 * Vehicles are driven through the existing vehicle autopilot and dynamics systems.
 */
class PopulationMovementSystem(
    private val scene: GameObjectScene,
    initial: PopulationMovementSnapshot = PopulationMovementSnapshot(),
    private val navigationCellSize: Float = 2f
) {
    private val agents = linkedMapOf<String, PopulationAgentState>().apply { initial.agents.forEach { put(it.objectId,it) } }
    private val vehicleIds = linkedSetOf<String>().apply { addAll(initial.vehicleIds) }
    private var simulationTime = initial.simulationTimeSeconds

    init {
        require(navigationCellSize.isFinite() && navigationCellSize in 0.5f..8f)
        agents.values.forEach { require(scene.find(it.objectId) != null) { "Population object missing: ${it.objectId}" } }
        vehicleIds.forEach { id -> require(scene.find(id)?.vehicle != null) { "Vehicle object missing: $id" } }
    }

    fun registerResident(objectId: String, speed: Float = 1.4f): PopulationAgentState {
        val obj = scene.find(objectId) ?: error("Resident object not found.")
        require(obj.active && obj.type == GameObjectType.CHARACTER && obj.character != null) {
            "Residents must be active scene characters with a CharacterComponent."
        }
        require(objectId !in agents)
        return PopulationAgentState(objectId, PopulationAgentKind.RESIDENT, speed = speed).also { agents[objectId] = it }
    }

    fun registerWildlife(objectId: String, speed: Float = 1.1f): PopulationAgentState {
        val obj = scene.find(objectId) ?: error("Wildlife object not found.")
        require(obj.active && obj.type != GameObjectType.CHARACTER && obj.vehicle == null)
        require(objectId !in agents)
        return PopulationAgentState(objectId, PopulationAgentKind.WILDLIFE, speed = speed).also { agents[objectId] = it }
    }

    fun unregister(objectId: String) { agents.remove(objectId) }

    fun setDestination(objectId: String, destination: Float3, speed: Float? = null) {
        require(listOf(destination.x,destination.y,destination.z).all(Float::isFinite))
        val state = agents[objectId] ?: error("Population agent is not registered.")
        val obj = scene.find(objectId) ?: error("Population object not found.")
        val route = if (state.kind == PopulationAgentKind.RESIDENT) planRoute(obj.transform.position,destination,objectId) else listOf(destination)
        agents[objectId] = state.copy(
            destination = destination,
            speed = speed ?: state.speed,
            route = route,
            routeIndex = 0,
            waitSeconds = 0f,
            moving = route.isNotEmpty()
        )
    }

    fun clearDestination(objectId: String) {
        val state = agents[objectId] ?: error("Population agent is not registered.")
        agents[objectId] = state.copy(destination=null,route=emptyList(),routeIndex=0,moving=false)
    }

    fun registerVehicle(vehicleId: String, destinations: List<Float3>, targetSpeed: Float = 8f) {
        require(vehicleId !in vehicleIds)
        VehicleNavigationSystem.start(scene,vehicleId,destinations,targetSpeed)
        vehicleIds += vehicleId
    }

    fun unregisterVehicle(vehicleId: String, stopAutopilot: Boolean = true) {
        if (vehicleId in vehicleIds && stopAutopilot) VehicleNavigationSystem.stop(scene,vehicleId)
        vehicleIds.remove(vehicleId)
    }

    fun agents(): List<PopulationAgentState> = agents.values.toList()
    fun snapshot() = PopulationMovementSnapshot(agents.values.toList(),vehicleIds.toList(),simulationTime)

    fun advance(deltaSeconds: Float): PopulationMovementReport {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..2f)
        if (deltaSeconds == 0f) return report(0,0,0,0)
        var remaining = deltaSeconds
        var residentsMoved=0; var wildlifeMoved=0; var vehiclesAdvanced=0; var blocked=0
        while (remaining > 0.00001f) {
            val dt = min(remaining,0.05f)
            val before = agents.values.toList()
            before.filter { it.kind == PopulationAgentKind.RESIDENT }.forEach { state ->
                val moved = advanceResident(state,dt)
                if (moved) residentsMoved++ else if (state.moving) blocked++
            }
            before.filter { it.kind == PopulationAgentKind.WILDLIFE }.forEach { state ->
                val moved = advanceWildlife(state,dt,before)
                if (moved) wildlifeMoved++ else if (state.moving) blocked++
            }
            vehicleIds.toList().forEach { id ->
                val obj = scene.find(id) ?: run { vehicleIds.remove(id); return@forEach }
                if (obj.vehicle == null) { vehicleIds.remove(id); return@forEach }
                val input = VehicleNavigationSystem.advance(scene,id,dt)
                VehicleSystem.advance(scene,id,input,dt)
                vehiclesAdvanced++
            }
            simulationTime += dt
            remaining -= dt
        }
        return report(residentsMoved,wildlifeMoved,vehiclesAdvanced,blocked)
    }

    private fun advanceResident(state: PopulationAgentState, dt: Float): Boolean {
        val obj = scene.find(state.objectId) ?: return false
        if (!obj.active || state.destination == null || !state.moving) return false
        var routeIndex=state.routeIndex
        var target=state.route.getOrNull(routeIndex) ?: state.destination
        var position=obj.transform.position
        var dx=target.x-position.x; var dz=target.z-position.z
        var distance=hypot(dx,dz)
        while(distance<=state.waypointRadius && routeIndex<state.route.lastIndex) {
            routeIndex++;target=state.route[routeIndex]
            dx=target.x-position.x;dz=target.z-position.z;distance=hypot(dx,dz)
        }
        if(distance<=state.waypointRadius && routeIndex>=state.route.lastIndex) {
            agents[state.objectId]=state.copy(routeIndex=routeIndex,moving=false,waitSeconds=0f)
            return false
        }
        val desiredX=dx/distance.coerceAtLeast(0.0001f)
        val desiredZ=dz/distance.coerceAtLeast(0.0001f)
        val avoid=avoidance(position,desiredX,desiredZ,obj.character?.radius ?: 0.35f,state.objectId)
        val step=min(state.speed*dt,distance)
        val candidate=Float3(position.x+avoid.first*step,position.y,position.z+avoid.second*step)
        if (isBlocked(candidate,obj.character?.radius ?: 0.35f,obj.character?.height ?: 1.8f,state.objectId)) {
            agents[state.objectId]=state.copy(waitSeconds=state.waitSeconds+dt)
            if(state.waitSeconds>1.25f) {
                val newRoute=planRoute(position,state.destination,state.objectId)
                agents[state.objectId]=state.copy(route=newRoute,routeIndex=0,waitSeconds=0f,moving=newRoute.isNotEmpty())
            }
            return false
        }
        val heading=Math.toDegrees(atan2(avoid.first.toDouble(),avoid.second.toDouble())).toFloat()
        obj.transform=obj.transform.copy(position=candidate,rotationDegrees=obj.transform.rotationDegrees.copy(y=heading))
        obj.characterControllerState=obj.characterControllerState?.copy(
            moveInput=Float3(avoid.first,0f,avoid.second),
            velocity=Float3(avoid.first*state.speed,0f,avoid.second*state.speed),
            smoothedSpeed=state.speed
        )
        agents[state.objectId]=state.copy(routeIndex=routeIndex,headingDegrees=heading,waitSeconds=0f,moving=true)
        return true
    }

    private fun advanceWildlife(state: PopulationAgentState, dt: Float, population: List<PopulationAgentState>): Boolean {
        val obj=scene.find(state.objectId) ?: return false
        if(!obj.active) return false
        var next=state
        if(state.destination==null || !state.moving || state.wanderSeconds<=0f) {
            val seed=(state.objectId.hashCode().toLong()*31L + (simulationTime*10).toLong()*17L).toInt()
            val angle=((seed xor (seed ushr 16)) and 0x7fffffff).toFloat()/Int.MAX_VALUE.toFloat()*2f*PI.toFloat()
            val radius=3f+((seed ushr 8) and 7).toFloat()
            val destination=Float3(obj.transform.position.x+cos(angle)*radius,obj.transform.position.y,obj.transform.position.z+sin(angle)*radius)
            next=state.copy(destination=destination,route=listOf(destination),routeIndex=0,wanderSeconds=2.5f+radius*0.15f,moving=true)
        }
        val target=next.route.getOrNull(next.routeIndex) ?: next.destination ?: return false
        val p=obj.transform.position
        val dx=target.x-p.x;val dz=target.z-p.z;val distance=hypot(dx,dz)
        if(distance<0.35f) {
            agents[state.objectId]=next.copy(destination=null,route=emptyList(),moving=false,wanderSeconds=(next.wanderSeconds-dt).coerceAtLeast(0f))
            return false
        }
        var vx=dx/distance;var vz=dz/distance
        var sepX=0f;var sepZ=0f;var neighbors=0
        population.filter { it.kind==PopulationAgentKind.WILDLIFE && it.objectId!=state.objectId }.forEach { other ->
            val op=scene.find(other.objectId)?.transform?.position ?: return@forEach
            val ox=p.x-op.x;val oz=p.z-op.z;val d2=ox*ox+oz*oz
            if(d2 in 0.0001f..4f) { sepX+=ox/d2;sepZ+=oz/d2;neighbors++ }
        }
        if(neighbors>0) { vx+=sepX*0.22f;vz+=sepZ*0.22f }
        val len=hypot(vx,vz).coerceAtLeast(0.0001f);vx/=len;vz/=len
        val step=min(next.speed*dt,distance)
        val candidate=Float3(p.x+vx*step,p.y,p.z+vz*step)
        if(isBlocked(candidate,0.3f,0.8f,state.objectId)) {
            agents[state.objectId]=next.copy(destination=null,moving=false,wanderSeconds=0f)
            return false
        }
        val heading=Math.toDegrees(atan2(vx.toDouble(),vz.toDouble())).toFloat()
        obj.transform=obj.transform.copy(position=candidate,rotationDegrees=obj.transform.rotationDegrees.copy(y=heading))
        agents[state.objectId]=next.copy(headingDegrees=heading,wanderSeconds=(next.wanderSeconds-dt).coerceAtLeast(0f),moving=true)
        return true
    }

    private fun avoidance(p:Float3,dx:Float,dz:Float,radius:Float,id:String):Pair<Float,Float> {
        var ax=0f;var az=0f
        scene.all().forEach { other ->
            if(other.id==id || !other.active || other.parentId==id) return@forEach
            val c=other.collider ?: return@forEach
            if(!c.enabled || c.isTrigger || other.rigidBody?.isKinematic==false) return@forEach
            val ox=p.x-other.transform.position.x;val oz=p.z-other.transform.position.z
            val d=hypot(ox,oz)
            val clearance=radius+(if(c.shape==ColliderShape.SPHERE)c.radius else max(c.radius,0.5f))+0.8f
            if(d>0.001f && d<clearance+2.2f) {
                val weight=((clearance+2.2f-d)/(clearance+2.2f)).coerceAtLeast(0f)
                ax+=ox/d*weight;az+=oz/d*weight
            }
        }
        val x=dx+ax*0.85f;val z=dz+az*0.85f;val l=hypot(x,z).coerceAtLeast(0.0001f)
        return (x/l) to (z/l)
    }

    private fun isBlocked(p:Float3,radius:Float,height:Float,id:String):Boolean {
        if(scene.environmentCollisionAt(p,Float3(radius,height*0.5f,radius))) return true
        return scene.all().any { other ->
            if(other.id==id || other.parentId==id || !other.active || other.type==GameObjectType.PLANE) false
            else {
                val c=other.collider
                if(c==null || !c.enabled || c.isTrigger || other.rigidBody?.isKinematic==false) false
                else {
                    val hx=if(c.shape==ColliderShape.SPHERE)c.radius*other.transform.scale.x else c.radius*other.transform.scale.x
                    val hz=if(c.shape==ColliderShape.SPHERE)c.radius*other.transform.scale.z else c.radius*other.transform.scale.z
                    abs(p.x-other.transform.position.x)<radius+hx &&
                        abs(p.z-other.transform.position.z)<radius+hz &&
                        abs(p.y-other.transform.position.y)<height*0.5f+c.height*0.5f
                }
            }
        }
    }

    private data class Cell(val x:Int,val z:Int)
    private data class Node(val cell:Cell,val score:Float)
    private fun planRoute(start:Float3,goal:Float3,id:String):List<Float3> {
        val cellSize=navigationCellSize
        fun cell(p:Float3)=Cell(round(p.x/cellSize).toInt(),round(p.z/cellSize).toInt())
        val from=cell(start);val to=cell(goal)
        if(from==to)return listOf(goal)
        val margin=12
        val minX=min(from.x,to.x)-margin;val maxX=max(from.x,to.x)+margin
        val minZ=min(from.z,to.z)-margin;val maxZ=max(from.z,to.z)+margin
        if((maxX-minX).toLong()*(maxZ-minZ).toLong()>12000L)return emptyList()
        fun blocked(c:Cell):Boolean {
            if(c==from)return false
            val p=Float3(c.x*cellSize,start.y,c.z*cellSize)
            return isBlocked(p,0.4f,1.8f,id)
        }
        if(blocked(to))return emptyList()
        val open=PriorityQueue<Node>(compareBy { it.score })
        val costs=hashMapOf(from to 0f);val parents=hashMapOf<Cell,Cell>()
        fun heuristic(c:Cell):Float { val x=abs(c.x-to.x).toFloat();val z=abs(c.z-to.z).toFloat();return max(x,z)+0.4142f*min(x,z) }
        open+=Node(from,heuristic(from))
        val dirs=listOf(Cell(1,0),Cell(-1,0),Cell(0,1),Cell(0,-1),Cell(1,1),Cell(1,-1),Cell(-1,1),Cell(-1,-1))
        var visited=0
        while(open.isNotEmpty() && visited++<9000) {
            val current=open.remove().cell
            if(current==to) {
                val cells=mutableListOf(current);var cursor=current
                while(cursor!=from) { cursor=parents[cursor] ?: return emptyList();cells+=cursor }
                cells.reverse()
                return cells.drop(1).map { Float3(it.x*cellSize,start.y,it.z*cellSize) }+goal
            }
            val base=costs[current] ?: continue
            dirs.forEach { d ->
                val n=Cell(current.x+d.x,current.z+d.z)
                if(n.x !in minX..maxX || n.z !in minZ..maxZ || blocked(n))return@forEach
                if(d.x!=0 && d.z!=0 && (blocked(Cell(current.x+d.x,current.z)) || blocked(Cell(current.x,current.z+d.z))))return@forEach
                val cost=base+if(d.x!=0 && d.z!=0)1.4142f else 1f
                if(cost<(costs[n] ?: Float.POSITIVE_INFINITY)) { costs[n]=cost;parents[n]=current;open+=Node(n,cost+heuristic(n)) }
            }
        }
        return emptyList()
    }

    private fun report(r:Int,w:Int,v:Int,b:Int)=PopulationMovementReport(r,w,v,b,simulationTime)
}
