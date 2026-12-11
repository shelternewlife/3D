package com.devimpact.gamestudio.core

import kotlin.math.*

/**
 * Volumetric geology, plate-boundary deformation, sediment transport and a coarse
 * finite-volume fire-field solver. These are CPU simulation systems, not visual-only props.
 */
data class VoxelVolumeSettings(val nx:Int=64,val ny:Int=48,val nz:Int=64,val paddingMeters:Float=2f){
 init{require(nx in 8..160&&ny in 8..128&&nz in 8..160&&paddingMeters>=0f)}
}
data class VoxelCaveReport(val terrainId:String,val removedVoxels:Int,val exposedFaces:Int,val voxelSizeMeters:Float)
data class VoxelVolumeSnapshot(val terrainId:String,val nx:Int,val ny:Int,val nz:Int,val solidVoxels:Int,val voxelSizeMeters:Float)

class VoxelGeologyRuntime{
 private data class Volume(val terrainId:String,val origin:Float3,val cell:Float3,val nx:Int,val ny:Int,val nz:Int,val solid:BooleanArray)
 private val volumes=linkedMapOf<String,Volume>()

 fun voxelizeTerrain(scene:GameObjectScene,terrainId:String,settings:VoxelVolumeSettings=VoxelVolumeSettings()):VoxelVolumeSnapshot{
  val terrain=scene.find(terrainId)?:error("Terrain not found.")
  val mesh=terrain.editableMesh?:error("Terrain must have editable mesh geometry.")
  require(mesh.vertices.isNotEmpty())
  val minX=mesh.vertices.minOf{it.x};val maxX=mesh.vertices.maxOf{it.x}
  val minZ=mesh.vertices.minOf{it.z};val maxZ=mesh.vertices.maxOf{it.z}
  val minY=mesh.vertices.minOf{it.y}-settings.paddingMeters
  val maxY=mesh.vertices.maxOf{it.y}+settings.paddingMeters
  val cell=Float3((maxX-minX)/settings.nx,(maxY-minY)/settings.ny,(maxZ-minZ)/settings.nz)
  require(cell.x>0f&&cell.y>0f&&cell.z>0f)
  val solid=BooleanArray(settings.nx*settings.ny*settings.nz)
  fun index(x:Int,y:Int,z:Int)=(z*settings.ny+y)*settings.nx+x
  for(z in 0 until settings.nz)for(x in 0 until settings.nx){
   val wx=minX+(x+0.5f)*cell.x;val wz=minZ+(z+0.5f)*cell.z
   val surface=mesh.vertices.minByOrNull{(it.x-wx).pow(2)+(it.z-wz).pow(2)}?.y?:minY
   for(y in 0 until settings.ny){val wy=minY+(y+0.5f)*cell.y;solid[index(x,y,z)]=wy<=surface}
  }
  val volume=Volume(terrainId,Float3(minX,minY,minZ),cell,settings.nx,settings.ny,settings.nz,solid)
  volumes[terrainId]=volume
  return snapshot(volume)
 }

 /** Carves a true empty voxel tunnel and chambers through the stored rock volume. */
 fun excavateCave(scene:GameObjectScene,terrainId:String,path:List<Float3>,radiusMeters:Float,chambers:List<CaveChamber> = emptyList()):VoxelCaveReport{
  require(path.size>=2&&radiusMeters>0f)
  val v=volumes[terrainId]?:error("Voxelize terrain before excavating.")
  fun idx(x:Int,y:Int,z:Int)=(z*v.ny+y)*v.nx+x
  fun carve(center:Float3,radius:Float):Int{
   val rx=ceil(radius/v.cell.x).toInt();val ry=ceil(radius/v.cell.y).toInt();val rz=ceil(radius/v.cell.z).toInt()
   val cx=((center.x-v.origin.x)/v.cell.x).toInt();val cy=((center.y-v.origin.y)/v.cell.y).toInt();val cz=((center.z-v.origin.z)/v.cell.z).toInt()
   var removed=0
   for(z in (cz-rz).coerceAtLeast(0)..(cz+rz).coerceAtMost(v.nz-1))
    for(y in (cy-ry).coerceAtLeast(0)..(cy+ry).coerceAtMost(v.ny-1))
     for(x in (cx-rx).coerceAtLeast(0)..(cx+rx).coerceAtMost(v.nx-1)){
      val px=v.origin.x+(x+0.5f)*v.cell.x;val py=v.origin.y+(y+0.5f)*v.cell.y;val pz=v.origin.z+(z+0.5f)*v.cell.z
      if((px-center.x).pow(2)+(py-center.y).pow(2)+(pz-center.z).pow(2)<=radius*radius&&v.solid[idx(x,y,z)]){v.solid[idx(x,y,z)]=false;removed++}
     }
   return removed
  }
  var removed=0
  path.zipWithNext().forEach{(a,b)->
   val length=sqrt((b.x-a.x).pow(2)+(b.y-a.y).pow(2)+(b.z-a.z).pow(2))
   val steps=ceil(length/(min(v.cell.x,min(v.cell.y,v.cell.z))*0.45f)).toInt().coerceAtLeast(1)
   for(i in 0..steps){val t=i.toFloat()/steps;removed+=carve(Float3(a.x+(b.x-a.x)*t,a.y+(b.y-a.y)*t,a.z+(b.z-a.z)*t),radiusMeters)}
  }
  chambers.forEach{removed+=carve(it.center,it.radius)}
  val faces=remesh(scene,v)
  return VoxelCaveReport(terrainId,removed,faces,v.cell.x.coerceAtMost(v.cell.y).coerceAtMost(v.cell.z))
 }

