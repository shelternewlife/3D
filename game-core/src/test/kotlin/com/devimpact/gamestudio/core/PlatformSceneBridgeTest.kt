package com.devimpact.gamestudio.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlatformSceneBridgeTest {
    @Test fun convertsPrimitiveObjectsAndKeepsTheirWorldTransformsAndMaterials() {
        val parent = GameObject(
            id = "parent",
            name = "Parent",
            type = GameObjectType.EMPTY_PARENT,
            transform = ObjectTransform(
                position = Float3(3f, 0f, 0f),
                scale = Float3(2f, 2f, 2f)
            )
        )
        val child = GameObject(
            id = "child",
            name = "Blue Cube",
            type = GameObjectType.CUBE,
            parentId = "parent",
            transform = ObjectTransform(position = Float3(1f, 2f, 0f)),
            mesh = MeshComponent(GameObjectType.CUBE),
            material = MaterialComponent(
                color = Float3(0.1f, 0.2f, 0.9f),
                metallic = 0.7f,
                roughness = 0.3f
            )
        )

        val result = PlatformSceneBridge.convert(GameObjectSceneDocument(objects = listOf(parent, child)).let {
            GameObjectScene(it).document()
        })
        val rendered = result.scene.visibleNodes().single()
        assertEquals(1, result.renderedObjectCount)
        assertEquals(MeshPrimitive.CUBE, rendered.second.primitive)
        assertEquals(Vec3(0.1f, 0.2f, 0.9f), rendered.second.material.baseColor)
        assertEquals(0.7f, rendered.second.material.metallic, 0.0001f)
        assertEquals(Vec3(5f, 4f, 0f), rendered.first.transform.position)
    }

    @Test fun editableMeshVerticesAndIndicesAreTransferredToThePlatformScene() {
        val character = GameObject(
            id = "sculpted-character",
            name = "Sculpted Character",
            type = GameObjectType.CHARACTER,
            mesh = MeshComponent(GameObjectType.CHARACTER),
            editableMesh = EditableMesh(
                vertices = listOf(
                    Float3(0f, 0f, 0f),
                    Float3(1f, 0f, 0f),
                    Float3(1f, 1f, 0f),
                    Float3(0f, 1f, 0f)
                ),
                indices = listOf(0, 1, 2, 0, 2, 3)
            )
        )
        val result = PlatformSceneBridge.convert(GameObjectSceneDocument(objects = listOf(character)))
        val asset = result.scene.visibleNodes().single().second
        assertEquals(1, result.renderedObjectCount)
        assertTrue(result.skippedObjectIds.isEmpty())
        assertEquals(4, asset.customVertices.size)
        assertEquals(listOf(0, 1, 2, 0, 2, 3), asset.customIndices)
    }


    @Test fun characterPackageImporterUsesSavedSculptMeshAndCreatesRenderableSceneObject() {
        val definition = CharacterDefinition(id = "character-import-test", name = "Imported Scout")
        val generated = CharacterBuildService.build(definition) as CharacterBuildResult.Success
        val sculpted = MeshSculpting.createFromPrimitive(GameObjectType.CUBE, 6)
        val loaded = LoadedCharacterPackage(
            manifest = CharacterAssetManifest(definition = definition, editableMesh = sculpted),
            model = generated.asset,
            assets = emptyMap()
        )

        val imported = CharacterPackageSceneImporter.append(loaded)
        val storedObject = imported.document.objects.single { it.id == imported.objectId }
        assertTrue(imported.usedStoredEditableMesh)
        assertEquals(sculpted, storedObject.editableMesh)

        val rendered = PlatformSceneBridge.convert(imported.document)
        val characterAsset = rendered.scene.visibleNodes().single().second
        assertEquals(1, rendered.renderedObjectCount)
        assertEquals(sculpted.vertices.size, characterAsset.customVertices.size)
        assertEquals(sculpted.indices, characterAsset.customIndices)
    }

    @Test fun inactiveParentHidesItsRenderableChildrenOnEveryPlatform() {
        val parent = GameObject(
            id = "hidden-parent",
            name = "Hidden Parent",
            type = GameObjectType.EMPTY_PARENT,
            active = false
        )
        val child = GameObject(
            id = "child-cube",
            name = "Child Cube",
            type = GameObjectType.CUBE,
            parentId = "hidden-parent",
            mesh = MeshComponent(GameObjectType.CUBE)
        )
        val result = PlatformSceneBridge.convert(GameObjectSceneDocument(objects = listOf(parent, child)))
        assertEquals(0, result.renderedObjectCount)
    }

    @Test fun sceneDocumentCodecRoundTripsTheSharedFormat() {
        val document = GameObjectSceneDocument(
            objects = listOf(
                GameObject(
                    id = "sphere",
                    name = "Shared Sphere",
                    type = GameObjectType.SPHERE,
                    mesh = MeshComponent(GameObjectType.SPHERE),
                    transform = ObjectTransform(position = Float3(1f, 2f, 3f))
                )
            )
        )
        val encoded = GameObjectSceneStore.encodeDocument(document)
        val decoded = GameObjectSceneStore.decodeDocument(encoded)
        assertEquals(document, decoded)
        assertEquals(1, PlatformSceneBridge.convert(decoded).renderedObjectCount)
    }
}
