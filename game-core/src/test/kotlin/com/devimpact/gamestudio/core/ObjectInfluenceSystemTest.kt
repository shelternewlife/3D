package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class ObjectInfluenceSystemTest {
    private fun bodyScene(distance: Float = 4f): Pair<GameObjectScene, Pair<GameObject, GameObject>> {
        val scene = GameObjectScene()
        val first = scene.create(GameObjectType.SPHERE, "First")
        val second = scene.create(GameObjectType.SPHERE, "Second")
        first.transform = first.transform.copy(position = Float3(0f, 0f, 0f))
        second.transform = second.transform.copy(position = Float3(distance, 0f, 0f))
        first.rigidBody = RigidBodyComponent(useGravity = false, linearDamping = 0f)
        second.rigidBody = RigidBodyComponent(useGravity = false, linearDamping = 0f)
        return scene to (first to second)
    }

    @Test fun attractionAcceleratesBothObjectsTowardsEachOther() {
        val (scene, pair) = bodyScene()
        val system = ObjectInfluenceSystem()
        system.addRule(ObjectInfluenceRule("gravity-link", pair.first.id, pair.second.id,
            ObjectInfluenceMode.ATTRACT, strength = 80f, range = 10f))
        val result = system.advance(scene, 0.1f)
        assertEquals(1, result.totalInteractions)
        assertTrue(pair.first.rigidBody!!.linearVelocity.x > 0f)
        assertTrue(pair.second.rigidBody!!.linearVelocity.x < 0f)
    }

    @Test fun repulsionPushesBodiesApart() {
        val (scene, pair) = bodyScene()
        val system = ObjectInfluenceSystem()
        system.addRule(ObjectInfluenceRule("repel-link", pair.first.id, pair.second.id,
            ObjectInfluenceMode.REPEL, strength = 80f, range = 10f))
        system.advance(scene, 0.1f)
        assertTrue(pair.first.rigidBody!!.linearVelocity.x < 0f)
        assertTrue(pair.second.rigidBody!!.linearVelocity.x > 0f)
    }

    @Test fun springPullsBodiesTowardsConfiguredRestDistance() {
        val (scene, pair) = bodyScene(6f)
        val system = ObjectInfluenceSystem()
        system.addRule(ObjectInfluenceRule("spring", pair.first.id, pair.second.id,
            ObjectInfluenceMode.SPRING, strength = 4f, range = 10f, restDistance = 2f))
        system.advance(scene, 0.1f)
        assertTrue(pair.first.rigidBody!!.linearVelocity.x > 0f)
        assertTrue(pair.second.rigidBody!!.linearVelocity.x < 0f)
    }

    @Test fun outOfRangeAndInactiveObjectsAreNotAffected() {
        val (scene, pair) = bodyScene(20f)
        val system = ObjectInfluenceSystem()
        system.addRule(ObjectInfluenceRule("short", pair.first.id, pair.second.id,
            ObjectInfluenceMode.ATTRACT, strength = 10f, range = 5f))
        assertEquals(0, system.advance(scene, 0.1f).totalInteractions)
        pair.second.active = false
        assertEquals(0, system.advance(scene, 0.1f).totalInteractions)
        assertEquals(0f, pair.first.rigidBody!!.linearVelocity.x, 0.0001f)
    }

    @Test fun kinematicBodyDoesNotReceiveVelocityChanges() {
        val (scene, pair) = bodyScene()
        pair.second.rigidBody = pair.second.rigidBody!!.copy(isKinematic = true)
        val system = ObjectInfluenceSystem()
        system.addRule(ObjectInfluenceRule("one-way-static", pair.first.id, pair.second.id,
            ObjectInfluenceMode.ATTRACT, strength = 20f, range = 10f))
        system.advance(scene, 0.1f)
        assertTrue(pair.first.rigidBody!!.linearVelocity.x > 0f)
        assertEquals(0f, pair.second.rigidBody!!.linearVelocity.x, 0.0001f)
    }

    @Test fun ruleLifecycleAndSnapshotArePersistent() {
        val (scene, pair) = bodyScene()
        val system = ObjectInfluenceSystem()
        val rule = ObjectInfluenceRule("coupling", pair.first.id, pair.second.id,
            ObjectInfluenceMode.VELOCITY_COUPLING, strength = 2f)
        system.addRule(rule)
        assertEquals(system.snapshot(), ObjectInfluenceSnapshot(listOf(rule)))
        assertTrue(system.removeRule("coupling"))
        assertFalse(system.removeRule("coupling"))
        system.addRule(rule)
        assertEquals(1, system.removeObject(pair.first.id))
        assertTrue(system.rules().isEmpty())
    }
}
