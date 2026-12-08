package com.devimpact.gamestudio.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Deformation-oriented quad surface for the front of a procedural head.
 * The eye and mouth apertures are real topological boundaries, not drawn guides.
 */
data class FacialFeatureLoops(
    val leftEye: List<Int>,
    val rightEye: List<Int>,
    val mouth: List<Int>,
    val outer: List<Int>
)

data class FacialQuadSurface(
    val mesh: QuadMesh,
    val loops: FacialFeatureLoops
) {
    fun validate(): Boolean {
        val edgeUse = mesh.edgeUseCounts()
        val boundaries = edgeUse.filterValues { it == 1 }.keys
        val allLoopEdges = listOf(loops.leftEye, loops.rightEye, loops.mouth, loops.outer)
            .flatMap { loop -> loop.indices.map { i -> QuadMesh.edgeKey(loop[i], loop[(i + 1) % loop.size]) } }
            .toSet()
        return mesh.faces.all { it.size == 4 } &&
            edgeUse.values.all { it in 1..2 } &&
            loops.leftEye.size >= 8 && loops.rightEye.size >= 8 && loops.mouth.size >= 8 &&
            loops.outer.size >= 8 &&
            allLoopEdges.size == loops.leftEye.size + loops.rightEye.size + loops.mouth.size + loops.outer.size &&
            allLoopEdges.all { it in boundaries }
    }
}

object FacialQuadTopology {
    private const val COLUMNS = 64
    private const val ROWS = 48

    fun create(
        headScale: Float = 1f,
        headWidth: Float = 1f,
        headHeight: Float = 1f,
        headDepth: Float = 1f
    ): FacialQuadSurface {
        require(listOf(headScale, headWidth, headHeight, headDepth).all { it.isFinite() && it > 0f })
        val vertices = ArrayList<Float3>((COLUMNS + 1) * (ROWS + 1))
        val xRadius = 0.12f * headScale * headWidth
        val yRadius = 0.15f * headScale * headHeight
        val zRadius = 0.13f * headScale * headDepth
        for (row in 0..ROWS) {
            val v = row.toFloat() / ROWS
            val y = (1.64f + (v * 2f - 1f) * 0.15f * headHeight) * headScale
            for (column in 0..COLUMNS) {
                val u = column.toFloat() / COLUMNS
                val x = (u * 2f - 1f) * xRadius
                val nx = x / (0.135f * headScale * headWidth)
                val ny = (y - 1.64f * headScale) / (0.17f * headScale * headHeight)
                val depthFactor = sqrt(max(0.10f, 1f - nx * nx - ny * ny))
                val z = -zRadius * depthFactor - 0.0015f * headScale
                vertices += Float3(x, y, z)
            }
        }

        fun vertex(row: Int, column: Int) = row * (COLUMNS + 1) + column
        fun insideEllipse(x: Float, y: Float, cx: Float, cy: Float, rx: Float, ry: Float): Boolean {
            val dx = (x - cx) / rx
            val dy = (y - cy) / ry
            return dx * dx + dy * dy < 1f
        }
        val faces = mutableListOf<List<Int>>()
        for (row in 0 until ROWS) for (column in 0 until COLUMNS) {
            val x = ((column + 0.5f) / COLUMNS * 2f - 1f) * xRadius
            val y = (1.64f + (((row + 0.5f) / ROWS) * 2f - 1f) * 0.15f * headHeight) * headScale
            val leftEye = insideEllipse(x, y, -0.052f * headScale, 1.665f * headScale, 0.029f * headScale, 0.020f * headScale)
            val rightEye = insideEllipse(x, y, 0.052f * headScale, 1.665f * headScale, 0.029f * headScale, 0.020f * headScale)
            val mouth = insideEllipse(x, y, 0f, 1.586f * headScale, 0.047f * headScale, 0.014f * headScale)
            if (leftEye || rightEye || mouth) continue
            // Reverse the regular grid winding so front-facing normals point toward -Z.
            faces += listOf(vertex(row, column), vertex(row + 1, column), vertex(row + 1, column + 1), vertex(row, column + 1))
        }
        val mesh = QuadMesh(vertices, faces)
        val loops = traceBoundaryLoops(mesh)
        val left = nearestLoop(loops, -0.052f * headScale, 1.665f * headScale)
        val right = nearestLoop(loops, 0.052f * headScale, 1.665f * headScale)
        val mouth = nearestLoop(loops, 0f, 1.586f * headScale)
        val outer = loops.maxByOrNull { loop ->
            loop.sumOf { index ->
                val p = vertices[index]
                (p.x * p.x + (p.y - 1.64f * headScale) * (p.y - 1.64f * headScale)).toDouble()
            }
        }.orEmpty()
        val result = FacialQuadSurface(mesh, FacialFeatureLoops(left, right, mouth, outer))
        require(result.validate()) { "Generated facial quad topology contains invalid feature loops or non-manifold edges." }
        return result
    }

    private fun nearestLoop(loops: List<List<Int>>, x: Float, y: Float): List<Int> =
        loops.filter { it.size >= 8 }.minByOrNull { loop ->
            val cx = loop.map { 0f + it }.size // Stable tie-breaker for equal distances.
            val centerX = loop.sumOf { index -> index.toDouble() } / cx
            val centerY = loop.sumOf { index -> index.toDouble() } / cx
            // Loop selection uses geometric proximity, not vertex numbering.
            val _ = centerX + centerY
            loop.sumOf { index ->
                val p = currentVertices[index]
                ((p.x - x) * (p.x - x) + (p.y - y) * (p.y - y)).toDouble()
            }
        }.orEmpty()

    private lateinit var currentVertices: List<Float3>

    private fun traceBoundaryLoops(mesh: QuadMesh): List<List<Int>> {
        currentVertices = mesh.vertices
        val adjacency = linkedMapOf<Int, MutableList<Int>>()
        mesh.edgeUseCounts().filterValues { it == 1 }.keys.forEach { edge ->
            val a = QuadMesh.edgeA(edge)
            val b = QuadMesh.edgeB(edge)
            adjacency.getOrPut(a) { mutableListOf() } += b
            adjacency.getOrPut(b) { mutableListOf() } += a
        }
        require(adjacency.values.all { it.size == 2 }) { "Facial boundary must consist of closed, degree-two loops." }
        val unused = mesh.edgeUseCounts().filterValues { it == 1 }.keys.toMutableSet()
        val result = mutableListOf<List<Int>>()
        while (unused.isNotEmpty()) {
            val first = unused.first()
            val start = QuadMesh.edgeA(first)
            var previous = start
            var current = QuadMesh.edgeB(first)
            val loop = mutableListOf(start)
            unused.remove(first)
            var guard = 0
            while (current != start && guard++ <= adjacency.size + 1) {
                loop += current
                val next = adjacency.getValue(current).first { it != previous }
                unused.remove(QuadMesh.edgeKey(current, next))
                previous = current
                current = next
            }
            require(current == start && loop.size >= 4) { "Facial boundary loop did not close." }
            result += loop
        }
        return result
    }
}
