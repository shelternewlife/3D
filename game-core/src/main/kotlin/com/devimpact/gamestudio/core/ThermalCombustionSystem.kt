package com.devimpact.gamestudio.core

import kotlin.math.*

enum class CombustibleMaterialKind{WOOD,GRASS,PAPER,CLOTH,PLASTIC,RUBBER,LIQUID_FUEL,GAS,COAL,METAL,STONE,CONCRETE,ELECTRICAL}
enum class ExtinguishingAgent{WATER,FOAM,DRY_CHEMICAL,CARBON_DIOXIDE,FIRE_BLANKET}
data class FlammabilityProfile(
 val kind:CombustibleMaterialKind,val ignitionTemperatureC:Float,val heatCapacityKJPerKgK:Float,
 val moistureFraction:Float=0f,val heatOfCombustionMJPerKg:Float=16f,val smokeYieldKgPerKg:Float=0.08f,
 val flameSpreadFactor:Float=1f,val thermalConductivity:Float=0.15f,val oxygenDemandKgPerKg:Float=1.2f
){
 init{require(ignitionTemperatureC>0f&&heatCapacityKJPerKgK>0f&&moistureFraction in 0f..1f&&heatOfCombustionMJPerKg>=0f&&smokeYieldKgPerKg>=0f&&flameSpreadFactor>=0f&&thermalConductivity>=0f&&oxygenDemandKgPerKg>=0f)}
 val isCombustible:Boolean get()=kind !in setOf(CombustibleMaterialKind.METAL,CombustibleMaterialKind.STONE,CombustibleMaterialKind.CONCRETE)
 companion object{
  fun standard(kind:CombustibleMaterialKind,moisture:Float=0f)=when(kind){
   CombustibleMaterialKind.WOOD->FlammabilityProfile(kind,300f,1.7f,moisture,16f,0.12f,0.75f,0.18f)
   CombustibleMaterialKind.GRASS->FlammabilityProfile(kind,250f,1.5f,moisture,15f,0.16f,1.45f,0.08f)
   CombustibleMaterialKind.PAPER->FlammabilityProfile(kind,230f,1.3f,moisture,14f,0.18f,1.5f,0.1f)
   CombustibleMaterialKind.CLOTH->FlammabilityProfile(kind,260f,1.4f,moisture,17f,0.13f,0.9f,0.12f)
   CombustibleMaterialKind.PLASTIC->FlammabilityProfile(kind,350f,1.8f,moisture,30f,0.28f,0.85f,0.16f)
   CombustibleMaterialKind.RUBBER->FlammabilityProfile(kind,360f,1.9f,moisture,28f,0.3f,0.65f,0.2f)
   CombustibleMaterialKind.LIQUID_FUEL->FlammabilityProfile(kind,210f,2.1f,moisture,43f,0.09f,1.25f,0.11f)
   CombustibleMaterialKind.GAS->FlammabilityProfile(kind,190f,2f,moisture,48f,0.04f,1.8f,0.06f)
   CombustibleMaterialKind.COAL->FlammabilityProfile(kind,400f,1.1f,moisture,25f,0.2f,0.35f,0.1f)
   CombustibleMaterialKind.ELECTRICAL->FlammabilityProfile(kind,280f,1.4f,moisture,12f,0.2f,0.7f,0.15f)
   else->FlammabilityProfile(kind,Float.POSITIVE_INFINITY,1f,moisture,0f,0f,0f,0f,0f)
  }
 }
}
data class CombustibleObjectState(val objectId:String,val profile:FlammabilityProfile,val initialMassKg:Float,val remainingMassKg:Float,val surfaceTemperatureC:Float=20f,val burning:Boolean=false)
data class CombustionFireState(val id:String,val objectId:String,val position:Float3,val intensity:Float,val flameTemperatureC:Float,val remainingFuelKg:Float,val smokeObjectId:String,val elapsedSeconds:Float=0f)
data class CombustibleVaporCloud(val id:String,val position:Float3,val radius:Float,val vaporMassKg:Float,val lowerFlammableLimitKgM3:Float,val upperFlammableLimitKgM3:Float)
data class CombustionEvent(val type:String,val sourceId:String,val targetId:String?=null,val amount:Float=0f,val detail:String="")
data class CombustionAdvanceReport(val fires:List<CombustionFireState>,val objects:List<CombustibleObjectState>,val events:List<CombustionEvent>,val maximumTemperatureC:Float)

