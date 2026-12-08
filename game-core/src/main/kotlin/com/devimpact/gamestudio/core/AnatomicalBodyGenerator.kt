package com.devimpact.gamestudio.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Proportional controls for the procedural human body blockout.
 *
 * Values are multipliers around the neutral adult proportions. This is a geometric
 * construction model, not a medical/anatomical simulation or a scanned human model.
 */
data class HumanBodyProportions(
    val height: Float = 1.8f,
    val shoulderWidth: Float = 1f,
    val chestWidth: Float = 1f,
    val waistWidth: Float = 1f,
    val hipWidth: Float = 1f,
    val chestDepth: Float = 1f,
    val armLength: Float = 1f,
    val legLength: Float = 1f,
    val muscularity: Float = 0.35f,
    val bodyFat: Float = 0.25f
) {
    init {
        require(height.isFinite() && height in 1.35f..2.25f)
        require(listOf(shoulderWidth, chestWidth, waistWidth, hipWidth, chestDepth, armLength, legLength)
            .all { it.isFinite() && it in 0.65f..1.4f })
        require(muscularity.isFinite() && muscularity in 0f..1f)
        require(bodyFat.isFinite() && bodyFat in 0f..1f)
    }
}

/**
 * Creates a ring-based human body surface with proportion-aware torso, upper/lower arms,
 * thighs and calves. The output is real indexed triangle geometry suitable for glTF.
 *
 * The limbs intentionally overlap the torso at the shoulder/hip joints; this first
 * production step provides shaped anatomical masses but does not claim watertight
 * retopology or deformation-ready edge flow.
 */
object AnatomicalBodyGenerator {
    private data class Ring(val center: Vec3, val radiusX: Float, val radiusZ: Float)

    fun createPrimitive(proportions: HumanBodyProportions = HumanBodyProportions()): GltfPrimitive {
        val vertices = mutableListOf<GltfVertex>()
        val indices = mutableListOf<Int>()
        val heightScale = proportions.height / 1.8f
        val fat = proportions.bodyFat
        val muscle = proportions.muscularity
        val chestX = proportions.chestWidth * (1f + muscle * 0.12f + fat * 0.08f)
        val chestZ = proportions.chestDepth * (1f + muscle * 0.06f + fat * 0.13f)
        val waistX = proportions.waistWidth * (1f + fat * 0.17f - muscle * 0.04f)
        val hipX = proportions.hipWidth * (1f + fat * 0.08f)
        val shoulderX = proportions.shoulderWidth * (1f + muscle * 0.08f)

        val torso = listOf(
            Ring(Vec3(0f, 0.72f, 0f), 0.155f * hipX, 0.118f * (1f + fat * 0.12f)),
            Ring(Vec3(0f, 0.80f, 0f), 0.177f * hipX, 0.132f * (1f + fat * 0.12f)),
            Ring(Vec3(0f, 0.91f, 0f), 0.153f * waistX, 0.112f * (1f + fat * 0.16f)),
            Ring(Vec3(0f, 1.04f, 0f), 0.169f * waistX, 0.125f * (1f + fat * 0.16f)),
            Ring(Vec3(0f, 1.17f, 0f), 0.205f * chestX, 0.142f * chestZ),
            Ring(Vec3(0f, 1.29f, 0f), 0.226f * chestX, 0.151f * chestZ),
            Ring(Vec3(0f, 1.37f, 0f), 0.207f * shoulderX, 0.132f * chestZ),
            Ring(Vec3(0f, 1.43f, 0f), 0.086f, 0.082f)
        ).map { Ring(Vec3(it.center.x, it.center.y * heightScale, it.center.z), it.radiusX, it.radiusZ) }
        appendLoft(vertices, indices, torso, 32, 5)

        for (side in listOf(-1f, 1f)) {
            val armScale = proportions.armLength
            val armSections = listOf(
                Ring(Vec3(side * 0.195f * shoulderX, 1.365f, 0f), 0.091f * shoulderX, 0.091f),
                Ring(Vec3(side * 0.255f * shoulderX, 1.255f, -0.002f), 0.083f * (1f + muscle * 0.18f), 0.078f),
                Ring(Vec3(side * 0.305f, 1.115f, -0.006f), 0.066f * (1f + muscle * 0.12f), 0.063f),
                Ring(Vec3(side * 0.337f, 1.045f, -0.008f), 0.052f, 0.052f),
                Ring(Vec3(side * 0.356f, 0.925f, -0.012f), 0.058f * (1f + fat * 0.05f), 0.051f),
                Ring(Vec3(side * 0.365f, 0.835f, -0.014f), 0.038f, 0.038f)
            ).map { Ring(Vec3(it.center.x, (1.365f + (it.center.y - 1.365f) * armScale) * heightScale, it.center.z), it.radiusX, it.radiusZ) }
            appendLoft(vertices, indices, armSections, 16, 6)

            val legScale = proportions.legLength
            val thigh = listOf(
                Ring(Vec3(side * 0.105f * hipX, 0.775f, 0f), 0.103f * hipX, 0.112f * (1f + fat * 0.1f)),
                Ring(Vec3(side * 0.116f, 0.665f, 0.002f), 0.103f * (1f + muscle * 0.1f + fat * 0.12f), 0.108f),
                Ring(Vec3(side * 0.128f, 0.535f, 0.006f), 0.086f * (1f + muscle * 0.08f + fat * 0.1f), 0.091f),
                Ring(Vec3(side * 0.132f, 0.425f, 0.008f), 0.061f, 0.067f),
                Ring(Vec3(side * 0.134f, 0.385f, 0.008f), 0.060f, 0.064f)
            ).map { Ring(Vec3(it.center.x, (0.775f + (it.center.y - 0.775f) * legScale) * heightScale, it.center.z), it.radiusX, it.radiusZ) }
            appendLoft(vertices, indices, thigh, 18, 6)

            val calf = listOf(
                Ring(Vec3(side * 0.134f, 0.39f, 0.008f), 0.061f, 0.064f),
                Ring(Vec3(side * 0.139f, 0.315f, 0.008f), 0.069f * (1f + muscle * 0.12f), 0.068f),
                Ring(Vec3(side * 0.143f, 0.235f, 0.004f), 0.056f, 0.058f),
                Ring(Vec3(side * 0.145f, 0.145f, -0.002f), 0.041f, 0.044f),
                Ring(Vec3(side * 0.145f, 0.095f, -0.004f), 0.039f, 0.041f)
            ).map { Ring(Vec3(it.center.x, (0.39f + (it.center.y - 0.39f) * legScale) * heightScale, it.center.z), it.radiusX, it.radiusZ) }
            appendLoft(vertices, indices, calf, 18, 6)
        }

        val material = GltfMaterial(
            name = "anatomical-body",
            baseColor = Vec3(0.63f, 0.39f, 0.25f),
            metallic = 0f,
            roughness = 0.52f
        )
        return GltfPrimitive(
            name = "anatomical-body",
            vertices = vertices,
            indices = indices.toIntArray(),
            material = material,
            meshIndex = 0
        )
    }

