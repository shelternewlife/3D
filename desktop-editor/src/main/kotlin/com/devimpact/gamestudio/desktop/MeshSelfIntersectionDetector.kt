package com.devimpact.gamestudio.desktop

import com.devimpact.gamestudio.core.Float3
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

internal enum class MeshSelfIntersectionStatus { COMPLETE, INCOMPLETE, INVALID_INPUT }
internal enum class MeshIntersectionKind { CROSSING, COPLANAR_OVERLAP }

internal data class MeshSelfIntersectionFinding(
    val triangleA: Int,
    val triangleB: Int,
    val kind: MeshIntersectionKind,
    val point: Float3?
)

internal data class MeshSelfIntersectionResult(
    val status: MeshSelfIntersectionStatus,
    val findings: List<MeshSelfIntersectionFinding> = emptyList(),
    val trianglesAnalyzed: Int = 0,
    val broadphaseComparisons: Long = 0,
    val candidatePairs: Long = 0,
    val degenerateTriangles: Int = 0,
    val message: String = ""
)

/**
 * Bounded sweep-and-prune broadphase followed by triangle/triangle narrowphase.
 *
 * Adjacent triangles sharing an indexed edge are excluded. A pair sharing only one
 * indexed vertex is tested normally, but a contact confined to that common vertex
 * is ignored. Coplanar overlap is evaluated in the dominant 2D projection.
 */
internal object MeshSelfIntersectionDetector {
    private data class V(val x: Double, val y: Double, val z: Double) {
        operator fun minus(other: V) = V(x - other.x, y - other.y, z - other.z)
        operator fun plus(other: V) = V(x + other.x, y + other.y, z + other.z)
        operator fun times(scale: Double) = V(x * scale, y * scale, z * scale)
        fun dot(other: V) = x * other.x + y * other.y + z * other.z
        fun cross(other: V) = V(y * other.z - z * other.y, z * other.x - x * other.z, x * other.y - y * other.x)
        fun lengthSquared() = dot(this)
        fun finite() = x.isFinite() && y.isFinite() && z.isFinite()
        fun toFloat3() = Float3(x.toFloat(), y.toFloat(), z.toFloat())
    }

    private data class Triangle(
        val index: Int,
        val ids: IntArray,
        val a: V,
        val b: V,
        val c: V,
        val normal: V,
        val minX: Double, val maxX: Double,
        val minY: Double, val maxY: Double,
        val minZ: Double, val maxZ: Double
    )

    private data class Intersection(val kind: MeshIntersectionKind, val point: V?)

