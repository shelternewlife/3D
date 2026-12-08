package com.devimpact.gamestudio.core

import kotlin.math.*
import java.io.File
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
    val isTrigger: Boolean = false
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

/** A reusable, generated environment asset with render geometry and gameplay collision/navigation data. */
@Serializable
data class EnvironmentAsset(
    val id: String,
    val kind: EnvironmentAssetKind,
    val mesh: EditableMesh,
    val normals: List<Float3>,
    val material: EnvironmentPbrMaterial,
    val surface: EnvironmentSurface,
    val colliders: List<EnvironmentCollider> = emptyList(),
    val navigation: List<EnvironmentNavigationRegion> = emptyList(),
    val metadata: Map<String,String> = emptyMap()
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
    val assets: List<EnvironmentAsset> = emptyList()
) {
    init {
        require(formatVersion == 1)
        require(assets.map { it.id }.distinct().size == assets.size)
    }
}

/** Runtime clock for a game world; all time-dependent systems sample the same clock. */
class EnvironmentWorldRuntime(settings: EnvironmentWorldSettings) {
    var settings: EnvironmentWorldSettings = settings
        private set
    var assets: List<EnvironmentAsset> = emptyList()
        private set
    var elapsedSeconds: Float = 0f
        private set

    fun setAssets(next: List<EnvironmentAsset>) {
        require(next.map { it.id }.distinct().size == next.size)
        assets = next.toList()
    }

    fun document(): EnvironmentWorldDocument = EnvironmentWorldDocument(settings = settings, assets = assets)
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
        val declination = 23.44 * PI / 180.0 * sin((284.0 + 1.0) / 365.0 * 2.0 * PI)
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

    fun generateTerrain(settings: EnvironmentWorldSettings, id: String = "terrain"): EnvironmentAsset {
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
        return EnvironmentAsset(id,EnvironmentAssetKind.TERRAIN,mesh,normals,material,surface,listOf(collider),listOf(nav),
            mapOf("biome" to settings.biome.name,"seed" to settings.seed.toString(),"heightfield" to "sampled-fractal-noise"))
    }

    fun generateMountain(settings: EnvironmentWorldSettings, id: String = "mountain"): EnvironmentAsset {
        val mountainSettings = settings.copy(biome = EnvironmentBiome.MOUNTAIN)
        return generateTerrain(mountainSettings, id).copy(
            kind = EnvironmentAssetKind.MOUNTAIN,
            metadata = mapOf("biome" to "MOUNTAIN", "seed" to settings.seed.toString(),
                "heightfield" to "ridged-fractal-mountain", "peakAmplitudeMeters" to settings.terrainAmplitude.toString())
        )
    }

