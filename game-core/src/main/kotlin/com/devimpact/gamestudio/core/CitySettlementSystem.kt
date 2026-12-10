package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.atan2
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min

@Serializable enum class SettlementKind { CITY, TOWN, VILLAGE, MILITARY_BASE, OUTPOST }
@Serializable enum class CityZoneKind { RESIDENTIAL, COMMERCIAL, INDUSTRIAL, AGRICULTURAL, CIVIC, MILITARY, LOGISTICS, RECREATION }
@Serializable enum class CityServiceKind { WATER, POWER, FOOD, HEALTH, EDUCATION, SECURITY, FIRE, MARKET, STORAGE, GOVERNMENT }

@Serializable data class CityDistrict(val id:String,val name:String,val zone:CityZoneKind,val center:Float3,val width:Float,val depth:Float,val sceneObjectId:String,val buildingIds:List<String> = emptyList()) {
 init { require(id.isNotBlank() && name.isNotBlank() && sceneObjectId.isNotBlank());require(width.isFinite() && width in 8f..1000f && depth.isFinite() && depth in 8f..1000f);require(listOf(center.x,center.y,center.z).all(Float::isFinite));require(buildingIds.distinct().size==buildingIds.size) }
}
@Serializable data class CityFacility(val id:String,val districtId:String,val name:String,val service:CityServiceKind,val sceneObjectId:String,val capacity:Int,val coverageRadius:Float,val active:Boolean=true) {
 init { require(id.isNotBlank() && districtId.isNotBlank() && name.isNotBlank() && sceneObjectId.isNotBlank());require(capacity in 1..1_000_000 && coverageRadius.isFinite() && coverageRadius in 1f..5000f) }
}
@Serializable data class SettlementResident(val characterId:String,val homeId:String,val registeredAtSeconds:Double) {
 init { require(characterId.isNotBlank() && homeId.isNotBlank() && registeredAtSeconds.isFinite() && registeredAtSeconds>=0.0) }
}
@Serializable data class SettlementRoad(val id:String,val sceneObjectId:String,val start:Float3,val end:Float3,val width:Float) {
 init { require(id.isNotBlank() && sceneObjectId.isNotBlank() && width.isFinite() && width in 1f..40f);require(listOf(start.x,start.y,start.z,end.x,end.y,end.z).all(Float::isFinite));require(hypot(end.x-start.x,end.z-start.z)>=2f) }
}
@Serializable data class CitySettlement(val id:String,val name:String,val kind:SettlementKind,val rootObjectId:String,val treasuryOwnerId:String,val districts:List<CityDistrict> = emptyList(),val facilities:List<CityFacility> = emptyList(),val residents:List<SettlementResident> = emptyList(),val roads:List<SettlementRoad> = emptyList(),val taxBasisPoints:Int=500,val active:Boolean=true) {
 init { require(id.isNotBlank() && name.isNotBlank() && rootObjectId.isNotBlank() && treasuryOwnerId.isNotBlank());require(districts.map{it.id}.distinct().size==districts.size && facilities.map{it.id}.distinct().size==facilities.size && residents.map{it.characterId}.distinct().size==residents.size && roads.map{it.id}.distinct().size==roads.size);require(taxBasisPoints in 0..3000) }
}
@Serializable data class CitySettlementSnapshot(val settlements:List<CitySettlement> = emptyList(),val simulationTimeSeconds:Double=0.0) {
 init { require(settlements.map{it.id}.distinct().size==settlements.size && simulationTimeSeconds.isFinite() && simulationTimeSeconds>=0.0) }
}
data class SettlementServiceStatus(val service:CityServiceKind,val residentCount:Int,val coveredResidents:Int,val totalCapacity:Int,val coverageRatio:Double)
data class SettlementReport(val settlementId:String,val population:Int,val housingCapacity:Int,val vacantHousingPlaces:Int,val districtCount:Int,val facilityCount:Int,val roadCount:Int,val services:List<SettlementServiceStatus>,val simulationTimeSeconds:Double)

/** Scene-backed city administration: collidable roads/zones, real residents/homes, public facilities, taxes and population simulation. */
class CitySettlementSystem(private val scene:GameObjectScene,private val housing:HousingSystem,private val population:PopulationMovementSystem,initial:CitySettlementSnapshot=CitySettlementSnapshot()) {
 private val settlements=linkedMapOf<String,CitySettlement>().apply{initial.settlements.forEach{put(it.id,it)}}
 private var simulationTime=initial.simulationTimeSeconds
 fun settlements()=settlements.values.toList()
 fun settlement(id:String)=settlements[id]
 fun snapshot()=CitySettlementSnapshot(settlements.values.toList(),simulationTime)

