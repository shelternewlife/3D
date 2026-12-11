package com.devimpact.gamestudio.core

import kotlin.math.*
import java.io.File
import java.util.ArrayDeque
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

@Serializable
enum class EnvironmentBiome { GRASSLAND, FOREST, DESERT, BEACH, MOUNTAIN, ROCKY, URBAN }

@Serializable
enum class EnvironmentAssetKind { TERRAIN, OCEAN, POND, ROAD, RAILWAY, SIDEWALK, RESIDENTIAL_BUILDING, COMMERCIAL_BUILDING, MOUNTAIN }

@Serializable
enum class EnvironmentSurface { DIRT, GRASS, SAND, ROCK, WATER, ASPHALT, CONCRETE, RAIL_BALLAST, STEEL, BUILDING }

@Serializable
data class EnvironmentPbrMaterial(
    val name: String,
    val baseColor: Float3,
    val metallic: Float = 0f,
    val roughness: Float = 0.8f,
    val normalStrength: Float = 1f,
    val ambientOcclusion: Float = 1f,
    val displacementScale: Float = 0f,
    val textureSet: String,
    val uvScale: Float = 1f
) {
    init {
        require(name.isNotBlank() && textureSet.isNotBlank())
        require(listOf(baseColor.x,baseColor.y,baseColor.z,metallic,roughness,normalStrength,ambientOcclusion,displacementScale,uvScale).all { it.isFinite() })
        require(listOf(baseColor.x,baseColor.y,baseColor.z,metallic,roughness,ambientOcclusion).all { it in 0f..1f })
        require(normalStrength in 0f..4f && displacementScale in 0f..2f && uvScale in 0.01f..1000f)
    }
}

@Serializable
data class EnvironmentCollider(
    val center: Float3,
    val halfExtents: Float3,
    val surface: EnvironmentSurface,
    val isTrigger: Boolean = false,
    val doorId: String? = null
) {
    init {
        require(listOf(center.x,center.y,center.z,halfExtents.x,halfExtents.y,halfExtents.z).all { it.isFinite() })
        require(halfExtents.x > 0f && halfExtents.y > 0f && halfExtents.z > 0f)
    }
}

@Serializable
data class EnvironmentNavigationRegion(
    val center: Float3,
    val halfExtents: Float3,
    val traversalCost: Float = 1f,
    val walkable: Boolean = true
) {
    init {
        require(listOf(center.x,center.y,center.z,halfExtents.x,halfExtents.y,halfExtents.z,traversalCost).all { it.isFinite() })
        require(halfExtents.x >= 0f && halfExtents.y >= 0f && halfExtents.z >= 0f && traversalCost > 0f)
    }
}

@Serializable
data class BuildingRoom(val id:String,val floorIndex:Int,val name:String,val purpose:String,val center:Float3,val halfExtents:Float3,val doorIds:List<String>,val fixtureIds:List<String>) {
 init { require(id.isNotBlank() && floorIndex>=0 && name.isNotBlank() && purpose.isNotBlank()) }
}
@Serializable
data class BuildingFixture(val id:String,val kind:String,val roomId:String,val center:Float3,val size:Float3) {
 init { require(id.isNotBlank() && kind.isNotBlank() && roomId.isNotBlank()) }
}
@Serializable
data class BuildingStair(val id:String,val fromRoomId:String,val toRoomId:String,val stepCount:Int,val width:Float,val runLength:Float,val rise:Float) {
 init { require(id.isNotBlank() && fromRoomId.isNotBlank() && toRoomId.isNotBlank() && stepCount>=2 && width>0f && runLength>0f && rise>0f) }
}
@Serializable
data class BuildingDoor(val id:String,val fromRoomId:String,val toRoomId:String,val hinge:Float3,val swingSign:Float,val vertexIndices:List<Int>,val closedVertices:List<Float3>,val collider:EnvironmentCollider,val isOpen:Boolean=false) {
 init { require(id.isNotBlank() && fromRoomId.isNotBlank() && toRoomId.isNotBlank() && (swingSign==-1f || swingSign==1f)); require(vertexIndices.size==closedVertices.size && vertexIndices.isNotEmpty()) }
}
@Serializable
data class BuildingInterior(val rooms:List<BuildingRoom>,val doors:List<BuildingDoor>,val stairs:List<BuildingStair>,val fixtures:List<BuildingFixture>) {
 init { require(rooms.map{it.id}.distinct().size==rooms.size && doors.map{it.id}.distinct().size==doors.size); require(rooms.all{r->r.doorIds.all{id->doors.any{it.id==id}}}) }
}
object BuildingInteriorSystem {
 fun setDoorOpen(asset:WorldEnvironmentAsset,doorId:String,open:Boolean):WorldEnvironmentAsset {
  val interior=requireNotNull(asset.interior){"Asset has no generated building interior."}
  val door=interior.doors.firstOrNull{it.id==doorId} ?: error("Unknown interior door: $doorId")
  if(door.isOpen==open) return asset
  val vertices=asset.mesh.vertices.toMutableList()
  door.vertexIndices.forEachIndexed{index,vertexIndex->
   val point=door.closedVertices[index]
   if(open){val dx=point.x-door.hinge.x;val dz=point.z-door.hinge.z;val a=Math.toRadians(90.0*door.swingSign);val c=cos(a).toFloat();val sn=sin(a).toFloat()
    vertices[vertexIndex]=Float3(door.hinge.x+dx*c+dz*sn,point.y,door.hinge.z-dx*sn+dz*c)
   } else vertices[vertexIndex]=point
  }
  val doors=interior.doors.map{if(it.id==doorId)it.copy(isOpen=open) else it}
  val mesh=asset.mesh.copy(vertices=vertices)
  val colliders=asset.colliders.filter{it.doorId==null}+doors.filterNot{it.isOpen}.map{it.collider}
  return asset.copy(mesh=mesh,normals=meshNormals(mesh),colliders=colliders,interior=interior.copy(doors=doors))
 }
 fun roomAt(asset:WorldEnvironmentAsset,point:Float3):BuildingRoom?=asset.interior?.rooms?.firstOrNull{r->abs(point.x-r.center.x)<=r.halfExtents.x && abs(point.y-r.center.y)<=r.halfExtents.y && abs(point.z-r.center.z)<=r.halfExtents.z}
 fun reachableRooms(asset:WorldEnvironmentAsset,startRoomId:String):Set<String>{
  val interior=requireNotNull(asset.interior);require(interior.rooms.any{it.id==startRoomId})
  val seen=linkedSetOf(startRoomId);val queue=ArrayDeque<String>();queue.add(startRoomId)
  while(queue.isNotEmpty()){val current=queue.removeFirst()
   val neighbors=interior.doors.filter{it.isOpen && (it.fromRoomId==current || it.toRoomId==current)}.map{if(it.fromRoomId==current)it.toRoomId else it.fromRoomId}+
    interior.stairs.filter{it.fromRoomId==current || it.toRoomId==current}.map{if(it.fromRoomId==current)it.toRoomId else it.fromRoomId}
   neighbors.forEach{if(seen.add(it))queue.add(it)}
  };return seen
 }
 private fun meshNormals(mesh:EditableMesh):List<Float3>{
  val sums=MutableList(mesh.vertices.size){Float3()}
  for(i in mesh.indices.indices step 3){val a=mesh.vertices[mesh.indices[i]];val b=mesh.vertices[mesh.indices[i+1]];val c=mesh.vertices[mesh.indices[i+2]]
   val x=Float3(b.x-a.x,b.y-a.y,b.z-a.z);val y=Float3(c.x-a.x,c.y-a.y,c.z-a.z)
   val n=Float3(x.y*y.z-x.z*y.y,x.z*y.x-x.x*y.z,x.x*y.y-x.y*y.x)
   for(j in 0..2){val k=mesh.indices[i+j];val q=sums[k];sums[k]=Float3(q.x+n.x,q.y+n.y,q.z+n.z)}
  }
  return sums.map{val l=sqrt(it.x*it.x+it.y*it.y+it.z*it.z);if(l<1e-8f)Float3(0f,1f,0f) else Float3(it.x/l,it.y/l,it.z/l)}
 }
}

