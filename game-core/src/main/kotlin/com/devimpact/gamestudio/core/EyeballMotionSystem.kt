package com.devimpact.gamestudio.core

import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.serialization.Serializable

/**
 * Evaluates independent eyeball rotations and a localized eyelid-surface response on a
 * generated character GltfModel. The eyeballs are real triangle primitives; this is not
 * a facial-bone system or a physically simulated eyelid/contact solver.
 */
@Serializable
data class EyeMotionControls(
    val yawLeftDegrees: Float = 0f,
    val pitchLeftDegrees: Float = 0f,
    val yawRightDegrees: Float = 0f,
    val pitchRightDegrees: Float = 0f,
    val blinkLeft: Float = 0f,
    val blinkRight: Float = 0f
) {
    init {
        require(listOf(yawLeftDegrees, yawRightDegrees).all { it.isFinite() && it in -35f..35f })
        require(listOf(pitchLeftDegrees, pitchRightDegrees).all { it.isFinite() && it in -25f..25f })
        require(listOf(blinkLeft, blinkRight).all { it.isFinite() && it in 0f..1f })
    }
}

data class EyeMotionReport(
    val leftEyePrimitiveCount: Int,
    val rightEyePrimitiveCount: Int,
    val movedLeftVertices: Int,
    val movedRightVertices: Int,
    val movedEyelidVertices: Int,
    val eyelidPrimitiveCount: Int = 0,
    val minimumLidClearance: Float = 0f,
    val testedLidVertices: Int = 0,
    val penetratingLidVertices: Int = 0,
    val maximumPenetration: Float = 0f,
    val correctedLidVertices: Int = 0,
    val minimumSurfaceClearance: Float = 0f,
    val invalidEyeTriangles: Int = 0,
    val contactConstraintSatisfied: Boolean = false
)

object EyeballMotionSystem {
    private val eyeParts = listOf("eye-white", "iris", "pupil")

    /**
     * Splits the generator's material-batched bilateral eye primitives into per-eye
     * primitives. Triangle ownership is determined from each triangle's actual X centroid.
     * The generated model has identity nodes, so rebuilding those nodes is deterministic.
     */
    fun separateProceduralEyes(model: GltfModel): GltfModel {
        val split = mutableListOf<GltfPrimitive>()
        model.primitives.forEach { primitive ->
            if (primitive.name !in eyeParts || primitive.indices.isEmpty()) {
                split += primitive
            } else {
                val leftTriangles = mutableListOf<IntArray>()
                val rightTriangles = mutableListOf<IntArray>()
                primitive.indices.toList().chunked(3).filter { it.size == 3 }.forEach { triangle ->
                    val centerX = triangle.map { primitive.vertices[it].position.x }.average().toFloat()
                    if (centerX < 0f) leftTriangles += triangle.toIntArray() else rightTriangles += triangle.toIntArray()
                }
                fun append(side: String, triangles: List<IntArray>) {
                    if (triangles.isEmpty()) return
                    val used = triangles.flatMap { it.toList() }.distinct()
                    val remap = used.withIndex().associate { it.value to it.index }
                    val vertices = used.map { primitive.vertices[it] }
                    val indices = triangles.flatMap { tri -> tri.map { remap.getValue(it) } }.toIntArray()
                    split += primitive.copy(
                        name = "${primitive.name}-${side}",
                        vertices = vertices,
                        indices = indices,
                        meshIndex = split.size,
                        quadFaces = emptyList(),
                        quadFeatureLoops = emptyMap()
                    )
                }
                append("left", leftTriangles)
                append("right", rightTriangles)
            }
        }
        // Build independent upper/lower lid ribbons from each eyeball's measured ellipsoid.
        // Each ribbon is a real indexed surface, not a line or a skin-only displacement.
        listOf("left", "right").forEach { side ->
            val eye = split.first { it.name == "eye-white-$side" }
            split += createEyelidPrimitive(eye, side, upper = true)
            split += createEyelidPrimitive(eye, side, upper = false)
        }

        val nodes = split.mapIndexed { index, primitive ->
            GltfNode(
                name = primitive.name,
                meshIndex = index,
                translation = Vec3(),
                rotation = floatArrayOf(0f, 0f, 0f, 1f),
                scale = Vec3(1f, 1f, 1f),
                children = emptyList()
            )
        }
        val indexed = split.mapIndexed { index, primitive -> primitive.copy(meshIndex = index) }
        return model.copy(primitives = indexed, nodes = nodes, sceneRoots = nodes.indices.toList())
    }