 fun createSettlement(economy:EconomyMarketSystem,id:String,name:String,kind:SettlementKind,treasuryMinor:Long,origin:Float3=Float3(),taxBasisPoints:Int=500):CitySettlement {
  require(id.isNotBlank() && id !in settlements && name.isNotBlank() && treasuryMinor>=0L && taxBasisPoints in 0..3000)
  require(listOf(origin.x,origin.y,origin.z).all(Float::isFinite))
  val treasuryId="settlement:$id";economy.openWallet(treasuryId,treasuryMinor)
  val root=scene.create(GameObjectType.EMPTY_PARENT,"$name - Settlement");root.transform=ObjectTransform(origin)
  val ground=scene.create(GameObjectType.CUBE,"$name - Municipal Ground",root.id)
  ground.transform=ObjectTransform(Float3(0f,-0.18f,0f),scale=Float3(120f,0.25f,120f))
  ground.material=MaterialComponent(color=Float3(0.28f,0.34f,0.25f),roughness=1f);ground.collider=ground.collider!!.copy(shape=ColliderShape.BOX)
  return CitySettlement(id,name,kind,root.id,treasuryId,taxBasisPoints=taxBasisPoints).also{settlements[id]=it}
 }

 fun addDistrict(settlementId:String,id:String,name:String,zone:CityZoneKind,center:Float3,width:Float,depth:Float):CityDistrict {
  val city=requireSettlement(settlementId);require(id.isNotBlank() && city.districts.none{it.id==id})
  require(width.isFinite() && width in 8f..1000f && depth.isFinite() && depth in 8f..1000f && listOf(center.x,center.y,center.z).all(Float::isFinite))
  val plot=scene.create(GameObjectType.CUBE,"$name - ${zone.name} District",city.rootObjectId)
  plot.transform=ObjectTransform(Float3(center.x,center.y-0.04f,center.z),scale=Float3(width,0.08f,depth))
  plot.material=MaterialComponent(color=zoneColor(zone),roughness=0.95f);plot.collider=plot.collider!!.copy(shape=ColliderShape.BOX,isTrigger=true)
  val district=CityDistrict(id,name,zone,center,width,depth,plot.id)
  settlements[settlementId]=city.copy(districts=city.districts+district);return district
 }

 fun buildRoad(settlementId:String,id:String,start:Float3,end:Float3,width:Float=5f):SettlementRoad {
  val city=requireSettlement(settlementId);require(id.isNotBlank() && city.roads.none{it.id==id} && width.isFinite() && width in 1f..40f)
  require(listOf(start.x,start.y,start.z,end.x,end.y,end.z).all(Float::isFinite))
  val dx=end.x-start.x;val dz=end.z-start.z;val length=hypot(dx,dz);require(length in 2f..5000f)
  val road=scene.create(GameObjectType.CUBE,"Road $id",city.rootObjectId)
  road.transform=ObjectTransform(Float3((start.x+end.x)/2f,(start.y+end.y)/2f-0.08f,(start.z+end.z)/2f),Float3(0f,Math.toDegrees(atan2(dz.toDouble(),dx.toDouble())).toFloat(),0f),Float3(length,0.16f,width))
  road.material=MaterialComponent(color=Float3(0.20f,0.21f,0.22f),roughness=0.98f);road.collider=road.collider!!.copy(shape=ColliderShape.BOX)
  val record=SettlementRoad(id,road.id,start,end,width);settlements[settlementId]=city.copy(roads=city.roads+record);return record
 }

 fun ensureDistrict(settlementId:String,id:String,name:String,zone:CityZoneKind,center:Float3,width:Float=24f,depth:Float=24f):CityDistrict {
  val city=requireSettlement(settlementId)
  return city.districts.firstOrNull{it.id==id}?:addDistrict(settlementId,id,name,zone,center,width,depth)
 }