    private fun appendLoft(
        vertices: MutableList<GltfVertex>,
        indices: MutableList<Int>,
        sections: List<Ring>,
        radialSegments: Int,
        subdivisions: Int
    ) {
        require(sections.size >= 2 && radialSegments >= 8 && subdivisions >= 1)
        val sampled = mutableListOf<Ring>()
        for (section in 0 until sections.lastIndex) {
            val p0 = sections[(section - 1).coerceAtLeast(0)]
            val p1 = sections[section]
            val p2 = sections[section + 1]
            val p3 = sections[(section + 2).coerceAtMost(sections.lastIndex)]
            for (step in 0 until subdivisions) {
                val t = step.toFloat() / subdivisions
                sampled += Ring(
                    Vec3(
                        catmull(p0.center.x, p1.center.x, p2.center.x, p3.center.x, t),
                        catmull(p0.center.y, p1.center.y, p2.center.y, p3.center.y, t),
                        catmull(p0.center.z, p1.center.z, p2.center.z, p3.center.z, t)
                    ),
                    catmull(p0.radiusX, p1.radiusX, p2.radiusX, p3.radiusX, t).coerceAtLeast(0.002f),
                    catmull(p0.radiusZ, p1.radiusZ, p2.radiusZ, p3.radiusZ, t).coerceAtLeast(0.002f)
                )
            }
        }
        sampled += sections.last()
        val base = vertices.size
        sampled.forEachIndexed { ringIndex, ring ->
            val previous = sampled[(ringIndex - 1).coerceAtLeast(0)].center
            val next = sampled[(ringIndex + 1).coerceAtMost(sampled.lastIndex)].center
            val tangent = normalize(next - previous)
            val reference = if (abs(tangent.z) < 0.9f) Vec3(0f, 0f, 1f) else Vec3(0f, 1f, 0f)
            val right = normalize(cross(reference, tangent))
            val forward = normalize(cross(tangent, right))
            for (segment in 0..radialSegments) {
                val angle = 2.0 * Math.PI * segment / radialSegments
                val c = cos(angle).toFloat()
                val s = sin(angle).toFloat()
                val position = ring.center + right * (c * ring.radiusX) + forward * (s * ring.radiusZ)
                val normal = normalize(right * (c / ring.radiusX) + forward * (s / ring.radiusZ))
                vertices += GltfVertex(position, normal, segment.toFloat() / radialSegments to (1f - ringIndex.toFloat() / sampled.size))
            }
        }
        val stride = radialSegments + 1
        val windingUp = sampled.last().center.y >= sampled.first().center.y
        for (ring in 0 until sampled.lastIndex) {
            for (segment in 0 until radialSegments) {
                val a = base + ring * stride + segment
                val b = a + stride
                if (windingUp) {
                    indices += listOf(a, b, a + 1, a + 1, b, b + 1)
                } else {
                    indices += listOf(a, a + 1, b, a + 1, b + 1, b)
                }
            }
        }
    }

    private fun catmull(p0: Float, p1: Float, p2: Float, p3: Float, t: Float): Float {
        val t2 = t * t
        val t3 = t2 * t
        return 0.5f * ((2f * p1) + (-p0 + p2) * t + (2f * p0 - 5f * p1 + 4f * p2 - p3) * t2 +
            (-p0 + 3f * p1 - 3f * p2 + p3) * t3)
    }

    private fun normalize(value: Vec3): Vec3 {
        val length = sqrt(value.x * value.x + value.y * value.y + value.z * value.z).coerceAtLeast(0.000001f)
        return value * (1f / length)
    }

    private fun cross(a: Vec3, b: Vec3) = Vec3(
        a.y * b.z - a.z * b.y,
        a.z * b.x - a.x * b.z,
        a.x * b.y - a.y * b.x
    )
}