/** A reusable, generated environment asset with render geometry and gameplay collision/navigation data. */
@Serializable
data class WorldEnvironmentAsset(
    val id: String,
    val kind: EnvironmentAssetKind,
    val mesh: EditableMesh,
    val normals: List<Float3>,
    val material: EnvironmentPbrMaterial,
    val surface: EnvironmentSurface,
    val colliders: List<EnvironmentCollider> = emptyList(),
    val navigation: List<EnvironmentNavigationRegion> = emptyList(),
    val metadata: Map<String,String> = emptyMap(),
    val interior: BuildingInterior? = null
) {
    init {
        require(id.isNotBlank() && normals.size == mesh.vertices.size)
        require(normals.all { listOf(it.x,it.y,it.z).all(Float::isFinite) })
    }
}

@Serializable
data class EnvironmentWorldSettings(
    val seed: Int = 481516,
    val biome: EnvironmentBiome = EnvironmentBiome.GRASSLAND,
    val terrainWidth: Float = 256f,
    val terrainDepth: Float = 256f,
    val terrainResolution: Int = 128,
    val terrainAmplitude: Float = 18f,
    val seaLevel: Float = 0f,
    val timeOfDayHours: Float = 12f,
    val dayLengthSeconds: Float = 1200f,
    val dayOfYear: Int = 172,
    val latitudeDegrees: Float = 35f,
    val cloudCoverage: Float = 0.25f,
    val fogDensity: Float = 0.002f,
    val windSpeed: Float = 3f,
    val windDirectionDegrees: Float = 35f,
    val waveAmplitude: Float = 0.35f,
    val waveLength: Float = 14f,
    val tideAmplitude: Float = 0.6f
) {
    init {
        require(terrainWidth.isFinite() && terrainWidth in 8f..100_000f)
        require(terrainDepth.isFinite() && terrainDepth in 8f..100_000f)
        require(terrainResolution in 8..256)
        require(terrainAmplitude.isFinite() && terrainAmplitude in 0f..5000f)
        require(seaLevel.isFinite() && timeOfDayHours.isFinite() && timeOfDayHours in 0f..24f)
        require(dayLengthSeconds.isFinite() && dayLengthSeconds in 30f..86400f)
        require(dayOfYear in 1..366)
        require(latitudeDegrees.isFinite() && latitudeDegrees in -89f..89f)
        require(cloudCoverage.isFinite() && cloudCoverage in 0f..1f)
        require(fogDensity.isFinite() && fogDensity in 0f..0.2f)
        require(windSpeed.isFinite() && windSpeed in 0f..100f)
        require(windDirectionDegrees.isFinite())
        require(waveAmplitude.isFinite() && waveAmplitude in 0f..10f && waveLength.isFinite() && waveLength in 1f..500f)
        require(tideAmplitude.isFinite() && tideAmplitude in 0f..10f)
    }
}

@Serializable
data class EnvironmentWorldDocument(
    val formatVersion: Int = 1,
    val settings: EnvironmentWorldSettings = EnvironmentWorldSettings(),
    val assets: List<WorldEnvironmentAsset> = emptyList()
) {
    init {
        require(formatVersion == 1)
        require(assets.map { it.id }.distinct().size == assets.size)
    }
}

/**
 * Backwards-compatible name used by scene/runtime integration.
 * The serialized model remains WorldEnvironmentAsset; this alias avoids
 * duplicating the environment asset data model.
 */
typealias EnvironmentAsset = WorldEnvironmentAsset

/** Runtime clock for a game world; all time-dependent systems sample the same clock. */
class EnvironmentWorldRuntime(settings: EnvironmentWorldSettings) {
    var settings: EnvironmentWorldSettings = settings
        private set
    var assets: List<WorldEnvironmentAsset> = emptyList()
        private set
    var elapsedSeconds: Float = 0f
        private set

    fun setAssets(next: List<WorldEnvironmentAsset>) {
        require(next.map { it.id }.distinct().size == next.size)
        assets = next.toList()
    }