    fun generateWater(settings: EnvironmentWorldSettings, width: Float, depth: Float, pond: Boolean = false, resolution: Int = 32, id: String = if(pond) "pond" else "ocean"): EnvironmentAsset {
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
        return EnvironmentAsset(id,if(pond) EnvironmentAssetKind.POND else EnvironmentAssetKind.OCEAN,mesh,calculateNormals(mesh),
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

    fun generateRoad(points: List<Float3>, width: Float = 7f, thickness: Float = 0.22f, sidewalk: Boolean = false, id: String = if(sidewalk) "sidewalk" else "road"): EnvironmentAsset {
        require(points.size in 2..20000 && points.all { listOf(it.x,it.y,it.z).all(Float::isFinite) })
        require(width.isFinite() && width in 0.5f..100f && thickness.isFinite() && thickness in 0.03f..3f)
        val mesh=ribbonMesh(points,width,thickness)
        val length=polylineLength(points)
        val material=if(sidewalk) EnvironmentPbrMaterial("Poured concrete",Float3(0.48f,0.49f,0.47f),roughness=0.92f,textureSet="concrete-aggregate-cracks",uvScale=2f)
            else EnvironmentPbrMaterial("Road asphalt",Float3(0.075f,0.082f,0.09f),roughness=0.94f,textureSet="asphalt-aggregate-wear-markings",uvScale=3f)
        val surface=if(sidewalk) EnvironmentSurface.CONCRETE else EnvironmentSurface.ASPHALT
        val bounds=polylineBounds(points,width/2f,thickness)
        return EnvironmentAsset(id,if(sidewalk) EnvironmentAssetKind.SIDEWALK else EnvironmentAssetKind.ROAD,mesh,calculateNormals(mesh),material,surface,
            listOf(EnvironmentCollider(bounds.first,bounds.second,surface)),
            listOf(EnvironmentNavigationRegion(bounds.first,Float3(bounds.second.x,0.5f,bounds.second.z),if(sidewalk) 0.9f else 1.05f)),
            mapOf("lengthMeters" to length.toString(),"widthMeters" to width.toString(),"markings" to if(sidewalk) "curb-and-joints" else "centerline-and-edge-guides"))
    }

    /** Generates sleepers, two steel rails and ballast as one indexed, renderable rail corridor. */
    fun generateRailway(points: List<Float3>, gauge: Float = 1.435f, sleeperSpacing: Float = 0.62f, id: String = "railway"): EnvironmentAsset {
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
        return EnvironmentAsset(id,EnvironmentAssetKind.RAILWAY,mesh,calculateNormals(mesh),
            EnvironmentPbrMaterial("Rail steel and timber sleepers",Float3(0.24f,0.25f,0.27f),metallic=0.82f,roughness=0.32f,textureSet="rail-polished-steel-rust-timber-ballast"),
            EnvironmentSurface.STEEL,listOf(EnvironmentCollider(bounds.first,bounds.second,EnvironmentSurface.STEEL)),
            listOf(EnvironmentNavigationRegion(bounds.first,Float3(bounds.second.x,0.25f,bounds.second.z),5f,false)),
            mapOf("gaugeMeters" to gauge.toString(),"sleeperCount" to (count+1).toString(),"railCount" to "2","lengthMeters" to length.toString()))
    }

    /** Procedural multi-storey architecture with facade openings, window frames, shopfronts and usable floor/nav metadata. */
    fun generateBuilding(width: Float = 14f, depth: Float = 12f, floors: Int = 3, commercial: Boolean = false, id: String = if(commercial) "commercial-building" else "residential-building"): EnvironmentAsset {
        require(width.isFinite() && width in 4f..100f && depth.isFinite() && depth in 4f..100f && floors in 1..40)
        val height=floors*3.2f
        val mesh=MeshAccumulator()
        mesh.add(boxMesh(Float3(0f,height/2f,0f),Float3(width,height,depth)))
        val floorCenters=(0 until floors).map { it*3.2f+1.55f }
        val frontZ=depth/2f+0.015f
        val windowW=(width/(if(commercial) 4f else 3.5f)).coerceIn(0.9f,2.1f)
        val windowH=if(commercial) 1.7f else 1.35f
        val columns=floor((width-2f)/(windowW+1.1f)).toInt().coerceAtLeast(1)
        for(y in floorCenters) for(c in 0 until columns) {
            val x=-width/2f+1f+(c+0.5f)*(width-2f)/columns
            val sill=y-windowH/2f
            mesh.add(boxMesh(Float3(x,y,frontZ+0.035f),Float3(windowW,windowH,0.07f)))
            // Frame mullions and sill are actual facade geometry, not texture-only decoration.
            mesh.add(boxMesh(Float3(x-windowW/2f+0.035f,y,frontZ+0.09f),Float3(0.07f,windowH+0.12f,0.08f)))
            mesh.add(boxMesh(Float3(x+windowW/2f-0.035f,y,frontZ+0.09f),Float3(0.07f,windowH+0.12f,0.08f)))
            mesh.add(boxMesh(Float3(x,sill,frontZ+0.1f),Float3(windowW+0.12f,0.08f,0.14f)))
            if(!commercial && y>3f) mesh.add(boxMesh(Float3(x,y-windowH/2f-0.3f,frontZ+0.45f),Float3(windowW+0.35f,0.12f,0.8f)))
        }
        val doorWidth=if(commercial) 2.1f else 1.15f
        mesh.add(boxMesh(Float3(0f,1.1f,frontZ+0.06f),Float3(doorWidth,2.2f,0.12f)))
        if(commercial) {
            for(x in listOf(-width*0.3f,width*0.3f)) mesh.add(boxMesh(Float3(x,1.5f,frontZ+0.08f),Float3(width*0.2f,2.5f,0.1f)))
            mesh.add(boxMesh(Float3(0f,3.05f,frontZ+0.12f),Float3(width*0.72f,0.28f,0.24f)))
        }
        mesh.add(boxMesh(Float3(0f,height+0.28f,0f),Float3(width+0.5f,0.55f,depth+0.5f)))
        val boundsCenter=Float3(0f,height/2f,0f)
        val bounds=Float3(width/2f,height/2f,depth/2f)
        val navigation=(0 until floors).map { floorIndex ->
            EnvironmentNavigationRegion(Float3(0f,floorIndex*3.2f+1.5f,0f),Float3(width/2f-0.5f,1.4f,depth/2f-0.5f),1f,true)
        }
        return EnvironmentAsset(id,if(commercial) EnvironmentAssetKind.COMMERCIAL_BUILDING else EnvironmentAssetKind.RESIDENTIAL_BUILDING,
            mesh.toEditableMesh(),calculateNormals(mesh.toEditableMesh()),
            EnvironmentPbrMaterial(if(commercial) "Commercial facade" else "Residential facade",if(commercial) Float3(0.48f,0.43f,0.35f) else Float3(0.66f,0.59f,0.48f),roughness=0.78f,textureSet="architectural-plaster-brick-glass-metal"),
            EnvironmentSurface.BUILDING,listOf(EnvironmentCollider(boundsCenter,bounds,EnvironmentSurface.BUILDING)),
            navigation,mapOf("floors" to floors.toString(),"floorHeightMeters" to "3.2","entranceWidthMeters" to doorWidth.toString(),"interiorLayout" to "stacked-walkable-floor-regions","buildingUse" to if(commercial) "commercial" else "residential"))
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
