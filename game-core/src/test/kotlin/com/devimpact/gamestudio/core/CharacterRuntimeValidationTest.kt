package com.devimpact.gamestudio.core

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import kotlin.math.sqrt

/** Runtime regression and stress tests for character animation and project persistence. */
class CharacterRuntimeValidationTest {
    private fun characterMesh(scale: Float3 = Float3(1f, 1f, 1f)): EditableMesh {
        val mesh = MeshSculpting.createFromPrimitive(GameObjectType.CAPSULE, 14)
        return mesh.copy(vertices = mesh.vertices.map {
            Float3(it.x * scale.x, it.y * scale.y, it.z * scale.z)
        })
    }

    private fun distance(a: Float3, b: Float3): Float {
        val x = a.x - b.x
        val y = a.y - b.y
        val z = a.z - b.z
        return sqrt(x*x + y*y + z*z)
    }

    @Test
    fun complexJointMotionKeepsBonesFiniteAndSkinningStable() {
        val mesh = characterMesh(Float3(0.82f, 1.35f, 0.9f))
        val baseRig = AutoRigging.generate(mesh)
        val chains = listOf(
            Triple("Thigh_L", "Shin_L", "Foot_L"),
            Triple("Thigh_R", "Shin_R", "Foot_R"),
            Triple("UpperArm_L", "Forearm_L", "Hand_L"),
            Triple("UpperArm_R", "Forearm_R", "Hand_R")
        )
        var rig = baseRig
        chains.forEachIndexed { chainIndex, chain ->
            val root = rig.bones.indexOfFirst { it.name == chain.first }
            val middle = rig.bones.indexOfFirst { it.name == chain.second }
            val end = rig.bones.indexOfFirst { it.name == chain.third }
            assertTrue(chain.toString(), root >= 0 && middle >= 0 && end >= 0)
            val originalEnd = AutoRigging.posedTail(rig, end)
            // Repeated targets exercise flexion, extension, lateral reach and recovery.
            val targets = listOf(
                Float3(originalEnd.x + 0.035f, originalEnd.y + 0.025f, originalEnd.z),
                Float3(originalEnd.x - 0.025f, originalEnd.y + 0.04f, originalEnd.z + 0.02f),
                Float3(originalEnd.x, originalEnd.y - 0.025f, originalEnd.z - 0.025f),
                originalEnd
            )
            targets.forEachIndexed { step, target ->
                val preSolveError = distance(AutoRigging.posedTail(rig, end), target)
                rig = AutoRigging.solveTwoBoneIk(rig, root, middle, end, target, 64)
                val postSolveError = distance(AutoRigging.posedTail(rig, end), target)
                assertTrue("${chain.first} step $step: IK must not move farther from its target",
                    postSolveError <= preSolveError + 0.02f)
                assertTrue("${chain.first} step $step", rig.bones.all { bone ->
                    listOf(bone.head.x,bone.head.y,bone.head.z,bone.tail.x,bone.tail.y,bone.tail.z,
                        bone.rotationDegrees.x,bone.rotationDegrees.y,bone.rotationDegrees.z).all { it.isFinite() }
                })
                rig.jointLimits.forEach { limit ->
                    val rotation = rig.bones[limit.boneIndex].rotationDegrees
                    assertTrue(rotation.x in (limit.minRotationDegrees.x - 0.01f)..(limit.maxRotationDegrees.x + 0.01f))
                    assertTrue(rotation.y in (limit.minRotationDegrees.y - 0.01f)..(limit.maxRotationDegrees.y + 0.01f))
                    assertTrue(rotation.z in (limit.minRotationDegrees.z - 0.01f)..(limit.maxRotationDegrees.z + 0.01f))
                }
                val deformed = AutoRigging.deform(mesh, rig)
                assertEquals(mesh.vertices.size, deformed.vertices.size)
                assertTrue(deformed.vertices.all { it.x.isFinite() && it.y.isFinite() && it.z.isFinite() })
                val maxDimension = maxOf(
                    mesh.vertices.maxOf { it.x } - mesh.vertices.minOf { it.x },
                    mesh.vertices.maxOf { it.y } - mesh.vertices.minOf { it.y },
                    mesh.vertices.maxOf { it.z } - mesh.vertices.minOf { it.z }
                ).coerceAtLeast(0.01f)
                assertTrue("skinning displacement must remain bounded at ${chain.first} step $step",
                    deformed.vertices.indices.all { index ->
                        distance(mesh.vertices[index], deformed.vertices[index]) <= maxDimension * 4f
                    })
            }
        }
        assertEquals(mesh.vertices.size, rig.vertexWeights.size)
    }

