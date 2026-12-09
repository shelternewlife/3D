package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.*

@Serializable enum class InfantryFormation { LINE, COLUMN, WEDGE, SQUARE }
@Serializable enum class InfantryOrder { HOLD, MOVE, ATTACK, RETREAT, PATROL }
@Serializable enum class InfantryRole { LEADER, RIFLEMAN, SUPPORT, MEDIC, SCOUT, SNIPER, RECON }
@Serializable data class InfantryMember(val characterId:String,val role:InfantryRole=InfantryRole.RIFLEMAN,val weaponId:String?=null) {
    init { require(characterId.isNotBlank()&&weaponId?.isNotBlank()!=false) }
}
@Serializable data class InfantrySquad(
    val id:String,val teamId:String,val members:List<InfantryMember>,val formation:InfantryFormation=InfantryFormation.WEDGE,
    val order:InfantryOrder=InfantryOrder.HOLD,val destination:Float3?=null,val spacing:Float=2f,
    val movementSpeed:Float=3.5f,val patrolPoints:List<Float3> = emptyList(),val patrolIndex:Int=0,
    val targetRange:Float=100f,val cohesionRadius:Float=12f
) {
    init {
        require(id.isNotBlank()&&teamId.isNotBlank()&&members.isNotEmpty()&&members.size<=64)
        require(members.map{it.characterId}.distinct().size==members.size)
        require(spacing.isFinite()&&spacing in 0.5f..12f&&movementSpeed.isFinite()&&movementSpeed in 0.1f..12f)
        require(patrolPoints.size<=64&&patrolIndex in 0..patrolPoints.size)
        require(targetRange.isFinite()&&targetRange in 1f..1000f&&cohesionRadius.isFinite()&&cohesionRadius in 1f..100f)
    }
}
@Serializable data class InfantrySquadSnapshot(val squads:List<InfantrySquad> = emptyList()) {
    init { require(squads.map{it.id}.distinct().size==squads.size) }
}
data class InfantryAdvanceResult(val snapshot:InfantrySquadSnapshot,val battleState:WeaponBattleState,val weaponEvents:List<WeaponEvent>,val events:List<String>)

/** Squad orders, formation steering, obstacle-aware movement and faction-filtered combat AI. */
class InfantrySquadSystem(initial:InfantrySquadSnapshot=InfantrySquadSnapshot()) {
    private val squads=linkedMapOf<String,InfantrySquad>().apply{initial.squads.forEach{put(it.id,it)}}
    fun squads()=squads.values.toList()
    fun squad(id:String)=squads[id]

    fun createSquad(scene:GameObjectScene,teams:TeamSystem,id:String,teamId:String,members:List<InfantryMember>,
        formation:InfantryFormation=InfantryFormation.WEDGE,spacing:Float=2f):InfantrySquad {
        require(id.isNotBlank()&&id !in squads&&teams.team(teamId)!=null)
        require(members.isNotEmpty()&&members.size<=64&&members.map{it.characterId}.distinct().size==members.size)
        members.forEach { member ->
            val character=scene.find(member.characterId)?:error("Infantry member is missing: "+member.characterId)
            require(character.active&&character.type==GameObjectType.CHARACTER&&character.character!=null){"Squad members must be active scene characters."}
        }
        val squad=InfantrySquad(id,teamId,members,formation,spacing=spacing)
        members.forEach{teams.assign(scene,it.characterId,teamId)}
        squads[id]=squad
        return squad
    }
    fun disband(scene:GameObjectScene,teams:TeamSystem,id:String):Boolean {
        val squad=squads.remove(id)?:return false
        squad.members.forEach{teams.leave(it.characterId)}
        return true
    }
    fun setFormation(id:String,formation:InfantryFormation,spacing:Float?=null):InfantrySquad {
        val old=squads[id]?:error("Squad not found.")
        val next=old.copy(formation=formation,spacing=spacing?:old.spacing)
        squads[id]=next;return next
    }
    fun move(id:String,destination:Float3,speed:Float?=null):InfantrySquad {
        require(listOf(destination.x,destination.y,destination.z).all{it.isFinite()})
        val old=squads[id]?:error("Squad not found.")
        val next=old.copy(order=InfantryOrder.MOVE,destination=destination,movementSpeed=speed?:old.movementSpeed)
        squads[id]=next;return next
    }
    fun attack(id:String,range:Float?=null):InfantrySquad {
        val old=squads[id]?:error("Squad not found.")
        val next=old.copy(order=InfantryOrder.ATTACK,targetRange=range?:old.targetRange)
        squads[id]=next;return next
    }
    fun hold(id:String):InfantrySquad {
        val old=squads[id]?:error("Squad not found.")
        val next=old.copy(order=InfantryOrder.HOLD,destination=null)
        squads[id]=next;return next
    }
    fun retreat(id:String,destination:Float3):InfantrySquad {
        require(listOf(destination.x,destination.y,destination.z).all{it.isFinite()})
        val old=squads[id]?:error("Squad not found.")
        val next=old.copy(order=InfantryOrder.RETREAT,destination=destination)
        squads[id]=next;return next
    }
    fun patrol(id:String,points:List<Float3>):InfantrySquad {
        require(points.size>=2&&points.size<=64&&points.all{listOf(it.x,it.y,it.z).all(Float::isFinite)})
        val old=squads[id]?:error("Squad not found.")
        val next=old.copy(order=InfantryOrder.PATROL,patrolPoints=points,patrolIndex=0,destination=points.first())
        squads[id]=next;return next
    }

