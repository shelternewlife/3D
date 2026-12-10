package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class GameplayAuthoringSystemsTest {
    @Test fun audioEventsResolveBindingsAndRespectCooldown() {
        val router = AudioEventRouter(listOf(AudioEventBinding("PLAYER_JUMP", "audio/jump.wav", 0.7f, 1.1f, 0.5f)))
        val first = router.emit("player_jump", "hero")
        assertEquals(1, first.size)
        assertEquals("hero", first.single().sourceObjectId)
        assertTrue(router.emit("PLAYER_JUMP").isEmpty())
        router.advance(0.5f)
        assertEquals(1, router.emit("PLAYER_JUMP").size)
    }

    @Test fun sequenceTreeRunsActionOnlyAfterConditionPasses() {
        var actionCalls = 0
        val tree = BehaviorTreeDefinition("Guard", "root", listOf(
            BehaviorTreeNode("root", BehaviorNodeKind.SEQUENCE, listOf("condition", "action")),
            BehaviorTreeNode("condition", BehaviorNodeKind.CONDITION, key = "health", operator = "LTE", threshold = 25f),
            BehaviorTreeNode("action", BehaviorNodeKind.ACTION, action = "SeekCover")
        ))
        val runtime = BehaviorTreeRuntime(tree)
        val failed = runtime.tick(BehaviorTreeContext(mapOf("health" to 80f), 0.016f) { actionCalls++; BehaviorStatus.SUCCESS })
        assertEquals(BehaviorStatus.FAILURE, failed)
        assertEquals(0, actionCalls)
        val passed = runtime.tick(BehaviorTreeContext(mapOf("health" to 10f), 0.016f) { actionCalls++; BehaviorStatus.SUCCESS })
        assertEquals(BehaviorStatus.SUCCESS, passed)
        assertEquals(1, actionCalls)
    }

    @Test fun selectorAndWaitNodeReturnRunningUntilTimerExpires() {
        val tree = BehaviorTreeDefinition("WaitOrAct", "root", listOf(
            BehaviorTreeNode("root", BehaviorNodeKind.SELECTOR, listOf("wait", "action")),
            BehaviorTreeNode("wait", BehaviorNodeKind.WAIT, waitSeconds = 0.2f),
            BehaviorTreeNode("action", BehaviorNodeKind.ACTION, action = "Fallback")
        ))
        val runtime = BehaviorTreeRuntime(tree)
        assertEquals(BehaviorStatus.RUNNING, runtime.tick(BehaviorTreeContext(emptyMap(), 0.1f) { BehaviorStatus.SUCCESS }))
        assertEquals(BehaviorStatus.SUCCESS, runtime.tick(BehaviorTreeContext(emptyMap(), 0.1f) { BehaviorStatus.SUCCESS }))
    }

    @Test fun stateGraphChoosesHighestPrioritySatisfiedTransition() {
        val graph = CharacterStateGraph(
            listOf(StateGraphNode("Idle", "Idle", 0f, 0f), StateGraphNode("Walk", "Walk", 1f, 0f), StateGraphNode("Run", "Run", 2f, 0f)),
            listOf(
                StateGraphTransition("Idle", "Walk", "speed", "GTE", 0.5f, priority = 1),
                StateGraphTransition("Idle", "Run", "speed", "GTE", 2f, priority = 5)
            )
        )
        assertEquals("Walk", graph.nextState("Idle", mapOf("speed" to 1f))!!.to)
        assertEquals("Run", graph.nextState("Idle", mapOf("speed" to 3f))!!.to)
    }

    @Test fun particleEmissionProfileControlsSpreadSpeedLifetimeAndSize() {
        val system = ParticleEffectSystem3D(capacity = 32, seed = 7L)
        val profile = ParticleEmissionProfile3D(
            kind = ParticleEffectKind.SPARKS,
            direction = Vec3(0f, 1f, 0f),
            spread = Vec3(0f, 0f, 0f),
            speedMin = 2f, speedMax = 2f,
            lifetimeMin = 3f, lifetimeMax = 3f,
            sizeMin = 0.2f, sizeMax = 0.2f,
            gravity = 0f, drag = 0f
        )
        assertEquals(4, system.emitConfigured(profile, Vec3(), 4))
        val particle = system.snapshot().first()
        assertEquals(2f, particle.velocity.y, 0.0001f)
        assertEquals(3f, particle.lifetimeSeconds, 0.0001f)
        assertEquals(0.2f, particle.size, 0.0001f)
        system.update(0.05f)
        assertTrue(system.snapshot().first().position.y > 0f)
    }

    @Test fun invalidBehaviorTreeCyclesAreRejected() {
        try {
            BehaviorTreeDefinition("Cycle", "root", listOf(
                BehaviorTreeNode("root", BehaviorNodeKind.SEQUENCE, listOf("child")),
                BehaviorTreeNode("child", BehaviorNodeKind.SELECTOR, listOf("root"))
            ))
            fail("A cyclic tree must not be accepted.")
        } catch (_: IllegalArgumentException) { }
    }
}
