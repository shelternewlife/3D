package com.devimpact.gamestudio.core

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class BodyPhysicsConstraintTest {
    private fun rig():AutoRigComponent =
        AutoRigging.generate(MeshSculpting.createFromPrimitive(GameObjectType.CAPSULE))

    @Test fun generatedHumanoidHasAnatomicalLimitsForItsMajorJoints() {
        val source=rig()
        val names=source.jointLimits.map { source.bones[it.boneIndex].name }.toSet()
        listOf("Pelvis","Spine","Chest","Neck","Head","Shoulder_L","UpperArm_L",
            "Forearm_L","Hand_L","Thigh_L","Shin_L","Foot_L").forEach { assertTrue("$it must have a joint limit",it in names) }
    }

    @Test fun hardJointLimitsClampAnimationPoseThatBypassesTheInteractiveBoneSetter() {
        val source=rig()
        val elbow=source.bones.indexOfFirst { it.name=="Forearm_L" }
        val edited=source.copy(bones=source.bones.toMutableList().also {
            it[elbow]=it[elbow].copy(rotationDegrees=Float3(0f,0f,-240f))
        })
        val result=BodyPhysicsConstraintSolver.solve(edited,deltaSeconds=1f/60f)
        assertEquals(-150f,result.rig.bones[elbow].rotationDegrees.z,0.001f)
        assertTrue(result.state.maximumLimitViolationDegrees>80f)
        assertTrue(result.state.constrainedJoints>0)
    }

    @Test fun angularVelocityIsBoundedAcrossConsecutivePhysicsFrames() {
        val source=rig()
        val arm=source.bones.indexOfFirst { it.name=="UpperArm_L" }
        val initial=BodyPhysicsConstraintSolver.solve(source,deltaSeconds=1f/60f)
        val animated=initial.rig.copy(bones=initial.rig.bones.toMutableList().also {
            it[arm]=it[arm].copy(rotationDegrees=Float3(0f,0f,90f))
        })
        val settings=BodyPhysicsConstraintSettings(
            angularStiffness=500f,angularDamping=0f,
            maximumAngularSpeedDegrees=90f,maximumAngularStepDegrees=180f
        )
        val result=BodyPhysicsConstraintSolver.solve(animated,settings,initial.state,0.1f)
        val delta=kotlin.math.abs(result.rig.bones[arm].rotationDegrees.z-initial.rig.bones[arm].rotationDegrees.z)
        assertTrue("A 90 degree request must be rate limited to at most 9 degrees in 0.1s",delta<=9.01f)
        assertTrue(result.state.maximumAngularSpeedViolationDegreesPerSecond>0f)
        assertEquals(source.bones.size,result.state.angularVelocities.size)
    }

    @Test fun solverPreservesBindBoneLengthsAndSkinWeights() {
        val source=rig()
        val beforeLengths=source.bones.map { bone ->
            kotlin.math.sqrt((bone.tail.x-bone.head.x)*(bone.tail.x-bone.head.x)+
                (bone.tail.y-bone.head.y)*(bone.tail.y-bone.head.y)+
                (bone.tail.z-bone.head.z)*(bone.tail.z-bone.head.z))
        }
        val edited=source.copy(bones=source.bones.mapIndexed { index,bone ->
            bone.copy(rotationDegrees=Float3(index*7f,index*(-5f),index*9f))
        })
        val result=BodyPhysicsConstraintSolver.solve(edited,deltaSeconds=1f/60f)
        val afterLengths=result.rig.bones.map { bone ->
            kotlin.math.sqrt((bone.tail.x-bone.head.x)*(bone.tail.x-bone.head.x)+
                (bone.tail.y-bone.head.y)*(bone.tail.y-bone.head.y)+
                (bone.tail.z-bone.head.z)*(bone.tail.z-bone.head.z))
        }
        beforeLengths.zip(afterLengths).forEach { (a,b)->assertEquals(a,b,1e-6f) }
        assertEquals(source.vertexWeights,result.rig.vertexWeights)
        assertEquals(source.bindVertexCount,result.rig.bindVertexCount)
    }

    @Test fun sceneRunsConstraintsAfterAnimationAndAllowsManualPoseCorrection() {
        val scene=GameObjectScene()
        val character=scene.create(GameObjectType.CHARACTER,"Physics Constraint Character")
        scene.setEditableMesh(character.id,MeshSculpting.createFromPrimitive(GameObjectType.CAPSULE))
        scene.generateAutoRig(character.id)
        val obj=scene.find(character.id)!!
        val elbow=obj.autoRig!!.bones.indexOfFirst { it.name=="Forearm_R" }
        obj.autoRig=obj.autoRig!!.copy(bones=obj.autoRig!!.bones.toMutableList().also {
            it[elbow]=it[elbow].copy(rotationDegrees=Float3(0f,0f,100f))
        })
        val immediate=scene.updateBodyPhysicsConstraints(character.id)
        assertEquals(8f,scene.find(character.id)!!.autoRig!!.bones[elbow].rotationDegrees.z,0.001f)
        assertTrue(immediate.constrainedJoints>0)
        scene.advanceRigAnimations(1f/60f)
        assertTrue(scene.find(character.id)!!.bodyPhysicsConstraintState!!.solverPasses>0)
    }

    @Test fun settingsAndConstraintMeasurementsPersistInSceneDocument() {
        val scene=GameObjectScene()
        val character=scene.create(GameObjectType.CHARACTER,"Persisted Physics Constraints")
        scene.setEditableMesh(character.id,MeshSculpting.createFromPrimitive(GameObjectType.CAPSULE))
        scene.generateAutoRig(character.id)
        scene.setBodyPhysicsConstraintSettings(character.id,BodyPhysicsConstraintSettings(
            angularStiffness=175f,angularDamping=21f,maximumAngularSpeedDegrees=720f
        ))
        scene.updateBodyPhysicsConstraints(character.id)
        val restored=Json.decodeFromString<GameObjectSceneDocument>(
            Json.encodeToString(GameObjectSceneDocument.serializer(),scene.document())
        ).objects.single()
        assertEquals(175f,restored.bodyPhysicsConstraintSettings!!.angularStiffness,0f)
        assertEquals(21f,restored.bodyPhysicsConstraintSettings!!.angularDamping,0f)
        assertTrue(restored.bodyPhysicsConstraintState!!.initialized)
    }

    @Test fun disabledConstraintsDoNotModifyTheAnimatedPose() {
        val source=rig()
        val edited=source.copy(bones=source.bones.mapIndexed { index,bone ->
            bone.copy(rotationDegrees=Float3(index*15f,index*(-12f),index*18f))
        })
        val result=BodyPhysicsConstraintSolver.solve(
            edited,BodyPhysicsConstraintSettings(enabled=false),deltaSeconds=1f/60f
        )
        assertEquals(edited.bones,result.rig.bones)
        assertFalse(result.state.initialized)
    }
}