    fun document(): EnvironmentWorldDocument = EnvironmentWorldDocument(settings = settings, assets = assets)
    fun setBuildingDoorOpen(assetId:String,doorId:String,open:Boolean){
        val index=assets.indexOfFirst{it.id==assetId};require(index>=0){"Unknown environment asset: $assetId"}
        assets=assets.toMutableList().also{it[index]=BuildingInteriorSystem.setDoorOpen(it[index],doorId,open)}
    }
    var waterSimulation: WaterSimulationRuntime = WaterSimulationRuntime(settings)
        private set

    fun reconfigure(next: EnvironmentWorldSettings) {
        settings = next
        elapsedSeconds = 0f
        waterSimulation = WaterSimulationRuntime(next)
    }
    fun setTimeOfDay(hours: Float) {
        require(hours.isFinite() && hours in 0f..24f)
        settings = settings.copy(timeOfDayHours = hours)
        elapsedSeconds = 0f
        waterSimulation = WaterSimulationRuntime(settings)
    }

    /** Updates seasonal solar declination without resetting the shared clock or water simulation. */
    fun setSeasonalDayOfYear(dayOfYear: Int) {
        require(dayOfYear in 1..366)
        settings = settings.copy(dayOfYear = dayOfYear)
    }

    /** Applies live weather to the atmosphere consumed by desktop and Android sky renderers. */
    fun setAtmosphere(cloudCoverage: Float, fogDensity: Float, windSpeed: Float, windDirectionDegrees: Float) {
        require(cloudCoverage.isFinite() && cloudCoverage in 0f..1f)
        require(fogDensity.isFinite() && fogDensity in 0f..0.2f)
        require(windSpeed.isFinite() && windSpeed in 0f..100f && windDirectionDegrees.isFinite())
        settings = settings.copy(cloudCoverage=cloudCoverage, fogDensity=fogDensity,
            windSpeed=windSpeed, windDirectionDegrees=windDirectionDegrees)
    }
    fun advance(deltaSeconds: Float): EnvironmentLightingSnapshot {
        require(deltaSeconds.isFinite() && deltaSeconds >= 0f)
        val step = deltaSeconds.coerceAtMost(10f)
        elapsedSeconds = (elapsedSeconds + step) % settings.dayLengthSeconds
        waterSimulation.advance(step)
        return EnvironmentWorldSystem.lighting(settings, elapsedSeconds)
    }
    fun lighting(): EnvironmentLightingSnapshot = EnvironmentWorldSystem.lighting(settings, elapsedSeconds)
    fun waterHeight(x: Float, z: Float): Float = EnvironmentWorldSystem.waterHeight(settings, x, z, elapsedSeconds)
    fun waterSample(x: Float, z: Float): WaterSurfaceSample = waterSimulation.sample(x,z)
    fun waterSurfaceFrame(width: Float, depth: Float): WaterSurfaceFrame = waterSimulation.buildSurfaceFrame(width,depth)
    fun addWaterImpulse(x: Float, z: Float, radius: Float, amplitude: Float): Long =
        waterSimulation.addImpulse(x,z,radius,amplitude)
    fun interactWithWaterBody(body: WaterBodyState): WaterBodyResponse = waterSimulation.interactWithBody(body)
    fun reset() {
        elapsedSeconds = 0f
        waterSimulation = WaterSimulationRuntime(settings)
    }
}

/** Versioned project persistence, independent from a particular game's scene graph. */
object EnvironmentWorldStore {
    private val json = Json { prettyPrint = true; encodeDefaults = true; ignoreUnknownKeys = false }

    fun save(projectDirectory: File, document: EnvironmentWorldDocument): File {
        require(projectDirectory.isDirectory) { "Open a project before saving its environment." }
        val root = File(projectDirectory, "environment").canonicalFile
        val target = File(root, "world.environment.json").canonicalFile
        require(target.toPath().startsWith(root.toPath())) { "Environment data must remain inside the project environment directory." }
        root.mkdirs()
        val temporary = File(root, "world.environment.json.tmp")
        temporary.writeText(json.encodeToString(document), Charsets.UTF_8)
        if (!temporary.renameTo(target)) {
            temporary.copyTo(target, overwrite = true)
            temporary.delete()
        }
        return target
    }

    fun load(projectDirectory: File): EnvironmentWorldDocument {
        val source = File(projectDirectory, "environment/world.environment.json")
        return if (source.isFile) json.decodeFromString(source.readText(Charsets.UTF_8)) else EnvironmentWorldDocument()
    }
}

data class EnvironmentLightingSnapshot(
    val timeOfDayHours: Float,
    val sunDirection: Float3,
    val moonDirection: Float3,
    val sunIntensity: Float,
    val moonIntensity: Float,
    val ambientIntensity: Float,
    val skyHorizonColor: Float3,
    val skyZenithColor: Float3,
    val starsVisibility: Float,
    val tideLevel: Float,
    val windVelocity: Float3
)

/** Stateless procedural generation plus deterministic time/weather evaluation shared by all games. */
object EnvironmentWorldSystem {
    fun lighting(settings: EnvironmentWorldSettings, elapsedSeconds: Float = 0f): EnvironmentLightingSnapshot {
        require(elapsedSeconds.isFinite() && elapsedSeconds >= 0f)
        val hours = (settings.timeOfDayHours + elapsedSeconds / settings.dayLengthSeconds * 24f) % 24f
        val angle = (hours / 24f * 2f * PI - PI / 2.0)
        val latitude = settings.latitudeDegrees * PI / 180.0
        val declination = 23.44 * PI / 180.0 * sin((284.0 + settings.dayOfYear.toDouble()) / 365.0 * 2.0 * PI)
        val elevation = asin((sin(latitude) * sin(declination) + cos(latitude) * cos(declination) * sin(angle)).coerceIn(-1.0,1.0))
        val azimuth = angle
        val sun = normalize(Float3((cos(elevation)*sin(azimuth)).toFloat(),sin(elevation).toFloat(),(cos(elevation)*cos(azimuth)).toFloat()))
        val moon = Float3(-sun.x,-sun.y,-sun.z)
        val daylight = smoothstep(-0.12f,0.18f,sun.y)
        val cloudDim = 1f - settings.cloudCoverage * 0.48f
        val sunIntensity = daylight * cloudDim
        val night = 1f - daylight
        val twilight = (1f - abs(sun.y) / 0.2f).coerceIn(0f,1f) * (1f-daylight)
        val horizon = mix3(Float3(0.015f,0.025f,0.07f),Float3(0.94f,0.48f,0.27f),twilight)
        val horizonDay = mix3(horizon,Float3(0.48f,0.72f,0.94f),daylight)
        val zenith = mix3(Float3(0.006f,0.009f,0.035f),Float3(0.08f,0.32f,0.72f),daylight)
        val tide = settings.seaLevel + sin((hours / 12f * PI).toFloat()) * settings.tideAmplitude
        val windAngle = settings.windDirectionDegrees * PI.toFloat() / 180f
        return EnvironmentLightingSnapshot(
            hours,sun,moon,sunIntensity,night*0.22f,
            0.035f + daylight*0.32f + night*0.025f,
            horizonDay,zenith,night*(1f-settings.cloudCoverage),tide,
            Float3(cos(windAngle)*settings.windSpeed,0f,sin(windAngle)*settings.windSpeed)
        )
    }

