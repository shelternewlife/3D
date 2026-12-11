package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

@Serializable enum class MilitaryRank(val level:Int) { RECRUIT(0), PRIVATE(1), CORPORAL(2), SERGEANT(3), LIEUTENANT(4), CAPTAIN(5), MAJOR(6), COLONEL(7), GENERAL(8) }
@Serializable enum class MilitaryUnitKind { INFANTRY, RECONNAISSANCE, SUPPORT, COMMAND }
@Serializable enum class MilitaryFormation { LINE, COLUMN, WEDGE, SQUARE }
@Serializable enum class MilitaryOrderKind { HOLD, MOVE, PATROL, DEFEND, ATTACK, RETREAT, REGROUP }
@Serializable enum class MilitaryOrderStatus { ISSUED, EXECUTING, COMPLETED, CANCELLED }
@Serializable enum class MilitaryStrategy { ADVANCE, DEFENSIVE, FLANK, WITHDRAW, CONCENTRATE }
@Serializable data class MilitarySoldier(val characterId:String,val rank:MilitaryRank=MilitaryRank.RECRUIT,val specialty:String="INFANTRY",val unitId:String?=null,val active:Boolean=true) { init { require(characterId.isNotBlank()&&specialty.isNotBlank()&&(unitId==null||unitId.isNotBlank())) } }
@Serializable data class MilitaryUnit(val id:String,val name:String,val kind:MilitaryUnitKind,val organizationId:String,val commanderId:String,val soldierIds:Set<String>,val formation:MilitaryFormation=MilitaryFormation.LINE,val rallyPoint:Float3,val morale:Float=100f,val supply:Float=100f) { init { require(listOf(id,name,organizationId,commanderId).all{it.isNotBlank()}&&soldierIds.isNotEmpty()&&commanderId in soldierIds&&morale.isFinite()&&morale in 0f..100f&&supply.isFinite()&&supply in 0f..100f) } }
@Serializable data class MilitaryOrder(val id:String,val unitId:String,val issuerId:String,val kind:MilitaryOrderKind,val target:Float3?,val issuedAtSeconds:Double,val status:MilitaryOrderStatus=MilitaryOrderStatus.ISSUED,val completedSoldiers:Set<String> = emptySet(),val targetOrganizationId:String?=null) { init { require(listOf(id,unitId,issuerId).all{it.isNotBlank()}&&issuedAtSeconds.isFinite()&&issuedAtSeconds>=0.0&&(targetOrganizationId==null||targetOrganizationId.isNotBlank())) } }
@Serializable data class MilitaryPlan(val id:String,val unitIds:Set<String>,val strategy:MilitaryStrategy,val objective:Float3,val phase:Int=0,val active:Boolean=true) { init { require(id.isNotBlank()&&unitIds.isNotEmpty()&&listOf(objective.x,objective.y,objective.z).all{it.isFinite()}&&phase>=0) } }
@Serializable data class MilitarySupplyDepot(val id:String,val position:Float3,val stock:Float,val radius:Float) { init { require(id.isNotBlank()&&listOf(position.x,position.y,position.z).all{it.isFinite()}&&stock.isFinite()&&stock>=0f&&radius.isFinite()&&radius>0f) } }
@Serializable data class MilitarySnapshot(val soldiers:List<MilitarySoldier> = emptyList(),val units:List<MilitaryUnit> = emptyList(),val orders:List<MilitaryOrder> = emptyList(),val plans:List<MilitaryPlan> = emptyList(),val elapsedSeconds:Double=0.0,val depots:List<MilitarySupplyDepot> = emptyList()) { init { require(soldiers.map{it.characterId}.distinct().size==soldiers.size&&units.map{it.id}.distinct().size==units.size&&orders.map{it.id}.distinct().size==orders.size&&plans.map{it.id}.distinct().size==plans.size&&depots.map{it.id}.distinct().size==depots.size&&elapsedSeconds.isFinite()&&elapsedSeconds>=0.0) } }
data class MilitaryUpdate(val snapshot:MilitarySnapshot,val events:List<String>)
data class MilitaryPlanAssessment(val unitId:String,val chosenPosition:Float3,val terrainPenalty:Float,val enemyThreat:Float,val supplyPenalty:Float,val totalCost:Float)

