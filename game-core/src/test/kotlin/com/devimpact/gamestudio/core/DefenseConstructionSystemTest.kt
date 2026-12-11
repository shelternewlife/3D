package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class DefenseConstructionSystemTest {
    @Test fun buildsBaseWithRenderableCollidableWallsGateAndTowers() {
        val scene = GameObjectScene()
        val base = DefenseConstructionSystem.buildBase(scene, DefenseBaseConfig(width = 30f, depth = 24f))
        assertNotNull(scene.find(base.rootObjectId))
        assertEquals(5, base.structures.count { it.kind == DefenseStructureKind.WALL })
        assertEquals(1, base.structures.count { it.kind == DefenseStructureKind.GATE })
        assertEquals(4, base.structures.count { it.kind == DefenseStructureKind.WATCHTOWER })
        assertTrue(base.structures.flatMap { it.objectIds }.map { scene.find(it)!! }
            .all { it.mesh != null && it.meshRenderer?.enabled == true && it.collider?.enabled == true })
    }

    @Test fun gateOpenAndCloseUpdatesBlockingCollider() {
        val scene = GameObjectScene()
        val base = DefenseConstructionSystem.buildBase(scene)
        val opened = DefenseConstructionSystem.setGateOpen(scene, base, true)
        val gate = opened.structures.single { it.kind == DefenseStructureKind.GATE }
        assertTrue(gate.gateOpen)
        assertFalse(scene.find(gate.objectIds.single())!!.collider!!.enabled)
        val closed = DefenseConstructionSystem.setGateOpen(scene, opened, false)
        assertFalse(closed.structures.single { it.kind == DefenseStructureKind.GATE }.gateOpen)
        assertTrue(scene.find(gate.objectIds.single())!!.collider!!.enabled)
    }

    @Test fun damageDestroysCollisionAndRepairRestoresStructure() {
        val scene = GameObjectScene()
        val base = DefenseConstructionSystem.buildBase(scene)
        val wall = base.structures.first { it.kind == DefenseStructureKind.WALL }
        val damaged = DefenseConstructionSystem.applyDamage(scene, base, wall.id, wall.maxHealth)
        assertTrue(damaged.structures.first { it.id == wall.id }.destroyed)
        assertFalse(scene.find(wall.objectIds.single())!!.active)
        val repaired = DefenseConstructionSystem.repair(scene, damaged, wall.id, wall.maxHealth / 2f)
        assertEquals(wall.maxHealth / 2f, repaired.structures.first { it.id == wall.id }.health, 0.001f)
        assertTrue(scene.find(wall.objectIds.single())!!.active)
        assertTrue(scene.find(wall.objectIds.single())!!.collider!!.enabled)
    }

    @Test fun bunkerAndBarricadeAreActualSceneObjects() {
        val scene = GameObjectScene()
        val base = DefenseConstructionSystem.buildBase(scene)
        val withBunker = DefenseConstructionSystem.addBunker(scene, base, Float3(0f, 0f, 0f))
        val complete = DefenseConstructionSystem.addBarricade(scene, withBunker, Float3(4f, 0f, 3f))
        assertEquals(1, complete.structures.count { it.kind == DefenseStructureKind.BUNKER })
        assertEquals(1, complete.structures.count { it.kind == DefenseStructureKind.BARRICADE })
        assertTrue(complete.structures.single { it.kind == DefenseStructureKind.BUNKER }.objectIds.size >= 5)
    }


    @Test fun fenceAndDoorAreRealCollidableObjectsAndDoorOperates() {
        val scene = GameObjectScene()
        val base = DefenseConstructionSystem.buildBase(scene)
        val fenced = DefenseConstructionSystem.addFence(scene, base, Float3(-5f, 0f, 0f), Float3(5f, 0f, 0f))
        val withDoor = DefenseConstructionSystem.addDoor(scene, fenced, Float3(0f, 0f, 2f))
        val door = withDoor.structures.single { it.kind == DefenseStructureKind.DOOR }
        assertTrue(door.objectIds.map { scene.find(it)!! }.all { it.mesh != null && it.collider?.enabled == true })
        val opened = DefenseConstructionSystem.setDoorOpen(scene, withDoor, door.id, true)
        assertTrue(opened.structures.single { it.id == door.id }.gateOpen)
        assertFalse(scene.find(door.objectIds.single())!!.collider!!.enabled)
        val closed = DefenseConstructionSystem.setDoorOpen(scene, opened, door.id, false)
        assertTrue(scene.find(door.objectIds.single())!!.collider!!.enabled)
        assertTrue(closed.structures.any { it.kind == DefenseStructureKind.FENCE })
    }

    @Test fun destroyedWallSpawnsPhysicsDebrisAndCanBeRepaired() {
        val scene = GameObjectScene()
        val base = DefenseConstructionSystem.buildBase(scene)
        val wall = base.structures.first { it.kind == DefenseStructureKind.WALL }
        val before = scene.all().size
        val destroyed = DefenseConstructionSystem.applyDamage(scene, base, wall.id, wall.maxHealth)
        assertTrue(scene.all().size > before)
        val debris = scene.all().filter { it.name.endsWith("-debris") }
        assertTrue(debris.isNotEmpty())
        assertTrue(debris.all { it.rigidBody != null && it.collider?.enabled == true })
        val repaired = DefenseConstructionSystem.repair(scene, destroyed, wall.id, wall.maxHealth)
        assertEquals(wall.maxHealth, repaired.structures.first { it.id == wall.id }.health, 0.001f)
        assertTrue(scene.find(wall.objectIds.single())!!.active)
    }

    @Test fun trenchAndGuardPostAreRealCollidableStructures() {
        val scene = GameObjectScene()
        val base = DefenseConstructionSystem.buildBase(scene)
        val trenchBase = DefenseConstructionSystem.addTrench(scene, base, Float3(0f, 0f, 0f))
        val complete = DefenseConstructionSystem.addGuardPost(scene, trenchBase, Float3(8f, 0f, 0f))
        val trench = complete.structures.single { it.kind == DefenseStructureKind.TRENCH }
        val post = complete.structures.single { it.kind == DefenseStructureKind.GUARD_POST }
        assertTrue(trench.objectIds.size >= 5)
        assertTrue(post.objectIds.size >= 9)
        assertTrue((trench.objectIds + post.objectIds).map { scene.find(it)!! }
            .all { it.mesh != null && it.collider?.enabled == true })
    }

    @Test fun baseStateAndScenePersist() {
        val scene = GameObjectScene()
        val base = DefenseConstructionSystem.buildBase(scene)
        val json = kotlinx.serialization.json.Json.encodeToString(DefenseBase.serializer(), base)
        assertEquals(base, kotlinx.serialization.json.Json.decodeFromString(DefenseBase.serializer(), json))
        val dir = java.nio.file.Files.createTempDirectory("defense-base").toFile()
        try {
            GameObjectSceneStore.save(dir, scene)
            val loaded = GameObjectSceneStore.load(dir)
            assertEquals(scene.all().size, loaded.all().size)
            assertTrue(loaded.all().filter { it.parentId != null }.all { it.collider != null })
        } finally { dir.deleteRecursively() }
    }
}