 fun snapshot(terrainId:String):VoxelVolumeSnapshot=snapshot(volumes[terrainId]?:error("Voxel volume not found."))
 private fun snapshot(v:Volume)=VoxelVolumeSnapshot(v.terrainId,v.nx,v.ny,v.nz,v.solid.count{it},min(v.cell.x,min(v.cell.y,v.cell.z)))

 /** Extracts only exposed voxel faces; cavity walls are real mesh surfaces, not tube overlays. */
 private fun remesh(scene:GameObjectScene,v:Volume):Int{
  val vertices=mutableListOf<Float3>();val indices=mutableListOf<Int>();val cache=hashMapOf<String,Int>()
  fun idx(x:Int,y:Int,z:Int)=(z*v.ny+y)*v.nx+x
  fun point(x:Int,y:Int,z:Int)=Float3(v.origin.x+x*v.cell.x,v.origin.y+y*v.cell.y,v.origin.z+z*v.cell.z)
  fun vertex(p:Float3):Int{val key="${p.x},${p.y},${p.z}";return cache.getOrPut(key){vertices.add(p);vertices.lastIndex}}
  val faces=listOf(
   Triple(intArrayOf(-1,0,0),intArrayOf(0,0,0),intArrayOf(0,1,0)),
   Triple(intArrayOf(1,0,0),intArrayOf(1,0,0),intArrayOf(1,1,0)),
   Triple(intArrayOf(0,-1,0),intArrayOf(0,0,0),intArrayOf(1,0,0)),
   Triple(intArrayOf(0,1,0),intArrayOf(0,1,0),intArrayOf(1,1,0)),
   Triple(intArrayOf(0,0,-1),intArrayOf(0,0,0),intArrayOf(1,0,0)),
   Triple(intArrayOf(0,0,1),intArrayOf(0,0,1),intArrayOf(1,0,1))
  )
  var count=0
  for(z in 0 until v.nz)for(y in 0 until v.ny)for(x in 0 until v.nx){
   if(!v.solid[idx(x,y,z)])continue
   val corners=arrayOf(point(x,y,z),point(x+1,y,z),point(x+1,y+1,z),point(x,y+1,z),point(x,y,z+1),point(x+1,y,z+1),point(x+1,y+1,z+1),point(x,y+1,z+1))
   val quads=arrayOf(intArrayOf(0,3,7,4),intArrayOf(1,5,6,2),intArrayOf(0,4,5,1),intArrayOf(3,2,6,7),intArrayOf(0,1,2,3),intArrayOf(4,7,6,5))
   val dirs=arrayOf(intArrayOf(-1,0,0),intArrayOf(1,0,0),intArrayOf(0,-1,0),intArrayOf(0,1,0),intArrayOf(0,0,-1),intArrayOf(0,0,1))
   for(f in 0..5){val d=dirs[f];val nx=x+d[0];val ny=y+d[1];val nz=z+d[2]
    val exposed=nx !in 0 until v.nx||ny !in 0 until v.ny||nz !in 0 until v.nz||!v.solid[idx(nx,ny,nz)]
    if(exposed){val q=quads[f].map{vertex(corners[it])};indices.addAll(listOf(q[0],q[1],q[2],q[0],q[2],q[3]));count++}
   }
  }
  val terrain=scene.find(v.terrainId)?:error("Terrain removed during voxel remesh.")
  terrain.editableMesh=EditableMesh(vertices,indices)
  terrain.collider=null
  return count
 }
}

