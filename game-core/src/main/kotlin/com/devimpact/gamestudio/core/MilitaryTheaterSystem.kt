package com.devimpact.gamestudio.core
import kotlinx.serialization.Serializable
import kotlin.math.sqrt
@Serializable enum class TheaterDomain { LAND,AIR,SEA }
@Serializable enum class TheaterAssetClass { MAIN_BATTLE_TANK,ARMORED_PERSONNEL_CARRIER,ARMORED_CAR,MILITARY_TRUCK,FIGHTER,ATTACK_HELICOPTER,WARSHIP,SUBMARINE }
@Serializable enum class TheaterObjectiveKind { CAPTURE,DEFEND,DESTROY,ESCORT,CONTROL_AIRSPACE,CONTROL_SEA }
@Serializable enum class TheaterObjectiveStatus { ACTIVE,COMPLETED,FAILED }
@Serializable enum class TheaterWarStatus { ACTIVE,CEASEFIRE,VICTORY,DEFEAT,DRAW }
@Serializable data class TheaterTerritory(val id:String,val name:String,val center:Float3,val radius:Float,val ownerOrganizationId:String,val controllingOrganizationId:String=ownerOrganizationId,val captureProgress:Float=0f,val contested:Boolean=false) { init { require(id.isNotBlank()&&name.isNotBlank()&&ownerOrganizationId.isNotBlank()&&controllingOrganizationId.isNotBlank()&&radius.isFinite()&&radius>0f&&captureProgress.isFinite()&&captureProgress in 0f..100f) } }
@Serializable data class TheaterObjective(val id:String,val warId:String,val territoryId:String,val kind:TheaterObjectiveKind,val assignedOrganizationId:String,val status:TheaterObjectiveStatus=TheaterObjectiveStatus.ACTIVE,val progress:Float=0f,val requiredProgress:Float=100f) { init { require(listOf(id,warId,territoryId,assignedOrganizationId).all{it.isNotBlank()}&&progress.isFinite()&&progress>=0f&&requiredProgress.isFinite()&&requiredProgress>0f) } }
@Serializable data class TheaterWar(val id:String,val conflictId:String,val aggressorOrganizationId:String,val defenderOrganizationId:String,val status:TheaterWarStatus=TheaterWarStatus.ACTIVE,val startedAtSeconds:Double=0.0,val endedAtSeconds:Double?=null,val aggressorLosses:Int=0,val defenderLosses:Int=0,val capturedTerritories:Set<String> = emptySet(),val outcomeReason:String?=null) { init { require(listOf(id,conflictId,aggressorOrganizationId,defenderOrganizationId).all{it.isNotBlank()}&&aggressorOrganizationId!=defenderOrganizationId&&startedAtSeconds.isFinite()&&startedAtSeconds>=0.0&&aggressorLosses>=0&&defenderLosses>=0) } }
@Serializable data class TheaterAsset(val id:String,val warId:String,val organizationId:String,val domain:TheaterDomain,val assetClass:TheaterAssetClass,val vehicleId:String,val crewIds:Set<String> = emptySet(),val operational:Boolean=true,val armor:Float=0f) { init { require(listOf(id,warId,organizationId,vehicleId).all{it.isNotBlank()}&&armor.isFinite()&&armor>=0f) } }
@Serializable data class TheaterCommand(val id:String,val warId:String,val issuerId:String,val organizationId:String,val domain:TheaterDomain,val targetPosition:Float3,val assetIds:Set<String>,val objectiveId:String?=null,val issuedAtSeconds:Double=0.0,val executed:Boolean=false) { init { require(listOf(id,warId,issuerId,organizationId).all{it.isNotBlank()}&&assetIds.isNotEmpty()&&issuedAtSeconds.isFinite()&&issuedAtSeconds>=0.0) } }
@Serializable data class TheaterSnapshot(val territories:List<TheaterTerritory> = emptyList(),val wars:List<TheaterWar> = emptyList(),val objectives:List<TheaterObjective> = emptyList(),val assets:List<TheaterAsset> = emptyList(),val commands:List<TheaterCommand> = emptyList(),val elapsedSeconds:Double=0.0) { init { require(territories.map{it.id}.distinct().size==territories.size&&wars.map{it.id}.distinct().size==wars.size&&objectives.map{it.id}.distinct().size==objectives.size&&assets.map{it.id}.distinct().size==assets.size&&commands.map{it.id}.distinct().size==commands.size&&elapsedSeconds.isFinite()&&elapsedSeconds>=0.0) } }
data class TheaterUpdate(val snapshot:TheaterSnapshot,val events:List<String>)
/** Scene-backed warfare: existing infantry conflict combat, vehicle physics, weapon hardpoints, territory capture and objective-based outcomes. */
class MilitaryTheaterSystem(private val scene:GameObjectScene,private val command:MilitaryCommandSystem,private val organizations:SocialOrganizationSystem,private val combat:SocialConflictCombatSystem,initial:TheaterSnapshot=TheaterSnapshot()) {
 private val territories=linkedMapOf<String,TheaterTerritory>().apply{initial.territories.forEach{put(it.id,it)}}
 private val wars=linkedMapOf<String,TheaterWar>().apply{initial.wars.forEach{put(it.id,it)}}
 private val objectives=linkedMapOf<String,TheaterObjective>().apply{initial.objectives.forEach{put(it.id,it)}}
 private val assets=linkedMapOf<String,TheaterAsset>().apply{initial.assets.forEach{put(it.id,it)}}
 private val commands=linkedMapOf<String,TheaterCommand>().apply{initial.commands.forEach{put(it.id,it)}}
 private var elapsed=initial.elapsedSeconds
 fun snapshot()=TheaterSnapshot(territories.values.toList(),wars.values.toList(),objectives.values.toList(),assets.values.toList(),commands.values.toList(),elapsed)
 fun territory(id:String)=territories[id]
 fun war(id:String)=wars[id]
 fun asset(id:String)=assets[id]
 fun registerTerritory(id:String,name:String,center:Float3,radius:Float,ownerOrganizationId:String):TheaterTerritory { require(id !in territories&&organizations.organization(ownerOrganizationId)!=null&&valid(center)&&radius.isFinite()&&radius>0f);return TheaterTerritory(id,name,center,radius,ownerOrganizationId).also{territories[id]=it} }
 fun startWar(id:String,conflictId:String):TheaterWar { require(id !in wars);val c=organizations.snapshot().conflicts.firstOrNull{it.id==conflictId&&it.status==SocialConflictStatus.ACTIVE}?:error("Active organizational conflict required.");return TheaterWar(id,conflictId,c.aggressorOrganizationId,c.defenderOrganizationId,startedAtSeconds=elapsed).also{wars[id]=it} }
 fun addObjective(id:String,warId:String,territoryId:String,kind:TheaterObjectiveKind,assignedOrganizationId:String):TheaterObjective { val w=wars[warId]?:error("War missing.");require(id !in objectives&&territoryId in territories&&assignedOrganizationId in setOf(w.aggressorOrganizationId,w.defenderOrganizationId));return TheaterObjective(id,warId,territoryId,kind,assignedOrganizationId).also{objectives[id]=it} }
 /** Creates a real scene vehicle with vehicle dynamics and, when supported, weapon stations. */
 fun deployVehicle(id:String,warId:String,organizationId:String,assetClass:TheaterAssetClass,position:Float3,crewIds:Set<String> = emptySet()):TheaterAsset {
  val w=wars[warId]?:error("War missing.");require(w.status==TheaterWarStatus.ACTIVE&&id !in assets&&organizationId in setOf(w.aggressorOrganizationId,w.defenderOrganizationId)&&valid(position))
  val kind=when(assetClass){TheaterAssetClass.MAIN_BATTLE_TANK,TheaterAssetClass.ARMORED_PERSONNEL_CARRIER->VehicleKind.APC;TheaterAssetClass.ARMORED_CAR->VehicleKind.ARMORED_CAR;TheaterAssetClass.MILITARY_TRUCK->VehicleKind.MILITARY_TRUCK;TheaterAssetClass.FIGHTER->VehicleKind.JET;TheaterAssetClass.ATTACK_HELICOPTER->VehicleKind.HELICOPTER;TheaterAssetClass.WARSHIP->VehicleKind.WARSHIP;TheaterAssetClass.SUBMARINE->VehicleKind.SUBMARINE}
  val build=scene.createVehicle(kind,assetClass.name+" - "+id,position)
  val armor=when(assetClass){TheaterAssetClass.MAIN_BATTLE_TANK->85f;TheaterAssetClass.ARMORED_PERSONNEL_CARRIER->55f;TheaterAssetClass.ARMORED_CAR->38f;TheaterAssetClass.MILITARY_TRUCK->18f;TheaterAssetClass.FIGHTER->30f;TheaterAssetClass.ATTACK_HELICOPTER->42f;TheaterAssetClass.WARSHIP->120f;TheaterAssetClass.SUBMARINE->95f}
  if(assetClass!=TheaterAssetClass.MILITARY_TRUCK)VehicleWeaponSystem.installDefault(scene,build.rootId)
  val domain=when(assetClass){TheaterAssetClass.MAIN_BATTLE_TANK,TheaterAssetClass.ARMORED_PERSONNEL_CARRIER,TheaterAssetClass.ARMORED_CAR,TheaterAssetClass.MILITARY_TRUCK->TheaterDomain.LAND;TheaterAssetClass.FIGHTER,TheaterAssetClass.ATTACK_HELICOPTER->TheaterDomain.AIR;else->TheaterDomain.SEA}
  return TheaterAsset(id,warId,organizationId,domain,assetClass,build.rootId,crewIds,armor=armor).also{assets[id]=it}
 }
 /** Registers an enemy vehicle in real weapon health state and enables mount aiming, firing and reload AI. */
 fun designateHostile(attackerAssetId:String,targetAssetId:String,maximumHealth:Float=200f) {
  val a=assets[attackerAssetId]?:error("Attacker missing.");val t=assets[targetAssetId]?:error("Target missing.")
  require(a.warId==t.warId&&a.organizationId!=t.organizationId&&a.operational&&t.operational)
  val root=scene.find(a.vehicleId)?:error("Attacker scene vehicle missing.");require(root.vehicle?.weaponLoadout!=null){"Attacker has no weapon stations."}
  VehicleWeaponSystem.registerTarget(scene,a.vehicleId,t.vehicleId,maximumHealth,t.armor)
  val ai=root.vehicle!!.combatAI?:VehicleCombatAIComponent()
  VehicleWeaponSystem.configureCombatAI(scene,a.vehicleId,ai.copy(enabled=true,hostileTargetIds=(ai.hostileTargetIds+t.vehicleId).distinct(),engagementRange=if(a.domain==TheaterDomain.AIR)900f else 500f))
 }
 /** Executes an infantry assault through the existing military orders and SocialConflictCombatSystem. */
 fun orderLandAssault(id:String,warId:String,issuerId:String,unitId:String,objectiveId:String):TheaterCommand {
  val w=wars[warId]?:error("War missing.");val o=objectives[objectiveId]?:error("Objective missing.")
  require(id !in commands&&w.status==TheaterWarStatus.ACTIVE&&o.warId==warId&&o.assignedOrganizationId==w.defenderOrganizationId)
  val u=command.unit(unitId)?:error("Unit missing.");require(u.organizationId==w.aggressorOrganizationId)
  val target=territories[o.territoryId]!!.center
  val result=command.issueOrder("theater:"+id,unitId,issuerId,MilitaryOrderKind.ATTACK,target,w.defenderOrganizationId)
  require(result.status in setOf(MilitaryOrderStatus.EXECUTING,MilitaryOrderStatus.COMPLETED))
  return TheaterCommand(id,warId,issuerId,u.organizationId,TheaterDomain.LAND,target,setOf(unitId),objectiveId,elapsed,true).also{commands[id]=it}
 }
 /** Routes deployed ground/air/naval vehicles through the scene autopilot and their mobility model. */
 fun issueVehicleCommand(id:String,warId:String,issuerId:String,organizationId:String,domain:TheaterDomain,assetIds:Set<String>,destination:Float3,objectiveId:String?=null):TheaterCommand {
  val w=wars[warId]?:error("War missing.");require(id !in commands&&w.status==TheaterWarStatus.ACTIVE&&valid(destination)&&assetIds.isNotEmpty()&&organizationId in setOf(w.aggressorOrganizationId,w.defenderOrganizationId))
  val selected=assetIds.map{assets[it]?:error("Asset missing.")};require(selected.all{it.warId==warId&&it.organizationId==organizationId&&it.domain==domain&&it.operational})
  selected.forEach{a->scene.startVehicleAutopilot(a.vehicleId,listOf(destination),targetSpeed=when(domain){TheaterDomain.LAND->14f;TheaterDomain.AIR->75f;TheaterDomain.SEA->18f},waypointRadius=5f)}
  return TheaterCommand(id,warId,issuerId,organizationId,domain,destination,assetIds,objectiveId,elapsed,true).also{commands[id]=it}
 }
 fun advance(deltaSeconds:Float):TheaterUpdate {
  require(deltaSeconds.isFinite()&&deltaSeconds in 0f..0.25f);elapsed+=deltaSeconds;val events=mutableListOf<String>()
  assets.values.toList().forEach{a->val root=scene.find(a.vehicleId);if(root==null||!root.active){if(a.operational){assets[a.id]=a.copy(operational=false);events+="ASSET_LOST:"+a.id};return@forEach};if(root.vehicle?.weaponLoadout!=null){VehicleWeaponSystem.updateCombatAI(scene,a.vehicleId,deltaSeconds);VehicleWeaponSystem.advance(scene,a.vehicleId,deltaSeconds)}}
  territories.values.toList().forEach{t->
   val vehicleSides=assets.values.filter{it.operational&&distance(scene.find(it.vehicleId)?.transform?.position?:Float3(Float.MAX_VALUE,0f,Float.MAX_VALUE),t.center)<=t.radius}.map{it.organizationId}
   val troopSides=command.snapshot().units.filter{unit->unit.soldierIds.any{sid->command.soldier(sid)?.active==true&&scene.find(sid)?.let{it.active&&distance(it.transform.position,t.center)<=t.radius}==true}}.map{it.organizationId}
   val sides=(vehicleSides+troopSides).distinct()
   if(sides.size>1){territories[t.id]=t.copy(contested=true);return@forEach}
   val side=sides.singleOrNull()?:return@forEach
   if(side==t.controllingOrganizationId){territories[t.id]=t.copy(captureProgress=0f,contested=false);return@forEach}
   val progress=(t.captureProgress+deltaSeconds*4f).coerceAtMost(100f)
   if(progress>=100f){territories[t.id]=t.copy(controllingOrganizationId=side,captureProgress=0f,contested=false);wars.values.filter{it.status==TheaterWarStatus.ACTIVE}.forEach{w->wars[w.id]=w.copy(capturedTerritories=w.capturedTerritories+t.id)};objectives.values.filter{it.territoryId==t.id&&it.status==TheaterObjectiveStatus.ACTIVE&&it.assignedOrganizationId==side}.forEach{o->objectives[o.id]=o.copy(status=TheaterObjectiveStatus.COMPLETED,progress=o.requiredProgress);events+="OBJECTIVE_COMPLETED:"+o.id};events+="TERRITORY_CAPTURED:"+t.id+":"+side}
   else territories[t.id]=t.copy(captureProgress=progress,contested=false)
  }
  return TheaterUpdate(snapshot(),events)
 }
 /** Resolves war status from completed, explicitly assigned objectives rather than a manual win flag. */
 fun evaluateWarOutcome(warId:String):TheaterWar {
  val w=wars[warId]?:error("War missing.");require(w.status==TheaterWarStatus.ACTIVE)
  val list=objectives.values.filter{it.warId==warId};require(list.isNotEmpty()){"Create objectives before resolving war."}
  val winner=list.filter{it.status==TheaterObjectiveStatus.COMPLETED}.groupBy{it.assignedOrganizationId}.maxByOrNull{it.value.size}?.key
  val status=when(winner){w.aggressorOrganizationId->TheaterWarStatus.VICTORY;w.defenderOrganizationId->TheaterWarStatus.DEFEAT;else->TheaterWarStatus.DRAW}
  return w.copy(status=status,endedAtSeconds=elapsed,outcomeReason="Resolved from completed objectives and territory control.").also{wars[warId]=it}
 }
 private fun valid(p:Float3)=listOf(p.x,p.y,p.z).all{it.isFinite()}
 private fun distance(a:Float3,b:Float3):Float{val x=a.x-b.x;val y=a.y-b.y;val z=a.z-b.z;return sqrt(x*x+y*y+z*z)}
}
