package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class GameplayRuntimeIntegrationTest {
    @Test fun audioDispatcherInvokesHostBackend() {
        val router = AudioEventRouter(listOf(AudioEventBinding("JUMP", "audio/jump.wav")))
        val played = mutableListOf<AudioEventPlayback>()
        val dispatcher = GameplayAudioEventDispatcher(router) { played += it }
        assertEquals(1, dispatcher.dispatch("JUMP", "player-1"))
        assertEquals("player-1", played.single().sourceObjectId)
    }

    @Test fun uiRuntimeResolvesHudAndDispatchesMenuActions() {
        val font = UiFontStyle()
        val doc = GameplayUiDocument(
            menus = listOf(UiMenuItemDefinition("play", "Play", "START")),
            hud = listOf(HudElementDefinition("health", "TEXT", "TOP_LEFT", 0f, 0f, 0.2f, 0.1f, "HP: {health}", true, font))
        )
        val actions = mutableListOf<String>()
        val ui = GameplayUiRuntime(doc) { actions += it; true }
        ui.setValue("health", "75")
        assertEquals("HP: 75", ui.visibleHud().single().resolvedText)
        assertTrue(ui.activateMenuItem("play"))
        assertEquals(listOf("START"), actions)
    }

    @Test fun behaviorRegistryKeepsIndependentCharacterRuntimes() {
        val tree = BehaviorTreeDefinition("test", "root", listOf(
            BehaviorTreeNode("root", BehaviorNodeKind.ACTION, action = "Move")
        ))
        val registry = CharacterBehaviorRuntimeRegistry()
        registry.attach("npc-1", tree)
        assertEquals(BehaviorStatus.SUCCESS, registry.tick("npc-1", emptyMap(), 0.016f) { BehaviorStatus.SUCCESS })
        assertNull(registry.tick("npc-2", emptyMap(), 0.016f) { BehaviorStatus.SUCCESS })
    }

    @Test fun animationGraphSelectsClipAndAdvancesTransitionBlend() {
        val graph = CharacterStateGraph(
            listOf(StateGraphNode("idle", "Idle", 0f, 0f), StateGraphNode("run", "Run", 1f, 0f)),
            listOf(StateGraphTransition("idle", "run", "speed", "GTE", 1f, blendSeconds = 0.2f))
        )
        val runtime = CharacterAnimationGraphRuntime(graph, mapOf("idle" to "idle.anim", "run" to "run.anim"), "idle")
        val command = runtime.update(mapOf("speed" to 2f), 0.1f)
        assertEquals("run.anim", command.clipName)
        assertEquals("idle.anim", command.previousClipName)
        assertEquals(0.5f, command.blendWeight, 0.001f)
    }

    @Test fun particlePreviewSimulatesConfiguredParticles() {
        val profile = ParticleEmissionProfile3D(
            ParticleEffectKind.SPARKS, speedMin = 2f, speedMax = 2f,
            lifetimeMin = 1f, lifetimeMax = 1f
        )
        val preview = ParticleEffectPreviewRuntime(profile, seed = 7L)
        assertEquals(8, preview.burst(Vec3(), 8))
        assertEquals(8, preview.update(0.05f).size)
        assertTrue(preview.snapshot().all { it.ageSeconds > 0f })
    }
}