    fun terrainHeight(settings: EnvironmentWorldSettings, x: Float, z: Float): Float {
        require(x.isFinite() && z.isFinite())
        val nx=x/settings.terrainWidth
        val nz=z/settings.terrainDepth
        val base = when(settings.biome) {
            EnvironmentBiome.GRASSLAND, EnvironmentBiome.FOREST -> fbm(nx*5f,nz*5f,settings.seed,5)*0.55f + fbm(nx*17f,nz*17f,settings.seed+31,3)*0.12f
            EnvironmentBiome.DESERT -> sin(nx*9f + fbm(nx*2f,nz*2f,settings.seed,3)*2f)*0.28f + fbm(nx*4f,nz*4f,settings.seed+13,4)*0.16f
            EnvironmentBiome.BEACH -> fbm(nx*7f,nz*7f,settings.seed,4)*0.035f
            EnvironmentBiome.MOUNTAIN -> (1f-abs(fbm(nx*4f,nz*4f,settings.seed,6))).pow(1.8f)*0.9f + fbm(nx*19f,nz*19f,settings.seed+7,3)*0.12f
            EnvironmentBiome.ROCKY -> abs(fbm(nx*8f,nz*8f,settings.seed,5))*0.65f + fbm(nx*23f,nz*23f,settings.seed+5,3)*0.2f
            EnvironmentBiome.URBAN -> fbm(nx*3f,nz*3f,settings.seed,3)*0.025f
        }
        val profile = when(settings.biome) {
            EnvironmentBiome.MOUNTAIN -> 1f
            EnvironmentBiome.ROCKY -> 0.72f
            EnvironmentBiome.GRASSLAND -> 0.24f
            EnvironmentBiome.FOREST -> 0.3f
            EnvironmentBiome.DESERT -> 0.2f
            EnvironmentBiome.BEACH -> 0.08f
            EnvironmentBiome.URBAN -> 0.02f
        }
        return base * settings.terrainAmplitude * profile
    }

    fun generateTerrain(settings: EnvironmentWorldSettings, id: String = "terrain"): WorldEnvironmentAsset {
        val n=settings.terrainResolution
        val vertices=ArrayList<Float3>((n+1)*(n+1))
        val uv=ArrayList<Pair<Float,Float>>((n+1)*(n+1))
        for (z in 0..n) for (x in 0..n) {
            val px=(x.toFloat()/n-0.5f)*settings.terrainWidth
            val pz=(z.toFloat()/n-0.5f)*settings.terrainDepth
            vertices += Float3(px,terrainHeight(settings,px,pz),pz)
            uv += (x.toFloat()/n*settings.terrainWidth/12f) to (z.toFloat()/n*settings.terrainDepth/12f)
        }
        val indices=ArrayList<Int>(n*n*6)
        for(z in 0 until n) for(x in 0 until n) {
            val a=z*(n+1)+x; val b=a+1; val c=a+n+1; val d=c+1
            indices.addAll(listOf(a,c,b,b,c,d))
        }
        val mesh=EditableMesh(vertices,indices,uvSets=mapOf(0 to uv))
        val normals=calculateNormals(mesh)
        val material=terrainMaterial(settings.biome)
        val surface=when(settings.biome) {
            EnvironmentBiome.GRASSLAND,EnvironmentBiome.FOREST -> EnvironmentSurface.GRASS
            EnvironmentBiome.DESERT,EnvironmentBiome.BEACH -> EnvironmentSurface.SAND
            EnvironmentBiome.MOUNTAIN,EnvironmentBiome.ROCKY -> EnvironmentSurface.ROCK
            EnvironmentBiome.URBAN -> EnvironmentSurface.DIRT
        }
        val collider=EnvironmentCollider(Float3(0f,0f,0f),Float3(settings.terrainWidth/2f,settings.terrainAmplitude.coerceAtLeast(0.5f),settings.terrainDepth/2f),surface)
        val nav=EnvironmentNavigationRegion(Float3(),Float3(settings.terrainWidth/2f,settings.terrainAmplitude,settings.terrainDepth/2f),if(surface==EnvironmentSurface.SAND) 1.7f else 1f)
        return WorldEnvironmentAsset(id,EnvironmentAssetKind.TERRAIN,mesh,normals,material,surface,listOf(collider),listOf(nav),
            mapOf("biome" to settings.biome.name,"seed" to settings.seed.toString(),"heightfield" to "sampled-fractal-noise","width" to settings.terrainWidth.toString(),"depth" to settings.terrainDepth.toString(),"resolution" to n.toString()))
    }

    fun generateMountain(settings: EnvironmentWorldSettings, id: String = "mountain"): WorldEnvironmentAsset {
        val mountainSettings = settings.copy(biome = EnvironmentBiome.MOUNTAIN)
        return generateTerrain(mountainSettings, id).copy(
            kind = EnvironmentAssetKind.MOUNTAIN,
            metadata = mapOf("biome" to "MOUNTAIN", "seed" to settings.seed.toString(),
                "heightfield" to "ridged-fractal-mountain", "peakAmplitudeMeters" to settings.terrainAmplitude.toString(),"width" to settings.terrainWidth.toString(),"depth" to settings.terrainDepth.toString(),"resolution" to settings.terrainResolution.toString())
        )
    }