enum class PlateBoundaryKind{CONVERGENT,DIVERGENT,TRANSFORM}
data class TectonicPlate(val id:String,val polygon:List<Float3>,val velocityMetersPerYear:Float3){
 init{require(id.isNotBlank()&&polygon.size>=3)}
}
data class TectonicAdvanceReport(val terrainId:String,val elapsedYears:Float,val upliftedVertices:Int,val subsidedVertices:Int,val maximumVerticalDisplacementMeters:Float,val boundaryEvents:Int)

/** Kinematic plate model with polygon ownership, relative boundary velocity and uplift/subsidence. */
class PlateTectonicsRuntime{
 private val plates=linkedMapOf<String,TectonicPlate>()
 fun setPlates(values:List<TectonicPlate>){require(values.map{it.id}.toSet().size==values.size);plates.clear();values.forEach{plates[it.id]=it}}
 fun plates()=plates.values.toList()
 fun advance(scene:GameObjectScene,terrainId:String,years:Float,boundaryWidthMeters:Float=12000f):TectonicAdvanceReport{
  require(years.isFinite()&&years in 0f..1000000f&&boundaryWidthMeters>0f&&plates.size>=2)
  val terrain=scene.find(terrainId)?:error("Terrain not found.");val mesh=terrain.editableMesh?:error("Terrain has no editable mesh.")
  fun inside(p:Float3,poly:List<Float3>):Boolean{var c=false;var j=poly.lastIndex;for(i in poly.indices){val a=poly[i];val b=poly[j];if((a.z>p.z)!=(b.z>p.z)&&p.x<(b.x-a.x)*(p.z-a.z)/(b.z-a.z+1e-9f)+a.x)c=!c;j=i};return c}
  val owners=mesh.vertices.map{p->plates.values.firstOrNull{inside(p,it.polygon)}}
  var up=0;var down=0;var maxDelta=0f;var events=0
  val moved=mesh.vertices.mapIndexed{index,p->
   val plate=owners[index]?:return@mapIndexed p
   val nearby=plates.values.filter{it.id!=plate.id}.mapNotNull{other->
    val edge=other.polygon.minOfOrNull{q->sqrt((q.x-p.x).pow(2)+(q.z-p.z).pow(2))}?:return@mapNotNull null
    if(edge<=boundaryWidthMeters)other to edge else null
   }.minByOrNull{it.second}
   val dx=plate.velocityMetersPerYear.x*years;val dz=plate.velocityMetersPerYear.z*years
   var dy=plate.velocityMetersPerYear.y*years
   if(nearby!=null){val other=nearby.first;val relative=Float3(other.velocityMetersPerYear.x-plate.velocityMetersPerYear.x,0f,other.velocityMetersPerYear.z-plate.velocityMetersPerYear.z)
    val edgeDistance=nearby.second;val influence=(1f-edgeDistance/boundaryWidthMeters).coerceIn(0f,1f)
    val nx=plate.polygon.minByOrNull{sqrt((it.x-p.x).pow(2)+(it.z-p.z).pow(2))}?.let{p.x-it.x}?:0f
    val nz=plate.polygon.minByOrNull{sqrt((it.x-p.x).pow(2)+(it.z-p.z).pow(2))}?.let{p.z-it.z}?:0f
    val normal= sqrt(nx*nx+nz*nz).coerceAtLeast(1f)
    val convergence=-(relative.x*nx+relative.z*nz)/normal
    val boundary=when{convergence>0.0001f->PlateBoundaryKind.CONVERGENT;convergence< -0.0001f->PlateBoundaryKind.DIVERGENT;else->PlateBoundaryKind.TRANSFORM}
    dy+=when(boundary){PlateBoundaryKind.CONVERGENT->abs(convergence)*years*0.18f*influence;PlateBoundaryKind.DIVERGENT->-abs(convergence)*years*0.035f*influence;PlateBoundaryKind.TRANSFORM->0f}
    if(index%max(1,mesh.vertices.size/32)==0)events++
   }
   if(dy>0f)up++ else if(dy<0f)down++
   maxDelta=max(maxDelta,abs(dy))
   Float3(p.x+dx,p.y+dy,p.z+dz)
  }
  terrain.editableMesh=mesh.copy(vertices=moved)
  return TectonicAdvanceReport(terrainId,years,up,down,maxDelta,events)
 }
}