    private fun createEyelidPrimitive(eye: GltfPrimitive, side: String, upper: Boolean): GltfPrimitive {
        val points = eye.vertices.map { it.position }
        val center = Vec3(
            (points.minOf { it.x } + points.maxOf { it.x }) * 0.5f,
            (points.minOf { it.y } + points.maxOf { it.y }) * 0.5f,
            (points.minOf { it.z } + points.maxOf { it.z }) * 0.5f
        )
        val rx = (points.maxOf { it.x } - points.minOf { it.x }) * 0.5f
        val ry = (points.maxOf { it.y } - points.minOf { it.y }) * 0.5f
        val rz = (points.maxOf { it.z } - points.minOf { it.z }) * 0.5f
        require(rx > 0f && ry > 0f && rz > 0f) { "Eye ellipsoid has invalid dimensions." }
        val vertices = mutableListOf<GltfVertex>()
        val segments = 24
        for (i in 0..segments) {
            val t = i.toFloat() / segments
            val xNorm = (t * 2f - 1f) * 0.94f
            val arch = sin((t * Math.PI).toFloat())
            val yNorm = (if (upper) 1f else -1f) * 0.78f * arch
            val x = center.x + xNorm * rx
            val y = center.y + yNorm * ry
            // Two rows form a narrow, shaded lid margin with real surface area.
            for (row in 0..1) {
                val offset = if (row == 0) 0f else (if (upper) -1f else 1f) * 0.004f
                val rowYNorm = yNorm + offset / ry
                val surface = sqrt((1.015f * 1.015f - xNorm * xNorm - rowYNorm * rowYNorm).coerceAtLeast(0f))
                val z = center.z - rz * surface - 0.0013f
                vertices += GltfVertex(
                    Vec3(x, y + offset, z),
                    Vec3(0f, 0f, -1f),
                    t to row.toFloat()
                )
            }
        }
        val indices = mutableListOf<Int>()
        for (i in 0 until segments) {
            val a = i * 2
            val b = a + 2
            indices += listOf(a, b, a + 1, a + 1, b, b + 1)
        }
        return GltfPrimitive(
            name = "eyelid-${if (upper) "upper" else "lower"}-$side",
            vertices = vertices,
            indices = indices.toIntArray(),
            material = eye.material.copy(name = "eyelid-surface", baseColor = Vec3(0.48f, 0.28f, 0.22f), roughness = 0.62f),
            meshIndex = -1
        )
    }

    private fun recalculateNormals(primitive: GltfPrimitive): GltfPrimitive {
        val sums = MutableList(primitive.vertices.size) { Vec3() }
        primitive.indices.toList().chunked(3).filter { it.size == 3 && it.all { index -> index in primitive.vertices.indices } }.forEach { tri ->
            val a = primitive.vertices[tri[0]].position
            val b = primitive.vertices[tri[1]].position
            val c = primitive.vertices[tri[2]].position
            val ab = b - a
            val ac = c - a
            val n = Vec3(
                ab.y * ac.z - ab.z * ac.y,
                ab.z * ac.x - ab.x * ac.z,
                ab.x * ac.y - ab.y * ac.x
            )
            tri.forEach { index ->
                val old = sums[index]
                sums[index] = Vec3(old.x + n.x, old.y + n.y, old.z + n.z)
            }
        }
        val vertices = primitive.vertices.mapIndexed { index, vertex ->
            val n = sums[index]
            val length = sqrt(n.x * n.x + n.y * n.y + n.z * n.z)
            if (length > 1e-8f) vertex.copy(normal = Vec3(n.x / length, n.y / length, n.z / length)) else vertex
        }
        return primitive.copy(vertices = vertices)
    }

