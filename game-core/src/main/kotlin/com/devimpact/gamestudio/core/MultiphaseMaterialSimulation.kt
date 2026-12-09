package com.devimpact.gamestudio.core

import kotlin.math.*

enum class MaterialPhase { SOLID, LIQUID, GAS }

data class PhaseMaterial(
    val id:String,
    val name:String,
    val solidDensityKgM3:Float,
    val liquidDensityKgM3:Float,
    val gasDensityKgM3:Float,
    val solidHeatCapacityJkgK:Float,
    val liquidHeatCapacityJkgK:Float,
    val gasHeatCapacityJkgK:Float,
    val solidViscosityPaS:Float,
    val liquidViscosityPaS:Float,
    val gasViscosityPaS:Float,
    val thermalConductivityWmK:Float,
    val meltingPointC:Float,
    val boilingPointC:Float,
    val latentHeatFusionJkg:Float,
    val latentHeatVaporizationJkg:Float,
    val molarMassKgMol:Float,
    val initialPhase:MaterialPhase
) {
 init {
  require(id.isNotBlank()&&name.isNotBlank())
  require(listOf(solidDensityKgM3,liquidDensityKgM3,gasDensityKgM3,solidHeatCapacityJkgK,liquidHeatCapacityJkgK,gasHeatCapacityJkgK,
   solidViscosityPaS,liquidViscosityPaS,gasViscosityPaS,thermalConductivityWmK,latentHeatFusionJkg,latentHeatVaporizationJkg,molarMassKgMol).all{it.isFinite()&&it>=0f})
  require(solidDensityKgM3>0f&&liquidDensityKgM3>0f&&gasDensityKgM3>0f&&solidHeatCapacityJkgK>0f&&liquidHeatCapacityJkgK>0f&&gasHeatCapacityJkgK>0f)
  require(liquidViscosityPaS>0f&&gasViscosityPaS>0f&&solidViscosityPaS>0f&&thermalConductivityWmK>0f&&molarMassKgMol>0f)
  require(meltingPointC.isFinite()&&boilingPointC.isFinite()&&boilingPointC>meltingPointC&&latentHeatFusionJkg>0f&&latentHeatVaporizationJkg>0f)
 }
 companion object {
  fun water()=PhaseMaterial("water","Water",917f,1000f,0.598f,2100f,4182f,2010f,1e12f,0.001002f,0.000012f,0.6f,0f,100f,333550f,2257000f,0.018015f,MaterialPhase.LIQUID)
  fun air()=PhaseMaterial("air","Air",1200f,870f,1.204f,1005f,1005f,1005f,1e12f,0.000018f,0.000018f,0.026f,-210f,-194f,51000f,200000f,0.02897f,MaterialPhase.GAS)
  fun iron()=PhaseMaterial("iron","Iron",7874f,6980f,2.5f,449f,820f,700f,1e12f,0.006f,0.00002f,80f,1538f,2862f,247000f,6090000f,0.055845f,MaterialPhase.SOLID)
  fun rock()=PhaseMaterial("rock","Rock",2600f,2400f,1.2f,790f,1000f,1000f,1e12f,0.1f,0.00002f,2.5f,1200f,2500f,300000f,4000000f,0.06f,MaterialPhase.SOLID)
 }
}

data class MultiphaseGridSettings(
 val nx:Int=32,val ny:Int=24,val nz:Int=32,val cellSizeMeters:Float=0.5f,
 val origin:Float3=Float3(-8f,0f,-8f),val gravity:Float3=Float3(0f,-9.81f,0f),
 val maxSubstepSeconds:Float=0.02f,val referenceTemperatureC:Float=20f
) {
 init { require(nx in 4..96&&ny in 4..96&&nz in 4..96&&cellSizeMeters.isFinite()&&cellSizeMeters>0f&&maxSubstepSeconds in 0.001f..0.05f) }
}

