package com.devimpact.gamestudio.core

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Vertex-level blend-shape library for the procedural humanoid.
 * Weights are normalized to 0..1 and each target contributes a smooth,
 * spatially localized displacement to the exported mesh vertices.
 */
object MorphTargets {
    data class Definition(
        val id: String,
        val label: String,
        val center: Vec3,
        val radius: Vec3,
        val displacement: Vec3,
        val affectedMeshes: Set<String>
    )

    private val face = setOf("skin", "skin-details", "lips", "eye-white", "pupil", "hair", "hair-strands")
    private val body = setOf("skin", "clothing", "garment-details")
    private val all = body + face

    val definitions: List<Definition> = listOf(
        Definition("jaw_width", "Jaw width", Vec3(0f, 0.865f, 0.12f), Vec3(0.18f, 0.075f, 0.20f), Vec3(0.035f, 0f, 0f), face),
        Definition("cheek_fullness", "Cheek fullness", Vec3(0f, 0.925f, 0.12f), Vec3(0.22f, 0.075f, 0.18f), Vec3(0f, 0f, 0.025f), face),
        Definition("cheekbone_prominence", "Cheekbone prominence", Vec3(0f, 0.94f, 0.12f), Vec3(0.23f, 0.045f, 0.16f), Vec3(0f, 0.008f, 0.025f), face),
        Definition("chin_projection", "Chin projection", Vec3(0f, 0.835f, 0.10f), Vec3(0.12f, 0.055f, 0.13f), Vec3(0f, 0f, 0.035f), face),
        Definition("chin_width", "Chin width", Vec3(0f, 0.84f, 0.12f), Vec3(0.13f, 0.05f, 0.15f), Vec3(0.025f, 0f, 0f), face),
        Definition("nose_width", "Nose width", Vec3(0f, 0.925f, 0.08f), Vec3(0.075f, 0.07f, 0.10f), Vec3(0.018f, 0f, 0f), face),
        Definition("nose_length", "Nose length", Vec3(0f, 0.925f, 0.92f), Vec3(0.06f, 0.10f, 0.09f), Vec3(0f, -0.018f, 0.025f), face),
        Definition("nose_bridge", "Nose bridge", Vec3(0f, 0.94f, 0.08f), Vec3(0.045f, 0.10f, 0.07f), Vec3(0f, 0.01f, 0.018f), face),
        Definition("lip_fullness", "Lip fullness", Vec3(0f, 0.885f, 0.07f), Vec3(0.105f, 0.035f, 0.055f), Vec3(0f, 0f, 0.018f), face),
        Definition("eye_spacing", "Eye spacing", Vec3(0f, 0.955f, 0.09f), Vec3(0.20f, 0.045f, 0.09f), Vec3(0.025f, 0f, 0f), face),
        Definition("eye_size", "Eye size", Vec3(0f, 0.955f, 0.91f), Vec3(0.19f, 0.05f, 0.08f), Vec3(0f, 0.012f, 0.012f), face),
        Definition("brow_prominence", "Brow prominence", Vec3(0f, 0.972f, 0.10f), Vec3(0.20f, 0.035f, 0.08f), Vec3(0f, 0.006f, 0.018f), face),
        Definition("forehead_height", "Forehead height", Vec3(0f, 0.985f, 0.5f), Vec3(0.19f, 0.06f, 0.18f), Vec3(0f, 0.025f, 0f), face),
        Definition("head_width", "Head width", Vec3(0f, 0.92f, 0f), Vec3(0.20f, 0.18f, 0.20f), Vec3(0.035f, 0f, 0f), face),
        Definition("neck_thickness", "Neck thickness", Vec3(0f, 0.80f, 0.5f), Vec3(0.10f, 0.12f, 0.12f), Vec3(0.018f, 0f, 0f), body),
        Definition("shoulder_mass", "Shoulder mass", Vec3(0.22f, 0.77f, 0.5f), Vec3(0.34f, 0.10f, 0.18f), Vec3(0.04f, 0f, 0f), body),
        Definition("chest_volume", "Chest volume", Vec3(0f, 0.66f, 0.5f), Vec3(0.27f, 0.11f, 0.18f), Vec3(0f, 0f, 0.035f), body),
        Definition("waist_width", "Waist width", Vec3(0f, 0.48f, 0.5f), Vec3(0.22f, 0.10f, 0.16f), Vec3(0.035f, 0f, 0f), body),
        Definition("belly_fullness", "Belly fullness", Vec3(0f, 0.49f, 0.18f), Vec3(0.20f, 0.13f, 0.16f), Vec3(0f, 0f, 0.045f), body),
        Definition("hip_width", "Hip width", Vec3(0f, 0.34f, 0.5f), Vec3(0.23f, 0.10f, 0.17f), Vec3(0.035f, 0f, 0f), body),
        Definition("glute_volume", "Glute volume", Vec3(0f, 0.34f, 0.85f), Vec3(0.22f, 0.10f, 0.13f), Vec3(0f, 0f, -0.04f), body),
        Definition("upper_arm_volume", "Upper arm volume", Vec3(0.34f, 0.64f, 0.5f), Vec3(0.16f, 0.22f, 0.15f), Vec3(0.025f, 0f, 0f), body),
        Definition("forearm_volume", "Forearm volume", Vec3(0.43f, 0.47f, 0.5f), Vec3(0.12f, 0.18f, 0.13f), Vec3(0.018f, 0f, 0f), body),
        Definition("thigh_volume", "Thigh volume", Vec3(0.12f, 0.20f, 0.5f), Vec3(0.18f, 0.22f, 0.16f), Vec3(0.025f, 0f, 0f), body),
        Definition("calf_volume", "Calf volume", Vec3(0.15f, 0.075f, 0.5f), Vec3(0.12f, 0.15f, 0.12f), Vec3(0.018f, 0f, 0f), body)
    )

