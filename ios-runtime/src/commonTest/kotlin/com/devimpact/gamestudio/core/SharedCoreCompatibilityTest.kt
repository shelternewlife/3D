package com.devimpact.gamestudio.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SharedCoreCompatibilityTest {
    @Test
    fun endlessRunnerSimulationRemainsPlatformIndependent() {
        val engine = EndlessRunnerEngine(EngineSettings(randomSeed = 7L))
        engine.moveLeft()
        val snapshot = engine.update(1f / 60f)

        assertEquals(0, snapshot.player.lane)
        assertTrue(snapshot.distanceMeters > 0f)
        assertTrue(snapshot.entities.isNotEmpty())
    }

    @Test
    fun sceneGraphResolvesRegisteredAssetsAndHierarchy() {
        val scene = Scene3D()
        val material = Material3D("default", Vec3(0.4f, 0.5f, 0.6f))
        scene.registerAsset(MeshAsset("cube", MeshPrimitive.CUBE, material))
        val root = SceneNode("root", "cube")
        root.children += SceneNode("child", "cube")

        scene.addNode(root)

        assertEquals(2, scene.nodes().size)
        assertNotNull(scene.findNode("child"))
        assertEquals(2, scene.visibleNodes().size)
    }

    @Test
    fun animationAndParticlesAdvanceInSharedCore() {
        val clip = AnimationClip(
            id = "move",
            durationSeconds = 1f,
            keyframes = listOf(
                AnimationKeyframe(0f, Transform3D()),
                AnimationKeyframe(1f, Transform3D(position = Vec3(1f, 0f, 0f)))
            ),
            loop = false
        )
        val animator = Animator3D(clip)
        assertEquals(0.5f, animator.update(0.5f).position.x, 0.0001f)

        val particles = ParticleEmitter3D(seed = 11L)
        particles.burst(Vec3(), 4)
        assertEquals(4, particles.snapshot().size)
        assertTrue(particles.update(0.1f).all { it.ageSeconds > 0f })
    }
}