    @Test
    fun manyCharactersAdvanceIndependentlyInOneScene() {
        val scene = GameObjectScene()
        val floor = scene.create(GameObjectType.PLANE, "shared-ground")
        scene.setEditableMesh(floor.id, MeshSculpting.createFromPrimitive(GameObjectType.PLANE))
        val ids = (0 until 12).map { index ->
            val character = scene.create(GameObjectType.CHARACTER, "crowd-$index")
            scene.setEditableMesh(character.id, characterMesh(
                Float3(0.75f + index * 0.025f, 0.85f + index * 0.035f, 0.8f + index * 0.02f)
            ))
            scene.setTransform(character.id, ObjectTransform(
                position = Float3(index * 1.4f, 0f, 0f),
                scale = Float3(0.7f + index * 0.04f, 0.7f + index * 0.04f, 0.7f + index * 0.04f)
            ))
            scene.generateAutoRig(character.id)
            scene.enableCharacterController(character.id)
            scene.setCharacterMoveInput(character.id, if (index % 2 == 0) 0.35f else -0.25f, 0.2f)
            character.id
        }
        repeat(90) {
            scene.advanceCharacterControllers(1f / 60f)
            scene.advanceRigAnimations(1f / 60f)
        }
        assertEquals(12, ids.mapNotNull(scene::find).size)
        val positions = ids.map { scene.find(it)!!.transform.position }
        assertTrue("each character should have its own evolving state", positions.distinct().size > 8)
        ids.forEach { id ->
            val obj = scene.find(id)!!
            assertNotNull(obj.autoRig)
            assertNotNull(obj.characterControllerState)
            assertTrue(obj.transform.position.x.isFinite() && obj.transform.position.z.isFinite())
            assertTrue(obj.autoRig!!.bones.all { it.rotationDegrees.x.isFinite() &&
                it.rotationDegrees.y.isFinite() && it.rotationDegrees.z.isFinite() })
        }
    }

    @Test
    fun rigGenerationAndSkinningPerformanceAndHeapUsageAreMeasured() {
        val mesh = characterMesh(Float3(1.05f, 1.2f, 0.95f))
        val runtime = Runtime.getRuntime()
        val heapBefore = runtime.totalMemory() - runtime.freeMemory()
        val started = System.nanoTime()
        var vertexOperations = 0L
        repeat(24) {
            val rig = AutoRigging.generate(mesh)
            val posed = AutoRigging.deform(mesh, rig)
            vertexOperations += posed.vertices.size.toLong()
            assertEquals(mesh.vertices.size, posed.vertices.size)
            assertTrue(posed.vertices.all { it.x.isFinite() && it.y.isFinite() && it.z.isFinite() })
        }
        val elapsedNanos = System.nanoTime() - started
        val heapAfter = runtime.totalMemory() - runtime.freeMemory()
        val heapDelta = heapAfter - heapBefore
        println("CHARACTER_PERF rig+skin iterations=24 verticesPerIteration=${mesh.vertices.size} " +
            "vertexOutputs=$vertexOperations elapsedMs=${elapsedNanos / 1_000_000.0} " +
            "heapDeltaBytes=$heapDelta maxHeapBytes=${runtime.maxMemory()}")
        assertTrue("benchmark must execute measurable work", vertexOperations >= mesh.vertices.size * 24L)
        assertTrue("elapsed time must be measured", elapsedNanos > 0L)
        assertTrue("heap metrics must be available", runtime.maxMemory() > 0L)
    }

