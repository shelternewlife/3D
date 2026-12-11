package com.devimpact.gamestudio.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.abs
import kotlin.math.sqrt
import kotlinx.serialization.Serializable

/**
 * Builds a continuous, indexed upper/lower lip surface with shared mouth-corner vertices.
 *
 * The resulting surface has explicit inner-mouth and outer-lip boundary loops plus
 * upper/lower vermilion and support curves. It is a procedural base geometry, not a
 * complete anatomical oral cavity or a skin-integrated facial retopology operation.
 */
@Serializable
data class LipGeometryControls(
    val upperRaise: Float = 0f,
    val upperLowering: Float = 0f,
    val lowerRaise: Float = 0f,
    val lowerLowering: Float = 0f,
    val upperThickness: Float = 0f,
    val lowerThickness: Float = 0f,
    val protrusion: Float = 0f,
    val width: Float = 0f,
    val cupidBow: Float = 0f,
    val leftCorner: Float = 0f,
    val rightCorner: Float = 0f,
    val pucker: Float = 0f,
    val stretch: Float = 0f,
    val compression: Float = 0f,
    val symmetry: Boolean = false
) {
    init {
        val signed = listOf(upperRaise, upperLowering, lowerRaise, lowerLowering,
            upperThickness, lowerThickness, protrusion, width, cupidBow,
            leftCorner, rightCorner, stretch)
        require(signed.all { it.isFinite() && it in -1f..1f })
        require(pucker.isFinite() && pucker in 0f..1f)
        require(compression.isFinite() && compression in 0f..1f)
    }
}

