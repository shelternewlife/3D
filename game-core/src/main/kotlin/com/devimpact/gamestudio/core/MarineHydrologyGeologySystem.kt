package com.devimpact.gamestudio.core

import kotlin.math.*

enum class RockKind { GRANITE, BASALT, LIMESTONE, SANDSTONE, SHALE, MARBLE, QUARTZITE, OBSIDIAN }
enum class MineralKind { QUARTZ, FELDSPAR, CALCITE, MICA, HEMATITE, MAGNETITE, COPPER_ORE, GOLD_ORE, GYPSUM }
enum class StratumKind { TOPSOIL, CLAY, SILT, SAND, GRAVEL, LIMESTONE, SANDSTONE, SHALE, GRANITE, BASALT, AQUIFER }
data class HydroCell(val id:String,val center:Float3,val areaSquareMeters:Float,val bedElevationMeters:Float,
 val waterDepthMeters:Float=0f,val salinityPsu:Float=0f,val temperatureC:Float=15f,val porosity:Float=0.25f,
 val permeability:Float=1e-5f,val groundwaterHeadMeters:Float=0f) {
 init { require(id.isNotBlank()&&areaSquareMeters.isFinite()&&areaSquareMeters>0f&&
 listOf(bedElevationMeters,waterDepthMeters,salinityPsu,temperatureC,porosity,permeability,groundwaterHeadMeters).all{it.isFinite()}&&
 waterDepthMeters>=0f&&salinityPsu in 0f..45f&&porosity in 0f..1f&&permeability>=0f) }
}
data class WaterLink(val from:String,val to:String,val lengthMeters:Float,val widthMeters:Float,val bedSlope:Float=0.001f,val roughness:Float=0.035f) {
 init { require(from!=to&&lengthMeters>0f&&widthMeters>0f&&roughness>0f&&listOf(lengthMeters,widthMeters,bedSlope,roughness).all{it.isFinite()}) }
}
data class RockDeposit(val id:String,val position:Float3,val radius:Float,val rock:RockKind,val hardnessMohs:Float,val densityKgM3:Float,val porosity:Float) {
 init { require(id.isNotBlank()&&radius>0f&&hardnessMohs in 0f..10f&&densityKgM3>0f&&porosity in 0f..1f) }
}
data class MineralDeposit(val id:String,val position:Float3,val radius:Float,val mineral:MineralKind,val gradeFraction:Float,val estimatedMassKg:Float,val hostRock:RockKind) {
 init { require(id.isNotBlank()&&radius>0f&&gradeFraction in 0f..1f&&estimatedMassKg>=0f) }
}
data class GeologicalLayer(val id:String,val topMeters:Float,val bottomMeters:Float,val kind:StratumKind,val porosity:Float,val permeability:Float,val hardnessMohs:Float) {
 init { require(id.isNotBlank()&&topMeters>=bottomMeters&&porosity in 0f..1f&&permeability>=0f&&hardnessMohs in 0f..10f) }
}
data class WaterColumnState(val cellId:String,val surfaceElevationMeters:Float,val velocity:Float3,val waveHeightMeters:Float,val groundwaterStorageCubicMeters:Float)
data class MarineAdvanceReport(val elapsedSeconds:Double,val transferredWaterCubicMeters:Float,val infiltratedWaterCubicMeters:Float,val events:List<String>,val columns:List<WaterColumnState>)
data class CleanupReport(val removedPollution:Float,val removedWasteKg:Float,val affectedSources:Int)
private data class WaveSource(val id:String,val x:Float,val z:Float,val amplitude:Float,val wavelength:Float,val speed:Float,val heading:Float)
private data class CurrentSource(val center:Float3,val radius:Float,val velocity:Float3)
private data class RiverSource(val link:WaterLink,val inflow:Float)
private data class WaterfallSource(val link:WaterLink,val drop:Float,val discharge:Float)