    fun generateWater(settings: EnvironmentWorldSettings, width: Float, depth: Float, pond: Boolean = false, resolution: Int = 32, id: String = if(pond) "pond" else "ocean"): WorldEnvironmentAsset {
        require(width.isFinite() && width>0f && depth.isFinite() && depth>0f && resolution in 4..128)
        val vertices=ArrayList<Float3>((resolution+1)*(resolution+1))
        val uv=ArrayList<Pair<Float,Float>>()
        for(z in 0..resolution) for(x in 0..resolution) {
            val px=(x.toFloat()/resolution-0.5f)*width
            val pz=(z.toFloat()/resolution-0.5f)*depth
            vertices+=Float3(px,settings.seaLevel,pz); uv+=(x.toFloat()/resolution*width/8f) to (z.toFloat()/resolution*depth/8f)
        }
        val indices=mutableListOf<Int>()
        for(z in 0 until resolution) for(x in 0 until resolution) {
            val a=z*(resolution+1)+x; val b=a+1; val c=a+resolution+1; val d=c+1
            indices.addAll(listOf(a,b,c,b,d,c))
        }
        val mesh=EditableMesh(vertices,indices,uvSets=mapOf(0 to uv))
        return WorldEnvironmentAsset(id,if(pond) EnvironmentAssetKind.POND else EnvironmentAssetKind.OCEAN,mesh,calculateNormals(mesh),
            EnvironmentPbrMaterial(if(pond) "Fresh water" else "Ocean water",Float3(0.025f,0.22f,0.31f),metallic=0.18f,roughness=0.12f,normalStrength=1.4f,textureSet="water-normal-ripple-foam",uvScale=1.5f),
            EnvironmentSurface.WATER,
            listOf(EnvironmentCollider(Float3(0f,settings.seaLevel,0f),Float3(width/2f,0.08f,depth/2f),EnvironmentSurface.WATER,true)),
            emptyList(),mapOf("simulation" to "gerstner-wave-surface","shoreline" to "bounds-clipped","waterType" to if(pond) "pond" else "ocean"))
    }

    /** Evaluates two travelling waves and a tide; call per vertex or per water query at runtime. */
    fun waterHeight(settings: EnvironmentWorldSettings,x:Float,z:Float,timeSeconds:Float):Float {
        require(listOf(x,z,timeSeconds).all(Float::isFinite) && timeSeconds>=0f)
        val tide=lighting(settings,timeSeconds).tideLevel
        val k1=2f*PI.toFloat()/settings.waveLength
        val k2=k1*1.73f
        val d=settings.windDirectionDegrees*PI.toFloat()/180f
        return tide + sin((x*cos(d)+z*sin(d))*k1+timeSeconds*1.15f)*settings.waveAmplitude*0.62f +
            sin((x*cos(d+0.8f)+z*sin(d+0.8f))*k2-timeSeconds*0.73f)*settings.waveAmplitude*0.38f
    }

    fun generateRoad(points: List<Float3>, width: Float = 7f, thickness: Float = 0.22f, sidewalk: Boolean = false, id: String = if(sidewalk) "sidewalk" else "road"): WorldEnvironmentAsset {
        require(points.size in 2..20000 && points.all { listOf(it.x,it.y,it.z).all(Float::isFinite) })
        require(width.isFinite() && width in 0.5f..100f && thickness.isFinite() && thickness in 0.03f..3f)
        val mesh=ribbonMesh(points,width,thickness)
        val length=polylineLength(points)
        val material=if(sidewalk) EnvironmentPbrMaterial("Poured concrete",Float3(0.48f,0.49f,0.47f),roughness=0.92f,textureSet="concrete-aggregate-cracks",uvScale=2f)
            else EnvironmentPbrMaterial("Road asphalt",Float3(0.075f,0.082f,0.09f),roughness=0.94f,textureSet="asphalt-aggregate-wear-markings",uvScale=3f)
        val surface=if(sidewalk) EnvironmentSurface.CONCRETE else EnvironmentSurface.ASPHALT
        val bounds=polylineBounds(points,width/2f,thickness)
        return WorldEnvironmentAsset(id,if(sidewalk) EnvironmentAssetKind.SIDEWALK else EnvironmentAssetKind.ROAD,mesh,calculateNormals(mesh),material,surface,
            listOf(EnvironmentCollider(bounds.first,bounds.second,surface)),
            listOf(EnvironmentNavigationRegion(bounds.first,Float3(bounds.second.x,0.5f,bounds.second.z),if(sidewalk) 0.9f else 1.05f)),
            mapOf("lengthMeters" to length.toString(),"widthMeters" to width.toString(),"markings" to if(sidewalk) "curb-and-joints" else "centerline-and-edge-guides"))
    }

    /** Generates sleepers, two steel rails and ballast as one indexed, renderable rail corridor. */
    fun generateRailway(points: List<Float3>, gauge: Float = 1.435f, sleeperSpacing: Float = 0.62f, id: String = "railway"): WorldEnvironmentAsset {
        require(points.size>=2 && gauge.isFinite() && gauge in 0.6f..2.5f && sleeperSpacing.isFinite() && sleeperSpacing in 0.3f..2f)
        val pieces=MeshAccumulator()
        val length=polylineLength(points)
        val count=floor(length/sleeperSpacing).toInt().coerceIn(1,2500)
        val ballast=ribbonMesh(points,gauge+1.2f,0.28f)
        pieces.add(ballast)
        for(i in 0..count) {
            val p=pointAlong(points,(i.toFloat()/count)*length)
            val tangent=directionAlong(points,(i.toFloat()/count)*length)
            val side=Float3(-tangent.z,0f,tangent.x)
            pieces.add(boxMesh(p.copy(y=p.y+0.12f),Float3(gauge*0.72f,0.12f,0.13f),tangent))
            for(sign in listOf(-1f,1f)) {
                val railCenter=Float3(p.x+side.x*gauge*0.5f*sign,p.y+0.29f,p.z+side.z*gauge*0.5f*sign)
                pieces.add(boxMesh(railCenter,Float3(0.075f,0.16f,0.075f),tangent))
            }
        }
        val mesh=pieces.toEditableMesh()
        val bounds=polylineBounds(points,(gauge+1.2f)/2f,0.5f)
        return WorldEnvironmentAsset(id,EnvironmentAssetKind.RAILWAY,mesh,calculateNormals(mesh),
            EnvironmentPbrMaterial("Rail steel and timber sleepers",Float3(0.24f,0.25f,0.27f),metallic=0.82f,roughness=0.32f,textureSet="rail-polished-steel-rust-timber-ballast"),
            EnvironmentSurface.STEEL,listOf(EnvironmentCollider(bounds.first,bounds.second,EnvironmentSurface.STEEL)),
            listOf(EnvironmentNavigationRegion(bounds.first,Float3(bounds.second.x,0.25f,bounds.second.z),5f,false)),
            mapOf("gaugeMeters" to gauge.toString(),"sleeperCount" to (count+1).toString(),"railCount" to "2","lengthMeters" to length.toString()))
    }

