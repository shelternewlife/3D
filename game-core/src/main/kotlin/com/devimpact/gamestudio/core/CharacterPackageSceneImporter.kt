package com.devimpact.gamestudio.core

/** Result of inserting a validated character package into an editable scene document. */
data class CharacterPackageSceneImportResult(
    val document: GameObjectSceneDocument,
    val objectId: String,
    val usedStoredEditableMesh: Boolean,
    val materialAssignmentsApplied: Boolean = false,
    val materialAssignmentWarning: String? = null
)

/**
 * Turns a verified .gcharacter package into a real scene object.
 *
 * A saved EditableMesh is authoritative and is used byte-for-byte at the geometry-data
 * level. Older/procedural-only packages are converted from their generated glTF primitives.
 */
private fun GltfTextureBinding.toSceneBinding() = CharacterTextureBindingComponent(
    texCoord = texCoord,
    offset = offset,
    scale = scale,
    rotation = rotation,
    wrapS = wrapS,
    wrapT = wrapT,
    minFilter = minFilter,
    magFilter = magFilter
)

object CharacterPackageSceneImporter {
    fun append(
        loaded: LoadedCharacterPackage,
        existingDocument: GameObjectSceneDocument = GameObjectSceneDocument(),
        position: Float3 = Float3(1.25f, 0f, -5f)
    ): CharacterPackageSceneImportResult {
        val definition = when (val outcome = CharacterSchemaMigrationService.migrate(loaded.manifest.definition)) {
            is CharacterSchemaMigrationOutcome.Success -> outcome.result.definition
            is CharacterSchemaMigrationOutcome.Failure -> throw IllegalArgumentException(
                "Character package schema migration failed: ${outcome.errors.joinToString("; ")}"
            )
        }
        val storedMesh = loaded.editableMesh
        val editable = storedMesh ?: editableMeshFromModel(loaded.model)
        val scene = GameObjectScene(existingDocument)
        val character = scene.create(GameObjectType.CHARACTER, definition.name)
        scene.characterDefinitions = scene.characterDefinitions + (character.id to definition)
        character.transform = character.transform.copy(position = position)
        scene.setEditableMesh(character.id, editable)

        val generatedMesh = editableMeshFromModel(loaded.model)
        val materialTopologyMatches = editable.vertices.size == generatedMesh.vertices.size &&
            editable.indices == generatedMesh.indices
        val materialSet = materialSetForModel(loaded.model)
        if (materialTopologyMatches && materialSet != null) {
            character.characterMaterialSet = materialSet
            val first = materialSet.layers.first()
            character.material = MaterialComponent(first.color, first.metallic, first.roughness, first.emissive)
            character.mesh = character.mesh?.copy(color = first.color)
        }
        return CharacterPackageSceneImportResult(
            document = scene.document(),
            objectId = character.id,
            usedStoredEditableMesh = storedMesh != null,
            materialAssignmentsApplied = materialTopologyMatches && materialSet != null,
            materialAssignmentWarning = if (materialSet != null && !materialTopologyMatches) {
                "The stored sculpt mesh topology differs from the generated primitive layout; per-primitive materials were retained by the package but cannot be mapped safely onto this mesh."
            } else null
        )
    }

    fun materialSetForPrimitive(
        primitive: GltfPrimitive,
        indexCountOverride: Int? = null
    ): CharacterMaterialSetComponent {
        val source = primitive.material
        val color = Float3(
            source.baseColor.x.coerceIn(0f, 1f),
            source.baseColor.y.coerceIn(0f, 1f),
            source.baseColor.z.coerceIn(0f, 1f)
        )
        return CharacterMaterialSetComponent(
            listOf(
                CharacterMaterialLayerComponent(
                    materialName = source.name,
                    indexStart = 0,
                    indexCount = indexCountOverride ?: primitive.indices.size,
                    color = color,
                    alpha = source.alpha.coerceIn(0f, 1f),
                    metallic = source.metallic.coerceIn(0f, 1f),
                    roughness = source.roughness.coerceIn(0f, 1f),
                    emissive = Float3(
                        source.emissive.x.coerceIn(0f, 1f),
                        source.emissive.y.coerceIn(0f, 1f),
                        source.emissive.z.coerceIn(0f, 1f)
                    ),
                    baseColorImage = source.baseColorImage?.copyOf(),
                    metallicRoughnessImage = source.metallicRoughnessImage?.copyOf(),
                    normalImage = source.normalImage?.copyOf(),
                    occlusionImage = source.occlusionImage?.copyOf(),
                    emissiveImage = source.emissiveImage?.copyOf(),
                    normalScale = source.normalScale,
                    occlusionStrength = source.occlusionStrength,
                    emissiveFactor = Float3(source.emissiveFactor.x, source.emissiveFactor.y, source.emissiveFactor.z),
                    doubleSided = source.doubleSided,
                    baseColorTextureBinding = source.baseColorTextureBinding.toSceneBinding(),
                    metallicRoughnessTextureBinding = source.metallicRoughnessTextureBinding.toSceneBinding(),
                    normalTextureBinding = source.normalTextureBinding.toSceneBinding(),
                    occlusionTextureBinding = source.occlusionTextureBinding.toSceneBinding(),
                    emissiveTextureBinding = source.emissiveTextureBinding.toSceneBinding()
                )
            )
        )
    }

    fun materialSetForModel(model: GltfModel): CharacterMaterialSetComponent? {
        if (model.primitives.isEmpty()) return null
        val layers = mutableListOf<CharacterMaterialLayerComponent>()
        var indexStart = 0
        model.primitives.forEach { primitive ->
            val layer = materialSetForPrimitive(primitive).layers.single()
            layers += layer.copy(indexStart = indexStart)
            indexStart += primitive.indices.size
        }
        return CharacterMaterialSetComponent(layers)
    }

    fun editableMeshFromPrimitive(primitive: GltfPrimitive): EditableMesh {
        val uvChannels = (0..7).associateWith { channel ->
            primitive.vertices.map { it.uvSet(channel) }
        }.filterValues { values -> values.any { it != (0f to 0f) } }
        return EditableMesh(
            vertices = primitive.vertices.map { Float3(it.position.x, it.position.y, it.position.z) },
            indices = primitive.indices.toList(),
            quadFaces = primitive.quadFaces,
            uvSets = uvChannels
        )
    }

    private fun editableMeshFromModel(model: GltfModel): EditableMesh {
        val vertices = mutableListOf<Float3>()
        val indices = mutableListOf<Int>()
        val uvChannels = (0..7).associateWith { mutableListOf<Pair<Float, Float>>() }
        model.primitives.forEach { primitive ->
            val offset = vertices.size
            primitive.vertices.forEach { vertex ->
                vertices += Float3(vertex.position.x, vertex.position.y, vertex.position.z)
                (0..7).forEach { channel -> uvChannels.getValue(channel) += vertex.uvSet(channel) }
            }
            primitive.indices.forEach { index -> indices += offset + index }
        }
        require(vertices.size >= 4 && indices.size >= 6) {
            "The character package does not contain enough geometry to create a renderable scene mesh."
        }
        return EditableMesh(vertices, indices, uvSets = uvChannels.filterValues { it.any { uv -> uv != (0f to 0f) } })
    }
}