data class SedimentTransportSettings(val rainfallMetersPerSecond:Float=0.00001f,val runoffCoefficient:Float=0.7f,val transportCapacity:Float=0.035f,val settlingRate:Float=0.18f,val iterations:Int=8){
 init{require(rainfallMetersPerSecond>=0f&&runoffCoefficient in 0f..1f&&transportCapacity>0f&&settlingRate in 0f..1f&&iterations in 1..128)}
}
data class SedimentTransportReport(val terrainId:String,val erodedMassKg:Float,val depositedMassKg:Float,val transportedMassKg:Float,val wetVertices:Int,val iterations:Int)

/** Conservative edge-based shallow runoff and sediment-capacity transport over terrain topology. */
class HydraulicSedimentTransportRuntime{
 fun advance(scene:GameObjectScene,terrainId:String,dt:Float,settings:SedimentTransportSettings=SedimentTransportSettings()):SedimentTransportReport{
  require(dt.isFinite()&&dt in 0f..10f)
  val terrain=scene.find(terrainId)?:error("Terrain not found.");val mesh=terrain.editableMesh?:error("Terrain has no editable mesh.")
  val n=mesh.vertices.size;val neighbors=Array(n){linkedSetOf<Int>()}
  mesh.indices.chunked(3).forEach{t->if(t.size==3){for(k in 0..2){neighbors[t[k]]+=t[(k+1)%3];neighbors[t[k]]+=t[(k+2)%3]}}}
  val water=FloatArray(n);val sediment=FloatArray(n);val heights=mesh.vertices.map{it.y}.toFloatArray()
  val area=((mesh.vertices.maxOf{it.x}-mesh.vertices.minOf{it.x})*(mesh.vertices.maxOf{it.z}-mesh.vertices.minOf{it.z})/n.coerceAtLeast(1)).coerceAtLeast(0.001f)
  var eroded=0f;var deposited=0f;var transported=0f;var wet=0
  repeat(settings.iterations){
   for(i in 0 until n){water[i]+=settings.rainfallMetersPerSecond*dt*settings.runoffCoefficient; if(water[i]>1e-5f)wet++}
   val waterOut=FloatArray(n);val sedimentOut=FloatArray(n)
   for(i in 0 until n){val ns=neighbors[i];if(ns.isEmpty()||water[i]<=0f)continue
    val lower=ns.filter{heights[it]<heights[i]};if(lower.isEmpty())continue
    val drops=lower.map{(heights[i]-heights[it]).coerceAtLeast(0f)};val sum=drops.sum().coerceAtLeast(1e-8f)
    val discharge=water[i]*settings.runoffCoefficient
    val slope=drops.average().toFloat()
    val capacity=discharge*slope*settings.transportCapacity
    if(sediment[i]<capacity){val entrain=min(capacity-sediment[i],slope*0.0015f*dt);heights[i]-=entrain;sediment[i]+=entrain;eroded+=entrain*area*1600f}
    val movedWater=min(water[i],discharge*0.5f);waterOut[i]+=movedWater
    val movedSed=min(sediment[i],capacity*0.45f);sedimentOut[i]+=movedSed
    lower.forEachIndexed{k,j->val share=drops[k]/sum;water[j]+=movedWater*share;sediment[j]+=movedSed*share}
    water[i]-=movedWater;sediment[i]-=movedSed;transported+=movedSed*area*1600f
   }
   for(i in 0 until n){val excess=(sediment[i]-water[i]*settings.transportCapacity).coerceAtLeast(0f);val settle= min(sediment[i],excess*settings.settlingRate+sediment[i]*0.015f);if(settle>0f){heights[i]+=settle;sediment[i]-=settle;deposited+=settle*area*1600f};water[i]*=0.985f}
  }
  terrain.editableMesh=mesh.copy(vertices=mesh.vertices.mapIndexed{i,p->p.copy(y=heights[i])})
  return SedimentTransportReport(terrainId,eroded,deposited,transported,wet,settings.iterations)
 }
}

