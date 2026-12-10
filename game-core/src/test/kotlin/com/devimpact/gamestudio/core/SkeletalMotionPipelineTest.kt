package com.devimpact.gamestudio.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class SkeletalMotionPipelineTest {
    private fun rig(): AutoRigComponent {
        val mesh=MeshSculpting.createFromPrimitive(GameObjectType.CAPSULE)
        return AutoRigging.generate(mesh)
    }

    @Test fun captureExportsImportsAndRetargetsRecordedJointMotion() {
        val rig=rig()
        val recorder=MotionCaptureRecorder3D(30)
        recorder.start("Walk Capture")
        val moving=AutoRigging.setBoneRotation(rig,rig.bones.indexOfFirst { it.name=="UpperArm_L" },Float3(0f,0f,25f))
        recorder.record(1f/30f,moving,Float3(0.1f,0f,0f))
        recorder.record(1f/30f,rig,Float3(0.2f,0f,0f))
        val clip=recorder.finish()
        val encoded=MotionCaptureCodec3D.exportJson(clip)
        val decoded=MotionCaptureCodec3D.importJson(encoded)
        assertEquals(clip.frames.size,decoded.frames.size)
        val mapped=MotionRetargeter3D.retarget(decoded,rig,MotionRetargetProfile3D(
            mapOf("UpperArm_L" to "UpperArm_L","Forearm_L" to "Forearm_L")
        ))
        assertEquals(2,mapped.tracks.size)
    }

    @Test fun controllerBlendsTransitionsAndAppliesFullBodyPose() {
        val rig=rig()
        val clip=HumanMotionLibrary.createClip(rig,"walk_forward")
        val controller=SkeletalMotionController3D(rig,0.1f)
        controller.addClip(clip)
        controller.play(clip.name)
        val first=controller.update(0.05f)
        val second=controller.update(0.08f)
        assertEquals(clip.name,controller.activeClipName())
        assertNotEquals(first.bones,second.bones)
    }

    @Test fun handsAndFeetUseConnectedIkChains() {
        val rig=rig()
        val controller=SkeletalMotionController3D(rig)
        val handIndex=rig.bones.indexOfFirst { it.name=="Hand_R" }
        val hand=AutoRigging.posedTail(rig,handIndex)
        val movedHand=controller.solveHand("R",Float3(hand.x+0.04f,hand.y+0.02f,hand.z))
        assertTrue(movedHand.bones[rig.bones.indexOfFirst { it.name=="UpperArm_R"}].rotationDegrees!=Float3())
        val footIndex=rig.bones.indexOfFirst { it.name=="Foot_L" }
        val foot=AutoRigging.posedTail(rig,footIndex)
        val grounded=controller.solveFoot("L",Float3(foot.x,foot.y+0.03f,foot.z))
        val thighRotation=grounded.bones[rig.bones.indexOfFirst { it.name=="Thigh_L"}].rotationDegrees\n        assertTrue(listOf(thighRotation.x,thighRotation.y,thighRotation.z).all { it.isFinite() })
    }

    @Test fun surfaceGroundingSamplesBothFeetAndAdjustsTargets() {
        val rig=rig()
        val controller=SkeletalMotionController3D(rig)
        var samples=0
        val result=controller.groundFeet({ point ->
            samples++
            MotionSurfaceSample3D(Float3(point.x,point.y+0.04f,point.z),Float3(0f,1f,0f),"ground")
        })
        assertEquals(2,samples)
        assertTrue(result.bones.isNotEmpty())
    }

    @Test fun captureSmoothingAndResamplingProduceOrderedFrames() {
        val rig=rig()
        val recorder=MotionCaptureRecorder3D(24)
        recorder.start("Filtered")
        repeat(12) { i ->
            val pose=AutoRigging.setBoneRotation(rig,7,Float3(0f,0f,i*2f))
            recorder.record(1f/24f,pose)
        }
        val clip=recorder.finish()
        val smoothed=MotionCaptureCodec3D.smooth(clip,2)
        val resampled=MotionCaptureCodec3D.resample(smoothed,48)
        assertTrue(resampled.framesPerSecond==48)
        assertTrue(resampled.frames.zipWithNext().all { it.first.timeSeconds<it.second.timeSeconds })
    }
}