 fun constructPublicFacility(settlementId:String,id:String,districtId:String,name:String,service:CityServiceKind,center:Float3,capacity:Int,coverageRadius:Float):CityFacility {
  val city=requireSettlement(settlementId)
  require(city.facilities.none{it.id==id}&&city.districts.any{it.id==districtId})
  val root=scene.create(GameObjectType.EMPTY_PARENT,name,city.rootObjectId)
  root.transform=ObjectTransform(center)
  fun part(label:String,at:Float3,size:Float3,color:Float3,collidable:Boolean=true):GameObject {
   val obj=scene.create(GameObjectType.CUBE,label,root.id)
   obj.transform=ObjectTransform(at,scale=size)
   obj.material=MaterialComponent(color=color,roughness=0.82f)
   if(collidable)obj.collider=obj.collider!!.copy(shape=ColliderShape.BOX) else obj.collider=obj.collider?.copy(enabled=false)
   return obj
  }
  val wall=Float3(0.72f,0.72f,0.68f);val trim=Float3(0.28f,0.32f,0.38f);val roof=Float3(0.24f,0.28f,0.34f)
  part(name+" foundation",Float3(0f,0.15f,0f),Float3(15f,0.3f,13f),trim)
  part(name+" front wall west",Float3(-4.5f,1.8f,-6.2f),Float3(6f,3.6f,0.35f),wall)
  part(name+" front wall east",Float3(4.5f,1.8f,-6.2f),Float3(6f,3.6f,0.35f),wall)
  part(name+" entrance lintel",Float3(0f,3.35f,-6.2f),Float3(3f,0.5f,0.35f),wall)
  part(name+" rear wall",Float3(0f,1.8f,6.2f),Float3(15f,3.6f,0.35f),wall)
  part(name+" left wall",Float3(-7.3f,1.8f,0f),Float3(0.35f,3.6f,12.5f),wall)
  part(name+" right wall",Float3(7.3f,1.8f,0f),Float3(0.35f,3.6f,12.5f),wall)
  part(name+" roof slab",Float3(0f,3.75f,0f),Float3(15.8f,0.45f,13.8f),roof)
  part(name+" entrance steps",Float3(0f,0.18f,7.2f),Float3(4.2f,0.36f,2.0f),trim)
  part(name+" entrance canopy",Float3(0f,4.0f,7.0f),Float3(5.2f,0.28f,2.0f),roof)
  part(name+" entrance door",Float3(0f,1.25f,-6.0f),Float3(1.5f,2.5f,0.16f),trim,false)
  for(level in 0..1) for(side in -2..2) {
   val x=side*2.65f
   part(name+" front window",Float3(x,1.65f+level*1.45f,-6.0f),Float3(1.45f,0.95f,0.10f),Float3(0.28f,0.48f,0.62f),false)
   part(name+" rear window",Float3(x,1.65f+level*1.45f,6.0f),Float3(1.45f,0.95f,0.10f),Float3(0.28f,0.48f,0.62f),false)
  }
  for(x in listOf(-6.8f,6.8f)) part(name+" facade column",Float3(x,1.9f,-7.0f),Float3(0.42f,3.8f,0.42f),trim)
  val lamp=scene.create(GameObjectType.LIGHT,name+" exterior lighting",root.id)
  lamp.transform=ObjectTransform(Float3(0f,3.0f,-7.3f))
  lamp.light=LightComponent(kind="POINT",color=Float3(1f,0.86f,0.62f),intensity=1.8f,range=18f,enabled=true)
  return registerFacility(settlementId,id,districtId,name,service,root.id,capacity,coverageRadius)
 }

 fun constructResidentialBlock(settlementId:String,id:String,districtId:String,name:String,center:Float3):String {
  val city=requireSettlement(settlementId);val district=city.districts.firstOrNull{it.id==districtId}?:error("Residential district missing.")
  require(district.zone==CityZoneKind.RESIDENTIAL&&id.isNotBlank()&&city.districts.none{it.buildingIds.any{building->scene.find(building)?.name==name}})
  val root=scene.create(GameObjectType.EMPTY_PARENT,name,city.rootObjectId);root.transform=ObjectTransform(center)
  fun part(label:String,at:Float3,size:Float3,color:Float3,solid:Boolean=true) {
   val obj=scene.create(GameObjectType.CUBE,label,root.id);obj.transform=ObjectTransform(at,scale=size);obj.material=MaterialComponent(color=color,roughness=0.88f)
   if(solid)obj.collider=obj.collider!!.copy(shape=ColliderShape.BOX) else obj.collider=obj.collider?.copy(enabled=false)
  }
  val facade=Float3(0.76f,0.68f,0.55f);val trim=Float3(0.32f,0.25f,0.19f)
  part(name+" foundation",Float3(0f,0.15f,0f),Float3(16f,0.3f,13f),trim)
  part(name+" rear wall",Float3(0f,4.0f,-6f),Float3(16f,8f,0.3f),facade)
  part(name+" front wall west",Float3(-4.8f,4.0f,6f),Float3(6.4f,8f,0.3f),facade)
  part(name+" front wall east",Float3(4.8f,4.0f,6f),Float3(6.4f,8f,0.3f),facade)
  part(name+" entrance lintel",Float3(0f,7.0f,6f),Float3(3.2f,2f,0.3f),facade)
  part(name+" side wall",Float3(-8f,4.0f,0f),Float3(0.3f,8f,12f),facade)
  part(name+" side wall",Float3(8f,4.0f,0f),Float3(0.3f,8f,12f),facade)
  part(name+" roof",Float3(0f,8.15f,0f),Float3(16.5f,0.35f,13f),trim)
  for(level in 0..2) for(side in -2..2) {
   val x=side*2.7f
   part(name+" balcony",Float3(x,1.1f+level*2.45f,6.75f),Float3(2.0f,0.14f,1.1f),trim)
   part(name+" window",Float3(x,1.9f+level*2.45f,5.88f),Float3(1.4f,1.2f,0.1f),Float3(0.25f,0.46f,0.6f),false)
  }
  part(name+" main entrance",Float3(0f,1.1f,6.05f),Float3(1.4f,2.2f,0.12f),trim,false)
  val next=city.copy(districts=city.districts.map{if(it.id==districtId)it.copy(buildingIds=it.buildingIds+root.id)else it})
  settlements[settlementId]=next
  return root.id
 }

