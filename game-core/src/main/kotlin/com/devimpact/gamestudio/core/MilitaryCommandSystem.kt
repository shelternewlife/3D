package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.cos
import kotlin.math.sin

@Serializable enum class MilitaryRank(val level:Int) { RECRUIT(0), PRIVATE(1), CORPORAL(2), SERGEANT(3), LIEUTENANT(4), CAPTAIN(5), MAJOR(6), COLONEL(7), GENERAL(8) }
@Serializable enum class MilitaryUnitKind { INFANTRY, RECONNAISSANCE, SUPPORT, COMMAND }
@Serializable enum class MilitaryFormation { LINE, COLUMN, WEDGE, SQUARE }
@Serializable enum class MilitaryOrderKind { HOLD, MOVE, PATROL, DEFEND, ATTACK, RETREAT, REGROUP }
@Serializable enum class MilitaryOrderStatus { ISSUED, EXECUTING, COMPLETED, CANCELLED }
@Serializable enum class MilitaryStrategy { ADVANCE, DEFENSIVE, FLANK, WITHDRAW, CONCENTRATE }
@Serializable data class MilitarySoldier(val characterId:String,val rank:MilitaryRank=MilitaryRank.RECRUIT,val specialty:String="INFANTRY",val unitId:String?=null,val active:Boolean=true) {
 init { require(characterId.isNotBlank()&&specialty.isNotBlank()&&(unitId==null||unitId.isNotBlank())) }
}
@Serializable data class MilitaryUnit(val id:String,val name:String,val kind:MilitaryUnitKind,val organizationId:String,val commanderId:String,val soldierIds:Set<String>,val formation:MilitaryFormation=MilitaryFormation.LINE,val rallyPoint:Float3,val morale:Float=100f) {
 init { require(listOf(id,name,organizationId,commanderId).all{it.isNotBlank()}&&soldierIds.isNotEmpty()&&commanderId in soldierIds&&morale.isFinite()&&morale in 0f..100f) }
}
@Serializable data class MilitaryOrder(val id:String,val unitId:String,val issuerId:String,val kind:MilitaryOrderKind,val target:Float3?,val issuedAtSeconds:Double,val status:MilitaryOrderStatus=MilitaryOrderStatus.ISSUED,val completedSoldiers:Set<String> = emptySet()) {
 init { require(listOf(id,unitId,issuerId).all{it.isNotBlank()}&&issuedAtSeconds.isFinite()&&issuedAtSeconds>=0.0) }
}
@Serializable data class MilitaryPlan(val id:String,val unitIds:Set<String>,val strategy:MilitaryStrategy,val objective:Float3,val phase:Int=0,val active:Boolean=true) {
 init { require(id.isNotBlank()&&unitIds.isNotEmpty()&&listOf(objective.x,objective.y,objective.z).all{it.isFinite()}&&phase>=0) }
}
@Serializable data class MilitarySnapshot(val soldiers:List<MilitarySoldier> = emptyList(),val units:List<MilitaryUnit> = emptyList(),val orders:List<MilitaryOrder> = emptyList(),val plans:List<MilitaryPlan> = emptyList(),val elapsedSeconds:Double=0.0) {
 init { require(soldiers.map{it.characterId}.distinct().size==soldiers.size&&units.map{it.id}.distinct().size==units.size&&orders.map{it.id}.distinct().size==orders.size&&plans.map{it.id}.distinct().size==plans.size&&elapsedSeconds.isFinite()&&elapsedSeconds>=0.0) }
}
data class MilitaryUpdate(val snapshot:MilitarySnapshot,val events:List<String>)

