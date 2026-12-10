package com.devimpact.gamestudio.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Builds a continuous, indexed upper/lower lip surface with shared mouth-corner vertices.
 *
 * The resulting surface has explicit inner-mouth and outer-lip boundary loops plus
 * upper/lower vermilion and support curves. It is a procedural base geometry, not a
 * complete anatomical oral cavity or a skin-integrated facial retopology operation.
 */
data class LipGeometryValidation(
    val vertexCount: Int,
    val triangleCount: Int,
    val quadCount: Int,
    val featureLoopCount: Int,
    val invalidIndexCount: Int,
    val degenerateTriangleCount: Int,
    val openBoundaryEdgeCount: Int
) {
    val isValid: Boolean
        get() = vertexCount > 0 && triangleCount > 0 && invalidIndexCount == 0 &&
            degenerateTriangleCount == 0 && openBoundaryEdgeCount == 0
}

object FacialLipGeometry {
    private const val SEGMENTS = 32

    fun rebuild(source: GltfPrimitive): Pair<GltfPrimitive, LipGeometryValidation> {
        require(source.vertices.isNotEmpty()) { "A source lip primitive is required to derive scale and placement." }
        val minX = source.vertices.minOf { it.position.x }
        val maxX = source.vertices.maxOf { it.position.x }
        val minY = source.vertices.minOf { it.position.y }
        val maxY = source.vertices.maxOf { it.position.y }
        val minZ = source.vertices.minOf { it.position.z }
        val maxZ = source.vertices.maxOf { it.position.z }
        val width = (maxX - minX).coerceAtLeast(0.0001f) * 0.94f
        val height = (maxY - minY).coerceAtLeast(0.0001f)
        val centerX = (minX + maxX) * 0.5f
        val centerY = (minY + maxY) * 0.5f
        val frontZ = minZ - height * 0.10f
        val gap = height * 0.10f
        val upperHeight = height * 0.40f
        val lowerHeight = height * 0.43f
        val halfWidth = width * 0.5f
        val vertices = mutableListOf<GltfVertex>()
        val indices = mutableListOf<Int>()
        val quads = mutableListOf<List<Int>>()

        fun addVertex(x: Float, y: Float, z: Float, u: Float, v: Float): Int {
            val index = vertices.size
            vertices += GltfVertex(
                position = Vec3(x, y, z),
                normal = Vec3(0f, 0f, -1f),
                uv = u to v
            )
            return index
        }

        val leftCorner = addVertex(centerX - halfWidth, centerY, frontZ, 0f, 0.5f)
        val rightCorner = addVertex(centerX + halfWidth, centerY, frontZ, 1f, 0.5f)
        val upper = Array(3) { IntArray(SEGMENTS + 1) }
        val lower = Array(3) { IntArray(SEGMENTS + 1) }

        fun shape(t: Float): Float {
            val arch = sin((t + 1f) * 0.5f * PI).toFloat().coerceAtLeast(0f)
            return arch
        }

        for (i in 0..SEGMENTS) {
            val t = i.toFloat() / SEGMENTS * 2f - 1f
            val arch = shape(t)
            val x = centerX + t * halfWidth
            val cupid = 1f - 0.20f * kotlin.math.exp(-((t / 0.16f) * (t / 0.16f))) +
                0.08f * kotlin.math.exp(-(((kotlin.math.abs(t) - 0.30f) / 0.13f).let { it * it }))
            val upperOuterY = centerY + gap * 0.5f + upperHeight * arch * cupid
            val upperInnerY = centerY + gap * 0.5f * arch
            val lowerOuterY = centerY - gap * 0.5f - lowerHeight * arch
            val lowerInnerY = centerY - gap * 0.5f * arch
            for (row in 0..2) {
                val f = row * 0.5f
                val upperY = upperOuterY + (upperInnerY - upperOuterY) * f
                val lowerY = lowerOuterY + (lowerInnerY - lowerOuterY) * f
                val bulge = height * 0.16f * sin(f * PI).toFloat() * arch
                val z = frontZ - bulge
                val atCorner = i == 0 || i == SEGMENTS
                upper[row][i] = if (atCorner) {
                    if (i == 0) leftCorner else rightCorner
                } else addVertex(x, upperY, z, i.toFloat() / SEGMENTS, 1f - f * 0.5f)
                lower[row][i] = if (atCorner) {
                    if (i == 0) leftCorner else rightCorner
                } else addVertex(x, lowerY, z, i.toFloat() / SEGMENTS, f * 0.5f)
            }
        }

        fun addTriangle(a: Int, b: Int, c: Int) {
            indices += listOf(a, b, c)
        }
        fun addBand(grid: Array<IntArray>, row: Int, upperLip: Boolean) {
            for (i in 0 until SEGMENTS) {
                if (i == 0) {
                    val corner = grid[row][0]
                    if (upperLip) addTriangle(corner, grid[row][1], grid[row + 1][1])
                    else addTriangle(corner, grid[row + 1][1], grid[row][1])
                } else if (i == SEGMENTS - 1) {
                    val corner = grid[row][SEGMENTS]
                    if (upperLip) addTriangle(grid[row][i], corner, grid[row + 1][i])
                    else addTriangle(grid[row][i], grid[row + 1][i], corner)
                } else {
                    val a = grid[row][i]
                    val b = grid[row][i + 1]
                    val c = grid[row + 1][i]
                    val d = grid[row + 1][i + 1]
                    quads += listOf(a, b, c, d)
                    if (upperLip) indices += listOf(a, b, c, b, d, c)
                    else indices += listOf(a, c, b, b, c, d)
                }
            }
        }
        for (row in 0..1) {
            addBand(upper, row, upperLip = true)
            addBand(lower, row, upperLip = false)
        }
        val innerLoop = upper[2].toList() + lower[2].drop(1).dropLast(1).asReversed()
        val outerLoop = upper[0].toList() + lower[0].drop(1).dropLast(1).asReversed()
        val featureLoops = linkedMapOf(
            "oral-opening-boundary" to innerLoop,
            "outer-lip-boundary" to outerLoop,
            "upper-vermilion-border" to upper[1].toList(),
            "lower-vermilion-border" to lower[1].toList(),
            "upper-lip-support" to upper[0].toList(),
            "lower-lip-support" to lower[0].toList()
        )
        val rebuilt = source.copy(
            name = "lips",
            vertices = vertices,
            indices = indices.toIntArray(),
            quadFaces = quads,
            quadFeatureLoops = featureLoops,
            morphTargets = emptyList()
        )
        return rebuilt to validate(rebuilt)
    }