    fun detect(
        vertices: List<Float3>,
        indices: List<Int>,
        maxTriangles: Int = 200_000,
        maxBroadphaseComparisons: Long = 4_000_000,
        maxCandidatePairs: Long = 1_000_000,
        maxFindings: Int = 10_000,
        epsilon: Double = 1.0e-7,
        isCancelled: () -> Boolean = { false },
        onProgress: (Int, Int) -> Unit = { _, _ -> }
    ): MeshSelfIntersectionResult {
        require(maxTriangles > 0 && maxBroadphaseComparisons > 0 && maxCandidatePairs > 0 && maxFindings > 0)
        require(epsilon.isFinite() && epsilon > 0.0)
        if (indices.size % 3 != 0) {
            return MeshSelfIntersectionResult(MeshSelfIntersectionStatus.INVALID_INPUT, message = "Index buffer length is not divisible by three.")
        }
        if (vertices.any { !it.x.isFinite() || !it.y.isFinite() || !it.z.isFinite() }) {
            return MeshSelfIntersectionResult(MeshSelfIntersectionStatus.INVALID_INPUT, message = "Vertex buffer contains non-finite coordinates.")
        }
        if (indices.any { it !in vertices.indices }) {
            return MeshSelfIntersectionResult(MeshSelfIntersectionStatus.INVALID_INPUT, message = "Triangle index references a vertex outside the mesh.")
        }

        val sourceTriangleCount = indices.size / 3
        val scanCount = min(sourceTriangleCount, maxTriangles)
        // Materialize only vertices referenced by the bounded triangle window. This avoids
        // duplicating a potentially much larger unused vertex buffer in double precision.
        val points = HashMap<Int, V>(min(vertices.size, scanCount * 3))
        fun point(index: Int): V = points.getOrPut(index) {
            val value = vertices[index]
            V(value.x.toDouble(), value.y.toDouble(), value.z.toDouble())
        }
        val triangles = ArrayList<Triangle>(scanCount)
        var degenerate = 0
        for (triangleIndex in 0 until scanCount) {
            val offset = triangleIndex * 3
            val ids = intArrayOf(indices[offset], indices[offset + 1], indices[offset + 2])
            val a = point(ids[0])
            val b = point(ids[1])
            val c = point(ids[2])
            val normal = (b - a).cross(c - a)
            if (normal.lengthSquared() <= epsilon * epsilon) {
                degenerate++
                continue
            }
            triangles += Triangle(
                triangleIndex, ids, a, b, c, normal,
                min(a.x, min(b.x, c.x)), max(a.x, max(b.x, c.x)),
                min(a.y, min(b.y, c.y)), max(a.y, max(b.y, c.y)),
                min(a.z, min(b.z, c.z)), max(a.z, max(b.z, c.z))
            )
        }

        val sorted = triangles.sortedBy { it.minX }
        val active = ArrayList<Triangle>()
        val findings = ArrayList<MeshSelfIntersectionFinding>()
        var comparisons = 0L
        var candidates = 0L
        var incompleteReason: String? = null
        var trianglesVisited = 0

        for ((position, current) in sorted.withIndex()) {
            if (position % 128 == 0) {
                if (isCancelled()) {
                    incompleteReason = "Analysis was cancelled."
                    break
                }
                onProgress(position, sorted.size)
            }
            active.removeAll { it.maxX < current.minX - epsilon }
            for (other in active) {
                comparisons++
                if (comparisons > maxBroadphaseComparisons) {
                    incompleteReason = "Broadphase comparison limit reached."
                    break
                }
                if (other.maxY < current.minY - epsilon || current.maxY < other.minY - epsilon ||
                    other.maxZ < current.minZ - epsilon || current.maxZ < other.minZ - epsilon) continue
                val shared = other.ids.toSet().intersect(current.ids.toSet())
                if (shared.size >= 2) continue
                candidates++
                if (candidates > maxCandidatePairs) {
                    incompleteReason = "Narrowphase candidate-pair limit reached."
                    break
                }
                val hit = intersect(other, current, shared.map { point(it) }, epsilon) ?: continue
                findings += MeshSelfIntersectionFinding(
                    min(other.index, current.index),
                    max(other.index, current.index),
                    hit.kind,
                    hit.point?.toFloat3()
                )
                if (findings.size >= maxFindings) {
                    incompleteReason = "Finding limit reached; additional intersections may exist."
                    break
                }
            }
            if (incompleteReason != null) break
            active += current
            trianglesVisited++
        }
        onProgress(trianglesVisited, sorted.size)
        val finalReason = incompleteReason ?: when {
            sourceTriangleCount > maxTriangles -> "Triangle limit reached; only the first $maxTriangles triangles were analyzed."
            degenerate > 0 -> "$degenerate degenerate triangles were excluded from intersection testing."
            else -> null
        }
        return MeshSelfIntersectionResult(
            status = if (finalReason == null) MeshSelfIntersectionStatus.COMPLETE else MeshSelfIntersectionStatus.INCOMPLETE,
            findings = findings,
            trianglesAnalyzed = trianglesVisited,
            broadphaseComparisons = comparisons,
            candidatePairs = candidates,
            degenerateTriangles = degenerate,
            message = finalReason ?: "All eligible triangle pairs were analyzed."
        )
    }

    private fun intersect(a: Triangle, b: Triangle, sharedPoints: List<V>, eps: Double): Intersection? {
        val normalCross = a.normal.cross(b.normal).lengthSquared()
        val parallelLimit = eps * eps * a.normal.lengthSquared() * b.normal.lengthSquared()
        val bPlaneDistances = listOf((b.a - a.a).dot(a.normal), (b.b - a.a).dot(a.normal), (b.c - a.a).dot(a.normal))
        if (normalCross <= parallelLimit && bPlaneDistances.all { abs(it) <= eps * kotlin.math.sqrt(a.normal.lengthSquared()) }) {
            return coplanarIntersection(a, b, sharedPoints, eps)
        }

        fun usable(point: V): Boolean = sharedPoints.none { (point - it).lengthSquared() <= eps * eps * 4.0 }
        fun edgeAgainstTriangle(p: V, q: V, target: Triangle): V? {
            val d0 = (p - target.a).dot(target.normal)
            val d1 = (q - target.a).dot(target.normal)
            val normalLength = kotlin.math.sqrt(target.normal.lengthSquared())
            val tolerance = eps * normalLength
            if (d0 > tolerance && d1 > tolerance || d0 < -tolerance && d1 < -tolerance) return null
            if (abs(d0) <= tolerance && abs(d1) <= tolerance) {
                if (pointInTriangle3d(p, target, eps) && usable(p)) return p
                if (pointInTriangle3d(q, target, eps) && usable(q)) return q
                return null
            }
            val denominator = d0 - d1
            if (abs(denominator) <= 1.0e-20) return null
            val t = d0 / denominator
            if (t < -eps || t > 1.0 + eps) return null
            val point = p + (q - p) * t.coerceIn(0.0, 1.0)
            return if (pointInTriangle3d(point, target, eps) && usable(point)) point else null
        }

        val aEdges = listOf(a.a to a.b, a.b to a.c, a.c to a.a)
        val bEdges = listOf(b.a to b.b, b.b to b.c, b.c to b.a)
        aEdges.forEach { (p, q) -> edgeAgainstTriangle(p, q, b)?.let { return Intersection(MeshIntersectionKind.CROSSING, it) } }
        bEdges.forEach { (p, q) -> edgeAgainstTriangle(p, q, a)?.let { return Intersection(MeshIntersectionKind.CROSSING, it) } }
        return null
    }