    fun advance(scene:GameObjectScene,teams:TeamSystem,battleState:WeaponBattleState,deltaSeconds:Float):InfantryAdvanceResult {
        require(deltaSeconds.isFinite()&&deltaSeconds in 0f..0.25f)
        var battle=battleState
        val weaponEvents=mutableListOf<WeaponEvent>()
        val events=mutableListOf<String>()
        squads.values.toList().forEach { original ->
            var squad=squads[original.id]?:return@forEach
            val active=squad.members.mapNotNull{member->scene.find(member.characterId)?.takeIf{it.active&&it.character!=null}?.let{member to it}}
            if(active.isEmpty()){events.add("SQUAD_EMPTY:"+squad.id);return@forEach}
            if(active.size!=squad.members.size)events.add("SQUAD_CASUALTIES:"+squad.id+":"+(squad.members.size-active.size))
            if(squad.order==InfantryOrder.MOVE||squad.order==InfantryOrder.RETREAT||squad.order==InfantryOrder.PATROL) {
                var destination=squad.destination
                if(squad.order==InfantryOrder.PATROL&&destination!=null&&active.all{distanceXZ(it.second.transform.position,destination)<squad.spacing*0.7f}) {
                    val nextIndex=(squad.patrolIndex+1)%squad.patrolPoints.size
                    squad=squad.copy(patrolIndex=nextIndex,destination=squad.patrolPoints[nextIndex]);destination=squad.destination
                    squads[squad.id]=squad
                }
                if(destination!=null) {
                    val leader=active.first().second.transform.position
                    val dx=destination.x-leader.x;val dz=destination.z-leader.z
                    val len=sqrt(dx*dx+dz*dz).coerceAtLeast(0.001f)
                    val fx=dx/len;val fz=dz/len;val rx=fz;val rz=-fx
                    var allArrived=true
                    active.forEachIndexed{index,pair->
                        val (member,obj)=pair
                        val offset=formationOffset(squad.formation,index,active.size,squad.spacing)
                        val tx=destination.x+rx*offset.first+fx*offset.second
                        val tz=destination.z+rz*offset.first+fz*offset.second
                        val pos=obj.transform.position
                        val vx=tx-pos.x;val vz=tz-pos.z;val distance=sqrt(vx*vx+vz*vz)
                        if(distance>0.08f)allArrived=false
                        if(distance>0.08f&&deltaSeconds>0f){
                            val step=min(distance,min(obj.character!!.moveSpeed,squad.movementSpeed)*deltaSeconds)
                            val nx=pos.x+vx/distance*step;val nz=pos.z+vz/distance*step
                            if(!blocked(scene,obj.id,Float3(nx,pos.y,nz),obj.character!!.radius,obj.character!!.height)){
                                obj.transform=obj.transform.copy(position=Float3(nx,pos.y,nz))
                                obj.characterControllerState=obj.characterControllerState?.copy(velocity=Float3(vx/distance*squad.movementSpeed,0f,vz/distance*squad.movementSpeed),moveInput=Float3(vx/distance,0f,vz/distance))
                            } else events.add("SOLDIER_BLOCKED:"+member.characterId)
                        } else obj.characterControllerState=obj.characterControllerState?.copy(velocity=Float3(),moveInput=Float3())
                    }
                    if(allArrived) {
                        if(squad.order==InfantryOrder.MOVE||squad.order==InfantryOrder.RETREAT){squad=squad.copy(order=InfantryOrder.HOLD,destination=null);squads[squad.id]=squad;events.add("SQUAD_ARRIVED:"+squad.id)}
                    }
                }
            }
            if(squad.order==InfantryOrder.ATTACK){
                active.forEach attackMember@{(member,soldier)->
                    val weaponId=member.weaponId?:return@attackMember
                    if(battle.weapons[weaponId]==null||battle.weapons[weaponId]?.ownerId!=member.characterId)return@attackMember
                    val target=teams.selectTargets(scene,member.characterId,battle.health,squad.targetRange,1).firstOrNull()
                    if(target==null){battle=WeaponSystem.setTrigger(battle,weaponId,false,Float3(0f,0f,1f));return@attackMember}
                    val enemy=scene.find(target.objectId)?:return@attackMember
                    val a=soldier.transform.position;val b=enemy.transform.position
                    battle=WeaponSystem.setTrigger(battle,weaponId,true,Float3(b.x-a.x,b.y-a.y,b.z-a.z))
                }
                if(deltaSeconds>0f){
                    val fired=WeaponSystem.advance(scene,battle,deltaSeconds)
                    battle=fired.state;weaponEvents.addAll(fired.events)
                }
            }
        }
        return InfantryAdvanceResult(snapshot(),battle,weaponEvents,events)
    }
    fun snapshot()=InfantrySquadSnapshot(squads.values.toList())