    fun validate(primitive: GltfPrimitive): LipGeometryValidation {
        val invalid = primitive.indices.count { it !in primitive.vertices.indices }
        var degenerate = 0
        val validTriangles = primitive.indices.toList().chunked(3).filter { it.size == 3 && it.all { index -> index in primitive.vertices.indices } }
        validTriangles.forEach { tri ->
            val a = primitive.vertices[tri[0]].position
            val b = primitive.vertices[tri[1]].position
            val c = primitive.vertices[tri[2]].position
            val ab = Vec3(b.x - a.x, b.y - a.y, b.z - a.z)
            val ac = Vec3(c.x - a.x, c.y - a.y, c.z - a.z)
            val cross = Vec3(
                ab.y * ac.z - ab.z * ac.y,
                ab.z * ac.x - ab.x * ac.z,
                ab.x * ac.y - ab.y * ac.x
            )
            if (cross.x * cross.x + cross.y * cross.y + cross.z * cross.z < 1e-12f) degenerate++
        }
        val edgeCounts = linkedMapOf<Pair<Int, Int>, Int>()
        validTriangles.forEach { tri ->
            for (i in 0..2) {
                val a = tri[i]
                val b = tri[(i + 1) % 3]
                val edge = if (a < b) a to b else b to a
                edgeCounts[edge] = (edgeCounts[edge] ?: 0) + 1
            }
        }
        val boundaryEdges = edgeCounts.filterValues { it == 1 }.keys
        val expectedBoundaryEdges = linkedSetOf<Pair<Int, Int>>()
        listOf(
            primitive.quadFeatureLoops["oral-opening-boundary"].orEmpty(),
            primitive.quadFeatureLoops["outer-lip-boundary"].orEmpty()
        ).forEach { loop ->
            if (loop.size >= 3) loop.indices.forEach { index ->
                val a = loop[index]
                val b = loop[(index + 1) % loop.size]
                expectedBoundaryEdges += if (a < b) a to b else b to a
            }
        }
        val nonManifoldEdges = edgeCounts.values.count { it > 2 }
        val unexpectedBoundaryEdges = (boundaryEdges - expectedBoundaryEdges).size +
            (expectedBoundaryEdges - boundaryEdges).size
        val openEdges = unexpectedBoundaryEdges + nonManifoldEdges
        return LipGeometryValidation(
            vertexCount = primitive.vertices.size,
            triangleCount = validTriangles.size,
            quadCount = primitive.quadFaces.size,
            featureLoopCount = primitive.quadFeatureLoops.size,
            invalidIndexCount = invalid,
            degenerateTriangleCount = degenerate,
            openBoundaryEdgeCount = openEdges
        )
    }
}
