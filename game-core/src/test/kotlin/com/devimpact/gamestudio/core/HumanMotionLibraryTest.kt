package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class HumanMotionLibraryTest {
    private fun riggedScene(): Pair<GameObjectScene, String> {
        val scene = GameObjectScene()
        val obj = scene.create(GameObjectType.CUBE)
        scene.setEditableMesh(obj.id, MeshSculpting.createFromPrimitive(GameObjectType.CUBE))
        scene.generateAutoRig(obj.id)
        return scene to obj.id
    }

    @Test fun catalogContainsUsableHumanMotionAssets() {
        val assets = HumanMotionLibrary.catalog()
        assertTrue(assets.size >= 10)
        assertEquals(assets.size, assets.map { it.id }.distinct().size)
        assertTrue(assets.all { it.durationSeconds > 0f && it.framesPerSecond in 1..240 })
        assertNotNull(HumanMotionLibrary.find("walk_forward"))
        assertNotNull(HumanMotionLibrary.find("Wave Hello"))
    }

    @Test fun importingMotionCreatesFullSkeletalTracksAndPlaybackChangesPose() {
        val (scene, id) = riggedScene()
        val clip = scene.addHumanMotionClip(id, "walk_forward")
        val rig = scene.find(id)!!.autoRig!!
        assertEquals(rig.bones.size, clip.tracks.size)
        assertTrue(clip.tracks.all { it.keyframes.size >= 4 })
        val armIndex = rig.bones.indexOfFirst { it.name == "UpperArm_L" }
        val original = rig.bones[armIndex].rotationDegrees
        scene.playRigAnimation(id, clip.name, loop = true)
        scene.advanceRigAnimations(0.1f)
        val animated = scene.find(id)!!.autoRig!!.bones[armIndex].rotationDegrees
        assertNotEquals(original, animated)
    }

    @Test fun locomotionInstallCreatesFourClipsAndConnectsStateMachine() {
        val (scene, id) = riggedScene()
        val machine = scene.installHumanLocomotionSet(id)
        val objectAfter = scene.find(id)!!
        assertEquals(4, machine.states.size)
        assertEquals(setOf("Idle", "Walk", "Run", "Jump"), machine.states.map { it.name }.toSet())
        assertEquals(4, objectAfter.rigAnimation!!.clips.size)
        assertEquals("Idle Relaxed", objectAfter.rigAnimation!!.activeClip)
        assertEquals(8, machine.transitions.size)
    }

    @Test fun installedMotionAndStateMachineSurviveSceneSerialization() {
        val (scene, id) = riggedScene()
        scene.installHumanLocomotionSet(id)
        val json = kotlinx.serialization.json.Json
        val encoded = json.encodeToString(GameObjectSceneDocument.serializer(), scene.document())
        val decoded = json.decodeFromString(GameObjectSceneDocument.serializer(), encoded)
        val restored = GameObjectScene(decoded).find(id)!!
        assertEquals(4, restored.rigAnimation!!.clips.size)
        assertEquals(4, restored.animationStateMachine!!.states.size)
        assertTrue(restored.rigAnimation!!.clips.any { it.name == "Walk Forward" })
    }

    @Test fun unknownMotionAndNonHumanoidRigAreRejected() {
        val rig = AutoRigging.generate(MeshSculpting.createFromPrimitive(GameObjectType.CUBE))
        assertThrows(IllegalStateException::class.java) {
            HumanMotionLibrary.createClip(rig, "not_a_real_motion")
        }
        val genericRig = AutoRigComponent(
            bones = listOf(
                BonePose("BoneA", -1, Float3(0f, 0f, 0f), Float3(0f, 0.2f, 0f)),
                BonePose("BoneB", 0, Float3(0f, 0.2f, 0f), Float3(0f, 0.4f, 0f)),
                BonePose("BoneC", 1, Float3(0f, 0.4f, 0f), Float3(0f, 0.6f, 0f)),
                BonePose("BoneD", 2, Float3(0f, 0.6f, 0f), Float3(0f, 0.8f, 0f)),
                BonePose("BoneE", 3, Float3(0f, 0.8f, 0f), Float3(0f, 1f, 0f))
            ),
            vertexWeights = List(4) { listOf(VertexBoneWeight(0, 1f)) },
            bindVertexCount = 4
        )
        assertThrows(IllegalArgumentException::class.java) {
            HumanMotionLibrary.createClip(genericRig, "walk_forward")
        }
    }
}
