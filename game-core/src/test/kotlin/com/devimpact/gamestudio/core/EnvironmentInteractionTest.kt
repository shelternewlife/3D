package com.devimpact.gamestudio.core

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class EnvironmentInteractionTest {
    private fun walker(preset:SurfaceMaterialPreset):Pair<GameObjectScene,String> {
        val scene=GameObjectScene()
        val terrain=scene.create(GameObjectType.TERRAIN,"Physical Surface")
        scene.setEditableMesh(terrain.id,MeshSculpting.createFromPrimitive(GameObjectType.PLANE,4))
        scene.setTransform(terrain.id,ObjectTransform(position=Float3(0f,0f,0f),scale=Float3(8f,1f,8f)))
        scene.setSurfacePreset(terrain.id,preset)
        val character=scene.create(GameObjectType.CHARACTER,"Surface Walker")
        scene.enableCharacterController(character.id)
        return scene to character.id
    }

    @Test fun materialPresetsProvideDistinctValidatedPhysicalResponses() {
        val ice=SurfacePhysicsComponent.preset(SurfaceMaterialPreset.ICE)
        val mud=SurfacePhysicsComponent.preset(SurfaceMaterialPreset.MUD)
        val rock=SurfacePhysicsComponent.preset(SurfaceMaterialPreset.ROCK)
        assertTrue(ice.friction<mud.friction)
        assertTrue(ice.traction<mud.traction)
        assertTrue(mud.movementSpeedMultiplier<rock.movementSpeedMultiplier)
        assertTrue(rock.slopeGrip>ice.slopeGrip)
        assertThrows(IllegalArgumentException::class.java) { SurfacePhysicsComponent(friction=5f) }
    }

    @Test fun surfaceTractionAndSpeedChangeActualCharacterTravel() {
        val (sand,sandId)=walker(SurfaceMaterialPreset.SAND)
        val (rock,rockId)=walker(SurfaceMaterialPreset.ROCK)
        sand.setCharacterMoveInput(sandId,1f,0f)
        rock.setCharacterMoveInput(rockId,1f,0f)
        repeat(8) {
            sand.advanceCharacterControllers(0.05f)
            rock.advanceCharacterControllers(0.05f)
        }
        val sandCharacter=sand.find(sandId)!!
        val rockCharacter=rock.find(rockId)!!
        assertTrue("Rock should permit more travel than sand under identical input.",
            rockCharacter.transform.position.x>sandCharacter.transform.position.x+0.05f)
        assertEquals(SurfaceMaterialPreset.SAND,sandCharacter.characterEnvironmentState!!.surfacePreset)
        assertEquals(SurfaceMaterialPreset.ROCK,rockCharacter.characterEnvironmentState!!.surfacePreset)
    }

    @Test fun lowFrictionIcePreservesMomentumWhileMudStopsTheCharacter() {
        val (ice,iceId)=walker(SurfaceMaterialPreset.ICE)
        val (mud,mudId)=walker(SurfaceMaterialPreset.MUD)
        ice.setCharacterMoveInput(iceId,1f,0f)
        mud.setCharacterMoveInput(mudId,1f,0f)
        repeat(8) {
            ice.advanceCharacterControllers(0.05f)
            mud.advanceCharacterControllers(0.05f)
        }
        ice.setCharacterMoveInput(iceId,0f,0f)
        mud.setCharacterMoveInput(mudId,0f,0f)
        repeat(5) {
            ice.advanceCharacterControllers(0.05f)
            mud.advanceCharacterControllers(0.05f)
        }
        val iceSpeed=kotlin.math.abs(ice.find(iceId)!!.characterControllerState!!.velocity.x)
        val mudSpeed=kotlin.math.abs(mud.find(mudId)!!.characterControllerState!!.velocity.x)
        assertTrue("Ice must retain more momentum than mud.",iceSpeed>mudSpeed*2f)
    }

    @Test fun groundedMovementEmitsFootstepAndLandingMeasurements() {
        val (scene,id)=walker(SurfaceMaterialPreset.GRASS)
        scene.setCharacterMoveInput(id,1f,0f)
        repeat(24) { scene.advanceCharacterControllers(0.05f) }
        assertTrue(scene.find(id)!!.characterEnvironmentState!!.footstepCount>0)
        scene.setCharacterMoveInput(id,0f,0f)
        assertTrue(scene.requestCharacterJump(id))
        repeat(100) { scene.advanceCharacterControllers(0.05f) }
        val state=scene.find(id)!!.characterEnvironmentState!!
        assertTrue(state.landingCount>0)
        assertTrue(state.landingImpactSpeed>0f)
        assertTrue(state.grounded)
    }

    @Test fun surfaceAndLiveCharacterContactStateSurviveSceneSerialization() {
        val (scene,id)=walker(SurfaceMaterialPreset.WOOD)
        scene.setCharacterMoveInput(id,1f,0f)
        repeat(4) { scene.advanceCharacterControllers(0.05f) }
        val restored=Json.decodeFromString<GameObjectSceneDocument>(
            Json.encodeToString(GameObjectSceneDocument.serializer(),scene.document())
        )
        val terrain=restored.objects.first { it.type==GameObjectType.TERRAIN }
        val character=restored.objects.first { it.id==id }
        assertEquals(SurfaceMaterialPreset.WOOD,terrain.surfacePhysics!!.preset)
        assertEquals(terrain.id,character.characterEnvironmentState!!.surfaceId)
        assertEquals(SurfaceMaterialPreset.WOOD,character.characterEnvironmentState!!.surfacePreset)
    }
}
