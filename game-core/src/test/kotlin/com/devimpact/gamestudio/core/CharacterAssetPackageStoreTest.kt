package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class CharacterAssetPackageStoreTest {
    private fun definition() = CharacterDefinition(
        id = "character-scout",
        name = "Scout",
        body = CharacterBodyDefinition(heightMeters = 1.82f, muscularity = 0.62f),
        appearance = CharacterAppearanceDefinition(hairColor = "BROWN"),
        morphWeights = mapOf("eye_blink" to 0.2f),
        tags = setOf("military", "scout")
    )

    @Test fun packageRoundTripRestoresDefinitionAssetsAndRebuiltGeometry() {
        val directory = createTempDir(prefix = "gplatform-character-")
        try {
            val file = File(directory, "scout.gcharacter")
            val texture = byteArrayOf(1, 2, 3, 4, 5, 6)
            val source = definition()
            val sculpted = MeshSculpting.applyBrush(
                MeshSculpting.createFromPrimitive(GameObjectType.CUBE, 8),
                center = Float3(0f, 0f, 0.5f), radius = 0.8f, strength = 0.12f,
                brush = MeshSculptBrush.INFLATE
            )
            val bindings = listOf(CharacterMaterialAssetBinding(CharacterMaterialSlot.BASE_COLOR, "textures/cloth.bin"))
            val eyeMotion = EyeMotionControls(yawLeftDegrees = 12f, pitchRightDegrees = -6f, blinkLeft = 0.5f)
            val lipControls = LipGeometryControls(upperRaise = 0.35f, lowerThickness = 0.42f, pucker = 0.6f, leftCorner = -0.2f, rightCorner = 0.3f, symmetry = false)
            CharacterAssetPackageStore.save(
                file, source,
                mapOf("textures/cloth.bin" to texture, "notes/readme.txt" to "asset".toByteArray()),
                editableMesh = sculpted,
                materialBindings = bindings,
                eyeMotion = eyeMotion,
                lipGeometryControls = lipControls
            )
            val loaded = CharacterAssetPackageStore.load(file)

            assertEquals(source, loaded.manifest.definition)
            assertArrayEquals(texture, loaded.assets.getValue("textures/cloth.bin"))
            assertEquals("asset", loaded.assets.getValue("notes/readme.txt").toString(Charsets.UTF_8))
            assertTrue(loaded.model.vertexCount > 0)
            assertTrue(loaded.model.triangleCount > 0)
            assertEquals(CharacterBuildService.GENERATOR_ID, loaded.manifest.generator)
            assertEquals(sculpted, loaded.editableMesh)
            assertEquals(sculpted.vertices, loaded.editableMesh?.vertices)
            assertEquals(bindings.single(), loaded.manifest.materialBindings.single())
            assertEquals(eyeMotion, loaded.manifest.eyeMotion)
            assertEquals(lipControls, loaded.manifest.lipGeometryControls)
            assertTrue(loaded.model.primitives.any { it.name == "eye-white-left" })
            assertTrue(loaded.model.primitives.any { it.name == "eye-white-right" })
            assertArrayEquals(texture, loaded.materialBindings.getValue("*" to CharacterMaterialSlot.BASE_COLOR).second)
            assertTrue(loaded.model.primitives.any { it.material.baseColorImage?.contentEquals(texture) == true })
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun packageImportTransfersEveryResolvedPrimitiveMaterialIntoScene() {
        val built = CharacterBuildService.build(definition()) as CharacterBuildResult.Success
        val texture = byteArrayOf(11, 22, 33, 44)
        val assets = mapOf("textures/all-materials.bin" to texture)
        val bindings = listOf(
            CharacterMaterialAssetBinding(
                CharacterMaterialSlot.BASE_COLOR,
                "textures/all-materials.bin",
                materialName = "*"
            ),
            CharacterMaterialAssetBinding(
                CharacterMaterialSlot.NORMAL,
                "textures/all-materials.bin",
                materialName = "*"
            ),
            CharacterMaterialAssetBinding(
                CharacterMaterialSlot.METALLIC_ROUGHNESS,
                "textures/all-materials.bin",
                materialName = "*"
            ),
            CharacterMaterialAssetBinding(
                CharacterMaterialSlot.OCCLUSION,
                "textures/all-materials.bin",
                materialName = "*"
            ),
            CharacterMaterialAssetBinding(
                CharacterMaterialSlot.EMISSIVE,
                "textures/all-materials.bin",
                materialName = "*"
            )
        )
        val resolved = CharacterAssetPackageStore.resolveMaterialBindings(built.asset, assets, bindings)
        val manifest = CharacterAssetManifest(
            definition = definition(),
            assets = listOf(CharacterAssetFile("textures/all-materials.bin", texture.size.toLong(), "test")),
            materialBindings = bindings
        )
        val loaded = LoadedCharacterPackage(
            manifest = manifest,
            model = resolved,
            assets = assets,
            editableMesh = null,
            materialBindings = mapOf(
                ("*" to CharacterMaterialSlot.BASE_COLOR) to ("textures/all-materials.bin" to texture),
                ("*" to CharacterMaterialSlot.NORMAL) to ("textures/all-materials.bin" to texture),
                ("*" to CharacterMaterialSlot.METALLIC_ROUGHNESS) to ("textures/all-materials.bin" to texture),
                ("*" to CharacterMaterialSlot.OCCLUSION) to ("textures/all-materials.bin" to texture),
                ("*" to CharacterMaterialSlot.EMISSIVE) to ("textures/all-materials.bin" to texture)
            )
        )

        val imported = CharacterPackageSceneImporter.append(loaded)
        val character = GameObjectScene(imported.document).find(imported.objectId)!!
        val layers = character.characterMaterialSet!!.layers

        assertTrue(imported.materialAssignmentsApplied)
        assertNull(imported.materialAssignmentWarning)
        assertEquals(resolved.primitives.size, layers.size)
        assertEquals(resolved.primitives.sumOf { it.indices.size }, layers.sumOf { it.indexCount })
        assertEquals(0, layers.first().indexStart)
        assertArrayEquals(texture, layers.first().baseColorImage)
        assertArrayEquals(texture, layers.first().normalImage)
        assertArrayEquals(texture, layers.first().metallicRoughnessImage)
        assertArrayEquals(texture, layers.first().occlusionImage)
        assertArrayEquals(texture, layers.first().emissiveImage)
        assertTrue(character.editableMesh!!.uvSets.isNotEmpty())
    }

    @Test fun packageRoundTripRestoresAnatomicalMusclesAndSimulationSettings() {
        val directory = createTempDir(prefix = "gplatform-muscle-package-")
        try {
            val file = File(directory, "muscles.gcharacter")
            val anatomy = AnatomicalMuscleDefinition(
                id = "biceps-left", name = "Biceps Brachii", region = "upper-arm",
                origin = Float3(-0.08f, 0.35f, 0f), insertion = Float3(-0.08f, 0.05f, 0f),
                fiberDirection = Float3(0f, -1f, 0f), physiologicalCrossSectionArea = 0.0008f,
                optimalFiberLength = 0.28f, tendonSlackLength = 0.12f, tendonStiffness = 12000f,
                tendonDamping = 15f, maximumIsometricForce = 350f, maximumContractionVelocity = 8f
            )
            val attachment = MuscleAttachment(
                id = anatomy.id, origin = anatomy.origin, insertion = anatomy.insertion,
                influenceRadius = 0.09f, activation = 0.25f
            )
            val settings = MuscleSimulationSettings(tissueStiffness = 0.42f, relaxationIterations = 5,
                maximumVertexDisplacement = 0.18f)
            CharacterAssetPackageStore.save(
                file, definition(), muscleAnatomy = listOf(anatomy),
                muscleAttachments = listOf(attachment), muscleSettings = settings
            )
            val loaded = CharacterAssetPackageStore.load(file)
            assertEquals(2, loaded.manifest.formatVersion)
            assertEquals(listOf(anatomy), loaded.manifest.muscleAnatomy)
            assertEquals(listOf(attachment), loaded.manifest.muscleAttachments)
            assertEquals(settings, loaded.manifest.muscleSettings)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun packageRoundTripPreservesFacialRigAndBlendShapeDefinitionsAndWeights() {
        val directory = createTempDir(prefix = "gplatform-facial-package-")
        try {
            val file = File(directory, "facial.gcharacter")
            val skin = ProceduralCharacterGenerator.create().primitives.first { it.name == "skin" }
            val mesh = EditableMesh(
                vertices = skin.vertices.map { Float3(it.position.x, it.position.y, it.position.z) },
                indices = skin.indices.toList(),
                quadFaces = skin.quadFaces
            )
            val rig = FacialRigging.setControl(FacialRigging.generate(mesh), "jaw_open", 0.35f)
            val shapes = FacialBlendShapes.setWeight(
                FacialBlendShapes.setWeight(FacialBlendShapes.generate(mesh), "smile", 0.72f),
                "blink_left", 0.41f
            )
            val source = definition().copy(facialRig = rig, facialBindMesh = mesh, facialBlendShapes = shapes)

            CharacterAssetPackageStore.save(file, source, editableMesh = mesh)
            val loaded = CharacterAssetPackageStore.load(file)

            assertEquals(rig, loaded.manifest.definition.facialRig)
            assertEquals(mesh, loaded.manifest.definition.facialBindMesh)
            assertEquals(shapes, loaded.manifest.definition.facialBlendShapes)
            assertEquals(source, loaded.manifest.definition)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun packageSaveMigratesLegacyDefinitionAndPersistsSkeletonProfileReference() {
        val directory = createTempDir(prefix = "gplatform-schema-package-")
        try {
            val legacyFile = File(directory, "legacy.gcharacter")
            val legacy = definition().copy(schemaVersion = 1)
            CharacterAssetPackageStore.save(legacyFile, legacy)
            val migrated = CharacterAssetPackageStore.load(legacyFile)
            assertEquals(CharacterDefinition.CURRENT_SCHEMA_VERSION, migrated.manifest.definition.schemaVersion)
            assertNull(migrated.manifest.definition.skeletonProfile)

            val profiledFile = File(directory, "profiled.gcharacter")
            val profiled = definition().copy(skeletonProfile = CharacterSkeletonProfiles.HUMAN)
            CharacterAssetPackageStore.save(profiledFile, profiled)
            val restored = CharacterAssetPackageStore.load(profiledFile)
            assertEquals(CharacterSkeletonProfiles.HUMAN, restored.manifest.definition.skeletonProfile)
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun saveRejectsUnsafeAssetPaths() {
        val directory = createTempDir(prefix = "gplatform-character-")
        try {
            val file = File(directory, "unsafe.gcharacter")
            assertThrows(IllegalArgumentException::class.java) {
                CharacterAssetPackageStore.save(file, definition(), mapOf("../outside.bin" to byteArrayOf(1)))
            }
            assertFalse(file.exists())
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun loadRejectsModifiedAssetBytes() {
        val directory = createTempDir(prefix = "gplatform-character-")
        try {
            val file = File(directory, "tampered.gcharacter")
            CharacterAssetPackageStore.save(file, definition(), mapOf("textures/base.bin" to byteArrayOf(1, 2, 3)))
            val rewritten = File(directory, "rewritten.zip")
            ZipOutputStream(FileOutputStream(rewritten)).use { zip ->
                java.util.zip.ZipInputStream(file.inputStream()).use { input ->
                    while (true) {
                        val entry = input.nextEntry ?: break
                        val bytes = input.readBytes()
                        zip.putNextEntry(ZipEntry(entry.name))
                        zip.write(if (entry.name == "assets/textures/base.bin") byteArrayOf(9, 9, 9) else bytes)
                        zip.closeEntry()
                    }
                }
            }
            assertThrows(IllegalArgumentException::class.java) {
                CharacterAssetPackageStore.load(rewritten)
            }
        } finally {
            directory.deleteRecursively()
        }
    }


    @Test fun saveRejectsMaterialBindingToMissingAsset() {
        val directory = createTempDir(prefix = "gplatform-character-")
        try {
            assertThrows(IllegalArgumentException::class.java) {
                CharacterAssetPackageStore.save(
                    File(directory, "missing-material.gcharacter"), definition(),
                    materialBindings = listOf(
                        CharacterMaterialAssetBinding(CharacterMaterialSlot.NORMAL, "textures/not-in-package.png")
                    )
                )
            }
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test fun saveRejectsInvalidCharacterDefinition() {
        val directory = createTempDir(prefix = "gplatform-character-")
        try {
            val invalid = definition().copy(body = CharacterBodyDefinition(heightMeters = 3.5f))
            assertThrows(IllegalArgumentException::class.java) {
                CharacterAssetPackageStore.save(File(directory, "invalid.gcharacter"), invalid)
            }
        } finally {
            directory.deleteRecursively()
        }
    }
}