/** Scene-backed chain of command. Orders produce navigation destinations; formations and plans continuously redistribute units. */
class MilitaryCommandSystem(private val scene:GameObjectScene,private val movement:PopulationMovementSystem,initial:MilitarySnapshot=MilitarySnapshot()) {
 private val soldiers=linkedMapOf<String,MilitarySoldier>().apply{initial.soldiers.forEach{put(it.characterId,it)}}
 private val units=linkedMapOf<String,MilitaryUnit>().apply{initial.units.forEach{put(it.id,it)}}
 private val orders=linkedMapOf<String,MilitaryOrder>().apply{initial.orders.forEach{put(it.id,it)}}
 private val plans=linkedMapOf<String,MilitaryPlan>().apply{initial.plans.forEach{put(it.id,it)}}
 private var elapsed=initial.elapsedSeconds
 fun snapshot()=MilitarySnapshot(soldiers.values.toList(),units.values.toList(),orders.values.toList(),plans.values.toList(),elapsed)
 fun soldier(id:String)=soldiers[id]
 fun unit(id:String)=units[id]
 fun enlist(characterId:String,rank:MilitaryRank=MilitaryRank.RECRUIT,specialty:String="INFANTRY"):MilitarySoldier {
  val obj=scene.find(characterId)?:error("Soldier scene character missing.")
  require(obj.active&&obj.type==GameObjectType.CHARACTER&&obj.character!=null&&characterId !in soldiers)
  if(movement.agents().none{it.objectId==characterId})movement.registerResident(characterId,2.4f)
  return MilitarySoldier(characterId,rank,specialty).also{soldiers[characterId]=it}
 }
 fun promote(characterId:String,newRank:MilitaryRank,approverId:String):MilitarySoldier {
  val old=soldiers[characterId]?:error("Soldier is not enlisted.")
  require(old.active&&(soldiers[approverId]?.rank?.level ?: -1) >= MilitaryRank.CAPTAIN.level){"Only a captain or higher can approve promotions."}
  require(newRank.level>old.rank.level&&newRank.level<=soldiers[approverId]!!.rank.level)
  return old.copy(rank=newRank).also{soldiers[characterId]=it}
 }
 fun createUnit(id:String,name:String,kind:MilitaryUnitKind,organizationId:String,commanderId:String,soldierIds:Set<String>,formation:MilitaryFormation,rallyPoint:Float3):MilitaryUnit {
  require(id !in units&&soldierIds.size>=2&&commanderId in soldierIds)
  val commander=soldiers[commanderId]?:error("Unit commander is not enlisted.")
  require(commander.rank.level>=MilitaryRank.LIEUTENANT.level&&soldierIds.all{sid->soldiers[sid]?.let{it.active&&it.unitId==null}==true})
  require(listOf(rallyPoint.x,rallyPoint.y,rallyPoint.z).all{it.isFinite()})
  val unit=MilitaryUnit(id,name,kind,organizationId,commanderId,soldierIds,formation,rallyPoint)
  units[id]=unit;soldierIds.forEach{sid->soldiers[sid]=soldiers.getValue(sid).copy(unitId=id)}
  return unit
 }
 fun changeFormation(unitId:String,formation:MilitaryFormation):MilitaryUnit {
  val old=units[unitId]?:error("Military unit missing.")
  return old.copy(formation=formation).also{units[unitId]=it}
 }
 fun issueOrder(id:String,unitId:String,issuerId:String,kind:MilitaryOrderKind,target:Float3?=null):MilitaryOrder {
  require(id !in orders)
  val unit=units[unitId]?:error("Unit missing.");val issuer=soldiers[issuerId]?:error("Issuer is not enlisted.")
  require(issuer.active&&issuer.unitId==unitId&&(issuerId==unit.commanderId||issuer.rank.level>=(soldiers[unit.commanderId]?.rank?.level?:Int.MAX_VALUE)))
  require(kind !in setOf(MilitaryOrderKind.MOVE,MilitaryOrderKind.PATROL,MilitaryOrderKind.DEFEND,MilitaryOrderKind.ATTACK)||target!=null)
  target?.let{require(listOf(it.x,it.y,it.z).all(Float::isFinite))}
  val order=MilitaryOrder(id,unitId,issuerId,kind,target,elapsed)
  orders[id]=order;executeOrder(order,unit);return orders.getValue(id)
 }
 fun createPlan(id:String,unitIds:Set<String>,strategy:MilitaryStrategy,objective:Float3):MilitaryPlan {
  require(id !in plans&&unitIds.isNotEmpty()&&unitIds.all{it in units})
  val plan=MilitaryPlan(id,unitIds,strategy,objective);plans[id]=plan
  applyPlan(plan);return plan
 }
 fun advance(deltaSeconds:Float):MilitaryUpdate {
  require(deltaSeconds.isFinite()&&deltaSeconds in 0f..2f);elapsed+=deltaSeconds
  val emitted=mutableListOf<String>()
  orders.values.filter{it.status==MilitaryOrderStatus.EXECUTING}.toList().forEach{o->
   val unit=units[o.unitId]?:return@forEach
   val arrived=unit.soldierIds.filter{sid->val agent=movement.agents().firstOrNull{it.objectId==sid};agent?.moving!=true}
   val active=unit.soldierIds.count{soldiers[it]?.active==true}
   val done=when(o.kind){MilitaryOrderKind.HOLD->true;MilitaryOrderKind.MOVE,MilitaryOrderKind.DEFEND,MilitaryOrderKind.ATTACK,MilitaryOrderKind.RETREAT,MilitaryOrderKind.REGROUP->arrived.size>=active;MilitaryOrderKind.PATROL->false}
   if(done){orders[o.id]=o.copy(status=MilitaryOrderStatus.COMPLETED,completedSoldiers=arrived.toSet());emitted+="ORDER_COMPLETED:${o.id}"}
  }
  plans.values.filter{it.active}.forEach(::applyPlan)
  return MilitaryUpdate(snapshot(),emitted)
 }
 private fun executeOrder(order:MilitaryOrder,unit:MilitaryUnit) {
  if(order.kind==MilitaryOrderKind.HOLD){unit.soldierIds.forEach{movement.clearDestination(it)};orders[order.id]=order.copy(status=MilitaryOrderStatus.COMPLETED);return}
  val target=order.target?:unit.rallyPoint
  unit.soldierIds.forEachIndexed{index,id->
   val soldier=soldiers[id]?:return@forEachIndexed;if(!soldier.active)return@forEachIndexed
   val offset=formationOffset(unit.formation,index,unit.soldierIds.size)
   val destination=Float3(target.x+offset.x,target.y,target.z+offset.z)
   movement.setDestination(id,destination,when(order.kind){MilitaryOrderKind.RETREAT->3.2f;MilitaryOrderKind.PATROL->1.7f;else->2.6f})
  }
  orders[order.id]=order.copy(status=MilitaryOrderStatus.EXECUTING)
 }
 private fun applyPlan(plan:MilitaryPlan) {
  val activeUnits=plan.unitIds.mapNotNull{units[it]}
  activeUnits.forEachIndexed{index,unit->
   val count=activeUnits.size.coerceAtLeast(1);val angle=2.0*Math.PI*index/count
   val radius=when(plan.strategy){MilitaryStrategy.FLANK->18f;MilitaryStrategy.DEFENSIVE->12f;MilitaryStrategy.CONCENTRATE->3f;MilitaryStrategy.WITHDRAW->24f;MilitaryStrategy.ADVANCE->8f}
   val target=Float3(plan.objective.x+cos(angle).toFloat()*radius,plan.objective.y,plan.objective.z+sin(angle).toFloat()*radius)
   val commander=soldiers[unit.commanderId]?:return@forEachIndexed
   val orderId="plan:${plan.id}:${unit.id}"
   if(orders[orderId]?.status !in setOf(MilitaryOrderStatus.EXECUTING,MilitaryOrderStatus.COMPLETED)){
    issueOrder(orderId,unit.id,commander.characterId,if(plan.strategy==MilitaryStrategy.WITHDRAW)MilitaryOrderKind.RETREAT else if(plan.strategy==MilitaryStrategy.DEFENSIVE)MilitaryOrderKind.DEFEND else MilitaryOrderKind.MOVE,target)
   }
  }
 }
 private fun formationOffset(formation:MilitaryFormation,index:Int,size:Int):Float3 {
  val i=index.toFloat();return when(formation){
   MilitaryFormation.LINE->Float3((i-(size-1)/2f)*2.2f,0f,0f)
   MilitaryFormation.COLUMN->Float3(0f,0f,i*2.2f)
   MilitaryFormation.WEDGE->{val row=(kotlin.math.sqrt(i*2f).toInt()+1);val side=if(index%2==0)1f else -1f;Float3(side*row*1.6f,0f,row*1.8f)}
   MilitaryFormation.SQUARE->Float3((index%kotlin.math.ceil(kotlin.math.sqrt(size.toDouble())).toInt()).toFloat()*2f,0f,(index/kotlin.math.ceil(kotlin.math.sqrt(size.toDouble())).toInt()).toFloat()*2f)
  }
 }
}
