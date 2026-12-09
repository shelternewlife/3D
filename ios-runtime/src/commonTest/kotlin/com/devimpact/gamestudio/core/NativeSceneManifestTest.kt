package com.devimpact.gamestudio.core

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertTrue

class NativeSceneManifestTest {
    @Test
    fun exportsSharedHierarchyPhysicsAndAnimationForIosRuntime() {
        val scene = Scene3D()
        scene.registerAudioCue(AudioCue3D(id = "jump", file = "Audio/jump.m4a", gain = 0.8f))
        scene.registerAsset(
            MeshAsset(
                id = "hero",
                primitive = MeshPrimitive.CAPSULE,
                material = Material3D("hero-material", Vec3(0.2f, 0.6f, 0.9f), metallic = 0.25f),
                sourceFile = "Assets/hero.usdz"
            )
        )
        val clip = AnimationClip(
            id = "idle",
            durationSeconds = 1f,
            keyframes = listOf(
                AnimationKeyframe(0f, Transform3D(position = Vec3(0f, 1f, 0f))),
                AnimationKeyframe(1f, Transform3D(position = Vec3(0f, 1.1f, 0f)))
            )
        )
        val parent = SceneNode(
            id = "player",
            assetId = "hero",
            transform = Transform3D(position = Vec3(1f, 2f, 3f)),
            animation = clip,
            physics = PhysicsBody3D(type = PhysicsBodyType3D.DYNAMIC, mass = 2f)
        )
        scene.addNode(parent)
        assertTrue(scene.addChild("player", SceneNode(id = "weapon", assetId = "hero")))
        val json = scene.exportNativeManifestJson()

        assertContains(json, "\"assetId\":\"hero\"")
        assertContains(json, "\"file\":\"Assets/hero.usdz\"")
        assertContains(json, "\"parentId\":\"player\"")
        assertContains(json, "\"type\":\"dynamic\"")
        assertContains(json, "\"animation\"")
        assertContains(json, "\"duration\":1.0")
        assertContains(json, "\"id\":\"jump\"")
        assertContains(json, "\"file\":\"Audio/jump.m4a\"")
        assertTrue(json.startsWith("{\"gravity\":[0.0,-9.81,0.0]"))
    }
}