    fun apply(model: GltfModel, controls: EyeMotionControls): Pair<GltfModel, EyeMotionReport> {
        val required = listOf(
            "eye-white-left", "iris-left", "pupil-left",
            "eye-white-right", "iris-right", "pupil-right"
        )
        val byName = model.primitives.associateBy { it.name }
        require(required.all { byName[it] != null }) {
            "The model does not contain separated left/right eyeball primitives. Rebuild it with ProceduralCharacterGenerator."
        }
        val skinIndex = model.primitives.indexOfFirst { it.name == "skin" }
        require(skinIndex >= 0) { "The generated character has no skin surface for eyelid response." }

        data class EyePose(val center: Vec3, val yaw: Float, val pitch: Float, val blink: Float, val side: String)
        fun center(primitive: GltfPrimitive): Vec3 {
            val points = primitive.vertices.map { it.position }
            require(points.isNotEmpty()) { "Eyeball primitive '${primitive.name}' is empty." }
            return Vec3(
                (points.minOf { it.x } + points.maxOf { it.x }) * 0.5f,
                (points.minOf { it.y } + points.maxOf { it.y }) * 0.5f,
                (points.minOf { it.z } + points.maxOf { it.z }) * 0.5f
            )
        }
        val eyes = listOf(
            EyePose(center(byName.getValue("eye-white-left")), controls.yawLeftDegrees, controls.pitchLeftDegrees, controls.blinkLeft, "left"),
            EyePose(center(byName.getValue("eye-white-right")), controls.yawRightDegrees, controls.pitchRightDegrees, controls.blinkRight, "right")
        )
        val movedCounts = mutableMapOf("left" to 0, "right" to 0)
        val radians = (Math.PI / 180.0).toFloat()

        val rotated = model.primitives.map { primitive ->
            val side = when {
                primitive.name.endsWith("-left") && eyeParts.any { primitive.name.startsWith("$it-") } -> "left"
                primitive.name.endsWith("-right") && eyeParts.any { primitive.name.startsWith("$it-") } -> "right"
                else -> null
            }
            if (side == null) primitive else {
                val pose = eyes.first { it.side == side }
                val yaw = pose.yaw * radians
                val pitch = pose.pitch * radians
                val cy = cos(yaw); val sy = sin(yaw)
                val cx = cos(pitch); val sx = sin(pitch)
                val vertices = primitive.vertices.map { vertex ->
                    val p = vertex.position
                    val n = vertex.normal
                    fun rotate(v: Vec3, translate: Boolean): Vec3 {
                        val x = if (translate) v.x - pose.center.x else v.x
                        val y = if (translate) v.y - pose.center.y else v.y
                        val z = if (translate) v.z - pose.center.z else v.z
                        val yawX = x * cy + z * sy
                        val yawZ = -x * sy + z * cy
                        val pitchY = y * cx - yawZ * sx
                        val pitchZ = y * sx + yawZ * cx
                        return if (translate) Vec3(yawX + pose.center.x, pitchY + pose.center.y, pitchZ + pose.center.z)
                        else Vec3(yawX, pitchY, pitchZ)
                    }
                    val next = vertex.copy(position = rotate(p, true), normal = rotate(n, false))
                    if (next.position != p) movedCounts[side] = movedCounts.getValue(side) + 1
                    next
                }
                primitive.copy(vertices = vertices)
            }
        }.toMutableList()

        // Localized eyelid response on the generated skin surface. It is a weighted surface
        // deformation, not a separate eyelid skeleton or collision-constrained contact solver.
        val skin = rotated[skinIndex]
        var movedLids = 0
        val lidVertices = skin.vertices.map { vertex ->
            var x = vertex.position.x
            var y = vertex.position.y
            var z = vertex.position.z
            eyes.forEach { eye ->
                val dx = (vertex.position.x - eye.center.x) / 0.030f
                val dy = (vertex.position.y - eye.center.y) / 0.022f
                val front = exp(-0.5f * ((vertex.position.z - (eye.center.z + 0.010f)) / 0.035f).let { it * it })
                val horizontal = exp(-0.5f * dx * dx)
                val upper = horizontal * exp(-0.5f * ((dy - 0.72f) / 0.68f).let { it * it }) * front
                val lower = horizontal * exp(-0.5f * ((dy + 0.72f) / 0.68f).let { it * it }) * front
                val closure = eye.blink
                val gazeVertical = eye.pitch * radians / 25f
                val upperMove = (closure * 0.010f + gazeVertical.coerceIn(-1f, 1f) * 0.0025f) * upper
                val lowerMove = (closure * 0.006f - gazeVertical.coerceIn(-1f, 1f) * 0.0015f) * lower
                y -= upperMove
                y += lowerMove
                z += (upperMove + lowerMove) * 0.12f
            }
            val next = vertex.copy(position = Vec3(x, y, z))
            if (next.position != vertex.position) movedLids++
            next
        }
        val normalSums = MutableList(lidVertices.size) { Vec3() }
        skin.indices.toList().chunked(3).filter { it.size == 3 }.forEach { triangle ->
            val a = lidVertices[triangle[0]].position
            val b = lidVertices[triangle[1]].position
            val c = lidVertices[triangle[2]].position
            val ab = Vec3(b.x - a.x, b.y - a.y, b.z - a.z)
            val ac = Vec3(c.x - a.x, c.y - a.y, c.z - a.z)
            val normal = Vec3(ab.y * ac.z - ab.z * ac.y, ab.z * ac.x - ab.x * ac.z, ab.x * ac.y - ab.y * ac.x)
            triangle.forEach { index ->
                val oldNormal = normalSums[index]
                normalSums[index] = Vec3(oldNormal.x + normal.x, oldNormal.y + normal.y, oldNormal.z + normal.z)
            }
        }
        val normalizedLids = lidVertices.mapIndexed { index, vertex ->
            val normal = normalSums[index]
            val length = kotlin.math.sqrt(normal.x * normal.x + normal.y * normal.y + normal.z * normal.z)
            if (length > 0.000001f) vertex.copy(normal = Vec3(normal.x / length, normal.y / length, normal.z / length)) else vertex
        }
        rotated[skinIndex] = skin.copy(vertices = normalizedLids)

        // Enforce eyelid contact against the actual rotated sclera triangle surface.
        // Closest-point projection is performed on every valid triangle, not at the eye centre.
        val requiredClearance = 0.0008f
        var minimumLidClearance = Float.POSITIVE_INFINITY
        var minimumSurfaceClearance = Float.POSITIVE_INFINITY
        var movedLidGeometry = 0
        var testedLidVertices = 0
        var penetratingLidVertices = 0
        var maximumPenetration = 0f
        var correctedLidVertices = 0
        var invalidEyeTriangles = 0

        fun dot(a: Vec3, b: Vec3) = a.x * b.x + a.y * b.y + a.z * b.z
        fun cross(a: Vec3, b: Vec3) = Vec3(
            a.y * b.z - a.z * b.y,
            a.z * b.x - a.x * b.z,
            a.x * b.y - a.y * b.x
        )
        fun normalized(v: Vec3): Vec3 {
            val length = sqrt(dot(v, v))
            return if (length > 1e-9f) Vec3(v.x / length, v.y / length, v.z / length) else Vec3(0f, 0f, -1f)
        }
        fun closestPointOnTriangle(p: Vec3, a: Vec3, b: Vec3, c: Vec3): Vec3 {
            val ab = b - a
            val ac = c - a
            val ap = p - a
            val d1 = dot(ab, ap)
            val d2 = dot(ac, ap)
            if (d1 <= 0f && d2 <= 0f) return a
            val bp = p - b
            val d3 = dot(ab, bp)
            val d4 = dot(ac, bp)
            if (d3 >= 0f && d4 <= d3) return b
            val vc = d1 * d4 - d3 * d2
            if (vc <= 0f && d1 >= 0f && d3 <= 0f) return a + ab * (d1 / (d1 - d3))
            val cp = p - c
            val d5 = dot(ab, cp)
            val d6 = dot(ac, cp)
            if (d6 >= 0f && d5 <= d6) return c
            val vb = d5 * d2 - d1 * d6
            if (vb <= 0f && d2 >= 0f && d6 <= 0f) return a + ac * (d2 / (d2 - d6))
            val va = d3 * d6 - d5 * d4
            if (va <= 0f && (d4 - d3) >= 0f && (d5 - d6) >= 0f) {
                val edge = c - b
                return b + edge * ((d4 - d3) / ((d4 - d3) + (d5 - d6)))
            }
            val denominator = 1f / (va + vb + vc).coerceAtLeast(1e-12f)
            val v = vb * denominator
            val w = vc * denominator
            return a + ab * v + ac * w
        }
        fun eyeSurface(eye: EyePose): Triple<Vec3, List<Triple<Vec3, Vec3, Vec3>>, Vec3> {
            val sclera = rotated.first { it.name == ("eye-white-" + eye.side) }
            val points = sclera.vertices.map { it.position }
            val center = Vec3(
                (points.minOf { it.x } + points.maxOf { it.x }) * 0.5f,
                (points.minOf { it.y } + points.maxOf { it.y }) * 0.5f,
                (points.minOf { it.z } + points.maxOf { it.z }) * 0.5f
            )
            val radii = Vec3(
                ((points.maxOf { it.x } - points.minOf { it.x }) * 0.5f).coerceAtLeast(1e-6f),
                ((points.maxOf { it.y } - points.minOf { it.y }) * 0.5f).coerceAtLeast(1e-6f),
                ((points.maxOf { it.z } - points.minOf { it.z }) * 0.5f).coerceAtLeast(1e-6f)
            )
            val triangles = mutableListOf<Triple<Vec3, Vec3, Vec3>>()
            sclera.indices.toList().chunked(3).forEach { tri ->
                if (tri.size != 3 || tri.any { it !in points.indices }) {
                    invalidEyeTriangles++
                } else {
                    val a = points[tri[0]]
                    val b = points[tri[1]]
                    val c = points[tri[2]]
                    val n = cross(b - a, c - a)
                    if (dot(n, n) <= 1e-16f) invalidEyeTriangles++
                    else triangles += Triple(a, b, c)
                }
            }
            require(triangles.isNotEmpty()) { "Eye '" + eye.side + "' has no valid surface triangles for contact." }
            return Triple(center, triangles, radii)
        }

        eyes.forEach { eye ->
            val surface = eyeSurface(eye)
            val center = surface.first
            val eyeRadii = surface.third
            listOf("upper", "lower").forEach { lid ->
                val index = rotated.indexOfFirst { it.name == "eyelid-" + lid + "-" + eye.side }
                require(index >= 0) { "Missing " + lid + " eyelid geometry for " + eye.side + " eye." }
                val primitive = rotated[index]
                val corrected = primitive.vertices.map { vertex ->
                    val original = vertex.position
                    val closingY = center.y + (original.y - center.y) * (1f - eye.blink)
                    var candidate = Vec3(original.x, closingY, original.z)
                    var nearestPoint = Vec3()
                    var nearestNormal = Vec3(0f, 0f, -1f)
                    var nearestDistanceSquared = Float.POSITIVE_INFINITY
                    surface.second.forEach { (a, b, c) ->
                        val point = closestPointOnTriangle(candidate, a, b, c)
                        val delta = candidate - point
                        val distanceSquared = dot(delta, delta)
                        if (distanceSquared < nearestDistanceSquared) {
                            nearestDistanceSquared = distanceSquared
                            nearestPoint = point
                            var normal = normalized(cross(b - a, c - a))
                            if (dot(normal, point - center) < 0f) normal = normal * -1f
                            nearestNormal = normal
                        }
                    }
                    testedLidVertices++
                    val signedDistance = dot(candidate - nearestPoint, nearestNormal)
                    if (signedDistance < 0f) {
                        penetratingLidVertices++
                        maximumPenetration = maxOf(maximumPenetration, -signedDistance)
                    }
                    val correction = (requiredClearance - signedDistance).coerceAtLeast(0f)
                    if (correction > 0f) {
                        candidate += nearestNormal * correction
                        correctedLidVertices++
                    }
                    val finalDistance = dot(candidate - nearestPoint, nearestNormal)
                    minimumSurfaceClearance = minOf(minimumSurfaceClearance, finalDistance)
                    val nx = (candidate.x - center.x) / eyeRadii.x
                    val ny = (candidate.y - center.y) / eyeRadii.y
                    val nz = (candidate.z - center.z) / eyeRadii.z
                    minimumLidClearance = minOf(minimumLidClearance, sqrt(nx * nx + ny * ny + nz * nz))
                    if (candidate != original) movedLidGeometry++
                    vertex.copy(position = candidate)
                }
                rotated[index] = recalculateNormals(primitive.copy(vertices = corrected))
            }
        }
        val report = EyeMotionReport(
            leftEyePrimitiveCount = 3,
            rightEyePrimitiveCount = 3,
            movedLeftVertices = movedCounts.getValue("left"),
            movedRightVertices = movedCounts.getValue("right"),
            movedEyelidVertices = movedLids,
            eyelidPrimitiveCount = movedLidGeometry,
            minimumLidClearance = if (minimumLidClearance.isFinite()) minimumLidClearance else 0f,
            testedLidVertices = testedLidVertices,
            penetratingLidVertices = penetratingLidVertices,
            maximumPenetration = maximumPenetration,
            correctedLidVertices = correctedLidVertices,
            minimumSurfaceClearance = if (minimumSurfaceClearance.isFinite()) minimumSurfaceClearance else 0f,
            invalidEyeTriangles = invalidEyeTriangles,
            contactConstraintSatisfied = minimumSurfaceClearance >= requiredClearance - 1e-5f && invalidEyeTriangles == 0
        )
        return model.copy(primitives = rotated) to report
    }
}
