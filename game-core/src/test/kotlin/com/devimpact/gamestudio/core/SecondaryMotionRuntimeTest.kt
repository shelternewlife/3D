package com.devimpact.gamestudio.core

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class SecondaryMotionRuntimeTest {
    @Test fun springFollowsMovingBoneWithInertialLagAndSettles() {
        val runtime=SecondaryMotionRuntime(Float3())
        val first=runtime.advance(Float3(0.25f,0f,0f),1f/30f)
        assertTrue(first.position.x>0f)
        assertTrue(first.position.x<0.25f)
        repeat(90) { runtime.advance(Float3(0.25f,0f,0f),1f/60f) }
        assertEquals(0.25f,runtime.state.position.x,0.025f)
        assertTrue(runtime.state.simulatedTimeSeconds>1f)
    }

    @Test fun secondaryObjectIsPushedOutOfTheLiveBodyCapsule() {
        val settings=SecondaryMotionSettings(
            stiffness=180f,damping=18f,mass=0.1f,gravity=Float3(),
            maximumDisplacement=0.4f,collisionRadius=0.04f
        )
        val runtime=SecondaryMotionRuntime(Float3(0.08f,0f,0f),settings)
        val body=SecondaryMotionCapsule("Chest",Float3(0f,-1f,0f),Float3(0f,1f,0f),0.18f)
        val state=runtime.advance(Float3(0.08f,0f,0f),1f/60f,listOf(body))
        assertTrue(state.position.x>=0.219f)
        assertTrue(state.collisionCount>0)
    }

    @Test fun disabledSecondaryMotionSnapsToItsBoneAnchorWithoutAccumulatingVelocity() {
        val runtime=SecondaryMotionRuntime(Float3(0f,0f,0f),SecondaryMotionSettings(enabled=false))
        val state=runtime.advance(Float3(1f,2f,3f),1f/30f)
        assertEquals(Float3(0f,0f,0f),state.position)
        assertEquals(Float3(1f,2f,3f),state.target)
        assertEquals(0f,state.simulatedTimeSeconds,0f)
    }

    @Test fun sceneAutomaticallySimulatesFlexibleAccessoriesAndStrapsAfterRigAnimation() {
        val scene=GameObjectScene()
        val character=scene.create(GameObjectType.CHARACTER,"Secondary Motion Character")
        scene.generateAutoRig(character.id)
        val necklace=scene.createAccessory(character.id,AccessoryKind.NECKLACE)
        val strap=scene.createAccessory(character.id,AccessoryKind.STRAP)
        assertNotNull(necklace.secondaryMotionSettings)
        assertNotNull(strap.secondaryMotionSettings)
        assertTrue(strap.editableMesh!!.vertices.size>=16)
        scene.advanceRigAnimations(1f/60f)
        assertTrue(necklace.secondaryMotionState!!.simulatedTimeSeconds>0f)
        assertTrue(strap.secondaryMotionState!!.simulatedTimeSeconds>0f)
        assertEquals(necklace.secondaryMotionState!!.position,necklace.transform.position)
        assertEquals(strap.secondaryMotionState!!.position,strap.transform.position)
    }

    @Test fun rigidAccessoriesContinueToFollowTheirBoneWithoutSpringLag() {
        val scene=GameObjectScene()
        val character=scene.create(GameObjectType.CHARACTER,"Rigid Accessory Character")
        scene.generateAutoRig(character.id)
        val hat=scene.createAccessory(character.id,AccessoryKind.HAT)
        val before=hat.transform.position
        val rig=character.autoRig!!
        val headIndex=rig.bones.indexOfFirst { it.name=="Head" }
        val changed=rig.bones.toMutableList()
        changed[headIndex]=changed[headIndex].copy(rotationDegrees=Float3(0f,0f,25f))
        character.autoRig=rig.copy(bones=changed)
        scene.advanceSecondaryMotion(1f/60f)
        assertNotEquals(before,hat.transform.position)
        assertNull(hat.secondaryMotionState)
    }

    @Test fun springSettingsAndInspectableStatePersistAcrossSceneSerialization() {
        val scene=GameObjectScene()
        val character=scene.create(GameObjectType.CHARACTER,"Persisted Secondary Motion")
        scene.generateAutoRig(character.id)
        val accessory=scene.createAccessory(character.id,AccessoryKind.BACKPACK)
        scene.setSecondaryMotionSettings(accessory.id,SecondaryMotionSettings(stiffness=72f,damping=9f))
        scene.advanceSecondaryMotion(1f/60f)
        val restored=Json.decodeFromString<GameObjectSceneDocument>(
            Json.encodeToString(GameObjectSceneDocument.serializer(),scene.document())
        ).objects.single { it.id==accessory.id }
        assertEquals(72f,restored.secondaryMotionSettings!!.stiffness,0f)
        assertNotNull(restored.secondaryMotionState)
    }


    @Test fun detachingASecondaryAccessoryPreservesItsCurrentSimulatedPose() {
        val scene=GameObjectScene()
        val character=scene.create(GameObjectType.CHARACTER,"Detach Secondary Accessory")
        scene.generateAutoRig(character.id)
        val accessory=scene.createAccessory(character.id,AccessoryKind.NECKLACE)
        scene.advanceSecondaryMotion(1f/30f)
        val simulatedPosition=accessory.secondaryMotionState!!.position
        scene.detachAccessory(accessory.id)
        assertEquals(simulatedPosition,accessory.transform.position)
        assertNull(accessory.secondaryMotionState)
        assertNull(accessory.accessory!!.characterId)
    }

    @Test fun secondaryMotionCanBeResetAndDisabledThroughSceneApi() {
        val scene=GameObjectScene()
        val character=scene.create(GameObjectType.CHARACTER,"Reset Secondary Motion")
        scene.generateAutoRig(character.id)
        val accessory=scene.createAccessory(character.id,AccessoryKind.EARRINGS)
        scene.advanceSecondaryMotion(1f/30f)
        scene.resetSecondaryMotion(accessory.id)
        assertEquals(accessory.secondaryMotionState!!.target,accessory.transform.position)
        scene.setSecondaryMotionSettings(accessory.id,SecondaryMotionSettings(enabled=false))
        assertNull(accessory.secondaryMotionState)
    }
}
