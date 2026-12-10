package com.devimpact.gamestudio.core

/** Result of inserting a validated character package into an editable scene document. */
data class CharacterPackageSceneImportResult(
    val document: GameObjectSceneDocument,
    val objectId: String,
    val usedStoredEditableMesh: Boolean
)

/**
 * Turns a verified .gcharacter package into a real scene object.
 *
 * A saved EditableMesh is authoritative and is used byte-for-byte at the geometry-data
 * level. Older/procedural-only packages are converted from their generated glTF primitives.
 */
object CharacterPackageSceneImporter {
    fun append(
        loaded: LoadedCharacterPackage,
        existingDocument: GameObjectSceneDocument = GameObjectSceneDocument(),
        position: Float3 = Float3(1.25f, 0f, -5f)
    ): CharacterPackageSceneImportResult {
        val storedMesh = loaded.editableMesh
        val editable = storedMesh ?: editableMeshFromModel(loaded.model)
        val scene = GameObjectScene(existingDocument)
        val character = scene.create(GameObjectType.CHARACTER, loaded.manifest.definition.name)
        character.transform = character.transform.copy(position = position)
        scene.setEditableMesh(character.id, editable)

        loaded.model.primitives.firstOrNull()?.material?.let { source ->
            val color = Float3(
                source.baseColor.x.coerceIn(0f, 1f),
                source.baseColor.y.coerceIn(0f, 1f),
                source.baseColor.z.coerceIn(0f, 1f)
            )
            character.material = MaterialComponent(
                color = color,
                metallic = source.metallic,
                roughness = source.roughness.coerceIn(0.04f, 1f)
            )
            character.mesh = character.mesh?.copy(color = color)
        }
        return CharacterPackageSceneImportResult(
            document = scene.document(),
            objectId = character.id,
            usedStoredEditableMesh = storedMesh != null
        )
    }

    private fun editableMeshFromModel(model: GltfModel): EditableMesh {
        val vertices = mutableListOf<Float3>()
        val indices = mutableListOf<Int>()
        model.primitives.forEach { primitive ->
            val offset = vertices.size
            primitive.vertices.forEach { vertex ->
                vertices += Float3(vertex.position.x, vertex.position.y, vertex.position.z)
            }
            primitive.indices.forEach { index -> indices += offset + index }
        }
        require(vertices.size >= 4 && indices.size >= 6) {
            "The character package does not contain enough geometry to create a renderable scene mesh."
        }
        return EditableMesh(vertices, indices)
    }
}
