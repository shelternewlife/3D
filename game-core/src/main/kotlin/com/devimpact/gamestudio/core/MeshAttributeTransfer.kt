package com.devimpact.gamestudio.core

/** Transfers vertex-domain data when topology changes and vertex indices are no longer stable. */
data class MeshAttributeTransferResult(
    val mesh: EditableMesh,
    val rig: AutoRigComponent?,
    val facialBlendShapes: FacialBlendShapeComponent?,
    val mappedVertexCount: Int,
    val maximumProjectionDistance: Float
)

object MeshAttributeTransfer {
    private data class SourceTriangle(val vertices: IntArray, val cornerOffset: Int)
    private data class Sample(val triangle: IntArray, val barycentric: FloatArray, val distanceSquared: Float)

    /**
     * Projects each destination vertex onto the closest source triangle and uses its
     * barycentric coordinates to interpolate UVs, skin weights and every morph delta.
     * Source attributes are only transferred when their vertex-domain counts match.
     */
    fun transfer(
        source: EditableMesh,
        destination: EditableMesh,
        sourceRig: AutoRigComponent? = null,
        sourceMorphTargets: FacialBlendShapeComponent? = null,
        maximumDistanceRelative: Float = 0.08f
    ): MeshAttributeTransferResult {
        require(maximumDistanceRelative.isFinite() && maximumDistanceRelative > 0f && maximumDistanceRelative <= 1f)
        val triangles = sourceTriangles(source)
        require(triangles.isNotEmpty()) { "Attribute transfer requires source surface triangles." }
        val bounds = Float3(
            source.vertices.maxOf { it.x } - source.vertices.minOf { it.x },
            source.vertices.maxOf { it.y } - source.vertices.minOf { it.y },
            source.vertices.maxOf { it.z } - source.vertices.minOf { it.z }
        )
        val diagonal = length(bounds).coerceAtLeast(1e-5f)
        val maxDistanceSquared = (diagonal * maximumDistanceRelative) * (diagonal * maximumDistanceRelative)
        val samples = destination.vertices.map { point ->
            triangles.asSequence().map { sourceTriangle ->
                closestPointBarycentric(
                    point,
                    source.vertices[sourceTriangle.vertices[0]],
                    source.vertices[sourceTriangle.vertices[1]],
                    source.vertices[sourceTriangle.vertices[2]]
                ).let { (weights, distanceSquared) -> Sample(sourceTriangle.vertices, weights, distanceSquared) }
            }.minByOrNull { it.distanceSquared }!!
        }
        val tooFar = samples.indexOfFirst { it.distanceSquared > maxDistanceSquared }
        require(tooFar < 0) {
            "Attribute transfer rejected: destination vertex $tooFar is too far from the source surface."
        }

        val uvSets = destination.uvSets + source.uvSets.mapValues { (setIndex, values) ->
            require(values.size == source.vertices.size) { "UV set $setIndex does not match source vertex count." }
            samples.map { sample -> interpolatePair(values, sample) }
        }
        val cornerUvSets = destination.cornerUvSets + source.cornerUvSets.mapValues { (setIndex, values) ->
            require(values.size == source.indices.size) { "Corner UV set $setIndex does not match source triangle corners." }
            val sourceTriangles = sourceTriangles(source)
            destination.indices.chunked(3).flatMap { targetTriangle ->
                val center = Float3(
                    targetTriangle.map { destination.vertices[it].x }.average().toFloat(),
                    targetTriangle.map { destination.vertices[it].y }.average().toFloat(),
                    targetTriangle.map { destination.vertices[it].z }.average().toFloat()
                )
                val selected = sourceTriangles.minByOrNull { triangle ->
                    closestPointBarycentric(
                        center,
                        source.vertices[triangle.vertices[0]],
                        source.vertices[triangle.vertices[1]],
                        source.vertices[triangle.vertices[2]]
                    ).second
                }!!
                targetTriangle.map { vertex ->
                    val (barycentric, _) = closestPointBarycentric(
                        destination.vertices[vertex],
                        source.vertices[selected.vertices[0]],
                        source.vertices[selected.vertices[1]],
                        source.vertices[selected.vertices[2]]
                    )
                    interpolateCornerPair(values, selected.cornerOffset, barycentric)
                }
            }
        }
        val mesh = destination.copy(uvSets = uvSets, cornerUvSets = cornerUvSets)

        val rig = sourceRig?.let { original ->
            require(original.bindVertexCount == source.vertices.size && original.vertexWeights.size == source.vertices.size) {
                "Cannot preserve skin weights: the source rig is not bound to the source mesh vertex domain."
            }
            val transferred = samples.map { sample ->
                val merged = linkedMapOf<Int, Float>()
                sample.triangle.forEachIndexed { corner, vertex ->
                    val factor = sample.barycentric[corner]
                    original.vertexWeights[vertex].forEach { weight ->
                        merged[weight.boneIndex] = (merged[weight.boneIndex] ?: 0f) + weight.weight * factor
                    }
                }
                val strongest = merged.entries.filter { it.value > 1e-7f }
                    .sortedByDescending { it.value }.take(4)
                val total = strongest.sumOf { it.value.toDouble() }.toFloat().coerceAtLeast(1e-8f)
                strongest.map { VertexBoneWeight(it.key, it.value / total) }
                    .ifEmpty { listOf(VertexBoneWeight(0, 1f)) }
            }
            original.copy(vertexWeights = transferred, bindVertexCount = mesh.vertices.size)
        }

        val morphs = sourceMorphTargets?.let { original ->
            require(original.bindVertexCount == source.vertices.size &&
                original.targetDeltas.values.all { it.size == source.vertices.size }
            ) { "Cannot preserve morph targets: their source vertex domain does not match the mesh." }
            val targets = original.targetDeltas.mapValues { (_, deltas) ->
                samples.map { sample -> interpolate(deltas, sample) }
            }
            original.copy(bindVertexCount = mesh.vertices.size, targetDeltas = targets)
        }
        return MeshAttributeTransferResult(
            mesh = mesh,
            rig = rig,
            facialBlendShapes = morphs,
            mappedVertexCount = samples.size,
            maximumProjectionDistance = kotlin.math.sqrt(samples.maxOfOrNull { it.distanceSquared } ?: 0f)
        )
    }