/** Material-aware combustion: radiative heating, conduction, ignition, fuel consumption, smoke and suppression. */
class ThermalCombustionSystem{
 private val objects=linkedMapOf<String,CombustibleObjectState>()
 private val fires=linkedMapOf<String,CombustionFireState>()
 private val vaporClouds=linkedMapOf<String,CombustibleVaporCloud>()
 private val visualIds=linkedMapOf<String,String>()
 private val smokeIds=linkedMapOf<String,String>()
 private val cooling=mutableMapOf<String,Float>()
 fun registerMaterial(scene:GameObjectScene,objectId:String,kind:CombustibleMaterialKind,massKg:Float,moistureFraction:Float=0f,profile:FlammabilityProfile?=null):CombustibleObjectState{
  val obj=scene.find(objectId)?:error("Combustible scene object does not exist.")
  require(obj.active&&obj.type !in setOf(GameObjectType.CHARACTER,GameObjectType.CAMERA,GameObjectType.LIGHT,GameObjectType.PARTICLE_SYSTEM))
  require(obj.material!=null&&massKg.isFinite()&&massKg>0f&&objectId !in objects)
  val p=profile?:FlammabilityProfile.standard(kind,moistureFraction)
  require(p.moistureFraction in 0f..1f)
  return CombustibleObjectState(objectId,p,massKg,massKg).also{objects[objectId]=it}
 }
 fun unregisterMaterial(objectId:String):Boolean{fires.values.filter{it.objectId==objectId}.forEach{fires.remove(it.id)};return objects.remove(objectId)!=null}
 fun materialState(objectId:String)=objects[objectId]
 fun fireStates()=fires.values.toList()
 fun materialStates()=objects.values.toList()
 /** Adds an external heat dose in kJ to a registered material and updates its actual ignition state. */
 fun applyHeat(objectId:String,energyKJ:Float):Float{
  require(energyKJ.isFinite()&&energyKJ>=0f)
  val state=objects[objectId]?:error("Object has no registered flammability profile.")
  val rise=energyKJ/(state.initialMassKg*state.profile.heatCapacityKJPerKgK).coerceAtLeast(0.001f)
  val temperature=state.surfaceTemperatureC+rise
  objects[objectId]=state.copy(surfaceTemperatureC=temperature)
  return temperature
 }
 fun addVaporCloud(cloud:CombustibleVaporCloud){require(cloud.id !in vaporClouds&&cloud.radius>0f&&cloud.vaporMassKg>0f&&cloud.lowerFlammableLimitKgM3>0f&&cloud.upperFlammableLimitKgM3>cloud.lowerFlammableLimitKgM3);vaporClouds[cloud.id]=cloud}
 fun ignite(scene:GameObjectScene,id:String,objectId:String,forced:Boolean=false):CombustionFireState{
  require(id.isNotBlank()&&id !in fires)
  val state=objects[objectId]?:error("Object has no registered flammability profile.")
  require(state.profile.isCombustible&&state.remainingMassKg>0f){"Material is non-combustible or its fuel is exhausted."}
  require(forced||state.surfaceTemperatureC>=state.profile.ignitionTemperatureC*(1f+state.profile.moistureFraction*1.8f)){"Material has not reached its ignition temperature."}
  val obj=scene.find(objectId)?:error("Combustible object disappeared.")
  val flame=scene.create(GameObjectType.PARTICLE_SYSTEM,"Combustion Flame $id")
  flame.transform=ObjectTransform(position=obj.transform.position,scale=Float3(0.65f,0.8f,0.65f))
  flame.particleSystem=ParticleSystemComponent(capacity=768,emissionRate=110f,lifetimeSeconds=1.4f,startSpeed=2.4f,gravity=-1.6f)
  flame.material=MaterialComponent(Float3(1f,0.24f,0.015f),emissive=Float3(1f,0.16f,0.01f))
  val smoke=scene.create(GameObjectType.PARTICLE_SYSTEM,"Combustion Smoke $id")
  smoke.transform=ObjectTransform(position=obj.transform.position.copy(y=obj.transform.position.y+0.55f),scale=Float3(1.2f,1.7f,1.2f))
  smoke.particleSystem=ParticleSystemComponent(capacity=1200,emissionRate=52f,lifetimeSeconds=6f,startSpeed=0.9f,gravity=-0.12f)
  smoke.material=MaterialComponent(Float3(0.19f,0.19f,0.19f),roughness=1f)
  val fire=CombustionFireState(id,objectId,obj.transform.position,0.65f,850f,state.remainingMassKg,smoke.id)
  fires[id]=fire;visualIds[id]=flame.id;smokeIds[id]=smoke.id
  objects[objectId]=state.copy(burning=true)
  return fire
 }
 fun extinguish(scene:GameObjectScene,id:String,agent:ExtinguishingAgent,amount:Float):Boolean{
  require(amount.isFinite()&&amount>0f);val fire=fires[id]?:return false
  val state=objects[fire.objectId]?:return false
  val efficiency=when(agent){
   ExtinguishingAgent.WATER->when(state.profile.kind){CombustibleMaterialKind.LIQUID_FUEL,CombustibleMaterialKind.GAS->0.02f;CombustibleMaterialKind.ELECTRICAL->0.01f;else->0.12f}
   ExtinguishingAgent.FOAM->if(state.profile.kind in setOf(CombustibleMaterialKind.LIQUID_FUEL,CombustibleMaterialKind.GAS))0.22f else 0.08f
   ExtinguishingAgent.DRY_CHEMICAL->0.2f
   ExtinguishingAgent.CARBON_DIOXIDE->if(state.profile.kind in setOf(CombustibleMaterialKind.ELECTRICAL,CombustibleMaterialKind.LIQUID_FUEL,CombustibleMaterialKind.GAS))0.24f else 0.07f
   ExtinguishingAgent.FIRE_BLANKET->0.45f
  }
  val reduction=(amount*efficiency).coerceAtMost(1f)
  val next=fire.copy(intensity=(fire.intensity-reduction).coerceAtLeast(0f))
  if(next.intensity<=0.025f){
   fires.remove(id);objects[fire.objectId]=state.copy(burning=false)
   visualIds.remove(id)?.let(scene::remove);smokeIds.remove(id)?.let(scene::remove)
  }else{
   fires[id]=next;visualIds[id]?.let(scene::find)?.let{it.particleSystem=it.particleSystem?.copy(emissionRate=110f*next.intensity)}
   cooling[fire.objectId]=(cooling[fire.objectId]?:0f)+amount*when(agent){ExtinguishingAgent.WATER->18f;ExtinguishingAgent.FOAM->7f;ExtinguishingAgent.CARBON_DIOXIDE->2f;ExtinguishingAgent.DRY_CHEMICAL->1f;ExtinguishingAgent.FIRE_BLANKET->4f}
  }
  return true
 }
 fun detonateVaporCloud(scene:GameObjectScene,id:String,pressureScale:Float=1f,hazards:PollutionFireDisasterSystem?=null,destruction:EnvironmentDestructionSystem?=null):ExplosionResult?{
  val cloud=vaporClouds[id]?:return null
  val volume=4f/3f*PI.toFloat()*cloud.radius.pow(3);val concentration=cloud.vaporMassKg/volume
  vaporClouds.remove(id)
  if(concentration !in cloud.lowerFlammableLimitKgM3..cloud.upperFlammableLimitKgM3)return null
  val power=(cloud.vaporMassKg*43000f*pressureScale).coerceAtLeast(1f)
  if(hazards!=null)return hazards.explode(scene,"combustion-$id",cloud.position,cloud.radius*4f,power,destruction)
  val affected=mutableListOf<String>();val events=mutableListOf<HazardEvent>()
  scene.all().filter{it.active&&it.rigidBody!=null}.forEach{obj->
   val dx=obj.transform.position.x-cloud.position.x;val dy=obj.transform.position.y-cloud.position.y;val dz=obj.transform.position.z-cloud.position.z
   val d=sqrt(dx*dx+dy*dy+dz*dz);if(d>cloud.radius*4f)return@forEach
   val falloff=(1f-d/(cloud.radius*4f)).coerceAtLeast(0f);val len=d.coerceAtLeast(0.001f);val impulse=power*falloff/(obj.rigidBody!!.mass*10000f)
   val body=obj.rigidBody!!;obj.rigidBody=body.copy(linearVelocity=Float3(body.linearVelocity.x+dx/len*impulse,body.linearVelocity.y+dy/len*impulse+impulse*0.2f,body.linearVelocity.z+dz/len*impulse))
   affected+=obj.id;events+=HazardEvent("COMBUSTION_BLAST_IMPULSE",id,obj.id,impulse)
  }
  val flash=scene.create(GameObjectType.PARTICLE_SYSTEM,"Combustion Explosion $id")
  flash.transform=ObjectTransform(position=cloud.position,scale=Float3(cloud.radius,cloud.radius,cloud.radius))
  flash.particleSystem=ParticleSystemComponent(capacity=1200,emissionRate=1000f,lifetimeSeconds=0.7f,startSpeed=18f,gravity=2f)
  flash.material=MaterialComponent(Float3(1f,0.43f,0.05f),emissive=Float3(1f,0.32f,0.02f))
  return ExplosionResult("combustion-$id",affected,emptyList(),emptyMap(),events)
 }
 fun advance(scene:GameObjectScene,deltaSeconds:Float):CombustionAdvanceReport{
  require(deltaSeconds.isFinite()&&deltaSeconds in 0f..0.1f)
  if(deltaSeconds==0f)return report()
  val events=mutableListOf<CombustionEvent>()
  val heatDelta=objects.mapValues{0f}.toMutableMap()
  fires.values.toList().forEach{fire->
   val fuel=objects[fire.objectId]?:return@forEach
   val burnKg=(0.00035f*fire.intensity*deltaSeconds/fuel.profile.heatOfCombustionMJPerKg.coerceAtLeast(1f)*16f).coerceAtMost(fire.remainingFuelKg)
   val remaining=(fire.remainingFuelKg-burnKg).coerceAtLeast(0f)
   val obj=scene.find(fire.objectId)
   val position=obj?.transform?.position?:fire.position
   val updated=fire.copy(position=position,remainingFuelKg=remaining,elapsedSeconds=fire.elapsedSeconds+deltaSeconds,
    intensity=if(remaining<=0f)0f else fire.intensity,flameTemperatureC=(fire.flameTemperatureC-0.4f*deltaSeconds).coerceAtLeast(450f))
   val radiation=fire.intensity*95f*deltaSeconds/(1f+distance(position,fire.position)*0.2f)
   objects.values.filter{it.objectId!=fire.objectId}.forEach{target->
    val targetObject=scene.find(target.objectId)?:return@forEach
    val d=distance(position,targetObject.transform.position)
    if(d<5f){val gain=radiation*target.profile.flameSpreadFactor/(1f+d*d*0.35f)/(target.initialMassKg*target.profile.heatCapacityKJPerKgK).coerceAtLeast(0.1f)
     heatDelta[target.objectId]=(heatDelta[target.objectId]?:0f)+gain
    }
   }
   val smoke=scene.find(fire.smokeObjectId)
   smoke?.let{it.transform=it.transform.copy(position=it.transform.position.copy(y=it.transform.position.y+deltaSeconds*0.18f),scale=Float3(it.transform.scale.x+deltaSeconds*0.025f,it.transform.scale.y+deltaSeconds*0.035f,it.transform.scale.z+deltaSeconds*0.025f))}
   if(remaining<=0.0001f){fires.remove(fire.id);objects[fire.objectId]=fuel.copy(remainingMassKg=remaining,burning=false);visualIds.remove(fire.id)?.let(scene::remove);smokeIds.remove(fire.id)?.let(scene::remove);events+=CombustionEvent("FUEL_EXHAUSTED",fire.id,fire.objectId,burnKg)}
   else{fires[fire.id]=updated;objects[fire.objectId]=fuel.copy(remainingMassKg=remaining)}
   events+=CombustionEvent("COMBUSTION_HEAT_RELEASED",fire.id,fire.objectId,burnKg*fuel.profile.heatOfCombustionMJPerKg)
   if(burnKg>0f)events+=CombustionEvent("SMOKE_EMITTED",fire.id,fire.smokeObjectId,burnKg*fuel.profile.smokeYieldKgPerKg)\n   scene.find(fire.smokeObjectId)?.let{it.particleSystem=it.particleSystem?.copy(emissionRate=(52f+burnKg*fuel.profile.smokeYieldKgPerKg*1000f).coerceAtMost(240f))}
  }
  objects.values.toList().forEach{state->
   val conduction=objects.values.filter{it.objectId!=state.objectId}.sumOf{other->
    val a=scene.find(state.objectId)?.transform?.position?:return@sumOf 0.0
    val b=scene.find(other.objectId)?.transform?.position?:return@sumOf 0.0
    val d=distance(a,b);if(d<2.5f)((other.surfaceTemperatureC-state.surfaceTemperatureC)*min(state.profile.thermalConductivity,other.profile.thermalConductivity)*deltaSeconds*0.08f/(d+0.1f)).toDouble() else 0.0
   }.toFloat()
   val coolingC=cooling.remove(state.objectId)?:0f
   val temp=(state.surfaceTemperatureC+(heatDelta[state.objectId]?:0f)+conduction-coolingC).coerceAtLeast(20f)
   val next=state.copy(surfaceTemperatureC=temp)
   objects[state.objectId]=next
   if(next.profile.isCombustible&&!next.burning&&next.remainingMassKg>0f&&temp>=next.profile.ignitionTemperatureC*(1f+next.profile.moistureFraction*1.8f)){
    val fireId="auto-ignition-${state.objectId}-${(temp*10).toInt()}"
    if(fireId !in fires)runCatching{ignite(scene,fireId,state.objectId)}.onSuccess{events+=CombustionEvent("AUTO_IGNITION",fireId,state.objectId,temp)}
   }
  }
  return report(events)
 }
 fun report(events:List<CombustionEvent> = emptyList())=CombustionAdvanceReport(fires.values.toList(),objects.values.toList(),events,objects.values.maxOfOrNull{it.surfaceTemperatureC}?:20f)
 private fun distance(a:Float3,b:Float3)=sqrt((a.x-b.x).pow(2)+(a.y-b.y).pow(2)+(a.z-b.z).pow(2))
}