    /** Procedural multi-storey architecture with facade openings, window frames, shopfronts and usable floor/nav metadata. */
    fun generateBuilding(width:Float=14f,depth:Float=12f,floors:Int=3,commercial:Boolean=false,id:String=if(commercial)"commercial-building" else "residential-building"):WorldEnvironmentAsset{
        require(width.isFinite() && width in 8f..100f && depth.isFinite() && depth in 8f..100f && floors in 1..40)
        val fh=3.2f;val height=floors*fh;val wall=0.18f;val mesh=MeshAccumulator()
        val colliders=mutableListOf<EnvironmentCollider>();val rooms=mutableListOf<BuildingRoom>();val doors=mutableListOf<BuildingDoor>();val stairs=mutableListOf<BuildingStair>();val fixtures=mutableListOf<BuildingFixture>()
        fun solid(center:Float3,half:Float3){mesh.add(boxMesh(center,half));colliders+=EnvironmentCollider(center,half,EnvironmentSurface.BUILDING)}
        fun addDoor(doorId:String,from:String,to:String,center:Float3,half:Float3,hinge:Float3,swing:Float){
            val panel=boxMesh(center,half);val first=mesh.vertexCount;mesh.add(panel);val indices=(first until first+panel.vertices.size).toList()
            val collider=EnvironmentCollider(center,half,EnvironmentSurface.BUILDING,doorId=doorId);colliders+=collider
            doors+=BuildingDoor(doorId,from,to,hinge,swing,indices,panel.vertices,collider)
        }
        for(f in 0 until floors){
            val base=f*fh;solid(Float3(0f,base,0f),Float3(width/2f,0.12f,depth/2f))
            val left="$id-room-$f-left";val right="$id-room-$f-right";val ld="$id-partition-$f"
            rooms+=BuildingRoom(left,f,"Room ${f+1} A",if(commercial)"retail-office" else if(f==0)"living-kitchen" else "bedroom",Float3(-width/4f,base+1.6f,0f),Float3(width/4f-wall,1.42f,depth/2f-wall),listOf(ld),emptyList())
            rooms+=BuildingRoom(right,f,"Room ${f+1} B",if(commercial)"office" else if(f==0)"dining-room" else "bedroom",Float3(width/4f,base+1.6f,0f),Float3(width/4f-wall,1.42f,depth/2f-wall),listOf(ld),emptyList())
            solid(Float3(-width/2f+wall/2f,base+fh/2f,0f),Float3(wall/2f,fh/2f,depth/2f))
            solid(Float3(width/2f-wall/2f,base+fh/2f,0f),Float3(wall/2f,fh/2f,depth/2f))
            solid(Float3(0f,base+fh/2f,-depth/2f+wall/2f),Float3(width/2f,fh/2f,wall/2f))
            if(f==0){
                val entrance=if(commercial)2.1f else 1.35f;val side=(width-entrance)/2f
                solid(Float3(-width/2f+side/2f,base+fh/2f,depth/2f-wall/2f),Float3(side/2f,fh/2f,wall/2f))
                solid(Float3(width/2f-side/2f,base+fh/2f,depth/2f-wall/2f),Float3(side/2f,fh/2f,wall/2f))
                solid(Float3(0f,base+fh-0.22f,depth/2f-wall/2f),Float3(entrance/2f,0.22f,wall/2f))
                addDoor("$id-entry",left,"outside",Float3(0f,1.08f,depth/2f-wall/2f),Float3(entrance/2f,1.08f,0.055f),Float3(-entrance/2f,0f,depth/2f-wall/2f),1f)
            }else solid(Float3(0f,base+fh/2f,depth/2f-wall/2f),Float3(width/2f,fh/2f,wall/2f))
            solid(Float3(0f,base+fh/2f,-depth/4f-wall/2f),Float3(wall/2f,fh/2f,depth/4f-0.55f))
            solid(Float3(0f,base+fh/2f,depth/4f+0.55f),Float3(wall/2f,fh/2f,depth/4f-0.55f))
            solid(Float3(0f,base+fh-0.22f,0f),Float3(wall/2f,0.22f,0.55f))
            addDoor(ld,left,right,Float3(0f,base+1.05f,0f),Float3(wall/2f,1.05f,0.5f),Float3(0f,base,-0.5f),-1f)
            for(x in listOf(-width*0.28f,width*0.28f)){
                mesh.add(boxMesh(Float3(x,base+2.05f,depth/2f+0.015f),Float3(0.72f,0.62f,0.025f)))
                mesh.add(boxMesh(Float3(x-0.76f,base+2.05f,depth/2f+0.045f),Float3(0.035f,0.68f,0.04f)))
                mesh.add(boxMesh(Float3(x+0.76f,base+2.05f,depth/2f+0.045f),Float3(0.035f,0.68f,0.04f)))
            }
            for((room,side) in listOf(left to -1f,right to 1f)){
                val kind=if(commercial)"work-counter" else if(f==0)"kitchen-counter" else "bed"
                val size=if(commercial)Float3(1.8f,0.48f,0.65f) else if(f==0)Float3(2f,0.52f,0.65f) else Float3(2.1f,0.28f,1.45f)
                val center=Float3(side*(width*0.25f-0.5f),base+size.y,if(commercial)-depth*0.22f else depth*0.18f)
                solid(center,Float3(size.x/2f,size.y,size.z/2f));fixtures+=BuildingFixture("$room-$kind",kind,room,center,size)
                if(!commercial && f>0 && side>0f){val wc=Float3(center.x+1.45f,base+0.95f,-depth*0.22f);val ws=Float3(0.9f,1.9f,0.55f);solid(wc,Float3(ws.x/2f,ws.y/2f,ws.z/2f));fixtures+=BuildingFixture("$room-wardrobe","wardrobe",room,wc,ws)}
            }
        }
        solid(Float3(0f,height+0.12f,0f),Float3(width/2f,0.12f,depth/2f))
        if(floors>1)for(f in 0 until floors-1){
            val count=12;val run=(depth-2f)/count;val rise=fh/count;val stairWidth=minOf(1.24f,width*0.10f);val stairX=-width/2f+wall+stairWidth/2f+0.12f
            for(step in 0 until count){val z=-depth/2f+0.9f+(step+0.5f)*run;val top=f*fh+(step+1)*rise;solid(Float3(stairX,top-0.09f,z),Float3(stairWidth/2f,0.09f,run/2f+0.015f))}
            stairs+=BuildingStair("$id-stair-$f","$id-room-$f-left","$id-room-${f+1}-left",count,stairWidth,depth-2f,fh)
        }
        val roomDoors=doors.flatMap{listOf(it.fromRoomId to it.id,it.toRoomId to it.id)}.groupBy({it.first},{it.second})
        val finalRooms=rooms.map{r->r.copy(doorIds=roomDoors[r.id].orEmpty(),fixtureIds=fixtures.filter{it.roomId==r.id}.map{it.id})}
        val interior=BuildingInterior(finalRooms,doors,stairs,fixtures);val finalMesh=mesh.toEditableMesh()
        return WorldEnvironmentAsset(id=id,kind=if(commercial)EnvironmentAssetKind.COMMERCIAL_BUILDING else EnvironmentAssetKind.RESIDENTIAL_BUILDING,
            mesh=finalMesh,normals=calculateNormals(finalMesh),
            material=EnvironmentPbrMaterial(if(commercial)"Commercial facade" else "Residential facade",if(commercial)Float3(0.48f,0.43f,0.35f) else Float3(0.66f,0.59f,0.48f),roughness=0.78f,textureSet="architectural-plaster-brick-glass-metal"),
            surface=EnvironmentSurface.BUILDING,colliders=colliders,
            navigation=finalRooms.map{EnvironmentNavigationRegion(it.center,it.halfExtents,1f,true)},
            metadata=mapOf("floors" to floors.toString(),"floorHeightMeters" to fh.toString(),"interiorLayout" to "generated-rooms-walls-doors-stairs-fixtures","buildingUse" to if(commercial)"commercial" else "residential","roomCount" to finalRooms.size.toString(),"doorCount" to doors.size.toString(),"stairFlights" to stairs.size.toString(),"fixtureCount" to fixtures.size.toString(),"width" to width.toString(),"depth" to depth.toString()),
            interior=interior)
    }