data class LipGeometryDeformationReport(
    val affectedVertexCount: Int,
    val maximumDisplacement: Float,
    val topologyPreserved: Boolean,
    val validation: LipGeometryValidation,
    val testedContactSamples: Int = 0,
    val penetrations: Int = 0,
    val correctedContactSamples: Int = 0,
    val minimumGap: Float = 0f,
    val contactConstraintSatisfied: Boolean = false
)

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
                } else addVertex(x, upperY, z, i.toFloat() / SEGMENTS, if (row == 2) 0.5001f else 1f - f * 0.5f)
                lower[row][i] = if (atCorner) {
                    if (i == 0) leftCorner else rightCorner
                } else addVertex(x, lowerY, z, i.toFloat() / SEGMENTS, if (row == 2) 0.4999f else f * 0.5f)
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

    /**
     * Evaluates every pose from the supplied bind primitive; repeated edits never accumulate.
     * Region weights are derived from the authored upper/lower surface UV parameterization.
     */
    fun deform(bind: GltfPrimitive, controls: LipGeometryControls): Pair<GltfPrimitive, LipGeometryDeformationReport> {
        require(bind.name == "lips") { "Lip deformation requires the generated lips primitive." }
        val minX = bind.vertices.minOf { it.position.x }
        val maxX = bind.vertices.maxOf { it.position.x }
        val minY = bind.vertices.minOf { it.position.y }
        val maxY = bind.vertices.maxOf { it.position.y }
        val minZ = bind.vertices.minOf { it.position.z }
        val height = (maxY - minY).coerceAtLeast(0.0001f)
        val width = (maxX - minX).coerceAtLeast(0.0001f)
        val centerX = (minX + maxX) * 0.5f
        val centerY = (minY + maxY) * 0.5f
        val leftCorner = if (controls.symmetry) (controls.leftCorner + controls.rightCorner) * 0.5f else controls.leftCorner
        val rightCorner = if (controls.symmetry) leftCorner else controls.rightCorner
        val displacedVertices = bind.vertices.map { vertex ->
            val u = vertex.uv.first.coerceIn(0f, 1f)
            val v = vertex.uv.second.coerceIn(0f, 1f)
            val t = u * 2f - 1f
            val arch = sin(u * PI).toFloat().coerceAtLeast(0f)
            val upper = v > 0.5f
            val region = if (upper) ((v - 0.5f) * 2f).coerceIn(0f, 1f)
                else ((0.5f - v) * 2f).coerceIn(0f, 1f)
            val sideWeight = if (t < 0f) (1f - u * 2f).coerceIn(0f, 1f) else ((u - 0.5f) * 2f).coerceIn(0f, 1f)
            val corner = if (t < 0f) leftCorner else rightCorner
            var x = centerX + (vertex.position.x - centerX) * (1f + controls.width * 0.18f)
            x += t * abs(t) * controls.stretch * width * 0.10f
            var y = vertex.position.y
            if (upper) {
                y += (controls.upperRaise - controls.upperLowering) * arch * height * 0.22f
                y += controls.upperThickness * arch * region * height * 0.18f
                y += controls.cupidBow * arch * (1f - abs(t)) * height * 0.035f
                y -= controls.compression * arch * height * 0.055f
            } else {
                y += (controls.lowerRaise - controls.lowerLowering) * arch * height * 0.22f
                y -= controls.lowerThickness * arch * region * height * 0.18f
                y += controls.compression * arch * height * 0.055f
            }
            y += corner * sideWeight * (0.25f + 0.75f * arch) * height * 0.16f
            val z = vertex.position.z - (controls.protrusion * 0.10f + controls.pucker * 0.12f) * arch * region * height
            vertex.copy(position = Vec3(x, y, z))
        }
        val vertices = displacedVertices.toMutableList()
        var testedContactSamples = 0
        var penetrations = 0
        var correctedContactSamples = 0
        var minimumGap = Float.POSITIVE_INFINITY
        var contactConstraintSatisfied = true
        val upperInner = vertices.indices.filter { vertices[it].uv.second > 0.5f && vertices[it].uv.second < 0.501f }
        val lowerInner = vertices.indices.filter { vertices[it].uv.second < 0.5f && vertices[it].uv.second > 0.499f }
        upperInner.forEach { upperIndex ->
            val upperUv = vertices[upperIndex].uv
            val lowerIndex = lowerInner.firstOrNull {
                abs(vertices[it].uv.first - upperUv.first) < 1e-6f &&
                    abs(vertices[it].uv.second + upperUv.second - 1f) < 1e-5f
            } ?: return@forEach
            val upperPosition = vertices[upperIndex].position
            val lowerPosition = vertices[lowerIndex].position
            val arch = sin(upperUv.first * PI).toFloat().coerceAtLeast(0f)
            val requiredGap = height * 0.004f * arch
            val gap = upperPosition.y - lowerPosition.y
            testedContactSamples++
            if (gap < requiredGap) {
                penetrations++
                val midpoint = (upperPosition.y + lowerPosition.y) * 0.5f
                vertices[upperIndex] = vertices[upperIndex].copy(position = upperPosition.copy(y = midpoint + requiredGap * 0.5f))
                vertices[lowerIndex] = vertices[lowerIndex].copy(position = lowerPosition.copy(y = midpoint - requiredGap * 0.5f))
                correctedContactSamples++
            }
            val correctedGap = vertices[upperIndex].position.y - vertices[lowerIndex].position.y
            minimumGap = minOf(minimumGap, correctedGap)
            if (correctedGap < requiredGap - 1e-6f) contactConstraintSatisfied = false
        }
        contactConstraintSatisfied = contactConstraintSatisfied && testedContactSamples > 0 &&
            correctedContactSamples >= penetrations
        val normalSums = MutableList(vertices.size) { Vec3() }
        bind.indices.toList().chunked(3).filter { it.size == 3 && it.all { index -> index in vertices.indices } }.forEach { tri ->
            val a = vertices[tri[0]].position
            val b = vertices[tri[1]].position
            val c = vertices[tri[2]].position
            val ab = Vec3(b.x - a.x, b.y - a.y, b.z - a.z)
            val ac = Vec3(c.x - a.x, c.y - a.y, c.z - a.z)
            val n = Vec3(ab.y * ac.z - ab.z * ac.y, ab.z * ac.x - ab.x * ac.z, ab.x * ac.y - ab.y * ac.x)
            tri.forEach { index ->
                val old = normalSums[index]
                normalSums[index] = Vec3(old.x + n.x, old.y + n.y, old.z + n.z)
            }
        }
        val normalized = vertices.mapIndexed { index, vertex ->
            val n = normalSums[index]
            val length = sqrt(n.x * n.x + n.y * n.y + n.z * n.z)
            if (length > 1e-8f) vertex.copy(normal = Vec3(n.x / length, n.y / length, n.z / length)) else vertex
        }
        val posed = bind.copy(vertices = normalized)
        val maxDisplacement = vertices.indices.maxOfOrNull { index ->
            val a = bind.vertices[index].position
            val b = vertices[index].position
            sqrt((a.x-b.x)*(a.x-b.x) + (a.y-b.y)*(a.y-b.y) + (a.z-b.z)*(a.z-b.z))
        } ?: 0f
        val affected = vertices.indices.count { vertices[it].position != bind.vertices[it].position }
        val validation = validate(posed)
        val report = LipGeometryDeformationReport(
            affected, maxDisplacement,
            bind.indices.contentEquals(posed.indices) && bind.quadFaces == posed.quadFaces &&
                bind.quadFeatureLoops == posed.quadFeatureLoops && bind.vertices.size == posed.vertices.size,
            validation,
            testedContactSamples,
            penetrations,
            correctedContactSamples,
            if (minimumGap.isFinite()) minimumGap else 0f,
            contactConstraintSatisfied
        )
        require(report.topologyPreserved && validation.isValid && contactConstraintSatisfied) {
            "Lip deformation violated topology/contact validation: $validation, minGap=$minimumGap"
        }
        return posed to report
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
