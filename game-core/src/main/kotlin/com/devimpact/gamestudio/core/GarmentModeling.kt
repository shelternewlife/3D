package com.devimpact.gamestudio.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

@kotlinx.serialization.Serializable
enum class GarmentKind { TOP, SKIRT, TROUSERS }

/** Measurable garment dimensions in metres; changing any value regenerates the sewn 3D pattern. */
@kotlinx.serialization.Serializable
data class GarmentPattern(
    val kind: GarmentKind = GarmentKind.TOP,
    val chest: Float = 0.96f,
    val waist: Float = 0.78f,
    val hip: Float = 0.98f,
    val shoulder: Float = 0.42f,
    val length: Float = 0.62f,
    val sleeveLength: Float = 0.58f,
    val sleeveWidth: Float = 0.16f,
    val ease: Float = 0.04f,
    val clothThickness: Float = 0.012f,
    val radialSegments: Int = 32,
    val verticalSegments: Int = 12
) {
    init {
        require(listOf(chest, waist, hip, shoulder, length, sleeveLength, sleeveWidth, ease, clothThickness).all { it.isFinite() })
        require(chest in 0.45f..2.2f && waist in 0.4f..2f && hip in 0.45f..2.2f)
        require(shoulder in 0.2f..0.8f && length in 0.25f..1.5f && sleeveLength in 0.1f..1.2f)
        require(sleeveWidth in 0.07f..0.35f && ease in 0f..0.2f && clothThickness in 0.001f..0.05f)
        require(radialSegments in 12..96 && verticalSegments in 3..48)
    }
}

/** Non-destructive pattern adjustments. Values are applied to the base pattern, not accumulated. */
@kotlinx.serialization.Serializable
data class GarmentShape(
    val waistTaper: Float = 0f,
    val chestFullness: Float = 0f,
    val hipFullness: Float = 0f,
    val hemFlare: Float = 0f,
    val lengthScale: Float = 1f,
    val sleeveScale: Float = 1f
) {
    init {
        require(listOf(waistTaper, chestFullness, hipFullness, hemFlare, lengthScale, sleeveScale).all { it.isFinite() })
        require(waistTaper in -0.35f..0.65f && chestFullness in -0.3f..0.6f)
        require(hipFullness in -0.3f..0.6f && hemFlare in -0.4f..0.9f)
        require(lengthScale in 0.5f..1.8f && sleeveScale in 0.35f..1.8f)
    }
}

@kotlinx.serialization.Serializable
data class GarmentComponent(
    val pattern: GarmentPattern,
    val shape: GarmentShape = GarmentShape()
)

data class GarmentBuildResult(
    val mesh: EditableMesh,
    val pattern: GarmentPattern,
    val shape: GarmentShape,
    val panelCount: Int,
    val seamCount: Int
)

/**
 * Procedural garment construction from dimensioned pattern panels.
 * Produces closed, thickened triangle geometry that can be stored as a normal EditableMesh,
 * sculpted, subdivided, assigned materials and exported with the regular scene pipeline.
 */
object GarmentModeling {
    private data class Profile(val y: Float, val radiusX: Float, val radiusZ: Float, val centerX: Float = 0f)

    fun build(pattern: GarmentPattern, shape: GarmentShape = GarmentShape()): GarmentBuildResult {
        val pieces = when (pattern.kind) {
            GarmentKind.TOP -> buildTop(pattern, shape)
            GarmentKind.SKIRT -> listOf(buildSkirt(pattern, shape))
            GarmentKind.TROUSERS -> buildTrousers(pattern, shape)
        }
        val combined = combine(pieces)
        val thick = solidify(combined, pattern.clothThickness)
        return GarmentBuildResult(
            mesh = thick,
            pattern = pattern,
            shape = shape,
            panelCount = when (pattern.kind) { GarmentKind.TOP -> 4; GarmentKind.SKIRT -> 2; GarmentKind.TROUSERS -> 4 },
            seamCount = when (pattern.kind) { GarmentKind.TOP -> 6; GarmentKind.SKIRT -> 2; GarmentKind.TROUSERS -> 6 }
        )
    }

