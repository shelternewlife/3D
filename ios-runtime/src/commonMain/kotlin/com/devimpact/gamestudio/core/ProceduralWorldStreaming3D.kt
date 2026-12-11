package com.devimpact.gamestudio.core

import kotlin.math.*

enum class WorldBiome3D { PLAINS, FOREST, HIGHLANDS, DESERT, SNOW }
enum class WorldObjectKind3D { TREE, BUSH, ROCK, HOUSE, TOWER }
data class WorldMapCell3D(val biome: WorldBiome3D,val elevation: Float,val moisture: Float,val slope: Float)
data class WorldVegetation3D(val id:String,val kind:WorldObjectKind3D,val position:Vec3,val scale:Float,val yawDegrees:Float)
data class WorldBuilding3D(val id:String,val kind:WorldObjectKind3D,val position:Vec3,val width:Float,val height:Float,val depth:Float,val yawDegrees:Float)
data class WorldBoxMesh3D(val positions:FloatArray,val indices:IntArray,val materialIds:IntArray)
data class WorldRegionKey3D(val x:Int,val z:Int)
data class WorldRegion3D(
 val key:WorldRegionKey3D,val terrain:Terrain3D,val map:Array<WorldMapCell3D>,
 val vegetation:List<WorldVegetation3D>,val buildings:List<WorldBuilding3D>,
 val caveVolume:VoxelTerrain3D,val buildingMesh:WorldBoxMesh3D,val generatedSeed:Long
) {
 val estimatedBytes:Long get() {
  val mesh=terrain.buildMesh()
  return mesh.positions.size*4L+mesh.normals.size*4L+mesh.uvs.size*4L+
   mesh.materialWeights.size*4L+mesh.indices.size*4L+caveVolume.storageBytes()+
   map.size*16L+vegetation.size*64L+buildings.size*96L+
   buildingMesh.positions.size*4L+buildingMesh.indices.size*4L+buildingMesh.materialIds.size*4L
 }
}