 fun registerFacility(settlementId:String,id:String,districtId:String,name:String,service:CityServiceKind,sceneObjectId:String,capacity:Int,coverageRadius:Float):CityFacility {
  val city=requireSettlement(settlementId);val district=city.districts.firstOrNull{it.id==districtId}?:error("District does not exist.")
  require(id.isNotBlank() && city.facilities.none{it.id==id})
  val building=scene.find(sceneObjectId)?:error("Facility building is missing from the scene.")
  require(building.active && building.parentId==city.rootObjectId) { "Facility must be an active child of the settlement root." }
  val local=building.transform.position
  require(abs(local.x-district.center.x)<=district.width/2f && abs(local.z-district.center.z)<=district.depth/2f) { "Facility building must be placed inside its assigned district." }
  require(capacity in 1..1_000_000 && coverageRadius.isFinite() && coverageRadius in 1f..5000f)
  val f=CityFacility(id,districtId,name,service,sceneObjectId,capacity,coverageRadius)
  settlements[settlementId]=city.copy(districts=city.districts.map{if(it.id==districtId)it.copy(buildingIds=it.buildingIds+sceneObjectId)else it},facilities=city.facilities+f);return f
 }

 fun registerResident(settlementId:String,characterId:String,homeId:String):SettlementResident {
  val city=requireSettlement(settlementId);require(city.residents.none{it.characterId==characterId})
  val home=housing.home(homeId)?:error("Residence does not exist in HousingSystem.")
  val homeObject=scene.find(home.sceneRootId)?:error("Residence scene object is missing.")
  require(homeObject.active){"Residence scene object is inactive."}
  val cityOrigin=scene.find(city.rootObjectId)?.transform?.position?:error("Settlement root is missing.")
  val homeX=homeObject.transform.position.x-cityOrigin.x
  val homeZ=homeObject.transform.position.z-cityOrigin.z
  require(city.districts.any{d->d.zone==CityZoneKind.RESIDENTIAL && abs(homeX-d.center.x)<=d.width/2f && abs(homeZ-d.center.z)<=d.depth/2f}) { "Resident home must be located inside a residential district." }
  housing.addOccupant(homeId,characterId,scene)
  if(population.agents().none{it.objectId==characterId})population.registerResident(characterId)
  val resident=SettlementResident(characterId,homeId,simulationTime);settlements[settlementId]=city.copy(residents=city.residents+resident);return resident
 }

 fun unregisterResident(settlementId:String,characterId:String):Boolean {
  val city=requireSettlement(settlementId);val resident=city.residents.firstOrNull{it.characterId==characterId}?:return false
  housing.removeOccupant(resident.homeId,characterId);population.unregister(characterId)
  settlements[settlementId]=city.copy(residents=city.residents.filterNot{it.characterId==characterId});return true
 }

 fun setTaxRate(settlementId:String,taxBasisPoints:Int):CitySettlement {
  require(taxBasisPoints in 0..3000);val city=requireSettlement(settlementId).copy(taxBasisPoints=taxBasisPoints);settlements[settlementId]=city;return city
 }