    /** Rebuild from dimensions and controls, so repeated edits never accumulate vertex drift. */
    fun reshape(pattern: GarmentPattern, shape: GarmentShape): GarmentBuildResult = build(pattern, shape)

    private fun buildTop(p: GarmentPattern, s: GarmentShape): List<EditableMesh> {
        val chest = (p.chest + p.ease * 2f) * (1f + s.chestFullness)
        val waist = (p.waist + p.ease * 2f) * (1f - s.waistTaper)
        val hip = (p.hip + p.ease * 2f) * (1f + s.hipFullness)
        val h = p.length * s.lengthScale
        val profiles = listOf(
            Profile(0f, hip * 0.5f, hip * 0.16f),
            Profile(h * 0.12f, (hip * 0.72f + waist * 0.28f) * 0.5f, hip * 0.15f),
            Profile(h * 0.38f, waist * 0.5f, waist * 0.145f),
            Profile(h * 0.68f, chest * 0.5f, chest * 0.16f),
            Profile(h * 0.9f, p.shoulder * 0.5f, chest * 0.14f),
            Profile(h, p.shoulder * 0.43f, chest * 0.12f)
        )
        val body = loft(profiles, p.radialSegments, false)
        val sleeveLength = p.sleeveLength * s.sleeveScale
        val sleeveRadius = p.sleeveWidth * 0.5f
        val sleeves = listOf(-1f, 1f).map { side ->
            loft(
                listOf(
                    Profile(h * 0.84f, sleeveRadius * 1.45f, sleeveRadius * 1.25f, side * p.shoulder * 0.47f),
                    Profile(h * 0.77f - sleeveLength * 0.2f, sleeveRadius * 1.2f, sleeveRadius * 1.1f, side * (p.shoulder * 0.47f + sleeveLength * 0.2f)),
                    Profile(h * 0.72f - sleeveLength * 0.65f, sleeveRadius, sleeveRadius, side * (p.shoulder * 0.47f + sleeveLength * 0.65f)),
                    Profile(h * 0.7f - sleeveLength, sleeveRadius * 0.88f, sleeveRadius * 0.9f, side * (p.shoulder * 0.47f + sleeveLength))
                ),
                max(16, p.radialSegments / 2), false
            )
        }
        return listOf(body) + sleeves
    }

    private fun buildSkirt(p: GarmentPattern, s: GarmentShape): EditableMesh {
        val waist = (p.waist + p.ease * 2f) * (1f - s.waistTaper)
        val hip = (p.hip + p.ease * 2f) * (1f + s.hipFullness)
        val hem = hip * (1f + s.hemFlare)
        val h = p.length * s.lengthScale
        return loft(
            listOf(
                Profile(0f, hem * 0.5f, hem * 0.16f),
                Profile(h * 0.2f, (hem * 0.7f + hip * 0.3f) * 0.5f, hip * 0.15f),
                Profile(h * 0.65f, hip * 0.5f, hip * 0.15f),
                Profile(h, waist * 0.5f, waist * 0.15f)
            ), p.radialSegments, false
        )
    }

    private fun buildTrousers(p: GarmentPattern, s: GarmentShape): List<EditableMesh> {
        val waist = (p.waist + p.ease * 2f) * (1f - s.waistTaper)
        val hip = (p.hip + p.ease * 2f) * (1f + s.hipFullness)
        val legLength = p.length * s.lengthScale
        return listOf(-1f, 1f).map { side ->
            val radiusTop = hip * 0.25f
            val radiusBottom = waist * 0.17f
            loft(
                listOf(
                    Profile(0f, radiusBottom * 0.92f, radiusBottom * 0.9f, side * hip * 0.19f),
                    Profile(legLength * 0.12f, radiusBottom, radiusBottom, side * hip * 0.19f),
                    Profile(legLength * 0.58f, radiusTop * 0.72f, radiusTop * 0.7f, side * hip * 0.19f),
                    Profile(legLength, radiusTop, radiusTop * 0.9f, side * hip * 0.19f)
                ), max(16, p.radialSegments / 2), false
            )
        }
    }

