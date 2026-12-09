package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class DoorWindowToolSystemTest {
    private fun character(scene: GameObjectScene, position: Float3 = Float3()): GameObject {
        val c = scene.create(GameObjectType.CHARACTER, "Player")
        c.transform = ObjectTransform(position = position)
        return c
    }

    @Test fun doorOpensAroundHingeAndCloses() {
        val scene = GameObjectScene()
        val player = character(scene)
        val system = DoorWindowToolSystem()
        val door = system.createDoor(scene, "front", Float3(1f, 0f, 0f))
        assertTrue(system.interact(scene, player.id, "front").success)
        assertEquals(95f, scene.find(door.pivotObjectId)!!.transform.rotationDegrees.y)
        assertTrue(system.openable("front")!!.open)
        system.interact(scene, player.id, "front")
        assertEquals(0f, scene.find(door.pivotObjectId)!!.transform.rotationDegrees.y)
        assertFalse(system.openable("front")!!.open)
    }

    @Test fun lockedWindowRequiresMatchingKey() {
        val scene = GameObjectScene()
        val player = character(scene)
        val system = DoorWindowToolSystem()
        system.createWindow(scene, "kitchen", Float3(1f, 0f, 0f), locked = true)
        assertFalse(system.interact(scene, player.id, "kitchen", "house-key").success)
        system.giveKey(player.id, "house-key")
        assertTrue(system.interact(scene, player.id, "kitchen", "house-key").success)
        assertTrue(system.openable("kitchen")!!.open)
        assertFalse(system.openable("kitchen")!!.locked)
    }

    @Test fun interactionRequiresProximity() {
        val scene = GameObjectScene()
        val player = character(scene, Float3(20f, 0f, 0f))
        val system = DoorWindowToolSystem()
        system.createDoor(scene, "remote", Float3())
        try { system.interact(scene, player.id, "remote"); fail("Distance check expected.") }
        catch (_: IllegalArgumentException) { }
    }

    @Test fun equippedAxeDamagesNearbyTreeAndConsumesDurability() {
        val scene = GameObjectScene()
        val player = character(scene)
        val tree = scene.create(GameObjectType.CUBE, "Tree")
        tree.transform = ObjectTransform(position = Float3(1f, 0f, 0f))
        val destruction = EnvironmentDestructionSystem()
        destruction.register(scene, "tree", tree.id, DestructibleEnvironmentKind.TREE, 100f)
        val system = DoorWindowToolSystem()
        system.giveTool(player.id, GatheringTool.AXE, durabilityPerTool = 10f)
        system.equip(player.id, GatheringTool.AXE)
        val result = system.useTool(scene, player.id, "tree", destruction)
        assertEquals(76f, result.structure!!.health)
        assertEquals(9f, result.inventory!!.tools.single().durabilityPerTool)
        assertEquals(GatheringTool.AXE, result.inventory!!.equipped)
    }

    @Test fun snapshotKeepsOpenStateAndTools() {
        val scene = GameObjectScene()
        val player = character(scene)
        val system = DoorWindowToolSystem()
        system.createDoor(scene, "door", Float3())
        system.giveTool(player.id, GatheringTool.PICKAXE)
        system.equip(player.id, GatheringTool.PICKAXE)
        system.interact(scene, player.id, "door")
        assertEquals(system.snapshot(), DoorWindowToolSystem(system.snapshot()).snapshot())
    }
}