data class CombustionFieldSettings(val nx:Int=13,val ny:Int=18,val nz:Int=13,val cellMeters:Float=0.5f,val thermalDiffusivity:Float=0.018f,val smokeDiffusivity:Float=0.025f,val buoyantVelocity:Float=0.7f,val ambientOxygen:Float=0.209f){
 init{require(nx in 5..32&&ny in 5..40&&nz in 5..32&&cellMeters>0f&&thermalDiffusivity>=0f&&smokeDiffusivity>=0f&&buoyantVelocity>=0f&&ambientOxygen in 0f..1f)}
}
data class CombustionFieldReport(val fireId:String,val peakTemperatureC:Float,val minimumOxygenFraction:Float,val smokeMassKg:Float,val activeCells:Int)
private data class FireField(val origin:Float3,val nx:Int,val ny:Int,val nz:Int,val cell:Float,val temperature:FloatArray,val oxygen:FloatArray,val smoke:FloatArray)

/** Coarse 3-D finite-volume transport of heat, oxygen and smoke with buoyant vertical advection. */
class CombustionFieldSolver(private val settings:CombustionFieldSettings=CombustionFieldSettings()){
 private val fields=linkedMapOf<String,FireField>()
 fun advance(scene:GameObjectScene,system:ThermalCombustionSystem,dt:Float):List<CombustionFieldReport>{
  require(dt.isFinite()&&dt in 0f..0.1f)
  val reports=mutableListOf<CombustionFieldReport>()
  for(fire in system.fireStates()){
   val obj=scene.find(fire.objectId)?:continue
   val f=fields.getOrPut(fire.id){val n=settings.nx*settings.ny*settings.nz;FireField(obj.transform.position.copy(y=obj.transform.position.y-2f),settings.nx,settings.ny,settings.nz,settings.cellMeters,FloatArray(n){20f},FloatArray(n){settings.ambientOxygen},FloatArray(n))}
   val n=f.nx*f.ny*f.nz
   fun id(x:Int,y:Int,z:Int)=(z*f.ny+y)*f.nx+x
   val nextT=f.temperature.copyOf();val nextO=f.oxygen.copyOf();val nextS=f.smoke.copyOf()
   val sourceX=(f.nx/2);val sourceY=2;val sourceZ=f.nz/2
   val burnRate=(fire.intensity*0.0018f).coerceAtMost(0.02f)
   for(z in 1 until f.nz-1)for(y in 1 until f.ny-1)for(x in 1 until f.nx-1){
    val i=id(x,y,z);val lapT=(f.temperature[id(x-1,y,z)]+f.temperature[id(x+1,y,z)]+f.temperature[id(x,y-1,z)]+f.temperature[id(x,y+1,z)]+f.temperature[id(x,y,z-1)]+f.temperature[id(x,y,z+1)]-6f*f.temperature[i])/(f.cell*f.cell)
    val lapS=(f.smoke[id(x-1,y,z)]+f.smoke[id(x+1,y,z)]+f.smoke[id(x,y-1,z)]+f.smoke[id(x,y+1,z)]+f.smoke[id(x,y,z-1)]+f.smoke[id(x,y,z+1)]-6f*f.smoke[i])/(f.cell*f.cell)
    val below=id(x,y-1,z);val advT=(f.temperature[below]-f.temperature[i])*settings.buoyantVelocity/f.cell
    val advS=(f.smoke[below]-f.smoke[i])*settings.buoyantVelocity/f.cell
    val sourceDistance=abs(x-sourceX)+abs(y-sourceY)+abs(z-sourceZ)
    val heatSource=if(sourceDistance<=1)fire.intensity*240f else 0f
    val oxygenUse=if(sourceDistance<=1)burnRate*0.8f else 0f
    nextT[i]=(f.temperature[i]+dt*(settings.thermalDiffusivity*lapT+advT+heatSource)).coerceIn(20f,1600f)
    nextO[i]=(f.oxygen[i]-dt*oxygenUse+dt*0.025f*(settings.ambientOxygen-f.oxygen[i])).coerceIn(0f,settings.ambientOxygen)
    nextS[i]=(f.smoke[i]+dt*(settings.smokeDiffusivity*lapS+advS+if(sourceDistance<=1)burnRate*0.12f else 0f)).coerceAtLeast(0f)
   }
   f.temperature.indices.forEach{i->f.temperature[i]=nextT[i];f.oxygen[i]=nextO[i];f.smoke[i]=nextS[i]}
   val center=id(sourceX,sourceY,sourceZ);val localOxygen=f.oxygen[center]
   val targetTemperature=f.temperature[center]
   // Feed resolved gas/heat fields back into the material heat state and flame oxygen availability.
   system.applyFieldFeedback(scene,fire.id,fire.objectId,targetTemperature,localOxygen,dt)
   reports+=CombustionFieldReport(fire.id,f.temperature.maxOrNull()?:20f,f.oxygen.minOrNull()?:settings.ambientOxygen,f.smoke.sum()*f.cell.pow(3),f.temperature.count{it>25f})
  }
  fields.keys.retainAll(system.fireStates().map{it.id}.toSet())
  return reports
 }
}

