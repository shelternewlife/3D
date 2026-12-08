package com.devimpact.gamestudio.core

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class GameObjectSceneTest {
    @Test fun createsEveryRequestedObjectWithItsRequiredComponent() {
        val scene = GameObjectScene()
        val types = listOf(
            GameObjectType.EMPTY, GameObjectType.CUBE, GameObjectType.SPHERE,
            GameObjectType.PLANE, GameObjectType.CYLINDER, GameObjectType.CAPSULE,
            GameObjectType.CAMERA, GameObjectType.LIGHT, GameObjectType.TERRAIN,
            GameObjectType.CHARACTER, GameObjectType.PARTICLE_SYSTEM, GameObjectType.EMPTY_PARENT
        )
        val created = types.map { scene.create(it) }
        assertEquals(types.toSet(), created.map { it.type }.toSet())
        assertNotNull(created.first { it.type == GameObjectType.CUBE }.mesh)
        assertNotNull(created.first { it.type == GameObjectType.CAMERA }.camera)
        assertNotNull(created.first { it.type == GameObjectType.LIGHT }.light)
        assertNotNull(created.first { it.type == GameObjectType.TERRAIN }.terrain)
        assertNotNull(created.first { it.type == GameObjectType.CHARACTER }.character)
        assertNotNull(created.first { it.type == GameObjectType.PARTICLE_SYSTEM }.particleSystem)
    }

    @Test fun capsuleCreationAttachesCapsuleMeshRenderingMaterialAndCollider() {
        val scene = GameObjectScene()
        val capsule = scene.create(GameObjectType.CAPSULE)

        assertEquals(GameObjectType.CAPSULE, capsule.type)
        assertEquals(GameObjectType.CAPSULE, capsule.mesh?.primitive)
        assertEquals(GameObjectType.CAPSULE, capsule.meshFilter?.primitive)
        assertNotNull(capsule.meshRenderer)
        assertNotNull(capsule.material)
        assertNotNull(capsule.collider)
        assertEquals(ColliderShape.CAPSULE, capsule.collider?.shape)
        assertTrue(capsule.collider!!.radius > 0f)
        assertTrue(capsule.collider!!.height > 0f)
    }

    @Test fun parentingRejectsCyclesAndRemovingParentRemovesItsSubtree() {
        val scene = GameObjectScene()
        val parent = scene.create(GameObjectType.EMPTY_PARENT)
        val child = scene.create(GameObjectType.CUBE, parentId = parent.id)
        val grandchild = scene.create(GameObjectType.SPHERE, parentId = child.id)
        try {
            scene.setParent(parent.id, grandchild.id)
            fail("A cycle must be rejected.")
        } catch (_: IllegalArgumentException) { }
        assertTrue(scene.remove(parent.id))
        assertNull(scene.find(parent.id))
        assertNull(scene.find(child.id))
        assertNull(scene.find(grandchild.id))
    }

    @Test fun duplicateGetsANewIdentityAndKeepsItsParent() {
        val scene = GameObjectScene()
        val parent = scene.create(GameObjectType.EMPTY_PARENT)
        val child = scene.create(GameObjectType.CAPSULE, parentId = parent.id)
        val copy = scene.duplicate(child.id)
        assertNotEquals(child.id, copy.id)
        assertEquals(parent.id, copy.parentId)
        assertEquals("Capsule Copy", copy.name)
    }

    @Test fun characterControllerMovesJumpsAndReturnsToGround() {
        val controller = CharacterController3D(CharacterComponent(moveSpeed = 4f, jumpHeight = 1f, gravity = 10f))
        val moved = controller.move(1f, 0f, 0.5f)
        assertEquals(2f, moved.x, 0.0001f)
        assertTrue(controller.jump())
        assertFalse(controller.jump())
        repeat(80) { controller.update(0.05f) }
        val landed = controller.snapshot()
        assertEquals(0f, landed.position.y, 0.0001f)
        assertTrue(landed.grounded)
        assertEquals(2f, landed.position.x, 0.0001f)
        controller.reset()
        assertEquals(0f, controller.snapshot().position.x, 0.0001f)
    }

    @Test fun sceneStoreRoundTripsAllTypedComponents() {
        val directory = Files.createTempDirectory("devimpact-scene").toFile()
        try {
            val graph = GameObjectScene()
            graph.create(GameObjectType.CAMERA).also { camera ->
                graph.find(camera.id)!!.camera = camera.camera!!.copy(primary = true)
            }
            graph.create(GameObjectType.LIGHT)
            graph.create(GameObjectType.TERRAIN)
            graph.create(GameObjectType.CHARACTER)
            graph.create(GameObjectType.PARTICLE_SYSTEM)
            val componentObject = graph.create(GameObjectType.CUBE)
            graph.addComponent(componentObject.id, "MESH_RENDERER")
            graph.addComponent(componentObject.id, "MESH_FILTER")
            graph.addComponent(componentObject.id, "MATERIAL")
            graph.addComponent(componentObject.id, "COLLIDER")
            graph.addComponent(componentObject.id, "RIGIDBODY")
            graph.addComponent(componentObject.id, "AUDIO_SOURCE")
            graph.addComponent(componentObject.id, "ANIMATOR")
            graph.addComponent(componentObject.id, "SCRIPT")
            graph.addComponent(componentObject.id, "CAMERA")
            graph.addComponent(componentObject.id, "LIGHT")
            GameObjectSceneStore.save(directory, graph)
            val loaded = GameObjectSceneStore.load(directory)
            assertEquals(graph.all().map { it.type }, loaded.all().map { it.type })
            assertTrue(loaded.all().any { it.camera?.primary == true })
            assertNotNull(loaded.all().first { it.type == GameObjectType.PARTICLE_SYSTEM }.particleSystem)
            val loadedComponents = loaded.find(componentObject.id)!!
            assertNotNull(loadedComponents.meshRenderer)
            assertNotNull(loadedComponents.meshFilter)
            assertNotNull(loadedComponents.material)
            assertNotNull(loadedComponents.collider)
            assertNotNull(loadedComponents.rigidBody)
            assertNotNull(loadedComponents.audioSource)
            assertNotNull(loadedComponents.animator)
            assertNotNull(loadedComponents.script)
            assertNotNull(loadedComponents.camera)
            assertNotNull(loadedComponents.light)
        } finally {
            directory.deleteRecursively()
        }
    }
    @Test fun componentsCanBeAddedEditedAndRemovedWithDependencies() {
        val scene = GameObjectScene()
        val cube = scene.create(GameObjectType.CUBE)
        scene.addComponent(cube.id, "MESH_RENDERER")
        scene.addComponent(cube.id, "MESH_FILTER")
        scene.addComponent(cube.id, "MATERIAL")
        scene.addComponent(cube.id, "COLLIDER")
        scene.addComponent(cube.id, "RIGIDBODY")
        scene.addComponent(cube.id, "ANIMATOR")
        scene.addComponent(cube.id, "SCRIPT")
        scene.addComponent(cube.id, "AUDIO_SOURCE")
        scene.addComponent(cube.id, "CAMERA")
        scene.addComponent(cube.id, "LIGHT")
        assertNotNull(scene.find(cube.id)!!.camera)
        assertNotNull(scene.find(cube.id)!!.light)
        assertNotNull(scene.find(cube.id)!!.meshRenderer)
        assertNotNull(scene.find(cube.id)!!.meshFilter)
        assertNotNull(scene.find(cube.id)!!.material)
        assertNotNull(scene.find(cube.id)!!.rigidBody)
        scene.removeComponent(cube.id, "COLLIDER")
        assertNull(scene.find(cube.id)!!.collider)
        assertNull(scene.find(cube.id)!!.rigidBody)
        assertNotNull(scene.find(cube.id)!!.animator)
        assertNotNull(scene.find(cube.id)!!.script)
        assertNotNull(scene.find(cube.id)!!.audioSource)
    }

    @Test fun rigidBodyFallsAndSettlesOnGround() {
        val scene = GameObjectScene()
        val cube = scene.create(GameObjectType.CUBE)
        scene.find(cube.id)!!.transform = ObjectTransform(position = Float3(0f, 5f, 0f))
        scene.addComponent(cube.id, "COLLIDER")
        scene.addComponent(cube.id, "RIGIDBODY")
        val runtime = GameObjectRuntime3D()
        var frame = scene.document()
        repeat(200) { frame = runtime.update(frame, 0.05f) }
        val body = frame.objects.single()
        assertEquals(0.5f, body.transform.position.y, 0.02f)
    }

    @Test fun animatorAndScriptUpdateSceneTransformsAcrossFrames() {
        val scene = GameObjectScene()
        val cube = scene.create(GameObjectType.CUBE)
        scene.find(cube.id)!!.animator = AnimatorComponent(
            loop = false,
            keyframes = listOf(
                AnimationKeyframeComponent(0f, position = Float3(0f,0f,0f)),
                AnimationKeyframeComponent(1f, position = Float3(0f,2f,0f))
            )
        )
        val runtime = GameObjectRuntime3D()
        var frame = runtime.update(scene.document(), 0.5f)
        assertEquals(1f, frame.objects.single().transform.position.y, 0.001f)
        scene.find(cube.id)!!.animator = null
        scene.find(cube.id)!!.script = ScriptComponent(source = "move 2 0 0")
        runtime.reset()
        frame = runtime.update(scene.document(), 0.5f)
        frame = runtime.update(frame, 0.5f)
        assertEquals(2f, frame.objects.single().transform.position.x, 0.001f)
    }



    @Test fun sceneFilesSaveLoadIndependentlyWithSettings() {
        val directory = Files.createTempDirectory("devimpact-scenes").toFile()
        try {
            val scenes = File(directory, "scenes").apply { mkdirs() }
            val scene = GameObjectScene()
            val cube = scene.create(GameObjectType.CUBE)
            val document = scene.document().copy(settings = SceneSettings(
                gridVisible = false, gridSize = 0.5f, gridExtent = 40,
                snapToGrid = true, ambientIntensity = 0.35f,
                environmentColor = Float3(0.1f, 0.2f, 0.3f), environmentEnabled = true
            ))
            val first = File(scenes, "level-one.scene.json")
            val second = File(scenes, "level-two.scene.json")
            GameObjectSceneStore.saveTo(directory, first, document)
            GameObjectSceneStore.saveTo(directory, second, GameObjectSceneDocument())
            val loaded = GameObjectSceneStore.readDocument(first)
            assertEquals(cube.id, loaded.objects.single().id)
            assertEquals(0.5f, loaded.settings.gridSize)
            assertFalse(loaded.settings.gridVisible)
            assertEquals(0.35f, loaded.settings.ambientIntensity)
            assertEquals(Float3(0.1f, 0.2f, 0.3f), loaded.settings.environmentColor)
            assertEquals(0, GameObjectSceneStore.loadFrom(second).all().size)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun runtimeKeepsSceneSettingsWhenUpdatingObjects() {
        val scene = GameObjectScene()
        scene.create(GameObjectType.CUBE)
        val document = scene.document().copy(settings = SceneSettings(gridVisible = false, snapToGrid = true))
        val updated = GameObjectRuntime3D().update(document, 0.016f)
        assertEquals(document.settings, updated.settings)
    }


    @Test fun unifiedWorldPhysicsConnectsTerrainRoadBuildingsWaterAndCharacters() {
        val scene = GameObjectScene()
        val terrain = scene.create(GameObjectType.TERRAIN, "Terrain")
        terrain.transform = terrain.transform.copy(position = Float3(0f, -1f, 0f))
        val road = scene.create(GameObjectType.CUBE, "Road")
        road.transform = road.transform.copy(position = Float3(4f, 0f, 0f), scale = Float3(8f, 0.2f, 4f))
        scene.setSurfacePreset(road.id, SurfaceMaterialPreset.METAL)
        val building = scene.create(GameObjectType.CUBE, "Building")
        building.transform = building.transform.copy(position = Float3(8f, 2f, 0f), scale = Float3(2f, 4f, 2f))
        val falling = scene.create(GameObjectType.CUBE, "Falling crate")
        falling.transform = falling.transform.copy(position = Float3(0f, 3f, 0f))
        scene.addComponent(falling.id, "RIGIDBODY")
        val generatedTerrain = EnvironmentWorldSystem.generateTerrain(
            EnvironmentWorldSettings(terrainResolution = 8, terrainAmplitude = 0f)
        )
        scene.setEnvironmentCollisionAssets(listOf(generatedTerrain))
        scene.configureWaterPhysics(
            EnvironmentWorldSettings(seaLevel = 1f, waveAmplitude = 0f, tideAmplitude = 0f),
            WaterSimulationSettings(gridResolution = 8)
        )
        val character = scene.create(GameObjectType.CHARACTER, "Player")
        character.transform = character.transform.copy(position = Float3(4f, 1.2f, 0f))
        scene.enableCharacterController(character.id)
        scene.setCharacterMoveInput(character.id, 1f, 0f)
        scene.advanceWorldPhysics(0.2f)
        assertTrue(falling.transform.position.y < 3f)
        assertNotNull(scene.find(road.id)?.surfacePhysics)
        assertTrue(scene.find(character.id)!!.transform.position.x > 4f)
        assertEquals(1f, scene.waterSurfaceSample(0f, 0f).waterDepth, 0.05f)
        assertNotNull(scene.find(building.id)?.collider)
    }

}
