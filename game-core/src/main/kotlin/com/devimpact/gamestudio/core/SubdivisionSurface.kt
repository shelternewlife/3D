package com.devimpact.gamestudio.core

import kotlin.math.*

/** Catmull-Clark subdivision controls and polygon result. */
@kotlinx.serialization.Serializable
data class SubdivisionSettings(
    val levels: Int = 1,
    val smoothness: Float = 1f
) {
    init {
        require(levels in 1..4)
        require(smoothness.isFinite() && smoothness in 0f..1f)
    }
}

/**
 * Catmull-Clark subdivision for polygon meshes.
 *
 * Edge crease weights use the 0..10 semi-sharp convention. Boundary edges are
 * treated as infinitely sharp. Explicit crease values decay by one per level.
 */
object SubdivisionSurface {
    fun subdivide(source: QuadMesh, levels: Int = 1, smoothness: Float = 1f): QuadMesh {
        require(levels in 1..4)
        require(smoothness.isFinite() && smoothness in 0f..1f)
        var mesh = source
        repeat(levels) { mesh = subdivideOnce(mesh, smoothness) }
        return mesh
    }

    fun setCrease(mesh: QuadMesh, a: Int, b: Int, weight: Float): QuadMesh {
        require(a in mesh.vertices.indices && b in mesh.vertices.indices && a != b)
        require(weight.isFinite() && weight in 0f..10f)
        val edge = QuadMesh.edgeKey(a, b)
        require(mesh.edgeUseCounts().containsKey(edge)) { "Crease can only be assigned to an existing edge." }
        val updated = mesh.creaseWeights.toMutableMap()
        if (weight <= 0f) updated.remove(edge) else updated[edge] = weight
        return mesh.copy(creaseWeights = updated)
    }

    fun creaseWeight(mesh: QuadMesh, a: Int, b: Int): Float =
        mesh.creaseWeights[QuadMesh.edgeKey(a, b)] ?: 0f

    private fun blend(a: Float3, b: Float3, t: Float) =
        Float3(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.z + (b.z - a.z) * t)

    private fun average(points: List<Float3>): Float3 {
        require(points.isNotEmpty())
        return Float3(points.sumOf { it.x.toDouble() }.toFloat() / points.size,
            points.sumOf { it.y.toDouble() }.toFloat() / points.size,
            points.sumOf { it.z.toDouble() }.toFloat() / points.size)
    }

