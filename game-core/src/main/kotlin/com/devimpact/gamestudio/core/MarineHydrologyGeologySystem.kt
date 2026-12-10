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
data class MarineMineralDeposit(val id:String,val position:Float3,val radius:Float,val mineral:MineralKind,val gradeFraction:Float,val estimatedMassKg:Float,val hostRock:RockKind) {
 init { require(id.isNotBlank()&&radius>0f&&gradeFraction in 0f..1f&&estimatedMassKg>=0f) }
}
data class GeologicalLayer(val id:String,val topMeters:Float,val bottomMeters:Float,val kind:StratumKind,val porosity:Float,val permeability:Float,val hardnessMohs:Float) {
 init { require(id.isNotBlank()&&topMeters>=bottomMeters&&porosity in 0f..1f&&permeability>=0f&&hardnessMohs in 0f..10f) }
}
data class WaterColumnState(val cellId:String,val surfaceElevationMeters:Float,val velocity:Float3,val waveHeightMeters:Float,val groundwaterStorageCubicMeters:Float)
data class MarineAdvanceReport(val elapsedSeconds:Double,val transferredWaterCubicMeters:Float,val infiltratedWaterCubicMeters:Float,val events:List<String>,val columns:List<WaterColumnState>)
data class CleanupReport(val removedPollution:Float,val removedWasteKg:Float,val affectedSources:Int)
data class WaterfallSprayParticle(val position:Float3,val velocity:Float3,val ageSeconds:Float,val lifetimeSeconds:Float)
data class MarineMiningReport(val depositId:String,val extractedOreKg:Float,val excavatedVolumeCubicMeters:Float,val terrainVerticesChanged:Int,val remainingOreKg:Float)
data class SwimLimbPose(val leftArmRadians:Float,val rightArmRadians:Float,val leftLegRadians:Float,val rightLegRadians:Float,val strokePhaseRadians:Float,val leftForearmRadians:Float=0f,val rightForearmRadians:Float=0f,val leftShinRadians:Float=0f,val rightShinRadians:Float=0f,val spinePitchRadians:Float=0f)
private data class WaveSource(val id:String,val x:Float,val z:Float,val amplitude:Float,val wavelength:Float,val speed:Float,val heading:Float)
private data class CurrentSource(val center:Float3,val radius:Float,val velocity:Float3)
private data class RiverSource(val link:WaterLink,val inflow:Float)
private data class WaterfallSource(val link:WaterLink,val drop:Float,val discharge:Float,val sprayRate:Float=24f)