/** Game-scale coupled surface water, tide, wave, river, groundwater and geology simulation. */
class MarineHydrologyGeologySystem {
 private val cells=linkedMapOf<String,HydroCell>(); private val links=mutableListOf<WaterLink>()
 private val waves=linkedMapOf<String,WaveSource>(); private val currents=mutableListOf<CurrentSource>()
 private val rivers=mutableListOf<RiverSource>(); private val waterfalls=mutableListOf<WaterfallSource>()
 private val rocks=linkedMapOf<String,RockDeposit>(); private val minerals=linkedMapOf<String,MineralDeposit>()
 private val layers=linkedMapOf<String,MutableList<GeologicalLayer>>(); private val velocities=mutableMapOf<String,Float3>(); private val swimInputs=mutableMapOf<String,Pair<Float3,Float>>()
 private var tideAmplitude=0f; private var tidePeriod=44714f; private var tidePhase=0f
 var elapsedSeconds:Double=0.0; private set
 fun registerCell(cell:HydroCell){require(cells.putIfAbsent(cell.id,cell)==null)}
 fun connect(link:WaterLink){require(cells.containsKey(link.from)&&cells.containsKey(link.to)&&links.none{it.from==link.from&&it.to==link.to});links+=link}
 fun cells()=cells.values.toList()
 fun registerWave(id:String,x:Float,z:Float,amplitude:Float,wavelength:Float,speed:Float,heading:Float=0f){
  require(id.isNotBlank()&&id !in waves&&amplitude>=0f&&wavelength>0f&&speed>=0f)
  waves[id]=WaveSource(id,x,z,amplitude,wavelength,speed,heading)
 }
 fun removeWave(id:String)=waves.remove(id)!=null
 fun setTide(amplitudeMeters:Float,periodSeconds:Float,phaseRadians:Float=0f){
  require(amplitudeMeters>=0f&&periodSeconds>0f&&listOf(amplitudeMeters,periodSeconds,phaseRadians).all{it.isFinite()})
  tideAmplitude=amplitudeMeters;tidePeriod=periodSeconds;tidePhase=phaseRadians
 }
 fun tideHeightMeters()=(tideAmplitude*sin(2.0*PI*elapsedSeconds/tidePeriod+tidePhase)).toFloat()
 fun registerCurrent(center:Float3,radius:Float,velocity:Float3){require(radius>0f);currents+=CurrentSource(center,radius,velocity)}
 fun registerRiver(link:WaterLink,inflowCubicMetersPerSecond:Float){require(links.contains(link)&&inflowCubicMetersPerSecond>=0f);rivers+=RiverSource(link,inflowCubicMetersPerSecond)}
 fun registerWaterfall(link:WaterLink,dropMeters:Float,discharge:Float){require(links.contains(link)&&dropMeters>0f&&discharge>=0f);waterfalls+=WaterfallSource(link,dropMeters,discharge)}
 fun registerRock(deposit:RockDeposit){require(rocks.putIfAbsent(deposit.id,deposit)==null)}
 fun registerMineral(deposit:MineralDeposit){require(minerals.putIfAbsent(deposit.id,deposit)==null)}
 fun addLayer(columnId:String,layer:GeologicalLayer){
  val stack=layers.getOrPut(columnId){mutableListOf()}
  require(stack.none{it.id==layer.id}&&(stack.isEmpty()||layer.topMeters<=stack.minOf{it.bottomMeters}))
  stack+=layer;stack.sortByDescending{it.topMeters}
 }
 fun rocks()=rocks.values.toList(); fun minerals()=minerals.values.toList(); fun strata(columnId:String)=layers[columnId]?.toList().orEmpty()
 fun waveHeight(x:Float,z:Float)=waves.values.sumOf{w->
  val k=2f*PI.toFloat()/w.wavelength
  (w.amplitude*sin(k*((x-w.x)*cos(w.heading)+(z-w.z)*sin(w.heading))-k*w.speed*elapsedSeconds)).toDouble()
 }.toFloat()
 fun currentAt(p:Float3):Float3 {
  var v=Float3()
  currents.forEach{c->val dx=p.x-c.center.x;val dy=p.y-c.center.y;val dz=p.z-c.center.z;val d=sqrt(dx*dx+dy*dy+dz*dz)
   if(d<c.radius){val f=(1f-d/c.radius).pow(2);v=Float3(v.x+c.velocity.x*f,v.y+c.velocity.y*f,v.z+c.velocity.z*f)}}
  return v
 }
 fun sample(id:String):WaterColumnState {
  val c=cells[id]?:error("Unknown water cell")
  val current=currentAt(c.center);val flow=velocities[id]?:Float3()
  return WaterColumnState(id,c.bedElevationMeters+c.waterDepthMeters+tideHeightMeters()+waveHeight(c.center.x,c.center.z),
   Float3(flow.x+current.x,flow.y+current.y,flow.z+current.z),waveHeight(c.center.x,c.center.z),
   c.groundwaterHeadMeters*c.areaSquareMeters*c.porosity)
 }
 /** Finite-volume link fluxes, Manning channel flow, waterfall discharge and Darcy infiltration. */
 fun advance(deltaSeconds:Float):MarineAdvanceReport {
  require(deltaSeconds.isFinite()&&deltaSeconds in 0f..10f)
  if(deltaSeconds<=0f)return MarineAdvanceReport(elapsedSeconds,0f,0f,emptyList(),cells.keys.map(::sample))
  val count=ceil(deltaSeconds/0.05f).toInt().coerceAtLeast(1);val dt=deltaSeconds/count
  var transferred=0f;var infiltrated=0f;val events=mutableListOf<String>()
  repeat(count){
   val changes=cells.keys.associateWith{0f}.toMutableMap()
   links.forEach{l->
    val a=cells.getValue(l.from);val b=cells.getValue(l.to)
    val head=(a.bedElevationMeters+a.waterDepthMeters)-(b.bedElevationMeters+b.waterDepthMeters)
    if(abs(head)>1e-6f){
     val src=if(head>0f)a else b;val dst=if(head>0f)b else a
     val depth=src.waterDepthMeters.coerceAtLeast(0.001f);val slope=abs(head)/l.lengthMeters
     val rh=depth*l.widthMeters/(l.widthMeters+2f*depth)
     val speed=(1f/l.roughness)*rh.pow(2f/3f)*sqrt(slope)
     val volume=min(src.waterDepthMeters*src.areaSquareMeters,speed*l.widthMeters*depth*dt).coerceAtLeast(0f)
     changes[src.id]=(changes[src.id]?:0f)-volume/src.areaSquareMeters
     changes[dst.id]=(changes[dst.id]?:0f)+volume/dst.areaSquareMeters;transferred+=volume
    }
   }
   rivers.forEach{r->val dst=cells.getValue(r.link.to);changes[dst.id]=(changes[dst.id]?:0f)+r.inflow*dt/dst.areaSquareMeters;events+="RIVER_FLOW:"+r.link.from+":"+r.inflow}
   waterfalls.forEach{w->val dst=cells.getValue(w.link.to);changes[dst.id]=(changes[dst.id]?:0f)+w.discharge*dt/dst.areaSquareMeters;events+="WATERFALL:"+w.drop}
   cells.values.toList().forEach{c->
    val infiltration=min(c.waterDepthMeters,c.permeability*c.waterDepthMeters*dt)
    infiltrated+=infiltration*c.areaSquareMeters
    val depth=(c.waterDepthMeters+(changes[c.id]?:0f)-infiltration).coerceAtLeast(0f)
    val adjacent=links.filter{it.from==c.id||it.to==c.id}
    val flow=if(adjacent.isEmpty())Float3() else {
     val net=adjacent.sumOf{l->val other=cells.getValue(if(l.from==c.id)l.to else l.from)
      ((c.bedElevationMeters+c.waterDepthMeters-other.bedElevationMeters-other.waterDepthMeters)/l.lengthMeters).toDouble()}.toFloat()
     Float3(net,0f,0f)
    }
    cells[c.id]=c.copy(waterDepthMeters=depth,groundwaterHeadMeters=c.groundwaterHeadMeters+infiltration/max(c.porosity,0.01f))
    velocities[c.id]=flow
   }
   elapsedSeconds+=dt
  }
  return MarineAdvanceReport(elapsedSeconds,transferred,infiltrated,events,cells.keys.map(::sample))
 }
 /** Buoyancy and hydrodynamic drag act on rigid bodies; characters receive upward swim support and current drift. */
 fun applyToScene(scene:GameObjectScene,dt:Float){
  scene.all().filter{it.active}.forEach{o->
   val p=o.transform.position
   val c=cells.values.minByOrNull{(it.center.x-p.x).pow(2)+(it.center.z-p.z).pow(2)}?:return@forEach
   val state=sample(c.id);val submerged=(state.surfaceElevationMeters-p.y).coerceIn(0f,2.5f)
   if(submerged<=0f)return@forEach
   o.rigidBody?.let{b->
    val drag=(0.8f*submerged).coerceAtMost(1f);val buoyancy=9.81f*1000f*submerged*0.0008f/b.mass
    o.rigidBody=b.copy(linearVelocity=Float3(b.linearVelocity.x+(state.velocity.x-b.linearVelocity.x)*drag*dt,
     b.linearVelocity.y+buoyancy*dt,b.linearVelocity.z+(state.velocity.z-b.linearVelocity.z)*drag*dt))
   }
   if(o.type==GameObjectType.CHARACTER)o.rigidBody?.let{b->
    val swim=swimInputs[o.id];val direction=swim?.first?:Float3();val stroke=swim?.second?:0f
    o.rigidBody=b.copy(linearVelocity=Float3(
     b.linearVelocity.x+state.velocity.x*0.65f*dt+direction.x*stroke*2.2f*dt,
     b.linearVelocity.y+0.8f*dt+direction.y*stroke*2.2f*dt,
     b.linearVelocity.z+state.velocity.z*0.65f*dt+direction.z*stroke*2.2f*dt))
   }
  }
 }
 fun setSwimInput(characterObjectId:String,direction:Float3,strokeStrength:Float=1f){
  require(characterObjectId.isNotBlank()&&strokeStrength.isFinite()&&strokeStrength in 0f..2f)
  require(listOf(direction.x,direction.y,direction.z).all{it.isFinite()})
  swimInputs[characterObjectId]=direction to strokeStrength
 }
 fun clearSwimInput(characterObjectId:String){swimInputs.remove(characterObjectId)}
 fun impactObjects(scene:GameObjectScene,center:Float3,radius:Float,impulse:Float){
  require(radius>0f&&impulse>=0f)
  scene.all().filter{it.active&&it.rigidBody!=null}.forEach{o->
   val p=o.transform.position;val dx=p.x-center.x;val dy=p.y-center.y;val dz=p.z-center.z;val d=sqrt(dx*dx+dy*dy+dz*dz)
   if(d>0f&&d<radius){val f=impulse*(1f-d/radius)/o.rigidBody!!.mass
    o.rigidBody=o.rigidBody!!.copy(linearVelocity=Float3(o.rigidBody!!.linearVelocity.x+dx/d*f,o.rigidBody!!.linearVelocity.y+dy/d*f,o.rigidBody!!.linearVelocity.z+dz/d*f))}
  }
 }
 fun cleanupEnvironment(hazards:PollutionFireDisasterSystem,center:Float3,radius:Float,pollutionRemoval:Float,wasteRemovalKg:Float):CleanupReport{
  require(radius>0f&&pollutionRemoval>=0f&&wasteRemovalKg>=0f)
  var p=0f;var w=0f;var n=0
  hazards.pollutionCells().filter{distance(it.position,center)<=radius+it.radius}.forEach{val v=min(it.concentration,pollutionRemoval);hazards.cleanPollution(it.id,pollutionRemoval);p+=v;n++}
  hazards.wasteDeposits().filter{distance(it.position,center)<=radius+it.radius}.forEach{val v=min(it.massKg,wasteRemovalKg);if(v>0f){hazards.cleanupWaste(it.id,v);w+=v;n++}}
  return CleanupReport(p,w,n)
 }
}