    private fun formationOffset(formation:InfantryFormation,index:Int,count:Int,spacing:Float):Pair<Float,Float> {
        if(index==0)return 0f to 0f
        val n=index-1
        return when(formation){
            InfantryFormation.LINE->(if(n%2==0)1f else -1f)*((n/2)+1)*spacing to 0f
            InfantryFormation.COLUMN->0f to -(index*spacing)
            InfantryFormation.WEDGE->(if(n%2==0)1f else -1f)*(((n/2)+1)*spacing) to -(((n/2)+1)*spacing*0.8f)
            InfantryFormation.SQUARE->{val width=ceil(sqrt(count.toDouble())).toInt().coerceAtLeast(1);(n%width-width/2f)*spacing to -(n/width+1)*spacing}
        }
    }
    private fun blocked(scene:GameObjectScene,ignoreId:String,position:Float3,radius:Float,height:Float):Boolean {
        if(scene.environmentCollisionAt(position,Float3(radius,height*0.5f,radius)))return true
        return scene.all().any{obj->
            if(obj.id==ignoreId||!obj.active||obj.type==GameObjectType.CHARACTER||obj.collider?.let{it.enabled&&!it.isTrigger}!=true)return@any false
            val c=obj.collider!!
            val dx=abs(position.x-obj.transform.position.x);val dz=abs(position.z-obj.transform.position.z)
            dx<radius+(if(c.shape==ColliderShape.SPHERE)c.radius else 0.5f)*obj.transform.scale.x&&
                dz<radius+(if(c.shape==ColliderShape.SPHERE)c.radius else 0.5f)*obj.transform.scale.z&&
                abs(position.y-obj.transform.position.y)<height*0.5f+c.height*0.5f
        }
    }
    private fun distanceXZ(a:Float3,b:Float3):Float {val x=a.x-b.x;val z=a.z-b.z;return sqrt(x*x+z*z)}
}