data class MultiphaseCellState(
 val materialId:String,val cellX:Int,val cellY:Int,val cellZ:Int,
 val solidMassKg:Float,val liquidMassKg:Float,val gasMassKg:Float,
 val temperatureC:Float,val densityKgM3:Float,val dynamicViscosityPaS:Float,
 val pressurePascals:Float,val velocityMetersPerSecond:Float3
) {
 val totalMassKg:Float get()=solidMassKg+liquidMassKg+gasMassKg
}

data class MultiphaseAdvanceReport(
 val elapsedSeconds:Double,val transferredLiquidKg:Float,val transferredGasKg:Float,
 val meltedKg:Float,val frozenKg:Float,val evaporatedKg:Float,val condensedKg:Float,
 val maximumSpeedMetersPerSecond:Float,val activeCells:Int
)

private class MaterialField(val material:PhaseMaterial,val count:Int) {
 val solid=FloatArray(count);val liquid=FloatArray(count);val gas=FloatArray(count)
 val temperature=FloatArray(count);val energy=FloatArray(count)
 val vx=FloatArray(count);val vy=FloatArray(count);val vz=FloatArray(count)
}

/**
 * Cell-based multiphase material solver. Tracks conserved phase masses, thermal energy,
 * phase-change latent heat, hydrostatic liquid flow, pressure-driven gas flow and viscous damping.
 */
class MultiphaseMaterialSimulation(val settings:MultiphaseGridSettings=MultiphaseGridSettings()) {
 private val nx=settings.nx;private val ny=settings.ny;private val nz=settings.nz
 private val cellCount=nx*ny*nz;private val cellVolume=settings.cellSizeMeters.pow(3)
 private val cellArea=settings.cellSizeMeters.pow(2)
 private val materials=linkedMapOf<String,MaterialField>()
 private val obstacles=BooleanArray(cellCount)
 var elapsedSeconds:Double=0.0;private set
 var lastReport=MultiphaseAdvanceReport(0.0,0f,0f,0f,0f,0f,0f,0f,0);private set

 private fun index(x:Int,y:Int,z:Int)=(z*ny+y)*nx+x
 private fun inside(x:Int,y:Int,z:Int)=x in 0 until nx&&y in 0 until ny&&z in 0 until nz
 private fun field(id:String)=materials[id]?:error("Unknown material: $id")
 fun registerMaterial(material:PhaseMaterial) { require(materials.putIfAbsent(material.id,MaterialField(material,cellCount))==null) }
 fun materialIds()=materials.keys.toList()
 fun setObstacleCell(x:Int,y:Int,z:Int,solid:Boolean=true){require(inside(x,y,z));obstacles[index(x,y,z)]=solid}
 fun clearObstacles(){obstacles.fill(false)}

 fun inject(materialId:String,x:Int,y:Int,z:Int,massKg:Float,temperatureC:Float?=null):MultiphaseCellState {
  require(inside(x,y,z)&&massKg.isFinite()&&massKg>0f)
  val f=field(materialId);val i=index(x,y,z);require(!obstacles[i]){"Cannot inject material into a solid obstacle."}
  val t=temperatureC?:settings.referenceTemperatureC
  require(t.isFinite())
  val cp=when(f.material.initialPhase){MaterialPhase.SOLID->f.material.solidHeatCapacityJkgK;MaterialPhase.LIQUID->f.material.liquidHeatCapacityJkgK;MaterialPhase.GAS->f.material.gasHeatCapacityJkgK}
  when(f.material.initialPhase){MaterialPhase.SOLID->f.solid[i]+=massKg;MaterialPhase.LIQUID->f.liquid[i]+=massKg;MaterialPhase.GAS->f.gas[i]+=massKg}
  f.energy[i]+=massKg*(cp*(t-settings.referenceTemperatureC)+phaseOffset(f.material,f.material.initialPhase))
  updateTemperature(f,i)
  return sample(materialId,x,y,z)
 }

