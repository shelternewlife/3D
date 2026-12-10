package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class Scene3DTest {
    @Test fun sceneOwnsAssetsAndNodesAndRejectsMissingAssets() {
        val scene = Scene3D()
        val material = Material3D("steel", Vec3(0.3f, 0.5f, 0.8f), metallic = 0.8f, roughness = 0.22f)
        scene.registerAsset(MeshAsset("train", MeshPrimitive.CUBE, material))
        val train = SceneNode("train-01", "train")
        scene.addNode(train)
        assertTrue(scene.addChild("train-01", SceneNode("train-window", "train")))
        assertEquals(2, scene.visibleNodes().size)
        train.visible = false
        assertTrue(scene.visibleNodes().isEmpty())
        train.visible = true
        assertEquals("train-window", scene.findNode("train-window")?.id)
        assertTrue(scene.removeNode("train-01"))
        assertFalse(scene.removeNode("train-01"))
        try {
            scene.addNode(SceneNode("missing", "not-registered"))
            fail("Scene accepted an unknown asset")
        } catch (_: IllegalArgumentException) { }
    }

    @Test fun materialOpacityAndRenderOrderAreValidatedAndStored() {
        val transparent = Material3D("glass", Vec3(0.7f, 0.8f, 0.9f), opacity = 0.35f)
        assertEquals(0.35f, transparent.opacity, 0.0001f)
        try {
            Material3D("invalid", Vec3(1f, 1f, 1f), opacity = 1.5f)
            fail("Material accepted opacity outside 0..1")
        } catch (_: IllegalArgumentException) { }
        val scene = Scene3D()
        scene.registerAsset(MeshAsset("glass", MeshPrimitive.CUBE, transparent))
        scene.addNode(SceneNode("glass-node", "glass", renderOrder = 20))
        assertEquals(20, scene.visibleNodes().single().first.renderOrder)
    }

    @Test fun animationInterpolatesAndLoopsDeterministically() {
        val clip = AnimationClip(
            "run",
            1f,
            listOf(
                AnimationKeyframe(0f, Transform3D(position = Vec3(0f, 0f, 0f))),
                AnimationKeyframe(0.5f, Transform3D(position = Vec3(0f, 1f, 0f)))
            )
        )
        assertEquals(0.5f, clip.sample(0.25f).position.y, 0.0001f)
        assertEquals(0f, clip.sample(1f).position.y, 0.0001f)
        val animator = Animator3D(clip)
        assertEquals(0.2f, animator.update(0.25f).position.y, 0.0001f)
        animator.reset()
        assertEquals(0f, animator.current.position.y, 0.0001f)
    }

    @Test fun particlesSpawnUpdateExpireAndRespectCapacity() {
        val emitter = ParticleEmitter3D(capacity = 4, lifetimeSeconds = 0.2f, seed = 42)
        emitter.burst(Vec3(), 10)
        assertEquals(4, emitter.snapshot().size)
        val moved = emitter.update(0.05f)
        assertTrue(moved.all { it.position.y > 0f })
        repeat(4) { emitter.update(0.05f) }
        assertTrue(emitter.snapshot().isEmpty())
    }
}
