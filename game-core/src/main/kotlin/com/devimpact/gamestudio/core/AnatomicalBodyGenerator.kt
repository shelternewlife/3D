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
    val headWidth: Float = 1f,
    val headHeight: Float = 1f,
    val headDepth: Float = 1f,
    val neckWidth: Float = 1f,
    val neckLength: Float = 1f,
    val shoulderWidth: Float = 1f,
    val shoulderDepth: Float = 1f,
    val chestWidth: Float = 1f,
    val chestDepth: Float = 1f,
    val waistWidth: Float = 1f,
    val waistDepth: Float = 1f,
    val hipWidth: Float = 1f,
    val hipDepth: Float = 1f,
    val upperArmLength: Float = 1f,
    val forearmLength: Float = 1f,
    val upperArmWidth: Float = 1f,
    val forearmWidth: Float = 1f,
    val upperLegLength: Float = 1f,
    val lowerLegLength: Float = 1f,
    val thighWidth: Float = 1f,
    val calfWidth: Float = 1f,
    // Backward-compatible global limb multipliers used by earlier project specs.
    val armLength: Float = 1f,
    val legLength: Float = 1f,
    val muscularity: Float = 0.35f,
    val bodyFat: Float = 0.25f
) {
    init {
        require(height.isFinite() && height in 1.35f..2.25f)
        val dimensions = listOf(
            headWidth, headHeight, headDepth, neckWidth, neckLength,
            shoulderWidth, shoulderDepth, chestWidth, chestDepth, waistWidth, waistDepth,
            hipWidth, hipDepth, upperArmLength, forearmLength, upperArmWidth, forearmWidth,
            upperLegLength, lowerLegLength, thighWidth, calfWidth, armLength, legLength
        )
        require(dimensions.all { it.isFinite() && it in 0.55f..1.6f }) {
            "Body region multipliers must be finite and between 0.55 and 1.6"
        }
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
        // Composition is a normalized 0..1 control. Keep the legacy neutral values
        // (muscle=0.35, fat=0.25) visually stable while applying independent regional
        // volume changes to the actual ring geometry.
        val muscleDelta = muscle - 0.35f
        val fatDelta = fat - 0.25f
        val chestX = proportions.chestWidth * (1f + muscle * 0.12f + fat * 0.08f + muscleDelta * 0.22f + fatDelta * 0.12f)
        val chestZ = proportions.chestDepth * (1f + muscle * 0.06f + fat * 0.13f + muscleDelta * 0.10f + fatDelta * 0.18f)
        val waistX = proportions.waistWidth * (1f + fat * 0.17f - muscle * 0.04f + fatDelta * 0.30f - muscleDelta * 0.12f)
        val hipX = proportions.hipWidth * (1f + fat * 0.08f + fatDelta * 0.20f)
        val shoulderX = proportions.shoulderWidth * (1f + muscle * 0.08f + muscleDelta * 0.24f + fatDelta * 0.06f)
        val shoulderZ = proportions.shoulderDepth * (1f + muscleDelta * 0.08f + fatDelta * 0.07f)
        val pelvisZ = proportions.hipDepth * (1f + fat * 0.1f + fatDelta * 0.18f)
        val waistZ = proportions.waistDepth * (1f + fat * 0.16f + fatDelta * 0.28f)
        val upperArmLength = proportions.armLength * proportions.upperArmLength
        val forearmLength = proportions.armLength * proportions.forearmLength
        val upperLegLength = proportions.legLength * proportions.upperLegLength
        val lowerLegLength = proportions.legLength * proportions.lowerLegLength

        val torso = listOf(
            Ring(Vec3(0f, 0.72f, 0f), 0.155f * hipX, 0.118f * pelvisZ),
            Ring(Vec3(0f, 0.80f, 0f), 0.177f * hipX, 0.132f * pelvisZ),
            Ring(Vec3(0f, 0.91f, 0f), 0.153f * waistX, 0.112f * waistZ),
            Ring(Vec3(0f, 1.04f, 0f), 0.169f * waistX, 0.125f * waistZ),
            Ring(Vec3(0f, 1.17f, 0f), 0.205f * chestX, 0.142f * chestZ),
            Ring(Vec3(0f, 1.29f, 0f), 0.226f * chestX, 0.151f * chestZ),
            Ring(Vec3(0f, 1.335f, 0f), 0.218f * shoulderX, 0.139f * shoulderZ),
            Ring(Vec3(0f, 1.37f, 0f), 0.207f * shoulderX, 0.132f * shoulderZ * chestZ),
            Ring(Vec3(0f, 1.43f, 0f), 0.086f * proportions.neckWidth, 0.082f * proportions.neckWidth)
        ).map { Ring(Vec3(it.center.x, it.center.y * heightScale, it.center.z), it.radiusX, it.radiusZ) }
        appendLoft(vertices, indices, torso, 32, 5)
        val neck = listOf(
            Ring(Vec3(0f, 1.385f, 0f), 0.072f * proportions.neckWidth, 0.068f * proportions.neckWidth),
            Ring(Vec3(0f, 1.445f, 0f), 0.061f * proportions.neckWidth, 0.059f * proportions.neckWidth),
            Ring(Vec3(0f, 1.505f, 0f), 0.064f * proportions.neckWidth, 0.061f * proportions.neckWidth),
            Ring(Vec3(0f, 1.555f, 0f), 0.075f * proportions.neckWidth, 0.071f * proportions.neckWidth)
        ).map { Ring(
            Vec3(it.center.x, (1.385f + (it.center.y - 1.385f) * proportions.neckLength) * heightScale, it.center.z),
            it.radiusX, it.radiusZ
        ) }
        appendLoft(vertices, indices, neck, 24, 4)

        for (side in listOf(-1f, 1f)) {
            // Shoulder-to-axilla transition: closely spaced control rings shape the
            // deltoid cap and taper the underside into the upper arm.
            val armSections = listOf(
                Ring(Vec3(side * 0.188f * shoulderX, 1.395f, 0f), 0.078f * shoulderX, 0.078f * shoulderZ),
                Ring(Vec3(side * 0.205f * shoulderX, 1.365f, 0f), 0.098f * shoulderX, 0.092f * shoulderZ),
                Ring(Vec3(side * 0.235f * shoulderX, 1.325f, -0.002f), 0.096f * shoulderX, 0.086f * shoulderZ),
                Ring(Vec3(side * 0.258f * shoulderX, 1.285f, -0.004f),
                    0.078f * (1f + muscleDelta * 0.30f + fatDelta * 0.16f),
                    0.073f * (1f + muscleDelta * 0.18f + fatDelta * 0.15f)),
                Ring(Vec3(side * 0.278f, 1.235f, -0.005f),
                    0.080f * (1f + muscle * 0.12f + muscleDelta * 0.38f + fatDelta * 0.20f),
                    0.074f * (1f + muscleDelta * 0.12f + fatDelta * 0.18f)),
                Ring(Vec3(side * 0.305f, 1.155f, -0.006f),
                    0.070f * (1f + muscle * 0.12f + muscleDelta * 0.34f + fatDelta * 0.18f),
                    0.066f * (1f + muscleDelta * 0.10f + fatDelta * 0.17f)),
                Ring(Vec3(side * 0.329f, 1.085f, -0.007f), 0.059f, 0.057f),
                // Rounded elbow transition with a narrow joint waist and gradual flare.
                Ring(Vec3(side * 0.340f, 1.055f, -0.008f), 0.053f, 0.052f),
                Ring(Vec3(side * 0.345f, 1.025f, -0.009f), 0.049f, 0.049f),
                Ring(Vec3(side * 0.350f, 0.995f, -0.010f), 0.052f, 0.050f),
                Ring(Vec3(side * 0.358f, 0.925f, -0.012f),
                    0.058f * (1f + fat * 0.05f + muscleDelta * 0.16f + fatDelta * 0.24f),
                    0.051f * (1f + fatDelta * 0.20f)),
                Ring(Vec3(side * 0.365f, 0.835f, -0.014f),
                    0.038f * (1f + fatDelta * 0.12f), 0.038f * (1f + fatDelta * 0.12f))
                        ).mapIndexed { index, ring ->
                val distanceFromShoulder = 1.365f - ring.center.y
                val scaledDistance = if (distanceFromShoulder <= 0.32f) distanceFromShoulder * upperArmLength
                    else 0.32f * upperArmLength + (distanceFromShoulder - 0.32f) * forearmLength
                val widthScale = if (index <= 5) proportions.upperArmWidth else proportions.forearmWidth
                Ring(
                    Vec3(ring.center.x * (1f + (shoulderX - 1f) * 0.35f), (1.365f - scaledDistance) * heightScale, ring.center.z),
                    ring.radiusX * widthScale, ring.radiusZ * widthScale
                )
            }
            appendLoft(vertices, indices, armSections, 16, 6)

            // Hip-to-thigh transition adds a controlled proximal flare and narrows
            // progressively toward the knee, avoiding an abrupt leg socket.
            val thigh = listOf(
                Ring(Vec3(side * 0.102f * hipX, 0.790f, 0f), 0.096f * hipX, 0.104f * pelvisZ),
                Ring(Vec3(side * 0.105f * hipX, 0.765f, 0f), 0.112f * hipX, 0.116f * pelvisZ),
                Ring(Vec3(side * 0.110f * hipX, 0.725f, 0.001f), 0.116f * hipX, 0.116f * pelvisZ),
                Ring(Vec3(side * 0.116f, 0.665f, 0.002f),
                    0.103f * (1f + muscle * 0.1f + fat * 0.12f + muscleDelta * 0.30f + fatDelta * 0.26f),
                    0.108f * (1f + muscleDelta * 0.18f + fatDelta * 0.30f)),
                Ring(Vec3(side * 0.128f, 0.535f, 0.006f),
                    0.086f * (1f + muscle * 0.08f + fat * 0.1f + muscleDelta * 0.24f + fatDelta * 0.22f),
                    0.091f * (1f + muscleDelta * 0.14f + fatDelta * 0.26f)),
                // Knee envelope: pre-patellar taper, joint center, then distal flare.
                Ring(Vec3(side * 0.131f, 0.465f, 0.007f), 0.069f, 0.073f),
                Ring(Vec3(side * 0.132f, 0.425f, 0.008f), 0.062f, 0.068f),
                Ring(Vec3(side * 0.133f, 0.395f, 0.008f), 0.060f, 0.065f),
                Ring(Vec3(side * 0.134f, 0.385f, 0.008f), 0.060f, 0.064f)
                        ).mapIndexed { index, ring ->
                val distanceFromHip = 0.775f - ring.center.y
                val scaledDistance = if (distanceFromHip <= 0.39f) distanceFromHip * upperLegLength
                    else 0.39f * upperLegLength + (distanceFromHip - 0.39f) * lowerLegLength
                Ring(
                    Vec3(ring.center.x, (0.775f - scaledDistance) * heightScale, ring.center.z),
                    ring.radiusX * proportions.thighWidth, ring.radiusZ * proportions.thighWidth
                )
            }
            appendLoft(vertices, indices, thigh, 18, 6)

            val calf = listOf(
                Ring(Vec3(side * 0.134f, 0.39f, 0.008f), 0.061f, 0.064f),
                Ring(Vec3(side * 0.139f, 0.315f, 0.008f),
                    0.069f * (1f + muscle * 0.12f + muscleDelta * 0.22f + fatDelta * 0.18f),
                    0.068f * (1f + muscleDelta * 0.16f + fatDelta * 0.22f)),
                Ring(Vec3(side * 0.143f, 0.235f, 0.004f), 0.056f, 0.058f),
                Ring(Vec3(side * 0.145f, 0.145f, -0.002f), 0.041f, 0.044f),
                Ring(Vec3(side * 0.145f, 0.095f, -0.004f), 0.039f, 0.041f)
            ).mapIndexed { index, ring ->
                val distanceFromKnee = 0.39f - ring.center.y
                Ring(
                    Vec3(ring.center.x, (0.39f - distanceFromKnee * lowerLegLength) * heightScale, ring.center.z),
                    ring.radiusX * proportions.calfWidth, ring.radiusZ * proportions.calfWidth
                )
            }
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
                        boundedCatmull(p0.center.x, p1.center.x, p2.center.x, p3.center.x, t),
                        boundedCatmull(p0.center.y, p1.center.y, p2.center.y, p3.center.y, t),
                        boundedCatmull(p0.center.z, p1.center.z, p2.center.z, p3.center.z, t)
                    ),
                    boundedCatmull(p0.radiusX, p1.radiusX, p2.radiusX, p3.radiusX, t).coerceAtLeast(0.002f),
                    boundedCatmull(p0.radiusZ, p1.radiusZ, p2.radiusZ, p3.radiusZ, t).coerceAtLeast(0.002f)
                )
            }
        }
        sampled += sections.last()
        val base = vertices.size
        sampled.forEachIndexed { ringIndex, ring ->
            val previous = sampled[(ringIndex - 1).coerceAtLeast(0)].center
            val next = sampled[(ringIndex + 1).coerceAtMost(sampled.lastIndex)].center
            val current = ring.center
            val rawTangent = next - previous
            val tangentFallback = if (ringIndex < sampled.lastIndex) next - current else current - previous
            val tangent = normalize(rawTangent, normalize(tangentFallback, Vec3(0f, 1f, 0f)))
            val reference = if (abs(tangent.z) < 0.9f) Vec3(0f, 0f, 1f) else Vec3(0f, 1f, 0f)
            val right = normalize(cross(reference, tangent), Vec3(1f, 0f, 0f))
            val forward = normalize(cross(tangent, right), Vec3(0f, 0f, 1f))
            for (segment in 0..radialSegments) {
                val angle = 2.0 * Math.PI * segment / radialSegments
                val c = cos(angle).toFloat()
                val s = sin(angle).toFloat()
                val position = ring.center + right * (c * ring.radiusX) + forward * (s * ring.radiusZ)
                val normal = normalize(right * (c / ring.radiusX) + forward * (s / ring.radiusZ), right)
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

    /**
     * Catmull-Rom interpolation bounded to the adjacent control values. The bounded
     * profile prevents overshoot at narrow waists, elbows, knees and abrupt body-shape
     * transitions while retaining smooth interpolation between rings.
     */
    private fun boundedCatmull(p0: Float, p1: Float, p2: Float, p3: Float, t: Float): Float {
        val t2 = t * t
        val t3 = t2 * t
        val value = 0.5f * ((2f * p1) + (-p0 + p2) * t + (2f * p0 - 5f * p1 + 4f * p2 - p3) * t2 +
            (-p0 + 3f * p1 - 3f * p2 + p3) * t3)
        return value.coerceIn(minOf(p1, p2), maxOf(p1, p2))
    }

    private fun normalize(value: Vec3, fallback: Vec3 = Vec3(0f, 1f, 0f)): Vec3 {
        val lengthSquared = value.x * value.x + value.y * value.y + value.z * value.z
        if (!lengthSquared.isFinite() || lengthSquared < 1e-12f) return fallback
        val inverseLength = 1f / sqrt(lengthSquared)
        return value * inverseLength
    }

    private fun cross(a: Vec3, b: Vec3) = Vec3(
        a.y * b.z - a.z * b.y,
        a.z * b.x - a.x * b.z,
        a.x * b.y - a.y * b.x
    )
}