    private fun terrainMaterial(biome:EnvironmentBiome)=when(biome) {
        EnvironmentBiome.GRASSLAND,EnvironmentBiome.FOREST -> EnvironmentPbrMaterial("Layered grass and soil",Float3(0.16f,0.27f,0.09f),roughness=0.96f,normalStrength=1.2f,displacementScale=0.08f,textureSet="grass-meadow-soil-rock-triplanar",uvScale=4f)
        EnvironmentBiome.DESERT -> EnvironmentPbrMaterial("Wind-shaped desert sand",Float3(0.66f,0.48f,0.25f),roughness=0.98f,normalStrength=1.1f,displacementScale=0.12f,textureSet="desert-fine-sand-dune-ripple-rock",uvScale=3f)
        EnvironmentBiome.BEACH -> EnvironmentPbrMaterial("Wet and dry coastal sand",Float3(0.74f,0.66f,0.48f),roughness=0.9f,textureSet="beach-wet-sand-shells-pebbles",uvScale=3f)
        EnvironmentBiome.MOUNTAIN,EnvironmentBiome.ROCKY -> EnvironmentPbrMaterial("Layered exposed rock",Float3(0.34f,0.34f,0.32f),roughness=0.88f,normalStrength=1.6f,displacementScale=0.22f,textureSet="stratified-rock-scree-moss-triplanar",uvScale=2f)
        EnvironmentBiome.URBAN -> EnvironmentPbrMaterial("Compacted urban ground",Float3(0.34f,0.32f,0.29f),roughness=0.94f,textureSet="soil-gravel-concrete-blend",uvScale=4f)
    }

    private fun calculateNormals(mesh:EditableMesh):List<Float3> {
        val sums=Array(mesh.vertices.size){Float3()}
        mesh.indices.chunked(3).forEach { tri ->
            val a=mesh.vertices[tri[0]]; val b=mesh.vertices[tri[1]]; val c=mesh.vertices[tri[2]]
            val n=cross(sub(b,a),sub(c,a))
            for(i in tri) sums[i]=add(sums[i],n)
        }
        return sums.map { normalize(it) }
    }

    private fun ribbonMesh(points:List<Float3>,width:Float,thickness:Float):EditableMesh {
        val vertices=mutableListOf<Float3>(); val uv=mutableListOf<Pair<Float,Float>>()
        val half=width/2f
        points.forEachIndexed { i,p ->
            val tangent=directionAt(points,i); val side=Float3(-tangent.z,0f,tangent.x)
            vertices+=Float3(p.x+side.x*half,p.y,p.z+side.z*half)
            vertices+=Float3(p.x-side.x*half,p.y,p.z-side.z*half)
            uv+=(0f to i.toFloat()); uv+=(1f to i.toFloat())
        }
        val indices=mutableListOf<Int>()
        for(i in 0 until points.size-1) { val a=i*2; indices.addAll(listOf(a,a+1,a+2,a+1,a+3,a+2)) }
        // Close the road bed thickness with a lower surface, making it a solid collision slab.
        val topCount=vertices.size
        vertices.toList().forEach { vertices+=it.copy(y=it.y-thickness) }
        for(i in 0 until points.size-1) {
            val a=i*2; val b=a+2; indices.addAll(listOf(a,topCount+a,topCount+b,a,b,a+2))
            val r=a+1; val s=a+3; indices.addAll(listOf(r,s,topCount+s,r,topCount+s,topCount+r))
        }
        return EditableMesh(vertices,indices,uvSets=mapOf(0 to uv+uv))
    }

