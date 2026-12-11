package com.devimpact.gamestudio.ios

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SharedGameRuntimeTest {
    @Test fun fixedStepAdvancesAndAppliesGravity() {
        val runtime = SharedGameRuntime()
        runtime.addEntity(RuntimeEntity("player", body = RuntimeBody()))
        val steps = runtime.update(1f / 30f)
        assertEquals(2, steps)
        assertTrue(runtime.entity("player")!!.transform.position.y < 0f)
        assertEquals(2L, runtime.snapshot().frame)
    }

    @Test fun triggerOverlapEmitsAnEventWithoutResolvingBodies() {
        val runtime = SharedGameRuntime(gravity = Vector3())
        runtime.addEntity(RuntimeEntity("a", collider = RuntimeCollider(isTrigger = true)))
        runtime.addEntity(RuntimeEntity("b", collider = RuntimeCollider()))
        runtime.update(1f / 60f)
        val event = runtime.drainEvents().filterIsInstance<RuntimeEvent.Collision>().single()
        assertTrue(event.trigger)
        assertEquals("a", event.firstEntityId)
    }

    @Test fun snapshotsRestoreMutableRuntimeState() {
        val runtime = SharedGameRuntime(gravity = Vector3())
        runtime.addEntity(RuntimeEntity("player", body = RuntimeBody(useGravity = false)))
        runtime.update(1f / 30f)
        val saved = runtime.snapshot()
        runtime.entity("player")!!.transform = RuntimeTransform(position = Vector3(9f, 0f, 0f))
        runtime.restore(saved)
        assertEquals(saved.entities.single().transform, runtime.entity("player")!!.transform)
    }

    @Test fun removeEntityActuallyRemovesIt() {
        val runtime = SharedGameRuntime()
        runtime.addEntity(RuntimeEntity("one"))
        assertTrue(runtime.removeEntity("one"))
        assertFalse(runtime.removeEntity("one"))
    }
}