    private fun pointInTriangle3d(p: V, t: Triangle, eps: Double): Boolean {
        val v0 = t.c - t.a
        val v1 = t.b - t.a
        val v2 = p - t.a
        val dot00 = v0.dot(v0)
        val dot01 = v0.dot(v1)
        val dot02 = v0.dot(v2)
        val dot11 = v1.dot(v1)
        val dot12 = v1.dot(v2)
        val denominator = dot00 * dot11 - dot01 * dot01
        if (abs(denominator) <= 1.0e-24) return false
        val u = (dot11 * dot02 - dot01 * dot12) / denominator
        val v = (dot00 * dot12 - dot01 * dot02) / denominator
        return u >= -eps && v >= -eps && u + v <= 1.0 + eps
    }

    private data class P2(val x: Double, val y: Double)

    private fun project(p: V, dropAxis: Int): P2 = when (dropAxis) {
        0 -> P2(p.y, p.z)
        1 -> P2(p.x, p.z)
        else -> P2(p.x, p.y)
    }

    private fun orient(a: P2, b: P2, c: P2): Double =
        (b.x - a.x) * (c.y - a.y) - (b.y - a.y) * (c.x - a.x)

    private fun pointOnSegment(p: P2, a: P2, b: P2, eps: Double): Boolean =
        abs(orient(a, b, p)) <= eps &&
            p.x >= min(a.x, b.x) - eps && p.x <= max(a.x, b.x) + eps &&
            p.y >= min(a.y, b.y) - eps && p.y <= max(a.y, b.y) + eps

    private fun segmentIntersection(a: P2, b: P2, c: P2, d: P2, eps: Double): P2? {
        val rx = b.x - a.x
        val ry = b.y - a.y
        val sx = d.x - c.x
        val sy = d.y - c.y
        val denominator = rx * sy - ry * sx
        val qpx = c.x - a.x
        val qpy = c.y - a.y
        if (abs(denominator) > eps) {
            val t = (qpx * sy - qpy * sx) / denominator
            val u = (qpx * ry - qpy * rx) / denominator
            if (t >= -eps && t <= 1.0 + eps && u >= -eps && u <= 1.0 + eps) {
                return P2(a.x + rx * t.coerceIn(0.0, 1.0), a.y + ry * t.coerceIn(0.0, 1.0))
            }
            return null
        }
        if (abs(qpx * ry - qpy * rx) > eps) return null
        return when {
            pointOnSegment(a, c, d, eps) -> a
            pointOnSegment(b, c, d, eps) -> b
            pointOnSegment(c, a, b, eps) -> c
            pointOnSegment(d, a, b, eps) -> d
            else -> null
        }
    }

    private fun pointInTriangle2d(p: P2, a: P2, b: P2, c: P2, eps: Double): Boolean {
        val x = orient(a, b, p)
        val y = orient(b, c, p)
        val z = orient(c, a, p)
        return (x >= -eps && y >= -eps && z >= -eps) || (x <= eps && y <= eps && z <= eps)
    }

    private fun coplanarIntersection(a: Triangle, b: Triangle, sharedPoints: List<V>, eps: Double): Intersection? {
        val n = a.normal
        val drop = when {
            abs(n.x) >= abs(n.y) && abs(n.x) >= abs(n.z) -> 0
            abs(n.y) >= abs(n.z) -> 1
            else -> 2
        }
        val av = listOf(a.a, a.b, a.c)
        val bv = listOf(b.a, b.b, b.c)
        val ap = av.map { project(it, drop) }
        val bp = bv.map { project(it, drop) }
        val candidates = ArrayList<V>()
        for (i in 0..2) {
            for (j in 0..2) {
                val hit = segmentIntersection(ap[i], ap[(i + 1) % 3], bp[j], bp[(j + 1) % 3], eps)
                if (hit != null) {
                    val sourceA = av[i]
                    val sourceB = av[(i + 1) % 3]
                    val pa = ap[i]
                    val pb = ap[(i + 1) % 3]
                    val dx = pb.x - pa.x
                    val dy = pb.y - pa.y
                    val t = if (abs(dx) >= abs(dy) && abs(dx) > eps) (hit.x - pa.x) / dx
                        else if (abs(dy) > eps) (hit.y - pa.y) / dy else 0.0
                    candidates += sourceA + (sourceB - sourceA) * t.coerceIn(0.0, 1.0)
                }
            }
        }
        for (i in 0..2) if (pointInTriangle2d(ap[i], bp[0], bp[1], bp[2], eps)) candidates += av[i]
        for (i in 0..2) if (pointInTriangle2d(bp[i], ap[0], ap[1], ap[2], eps)) candidates += bv[i]
        val usable = candidates.firstOrNull { point ->
            sharedPoints.none { (point - it).lengthSquared() <= eps * eps * 4.0 }
        }
        return usable?.let { Intersection(MeshIntersectionKind.COPLANAR_OVERLAP, it) }
    }
}
