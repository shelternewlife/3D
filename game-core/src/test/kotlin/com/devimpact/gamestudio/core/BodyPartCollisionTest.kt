package com.devimpact.gamestudio.core

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class BodyPartCollisionTest {
    private fun crossingArmRig(): AutoRigComponent {
        val bones=listOf(
            BonePose("Root",-1,Float3(0f,0f,0f),Float3(0f,0.1f,0f)),
            BonePose("Pelvis",0,Float3(0f,0.1f,0f),Float3(0f,0.4f,0f)),
            BonePose("Spine",1,Float3(0f,0.4f,0f),Float3(0f,0.68f,0f)),
            BonePose("Chest",2,Float3(0f,0.68f,0f),Float3(0f,0.9f,0f)),
            BonePose("Shoulder_L",3,Float3(-0.18f,0.85f,0f),Float3(-0.14f,0.82f,0f)),
            BonePose("UpperArm_L",4,Float3(-0.14f,0.82f,0f),Float3(0f,0.75f,0f)),
            BonePose("Shoulder_R",3,Float3(0.18f,0.85f,0f),Float3(0.14f,0.82f,0f)),
            BonePose("UpperArm_R",6,Float3(0.14f,0.82f,0f),Float3(0f,0.75f,0f))
        )
        return AutoRigComponent(
            bones=bones,
            vertexWeights=List(4) { listOf(VertexBoneWeight(0,1f)) },
            bindVertexCount=4
        )
    }

    @Test fun overlappingLeftAndRightArmsAreSeparatedBySkeletalCorrection() {
        val rig=crossingArmRig()
        val result=BodyPartCollisionSolver.solve(rig,BodyPartCollisionSettings(
            iterations=12,radiusScale=0.8f,correctionStrength=0.9f,maximumCorrectionPerPass=0.12f
        ))
        assertTrue("The crossing arms should be detected.",result.state.correctedPairs>0)
        assertTrue(result.rig.bones != rig.bones)
        assertTrue(result.state.solverIterations>0)
        assertTrue(result.state.maximumPenetration.isFinite())
        assertTrue(result.rig.bones.all { bone ->
            listOf(bone.rotationDegrees.x,bone.rotationDegrees.y,bone.rotationDegrees.z).all { it.isFinite() }
        })
    }

    @Test fun generatedHumanoidAutomaticallyRunsSelfCollisionAfterRigAnimation() {
        val scene=GameObjectScene()
        val character=scene.create(GameObjectType.CHARACTER,"Self Collision Character")
        scene.setEditableMesh(character.id,MeshSculpting.createFromPrimitive(GameObjectType.CAPSULE))
        scene.generateAutoRig(character.id)
        val before=scene.find(character.id)!!.autoRig!!
        assertEquals(true,scene.find(character.id)!!.bodyPartCollisionSettings!!.enabled)
        scene.advanceRigAnimations(1f/60f)
        val after=scene.find(character.id)!!
        assertNotNull(after.bodyPartCollisionState)
        assertTrue(after.bodyPartCollisionState!!.solverIterations>0)
        assertEquals(before.bones.size,after.autoRig!!.bones.size)
    }

    @Test fun collisionSettingsCanBeTunedAndDisabledWithoutChangingRig() {
        val scene=GameObjectScene()
        val character=scene.create(GameObjectType.CHARACTER,"Collision Toggle Character")
        scene.setEditableMesh(character.id,MeshSculpting.createFromPrimitive(GameObjectType.CAPSULE))
        scene.generateAutoRig(character.id)
        scene.setBodyPartCollisionSettings(character.id,BodyPartCollisionSettings(
            enabled=false,iterations=3,radiusScale=0.7f
        ))
        val before=scene.find(character.id)!!.autoRig!!.bones
        scene.advanceRigAnimations(1f/60f)
        val after=scene.find(character.id)!!
        assertEquals(before,after.autoRig!!.bones)
        assertEquals(BodyPartCollisionState(),after.bodyPartCollisionState)
        scene.enableBodyPartCollisions(character.id)
        assertTrue(scene.find(character.id)!!.bodyPartCollisionSettings!!.enabled)
    }

    @Test fun collisionConfigurationAndContactStateSurviveSceneSerialization() {
        val scene=GameObjectScene()
        val character=scene.create(GameObjectType.CHARACTER,"Serialized Collision Character")
        scene.setEditableMesh(character.id,MeshSculpting.createFromPrimitive(GameObjectType.CAPSULE))
        scene.generateAutoRig(character.id)
        scene.setBodyPartCollisionSettings(character.id,BodyPartCollisionSettings(
            enabled=true,iterations=9,radiusScale=1.2f,collisionMargin=0.008f
        ))
        scene.advanceRigAnimations(1f/60f)
        val encoded=Json.encodeToString(GameObjectSceneDocument.serializer(),scene.document())
        val restored=Json.decodeFromString<GameObjectSceneDocument>(encoded).objects.single()
        assertEquals(9,restored.bodyPartCollisionSettings!!.iterations)
        assertEquals(1.2f,restored.bodyPartCollisionSettings!!.radiusScale,0f)
        assertNotNull(restored.bodyPartCollisionState)
    }
}