/** Deterministic procedural generator for mountains, valleys, maps, vegetation, buildings and caves. */
class ProceduralWorldGenerator3D(
 val seed:Long,val regionSize:Float=128f,val terrainResolution:Int=48,val mapResolution:Int=24
) {
 init { require(regionSize.isFinite() && regionSize>=32f && terrainResolution in 8..128 && mapResolution in 8..64) }

 fun generate(key:WorldRegionKey3D):WorldRegion3D {
  val rng=WorldRng3D(mix(seed xor (key.x.toLong()*-7046029254386353131L) xor (key.z.toLong()*-4658895280553007687L)))
  val terrain=Terrain3D(regionSize,regionSize,terrainResolution,terrainResolution)
   .generate(seedFor(key),10f,0.018f,5)
  repeat(5) {
   val x=rng.range(-regionSize*.42f,regionSize*.42f); val z=rng.range(-regionSize*.42f,regionSize*.42f)
   val radius=rng.range(regionSize*.10f,regionSize*.25f)
   terrain.sculpt(x,z,radius,rng.range(9f,22f),TerrainSculptMode.RAISE_LOWER)
   terrain.paintMaterial(x,z,radius*1.1f,TerrainMaterialLayer.ROCK,.75f)
  }
  repeat(3) {
   val x=rng.range(-regionSize*.35f,regionSize*.35f); val z=rng.range(-regionSize*.35f,regionSize*.35f)
   val radius=rng.range(regionSize*.08f,regionSize*.16f)
   terrain.sculpt(x,z,radius,-rng.range(7f,15f),TerrainSculptMode.RAISE_LOWER)
   terrain.paintMaterial(x,z,radius,TerrainMaterialLayer.SAND,.55f)
  }
  val map=Array(mapResolution*mapResolution) { i ->
   val x=i%mapResolution; val z=i/mapResolution
   val wx=(x.toFloat()/(mapResolution-1)-.5f)*regionSize
   val wz=(z.toFloat()/(mapResolution-1)-.5f)*regionSize
   val h=terrain.heightAt(wx,wz)
   val slope=abs(terrain.heightAt(wx+regionSize/terrainResolution,wz)-h)+abs(terrain.heightAt(wx,wz+regionSize/terrainResolution)-h)
   val moisture=rng.unit()
   val biome=when {
    h>17f -> WorldBiome3D.SNOW
    h>9f || slope>3.5f -> WorldBiome3D.HIGHLANDS
    moisture<.18f -> WorldBiome3D.DESERT
    moisture>.58f -> WorldBiome3D.FOREST
    else -> WorldBiome3D.PLAINS
   }
   WorldMapCell3D(biome,h,moisture,slope)
  }
  fun cellAt(x:Float,z:Float)=map[(cellZ(z)*mapResolution+cellX(x)).coerceIn(0,map.lastIndex)]
  val plants=ArrayList<WorldVegetation3D>()
  repeat(320) { n ->
   val x=rng.range(-regionSize*.49f,regionSize*.49f); val z=rng.range(-regionSize*.49f,regionSize*.49f)
   val cell=cellAt(x,z)
   if(cell.slope<2.6f && cell.biome!=WorldBiome3D.DESERT && cell.biome!=WorldBiome3D.SNOW) {
    val kind=when { cell.biome==WorldBiome3D.FOREST && rng.unit()<.78f -> WorldObjectKind3D.TREE
     rng.unit()<.7f -> WorldObjectKind3D.BUSH else -> WorldObjectKind3D.ROCK }
    plants+=WorldVegetation3D("veg-"+key.x+"-"+key.z+"-"+n,kind,
     Vec3(key.x*regionSize+x,terrain.heightAt(x,z),key.z*regionSize+z),rng.range(.65f,1.65f),rng.range(0f,360f))
   }
  }
  val buildings=ArrayList<WorldBuilding3D>()
  repeat(9) { n ->
   val x=rng.range(-regionSize*.4f,regionSize*.4f); val z=rng.range(-regionSize*.4f,regionSize*.4f)
   val cell=cellAt(x,z)
   if(cell.slope<1.8f && cell.biome!=WorldBiome3D.SNOW && cell.biome!=WorldBiome3D.HIGHLANDS) {
    val w=rng.range(5f,11f); val d=rng.range(5f,10f); val h=rng.range(4f,9f)
    val kind=if(n==0 && rng.unit()<.25f) WorldObjectKind3D.TOWER else WorldObjectKind3D.HOUSE
    buildings+=WorldBuilding3D("building-"+key.x+"-"+key.z+"-"+n,kind,
     Vec3(key.x*regionSize+x,terrain.heightAt(x,z),key.z*regionSize+z),w,
     if(kind==WorldObjectKind3D.TOWER) h*2f else h,d,rng.range(0f,360f))
   }
  }
  val voxel=regionSize/32f
  val cave=VoxelTerrain3D(32,16,32,voxel,
   Vec3(key.x*regionSize-regionSize/2f,-12f,key.z*regionSize-regionSize/2f))
   .fill(1) { _,y,_->y<7 }
  val caveY=-12f+4.5f*voxel
  cave.carveSphere(Vec3(key.x*regionSize,caveY,key.z*regionSize),regionSize*.12f)
  cave.carveTunnel(Vec3(key.x*regionSize-regionSize*.32f,caveY,key.z*regionSize),
   Vec3(key.x*regionSize+regionSize*.32f,caveY+.5f,key.z*regionSize+regionSize*.08f),regionSize*.045f)
  return WorldRegion3D(key,terrain,map,plants,buildings,cave,buildingMesh(buildings),seedFor(key))
 }

 private fun cellX(x:Float)=(((x/regionSize+.5f)*mapResolution).toInt()).coerceIn(0,mapResolution-1)
 private fun cellZ(z:Float)=(((z/regionSize+.5f)*mapResolution).toInt()).coerceIn(0,mapResolution-1)
 private fun seedFor(k:WorldRegionKey3D)=mix(seed xor (k.x.toLong()*-7046029254386353131L) xor (k.z.toLong()*-4658895280553007687L))
 private fun mix(input:Long):Long { var x=input; x=(x xor (x ushr 30))*-4658895280553007687L; x=(x xor (x ushr 27))*-7723592293110705685L; return x xor (x ushr 31) }

 private fun buildingMesh(buildings:List<WorldBuilding3D>):WorldBoxMesh3D {
  val p=ArrayList<Float>(); val idx=ArrayList<Int>(); val mat=ArrayList<Int>()
  val faces=arrayOf(
   floatArrayOf(-1f,-1f,-1f,1f,-1f,-1f,1f,1f,-1f,-1f,1f,-1f),
   floatArrayOf(1f,-1f,1f,-1f,-1f,1f,-1f,1f,1f,1f,1f,1f),
   floatArrayOf(-1f,1f,-1f,1f,1f,-1f,1f,1f,1f,-1f,1f,1f),
   floatArrayOf(-1f,-1f,1f,1f,-1f,1f,1f,-1f,-1f,-1f,-1f,-1f),
   floatArrayOf(1f,-1f,-1f,1f,-1f,1f,1f,1f,1f,1f,1f,-1f),
   floatArrayOf(-1f,-1f,1f,-1f,-1f,-1f,-1f,1f,-1f,-1f,1f,1f)
  )
  buildings.forEach { b ->
   val c=cos(b.yawDegrees*Math.PI.toFloat()/180f); val s=sin(b.yawDegrees*Math.PI.toFloat()/180f)
   faces.forEachIndexed { face,coords ->
    val base=p.size/3
    for(v in 0..3) {
     val lx=coords[v*3]*b.width*.5f; val ly=coords[v*3+1]*b.height*.5f; val lz=coords[v*3+2]*b.depth*.5f
     p+=b.position.x+lx*c-lz*s; p+=b.position.y+b.height*.5f+ly; p+=b.position.z+lx*s+lz*c
    }
    idx+=base; idx+=base+1; idx+=base+2; idx+=base; idx+=base+2; idx+=base+3
    repeat(4) { mat+=if(face==2) 2 else 1 }
   }
  }
  return WorldBoxMesh3D(p.toFloatArray(),idx.toIntArray(),mat.toIntArray())
 }
}
private class WorldRng3D(seed:Long) {
 private var state=seed
 fun unit():Float { state=state*6364136223846793005L+1442695040888963407L; return ((state ushr 40) and 0xFFFFFF).toFloat()/0xFFFFFF }
 fun range(a:Float,b:Float)=a+(b-a)*unit()
}

