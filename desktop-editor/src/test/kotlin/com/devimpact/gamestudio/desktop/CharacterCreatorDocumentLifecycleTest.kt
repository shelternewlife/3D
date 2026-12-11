package com.devimpact.gamestudio.desktop

import com.devimpact.gamestudio.core.*
import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class CharacterCreatorDocumentLifecycleTest {
    private fun scene(): GameObjectSceneDocument {
        val scene = GameObjectScene()
        val root = scene.create(GameObjectType.CHARACTER, "Recovery Scout")
        scene.characterDefinitions = mapOf(root.id to CharacterDefinition(id = "recovery-scout", name = "Recovery Scout"))
        val mesh = MeshSculpting.createFromPrimitive(GameObjectType.CUBE, 4)
        scene.setEditableMesh(root.id, mesh)
        root.morphWeights = mapOf("blink_left" to 0.35f)
        root.material = MaterialComponent(color = Float3(0.2f, 0.4f, 0.7f), metallic = 0.3f, roughness = 0.55f)
        root.characterMaterialSet = CharacterMaterialSetComponent(
            listOf(CharacterMaterialLayerComponent(
                materialName = "skin", indexStart = 0, indexCount = mesh.indices.size,
                color = Float3(0.8f, 0.6f, 0.5f),
                baseColorImage = byteArrayOf(1, 3, 5, 7)
            ))
        )
        return scene.document()
    }

    @Test fun portableDocumentRoundTripPreservesSceneGeometryMorphsAndMaterialBytes() {
        val root = Files.createTempDirectory("gcreator-document").toFile()
        try {
            val store = CharacterCreatorDocumentStore(File(root, "app-data"))
            val target = File(root, "Scout.gcreator")
            val source = scene()
            val saved = store.save(target, source, "4f4df18c-1bb2-44b7-8db5-5d60b0dd0a01", "Scout", 100L)
            val loaded = store.load(target)
            assertEquals(saved.documentId, loaded.manifest.documentId)
            assertEquals(source.objects.size, loaded.scene.objects.size)
            assertEquals(source.objects.single().editableMesh, loaded.scene.objects.single().editableMesh)
            assertEquals(source.objects.single().morphWeights, loaded.scene.objects.single().morphWeights)
            assertEquals(source.characterDefinitions, loaded.scene.characterDefinitions)
            assertArrayEquals(
                source.objects.single().characterMaterialSet!!.layers.single().baseColorImage,
                loaded.scene.objects.single().characterMaterialSet!!.layers.single().baseColorImage
            )
        } finally { root.deleteRecursively() }
    }

    @Test fun overwriteCreatesVerifiedBackupAndPreservesLatestDocument() {
        val root = Files.createTempDirectory("gcreator-backup").toFile()
        try {
            val store = CharacterCreatorDocumentStore(File(root, "app-data"))
            val target = File(root, "Scout.gcreator")
            val id = "4f4df18c-1bb2-44b7-8db5-5d60b0dd0a01"
            val first = scene()
            store.save(target, first, id, "Scout", 100L)
            val secondScene = GameObjectScene(first).apply {
                val character = document().objects.first()
                setTransform(character.id, ObjectTransform(position = Float3(2f, 0f, 0f)))
            }.document()
            store.save(target, secondScene, id, "Scout", 100L)
            assertEquals(2f, store.load(target).scene.objects.single().transform.position.x)
            assertEquals(1, File(root, "app-data/backups/$id").listFiles()!!.count { it.extension == "gcreator" })
        } finally { root.deleteRecursively() }
    }

    @Test fun autosaveProducesDiscoverableRecoveryAndCanBeDiscarded() {
        val root = Files.createTempDirectory("gcreator-recovery").toFile()
        try {
            val store = CharacterCreatorDocumentStore(File(root, "app-data"))
            val id = "4f4df18c-1bb2-44b7-8db5-5d60b0dd0a01"
            val checkpoint = store.autosave(id, "Scout", scene(), 100L)
            val candidate = store.listRecoveries().single()
            assertEquals(checkpoint.canonicalFile, candidate.file.canonicalFile)
            assertEquals("AUTOSAVE", store.load(candidate.file).manifest.kind)
            assertTrue(store.discardRecovery(candidate))
            assertTrue(store.listRecoveries().isEmpty())
        } finally { root.deleteRecursively() }
    }

    @Test fun namedVersionsCanBeComparedLoadedAndDeleted() {
        val root = Files.createTempDirectory("gcreator-versions").toFile()
        try {
            val store = CharacterCreatorDocumentStore(File(root, "app-data"))
            val id = "4f4df18c-1bb2-44b7-8db5-5d60b0dd0a01"
            val first = store.createVersion(id, "Scout", scene(), 100L, "Initial", "Initial sculpt")
            val original = store.loadVersion(first).scene
            val changedScene = GameObjectScene(original).apply {
                val character = document().objects.first()
                setTransform(character.id, ObjectTransform(position = Float3(0f, 1f, 0f)))
            }.document()
            val second = store.createVersion(id, "Scout", changedScene, 100L, "Raised", "Raised character")
            assertEquals(2, store.listVersions(id).size)
            assertEquals("Raised", store.loadVersion(second).manifest.versionName)
            val comparison = store.compare(first, second)
            assertFalse(comparison.identical)
            assertEquals(1, comparison.changedObjectIds.size)
            assertTrue(store.deleteVersion(first))
            assertEquals(1, store.listVersions(id).size)
        } finally { root.deleteRecursively() }
    }

    @Test fun corruptedPackageIsRejectedInsteadOfPartiallyLoaded() {
        val root = Files.createTempDirectory("gcreator-corrupt").toFile()
        try {
            val store = CharacterCreatorDocumentStore(File(root, "app-data"))
            val target = File(root, "Scout.gcreator")
            store.save(target, scene(), "4f4df18c-1bb2-44b7-8db5-5d60b0dd0a01", "Scout", 100L)
            target.writeBytes(byteArrayOf(1, 2, 3, 4, 5))
            assertThrows(Exception::class.java) { store.load(target) }
        } finally { root.deleteRecursively() }
    }
}
