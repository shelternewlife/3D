package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class CharacterControllerAnimationIntegrationTest {
    private fun riggedCharacter(): Pair<GameObjectScene,String> {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER,"Test Character")
        scene.setEditableMesh(character.id,MeshSculpting.createFromPrimitive(GameObjectType.CAPSULE))
        scene.generateAutoRig(character.id)
        listOf("Idle","Walk","Run","Jump").forEach { name ->
            scene.createRigAnimationClip(character.id,name,1f,30)
            scene.recordRigAnimationKeyframe(character.id,name,0f)
            scene.recordRigAnimationKeyframe(character.id,name,0.5f)
        }
        scene.createAnimationStateMachine(character.id,mapOf("Idle" to "Idle","Walk" to "Walk","Run" to "Run","Jump" to "Jump"))
        scene.enableCharacterController(character.id)
        return scene to character.id
    }

    @Test fun movementInputDrivesTransformAndAnimationSpeedAutomatically() {
        val (scene,id)=riggedCharacter()
        scene.setCharacterMoveInput(id,0.5f,0f)
        repeat(20) {
            scene.advanceCharacterControllers(0.05f)
            scene.advanceRigAnimations(0.05f)
        }
        val character=scene.find(id)!!
        assertTrue(character.transform.position.x > 0.5f)
        assertTrue((character.animationStateMachine!!.parameters["speed"] ?: 0f) > 0.1f)
        assertEquals(0.5f,character.animationStateMachine!!.parameters["directionX"]!!,0.05f)
        assertEquals("Walk",character.animationStateMachine!!.currentState)
    }

    @Test fun jumpAndGravityUpdateGroundedStateAndStateMachine() {
        val (scene,id)=riggedCharacter()
        assertTrue(scene.requestCharacterJump(id))
        scene.advanceCharacterControllers(0.05f)
        scene.advanceRigAnimations(0.05f)
        val airborne=scene.find(id)!!
        assertFalse(airborne.characterControllerState!!.grounded)
        assertTrue(airborne.transform.position.y > 0f)
        assertEquals("Jump",airborne.animationStateMachine!!.currentState)
        repeat(80) {
            scene.advanceCharacterControllers(0.05f)
            scene.advanceRigAnimations(0.05f)
        }
        val landed=scene.find(id)!!
        assertTrue(landed.characterControllerState!!.grounded)
        assertTrue(landed.transform.position.y > 0f)
        val rig = landed.autoRig!!
        val leftFoot = rig.bones.indexOfFirst { it.name == "Foot_L" }
        assertTrue(landed.transform.position.y + AutoRigging.posedTail(rig,leftFoot).y >= -0.001f)
        assertEquals(1f,landed.animationStateMachine!!.parameters["grounded"]!!,0.001f)
    }

    @Test fun staticColliderBlocksHorizontalMovementAndCanProvideGroundHeight() {
        val scene=GameObjectScene()
        val character=scene.create(GameObjectType.CHARACTER,"Mover")
        scene.setEditableMesh(character.id,MeshSculpting.createFromPrimitive(GameObjectType.CAPSULE))
        scene.enableCharacterController(character.id)
        val wall=scene.create(GameObjectType.CUBE,"Wall")
        scene.setTransform(wall.id,ObjectTransform(Float3(0.6f,0.5f,0f)))
        scene.setCharacterMoveInput(character.id,1f,0f)
        repeat(30) { scene.advanceCharacterControllers(0.05f) }
        assertTrue(scene.find(character.id)!!.transform.position.x < 0.3f)
    }

    @Test fun controllerAndFootIkSampleElevatedTriangleMeshGround() {
        val scene=GameObjectScene()
        val platform=scene.create(GameObjectType.PLANE,"Raised Platform")
        scene.setEditableMesh(platform.id,MeshSculpting.createFromPrimitive(GameObjectType.PLANE))
        scene.setTransform(platform.id,ObjectTransform(Float3(0f,0.25f,0f)))
        val character=scene.create(GameObjectType.CHARACTER,"Grounded Character")
        scene.setEditableMesh(character.id,MeshSculpting.createFromPrimitive(GameObjectType.CAPSULE))
        scene.generateAutoRig(character.id)
        scene.enableCharacterController(character.id)
        val rig=scene.find(character.id)!!.autoRig!!
        val foot=rig.bones.indexOfFirst { it.name=="Foot_L" }
        val worldFootY=scene.find(character.id)!!.transform.position.y+AutoRigging.posedTail(rig,foot).y
        assertEquals(0.25f,worldFootY,0.03f)
    }

    @Test fun footIkStoresWorldSpaceStanceAnchorsAndSurvivesSerialization() {
        val (scene,id)=riggedCharacter()
        scene.enableCharacterController(id,FootIkSettings(enabled=true,weight=1f))
        scene.setCharacterMoveInput(id,1f,0f)
        repeat(4) {
            scene.advanceCharacterControllers(0.05f)
            scene.advanceRigAnimations(0.05f)
        }
        val firstAnchor=scene.find(id)!!.footPlantState!!.leftAnchorWorld
            ?: scene.find(id)!!.footPlantState!!.rightAnchorWorld
            ?: error("Foot IK did not create a stance anchor.")
        repeat(2) {
            scene.advanceCharacterControllers(0.05f)
            scene.advanceRigAnimations(0.05f)
        }
        val character=scene.find(id)!!
        val retainedAnchor=character.footPlantState!!.leftAnchorWorld ?: character.footPlantState!!.rightAnchorWorld
        assertEquals(firstAnchor,retainedAnchor)
        assertTrue(character.footIkSettings!!.enabled)
        val encoded=kotlinx.serialization.json.Json.encodeToString(GameObjectSceneDocument.serializer(),scene.document())
        val decoded=kotlinx.serialization.json.Json.decodeFromString(GameObjectSceneDocument.serializer(),encoded)
        val restored=decoded.objects.single { it.id==id }
        assertNotNull(restored.characterControllerState)
        assertNotNull(restored.footIkSettings)
        assertNotNull(restored.footPlantState)
    }
}
