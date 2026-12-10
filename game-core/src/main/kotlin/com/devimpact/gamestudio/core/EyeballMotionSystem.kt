package com.devimpact.gamestudio.core

import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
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
    val movedEyelidVertices: Int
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

        val report = EyeMotionReport(
            leftEyePrimitiveCount = 3,
            rightEyePrimitiveCount = 3,
            movedLeftVertices = movedCounts.getValue("left"),
            movedRightVertices = movedCounts.getValue("right"),
            movedEyelidVertices = movedLids
        )
        return model.copy(primitives = rotated) to report
    }
}