 /** Adds thermal energy in joules; latent heat is consumed by melting and vaporization. */
 fun addHeat(materialId:String,x:Int,y:Int,z:Int,energyJoules:Float) {
  require(inside(x,y,z)&&energyJoules.isFinite())
  val f=field(materialId);val i=index(x,y,z)
  require(!obstacles[i]&&mass(f,i)>0f)
  f.energy[i]+=energyJoules;updateTemperature(f,i)
 }

 fun sample(materialId:String,x:Int,y:Int,z:Int):MultiphaseCellState {
  require(inside(x,y,z));val f=field(materialId);val i=index(x,y,z);val m=f.material
  val sm=f.solid[i];val lm=f.liquid[i];val gm=f.gas[i];val total=sm+lm+gm
  val occupiedVolume=sm/m.solidDensityKgM3+lm/m.liquidDensityKgM3+gm/m.gasDensityKgM3
  val density=if(occupiedVolume>1e-12f)total/occupiedVolume else 0f
  val mobileMass=lm+gm
  val viscosity=if(mobileMass>1e-8f)(lm*m.liquidViscosityPaS+gm*m.gasViscosityPaS)/mobileMass else if(sm>0f)m.solidViscosityPaS else 0f
  val kelvin=(f.temperature[i]+273.15f).coerceAtLeast(1f)
  val pressure=if(gm<=0f)0f else (gm/m.molarMassKgMol*8.3144626f*kelvin/cellVolume)
  return MultiphaseCellState(materialId,x,y,z,sm,lm,gm,f.temperature[i],density,viscosity,pressure,Float3(f.vx[i],f.vy[i],f.vz[i]))
 }

 fun sampleWorld(materialId:String,position:Float3):MultiphaseCellState? {
  val x=floor((position.x-settings.origin.x)/settings.cellSizeMeters).toInt()
  val y=floor((position.y-settings.origin.y)/settings.cellSizeMeters).toInt()
  val z=floor((position.z-settings.origin.z)/settings.cellSizeMeters).toInt()
  return if(inside(x,y,z))sample(materialId,x,y,z) else null
 }

 /** Rasterizes current scene colliders into the material grid as impermeable solid boundaries. */
 fun syncSceneObstacles(scene:GameObjectScene) {
  obstacles.fill(false)
  scene.all().filter{it.active&&it.collider?.let{c->c.enabled&&!c.isTrigger}==true}.forEach{obj->
   val c=obj.collider?:return@forEach;val p=obj.transform.position;val scale=obj.transform.scale
   val hx=when(c.shape){ColliderShape.BOX->0.5f*scale.x;ColliderShape.SPHERE->c.radius*scale.x;ColliderShape.CAPSULE->c.radius*scale.x}
   val hy=when(c.shape){ColliderShape.BOX->0.5f*scale.y;ColliderShape.SPHERE->c.radius*scale.y;ColliderShape.CAPSULE->0.5f*c.height*scale.y}
   val hz=when(c.shape){ColliderShape.BOX->0.5f*scale.z;ColliderShape.SPHERE->c.radius*scale.z;ColliderShape.CAPSULE->c.radius*scale.z}
   if(p.x+hx<settings.origin.x||p.x-hx>settings.origin.x+nx*settings.cellSizeMeters||p.y+hy<settings.origin.y||p.y-hy>settings.origin.y+ny*settings.cellSizeMeters||p.z+hz<settings.origin.z||p.z-hz>settings.origin.z+nz*settings.cellSizeMeters)return@forEach
   val minX=floor((p.x-hx-settings.origin.x)/settings.cellSizeMeters).toInt().coerceIn(0,nx-1)
   val maxX=floor((p.x+hx-settings.origin.x)/settings.cellSizeMeters).toInt().coerceIn(0,nx-1)
   val minY=floor((p.y-hy-settings.origin.y)/settings.cellSizeMeters).toInt().coerceIn(0,ny-1)
   val maxY=floor((p.y+hy-settings.origin.y)/settings.cellSizeMeters).toInt().coerceIn(0,ny-1)
   val minZ=floor((p.z-hz-settings.origin.z)/settings.cellSizeMeters).toInt().coerceIn(0,nz-1)
   val maxZ=floor((p.z+hz-settings.origin.z)/settings.cellSizeMeters).toInt().coerceIn(0,nz-1)
   for(z in minZ..maxZ)for(y in minY..maxY)for(x in minX..maxX){
    val wx=settings.origin.x+(x+0.5f)*settings.cellSizeMeters
    val wy=settings.origin.y+(y+0.5f)*settings.cellSizeMeters
    val wz=settings.origin.z+(z+0.5f)*settings.cellSizeMeters
    val hit=when(c.shape){
     ColliderShape.BOX->true
     ColliderShape.SPHERE->((wx-p.x)/hx).pow(2)+((wy-p.y)/hy).pow(2)+((wz-p.z)/hz).pow(2)<=1f
     ColliderShape.CAPSULE->{val cy=(wy-p.y).coerceIn(-max(0f,hy-c.radius*scale.y),max(0f,hy-c.radius*scale.y));((wx-p.x)/hx).pow(2)+((wy-p.y-cy)/max(hy,0.001f)).pow(2)+((wz-p.z)/hz).pow(2)<=1f}
    }
    if(hit)obstacles[index(x,y,z)]=true
   }
  }
 }

