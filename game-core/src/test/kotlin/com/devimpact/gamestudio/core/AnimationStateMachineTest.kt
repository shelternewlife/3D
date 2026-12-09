package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class AnimationStateMachineTest {
    private fun riggedScene(): Pair<GameObjectScene,String> {
        val scene = GameObjectScene()
        val obj = scene.create(GameObjectType.CUBE)
        scene.setEditableMesh(obj.id,MeshSculpting.createFromPrimitive(GameObjectType.CUBE))
        scene.generateAutoRig(obj.id)
        listOf("Idle","Walk","Run","Jump").forEach { name ->
            scene.createRigAnimationClip(obj.id,name,1f,30)
            val rig = scene.find(obj.id)!!.autoRig!!
            val index = rig.bones.indexOfFirst { it.name == "UpperArm_L" }
            scene.setBoneRotation(obj.id,index,Float3(0f,0f,when(name) {
                "Walk" -> 18f
                "Run" -> 35f
                "Jump" -> -25f
                else -> 0f
            }))
            scene.recordRigAnimationKeyframe(obj.id,name,0f)
            scene.setBoneRotation(obj.id,index,Float3(0f,0f,when(name) {
                "Walk" -> -18f
                "Run" -> -35f
                "Jump" -> 25f
                else -> 0f
            }))
            scene.recordRigAnimationKeyframe(obj.id,name,0.5f)
        }
        return scene to obj.id
    }

    @Test fun speedParameterTransitionsIdleWalkAndRun() {
        val (scene,id) = riggedScene()
        scene.createAnimationStateMachine(id,mapOf("Idle" to "Idle","Walk" to "Walk","Run" to "Run","Jump" to "Jump"))
        scene.setAnimationParameter(id,"speed",1f)
        scene.advanceRigAnimations(0.25f)
        assertEquals("Walk",scene.find(id)!!.animationStateMachine!!.currentState)
        assertEquals("Walk",scene.find(id)!!.rigAnimation!!.activeClip)
        scene.setAnimationParameter(id,"speed",5f)
        scene.advanceRigAnimations(0.25f)
        assertEquals("Run",scene.find(id)!!.animationStateMachine!!.currentState)
        assertEquals("Run",scene.find(id)!!.rigAnimation!!.activeClip)
    }

    @Test fun jumpTriggerAndGroundedConditionReturnToIdle() {
        val (scene,id) = riggedScene()
        scene.createAnimationStateMachine(id,mapOf("Idle" to "Idle","Walk" to "Walk","Run" to "Run","Jump" to "Jump"))
        scene.setAnimationParameter(id,"jump",1f)
        scene.advanceRigAnimations(0.1f)
        assertEquals("Jump",scene.find(id)!!.animationStateMachine!!.currentState)
        assertEquals(0f,scene.find(id)!!.animationStateMachine!!.parameters["jump"]!!,0.001f)
        scene.setAnimationParameter(id,"grounded",1f)
        scene.advanceRigAnimations(0.1f)
        assertEquals("Idle",scene.find(id)!!.animationStateMachine!!.currentState)
    }

    @Test fun animatedIkTargetsAreSolvedAfterClipPoseAndPersist() {
        val (scene,id) = riggedScene()
        scene.createAnimationStateMachine(id,mapOf("Idle" to "Idle","Walk" to "Walk","Run" to "Run","Jump" to "Jump"))
        val rig = scene.find(id)!!.autoRig!!
        val chain = listOf("Thigh_L","Shin_L","Foot_L")
        val endIndex = rig.bones.indexOfFirst { it.name == "Foot_L" }
        val original = AutoRigging.posedTail(rig,endIndex)
        val moved = Float3(original.x+0.06f,original.y+0.03f,original.z+0.04f)
        scene.addAnimatedIkBinding(id,chain,listOf(
            IkTargetKeyframe(0f,original),
            IkTargetKeyframe(0.5f,moved)
        ),48)
        scene.setAnimationParameter(id,"speed",1f)
        scene.advanceRigAnimations(0.5f)
        val result = AutoRigging.posedTail(scene.find(id)!!.autoRig!!,endIndex)
        assertTrue(kotlin.math.abs(result.x-original.x)+kotlin.math.abs(result.y-original.y)+kotlin.math.abs(result.z-original.z)>0.001f)
        val encoded = kotlinx.serialization.json.Json.encodeToString(GameObjectSceneDocument.serializer(),scene.document())
        val decoded = kotlinx.serialization.json.Json.decodeFromString(GameObjectSceneDocument.serializer(),encoded)
        assertEquals(1,decoded.objects.single { it.id == id }.animationStateMachine!!.ikBindings.size)
    }

    @Test fun maskedAnimationLayerBlendsOnlySelectedLimbBones() {
        val (scene,id) = riggedScene()
        scene.createAnimationStateMachine(id,mapOf("Idle" to "Idle","Walk" to "Walk","Run" to "Run","Jump" to "Jump"))
        val rig = scene.find(id)!!.autoRig!!
        val arm = rig.bones.indexOfFirst { it.name == "UpperArm_L" }
        val leg = rig.bones.indexOfFirst { it.name == "Thigh_L" }
        scene.addAnimationBlendLayer(id,AnimationBlendLayer("LeftArm","Walk",listOf("UpperArm_L"),1f))
        scene.advanceRigAnimations(0.1f)
        val posed = scene.find(id)!!.autoRig!!
        assertTrue(kotlin.math.abs(posed.bones[arm].rotationDegrees.z) > 0.1f)
        assertEquals(0f,posed.bones[leg].rotationDegrees.z,0.001f)
        scene.setAnimationBlendLayerWeight(id,"LeftArm",0f)
        assertEquals(0f,scene.find(id)!!.animationStateMachine!!.layers.single().weight,0.001f)
    }

    @Test fun stateMachineAndParametersSurviveSceneSerialization() {
        val (scene,id) = riggedScene()
        scene.createAnimationStateMachine(id,mapOf("Idle" to "Idle","Walk" to "Walk","Run" to "Run","Jump" to "Jump"))
        scene.setAnimationParameter(id,"speed",3.25f)
        val json = kotlinx.serialization.json.Json
        val encoded = json.encodeToString(GameObjectSceneDocument.serializer(),scene.document())
        val restored = GameObjectScene(json.decodeFromString(GameObjectSceneDocument.serializer(),encoded))
        val machine = restored.find(id)!!.animationStateMachine!!
        assertEquals("Idle",machine.currentState)
        assertEquals(3.25f,machine.parameters["speed"]!!,0.001f)
        assertEquals(8,machine.transitions.size)
    }
}
