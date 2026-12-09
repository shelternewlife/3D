package com.devimpact.gamestudio.core

import kotlin.math.*

data class MountainFormationSettings(val name:String,val center:Float3,val widthMeters:Float=180f,val depthMeters:Float=180f,val baseElevationMeters:Float=0f,val peakHeightMeters:Float=90f,val resolution:Int=48,val ridgeSharpness:Float=1.6f,val seed:Int=17){
 init{require(name.isNotBlank()&&widthMeters>0f&&depthMeters>0f&&peakHeightMeters>0f&&resolution in 8..160&&ridgeSharpness in 0.5f..4f)}
}
data class MountainFormationReport(val objectId:String,val vertexCount:Int,val triangleCount:Int,val maximumElevationMeters:Float,val volumeCubicMeters:Float)
data class CaveChamber(val center:Float3,val radius:Float)\nenum class NaturalCaveOrigin{KARST,LAVA_TUBE,SEA_CAVE,GLACIAL}
data class NaturalCaveReport(val caveId:String,val tunnelObjectIds:List<String>,val chamberObjectIds:List<String>,val removedSurfaceTriangles:Int,val tunnelLengthMeters:Float,val chamberVolumeCubicMeters:Float)
data class ErosionReport(val terrainId:String,val changedVertices:Int,val erodedVolumeCubicMeters:Float,val depositedVolumeCubicMeters:Float,val maximumLoweringMeters:Float,val iterations:Int)
private data class CaveRecord(val id:String,val terrainId:String,val tunnels:List<String>,val chambers:List<String>)

