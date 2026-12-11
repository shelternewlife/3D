package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class EnvironmentDestructionSystemTest {
    private fun building(scene: GameObjectScene): Pair<GameObject, GameObject> {
        val root = scene.create(GameObjectType.EMPTY_PARENT, "House")
        val wall = scene.create(GameObjectType.CUBE, "Wall", root.id)
        wall.transform = ObjectTransform(Float3(0f, 2f, 0f), scale = Float3(4f, 2f, 0.2f))
        wall.material = MaterialComponent(Float3(0.5f, 0.4f, 0.3f))
        wall.collider = ColliderComponent(ColliderShape.BOX)
        val roof = scene.create(GameObjectType.CUBE, "Roof", root.id)
        roof.transform = ObjectTransform(Float3(0f, 4f, 0f), scale = Float3(4f, 0.2f, 4f))
        roof.collider = ColliderComponent(ColliderShape.BOX)
        return root to wall
    }

    @Test fun damageAndDestructionDisableScenePartsAndCreatePhysicalRubble() {
        val scene = GameObjectScene()
        val (root, wall) = building(scene)
        val system = EnvironmentDestructionSystem()
        system.register(scene, "house", root.id, DestructibleEnvironmentKind.BUILDING, 100f)
        assertEquals(75f, system.applyDamage(scene, "house", 25f).structure.health)
        val result = system.applyDamage(scene, "house", 75f)
        assertTrue(result.destroyedNow)
        assertFalse(wall.active)
        assertFalse(wall.collider!!.enabled)
        assertTrue(result.debrisCreated.isNotEmpty())
        assertTrue(result.debrisCreated.all { scene.find(it)?.rigidBody != null })
    }

    @Test fun rebuildRestoresOriginalPartsAndRemovesRubble() {
        val scene = GameObjectScene()
        val (root, wall) = building(scene)
        val system = EnvironmentDestructionSystem()
        system.register(scene, "house", root.id, DestructibleEnvironmentKind.BUILDING, 100f)
        system.applyDamage(scene, "house", 100f)
        val rubble = system.structure("house")!!.debrisObjectIds
        val rebuilt = system.rebuild(scene, "house")
        assertFalse(rebuilt.destroyed)
        assertEquals(100f, rebuilt.health)
        assertTrue(wall.active)
        assertTrue(wall.collider!!.enabled)
        assertTrue(rubble.none { scene.find(it) != null })
    }

    @Test fun repairOnlyWorksBeforeCompleteDestruction() {
        val scene = GameObjectScene()
        val (root, _) = building(scene)
        val system = EnvironmentDestructionSystem()
        system.register(scene, "house", root.id, DestructibleEnvironmentKind.BUILDING, 100f)
        system.applyDamage(scene, "house", 40f)
        assertEquals(80f, system.repair("house", 20f).health)
        system.applyDamage(scene, "house", 100f)
        try { system.repair("house", 10f); fail("Destroyed structure must be rebuilt.") }
        catch (_: IllegalStateException) { }
    }

    @Test fun snapshotRestoresTrackedHealthAndStructureState() {
        val scene = GameObjectScene()
        val (root, _) = building(scene)
        val system = EnvironmentDestructionSystem()
        system.register(scene, "house", root.id, DestructibleEnvironmentKind.BUILDING, 100f)
        system.applyDamage(scene, "house", 35f)
        assertEquals(system.snapshot(), EnvironmentDestructionSystem(system.snapshot()).snapshot())
    }
}