 fun advance(deltaSeconds:Float):MultiphaseAdvanceReport {
  require(deltaSeconds.isFinite()&&deltaSeconds in 0f..0.25f)
  if(deltaSeconds<=0f)return lastReport
  val steps=ceil(deltaSeconds/settings.maxSubstepSeconds).toInt().coerceAtLeast(1)
  val dt=deltaSeconds/steps
  var liquidMoved=0f;var gasMoved=0f;var melted=0f;var frozen=0f;var evaporated=0f;var condensed=0f
  repeat(steps){
   materials.values.forEach{f->
    diffuseHeat(f,dt)
    for(i in 0 until cellCount)if(!obstacles[i]&&mass(f,i)>0f){
     val change=phaseChange(f,i)
     melted+=change[0];frozen+=change[1];evaporated+=change[2];condensed+=change[3]
    }
    val flow=transport(f,dt);liquidMoved+=flow.first;gasMoved+=flow.second
   }
   elapsedSeconds+=dt
  }
  var maxSpeed=0f;var active=0
  materials.values.forEach{f->for(i in 0 until cellCount){if(mass(f,i)>1e-8f){active++;maxSpeed=max(maxSpeed,sqrt(f.vx[i]*f.vx[i]+f.vy[i]*f.vy[i]+f.vz[i]*f.vz[i]))}}}
  lastReport=MultiphaseAdvanceReport(elapsedSeconds,liquidMoved,gasMoved,melted,frozen,evaporated,condensed,maxSpeed,active)
  return lastReport
 }

 private fun mass(f:MaterialField,i:Int)=f.solid[i]+f.liquid[i]+f.gas[i]
 private fun heatCapacity(f:MaterialField,i:Int):Float {
  val m=f.material;val total=mass(f,i).coerceAtLeast(1e-8f)
  return (f.solid[i]*m.solidHeatCapacityJkgK+f.liquid[i]*m.liquidHeatCapacityJkgK+f.gas[i]*m.gasHeatCapacityJkgK)/total
 }
 private fun phaseOffset(m:PhaseMaterial,phase:MaterialPhase):Float=when(phase){
  MaterialPhase.SOLID->0f
  MaterialPhase.LIQUID->m.latentHeatFusionJkg
  MaterialPhase.GAS->m.latentHeatFusionJkg+m.latentHeatVaporizationJkg
 }
 private fun latentOffset(f:MaterialField,i:Int):Float=
  f.liquid[i]*f.material.latentHeatFusionJkg+f.gas[i]*(f.material.latentHeatFusionJkg+f.material.latentHeatVaporizationJkg)
 private fun updateTemperature(f:MaterialField,i:Int) {
  val total=mass(f,i);if(total>1e-8f)f.temperature[i]=settings.referenceTemperatureC+(f.energy[i]-latentOffset(f,i))/(total*heatCapacity(f,i))
 }
 private fun diffuseHeat(f:MaterialField,dt:Float) {
  val delta=FloatArray(cellCount);val conductivity=f.material.thermalConductivityWmK
  for(z in 0 until nz)for(y in 0 until ny)for(x in 0 until nx){
   val i=index(x,y,z);if(obstacles[i]||mass(f,i)<=0f)continue
   val neighbors=arrayOf(intArrayOf(x+1,y,z),intArrayOf(x,y+1,z),intArrayOf(x,y,z+1))
   for(p in neighbors){val xx=p[0];val yy=p[1];val zz=p[2];if(!inside(xx,yy,zz))continue
    val j=index(xx,yy,zz);if(obstacles[j]||mass(f,j)<=0f)continue
    val transfer=conductivity*cellArea/settings.cellSizeMeters*(f.temperature[i]-f.temperature[j])*dt*0.25f
    delta[i]-=transfer;delta[j]+=transfer
   }
  }
  for(i in 0 until cellCount){f.energy[i]+=delta[i];updateTemperature(f,i)}
 }