/** Scene-linked command, conflict combat enlistment, supply logistics and terrain/threat-aware objective selection. */
class MilitaryCommandSystem(private val scene:GameObjectScene,private val movement:PopulationMovementSystem,initial:MilitarySnapshot=MilitarySnapshot()) {
 private val soldiers=linkedMapOf<String,MilitarySoldier>().apply{initial.soldiers.forEach{put(it.characterId,it)}}
 private val units=linkedMapOf<String,MilitaryUnit>().apply{initial.units.forEach{put(it.id,it)}}
 private val orders=linkedMapOf<String,MilitaryOrder>().apply{initial.orders.forEach{put(it.id,it)}}
 private val plans=linkedMapOf<String,MilitaryPlan>().apply{initial.plans.forEach{put(it.id,it)}}
 private val depots=linkedMapOf<String,MilitarySupplyDepot>().apply{initial.depots.forEach{put(it.id,it)}}
 private val assessments=linkedMapOf<String,MilitaryPlanAssessment>()
 private var organizations:SocialOrganizationSystem?=null
 private var combat:SocialConflictCombatSystem?=null
 private var elapsed=initial.elapsedSeconds
 fun bindCombat(organizations:SocialOrganizationSystem?,combat:SocialConflictCombatSystem?){this.organizations=organizations;this.combat=combat}
 fun snapshot()=MilitarySnapshot(soldiers.values.toList(),units.values.toList(),orders.values.toList(),plans.values.toList(),elapsed,depots.values.toList())
 fun soldier(id:String)=soldiers[id]
 fun unit(id:String)=units[id]
 fun planAssessment(unitId:String)=assessments[unitId]
 fun enlist(characterId:String,rank:MilitaryRank=MilitaryRank.RECRUIT,specialty:String="INFANTRY"):MilitarySoldier {
  val obj=scene.find(characterId)?:error("Soldier scene character missing.");require(obj.active&&obj.type==GameObjectType.CHARACTER&&obj.character!=null&&characterId !in soldiers)
  if(movement.agents().none{it.objectId==characterId})movement.registerResident(characterId,2.4f)
  return MilitarySoldier(characterId,rank,specialty).also{soldiers[characterId]=it}
 }
 fun promote(characterId:String,newRank:MilitaryRank,approverId:String):MilitarySoldier {
  val old=soldiers[characterId]?:error("Soldier is not enlisted.");val approver=soldiers[approverId]?:error("Approver is not enlisted.")
  require(old.active&&approver.active&&approver.rank.level>=MilitaryRank.CAPTAIN.level){"Only a captain or higher can approve promotions."}
  require(newRank.level>old.rank.level&&newRank.level<=approver.rank.level)
  return old.copy(rank=newRank).also{soldiers[characterId]=it}
 }
 fun createUnit(id:String,name:String,kind:MilitaryUnitKind,organizationId:String,commanderId:String,soldierIds:Set<String>,formation:MilitaryFormation,rallyPoint:Float3):MilitaryUnit {
  require(id !in units&&soldierIds.size>=2&&commanderId in soldierIds);val commander=soldiers[commanderId]?:error("Unit commander is not enlisted.")
  require(commander.rank.level>=MilitaryRank.LIEUTENANT.level&&soldierIds.all{sid->soldiers[sid]?.let{it.active&&it.unitId==null}==true})
  require(listOf(rallyPoint.x,rallyPoint.y,rallyPoint.z).all{it.isFinite()})
  val unit=MilitaryUnit(id,name,kind,organizationId,commanderId,soldierIds,formation,rallyPoint)
  units[id]=unit;soldierIds.forEach{sid->soldiers[sid]=soldiers.getValue(sid).copy(unitId=id)};return unit
 }
 fun changeFormation(unitId:String,formation:MilitaryFormation):MilitaryUnit {val old=units[unitId]?:error("Military unit missing.");return old.copy(formation=formation).also{units[unitId]=it}}
 fun registerSupplyDepot(id:String,position:Float3,stock:Float,radius:Float=18f):MilitarySupplyDepot {
  require(id !in depots&&stock>=0f&&stock.isFinite()&&radius>0f&&radius.isFinite()&&listOf(position.x,position.y,position.z).all{it.isFinite()})
  return MilitarySupplyDepot(id,position,stock,radius).also{depots[id]=it}
 }
 fun resupplyUnit(unitId:String,depotId:String,amount:Float):MilitaryUnit {
  val unit=units[unitId]?:error("Unit missing.");val depot=depots[depotId]?:error("Supply depot missing.")
  require(amount.isFinite()&&amount>0f&&distance(scene.find(unit.commanderId)?.transform?.position?:unit.rallyPoint,depot.position)<=depot.radius)
  val delivered=minOf(amount,100f-unit.supply,depot.stock);require(delivered>0f){"No supply can be delivered."}
  depots[depotId]=depot.copy(stock=depot.stock-delivered)
  return unit.copy(supply=unit.supply+delivered).also{units[unitId]=it}
 }
 fun issueOrder(id:String,unitId:String,issuerId:String,kind:MilitaryOrderKind,target:Float3?=null,targetOrganizationId:String?=null):MilitaryOrder {
  require(id !in orders);val unit=units[unitId]?:error("Unit missing.");val issuer=soldiers[issuerId]?:error("Issuer is not enlisted.")
  require(issuer.active&&issuer.unitId==unitId&&(issuerId==unit.commanderId||issuer.rank.level>=(soldiers[unit.commanderId]?.rank?.level?:Int.MAX_VALUE)))
  require(kind !in setOf(MilitaryOrderKind.MOVE,MilitaryOrderKind.PATROL,MilitaryOrderKind.DEFEND,MilitaryOrderKind.ATTACK)||target!=null)
  target?.let{require(listOf(it.x,it.y,it.z).all(Float::isFinite))}
  if(kind==MilitaryOrderKind.ATTACK) enlistForConflict(unit,targetOrganizationId)
  val order=MilitaryOrder(id,unitId,issuerId,kind,target,elapsed,targetOrganizationId=targetOrganizationId);orders[id]=order;executeOrder(order,unit);return orders.getValue(id)
 }
 private fun enlistForConflict(unit:MilitaryUnit,targetOrganizationId:String?) {
  val orgs=organizations?:error("Military combat is not bound to SocialOrganizationSystem.")
  val combatSystem=combat?:error("Military combat is not bound to SocialConflictCombatSystem.")
  val conflict=orgs.snapshot().conflicts.firstOrNull{it.status==SocialConflictStatus.ACTIVE&&(it.aggressorOrganizationId==unit.organizationId||it.defenderOrganizationId==unit.organizationId)&&(targetOrganizationId==null||it.aggressorOrganizationId==targetOrganizationId||it.defenderOrganizationId==targetOrganizationId)}
   ?:error("No active conflict matches this unit and target organization.")
  val enemy=if(conflict.aggressorOrganizationId==unit.organizationId)conflict.defenderOrganizationId else conflict.aggressorOrganizationId
  require(targetOrganizationId==null||targetOrganizationId==enemy){"Target organization is not the opposing side of this conflict."}
  unit.soldierIds.forEach{id->if(combatSystem.combatant(id)==null)combatSystem.enlist(scene,orgs,conflict.id,unit.organizationId,id)}
 }
 fun createPlan(id:String,unitIds:Set<String>,strategy:MilitaryStrategy,objective:Float3):MilitaryPlan {
  require(id !in plans&&unitIds.isNotEmpty()&&unitIds.all{it in units}&&listOf(objective.x,objective.y,objective.z).all{it.isFinite()})
  val plan=MilitaryPlan(id,unitIds,strategy,objective);plans[id]=plan;applyPlan(plan);return plan
 }
 fun advance(deltaSeconds:Float):MilitaryUpdate {
  require(deltaSeconds.isFinite()&&deltaSeconds in 0f..2f);elapsed+=deltaSeconds
  val emitted=mutableListOf<String>()
  units.values.toList().forEach{unit->
   val alive=unit.soldierIds.count{id->val soldier=soldiers[id];soldier?.active==true&&scene.find(id)?.active==true&&combat?.combatant(id)?.health?.alive!=false}
   unit.soldierIds.forEach{id->val soldier=soldiers[id]?:return@forEach;if(scene.find(id)?.active!=true||combat?.combatant(id)?.health?.alive==false)soldiers[id]=soldier.copy(active=false)}
   val supplyDrain=deltaSeconds*(0.002f+if(unit.soldierIds.any{movement.agents().firstOrNull{a->a.objectId==it}?.moving==true})0.008f else 0f)*alive
   val supply=(unit.supply-supplyDrain).coerceAtLeast(0f)
   val morale=(unit.morale-(if(alive==0)deltaSeconds*2f else if(supply<15f)deltaSeconds*0.12f else 0f)).coerceIn(0f,100f)
   if(alive!=unit.soldierIds.count{soldiers[it]?.active==true})emitted+="UNIT_CASUALTIES:${unit.id}:${unit.soldierIds.size-alive}"
   units[unit.id]=unit.copy(supply=supply,morale=morale)
  }
  orders.values.filter{it.status==MilitaryOrderStatus.EXECUTING}.toList().forEach{o->
   val unit=units[o.unitId]?:return@forEach
   val arrived=unit.soldierIds.filter{sid->val agent=movement.agents().firstOrNull{it.objectId==sid};agent?.moving!=true}
   val active=unit.soldierIds.count{soldiers[it]?.active==true}
   val done=when(o.kind){MilitaryOrderKind.HOLD->true;MilitaryOrderKind.MOVE,MilitaryOrderKind.DEFEND,MilitaryOrderKind.ATTACK,MilitaryOrderKind.RETREAT,MilitaryOrderKind.REGROUP->arrived.size>=active;MilitaryOrderKind.PATROL->false}
   if(done){orders[o.id]=o.copy(status=MilitaryOrderStatus.COMPLETED,completedSoldiers=arrived.toSet());emitted+="ORDER_COMPLETED:${o.id}"}
  }
  plans.values.filter{it.active}.toList().forEach{plan->if(plan.unitIds.all{unitId->orders["plan:${plan.id}:${unitId}"]?.status==MilitaryOrderStatus.COMPLETED}){plans[plan.id]=plan.copy(active=false);emitted+="PLAN_COMPLETED:${plan.id}"}}
  return MilitaryUpdate(snapshot(),emitted)
 }
 private fun executeOrder(order:MilitaryOrder,unit:MilitaryUnit) {
  if(order.kind==MilitaryOrderKind.HOLD){unit.soldierIds.forEach{if(movement.agents().any{a->a.objectId==it})movement.clearDestination(it)};orders[order.id]=order.copy(status=MilitaryOrderStatus.COMPLETED);return}
  val target=order.target?:unit.rallyPoint
  unit.soldierIds.forEachIndexed{index,id->
   val soldier=soldiers[id]?:return@forEachIndexed;if(!soldier.active)return@forEachIndexed
   if(movement.agents().none{it.objectId==id})movement.registerResident(id,2.4f)
   val offset=formationOffset(unit.formation,index,unit.soldierIds.size)
   val destination=Float3(target.x+offset.x,target.y,target.z+offset.z)
   movement.setDestination(id,destination,when(order.kind){MilitaryOrderKind.RETREAT->3.2f;MilitaryOrderKind.PATROL->1.7f;else->(2.6f*(unit.supply/100f).coerceAtLeast(0.45f))})
  }
  orders[order.id]=order.copy(status=MilitaryOrderStatus.EXECUTING)
 }
 private fun applyPlan(plan:MilitaryPlan) {
  val activeUnits=plan.unitIds.mapNotNull{units[it]}
  activeUnits.forEachIndexed{index,unit->
   val angle=2.0*Math.PI*index/activeUnits.size.coerceAtLeast(1)
   val radius=when(plan.strategy){MilitaryStrategy.FLANK->18f;MilitaryStrategy.DEFENSIVE->12f;MilitaryStrategy.CONCENTRATE->3f;MilitaryStrategy.WITHDRAW->24f;MilitaryStrategy.ADVANCE->8f}
   val nominal=Float3(plan.objective.x+cos(angle).toFloat()*radius,plan.objective.y,plan.objective.z+sin(angle).toFloat()*radius)
   val assessment=assessPosition(unit,nominal);assessments[unit.id]=assessment
   val commander=soldiers[unit.commanderId]?:return@forEachIndexed
   val orderId="plan:${plan.id}:${unit.id}"
   if(orders[orderId]==null)issueOrder(orderId,unit.id,commander.characterId,if(plan.strategy==MilitaryStrategy.WITHDRAW)MilitaryOrderKind.RETREAT else if(plan.strategy==MilitaryStrategy.DEFENSIVE)MilitaryOrderKind.DEFEND else MilitaryOrderKind.MOVE,assessment.chosenPosition)
  }
 }
 private fun assessPosition(unit:MilitaryUnit,nominal:Float3):MilitaryPlanAssessment {
  val opposing=combat?.snapshot()?.combatants?.filter{it.organizationId!=unit.organizationId}?.mapNotNull{scene.find(it.characterId)?.takeIf{obj->obj.active}?.transform?.position}.orEmpty()
  val candidates=(0..7).map{index->val angle=index*Math.PI/4.0;Float3(nominal.x+cos(angle).toFloat()*4f,nominal.y,nominal.z+sin(angle).toFloat()*4f)}+nominal
  return candidates.map{candidate->
   val terrain=scene.all().filter{obj->obj.active&&obj.collider?.enabled==true&&obj.collider?.isTrigger!=true&&obj.type!=GameObjectType.CHARACTER&&obj.type!=GameObjectType.TERRAIN}.count{obj->val p=obj.transform.position;val halfX=obj.transform.scale.x*0.5f+1.2f;val halfZ=obj.transform.scale.z*0.5f+1.2f;kotlin.math.abs(candidate.x-p.x)<halfX&&kotlin.math.abs(candidate.z-p.z)<halfZ}.toFloat()
   val threat=opposing.minOfOrNull{enemy->(22f-distance(candidate,enemy)).coerceAtLeast(0f)/22f}?:0f
   val supplyPenalty=(100f-unit.supply)/100f*4f
   val total=terrain*8f+threat*12f+supplyPenalty
   MilitaryPlanAssessment(unit.id,candidate,terrain,threat,supplyPenalty,total)
  }.minBy{it.totalCost}
 }
 private fun formationOffset(formation:MilitaryFormation,index:Int,size:Int):Float3 {
  val i=index.toFloat();return when(formation){MilitaryFormation.LINE->Float3((i-(size-1)/2f)*2.2f,0f,0f);MilitaryFormation.COLUMN->Float3(0f,0f,i*2.2f);MilitaryFormation.WEDGE->{val row=sqrt(i*2f).toInt()+1;val side=if(index%2==0)1f else -1f;Float3(side*row*1.6f,0f,row*1.8f)};MilitaryFormation.SQUARE->{val columns=kotlin.math.ceil(sqrt(size.toDouble())).toInt().coerceAtLeast(1);Float3((index%columns).toFloat()*2f,0f,(index/columns).toFloat()*2f)}}
 }
 private fun distance(a:Float3,b:Float3):Float {val x=a.x-b.x;val y=a.y-b.y;val z=a.z-b.z;return sqrt(x*x+y*y+z*z)}
}
