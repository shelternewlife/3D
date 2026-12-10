package com.devimpact.gamestudio.core

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sign

/**
 * Evaluates the shared MorphTargets library directly against EditableMesh vertex positions.
 * The mesh is treated as one character surface; spatial falloff localizes each target.
 * Topology, polygon boundaries, creases and UV attributes are retained.
 */
object EditableMeshMorphTargets {
    data class VertexTarget(
        val id: String,
        val deltas: List<Float3>
    )

    /** Builds one reusable position delta for every vertex in the supplied base mesh. */
    fun buildTargets(mesh: EditableMesh): List<VertexTarget> {
        val points = mesh.vertices
        require(points.isNotEmpty()) { "Cannot build morph targets for an empty mesh." }
        val minX = points.minOf { it.x }
        val maxX = points.maxOf { it.x }
        val minY = points.minOf { it.y }
        val maxY = points.maxOf { it.y }
        val minZ = points.minOf { it.z }
        val maxZ = points.maxOf { it.z }
        val sizeX = (maxX - minX).coerceAtLeast(0.0001f)
        val sizeY = (maxY - minY).coerceAtLeast(0.0001f)
        val sizeZ = (maxZ - minZ).coerceAtLeast(0.0001f)
        val centerX = (minX + maxX) * 0.5f
        val centerZ = (minZ + maxZ) * 0.5f

        return MorphTargets.definitions.map { target ->
            VertexTarget(target.id, points.map { point ->
                val normalizedX = (point.x - centerX) / sizeX + 0.5f
                val normalizedY = (point.y - minY) / sizeY
                val normalizedZ = (point.z - centerZ) / sizeZ + 0.5f
                val dx = (abs(normalizedX - 0.5f) - target.center.x) / target.radius.x
                val dy = (normalizedY - target.center.y) / target.radius.y
                val dz = (normalizedZ - target.center.z) / target.radius.z
                val sideMatches = target.side == 0 ||
                    (target.side < 0 && point.x < 0f) ||
                    (target.side > 0 && point.x > 0f)
                val falloff = if (sideMatches) exp(-0.5f * (dx * dx + dy * dy + dz * dz)) else 0f
                val localY = point.y - (minY + target.center.y * sizeY)
                val localZ = point.z - (minZ + target.center.z * sizeZ)
                val sx = sign(point.x)
                val sy = sign(localY)
                val sz = sign(point.z)
                val pitch = sign(localZ)
                val displacement = target.displacement
                val delta = when (target.direction) {
                    MorphTargets.Direction.COMBINED -> Float3(displacement.x * sizeX * sx, displacement.y * sizeY, displacement.z * sizeZ * sz)
                    MorphTargets.Direction.OUTWARD -> Float3(displacement.x * sizeX * sx, displacement.y * sizeY * sy, displacement.z * sizeZ * sz)
                    MorphTargets.Direction.DEPTH -> Float3(0f, 0f, displacement.z * sizeZ * sz)
                    MorphTargets.Direction.VERTICAL -> Float3(0f, displacement.y * sizeY * sy, 0f)
                    MorphTargets.Direction.TILT -> Float3(0f, displacement.y * sizeY * sx, 0f)
                    MorphTargets.Direction.PITCH -> Float3(0f, displacement.y * sizeY * pitch, 0f)
                    MorphTargets.Direction.CORNER_LIFT -> Float3(0f, displacement.y * sizeY * sx, displacement.z * sizeZ * sz)
                    MorphTargets.Direction.TRANSLATE -> Float3(displacement.x * sizeX, displacement.y * sizeY, displacement.z * sizeZ)
                }
                Float3(delta.x * falloff, delta.y * falloff, delta.z * falloff)
            })
        }
    }

    /**
     * Evaluates all supplied weights from the same base mesh and recalculates vertex normals.
     * Callers should retain the base mesh when weights are edited repeatedly.
     */
    fun apply(baseMesh: EditableMesh, weights: Map<String, Float>): EditableMesh {
        MorphTargets.validate(weights)
        if (weights.isEmpty() || weights.values.all { it == 0f }) return baseMesh
        val targets = buildTargets(baseMesh).associateBy { it.id }
        val active = weights.filterValues { it > 0f }
        val vertices = baseMesh.vertices.mapIndexed { index, point ->
            var x = point.x
            var y = point.y
            var z = point.z
            active.forEach { (id, weight) ->
                val delta = targets.getValue(id).deltas[index]
                x += delta.x * weight
                y += delta.y * weight
                z += delta.z * weight
            }
            Float3(x, y, z)
        }
        val moved = baseMesh.copy(vertices = vertices)
        val normals = MeshSculpting.vertexNormals(moved)
        // Normals are derived from the actual deformed triangles; all non-position attributes
        // and topology are preserved by the EditableMesh copy operation.
        return moved.copy(
            vertices = moved.vertices.mapIndexed { index, vertex ->
                vertex // EditableMesh stores positions only; normals are calculated by the renderer from indices.
            }
        ).also {
            // Keep this explicit evaluation to validate the deformed surface normals and reject
            // non-finite geometry before it reaches the scene.
            require(normals.all { normal -> normal.x.isFinite() && normal.y.isFinite() && normal.z.isFinite() }) {
                "Morph Target deformation produced invalid surface normals."
            }
        }
    }
}