 private fun phaseChange(f:MaterialField,i:Int):FloatArray {
  val m=f.material;var melted=0f;var frozen=0f;var vapor=0f;var condensed=0f
  updateTemperature(f,i)
  var t=f.temperature[i];var total=mass(f,i);if(total<=1e-8f)return floatArrayOf(0f,0f,0f,0f)
  if(t>=m.meltingPointC&&f.solid[i]>0f){
   val excess=(f.energy[i]-latentOffset(f,i)-total*heatCapacity(f,i)*(m.meltingPointC-settings.referenceTemperatureC)).coerceAtLeast(0f)
   val meltEnergy=m.latentHeatFusionJkg+(m.liquidHeatCapacityJkgK-m.solidHeatCapacityJkgK)*(m.meltingPointC-settings.referenceTemperatureC)
   melted=min(f.solid[i],excess/meltEnergy.coerceAtLeast(1f))
   f.solid[i]-=melted;f.liquid[i]+=melted
  } else if(t<m.meltingPointC&&f.liquid[i]>0f){
   val deficit=(latentOffset(f,i)+total*heatCapacity(f,i)*(m.meltingPointC-settings.referenceTemperatureC)-f.energy[i]).coerceAtLeast(0f)
   val freezeEnergy=m.latentHeatFusionJkg+(m.liquidHeatCapacityJkgK-m.solidHeatCapacityJkgK)*(m.meltingPointC-settings.referenceTemperatureC)
   frozen=min(f.liquid[i],deficit/freezeEnergy.coerceAtLeast(1f))
   f.liquid[i]-=frozen;f.solid[i]+=frozen
  }
  updateTemperature(f,i);t=f.temperature[i];total=mass(f,i)
  if(t>=m.boilingPointC&&f.liquid[i]>0f){
   val excess=(f.energy[i]-latentOffset(f,i)-total*heatCapacity(f,i)*(m.boilingPointC-settings.referenceTemperatureC)).coerceAtLeast(0f)
   val vaporEnergy=m.latentHeatVaporizationJkg+(m.gasHeatCapacityJkgK-m.liquidHeatCapacityJkgK)*(m.boilingPointC-settings.referenceTemperatureC)
   vapor=min(f.liquid[i],excess/vaporEnergy.coerceAtLeast(1f))
   f.liquid[i]-=vapor;f.gas[i]+=vapor
  } else if(t<m.boilingPointC&&f.gas[i]>0f){
   val deficit=(latentOffset(f,i)+total*heatCapacity(f,i)*(m.boilingPointC-settings.referenceTemperatureC)-f.energy[i]).coerceAtLeast(0f)
   val condensationEnergy=m.latentHeatVaporizationJkg+(m.gasHeatCapacityJkgK-m.liquidHeatCapacityJkgK)*(m.boilingPointC-settings.referenceTemperatureC)
   condensed=min(f.gas[i],deficit/condensationEnergy.coerceAtLeast(1f))
   f.gas[i]-=condensed;f.liquid[i]+=condensed
  }
  updateTemperature(f,i)
  return floatArrayOf(melted,frozen,vapor,condensed)
 }

