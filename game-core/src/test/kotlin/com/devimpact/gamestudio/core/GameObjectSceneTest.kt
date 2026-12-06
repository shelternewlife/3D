package com.devimpact.gamestudio.core

import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class GameObjectSceneTest {
    @Test fun createsEveryRequestedObjectWithItsRequiredComponent() {
        val scene = GameObjectScene()
        val types = listOf(
            GameObjectType.EMPTY, GameObjectType.CUBE, GameObjectType.SPHERE,
            GameObjectType.PLANE, GameObjectType.CYLINDER, GameObjectType.CAPSULE,
            GameObjectType.CAMERA, GameObjectType.LIGHT, GameObjectType.TERRAIN,
            GameObjectType.CHARACTER, GameObjectType.PARTICLE_SYSTEM, GameObjectType.EMPTY_PARENT
        )
        val created = types.map { scene.create(it) }
        assertEquals(types.toSet(), created.map { it.type }.toSet())
        assertNotNull(created.first { it.type == GameObjectType.CUBE }.mesh)
        assertNotNull(created.first { it.type == GameObjectType.CAMERA }.camera)
        assertNotNull(created.first { it.type == GameObjectType.LIGHT }.light)
        assertNotNull(created.first { it.type == GameObjectType.TERRAIN }.terrain)
        assertNotNull(created.first { it.type == GameObjectType.CHARACTER }.character)
        assertNotNull(created.first { it.type == GameObjectType.PARTICLE_SYSTEM }.particleSystem)
    }

    @Test fun parentingRejectsCyclesAndRemovingParentRemovesItsSubtree() {
        val scene = GameObjectScene()
        val parent = scene.create(GameObjectType.EMPTY_PARENT)
        val child = scene.create(GameObjectType.CUBE, parentId = parent.id)
        val grandchild = scene.create(GameObjectType.SPHERE, parentId = child.id)
        try {
            scene.setParent(parent.id, grandchild.id)
            fail("A cycle must be rejected.")
        } catch (_: IllegalArgumentException) { }
        assertTrue(scene.remove(parent.id))
        assertNull(scene.find(parent.id))
        assertNull(scene.find(child.id))
        assertNull(scene.find(grandchild.id))
    }

    @Test fun duplicateGetsANewIdentityAndKeepsItsParent() {
        val scene = GameObjectScene()
        val parent = scene.create(GameObjectType.EMPTY_PARENT)
        val child = scene.create(GameObjectType.CAPSULE, parentId = parent.id)
        val copy = scene.duplicate(child.id)
        assertNotEquals(child.id, copy.id)
        assertEquals(parent.id, copy.parentId)
        assertEquals("Capsule Copy", copy.name)
    }

    @Test fun characterControllerMovesJumpsAndReturnsToGround() {
        val controller = CharacterController3D(CharacterComponent(moveSpeed = 4f, jumpHeight = 1f, gravity = 10f))
        val moved = controller.move(1f, 0f, 0.5f)
        assertEquals(2f, moved.x, 0.0001f)
        assertTrue(controller.jump())
        assertFalse(controller.jump())
        repeat(80) { controller.update(0.05f) }
        val landed = controller.snapshot()
        assertEquals(0f, landed.position.y, 0.0001f)
        assertTrue(landed.grounded)
        assertEquals(2f, landed.position.x, 0.0001f)
        controller.reset()
        assertEquals(0f, controller.snapshot().position.x, 0.0001f)
    }

    @Test fun sceneStoreRoundTripsAllTypedComponents() {
        val directory = Files.createTempDirectory("devimpact-scene").toFile()
        try {
            val graph = GameObjectScene()
            graph.create(GameObjectType.CAMERA).also { camera ->
                graph.find(camera.id)!!.camera = camera.camera!!.copy(primary = true)
            }
            graph.create(GameObjectType.LIGHT)
            graph.create(GameObjectType.TERRAIN)
            graph.create(GameObjectType.CHARACTER)
            graph.create(GameObjectType.PARTICLE_SYSTEM)
            GameObjectSceneStore.save(directory, graph)
            val loaded = GameObjectSceneStore.load(directory)
            assertEquals(graph.all().map { it.type }, loaded.all().map { it.type })
            assertTrue(loaded.all().any { it.camera?.primary == true })
            assertNotNull(loaded.all().first { it.type == GameObjectType.PARTICLE_SYSTEM }.particleSystem)
        } finally {
            directory.deleteRecursively()
        }
    }
}