    private fun boxMesh(center:Float3,half:Float3,forward:Float3=Float3(0f,0f,1f)):EditableMesh {
        val f=normalize(Float3(forward.x,0f,forward.z)); val side=Float3(f.z,0f,-f.x)
        val corners=listOf(
            Triple(-1f,-1f,-1f),Triple(1f,-1f,-1f),Triple(1f,1f,-1f),Triple(-1f,1f,-1f),
            Triple(-1f,-1f,1f),Triple(1f,-1f,1f),Triple(1f,1f,1f),Triple(-1f,1f,1f))
        val vertices=corners.map { (x,y,z) ->
            val lx=x*half.x; val ly=y*half.y; val lz=z*half.z
            Float3(center.x+side.x*lx+f.x*lz,center.y+ly,center.z+side.z*lx+f.z*lz)
        }
        val faces=listOf(0,2,1,0,3,2,4,5,6,4,6,7,0,1,5,0,5,4,3,7,6,3,6,2,0,4,7,0,7,3,1,2,6,1,6,5)
        return EditableMesh(vertices,faces)
    }

    private class MeshAccumulator {
        private val vertices=mutableListOf<Float3>(); private val indices=mutableListOf<Int>()
        val vertexCount:Int get()=vertices.size
        fun add(mesh:EditableMesh) { val offset=vertices.size; vertices.addAll(mesh.vertices); mesh.indices.forEach { indices+=it+offset } }
        fun toEditableMesh()=EditableMesh(vertices,indices)
    }

    private fun polylineLength(p:List<Float3>)=p.zipWithNext().sumOf { (a,b)->sqrt((b.x-a.x).pow(2)+(b.y-a.y).pow(2)+(b.z-a.z).pow(2)).toDouble() }.toFloat()
    private fun directionAt(p:List<Float3>,i:Int):Float3=directionBetween(p[if(i==0)0 else i-1],p[if(i==p.lastIndex)i else i+1])
    private fun directionAlong(p:List<Float3>,distance:Float)=directionAt(p,nearestSegment(p,distance))
    private fun pointAlong(p:List<Float3>,distance:Float):Float3 {
        var remaining=distance
        for((a,b) in p.zipWithNext()) {
            val len=sqrt((b.x-a.x).pow(2)+(b.y-a.y).pow(2)+(b.z-a.z).pow(2))
            if(remaining<=len || b==p.last()) { val t=(remaining/len.coerceAtLeast(0.0001f)).coerceIn(0f,1f); return mix3(a,b,t) }
            remaining-=len
        }
        return p.last()
    }
    private fun nearestSegment(p:List<Float3>,distance:Float):Int {
        var d=distance
        for(i in 0 until p.lastIndex) { val a=p[i];val b=p[i+1];val len=sqrt((b.x-a.x).pow(2)+(b.y-a.y).pow(2)+(b.z-a.z).pow(2)); if(d<=len)return i;d-=len }
        return p.lastIndex-1
    }
    private fun polylineBounds(p:List<Float3>,radius:Float,height:Float):Pair<Float3,Float3> {
        val minX=p.minOf{it.x}-radius;val maxX=p.maxOf{it.x}+radius
        val minY=p.minOf{it.y}-height;val maxY=p.maxOf{it.y}+height
        val minZ=p.minOf{it.z}-radius;val maxZ=p.maxOf{it.z}+radius
        return Float3((minX+maxX)/2f,(minY+maxY)/2f,(minZ+maxZ)/2f) to Float3((maxX-minX)/2f,(maxY-minY)/2f,(maxZ-minZ)/2f)
    }
    private fun directionBetween(a:Float3,b:Float3)=normalize(Float3(b.x-a.x,b.y-a.y,b.z-a.z))
    private fun normalize(v:Float3):Float3 { val len=sqrt(v.x*v.x+v.y*v.y+v.z*v.z); return if(len<1e-6f) Float3(0f,1f,0f) else Float3(v.x/len,v.y/len,v.z/len) }
    private fun add(a:Float3,b:Float3)=Float3(a.x+b.x,a.y+b.y,a.z+b.z)
    private fun sub(a:Float3,b:Float3)=Float3(a.x-b.x,a.y-b.y,a.z-b.z)
    private fun cross(a:Float3,b:Float3)=Float3(a.y*b.z-a.z*b.y,a.z*b.x-a.x*b.z,a.x*b.y-a.y*b.x)
    private fun mix3(a:Float3,b:Float3,t:Float):Float3=Float3(a.x+(b.x-a.x)*t,a.y+(b.y-a.y)*t,a.z+(b.z-a.z)*t)
    private fun mix(a:Float,b:Float,t:Float)=a+(b-a)*t
    private fun smoothstep(a:Float,b:Float,x:Float):Float { val t=((x-a)/(b-a)).coerceIn(0f,1f);return t*t*(3f-2f*t) }
    private fun fbm(x:Float,z:Float,seed:Int,octaves:Int):Float {
        var sum=0f;var amp=0.5f;var frequency=1f;var total=0f
        repeat(octaves) { sum+=valueNoise(x*frequency,z*frequency,seed+it*101)*amp;total+=amp;amp*=0.5f;frequency*=2.03f }
        return sum/total.coerceAtLeast(0.0001f)
    }
    private fun valueNoise(x:Float,z:Float,seed:Int):Float {
        val ix=floor(x).toInt();val iz=floor(z).toInt()
        val fx=x-ix;val fz=z-iz
        val sx=fx*fx*(3f-2f*fx);val sz=fz*fz*(3f-2f*fz)
        fun hash(a:Int,b:Int):Float { var n=a*374761393+b*668265263+seed*1442695041;n=(n xor (n ushr 13))*1274126177;n=n xor(n ushr 16);return (n.toUInt().toLong().toFloat()/4294967295f)*2f-1f }
        return mix(mix(hash(ix,iz),hash(ix+1,iz),sx),mix(hash(ix,iz+1),hash(ix+1,iz+1),sx),sz)
    }
}