    /** Creates a closed loft surface from sewn cross-section rings. */
    private fun loft(profiles: List<Profile>, segments: Int, reverse: Boolean): EditableMesh {
        require(profiles.size >= 2)
        val vertices = mutableListOf<Float3>()
        profiles.forEach { profile ->
            repeat(segments) { i ->
                val angle = 2.0 * PI * i / segments
                vertices += Float3(
                    profile.centerX + cos(angle).toFloat() * profile.radiusX,
                    profile.y,
                    sin(angle).toFloat() * profile.radiusZ
                )
            }
        }
        val indices = mutableListOf<Int>()
        for (ring in 0 until profiles.lastIndex) {
            for (i in 0 until segments) {
                val next = (i + 1) % segments
                val a = ring * segments + i
                val b = ring * segments + next
                val c = (ring + 1) * segments + next
                val d = (ring + 1) * segments + i
                if (!reverse) indices.addAll(listOf(a, b, d, b, c, d))
                else indices.addAll(listOf(a, d, b, b, d, c))
            }
        }
        val bottom = vertices.size
        vertices += Float3(profiles.first().centerX, profiles.first().y, 0f)
        val top = vertices.size
        vertices += Float3(profiles.last().centerX, profiles.last().y, 0f)
        for (i in 0 until segments) {
            val next = (i + 1) % segments
            indices.addAll(listOf(bottom, next, i))
            val last = (profiles.lastIndex * segments)
            indices.addAll(listOf(top, last + i, last + next))
        }
        return EditableMesh(vertices, indices)
    }

    /** Adds a real inner cloth surface and joins open boundaries to create a closed shell. */
    private fun solidify(mesh: EditableMesh, thickness: Float): EditableMesh {
        val normals = MeshSculpting.vertexNormals(mesh)
        val inner = mesh.vertices.mapIndexed { index, p ->
            val n = normals[index]
            Float3(p.x - n.x * thickness, p.y - n.y * thickness, p.z - n.z * thickness)
        }
        val vertices = mesh.vertices + inner
        val count = mesh.vertices.size
        val indices = mesh.indices.toMutableList()
        mesh.indices.chunked(3).forEach { tri -> indices.addAll(listOf(tri[0] + count, tri[2] + count, tri[1] + count)) }
        val edges = linkedMapOf<Long, Pair<Int, Int>>()
        val uses = hashMapOf<Long, Int>()
        mesh.indices.chunked(3).forEach { tri ->
            listOf(tri[0] to tri[1], tri[1] to tri[2], tri[2] to tri[0]).forEach { (a, b) ->
                val lo = min(a, b); val hi = max(a, b)
                val key = (lo.toLong() shl 32) or hi.toLong()
                edges.putIfAbsent(key, a to b)
                uses[key] = (uses[key] ?: 0) + 1
            }
        }
        edges.forEach { (key, edge) ->
            if (uses[key] == 1) {
                val (a, b) = edge
                indices.addAll(listOf(a, b, b + count, a, b + count, a + count))
            }
        }
        return EditableMesh(vertices, indices)
    }

    private fun combine(meshes: List<EditableMesh>): EditableMesh {
        require(meshes.isNotEmpty())
        val vertices = mutableListOf<Float3>()
        val indices = mutableListOf<Int>()
        meshes.forEach { mesh ->
            val offset = vertices.size
            vertices.addAll(mesh.vertices)
            mesh.indices.forEach { indices += it + offset }
        }
        return EditableMesh(vertices, indices)
    }
}