    fun validate(weights: Map<String, Float>) {
        require(weights.all { (id, weight) -> definitions.any { it.id == id } && weight.isFinite() && weight in 0f..1f }) {
            "Morph weights must use known target IDs and finite values between 0 and 1"
        }
    }

    fun apply(model: GltfModel, weights: Map<String, Float>): GltfModel {
        validate(weights)
        if (weights.values.all { it == 0f }) return model
        val allPositions = model.primitives.flatMap { primitive -> primitive.vertices.map { it.position } }
        if (allPositions.isEmpty()) return model
        val minX = allPositions.minOf { it.x }; val maxX = allPositions.maxOf { it.x }
        val minY = allPositions.minOf { it.y }; val maxY = allPositions.maxOf { it.y }
        val minZ = allPositions.minOf { it.z }; val maxZ = allPositions.maxOf { it.z }
        val globalSize = Vec3(
            (maxX - minX).coerceAtLeast(0.0001f),
            (maxY - minY).coerceAtLeast(0.0001f),
            (maxZ - minZ).coerceAtLeast(0.0001f)
        )
        val globalCenter = Vec3((minX + maxX) * 0.5f, (minY + maxY) * 0.5f, (minZ + maxZ) * 0.5f)
        val globalMin = Vec3(minX, minY, minZ)
        val updated = model.primitives.map { primitive ->
            val active = definitions.filter { it.id in weights && (weights[it.id] ?: 0f) > 0f && primitive.name in it.affectedMeshes }
            if (active.isEmpty() || primitive.vertices.isEmpty()) primitive
            else deform(primitive, active.associate { it to (weights[it.id] ?: 0f) }, globalMin, globalSize, globalCenter)
        }
        return model.copy(primitives = updated)
    }

    private fun deform(
        primitive: GltfPrimitive,
        active: Map<Definition, Float>,
        boundsMin: Vec3,
        boundsSize: Vec3,
        boundsCenter: Vec3
    ): GltfPrimitive {
        val positions = primitive.vertices.map { it.position }
        val sx = boundsSize.x
        val sy = boundsSize.y
        val sz = boundsSize.z
        val moved = positions.map { p ->
            var delta = Vec3()
            active.forEach { (target, amount) ->
                val normalized = Vec3((p.x - boundsCenter.x) / sx + 0.5f, (p.y - boundsMin.y) / sy, (p.z - boundsCenter.z) / sz + 0.5f)
                val dx = (kotlin.math.abs(normalized.x - 0.5f) - target.center.x) / target.radius.x
                val dy = (normalized.y - target.center.y) / target.radius.y
                val dz = (normalized.z - target.center.z) / target.radius.z
                val falloff = exp(-0.5f * (dx * dx + dy * dy + dz * dz))
                delta += Vec3(target.displacement.x * sx * kotlin.math.sign(p.x), target.displacement.y * sy, target.displacement.z * sz * kotlin.math.sign(p.z)) * (falloff * amount)
            }
            p + delta
        }
        val normalSums = MutableList(moved.size) { Vec3() }
        val indices = primitive.indices
        for (i in indices.indices step 3) {
            if (i + 2 >= indices.size) break
            val a = indices[i]; val b = indices[i + 1]; val c = indices[i + 2]
            if (a !in moved.indices || b !in moved.indices || c !in moved.indices) continue
            val ab = moved[b] - moved[a]
            val ac = moved[c] - moved[a]
            val n = Vec3(ab.y * ac.z - ab.z * ac.y, ab.z * ac.x - ab.x * ac.z, ab.x * ac.y - ab.y * ac.x)
            normalSums[a] = normalSums[a] + n
            normalSums[b] = normalSums[b] + n
            normalSums[c] = normalSums[c] + n
        }
        val vertices = primitive.vertices.mapIndexed { index, vertex ->
            val n = normalSums[index]
            val length = sqrt(n.x * n.x + n.y * n.y + n.z * n.z)
            val normal = if (length > 1e-8f && length.isFinite()) Vec3(n.x / length, n.y / length, n.z / length) else vertex.normal
            vertex.copy(position = moved[index], normal = normal)
        }
        return primitive.copy(vertices = vertices)
    }
}