 private data class Flux(val from:Int,val to:Int,val amount:Float,val axis:Int,val gas:Boolean)
 private fun transport(f:MaterialField,dt:Float):Pair<Float,Float> {
  val m=f.material;val fluxes=mutableListOf<Flux>()
  val gasPressure=FloatArray(cellCount)
  for(i in 0 until cellCount)if(f.gas[i]>0f)gasPressure[i]=f.gas[i]/m.molarMassKgMol*8.3144626f*(f.temperature[i]+273.15f).coerceAtLeast(1f)/cellVolume
  for(z in 0 until nz)for(y in 0 until ny)for(x in 0 until nx){
   val i=index(x,y,z);if(obstacles[i])continue
   val ns=arrayOf(intArrayOf(x+1,y,z,0),intArrayOf(x,y+1,z,1),intArrayOf(x,y,z+1,2))
   for(p in ns){val xx=p[0];val yy=p[1];val zz=p[2];if(!inside(xx,yy,zz))continue
    val j=index(xx,yy,zz);if(obstacles[j])continue
    val liquidHeadA=settings.origin.y+(y+0.5f)*settings.cellSizeMeters+f.liquid[i]/(m.liquidDensityKgM3*cellArea)
    val liquidHeadB=settings.origin.y+(yy+0.5f)*settings.cellSizeMeters+f.liquid[j]/(m.liquidDensityKgM3*cellArea)
    val headDelta=liquidHeadA-liquidHeadB
    if(abs(headDelta)>1e-6f){
     val from=if(headDelta>0f)i else j;val to=if(headDelta>0f)j else i
     val donor=f.liquid[from]
     val viscosityFactor=1f+20f*m.liquidViscosityPaS
     val amount=min(donor*0.24f,m.liquidDensityKgM3*cellArea*sqrt(2f*9.81f*abs(headDelta))*dt*0.12f/viscosityFactor)
     if(amount>1e-9f)fluxes+=Flux(from,to,amount,p[3],false)
    }
    val pressureDelta=gasPressure[i]-gasPressure[j]
    if(abs(pressureDelta)>0.01f){
     val from=if(pressureDelta>0f)i else j;val to=if(pressureDelta>0f)j else i
     val donor=f.gas[from];val fraction=(abs(pressureDelta)/max(gasPressure[from],1f)*dt*0.08f/(1f+500f*m.gasViscosityPaS)).coerceIn(0f,0.15f)
     val amount=donor*fraction
     if(amount>1e-10f)fluxes+=Flux(from,to,amount,p[3],true)
    }
   }
  }
  val liquidOut=FloatArray(cellCount);val gasOut=FloatArray(cellCount)
  fluxes.forEach{if(it.gas)gasOut[it.from]+=it.amount else liquidOut[it.from]+=it.amount}
  val liquidScale=FloatArray(cellCount){i->if(liquidOut[i]>f.liquid[i]&&liquidOut[i]>0f)f.liquid[i]/liquidOut[i] else 1f}
  val gasScale=FloatArray(cellCount){i->if(gasOut[i]>f.gas[i]&&gasOut[i]>0f)f.gas[i]/gasOut[i] else 1f}
  val dl=FloatArray(cellCount);val dg=FloatArray(cellCount);val de=FloatArray(cellCount);val momentumX=FloatArray(cellCount);val momentumY=FloatArray(cellCount);val momentumZ=FloatArray(cellCount)
  var movedL=0f;var movedG=0f
  fluxes.forEach{q->
   val amount=q.amount*(if(q.gas)gasScale[q.from] else liquidScale[q.from])
   val donorMass=mass(f,q.from).coerceAtLeast(1e-8f);val carriedEnergy=f.energy[q.from]*(amount/donorMass);de[q.from]-=carriedEnergy;de[q.to]+=carriedEnergy
   if(q.gas){dg[q.from]-=amount;dg[q.to]+=amount;movedG+=amount}
   else{
    dl[q.from]-=amount;dl[q.to]+=amount;movedL+=amount
    val speed=sqrt(2f*9.81f*abs((if(q.axis==1)settings.cellSizeMeters else 0.25f*settings.cellSizeMeters)))
    val sign=if(q.from<q.to)1f else -1f
    val component=amount*speed*sign
    when(q.axis){0->{momentumX[q.from]-=component;momentumX[q.to]+=component};1->{momentumY[q.from]-=component;momentumY[q.to]+=component};else->{momentumZ[q.from]+=component;momentumZ[q.to]-=component}}
   }
  }
  for(i in 0 until cellCount){
   f.liquid[i]=(f.liquid[i]+dl[i]).coerceAtLeast(0f);f.gas[i]=(f.gas[i]+dg[i]).coerceAtLeast(0f);f.energy[i]+=de[i];updateTemperature(f,i)
   val total=mass(f,i)
   if(total>1e-8f){
    val damp=exp(-m.liquidViscosityPaS*dt*4f)
    f.vx[i]=(f.vx[i]+momentumX[i]/total)*damp
    f.vy[i]=(f.vy[i]+momentumY[i]/total+settings.gravity.y*dt*(f.liquid[i]/total))*damp
    f.vz[i]=(f.vz[i]+momentumZ[i]/total)*damp
   }else{f.vx[i]=0f;f.vy[i]=0f;f.vz[i]=0f}
  }
  return movedL to movedG
 }

