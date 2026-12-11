package com.devimpact.gamestudio.core

/**
 * Applies face/body blend-shapes to an existing character model while enforcing
 * exact topology preservation. This operates on the supplied mesh; it does not
 * regenerate vertices, indices, polygon faces, or feature-loop connectivity.
 */
object CharacterTopologyDeformer {
    data class DeformationReport(
        val primitiveCount: Int,
        val vertexCount: Int,
        val triangleCount: Int,
        val movedVertexCount: Int,
        val preservedQuadFaceCount: Int,
        val preservedFeatureLoopCount: Int,
        val appliedMorphWeights: Map<String, Float>
    )

    data class Result(val model: GltfModel, val report: DeformationReport)

    fun applyMorphs(model: GltfModel, weights: Map<String, Float>): Result {
        MorphTargets.validate(weights)
        val before = model.primitives
        val deformed = MorphTargets.apply(model, weights)
        require(before.size == deformed.primitives.size) {
            "Topology-preserving deformation changed the primitive count."
        }

        var movedVertices = 0
        var quadFaces = 0
        var featureLoops = 0
        var triangles = 0
        before.indices.forEach { primitiveIndex ->
            val original = before[primitiveIndex]
            val updated = deformed.primitives[primitiveIndex]
            require(original.name == updated.name) { "Deformation changed primitive ordering or names." }
            require(original.vertices.size == updated.vertices.size) {
                "Deformation changed vertex count for primitive '" + original.name + "'."
            }
            require(original.indices.contentEquals(updated.indices)) {
                "Deformation changed triangle connectivity for primitive '" + original.name + "'."
            }
            require(original.quadFaces == updated.quadFaces) {
                "Deformation changed quad topology for primitive '" + original.name + "'."
            }
            require(original.quadFeatureLoops == updated.quadFeatureLoops) {
                "Deformation changed facial feature loops for primitive '" + original.name + "'."
            }
            original.vertices.indices.forEach { vertexIndex ->
                if (original.vertices[vertexIndex].position != updated.vertices[vertexIndex].position) movedVertices++
            }
            quadFaces += original.quadFaces.size
            featureLoops += original.quadFeatureLoops.size
            triangles += original.indices.size / 3
        }
        return Result(
            model = deformed,
            report = DeformationReport(
                primitiveCount = deformed.primitives.size,
                vertexCount = deformed.primitives.sumOf { it.vertices.size },
                triangleCount = triangles,
                movedVertexCount = movedVertices,
                preservedQuadFaceCount = quadFaces,
                preservedFeatureLoopCount = featureLoops,
                appliedMorphWeights = weights.filterValues { it > 0f }.toMap()
            )
        )
    }
}
