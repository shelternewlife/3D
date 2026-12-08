package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class HandWeaponAnimationTest {
    @Test fun characterRigAddsThirtyRealFingerBonesAndSkinnedFingerGeometry() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER,"Finger Rig")
        scene.setEditableMesh(character.id,MeshSculpting.createFromPrimitive(character.mesh!!.primitive))
        val originalVertexCount = character.editableMesh!!.vertices.size
        val rig = scene.generateAutoRig(character.id)

        assertEquals(30,HandWeaponAnimation.fingerBoneNames(rig).size)
        assertEquals(15,HandWeaponAnimation.fingerBoneNames(rig,"L").size)
        assertEquals(15,HandWeaponAnimation.fingerBoneNames(rig,"R").size)
        assertTrue(character.editableMesh!!.vertices.size > originalVertexCount)
        assertEquals(character.editableMesh!!.vertices.size,rig.bindVertexCount)
        assertTrue(rig.vertexWeights.all { weights ->
            kotlin.math.abs(weights.sumOf { it.weight.toDouble() }-1.0) < 0.002
        })

        val indexFinger = rig.bones.indexOfFirst { it.name == "Finger_Index_1_R" }
        val posed = AutoRigging.setBoneRotation(rig,indexFinger,Float3(0f,0f,-45f))
        val deformed = AutoRigging.deform(character.editableMesh!!,posed)
        assertNotEquals(character.editableMesh!!.vertices,deformed.vertices)
    }

    @Test fun regeneratingOrRemovingRigDoesNotDuplicateProceduralFingerMeshes() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER,"Regeneration Test")
        scene.setEditableMesh(character.id,MeshSculpting.createFromPrimitive(character.mesh!!.primitive))
        val originalVertices = character.editableMesh!!.vertices.size
        scene.generateAutoRig(character.id)
        val firstCount = character.editableMesh!!.vertices.size
        scene.generateAutoRig(character.id)
        assertEquals(firstCount,character.editableMesh!!.vertices.size)
        scene.removeAutoRig(character.id)
        assertEquals(originalVertices,character.editableMesh!!.vertices.size)
        assertNull(character.autoRig)
    }

    @Test fun weaponReloadStartsARealTimedArmAndFingerAnimation() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER,"Reloading Character")
        scene.generateAutoRig(character.id)
        val definition = WeaponCatalog.find("rifle")!!
        scene.createWeapon(character.id,definition)
        var state = WeaponSystem.equip(WeaponBattleState(),"rifle-instance",character.id,definition)
        val instance = state.weapons.getValue("rifle-instance")
        state = state.copy(weapons = state.weapons + ("rifle-instance" to instance.copy(
            magazineAmmo = definition.magazineCapacity-1
        )))

        val operation = WeaponSystem.reload(scene,state,"rifle-instance")
        assertTrue(operation.events.any { it.type == WeaponEventType.RELOADING })
        val animation = scene.find(character.id)!!.rigAnimation!!
        assertTrue(animation.playing)
        assertTrue(animation.activeClip!!.startsWith("Reload_"))
        val clip = animation.clips.first { it.name == animation.activeClip }
        assertEquals(definition.reloadSeconds,clip.durationSeconds,0.0001f)
        assertTrue(clip.tracks.any { it.boneName == "UpperArm_L" })
        assertTrue(clip.tracks.any { it.boneName == "Finger_Index_2_L" })
        assertTrue(clip.tracks.any { it.boneName == "Finger_Index_2_R" })

        val leftFinger = scene.find(character.id)!!.autoRig!!.bones.indexOfFirst { it.name == "Finger_Index_2_L" }
        scene.advanceRigAnimations(definition.reloadSeconds*0.4f)
        val animatedRig = scene.find(character.id)!!.autoRig!!
        assertTrue(animatedRig.bones[leftFinger].rotationDegrees.z < -20f)
    }

    @Test fun reloadAnimationRejectsMissingWeaponAttachmentAndInvalidDuration() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER,"No Weapon")
        scene.generateAutoRig(character.id)
        assertTrue(runCatching {
            scene.playWeaponReloadAnimation(character.id,"unattached",1.5f)
        }.isFailure)
        assertTrue(runCatching {
            HandWeaponAnimation.createReloadClip(character.autoRig!!,0f)
        }.isFailure)
    }
}
