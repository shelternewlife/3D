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
        assertTrue(landed.transform.position.y > 0f)\n        val rig = landed.autoRig!!\n        val leftFoot = rig.bones.indexOfFirst { it.name == "Foot_L" }\n        assertTrue(landed.transform.position.y + AutoRigging.posedTail(rig,leftFoot).y >= -0.001f)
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

    @Test fun footIkStoresWorldSpaceStanceAnchorsAndSurvivesSerialization() {
        val (scene,id)=riggedCharacter()
        scene.enableCharacterController(id,FootIkSettings(enabled=true,weight=1f))
        scene.setCharacterMoveInput(id,1f,0f)
        repeat(12) {
            scene.advanceCharacterControllers(0.05f)
            scene.advanceRigAnimations(0.05f)
        }
        val character=scene.find(id)!!
        assertTrue(character.footIkSettings!!.enabled)
        assertTrue(character.footPlantState!!.leftAnchorWorld != null || character.footPlantState!!.rightAnchorWorld != null)
        val encoded=kotlinx.serialization.json.Json.encodeToString(GameObjectSceneDocument.serializer(),scene.document())
        val decoded=kotlinx.serialization.json.Json.decodeFromString(GameObjectSceneDocument.serializer(),encoded)
        val restored=decoded.objects.single { it.id==id }
        assertNotNull(restored.characterControllerState)
        assertNotNull(restored.footIkSettings)
        assertNotNull(restored.footPlantState)
    }
}