/** Explicitly classifies conservative name-tagged materials; unknown objects are reported, never guessed. */
data class MaterialAutoRegistrationReport(val registered:List<String>,val unclassified:List<String>,val skipped:List<String>)
fun ThermalCombustionSystem.autoRegisterSceneMaterials(scene:GameObjectScene):MaterialAutoRegistrationReport{
 val registered=mutableListOf<String>();val unknown=mutableListOf<String>();val skipped=mutableListOf<String>()
 scene.all().filter{it.active&&it.mesh!=null&&it.material!=null}.forEach{obj->
  if(materialState(obj.id)!=null){skipped+=obj.id;return@forEach}
  val tag=obj.name.lowercase()
  val kind=when{
   listOf("wood","timber","log","tree","plank").any{it in tag}->CombustibleMaterialKind.WOOD
   listOf("grass","leaf","leaves","bush","foliage","plant").any{it in tag}->CombustibleMaterialKind.GRASS
   listOf("paper","cardboard","book").any{it in tag}->CombustibleMaterialKind.PAPER
   listOf("cloth","fabric","curtain","carpet").any{it in tag}->CombustibleMaterialKind.CLOTH
   listOf("plastic","polymer","pvc").any{it in tag}->CombustibleMaterialKind.PLASTIC
   listOf("rubber","tyre","tire").any{it in tag}->CombustibleMaterialKind.RUBBER
   listOf("gasoline","petrol","diesel","fuel tank","oil spill").any{it in tag}->CombustibleMaterialKind.LIQUID_FUEL
   listOf("gas pipe","propane","methane").any{it in tag}->CombustibleMaterialKind.GAS
   listOf("coal").any{it in tag}->CombustibleMaterialKind.COAL
   listOf("wire","cable","electrical","battery").any{it in tag}->CombustibleMaterialKind.ELECTRICAL
   listOf("steel","iron","rock","stone","concrete","metal","glass","water").any{it in tag}->null
   else->null
  }
  if(kind==null){if(listOf("steel","iron","rock","stone","concrete","metal","glass","water").any{it in tag})skipped+=obj.id else unknown+=obj.id}
  else runCatching{registerMaterial(scene,obj.id,kind,estimateMass(obj))}.onSuccess{registered+=obj.id}.onFailure{unknown+=obj.id}
 }
 return MaterialAutoRegistrationReport(registered,unknown,skipped)
}
private fun estimateMass(obj:GameObject):Float{
 val s=obj.transform.scale
 val volume=(abs(s.x*s.y*s.z)).coerceAtLeast(0.01f)
 val density=when(obj.type){GameObjectType.SPHERE->650f;GameObjectType.TERRAIN->1800f;else->500f}
 return (volume*density).coerceIn(0.1f,100000f)
}

/** Applies the finite-volume cell solution to the registered material and its flame. */
fun ThermalCombustionSystem.applyFieldFeedback(scene:GameObjectScene,fireId:String,objectId:String,fieldTemperatureC:Float,oxygenFraction:Float,dt:Float){
 val state=materialState(objectId)?:return
 if(fieldTemperatureC>state.surfaceTemperatureC){
  val delta=(fieldTemperatureC-state.surfaceTemperatureC).coerceAtMost(900f)
  applyHeat(objectId,delta*state.initialMassKg*state.profile.heatCapacityKJPerKgK*dt*0.025f)
 }
 if(oxygenFraction<0.055f){
  extinguish(scene,fireId,ExtinguishingAgent.CARBON_DIOXIDE,((0.055f-oxygenFraction)*18f*dt).coerceAtLeast(0.001f))
 }
}