    @Test
    fun sceneExportImportRoundTripPreservesCompleteCharacterDocument() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "round-trip-character")
        scene.setEditableMesh(character.id, characterMesh(Float3(0.9f, 1.25f, 1.1f)))
        scene.setTransform(character.id, ObjectTransform(
            position = Float3(2f, 0.4f, -3f),
            rotationDegrees = Float3(0f, 27f, 0f),
            scale = Float3(1.2f, 0.95f, 1.1f)
        ))
        scene.generateAutoRig(character.id)
        scene.generateFacialRig(character.id)
        scene.generateFacialBlendShapes(character.id)
        scene.enableCharacterController(character.id)
        scene.setCharacterMoveInput(character.id, 0.2f, -0.3f)
        val expected = scene.document()
        val project = Files.createTempDirectory("gplatform-export-import").toFile()
        try {
            val exported = GameObjectSceneStore.save(project, scene)
            assertTrue(exported.isFile && exported.length() > 0L)
            val imported = GameObjectSceneStore.load(project)
            val expectedJson = Json.encodeToString(GameObjectSceneDocument.serializer(), expected)
            val actualJson = Json.encodeToString(GameObjectSceneDocument.serializer(), imported.document())
            assertEquals(expectedJson, actualJson)
            assertEquals(character.id, imported.find(character.id)!!.id)
            assertNotNull(imported.find(character.id)!!.autoRig)
            assertNotNull(imported.find(character.id)!!.facialRig)
            assertNotNull(imported.find(character.id)!!.facialBlendShapes)
        } finally {
            project.deleteRecursively()
        }
    }

    @Test
    fun characterSaveRestoreRetainsAllConfiguredCharacterSubsystems() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "all-character-data")
        scene.setEditableMesh(character.id, characterMesh())
        scene.generateAutoRig(character.id)
        scene.generateFacialRig(character.id)
        scene.generateFacialBlendShapes(character.id)
        scene.enableCharacterController(character.id)
        scene.setCharacterMoveInput(character.id, 0.4f, 0.1f)
        scene.setCharacterBalanceSettings(character.id, CharacterBalanceSettings())
        scene.enableBodyPartCollisions(character.id)
        scene.setBodyPhysicsConstraintSettings(character.id, BodyPhysicsConstraintSettings())
        val before = scene.document()
        val json = Json.encodeToString(GameObjectSceneDocument.serializer(), before)
        val restoredDocument = Json.decodeFromString(GameObjectSceneDocument.serializer(), json)
        val restored = GameObjectScene(restoredDocument).find(character.id)!!
        val original = before.objects.single { it.id == character.id }

        assertEquals(original, restored)
        assertNotNull(restored.editableMesh)
        assertNotNull(restored.autoRig)
        assertNotNull(restored.facialRig)
        assertNotNull(restored.facialBlendShapes)
        assertNotNull(restored.characterControllerState)
        assertNotNull(restored.footIkSettings)
        assertNotNull(restored.footPlantState)
        assertNotNull(restored.characterBalanceSettings)
        assertNotNull(restored.characterBalanceState)
        assertNotNull(restored.bodyPartCollisionSettings)
        assertNotNull(restored.bodyPartCollisionState)
        assertNotNull(restored.bodyPhysicsConstraintSettings)
        assertNotNull(restored.bodyPhysicsConstraintState)
    }

    @Test
    fun windowsRuntimeSupportsNativeFilesystemAndCharacterRoundTrip() {
        val os = System.getProperty("os.name").orEmpty()
        assertTrue("This test must run on Windows, actual OS was: $os", os.startsWith("Windows", ignoreCase = true))
        assertTrue("Windows architecture must be reported", System.getProperty("os.arch").orEmpty().isNotBlank())
        val root = Files.createTempDirectory("GPlatform Windows Runtime 测試").toFile()
        try {
            val scene = GameObjectScene()
            val character = scene.create(GameObjectType.CHARACTER, "Windows Character")
            scene.setEditableMesh(character.id, characterMesh(Float3(0.95f, 1.1f, 1f)))
            scene.generateAutoRig(character.id)
            scene.enableCharacterController(character.id)
            scene.setCharacterMoveInput(character.id, 0.3f, 0.2f)
            repeat(20) {
                scene.advanceCharacterControllers(1f / 60f)
                scene.advanceRigAnimations(1f / 60f)
            }
            val file = GameObjectSceneStore.save(root, scene)
            assertTrue(file.canonicalPath.startsWith(File(root, "scenes").canonicalPath))
            val loaded = GameObjectSceneStore.load(root)
            assertEquals(scene.document(), loaded.document())
            assertTrue(file.readBytes().isNotEmpty())
            println("WINDOWS_RUNTIME os=$os arch=${System.getProperty("os.arch")} java=${System.getProperty("java.version")} " +
                "sceneBytes=${file.length()} characterCount=${loaded.all().count { it.type == GameObjectType.CHARACTER }}")
        } finally {
            root.deleteRecursively()
        }
    }
}
