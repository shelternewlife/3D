package com.devimpact.gamestudio.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessoryModelingTest {
    private fun riggedScene(): Pair<GameObjectScene, GameObject> {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "Accessory Test Character")
        scene.generateAutoRig(character.id)
        return scene to character
    }

    @Test
    fun everyAccessoryKindBuildsEditableGeometryAndUsesItsRequiredBone() {
        val (scene, character) = riggedScene()
        AccessoryKind.values().forEach { kind ->
            val accessory = scene.createAccessory(character.id, kind)
            assertNotNull(accessory.editableMesh)
            assertTrue(accessory.editableMesh!!.vertices.size >= 4)
            assertTrue(accessory.editableMesh!!.indices.size >= 6)
            assertTrue(accessory.editableMesh!!.indices.all { it in accessory.editableMesh!!.vertices.indices })
            assertEquals(kind, accessory.accessory!!.kind)
            assertEquals(character.id, accessory.parentId)
            assertEquals(character.id, accessory.accessory!!.characterId)
            assertTrue(character.autoRig!!.bones.any { it.name == accessory.accessory!!.boneName })
            assertNotNull(accessory.material)
            assertNotNull(accessory.meshRenderer)
        }
    }

    @Test
    fun accessoriesPersistWithTheirBoneAttachmentAndEditableMesh() {
        val (scene, character) = riggedScene()
        val accessory = scene.createAccessory(character.id, AccessoryKind.GLASSES)
        val restored = GameObjectScene(scene.document()).find(accessory.id)!!
        assertEquals(AccessoryKind.GLASSES, restored.accessory!!.kind)
        assertEquals("Head", restored.accessory!!.boneName)
        assertEquals(character.id, restored.accessory!!.characterId)
        assertEquals(accessory.editableMesh, restored.editableMesh)
    }

    @Test
    fun accessoryCanDetachAndReattachToAnotherCharacter() {
        val (scene, first) = riggedScene()
        val second = scene.create(GameObjectType.CHARACTER, "Second Character")
        scene.generateAutoRig(second.id)
        val accessory = scene.createAccessory(first.id, AccessoryKind.WATCH)

        scene.detachAccessory(accessory.id)
        assertNull(accessory.parentId)
        assertNull(accessory.accessory!!.characterId)
        assertNotNull(accessory.editableMesh)

        scene.attachAccessory(accessory.id, second.id, "Hand_R")
        assertEquals(second.id, accessory.parentId)
        assertEquals(second.id, accessory.accessory!!.characterId)
        assertEquals("Hand_R", accessory.accessory!!.boneName)
    }

    @Test
    fun attachmentOffsetsAreValidatedAndPersisted() {
        val (scene, character) = riggedScene()
        val accessory = scene.createAccessory(character.id, AccessoryKind.BACKPACK)
        val offset = Float3(.02f, .03f, -.04f)
        val rotation = Float3(5f, 10f, 15f)
        scene.setAccessoryAttachment(accessory.id, offset, rotation, "Hand_R")
        assertEquals(offset, accessory.accessory!!.offset)
        assertEquals(rotation, accessory.accessory!!.rotationDegrees)
        assertEquals("Hand_R", accessory.accessory!!.boneName)
        val failure = runCatching {
            scene.setAccessoryAttachment(accessory.id, Float3(Float.NaN, 0f, 0f))
        }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
    }


    @Test
    fun removingCharacterRigDetachesAccessoriesInsteadOfLeavingBrokenBoneReferences() {
        val (scene, character) = riggedScene()
        val accessory = scene.createAccessory(character.id, AccessoryKind.NECKLACE)
        scene.removeAutoRig(character.id)
        assertNull(character.autoRig)
        assertNull(accessory.parentId)
        assertNull(accessory.accessory!!.characterId)
        assertNotNull(accessory.editableMesh)
        assertEquals(accessory, GameObjectScene(scene.document()).find(accessory.id))
    }

    @Test
    fun accessoryCreationRejectsCharactersWithoutSkeletons() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "Unrigged")
        val failure = runCatching { scene.createAccessory(character.id, AccessoryKind.HAT) }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
    }
}