/** Loads nearby regions, retains a hysteresis ring, activates nearby instances and evicts by memory/LRU. */
class WorldRegionStreaming3D(
 private val generator:ProceduralWorldGenerator3D,
 val maxResidentRegions:Int=25,val memoryBudgetBytes:Long=256L*1024L*1024L
) {
 private val resident=LinkedHashMap<WorldRegionKey3D,WorldRegion3D>()
 private val touched=HashMap<WorldRegionKey3D,Long>()
 private var clock=0L
 var totalGenerated=0L; private set
 var totalUnloaded=0L; private set
 var residentMemoryBytes=0L; private set
 init { require(maxResidentRegions in 1..256 && memoryBudgetBytes>=1024L*1024L) }

 fun update(position:Vec3,loadRadius:Int=1,unloadRadius:Int=2,activationRadius:Float=72f):List<WorldRegion3D> {
  require(loadRadius in 0..8 && unloadRadius in loadRadius..12 && activationRadius.isFinite() && activationRadius>=0f)
  clock++
  val size=generator.regionSize; val cx=floor(position.x/size).toInt(); val cz=floor(position.z/size).toInt()
  val desired=LinkedHashSet<WorldRegionKey3D>()
  for(z in cz-loadRadius..cz+loadRadius) for(x in cx-loadRadius..cx+loadRadius) desired+=WorldRegionKey3D(x,z)
  desired.forEach { key ->
   val region=resident[key] ?: generator.generate(key).also {
    resident[key]=it; residentMemoryBytes+=it.estimatedBytes; totalGenerated++
   }
   touched[key]=clock
  }
  resident.keys.filter { abs(it.x-cx)>unloadRadius || abs(it.z-cz)>unloadRadius }.forEach { unload(it) }
  enforceBudget(desired)
  return resident.values.filter { region ->
   val dx=(region.key.x+.5f)*size-position.x; val dz=(region.key.z+.5f)*size-position.z
   val r=activationRadius+size*.71f; dx*dx+dz*dz<=r*r
  }
 }
 fun loadedRegions()=resident.values.toList()
 fun loadedCount()=resident.size
 fun regionAt(x:Float,z:Float)=resident[WorldRegionKey3D(floor(x/generator.regionSize).toInt(),floor(z/generator.regionSize).toInt())]
 fun activeVegetation(position:Vec3,radius:Float):List<WorldVegetation3D> {
  require(radius.isFinite() && radius>=0f); val r2=radius*radius
  return resident.values.flatMap { it.vegetation }.filter { val x=it.position.x-position.x; val z=it.position.z-position.z; x*x+z*z<=r2 }
 }
 fun activeBuildings(position:Vec3,radius:Float):List<WorldBuilding3D> {
  require(radius.isFinite() && radius>=0f); val r2=radius*radius
  return resident.values.flatMap { it.buildings }.filter { val x=it.position.x-position.x; val z=it.position.z-position.z; x*x+z*z<=r2 }
 }
 fun unloadAll() { resident.keys.toList().forEach { unload(it) } }
 private fun enforceBudget(protected:Set<WorldRegionKey3D>) {
  while(resident.size>maxResidentRegions || residentMemoryBytes>memoryBudgetBytes) {
   val victim=resident.keys.filter { it !in protected }.minByOrNull { touched[it] ?: Long.MIN_VALUE }
    ?: resident.keys.minByOrNull { touched[it] ?: Long.MIN_VALUE } ?: break
   unload(victim)
  }
 }
 private fun unload(key:WorldRegionKey3D) {
  val removed=resident.remove(key) ?: return
  residentMemoryBytes=(residentMemoryBytes-removed.estimatedBytes).coerceAtLeast(0L)
  touched.remove(key); totalUnloaded++
 }
}
private fun VoxelTerrain3D.storageBytes():Long=sizeX.toLong()*sizeY*sizeZ*4L