 /** Buoyancy and viscous drag from the local liquid field affect actual scene rigid bodies. */
 fun applyForcesToScene(scene:GameObjectScene,dt:Float) {
  if(materials.isEmpty())return
  scene.all().filter{it.active&&it.rigidBody?.let{b->!b.isKinematic}==true}.forEach{obj->
   val body=obj.rigidBody?:return@forEach
   val states=materials.keys.mapNotNull{id->sampleWorld(id,obj.transform.position)}
   val liquid=states.maxByOrNull{it.liquidMassKg}?:return@forEach
   if(liquid.liquidMassKg<=0f)return@forEach
   val c=obj.collider
   val volume=if(c==null)body.mass/1000f else when(c.shape){
    ColliderShape.SPHERE->4f/3f*PI.toFloat()*c.radius.pow(3)*obj.transform.scale.x*obj.transform.scale.y*obj.transform.scale.z
    ColliderShape.CAPSULE->PI.toFloat()*c.radius.pow(2)*c.height*obj.transform.scale.x*obj.transform.scale.y*obj.transform.scale.z
    ColliderShape.BOX->obj.transform.scale.x*obj.transform.scale.y*obj.transform.scale.z
   }
   val fluidDensity=field(liquid.materialId).material.liquidDensityKgM3
   val buoyantAcceleration=fluidDensity*volume*abs(settings.gravity.y)/body.mass
   val relative=Float3(liquid.velocityMetersPerSecond.x-body.linearVelocity.x,liquid.velocityMetersPerSecond.y-body.linearVelocity.y,liquid.velocityMetersPerSecond.z-body.linearVelocity.z)
   val drag= (liquid.dynamicViscosityPaS*volume*6f*PI.toFloat()/max(body.mass,0.001f)).coerceIn(0f,12f)
   obj.rigidBody=body.copy(linearVelocity=Float3(
    body.linearVelocity.x+relative.x*drag*dt,
    body.linearVelocity.y+buoyantAcceleration*dt+relative.y*drag*dt,
    body.linearVelocity.z+relative.z*drag*dt))
  }
 }

 fun totalMass(materialId:String):Float {val f=field(materialId);return (f.solid.sum()+f.liquid.sum()+f.gas.sum())}
 fun totalMassByPhase(materialId:String):Triple<Float,Float,Float>{val f=field(materialId);return Triple(f.solid.sum(),f.liquid.sum(),f.gas.sum())}
}