/** Procedural mountain meshes, limestone cave geometry and mesh-based geomorphic erosion. */
class GeologicalFormationErosionSystem{
 private val caves=linkedMapOf<String,CaveRecord>()
 private val voxelGeology=VoxelGeologyRuntime()
 fun voxelizeMountain(scene:GameObjectScene,terrainId:String,settings:VoxelVolumeSettings=VoxelVolumeSettings()):VoxelVolumeSnapshot =
  voxelGeology.voxelizeTerrain(scene,terrainId,settings)
 fun excavateVoxelCave(scene:GameObjectScene,terrainId:String,path:List<Float3>,radiusMeters:Float,chambers:List<CaveChamber> = emptyList()):VoxelCaveReport =
  voxelGeology.excavateCave(scene,terrainId,path,radiusMeters,chambers)
 fun voxelSnapshot(terrainId:String):VoxelVolumeSnapshot = voxelGeology.snapshot(terrainId)
 fun generateMountain(scene:GameObjectScene,settings:MountainFormationSettings):MountainFormationReport{
  val n=settings.resolution;val vertices=ArrayList<Float3>((n+1)*(n+1));val indices=ArrayList<Int>(n*n*6)
  var maxHeight=settings.baseElevationMeters;var volume=0.0
  fun noise(x:Float,z:Float):Float{
   val a=sin((x*0.071f+settings.seed*0.13f))*cos(z*0.053f-settings.seed*0.17f)
   val b=sin((x*0.19f-z*0.11f)+settings.seed)*0.24f
   val c=cos((x*0.037f+z*0.043f)-settings.seed*0.3f)*0.16f
   return (a*0.58f+b+c).coerceIn(-1f,1f)
  }
  for(z in 0..n)for(x in 0..n){
   val u=x.toFloat()/n*2f-1f;val v=z.toFloat()/n*2f-1f
   val radial=(1f-(u*u+v*v).coerceAtMost(1f)).coerceAtLeast(0f)
   val ridge=abs(noise(u*settings.widthMeters*0.5f,v*settings.depthMeters*0.5f))
   val height=settings.baseElevationMeters+settings.peakHeightMeters*radial.pow(settings.ridgeSharpness)*(0.68f+0.32f*ridge)
   vertices+=Float3(settings.center.x+u*settings.widthMeters*0.5f,height,settings.center.z+v*settings.depthMeters*0.5f)
   maxHeight=max(maxHeight,height);volume+=max(0f,height-settings.baseElevationMeters).toDouble()*settings.widthMeters*settings.depthMeters/(n*n)
  }
  for(z in 0 until n)for(x in 0 until n){val a=z*(n+1)+x;val b=a+1;val c=a+n+1;val d=c+1;indices.addAll(listOf(a,c,b,b,c,d))}
  val obj=scene.create(GameObjectType.TERRAIN,settings.name)
  obj.transform=ObjectTransform(position=Float3())
  obj.collider=null
  obj.mesh=MeshComponent(GameObjectType.TERRAIN,Float3(0.34f,0.31f,0.25f));obj.meshFilter=MeshFilterComponent(GameObjectType.TERRAIN);obj.meshRenderer=MeshRendererComponent()
  obj.material=MaterialComponent(Float3(0.34f,0.31f,0.25f),roughness=0.96f);obj.editableMesh=EditableMesh(vertices,indices)
  obj.collider=ColliderComponent(ColliderShape.BOX,radius=max(settings.widthMeters,settings.depthMeters)*0.5f,height=maxHeight-settings.baseElevationMeters)
  return MountainFormationReport(obj.id,vertices.size,indices.size/3,maxHeight,volume.toFloat())
 }
 /** Karst cavity creation is restricted to registered limestone strata. */
 fun formKarstCave(scene:GameObjectScene,id:String,terrainId:String,path:List<Float3>,radius:Float,chambers:List<CaveChamber>,geology:MarineHydrologyGeologySystem,columnId:String,origin:NaturalCaveOrigin=NaturalCaveOrigin.KARST):NaturalCaveReport{
  require(id.isNotBlank()&&id !in caves&&path.size>=2&&radius in 0.6f..12f&&chambers.isNotEmpty())
  val kinds=geology.strata(columnId).map{it.kind}.toSet()
  when(origin){
   NaturalCaveOrigin.KARST->require(StratumKind.LIMESTONE in kinds){"Karst caves require a limestone geological layer."}
   NaturalCaveOrigin.LAVA_TUBE->require(StratumKind.BASALT in kinds){"Lava tubes require basalt volcanic rock."}
   NaturalCaveOrigin.SEA_CAVE->require(StratumKind.LIMESTONE in kinds||StratumKind.SANDSTONE in kinds){"Sea caves require limestone or sandstone."}
   NaturalCaveOrigin.GLACIAL->Unit
  }
  val terrain=scene.find(terrainId)?:error("Mountain terrain not found.")
  if(runCatching{voxelGeology.snapshot(terrainId)}.isFailure)voxelGeology.voxelizeTerrain(scene,terrainId)
  voxelGeology.excavateCave(scene,terrainId,path,radius,chambers)
  val mesh=terrain.editableMesh?:error("Mountain needs editable geometry.")
  val removed=mesh.indices.chunked(3).filter{tri->
   val center=Float3(tri.map{mesh.vertices[it].x}.average().toFloat(),tri.map{mesh.vertices[it].y}.average().toFloat(),tri.map{mesh.vertices[it].z}.average().toFloat())
   path.zipWithNext().any{(a,b)->distancePointSegment(center,a,b)<radius*0.72f}
  }
  val removedSet=removed.map{it.toSet()}.toSet();val kept=mesh.indices.chunked(3).filterNot{tri->removedSet.contains(tri.toSet())}
  terrain.editableMesh=mesh.copy(indices=kept.flatten())
  val tunnelIds=mutableListOf<String>();var totalLength=0f
  path.zipWithNext().forEachIndexed{index,pair->
   val a=pair.first;val b=pair.second;totalLength+=distance(a,b)
   val tangent=normalize(b-a);val axis=if(abs(tangent.y)<0.9f)Float3(0f,1f,0f) else Float3(1f,0f,0f)
   val right=normalize(cross(tangent,axis));val up=normalize(cross(right,tangent))
   val rings=12;val sides=20;val verts=mutableListOf<Float3>();val tris=mutableListOf<Int>()
   for(r in 0..rings)for(s in 0 until sides){val t=r.toFloat()/rings;val angle=2f*PI.toFloat()*s/sides;val center=a+(b-a)*t;verts+=center+right*(cos(angle)*radius)+up*(sin(angle)*radius)}
   for(r in 0 until rings)for(s in 0 until sides){val p0=r*sides+s;val p1=r*sides+(s+1)%sides;val p2=(r+1)*sides+s;val p3=(r+1)*sides+(s+1)%sides;tris.addAll(listOf(p0,p1,p2,p1,p3,p2))}
   val obj=scene.create(GameObjectType.CUBE,"Natural Cave Tunnel $id ${index+1}")
   obj.mesh=MeshComponent(GameObjectType.CUBE,Float3(0.24f,0.22f,0.19f));obj.meshFilter=MeshFilterComponent(GameObjectType.CUBE);obj.meshRenderer=MeshRendererComponent()
   obj.material=MaterialComponent(Float3(0.24f,0.22f,0.19f),roughness=1f);obj.editableMesh=EditableMesh(verts,tris)
   obj.collider=ColliderComponent(ColliderShape.BOX,radius=radius,height=radius*2f);tunnelIds+=obj.id
  }
  val chamberIds=mutableListOf<String>();var chamberVolume=0f
  chambers.forEachIndexed{index,chamber->
   require(chamber.radius>0f&&chamber.radius.isFinite())
   val verts=mutableListOf<Float3>();val tris=mutableListOf<Int>();val lat=12;val lon=24
   for(y in 0..lat){val phi=PI.toFloat()*y/lat;for(x in 0..lon){val theta=2f*PI.toFloat()*x/lon;verts+=Float3(chamber.center.x+chamber.radius*sin(phi)*cos(theta),chamber.center.y+chamber.radius*cos(phi),chamber.center.z+chamber.radius*sin(phi)*sin(theta))}}
   for(y in 0 until lat)for(x in 0 until lon){val a=y*(lon+1)+x;val b=a+1;val c=a+lon+1;val d=c+1;tris.addAll(listOf(a,c,b,b,c,d))}
   val obj=scene.create(GameObjectType.SPHERE,"Natural Cave Chamber $id ${index+1}")
   obj.mesh=MeshComponent(GameObjectType.SPHERE,Float3(0.20f,0.19f,0.17f));obj.meshFilter=MeshFilterComponent(GameObjectType.SPHERE);obj.meshRenderer=MeshRendererComponent()
   obj.material=MaterialComponent(Float3(0.20f,0.19f,0.17f),roughness=1f);obj.editableMesh=EditableMesh(verts,tris)
   obj.collider=ColliderComponent(ColliderShape.SPHERE,radius=chamber.radius);chamberIds+=obj.id;chamberVolume+=4f/3f*PI.toFloat()*chamber.radius.pow(3)
  }
  caves[id]=CaveRecord(id,terrainId,tunnelIds,chamberIds)
  return NaturalCaveReport(id,tunnelIds,chamberIds,removed.size,totalLength,chamberVolume)
 }
 /** Rain, runoff, wind abrasion and freeze-thaw progressively displace the actual terrain mesh. */
 fun erodeTerrain(scene:GameObjectScene,terrainId:String,rainfallMmPerHour:Float,runoff:Float=0.65f,windMetersPerSecond:Float=0f,freezeThawCycles:Float=0f,iterations:Int=4):ErosionReport{
  require(rainfallMmPerHour.isFinite()&&rainfallMmPerHour>=0f&&runoff in 0f..1f&&windMetersPerSecond>=0f&&freezeThawCycles>=0f&&iterations in 1..64)
  val terrain=scene.find(terrainId)?:error("Terrain not found.");val mesh=terrain.editableMesh?:error("Terrain has no editable mesh.")
  val adjacency=Array(mesh.vertices.size){mutableSetOf<Int>()}
  mesh.indices.chunked(3).forEach{tri->if(tri.size==3){adjacency[tri[0]]+=tri[1];adjacency[tri[0]]+=tri[2];adjacency[tri[1]]+=tri[0];adjacency[tri[1]]+=tri[2];adjacency[tri[2]]+=tri[0];adjacency[tri[2]]+=tri[1]}}
  var current=mesh.vertices.toList();var erodedHeightSum=0.0;var maxLowering=0f
  val width=(mesh.vertices.maxOf{it.x}-mesh.vertices.minOf{it.x}).coerceAtLeast(0.01f)
  val depth=(mesh.vertices.maxOf{it.z}-mesh.vertices.minOf{it.z}).coerceAtLeast(0.01f)
  val areaPerVertex=width*depth/mesh.vertices.size.coerceAtLeast(1)
  repeat(iterations){
   val next=current.toMutableList();val sediment=FloatArray(current.size)
   current.indices.forEach{i->
    val neighbors=adjacency[i];if(neighbors.isEmpty())return@forEach
    val v=current[i];val mean=neighbors.map{current[it].y}.average().toFloat()
    val slope=(v.y-mean).coerceAtLeast(0f)
    val hydraulic=(rainfallMmPerHour/1000f/3600f*runoff*0.035f*slope).coerceAtMost(0.035f)
    val aeolian=(windMetersPerSecond*windMetersPerSecond*0.0000015f*slope).coerceAtMost(0.008f)
    val frost=(freezeThawCycles*0.0008f).coerceAtMost(0.01f)
    val lowering=(hydraulic+aeolian+frost).coerceAtMost((v.y-neighbors.minOf{current[it].y}).coerceAtLeast(0f)*0.45f)
    if(lowering>0f){
     next[i]=v.copy(y=v.y-lowering);erodedHeightSum+=lowering.toDouble();maxLowering=max(maxLowering,lowering)
     val receiver=neighbors.minByOrNull{current[it].y}
     if(receiver!=null)sediment[receiver]+=lowering*0.08f
    }
   }
   sediment.indices.forEach{i->if(sediment[i]>0f)next[i]=next[i].copy(y=next[i].y+sediment[i])}
   current=next
  }
  val changed=current.indices.count{abs(current[it].y-mesh.vertices[it].y)>1e-6f}
  terrain.editableMesh=mesh.copy(vertices=current)
  val volume=(erodedHeightSum*areaPerVertex).toFloat()
  return ErosionReport(terrainId,changed,volume,volume*0.08f,maxLowering,iterations)
 }
 fun registerMountainStrata(geology:MarineHydrologyGeologySystem,columnId:String,surfaceElevationMeters:Float,layers:List<Pair<StratumKind,Float>>){
  require(columnId.isNotBlank()&&surfaceElevationMeters.isFinite()&&layers.isNotEmpty()&&layers.all{it.second.isFinite()&&it.second>0f})
  var top=surfaceElevationMeters
  layers.forEachIndexed{index,entry->
   val bottom=top-entry.second
   val (kind,thickness)=entry
   val properties=when(kind){
    StratumKind.TOPSOIL->Triple(0.48f,2e-5f,2f)
    StratumKind.CLAY->Triple(0.42f,1e-9f,2.5f)
    StratumKind.SILT->Triple(0.38f,5e-7f,3f)
    StratumKind.SAND->Triple(0.32f,1e-4f,2f)
    StratumKind.GRAVEL->Triple(0.24f,8e-4f,4f)
    StratumKind.LIMESTONE->Triple(0.08f,2e-7f,3.5f)
    StratumKind.SANDSTONE->Triple(0.12f,3e-7f,6f)
    StratumKind.SHALE->Triple(0.06f,1e-10f,3f)
    StratumKind.GRANITE->Triple(0.01f,1e-12f,7f)
    StratumKind.BASALT->Triple(0.02f,1e-12f,6.5f)
    StratumKind.AQUIFER->Triple(0.3f,5e-4f,1f)
   }
   geology.addLayer(columnId,GeologicalLayer("mountain-$columnId-$index",top,bottom,kind,properties.first,properties.second,properties.third))
   top=bottom
  }
 }
 fun caveIds()=caves.keys.toList()
 private fun distancePointSegment(p:Float3,a:Float3,b:Float3):Float{val ab=b-a;val denom=dot(ab,ab).coerceAtLeast(1e-8f);val t=(dot(p-a,ab)/denom).coerceIn(0f,1f);return distance(p,a+ab*t)}
 private fun distance(a:Float3,b:Float3)=sqrt((a.x-b.x).pow(2)+(a.y-b.y).pow(2)+(a.z-b.z).pow(2))
 private fun dot(a:Float3,b:Float3)=a.x*b.x+a.y*b.y+a.z*b.z
 private fun cross(a:Float3,b:Float3)=Float3(a.y*b.z-a.z*b.y,a.z*b.x-a.x*b.z,a.x*b.y-a.y*b.x)
 private fun normalize(a:Float3):Float3{val n=sqrt(dot(a,a)).coerceAtLeast(1e-6f);return a*(1f/n)}
}
