package com.devimpact.gamestudio.core

import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class RigAnimationTest {
    private fun riggedScene(): Pair<GameObjectScene, String> {
        val scene = GameObjectScene()
        val obj = scene.create(GameObjectType.CUBE)
        scene.setEditableMesh(obj.id, MeshSculpting.createFromPrimitive(GameObjectType.CUBE))
        scene.generateAutoRig(obj.id)
        return scene to obj.id
    }

    @Test fun recordsAllBonePosesAndSamplesBetweenFrames() {
        val (scene, id) = riggedScene()
        val rig = scene.find(id)!!.autoRig!!
        val arm = rig.bones.indexOfFirst { it.name == "UpperArm_L" }
        scene.setBoneRotation(id, arm, Float3(0f, 0f, 25f))
        val clip = scene.createRigAnimationClip(id, "Reach", 1f, 30)
        assertEquals(rig.bones.size, clip.tracks.size)
        scene.recordRigAnimationKeyframe(id, "Reach", 0.5f)
        val updated = scene.find(id)!!.rigAnimation!!.clips.single()
        val track = updated.tracks.first { it.boneName == "UpperArm_L" }
        assertEquals(2, track.keyframes.size)
        assertEquals(12.5f, RigAnimation.sample(track, 0.25f).z, 0.001f)
    }

    @Test fun playbackAppliesJointLimitsAndCanBlendFromCurrentPose() {
        val (scene, id) = riggedScene()
        val rig = scene.find(id)!!.autoRig!!
        val elbow = rig.bones.indexOfFirst { it.name == "Forearm_L" }
        scene.createRigAnimationClip(id, "Elbow", 1f)
        scene.setBoneRotation(id, elbow, Float3(0f, 0f, 0f))
        scene.recordRigAnimationKeyframe(id, "Elbow", 0f)
        scene.setBoneRotation(id, elbow, Float3(0f, 0f, 90f))
        scene.recordRigAnimationKeyframe(id, "Elbow", 1f)
        scene.setBoneRotation(id, elbow, Float3(0f, 0f, -40f))
        scene.playRigAnimation(id, "Elbow", transitionSeconds = 0.5f, loop = false)
        scene.advanceRigAnimations(0.25f)
        val halfway = scene.find(id)!!.autoRig!!.bones[elbow].rotationDegrees.z
        assertTrue("Transition should blend from the live pose", halfway < -10f && halfway > -40f)
        scene.advanceRigAnimations(0.75f)
        val final = scene.find(id)!!.autoRig!!.bones[elbow].rotationDegrees.z
        assertEquals(8f, final, 0.001f)
        assertFalse(scene.find(id)!!.rigAnimation!!.playing)
    }

    @Test fun pauseAndLoopPlaybackRetainClipTimeAndPersist() {
        val (scene, id) = riggedScene()
        scene.createRigAnimationClip(id, "Loop", 2f)
        scene.playRigAnimation(id, "Loop", loop = true, speed = 2f)
        scene.advanceRigAnimations(0.75f)
        assertEquals(1.5f, scene.find(id)!!.rigAnimation!!.playbackTimeSeconds, 0.001f)
        scene.pauseRigAnimation(id)
        scene.advanceRigAnimations(0.5f)
        assertEquals(1.5f, scene.find(id)!!.rigAnimation!!.playbackTimeSeconds, 0.001f)
        val json = Json { }
        val encoded = json.encodeToString(scene.document())
        val restored = GameObjectScene(json.decodeFromString<GameObjectSceneDocument>(encoded))
        assertEquals("Loop", restored.find(id)!!.rigAnimation!!.activeClip)
        assertEquals(1.5f, restored.find(id)!!.rigAnimation!!.playbackTimeSeconds, 0.001f)
    }

    @Test fun interpolationUsesShortestAngularPath() {
        val track = BoneAnimationTrack("Head", listOf(
            BoneAnimationKeyframe(0f, Float3(0f, 0f, 170f)),
            BoneAnimationKeyframe(1f, Float3(0f, 0f, -170f))
        ))
        val middle = RigAnimation.sample(track, 0.5f)
        assertEquals(180f, kotlin.math.abs(middle.z), 0.001f)
    }
}
