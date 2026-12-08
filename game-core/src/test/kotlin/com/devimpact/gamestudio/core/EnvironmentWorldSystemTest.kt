package com.devimpact.gamestudio.core

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class EnvironmentWorldSystemTest {
    @Test fun dayNightLightingAndTideAdvanceDeterministically() {
        val settings=EnvironmentWorldSettings(timeOfDayHours=12f,dayLengthSeconds=1200f)
        val noon=EnvironmentWorldSystem.lighting(settings)
        val night=EnvironmentWorldSystem.lighting(settings,300f)
        assertTrue(noon.sunIntensity>night.sunIntensity)
        assertTrue(night.starsVisibility>noon.starsVisibility)
        assertNotEquals(noon.tideLevel,night.tideLevel,0.001f)
        assertTrue(listOf(noon.sunDirection.x,noon.sunDirection.y,noon.sunDirection.z).all(Float::isFinite))
    }

    @Test fun biomeTerrainIsARealSampledHeightfieldWithNormalsAndUv() {
        val grass=EnvironmentWorldSystem.generateTerrain(EnvironmentWorldSettings(biome=EnvironmentBiome.GRASSLAND,terrainResolution=24))
        val mountains=EnvironmentWorldSystem.generateTerrain(EnvironmentWorldSettings(biome=EnvironmentBiome.MOUNTAIN,terrainResolution=24))
        assertEquals(625,grass.mesh.vertices.size)
        assertEquals(grass.mesh.vertices.size,grass.normals.size)
        assertTrue(grass.mesh.uvSets.containsKey(0))
        assertTrue(grass.mesh.vertices.map { it.y }.distinct().size>20)
        val grassRange=grass.mesh.vertices.maxOf { it.y }-grass.mesh.vertices.minOf { it.y }
        val mountainRange=mountains.mesh.vertices.maxOf { it.y }-mountains.mesh.vertices.minOf { it.y }
        assertTrue(mountainRange>grassRange)
        assertTrue(grass.colliders.isNotEmpty() && grass.navigation.isNotEmpty())
    }

    @Test fun waterSurfaceRespondsToTimeAndHasTriggerVolume() {
        val settings=EnvironmentWorldSettings(waveAmplitude=0.8f,tideAmplitude=0.4f)
        val water=EnvironmentWorldSystem.generateWater(settings,80f,60f,resolution=12)
        val first=EnvironmentWorldSystem.waterHeight(settings,4f,8f,0f)
        val later=EnvironmentWorldSystem.waterHeight(settings,4f,8f,90f)
        assertNotEquals(first,later,0.001f)
        assertEquals(EnvironmentSurface.WATER,water.surface)
        assertTrue(water.colliders.single().isTrigger)
        assertTrue(water.material.textureSet.contains("water"))
    }

    @Test fun roadSidewalkAndRailwayHaveGeometryCollisionAndNavigationSemantics() {
        val path=listOf(Float3(-20f,0f,0f),Float3(0f,0.2f,5f),Float3(20f,0f,8f))
        val road=EnvironmentWorldSystem.generateRoad(path)
        val sidewalk=EnvironmentWorldSystem.generateRoad(path,2f,0.15f,true)
        val railway=EnvironmentWorldSystem.generateRailway(path)
        assertTrue(road.mesh.triangleCount>10 && road.colliders.isNotEmpty() && road.navigation.single().walkable)
        assertEquals(EnvironmentAssetKind.SIDEWALK,sidewalk.kind)
        assertEquals(EnvironmentSurface.CONCRETE,sidewalk.surface)
        assertTrue(railway.mesh.vertices.size>road.mesh.vertices.size)
        assertEquals("2",railway.metadata["railCount"])
        assertEquals("false",railway.navigation.single().walkable.toString())
    }

    @Test fun residentialAndCommercialBuildingsGenerateUsableFloorRegions() {
        val home=EnvironmentWorldSystem.generateBuilding(floors=4)
        val shop=EnvironmentWorldSystem.generateBuilding(floors=2,commercial=true)
        assertEquals(8,home.navigation.size)
        assertEquals(4,shop.navigation.size)
        assertTrue(home.mesh.vertices.size>300)
        assertTrue(shop.mesh.vertices.size>home.mesh.vertices.size/2)
        assertTrue(home.colliders.size>40)
        assertEquals(home.mesh.vertices.size,home.normals.size)
        assertTrue(home.mesh.indices.all { it in home.mesh.vertices.indices })
        assertEquals("residential",home.metadata["buildingUse"])
        assertEquals("commercial",shop.metadata["buildingUse"])
        val interior=requireNotNull(home.interior)
        assertEquals(8,interior.rooms.size)
        assertEquals(2,interior.stairs.size)
        assertTrue(interior.fixtures.any{it.kind=="bed"})
        assertEquals(interior.rooms.first(),BuildingInteriorSystem.roomAt(home,interior.rooms.first().center))
        assertTrue(BuildingInteriorSystem.reachableRooms(home,interior.rooms.first().id).contains(interior.rooms[2].id))
        val entry=interior.doors.first{it.id.endsWith("entry")}
        val opened=BuildingInteriorSystem.setDoorOpen(home,entry.id,true)
        assertEquals(0,opened.colliders.count{it.doorId==entry.id})
        assertTrue(opened.interior!!.doors.first{it.id==entry.id}.isOpen)
        assertNotEquals(home.mesh.vertices[entry.vertexIndices.first()],opened.mesh.vertices[entry.vertexIndices.first()])
        val closed=BuildingInteriorSystem.setDoorOpen(opened,entry.id,false)
        assertEquals(1,closed.colliders.count{it.doorId==entry.id})
        val partition=interior.doors.first{it.id.contains("partition-0")}
        assertFalse(BuildingInteriorSystem.reachableRooms(home,partition.fromRoomId).contains(partition.toRoomId))
        val connected=BuildingInteriorSystem.setDoorOpen(home,partition.id,true)
        assertTrue(BuildingInteriorSystem.reachableRooms(connected,partition.fromRoomId).contains(partition.toRoomId))
        val scene=GameObjectScene()
        val buildingObject=scene.instantiateEnvironmentAsset(home)
        assertEquals(home.mesh,buildingObject.editableMesh)
        assertEquals(null,buildingObject.collider)
        val closedMesh=buildingObject.editableMesh
        val openedObject=scene.setEnvironmentDoorOpen(home.id,partition.id,true)
        assertNotEquals(closedMesh,openedObject.editableMesh)
        assertTrue(scene.find(openedObject.id)!!.editableMesh!!.vertices.isNotEmpty())
    }

    @Test fun completeEnvironmentDocumentRoundTripsWithGeneratedAssets() {
        val settings=EnvironmentWorldSettings(seed=77,biome=EnvironmentBiome.DESERT,terrainResolution=12)
        val assets=listOf(
            EnvironmentWorldSystem.generateTerrain(settings),
            EnvironmentWorldSystem.generateWater(settings,30f,30f,pond=true,resolution=8),
            EnvironmentWorldSystem.generateBuilding(floors=2)
        )
        val json=Json { encodeDefaults=true }
        val original=EnvironmentWorldDocument(settings=settings,assets=assets)
        val restored=json.decodeFromString<EnvironmentWorldDocument>(json.encodeToString(original))
        assertEquals(original,restored)
        assertEquals(3,restored.assets.size)
        val restoredInterior=requireNotNull(restored.assets.last().interior)
        assertEquals(2,restoredInterior.rooms.size)
        assertEquals(1,restoredInterior.doors.count{it.id.endsWith("entry")})
    }

    @Test fun mountainAssetHasDedicatedKindAndRidgedProfile() {
        val mountain=EnvironmentWorldSystem.generateMountain(
            EnvironmentWorldSettings(terrainResolution=16,terrainAmplitude=120f)
        )
        assertEquals(EnvironmentAssetKind.MOUNTAIN,mountain.kind)
        assertEquals("MOUNTAIN",mountain.metadata["biome"])
        assertTrue(mountain.mesh.vertices.map { it.y }.distinct().size>50)
    }

    @Test fun sharedWorldRuntimeAndProjectStorePersistReusableEnvironment() {
        val directory=Files.createTempDirectory("environment-world-test").toFile()
        try {
            val settings=EnvironmentWorldSettings(timeOfDayHours=8f,dayLengthSeconds=600f,biome=EnvironmentBiome.FOREST,terrainResolution=8)
            val runtime=EnvironmentWorldRuntime(settings)
            val before=runtime.lighting()
            val after=runtime.advance(150f)
            assertEquals(150f,runtime.elapsedSeconds,0.001f)
            assertNotEquals(before.timeOfDayHours,after.timeOfDayHours,0.001f)
            val doc=EnvironmentWorldDocument(settings=settings,assets=listOf(EnvironmentWorldSystem.generateMountain(settings)))
            EnvironmentWorldStore.save(directory,doc)
            assertEquals(doc,EnvironmentWorldStore.load(directory))
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun astronomicalLightingProducesOppositeSunMoonAndNightSkySignal() {
        val settings=EnvironmentWorldSettings(timeOfDayHours=12f,dayLengthSeconds=1200f,cloudCoverage=0.3f)
        val noon=EnvironmentWorldSystem.lighting(settings)
        val midnight=EnvironmentWorldSystem.lighting(settings,600f)
        fun length(v:Float3)=kotlin.math.sqrt(v.x*v.x+v.y*v.y+v.z*v.z)
        assertEquals(1f,length(noon.sunDirection),0.001f)
        assertEquals(1f,length(noon.moonDirection),0.001f)
        val dot=noon.sunDirection.x*noon.moonDirection.x+noon.sunDirection.y*noon.moonDirection.y+noon.sunDirection.z*noon.moonDirection.z
        assertTrue(dot < -0.99f)
        assertTrue(noon.sunIntensity > midnight.sunIntensity)
        assertTrue(midnight.starsVisibility > 0.65f)
        assertTrue(noon.starsVisibility < 0.1f)
        assertTrue(listOf(noon.skyHorizonColor.x,noon.skyHorizonColor.y,noon.skyHorizonColor.z,
            noon.skyZenithColor.x,noon.skyZenithColor.y,noon.skyZenithColor.z).all { it in 0f..1f })
    }

    @Test fun environmentAssetEditorWorkflowCreatesUpdatesPreviewsDeletesAndPersistsAssets() {
        val directory = Files.createTempDirectory("environment-editor-test").toFile()
        try {
            val original = EnvironmentWorldSystem.generateBuilding(width=16f, depth=14f, floors=2, id="editor-building")
            var world = EnvironmentWorldDocument(assets=listOf(original))
            val scene = GameObjectScene()
            val preview = scene.instantiateEnvironmentAsset(original)
            assertEquals(original.mesh, preview.editableMesh)
            assertEquals(null, preview.collider)

            val edited = original.copy(material=original.material.copy(roughness=0.25f, metallic=0.4f))
            world = world.copy(assets=world.assets.map { if(it.id==edited.id) edited else it })
            val updated = scene.updateEnvironmentAsset(edited)
            assertEquals(0.25f, updated.material!!.roughness, 0.0001f)
            assertEquals(0.4f, updated.material!!.metallic, 0.0001f)

            val second = EnvironmentWorldSystem.generateTerrain(EnvironmentWorldSettings(terrainResolution=12), "editor-terrain")
            world = world.copy(assets=world.assets + second)
            val terrainObject = scene.instantiateEnvironmentAsset(second)
            assertEquals(second.mesh, terrainObject.editableMesh)
            assertEquals(2, world.assets.size)

            assertTrue(scene.remove(preview.id))
            world = world.copy(assets=world.assets.filterNot { it.id == original.id })
            assertEquals(listOf("editor-terrain"), world.assets.map { it.id })
            EnvironmentWorldStore.save(directory, world)
            assertEquals(world, EnvironmentWorldStore.load(directory))
        } finally {
            directory.deleteRecursively()
        }
    }
}