/** Game-scale coupled surface water, tide, wave, river, groundwater and geology simulation. */
class MarineHydrologyGeologySystem {
 private val cells=linkedMapOf<String,HydroCell>(); private val links=mutableListOf<WaterLink>()
 private val waves=linkedMapOf<String,WaveSource>(); private val currents=mutableListOf<CurrentSource>()
 private val rivers=mutableListOf<RiverSource>(); private val waterfalls=mutableListOf<WaterfallSource>()
 private val rocks=linkedMapOf<String,RockDeposit>(); private val minerals=linkedMapOf<String,MarineMineralDeposit>()
 private val layers=linkedMapOf<String,MutableList<GeologicalLayer>>(); private val velocities=mutableMapOf<String,Float3>()
 private val linkDischarge=mutableMapOf<String,Float>(); private val groundwaterFlow=mutableMapOf<String,Float>()
 private val swimInputs=mutableMapOf<String,Pair<Float3,Float>>(); private val swimPhases=mutableMapOf<String,Float>(); private val swimBaseBoneRotations=mutableMapOf<String,Float3>()
 private val sprayParticles=mutableListOf<WaterfallSprayParticle>(); private val sprayRenderObjectIds=mutableListOf<String>(); private var sprayAccumulator=0f
 private var excavationSequence=0L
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
 fun registerWaterfall(link:WaterLink,dropMeters:Float,discharge:Float,sprayParticlesPerSecond:Float=24f){
  require(links.contains(link)&&dropMeters>0f&&discharge>=0f&&sprayParticlesPerSecond in 0f..2000f)
  waterfalls+=WaterfallSource(link,dropMeters,discharge,sprayParticlesPerSecond)
 }
 fun registerRock(deposit:RockDeposit){require(rocks.putIfAbsent(deposit.id,deposit)==null)}
 fun registerMineral(deposit:MarineMineralDeposit){require(minerals.putIfAbsent(deposit.id,deposit)==null)}
 fun addLayer(columnId:String,layer:GeologicalLayer){
  val stack=layers.getOrPut(columnId){mutableListOf()}
  require(stack.none{it.id==layer.id}&&(stack.isEmpty()||layer.topMeters<=stack.minOf{it.bottomMeters}))
  stack+=layer;stack.sortByDescending{it.topMeters}
 }
 fun rocks()=rocks.values.toList(); fun minerals()=minerals.values.toList(); fun strata(columnId:String)=layers[columnId]?.toList().orEmpty()
 /** Removes a vertical geological interval and preserves the unexcavated upper/lower layer sections. */
 fun excavateLayerInterval(columnId:String,topMeters:Float,bottomMeters:Float):List<GeologicalLayer>{
  require(columnId.isNotBlank()&&topMeters.isFinite()&&bottomMeters.isFinite()&&topMeters>bottomMeters)
  val stack=layers[columnId]?:return emptyList();val removed=mutableListOf<GeologicalLayer>();val kept=mutableListOf<GeologicalLayer>()
  stack.forEach{layer->
   if(layer.topMeters<=bottomMeters||layer.bottomMeters>=topMeters){kept+=layer}
   else{
    removed+=layer.copy(topMeters=min(layer.topMeters,topMeters),bottomMeters=max(layer.bottomMeters,bottomMeters))
    if(layer.topMeters>topMeters){excavationSequence++;kept+=layer.copy(id=layer.id+"-upper-"+excavationSequence,bottomMeters=topMeters)}
    if(layer.bottomMeters<bottomMeters){excavationSequence++;kept+=layer.copy(id=layer.id+"-lower-"+excavationSequence,topMeters=bottomMeters)}
   }
  }
  layers[columnId]=kept.sortedByDescending{it.topMeters}.toMutableList()
  return removed
 }
 fun waveHeight(x:Float,z:Float)=waves.values.sumOf{w->
  val k=2f*PI.toFloat()/w.wavelength
  val depth=cells.values.minByOrNull{(it.center.x-x).pow(2)+(it.center.z-z).pow(2)}?.waterDepthMeters?.coerceAtLeast(0.05f)?:10f
  val omega=sqrt(9.81f*k*tanh(k*depth))
  (w.amplitude*sin(k*((x-w.x)*cos(w.heading)+(z-w.z)*sin(w.heading))-omega*elapsedSeconds)).toDouble()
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
 /** Graph-based shallow-water Saint-Venant solver with momentum, conservative fluxes,
  * Darcy exchange between aquifers, Manning friction and Lagrangian waterfall spray. */
 fun advance(deltaSeconds:Float):MarineAdvanceReport {
  require(deltaSeconds.isFinite()&&deltaSeconds in 0f..10f)
  if(deltaSeconds<=0f)return MarineAdvanceReport(elapsedSeconds,0f,0f,emptyList(),cells.keys.map(::sample))
  val count=ceil(deltaSeconds/0.02f).toInt().coerceAtLeast(1);val dt=deltaSeconds/count
  var transferred=0f;var infiltrated=0f;val events=mutableListOf<String>()
  repeat(count){
   val dh=cells.keys.associateWith{0f}.toMutableMap();val dg=cells.keys.associateWith{0f}.toMutableMap();val dm=cells.keys.associateWith{Float3()}.toMutableMap()
   links.forEach{l->
    val a=cells.getValue(l.from);val b=cells.getValue(l.to)
    val ha=a.bedElevationMeters+a.waterDepthMeters;val hb=b.bedElevationMeters+b.waterDepthMeters
    val h=((a.waterDepthMeters+b.waterDepthMeters)*0.5f).coerceAtLeast(0.001f)
    val q0=linkDischarge[l.from+"->"+l.to]?:0f;val slope=(ha-hb)/l.lengthMeters
    val rh=h*l.widthMeters/(l.widthMeters+2f*h)
    val friction=9.81f*l.roughness*l.roughness*q0*abs(q0)/(l.widthMeters*l.widthMeters*rh.pow(4f/3f).coerceAtLeast(1e-6f))
    val q=q0+9.81f*h*(slope-friction)*dt*l.widthMeters
    val qmax=(sqrt(9.81f*h)*h*l.widthMeters*0.8f).coerceAtLeast(0.001f)
    val limited=q.coerceIn(-qmax,qmax);val donor=if(limited>=0f)a else b
    val volume=min(abs(limited)*dt,donor.waterDepthMeters*donor.areaSquareMeters).coerceAtLeast(0f)
    val signed=if(limited>=0f)volume else -volume
    dh[a.id]=(dh[a.id]?:0f)-signed/a.areaSquareMeters;dh[b.id]=(dh[b.id]?:0f)+signed/b.areaSquareMeters
    val velocity=limited/(l.widthMeters*h);val va=dm[a.id]?:Float3();val vb=dm[b.id]?:Float3()
    dm[a.id]=Float3(va.x+velocity*0.5f,va.y,va.z);dm[b.id]=Float3(vb.x+velocity*0.5f,vb.y,vb.z)
    linkDischarge[l.from+"->"+l.to]=limited;transferred+=volume
   }
   rivers.forEach{r->val c=cells.getValue(r.link.to);dh[c.id]=(dh[c.id]?:0f)+r.inflow*dt/c.areaSquareMeters}
   waterfalls.forEach{w->
    val c=cells.getValue(w.link.to);dh[c.id]=(dh[c.id]?:0f)+w.discharge*dt/c.areaSquareMeters
    sprayAccumulator+=w.sprayRate*dt;val emit=floor(sprayAccumulator).toInt().coerceAtMost(256);sprayAccumulator-=emit
    repeat(emit){i->val angle=i*2.3999632f+elapsedSeconds.toFloat()*1.7f
     sprayParticles+=WaterfallSprayParticle(Float3(c.center.x,c.bedElevationMeters+w.drop,c.center.z),
      Float3(cos(angle)*0.7f,1.5f+(i%5)*0.25f,sin(angle)*0.7f),0f,2.5f+(i%4)*0.5f)}
    events+="WATERFALL_SPRAY:"+emit
   }
   // Saturated lateral groundwater flow follows Darcy's law across connected porous cells.
   links.forEach{l->
    val a=cells.getValue(l.from);val b=cells.getValue(l.to)
    val headA=a.bedElevationMeters+a.groundwaterHeadMeters;val headB=b.bedElevationMeters+b.groundwaterHeadMeters
    val conductivity=(a.permeability+b.permeability)*0.5f
    val area=l.widthMeters*max(min(a.groundwaterHeadMeters,b.groundwaterHeadMeters),0.05f)
    val q=conductivity*area*(headA-headB)/l.lengthMeters;val v=q*dt
    groundwaterFlow[l.from+"->"+l.to]=q;groundwaterFlow[l.to+"->"+l.from]=-q
    dg[a.id]=(dg[a.id]?:0f)-v/a.areaSquareMeters;dg[b.id]=(dg[b.id]?:0f)+v/b.areaSquareMeters
   }
   cells.values.toList().forEach{c->
    val infiltration=min(c.waterDepthMeters,c.permeability*dt*c.waterDepthMeters)
    infiltrated+=infiltration*c.areaSquareMeters
    val depth=(c.waterDepthMeters+(dh[c.id]?:0f)-infiltration).coerceAtLeast(0f)
    val old=velocities[c.id]?:Float3();val impulse=dm[c.id]?:Float3()
    val damping=(1f-9.81f*c.permeability*dt).coerceIn(0f,1f)
    val aquifer=dg[c.id]?:0f
    cells[c.id]=c.copy(waterDepthMeters=depth,groundwaterHeadMeters=(c.groundwaterHeadMeters+infiltration/max(c.porosity,0.01f)+aquifer).coerceAtLeast(0f))
    velocities[c.id]=Float3((old.x+impulse.x+currentAt(c.center).x)*damping,old.y,(old.z+impulse.z+currentAt(c.center).z)*damping)
   }
   for(i in sprayParticles.indices.reversed()){
    val p=sprayParticles[i];val drag=exp(-0.35f*dt);val v=Float3(p.velocity.x*drag,p.velocity.y-9.81f*dt,p.velocity.z*drag)
    val pos=Float3(p.position.x+v.x*dt,p.position.y+v.y*dt,p.position.z+v.z*dt);val age=p.ageSeconds+dt
    if(age>=p.lifetimeSeconds||pos.y<=0f)sprayParticles.removeAt(i) else sprayParticles[i]=p.copy(position=pos,velocity=v,ageSeconds=age)
   }
   elapsedSeconds+=dt
  }
  return MarineAdvanceReport(elapsedSeconds,transferred,infiltrated,events,cells.keys.map(::sample))
 }
 fun waterfallSpraySnapshot()=sprayParticles.toList()
 /** Materializes spray as real scene-rendered water particles and updates/removes them each physics step. */
 fun syncWaterfallSprayToScene(scene:GameObjectScene){
  val particles=sprayParticles.toList()
  while(sprayRenderObjectIds.size<particles.size){
   val obj=GameObject(name="Waterfall Spray",type=GameObjectType.SPHERE,
    transform=ObjectTransform(scale=Float3(0.045f,0.045f,0.045f)),
    mesh=MeshComponent(GameObjectType.SPHERE,Float3(0.48f,0.78f,0.94f)),
    meshFilter=MeshFilterComponent(GameObjectType.SPHERE),meshRenderer=MeshRendererComponent(),
    material=MaterialComponent(Float3(0.48f,0.78f,0.94f),metallic=0.04f,roughness=0.12f))
   scene.add(obj);sprayRenderObjectIds+=obj.id
  }
  particles.forEachIndexed{index,particle->
   scene.all().firstOrNull{it.id==sprayRenderObjectIds[index]}?.let{obj->
    obj.transform=ObjectTransform(position=particle.position,scale=Float3(0.035f,0.05f,0.035f))
   }
  }
  while(sprayRenderObjectIds.size>particles.size){val id=sprayRenderObjectIds.removeAt(sprayRenderObjectIds.lastIndex);scene.remove(id)}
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
    if(stroke>0f) {
     val pose=advanceSwimAnimation(o.id,dt)
     o.autoRig?.let { rig ->
      var animated=rig
      rig.bones.forEachIndexed { index,bone ->
       val n=bone.name.lowercase()
       val left=n.contains("left")||n.endsWith(".l")||n.endsWith("_l")
       val right=n.contains("right")||n.endsWith(".r")||n.endsWith("_r")
       val delta=when {
        left&&n.contains("forearm") -> pose.leftForearmRadians
        right&&n.contains("forearm") -> pose.rightForearmRadians
        left&&n.contains("shin") -> pose.leftShinRadians
        right&&n.contains("shin") -> pose.rightShinRadians
        left&&(n.contains("arm")||n.contains("shoulder")||n.contains("hand")) -> pose.leftArmRadians
        right&&(n.contains("arm")||n.contains("shoulder")||n.contains("hand")) -> pose.rightArmRadians
        left&&(n.contains("leg")||n.contains("thigh")||n.contains("foot")) -> pose.leftLegRadians
        right&&(n.contains("leg")||n.contains("thigh")||n.contains("foot")) -> pose.rightLegRadians
        n.contains("spine")||n.contains("chest") -> pose.spinePitchRadians
        else -> 0f
       }
       if(delta!=0f) {
        val key=o.id+":"+index
        val base=swimBaseBoneRotations.getOrPut(key){bone.rotationDegrees}
        animated=AutoRigging.setBoneRotation(animated,index,Float3(base.x+delta*57.29578f,base.y,base.z))
       }
      }
      o.autoRig=animated
     }
    }
    val limbDrag=limbHydrodynamicDrag(o.autoRig,b.linearVelocity,state.velocity,b.mass,dt)
    o.rigidBody=b.copy(linearVelocity=Float3(
     b.linearVelocity.x+state.velocity.x*0.65f*dt+direction.x*stroke*2.2f*dt+limbDrag.x,
     b.linearVelocity.y+0.8f*dt+direction.y*stroke*2.2f*dt+limbDrag.y,
     b.linearVelocity.z+state.velocity.z*0.65f*dt+direction.z*stroke*2.2f*dt+limbDrag.z))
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
 private fun limbHydrodynamicDrag(rig:AutoRigComponent?,bodyVelocity:Float3,waterVelocity:Float3,mass:Float,dt:Float):Float3 {
  if(rig==null)return Float3()
  var fx=0f;var fy=0f;var fz=0f
  rig.bones.forEachIndexed{index,bone->
   val n=bone.name.lowercase()
   if(listOf("upperarm","forearm","hand","thigh","shin","foot","head","chest").none{n.contains(it)})return@forEachIndexed
   val a=AutoRigging.posedHead(rig,index);val b=AutoRigging.posedTail(rig,index)
   val length=distance(a,b).coerceAtLeast(0.01f)
   val width=when{n.contains("thigh")->0.14f;n.contains("chest")->0.28f;n.contains("head")->0.16f;n.contains("upperarm")->0.09f;n.contains("forearm")->0.075f;n.contains("shin")->0.085f;else->0.06f}
   val area=length*width
   val rx=bodyVelocity.x-waterVelocity.x;val ry=bodyVelocity.y-waterVelocity.y;val rz=bodyVelocity.z-waterVelocity.z
   val speed=sqrt(rx*rx+ry*ry+rz*rz)
   if(speed>0.0001f){
    val force=0.5f*1000f*0.9f*area*speed*speed
    val scale=force/mass*dt/speed
    fx-=rx*scale;fy-=ry*scale;fz-=rz*scale
   }
  }
  return Float3(fx,fy,fz)
 }
 fun swimPose(id:String):SwimLimbPose {
  val strength=swimInputs[id]?.second?:0f;val phase=swimPhases[id]?:0f;val wave=if(strength>0f)sin(phase) else 0f
  return SwimLimbPose(wave*0.9f*strength,-wave*0.9f*strength,-wave*0.65f*strength,wave*0.65f*strength,phase,
   -wave*0.42f*strength,wave*0.42f*strength,wave*0.32f*strength,-wave*0.32f*strength,sin(phase*0.5f)*0.12f*strength)
 }
 fun advanceSwimAnimation(id:String,deltaSeconds:Float,frequencyHz:Float=0.8f):SwimLimbPose {
  require(deltaSeconds.isFinite()&&deltaSeconds>=0f&&frequencyHz.isFinite()&&frequencyHz in 0.1f..4f)
  swimPhases[id]=((swimPhases[id]?:0f)+2f*PI.toFloat()*frequencyHz*deltaSeconds)%(2f*PI.toFloat())
  return swimPose(id)
 }
 /** Mines an ore body, checks host-rock hardness, deforms the actual terrain mesh and consumes ore mass. */
 fun mineDeposit(scene:GameObjectScene,id:String,toolMohs:Float,cutDepthMeters:Float):MarineMiningReport {
  require(toolMohs.isFinite()&&toolMohs in 0f..10f&&cutDepthMeters.isFinite()&&cutDepthMeters in 0.001f..5f)
  val ore=minerals[id]?:error("Unknown mineral deposit: "+id)
  val host=rocks.values.filter{it.rock==ore.hostRock&&distance(it.position,ore.position)<=it.radius+ore.radius}.minByOrNull{distance(it.position,ore.position)}
  require(toolMohs>=(host?.hardnessMohs?:6f)*0.65f){"Tool hardness is insufficient for the host rock."}
  val terrain=scene.all().filter{it.active&&it.type==GameObjectType.TERRAIN&&it.editableMesh!=null}.minByOrNull{distance(it.transform.position,ore.position)}
   ?:error("No editable terrain mesh near the deposit.")
  val mesh=terrain.editableMesh?:error("Terrain has no editable mesh.")
  val center=Float3((ore.position.x-terrain.transform.position.x)/terrain.transform.scale.x,
   (ore.position.y-terrain.transform.position.y)/terrain.transform.scale.y,(ore.position.z-terrain.transform.position.z)/terrain.transform.scale.z)
  val radius=ore.radius/max(terrain.transform.scale.x,terrain.transform.scale.z)
  val vertices=mesh.vertices.map{v->val d=sqrt((v.x-center.x).pow(2)+(v.z-center.z).pow(2))
   if(d>=radius)v else Float3(v.x,v.y-cutDepthMeters*(1f-d/radius).pow(2)/terrain.transform.scale.y,v.z)}
  val changed=vertices.indices.count{vertices[it]!=mesh.vertices[it]}
  require(changed>0){"Deposit does not overlap editable terrain vertices."}
  terrain.editableMesh=mesh.copy(vertices=vertices)
  val volume=PI.toFloat()*ore.radius*ore.radius*cutDepthMeters
  val extracted=min(ore.estimatedMassKg,volume*2700f*ore.gradeFraction)
  minerals[id]=ore.copy(estimatedMassKg=ore.estimatedMassKg-extracted)
  return MarineMiningReport(id,extracted,volume,changed,minerals.getValue(id).estimatedMassKg)
 }
 fun cleanupEnvironment(hazards:PollutionFireDisasterSystem,center:Float3,radius:Float,pollutionRemoval:Float,wasteRemovalKg:Float):CleanupReport{
  require(radius>0f&&pollutionRemoval>=0f&&wasteRemovalKg>=0f)
  var p=0f;var w=0f;var n=0
  hazards.pollutionCells().filter{distance(it.position,center)<=radius+it.radius}.forEach{val v=min(it.concentration,pollutionRemoval);hazards.cleanPollution(it.id,pollutionRemoval);p+=v;n++}
  hazards.wasteDeposits().filter{distance(it.position,center)<=radius+it.radius}.forEach{val v=min(it.massKg,wasteRemovalKg);if(v>0f){hazards.cleanupWaste(it.id,v);w+=v;n++}}
  return CleanupReport(p,w,n)
 }
}