 /** Assessment is an amount per resident before the configured municipal tax rate. */
 fun collectResidentTaxes(economy:EconomyMarketSystem,settlementId:String,assessmentMinorPerResident:Long):Long {
  val city=requireSettlement(settlementId);require(assessmentMinorPerResident>0L)
  val assessed=(assessmentMinorPerResident*city.taxBasisPoints)/10000L;if(assessed==0L)return 0L
  var collected=0L
  city.residents.forEach{r->val payment=min(economy.wallet(r.characterId).balanceMinor,assessed);if(payment>0L){economy.transfer(r.characterId,city.treasuryOwnerId,payment);collected=Math.addExact(collected,payment)}}
  return collected
 }

 fun sendResidentToFacility(settlementId:String,characterId:String,facilityId:String):Float3 {
  val city=requireSettlement(settlementId);require(city.residents.any{it.characterId==characterId}){"Character is not registered in this settlement."}
  val facility=city.facilities.firstOrNull{it.id==facilityId && it.active}?:error("Active facility does not exist.")
  val target=scene.find(facility.sceneObjectId)?:error("Facility building is missing.");require(target.active)
  val origin=scene.find(city.rootObjectId)?.transform?.position?:error("Settlement root is missing.")
  val destination=Float3(target.transform.position.x+origin.x,target.transform.position.y+origin.y,target.transform.position.z+origin.z)
  population.setDestination(characterId,destination);return destination
 }

 fun advanceClock(deltaSeconds:Float) { require(deltaSeconds.isFinite()&&deltaSeconds in 0f..2f);simulationTime+=deltaSeconds.toDouble() }

 fun advance(deltaSeconds:Float):SettlementReport? {
  require(deltaSeconds.isFinite() && deltaSeconds in 0f..2f);if(deltaSeconds==0f)return null
  population.advance(deltaSeconds);simulationTime+=deltaSeconds.toDouble()
  return settlements.values.firstOrNull()?.let{report(it.id)}
 }

 fun report(settlementId:String):SettlementReport {
  val city=requireSettlement(settlementId)
  val homes=city.residents.mapNotNull{housing.home(it.homeId)}.distinctBy{it.id}
  val housingCapacity=homes.size*16
  val origin=scene.find(city.rootObjectId)?.transform?.position?:error("Settlement root is missing.")
  val statuses=CityServiceKind.values().map{service->
   val facilities=city.facilities.filter{it.active && it.service==service && scene.find(it.sceneObjectId)?.active==true}
   val capacity=facilities.sumOf{it.capacity}
   val covered=city.residents.count{r->
    val person=scene.find(r.characterId)?:return@count false
    facilities.any{f->val b=scene.find(f.sceneObjectId)?:return@any false;val bx=b.transform.position.x+origin.x;val bz=b.transform.position.z+origin.z;val dx=person.transform.position.x-bx;val dz=person.transform.position.z-bz;dx*dx+dz*dz<=f.coverageRadius*f.coverageRadius}
   }
   SettlementServiceStatus(service,city.residents.size,covered,capacity,if(city.residents.isEmpty())1.0 else covered.toDouble()/city.residents.size)
  }
  return SettlementReport(city.id,city.residents.size,housingCapacity,(housingCapacity-city.residents.size).coerceAtLeast(0),city.districts.size,city.facilities.size,city.roads.size,statuses,simulationTime)
 }

 fun removeSettlement(settlementId:String):Boolean {
  val city=settlements.remove(settlementId)?:return false;scene.remove(city.rootObjectId)
  city.residents.forEach{runCatching{housing.removeOccupant(it.homeId,it.characterId)};population.unregister(it.characterId)}
  return true
 }
 private fun requireSettlement(id:String)=settlements[id]?.takeIf{it.active}?:error("Settlement does not exist or is inactive.")
 private fun zoneColor(z:CityZoneKind)=when(z){
  CityZoneKind.RESIDENTIAL->Float3(0.32f,0.55f,0.78f);CityZoneKind.COMMERCIAL->Float3(0.72f,0.58f,0.25f)
  CityZoneKind.INDUSTRIAL->Float3(0.48f,0.49f,0.52f);CityZoneKind.AGRICULTURAL->Float3(0.35f,0.62f,0.31f)
  CityZoneKind.CIVIC->Float3(0.62f,0.48f,0.72f);CityZoneKind.MILITARY->Float3(0.48f,0.38f,0.32f)
  CityZoneKind.LOGISTICS->Float3(0.55f,0.48f,0.34f);CityZoneKind.RECREATION->Float3(0.24f,0.68f,0.55f)
 }
}