    private fun sourceTriangles(mesh: EditableMesh): List<SourceTriangle> =
        mesh.indices.chunked(3).mapIndexedNotNull { triangleIndex, values ->
            val triangle = values.toIntArray()
            val a = mesh.vertices[triangle[0]]
            val b = mesh.vertices[triangle[1]]
            val c = mesh.vertices[triangle[2]]
            val ab = sub(b, a)
            val ac = sub(c, a)
            val areaVector = Float3(
                ab.y * ac.z - ab.z * ac.y,
                ab.z * ac.x - ab.x * ac.z,
                ab.x * ac.y - ab.y * ac.x
            )
            if (dot(areaVector, areaVector) > 1e-16f) SourceTriangle(triangle, triangleIndex * 3) else null
        }

    private fun interpolateCornerPair(
        values: List<Pair<Float, Float>>,
        offset: Int,
        weights: FloatArray
    ): Pair<Float, Float> {
        val a = values[offset]
        val b = values[offset + 1]
        val c = values[offset + 2]
        return (a.first * weights[0] + b.first * weights[1] + c.first * weights[2]) to
            (a.second * weights[0] + b.second * weights[1] + c.second * weights[2])
    }

    private fun interpolate(values: List<Float3>, sample: Sample): Float3 {
        val a = values[sample.triangle[0]]
        val b = values[sample.triangle[1]]
        val c = values[sample.triangle[2]]
        val w = sample.barycentric
        return Float3(
            a.x * w[0] + b.x * w[1] + c.x * w[2],
            a.y * w[0] + b.y * w[1] + c.y * w[2],
            a.z * w[0] + b.z * w[1] + c.z * w[2]
        )
    }

    private fun interpolatePair(values: List<Pair<Float, Float>>, sample: Sample): Pair<Float, Float> {
        val a = values[sample.triangle[0]]
        val b = values[sample.triangle[1]]
        val c = values[sample.triangle[2]]
        val w = sample.barycentric
        return (a.first * w[0] + b.first * w[1] + c.first * w[2]) to
            (a.second * w[0] + b.second * w[1] + c.second * w[2])
    }

    /** Closest point on triangle, returning barycentric weights and squared distance. */
    private fun closestPointBarycentric(p: Float3, a: Float3, b: Float3, c: Float3): Pair<FloatArray, Float> {
        val ab = sub(b, a); val ac = sub(c, a); val ap = sub(p, a)
        val d1 = dot(ab, ap); val d2 = dot(ac, ap)
        if (d1 <= 0f && d2 <= 0f) return floatArrayOf(1f, 0f, 0f) to distanceSquared(p, a)
        val bp = sub(p, b); val d3 = dot(ab, bp); val d4 = dot(ac, bp)
        if (d3 >= 0f && d4 <= d3) return floatArrayOf(0f, 1f, 0f) to distanceSquared(p, b)
        val vc = d1 * d4 - d3 * d2
        if (vc <= 0f && d1 >= 0f && d3 <= 0f) {
            val v = d1 / (d1 - d3)
            val q = add(a, mul(ab, v))
            return floatArrayOf(1f - v, v, 0f) to distanceSquared(p, q)
        }
        val cp = sub(p, c); val d5 = dot(ab, cp); val d6 = dot(ac, cp)
        if (d6 >= 0f && d5 <= d6) return floatArrayOf(0f, 0f, 1f) to distanceSquared(p, c)
        val vb = d5 * d2 - d1 * d6
        if (vb <= 0f && d2 >= 0f && d6 <= 0f) {
            val w = d2 / (d2 - d6)
            val q = add(a, mul(ac, w))
            return floatArrayOf(1f - w, 0f, w) to distanceSquared(p, q)
        }
        val va = d3 * d6 - d5 * d4
        if (va <= 0f && (d4 - d3) >= 0f && (d5 - d6) >= 0f) {
            val w = (d4 - d3) / ((d4 - d3) + (d5 - d6))
            val q = add(b, mul(sub(c, b), w))
            return floatArrayOf(0f, 1f - w, w) to distanceSquared(p, q)
        }
        val denominator = (va + vb + vc).coerceAtLeast(1e-20f)
        val v = vb / denominator
        val w = vc / denominator
        val q = add(a, add(mul(ab, v), mul(ac, w)))
        return floatArrayOf(1f - v - w, v, w) to distanceSquared(p, q)
    }

    private fun sub(a: Float3, b: Float3) = Float3(a.x-b.x, a.y-b.y, a.z-b.z)
    private fun add(a: Float3, b: Float3) = Float3(a.x+b.x, a.y+b.y, a.z+b.z)
    private fun mul(a: Float3, value: Float) = Float3(a.x*value, a.y*value, a.z*value)
    private fun dot(a: Float3, b: Float3) = a.x*b.x + a.y*b.y + a.z*b.z
    private fun distanceSquared(a: Float3, b: Float3) = dot(sub(a,b), sub(a,b))
    private fun length(a: Float3) = kotlin.math.sqrt(dot(a,a))
}
