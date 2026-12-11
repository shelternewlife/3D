package com.devimpact.gamestudio.core

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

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
    @Test fun facialLandmarksAndMuscleStatePersistOnTheCharacterDocument() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "Facial Authoring")
        val mesh = character.editableMesh ?: error("Character mesh was not created.")
        val landmark = FacialLandmarkAuthoring.placeAtVertex(mesh, "pronasale", "Pronasale", "nose", 0)
        val landmarkSet = FacialLandmarkAuthoring.addLandmark(mesh, null, landmark)
        scene.setFacialLandmarks(character.id, landmarkSet)
        val muscle = FacialMuscleDefinition(
            id = "zygomaticus_major_left", anatomicalName = "Zygomaticus Major",
            group = "mouth", side = "left", origin = mesh.vertices[0], insertion = mesh.vertices[4],
            influenceRadius = 0.3f, maximumDisplacement = 0.025f
        )
        scene.setFacialMuscleState(character.id, FacialMuscleState(listOf(muscle)))
        scene.setFacialMuscleActivation(character.id, muscle.id, 0.5f)
        val stored = scene.document()
        val restored = GameObjectSceneStore.decodeDocument(GameObjectSceneStore.encodeDocument(stored))
        val restoredCharacter = restored.objects.first { it.id == character.id }
        assertEquals("pronasale", restoredCharacter.facialLandmarks?.landmarks?.single()?.id)
        assertEquals(0.5f, restoredCharacter.facialMuscles?.activations?.get(muscle.id) ?: -1f, 0.0001f)
        assertEquals(mesh.indices, restoredCharacter.editableMesh?.indices)
        assertTrue(mesh.vertices.indices.any { mesh.vertices[it] != restoredCharacter.editableMesh!!.vertices[it] })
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
        scene.attachEnvironmentWorld(
            EnvironmentWorldDocument(
                settings = EnvironmentWorldSettings(seaLevel = 1f, waveAmplitude = 0f, tideAmplitude = 0f),
                assets = listOf(generatedTerrain)
            )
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


    @Test fun vehicleCatalogCreatesRealSceneGraphsForEverySupportedKind() {
        VehicleKind.values().forEach { kind ->
            val scene = GameObjectScene()
            val result = scene.createVehicle(kind)
            val root = scene.find(result.rootId)!!
            assertNotNull(root.vehicle)
            assertNotNull(root.rigidBody)
            assertNotNull(root.collider)
            assertNotNull(root.editableMesh)
            assertTrue(result.partIds.isNotEmpty())
            result.partIds.forEach { id ->
                val part = scene.find(id)!!
                assertEquals(root.id, part.parentId)
                assertNotNull(part.editableMesh)
                assertNotNull(part.vehiclePart)
                assertNotNull(part.meshRenderer)
            }
        }
    }

    @Test fun roadVehicleThrottleSteeringBrakeAndWheelSpinAdvanceTogether() {
        val scene = GameObjectScene()
        val built = scene.createVehicle(VehicleKind.SPORTS_CAR)
        repeat(8) { scene.advanceVehicle(built.rootId, VehicleInput(throttle=1f,steering=0.4f),0.1f) }
        val moving = scene.find(built.rootId)!!
        assertTrue(moving.vehicle!!.state.speed > 0f)
        assertTrue(moving.transform.position.z > 0f)
        assertTrue(abs(moving.vehicle!!.state.headingDegrees) > 0f)
        assertTrue(moving.vehicle!!.state.wheelAngleDegrees > 0f)
        val beforeBrake = moving.vehicle!!.state.speed
        repeat(5) { scene.advanceVehicle(built.rootId, VehicleInput(brake=1f),0.1f) }
        assertTrue(scene.find(built.rootId)!!.vehicle!!.state.speed < beforeBrake)
    }

    @Test fun aircraftAndSubmarineExposeThreeDimensionalVerticalControl() {
        listOf(VehicleKind.HELICOPTER,VehicleKind.SUBMARINE,VehicleKind.ROCKET).forEach { kind ->
            val scene = GameObjectScene()
            val built = scene.createVehicle(kind)
            repeat(5) { scene.advanceVehicle(built.rootId,VehicleInput(throttle=0.5f,vertical=1f),0.1f) }
            val vehicle = scene.find(built.rootId)!!
            assertTrue(vehicle.transform.position.y > 0f)
            assertTrue(vehicle.vehicle!!.state.velocity.y > 0f)
        }
    }

    @Test fun vehicleComponentsAndGeneratedPartsSurviveSceneSaveRestore() {
        val directory = Files.createTempDirectory("vehicle-scene-roundtrip").toFile()
        try {
            val scene = GameObjectScene()
            val built = scene.createVehicle(VehicleKind.AMBULANCE,"Emergency Ambulance")
            repeat(4) { scene.advanceVehicle(built.rootId,VehicleInput(throttle=0.8f),0.1f) }
            val scenes = File(directory,"scenes").apply { mkdirs() }
            val file = File(scenes,"vehicles.scene.json")
            GameObjectSceneStore.saveTo(directory,file,scene.document())
            val restored = GameObjectSceneStore.readDocument(file)
            val graph = GameObjectScene(restored)
            val root = graph.find(built.rootId)!!
            assertEquals(VehicleKind.AMBULANCE,root.vehicle!!.kind)
            assertTrue(root.vehicle!!.state.speed > 0f)
            assertEquals(built.partIds.size,graph.children(root.id).size)
            assertTrue(graph.children(root.id).all { it.editableMesh != null })
        } finally {
            directory.deleteRecursively()
        }
    }


    @Test fun worldPhysicsAdvancesVehicleUsingPersistedPlayerInput() {
        val scene = GameObjectScene()
        val built = scene.createVehicle(VehicleKind.ELECTRIC_SCOOTER)
        scene.setVehicleInput(built.rootId,VehicleInput(throttle=1f,steering=0.25f))
        repeat(10) { scene.advanceWorldPhysics(0.02f) }
        val vehicle = scene.find(built.rootId)!!
        assertTrue(vehicle.vehicle!!.state.speed > 0f)
        assertTrue(vehicle.transform.position.z > 0f)
        assertEquals(1f,vehicle.vehicle!!.input.throttle,0.0001f)
    }


    @Test fun vehicleStopsAtStaticSceneColliderInsteadOfPassingThrough() {
        val scene = GameObjectScene()
        val vehicle = scene.createVehicle(VehicleKind.SUV,position=Float3(0f,0f,-6f))
        val wall = scene.create(GameObjectType.CUBE,"Barrier")
        wall.transform = ObjectTransform(position=Float3(0f,1.5f,0f),scale=Float3(5f,3f,1f))
        repeat(80) { scene.advanceVehicle(vehicle.rootId,VehicleInput(throttle=1f),0.1f) }
        val stopped = scene.find(vehicle.rootId)!!
        assertTrue(stopped.transform.position.z < -2f)
        assertEquals(0f,stopped.vehicle!!.state.speed,0.0001f)
    }


    @Test fun importedCharacterMaterialLayersAndEmbeddedMapsSurviveSceneSerialization() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "Textured Character")
        val baseColor = byteArrayOf(1, 2, 3, 4)
        val normal = byteArrayOf(5, 6, 7, 8)
        character.characterMaterialSet = CharacterMaterialSetComponent(
            listOf(
                CharacterMaterialLayerComponent(
                    materialName = "skin",
                    indexStart = 0,
                    indexCount = 6,
                    color = Float3(0.8f, 0.6f, 0.5f),
                    metallic = 0.15f,
                    roughness = 0.72f,
                    baseColorImage = baseColor,
                    normalImage = normal,
                    baseColorTextureBinding = CharacterTextureBindingComponent(
                        texCoord = 1,
                        offset = 0.1f to 0.2f,
                        scale = 0.8f to 0.9f,
                        rotation = 0.25f,
                        wrapS = 33071,
                        wrapT = 33648,
                        minFilter = 9985,
                        magFilter = 9728
                    ),
                    normalTextureBinding = CharacterTextureBindingComponent(texCoord = 2, rotation = -0.15f)
                ),
                CharacterMaterialLayerComponent(
                    materialName = "eyes",
                    indexStart = 6,
                    indexCount = 3,
                    color = Float3(0.1f, 0.1f, 0.1f)
                )
            )
        )
        val directory = Files.createTempDirectory("character-material-scene").toFile()
        try {
            val file = File(directory, "materials.scene.json")
            GameObjectSceneStore.saveTo(directory, file, scene.document())
            val restored = GameObjectSceneStore.readDocument(file)
            val layers = GameObjectScene(restored).find(character.id)!!.characterMaterialSet!!.layers
            assertEquals(2, layers.size)
            assertEquals("skin", layers[0].materialName)
            assertEquals(0, layers[0].indexStart)
            assertEquals(6, layers[0].indexCount)
            assertEquals(0.72f, layers[0].roughness, 0.0001f)
            assertEquals(1, layers[0].baseColorTextureBinding.texCoord)
            assertEquals(0.25f, layers[0].baseColorTextureBinding.rotation, 0.0001f)
            assertEquals(2, layers[0].normalTextureBinding.texCoord)
            assertEquals(33071, layers[0].baseColorTextureBinding.wrapS)
            assertEquals(9985, layers[0].baseColorTextureBinding.minFilter)
            assertArrayEquals(baseColor, layers[0].baseColorImage)
            assertArrayEquals(normal, layers[0].normalImage)
            assertEquals("eyes", layers[1].materialName)
            assertEquals(6, layers[1].indexStart)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun characterSceneAcceptsAndSerializesCreatorFacialAuthoringData() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER)
        val skin = ProceduralCharacterGenerator.create().primitives.first { it.name == "skin" }
        val mesh = EditableMesh(
            vertices = skin.vertices.map { Float3(it.position.x, it.position.y, it.position.z) },
            indices = skin.indices.toList(),
            quadFaces = skin.quadFaces
        )
        scene.setEditableMesh(character.id, mesh)
        val rig = FacialRigging.setControl(FacialRigging.generate(mesh), "smile_left", 0.6f)
        val blendShapes = FacialBlendShapes.setWeight(FacialBlendShapes.generate(mesh), "jaw_open", 0.45f)

        scene.setCharacterFacialAuthoringData(character.id, rig, blendShapes, mesh)
        val restored = GameObjectScene(scene.document()).find(character.id)!!

        assertEquals(rig, restored.facialRig)
        assertEquals(mesh, restored.facialBindMesh)
        assertEquals(blendShapes, restored.facialBlendShapes)
    }

    @Test fun anatomicalFacialRigAppliesToSceneMeshAndSurvivesDocumentRoundTrip() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER)
        val skin = ProceduralCharacterGenerator.create().primitives.first { it.name == "skin" }
        val bind = EditableMesh(
            vertices = skin.vertices.map { Float3(it.position.x, it.position.y, it.position.z) },
            indices = skin.indices.toList(),
            quadFaces = skin.quadFaces
        )
        scene.setEditableMesh(character.id, bind)
        val rig = AnatomicalFacialRigging.generate(bind)
        val jawIndex = rig.joints.indexOfFirst { it.id == "jaw" }
        val poses = List(rig.joints.size) { index ->
            if (index == jawIndex) FacialJointPose(rotation = listOf(0.2f, 0f, 0f, 0.9797959f))
            else FacialJointPose()
        }

        scene.setAnatomicalFacialAuthoringData(character.id, rig, bind, poses, mapOf("AU12" to 0.7f, "AU26" to 0.4f))
        val applied = scene.find(character.id)!!
        assertTrue(applied.editableMesh!!.vertices.indices.any { bind.vertices[it] != applied.editableMesh!!.vertices[it] })
        assertEquals(rig, applied.anatomicalFacialRig)
        assertEquals(bind, applied.anatomicalFacialBindMesh)
        assertEquals(rig.joints.size, applied.anatomicalFacialPose.size)
        assertEquals(mapOf("AU12" to 0.7f, "AU26" to 0.4f), applied.anatomicalFacialActionUnits)

        val restored = GameObjectScene(scene.document()).find(character.id)!!
        assertEquals(rig, restored.anatomicalFacialRig)
        assertEquals(bind, restored.anatomicalFacialBindMesh)
        assertEquals(applied.anatomicalFacialPose, restored.anatomicalFacialPose)
        assertEquals(applied.anatomicalFacialActionUnits, restored.anatomicalFacialActionUnits)
    }

    @Test fun mandibleRigDeformsCharacterAndSurvivesSceneDocumentRoundTrip() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER)
        val skin = ProceduralCharacterGenerator.create().primitives.first { it.name == "skin" }
        val mesh = EditableMesh(
            vertices = skin.vertices.map { Float3(it.position.x,it.position.y,it.position.z) },
            indices = skin.indices.toList(),
            quadFaces = skin.quadFaces
        )
        scene.setEditableMesh(character.id,mesh)
        val rig = scene.generateMandibleRig(character.id)
        assertEquals(mesh.vertices.size,rig.bindVertexCount)
        val result = scene.setMandibleControls(character.id,MandibleControls(opening=0.65f,protrusion=0.3f))
        assertTrue(result.mesh.vertices.indices.any { mesh.vertices[it] != result.mesh.vertices[it] })
        scene.setMandibleMuscleActivation(character.id,"masseter",0.8f)
        scene.setMandibleMuscleDrivenMode(character.id,true)
        val directory = Files.createTempDirectory("mandible-scene-roundtrip").toFile()
        try {
            GameObjectSceneStore.save(directory,scene)
            val restoredScene = GameObjectSceneStore.load(directory)
            val restoredObject = restoredScene.find(character.id)!!
            assertNotNull(restoredObject.mandibleRig)
            assertEquals(mesh.vertices.size,restoredObject.mandibleBindMesh!!.vertices.size)
            assertEquals(0.8f,restoredObject.mandibleMuscleActivations["masseter"]!!,0.0001f)
            assertTrue(restoredObject.mandibleMuscleDriven)
            val restored = restoredScene.updateMandibleMotion(character.id)
            assertTrue(restored.usedMuscleDrivenMode)
            assertEquals(rig.muscles.size,restored.muscleResults.size)
            restoredScene.resetMandiblePose(character.id)
            assertEquals(mesh.vertices,restoredScene.find(character.id)!!.editableMesh!!.vertices)
        } finally {
            directory.deleteRecursively()
        }
    }
}