    private fun subdivideOnce(mesh: QuadMesh, smoothness: Float): QuadMesh {
        val faces = mesh.faces
        val vertices = mesh.vertices
        val edgeFaces = linkedMapOf<Long, MutableList<Int>>()
        val vertexFaces = Array(vertices.size) { mutableListOf<Int>() }
        val vertexEdges = Array(vertices.size) { linkedSetOf<Long>() }
        faces.forEachIndexed { fi, face ->
            face.forEach { vertexFaces[it].add(fi) }
            face.indices.forEach { i ->
                val edge = QuadMesh.edgeKey(face[i], face[(i + 1) % face.size])
                edgeFaces.getOrPut(edge) { mutableListOf() }.add(fi)
                vertexEdges[face[i]].add(edge)
                vertexEdges[face[(i + 1) % face.size]].add(edge)
            }
        }
        require(vertices.size + edgeFaces.size + faces.size <= 100_000) {
            "Subdivision would exceed the 100,000 vertex safety limit."
        }
        val facePoints = faces.map { face -> average(face.map { vertices[it] }) }
        val edgePoints = linkedMapOf<Long, Float3>()
        edgeFaces.forEach { (edge, adjacent) ->
            val a = QuadMesh.edgeA(edge); val b = QuadMesh.edgeB(edge)
            val midpoint = blend(vertices[a], vertices[b], .5f)
            val smoothPoint = if (adjacent.size == 2) {
                val f0 = facePoints[adjacent[0]]; val f1 = facePoints[adjacent[1]]
                Float3((vertices[a].x + vertices[b].x + f0.x + f1.x) * .25f,
                    (vertices[a].y + vertices[b].y + f0.y + f1.y) * .25f,
                    (vertices[a].z + vertices[b].z + f0.z + f1.z) * .25f)
            } else midpoint
            val crease = if (adjacent.size == 1) 1f else ((mesh.creaseWeights[edge] ?: 0f) / 1f).coerceIn(0f, 1f)
            val creaseAdjusted = blend(smoothPoint, midpoint, crease)
            edgePoints[edge] = blend(midpoint, creaseAdjusted, smoothness)
        }

        val updatedVertices = ArrayList<Float3>(vertices.size + edgeFaces.size + faces.size)
        vertices.indices.forEach { vi ->
            val incidentFaces = vertexFaces[vi].distinct()
            val incidentEdges = vertexEdges[vi].toList()
            val p = vertices[vi]
            if (incidentFaces.isEmpty() || incidentEdges.isEmpty()) {
                updatedVertices.add(p)
            } else {
                val fAverage = average(incidentFaces.map { facePoints[it] })
                val rAverage = average(incidentEdges.map { edge ->
                    val a = QuadMesh.edgeA(edge); val b = QuadMesh.edgeB(edge)
                    blend(vertices[a], vertices[b], .5f)
                })
                val n = incidentFaces.size.toFloat()
                val smoothPoint = if (incidentFaces.size >= 3) {
                    Float3((fAverage.x + 2f * rAverage.x + (n - 3f) * p.x) / n,
                        (fAverage.y + 2f * rAverage.y + (n - 3f) * p.y) / n,
                        (fAverage.z + 2f * rAverage.z + (n - 3f) * p.z) / n)
                } else p
                val sharpEdges = incidentEdges.map { edge ->
                    val boundary = (edgeFaces[edge]?.size ?: 0) == 1
                    val weight = if (boundary) 10f else (mesh.creaseWeights[edge] ?: 0f)
                    Triple(edge, weight, if (QuadMesh.edgeA(edge) == vi) QuadMesh.edgeB(edge) else QuadMesh.edgeA(edge))
                }.filter { it.second > 0f }.sortedByDescending { it.second }
                var target = smoothPoint
                if (sharpEdges.size >= 2) {
                    val n0 = vertices[sharpEdges[0].third]
                    val n1 = vertices[sharpEdges[1].third]
                    val creasePoint = Float3((6f*p.x+n0.x+n1.x)/8f,
                        (6f*p.y+n0.y+n1.y)/8f, (6f*p.z+n0.z+n1.z)/8f)
                    target = blend(target, creasePoint, sharpEdges[1].second.coerceIn(0f, 1f) * smoothness)
                }
                if (sharpEdges.size >= 3) {
                    target = blend(target, p, sharpEdges[2].second.coerceIn(0f, 1f) * smoothness)
                }
                updatedVertices.add(blend(p, target, smoothness))
            }
        }
        val edgeVertexIndex = linkedMapOf<Long, Int>()
        edgePoints.forEach { (edge, point) -> edgeVertexIndex[edge] = updatedVertices.size; updatedVertices.add(point) }
        val faceVertexIndex = IntArray(faces.size)
        facePoints.forEachIndexed { index, point -> faceVertexIndex[index] = updatedVertices.size; updatedVertices.add(point) }

        val outputFaces = mutableListOf<List<Int>>()
        faces.forEachIndexed { fi, face ->
            face.indices.forEach { i ->
                val current = face[i]
                val next = face[(i + 1) % face.size]
                val previous = face[(i - 1 + face.size) % face.size]
                outputFaces.add(listOf(current,
                    edgeVertexIndex.getValue(QuadMesh.edgeKey(current, next)),
                    faceVertexIndex[fi],
                    edgeVertexIndex.getValue(QuadMesh.edgeKey(previous, current))))
            }
        }
        val nextCreases = linkedMapOf<Long, Float>()
        mesh.creaseWeights.forEach { (edge, weight) ->
            val remaining = (weight - 1f).coerceAtLeast(0f)
            if (remaining > 0f) {
                val childA = edgeVertexIndex[edge] ?: return@forEach
                val a = QuadMesh.edgeA(edge); val b = QuadMesh.edgeB(edge)
                nextCreases[QuadMesh.edgeKey(a, childA)] = remaining
                nextCreases[QuadMesh.edgeKey(childA, b)] = remaining
            }
        }
        require(updatedVertices.size <= 100_000) { "Subdivision exceeded the 100,000 vertex safety limit." }
        return QuadMesh(updatedVertices, outputFaces, nextCreases)
    }
}
