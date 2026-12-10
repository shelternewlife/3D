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
    enum class Direction { COMBINED, OUTWARD, DEPTH, VERTICAL, TILT, PITCH, CORNER_LIFT, TRANSLATE }

    data class Definition(
        val id: String,
        val label: String,
        val center: Vec3,
        val radius: Vec3,
        val displacement: Vec3,
        val affectedMeshes: Set<String>,
        val category: String = "Body",
        val direction: Direction = Direction.COMBINED,
        val side: Int = 0
    )

    private val face = setOf("skin", "skin-details", "lips", "eye-white", "pupil")
    private val headAndHair = face + setOf("hair", "hair-strands")
    private val body = setOf("skin", "clothing", "garment-details")

    val definitions: List<Definition> = listOf(
        // Age-related, spatially localized facial folds and soft-tissue changes.
        Definition("age_forehead_folds", "Forehead age folds", Vec3(0f, 0.968f, 0.17f), Vec3(0.19f, 0.018f, 0.08f), Vec3(0f, -0.010f, 0f), face, "Age", Direction.VERTICAL),
        Definition("age_crows_feet_left", "Left crow's feet", Vec3(0.22f, 0.925f, 0.17f), Vec3(0.07f, 0.025f, 0.06f), Vec3(0.010f, -0.006f, 0f), face, "Age", Direction.OUTWARD, -1),
        Definition("age_crows_feet_right", "Right crow's feet", Vec3(0.22f, 0.925f, 0.17f), Vec3(0.07f, 0.025f, 0.06f), Vec3(0.010f, -0.006f, 0f), face, "Age", Direction.OUTWARD, 1),
        Definition("age_nasolabial_left", "Left nasolabial fold", Vec3(0.13f, 0.875f, 0.14f), Vec3(0.055f, 0.065f, 0.055f), Vec3(0.006f, -0.010f, 0f), face, "Age", Direction.VERTICAL, -1),
        Definition("age_nasolabial_right", "Right nasolabial fold", Vec3(0.13f, 0.875f, 0.14f), Vec3(0.055f, 0.065f, 0.055f), Vec3(0.006f, -0.010f, 0f), face, "Age", Direction.VERTICAL, 1),
        Definition("age_jowl_softening", "Jawline softening", Vec3(0.16f, 0.835f, 0.18f), Vec3(0.11f, 0.045f, 0.08f), Vec3(0.012f, -0.008f, 0f), face, "Age", Direction.OUTWARD),
        Definition("jaw_width", "Jaw width", Vec3(0f, 0.82f, 0.20f), Vec3(0.16f, 0.055f, 0.12f), Vec3(0.035f, 0f, 0f), face, "Face", Direction.OUTWARD),
        Definition("cheek_fullness", "Cheek fullness", Vec3(0.17f, 0.895f, 0.18f), Vec3(0.10f, 0.045f, 0.10f), Vec3(0.018f, 0f, 0.025f), face, "Face", Direction.OUTWARD),
        Definition("cheekbone_prominence", "Cheekbone prominence", Vec3(0.18f, 0.905f, 0.18f), Vec3(0.09f, 0.035f, 0.09f), Vec3(0.025f, 0.006f, 0.018f), face, "Face", Direction.OUTWARD),
        Definition("chin_projection", "Chin projection", Vec3(0f, 0.815f, 0.13f), Vec3(0.08f, 0.035f, 0.09f), Vec3(0f, 0f, 0.035f), face, "Face", Direction.DEPTH),
        Definition("chin_width", "Chin width", Vec3(0f, 0.815f, 0.16f), Vec3(0.08f, 0.035f, 0.10f), Vec3(0.025f, 0f, 0f), face, "Face", Direction.OUTWARD),
        Definition("nose_width", "Nose width", Vec3(0f, 0.89f, 0.12f), Vec3(0.065f, 0.045f, 0.10f), Vec3(0.025f, 0f, 0f), face, "Face", Direction.OUTWARD),
        Definition("nose_length", "Nose length", Vec3(0f, 0.89f, 0.12f), Vec3(0.045f, 0.075f, 0.09f), Vec3(0f, 0f, 0.025f), face, "Face", Direction.DEPTH),
        Definition("nose_bridge", "Nose bridge", Vec3(0f, 0.915f, 0.14f), Vec3(0.04f, 0.065f, 0.07f), Vec3(0f, 0f, 0.018f), face, "Face", Direction.DEPTH),
        Definition("lip_fullness", "Lip fullness", Vec3(0f, 0.882f, 0.13f), Vec3(0.09f, 0.025f, 0.07f), Vec3(0f, 0f, 0.018f), face, "Face", Direction.DEPTH),
        Definition("eye_spacing", "Eye spacing", Vec3(0.13f, 0.925f, 0.17f), Vec3(0.09f, 0.035f, 0.08f), Vec3(0.018f, 0f, 0f), face, "Face", Direction.OUTWARD),
        Definition("eye_size", "Eye size", Vec3(0.13f, 0.925f, 0.17f), Vec3(0.075f, 0.035f, 0.07f), Vec3(0.018f, 0.012f, 0.012f), face, "Face", Direction.OUTWARD),
        Definition("brow_prominence", "Brow prominence", Vec3(0.14f, 0.947f, 0.18f), Vec3(0.10f, 0.025f, 0.07f), Vec3(0f, 0.006f, 0.018f), face, "Face", Direction.DEPTH),
        Definition("forehead_height", "Forehead height", Vec3(0f, 0.975f, 0.35f), Vec3(0.18f, 0.05f, 0.16f), Vec3(0f, 0.025f, 0f), face, "Face", Direction.VERTICAL),
        Definition("head_width", "Head width", Vec3(0f, 0.92f, 0.5f), Vec3(0.20f, 0.18f, 0.20f), Vec3(0.035f, 0f, 0f), headAndHair, "Face", Direction.OUTWARD),
        Definition("eye_width", "Eye width", Vec3(0.13f, 0.925f, 0.17f), Vec3(0.065f, 0.03f, 0.065f), Vec3(0.014f, 0f, 0f), face, "Face", Direction.OUTWARD),
        Definition("eye_height", "Eye height", Vec3(0.13f, 0.925f, 0.17f), Vec3(0.065f, 0.03f, 0.065f), Vec3(0f, 0.012f, 0f), face, "Face", Direction.VERTICAL),
        Definition("eye_depth", "Eye depth", Vec3(0.13f, 0.925f, 0.17f), Vec3(0.07f, 0.03f, 0.06f), Vec3(0f, 0f, 0.012f), face, "Face", Direction.DEPTH),
        Definition("eye_tilt", "Eye tilt", Vec3(0.13f, 0.925f, 0.17f), Vec3(0.07f, 0.03f, 0.06f), Vec3(0f, 0.012f, 0f), face, "Face", Direction.TILT),
        Definition("eye_blink", "Eye blink", Vec3(0.13f, 0.925f, 0.17f), Vec3(0.075f, 0.03f, 0.07f), Vec3(0f, -0.012f, 0f), face, "Face", Direction.VERTICAL),
        Definition("left_eye_width", "Left eye width", Vec3(0.13f, 0.925f, 0.17f), Vec3(0.06f, 0.03f, 0.06f), Vec3(0.014f, 0f, 0f), face, "Face", Direction.OUTWARD, -1),
        Definition("right_eye_width", "Right eye width", Vec3(0.13f, 0.925f, 0.17f), Vec3(0.06f, 0.03f, 0.06f), Vec3(0.014f, 0f, 0f), face, "Face", Direction.OUTWARD, 1),
        Definition("left_eye_height", "Left eye height", Vec3(0.13f, 0.925f, 0.17f), Vec3(0.06f, 0.03f, 0.06f), Vec3(0f, 0.012f, 0f), face, "Face", Direction.VERTICAL, -1),
        Definition("right_eye_height", "Right eye height", Vec3(0.13f, 0.925f, 0.17f), Vec3(0.06f, 0.03f, 0.06f), Vec3(0f, 0.012f, 0f), face, "Face", Direction.VERTICAL, 1),
        Definition("upper_eyelid_fullness", "Upper eyelid fullness", Vec3(0.13f, 0.935f, 0.18f), Vec3(0.075f, 0.018f, 0.055f), Vec3(0f, 0f, 0.012f), face, "Face", Direction.DEPTH),
        Definition("lower_eyelid_fullness", "Lower eyelid fullness", Vec3(0.13f, 0.912f, 0.18f), Vec3(0.075f, 0.016f, 0.055f), Vec3(0f, 0f, 0.010f), face, "Face", Direction.DEPTH),
        Definition("eyelid_opening", "Eyelid opening", Vec3(0.13f, 0.925f, 0.18f), Vec3(0.07f, 0.03f, 0.06f), Vec3(0f, 0.009f, 0f), face, "Face", Direction.VERTICAL),
        Definition("brow_height", "Brow height", Vec3(0.14f, 0.948f, 0.18f), Vec3(0.10f, 0.018f, 0.055f), Vec3(0f, 0.012f, 0f), face, "Face", Direction.TRANSLATE),
        Definition("brow_angle", "Brow angle", Vec3(0.14f, 0.948f, 0.18f), Vec3(0.10f, 0.018f, 0.055f), Vec3(0f, 0.012f, 0f), face, "Face", Direction.TILT),
        Definition("brow_thickness", "Brow thickness", Vec3(0.14f, 0.948f, 0.18f), Vec3(0.10f, 0.018f, 0.055f), Vec3(0f, 0.008f, 0f), face, "Face", Direction.VERTICAL),
        Definition("left_brow_height", "Left brow height", Vec3(0.14f, 0.948f, 0.18f), Vec3(0.055f, 0.018f, 0.055f), Vec3(0f, 0.012f, 0f), face, "Face", Direction.TRANSLATE, -1),
        Definition("right_brow_height", "Right brow height", Vec3(0.14f, 0.948f, 0.18f), Vec3(0.055f, 0.018f, 0.055f), Vec3(0f, 0.012f, 0f), face, "Face", Direction.TRANSLATE, 1),
        Definition("nose_bridge_width", "Nose bridge width", Vec3(0f, 0.915f, 0.14f), Vec3(0.035f, 0.06f, 0.055f), Vec3(0.012f, 0f, 0f), face, "Face", Direction.OUTWARD),
        Definition("nose_bridge_projection", "Nose bridge projection", Vec3(0f, 0.915f, 0.14f), Vec3(0.035f, 0.06f, 0.055f), Vec3(0f, 0f, 0.012f), face, "Face", Direction.DEPTH),
        Definition("nose_tip_projection", "Nose tip projection", Vec3(0f, 0.885f, 0.10f), Vec3(0.045f, 0.025f, 0.055f), Vec3(0f, 0f, 0.018f), face, "Face", Direction.DEPTH),
        Definition("nose_tip_rotation", "Nose tip rotation", Vec3(0f, 0.885f, 0.10f), Vec3(0.045f, 0.025f, 0.055f), Vec3(0f, 0.012f, 0f), face, "Face", Direction.PITCH),
        Definition("nostril_width", "Nostril width", Vec3(0.045f, 0.885f, 0.13f), Vec3(0.04f, 0.018f, 0.05f), Vec3(0.010f, 0f, 0f), face, "Face", Direction.OUTWARD),
        Definition("nostril_flare", "Nostril flare", Vec3(0.045f, 0.885f, 0.13f), Vec3(0.04f, 0.018f, 0.05f), Vec3(0.012f, 0f, 0f), face, "Face", Direction.OUTWARD),
        Definition("mouth_width", "Mouth width", Vec3(0f, 0.882f, 0.13f), Vec3(0.09f, 0.02f, 0.06f), Vec3(0.018f, 0f, 0f), face, "Face", Direction.OUTWARD),
        Definition("upper_lip_fullness", "Upper lip fullness", Vec3(0f, 0.888f, 0.13f), Vec3(0.075f, 0.012f, 0.05f), Vec3(0f, 0f, 0.012f), face, "Face", Direction.DEPTH),
        Definition("lower_lip_fullness", "Lower lip fullness", Vec3(0f, 0.876f, 0.13f), Vec3(0.075f, 0.012f, 0.05f), Vec3(0f, 0f, 0.012f), face, "Face", Direction.DEPTH),
        Definition("mouth_corner_angle", "Mouth corner angle", Vec3(0.04f, 0.882f, 0.13f), Vec3(0.025f, 0.018f, 0.05f), Vec3(0f, 0.012f, 0f), face, "Face", Direction.CORNER_LIFT),
        Definition("mouth_corner_drop", "Mouth corner drop", Vec3(0.04f, 0.882f, 0.13f), Vec3(0.025f, 0.018f, 0.05f), Vec3(0f, -0.012f, 0f), face, "Face", Direction.TRANSLATE),
        Definition("philtrum_length", "Philtrum length", Vec3(0f, 0.895f, 0.13f), Vec3(0.035f, 0.025f, 0.05f), Vec3(0f, 0.010f, 0f), face, "Face", Direction.VERTICAL),
        Definition("jaw_angle", "Jaw angle", Vec3(0.16f, 0.835f, 0.18f), Vec3(0.06f, 0.035f, 0.07f), Vec3(0.018f, 0f, 0f), face, "Face", Direction.OUTWARD),
        Definition("chin_height", "Chin height", Vec3(0f, 0.815f, 0.15f), Vec3(0.07f, 0.025f, 0.07f), Vec3(0f, 0.012f, 0f), face, "Face", Direction.VERTICAL),
        Definition("temple_width", "Temple width", Vec3(0.20f, 0.94f, 0.40f), Vec3(0.055f, 0.04f, 0.12f), Vec3(0.018f, 0f, 0f), face, "Face", Direction.OUTWARD),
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

    /** A true per-vertex blend shape: one position delta for every vertex of each affected primitive. */
    data class VertexMorphTarget(
        val id: String,
        val primitiveDeltas: Map<String, List<Vec3>>
    )

    /**
     * Builds reusable per-vertex deltas against this exact base model. A target set must be
     * rebuilt if the base mesh topology or vertex order changes.
     */
    fun buildTargets(model: GltfModel): List<VertexMorphTarget> {
        val allPositions = model.primitives.flatMap { primitive -> primitive.vertices.map { it.position } }
        if (allPositions.isEmpty()) return definitions.map { VertexMorphTarget(it.id, emptyMap()) }
        val minX = allPositions.minOf { it.x }; val maxX = allPositions.maxOf { it.x }
        val minY = allPositions.minOf { it.y }; val maxY = allPositions.maxOf { it.y }
        val minZ = allPositions.minOf { it.z }; val maxZ = allPositions.maxOf { it.z }
        val size = Vec3(
            (maxX - minX).coerceAtLeast(0.0001f),
            (maxY - minY).coerceAtLeast(0.0001f),
            (maxZ - minZ).coerceAtLeast(0.0001f)
        )
        val center = Vec3((minX + maxX) * 0.5f, (minY + maxY) * 0.5f, (minZ + maxZ) * 0.5f)
        return definitions.map { target ->
            val deltas = model.primitives.asSequence()
                .filter { it.name in target.affectedMeshes }
                .associate { primitive ->
                    primitive.name to primitive.vertices.map { vertex ->
                        val p = vertex.position
                        val normalized = Vec3(
                            (p.x - center.x) / size.x + 0.5f,
                            (p.y - minY) / size.y,
                            (p.z - center.z) / size.z + 0.5f
                        )
                        val dx = (kotlin.math.abs(normalized.x - 0.5f) - target.center.x) / target.radius.x
                        val dy = (normalized.y - target.center.y) / target.radius.y
                        val dz = (normalized.z - target.center.z) / target.radius.z
                        val sideMatches = target.side == 0 || (target.side < 0 && p.x < 0f) || (target.side > 0 && p.x > 0f)
                        val falloff = if (sideMatches) exp(-0.5f * (dx * dx + dy * dy + dz * dz)) else 0f
                        val localY = p.y - (minY + target.center.y * size.y)
                        val localZ = p.z - (minZ + target.center.z * size.z)
                        val sx = kotlin.math.sign(p.x)
                        val sy = kotlin.math.sign(localY)
                        val sz = kotlin.math.sign(p.z)
                        val pitch = kotlin.math.sign(localZ)
                        val delta = when (target.direction) {
                            Direction.COMBINED -> Vec3(target.displacement.x * size.x * sx, target.displacement.y * size.y, target.displacement.z * size.z * sz)
                            Direction.OUTWARD -> Vec3(target.displacement.x * size.x * sx, target.displacement.y * size.y * sy, target.displacement.z * size.z * sz)
                            Direction.DEPTH -> Vec3(0f, 0f, target.displacement.z * size.z * sz)
                            Direction.VERTICAL -> Vec3(0f, target.displacement.y * size.y * sy, 0f)
                            Direction.TILT -> Vec3(0f, target.displacement.y * size.y * sx, 0f)
                            Direction.PITCH -> Vec3(0f, target.displacement.y * size.y * pitch, 0f)
                            Direction.CORNER_LIFT -> Vec3(0f, target.displacement.y * size.y * sx, target.displacement.z * size.z * sz)
                            Direction.TRANSLATE -> Vec3(target.displacement.x * size.x, target.displacement.y * size.y, target.displacement.z * size.z)
                        }
                        delta * falloff
                    }
                }
            VertexMorphTarget(target.id, deltas)
        }
    }

    /** Applies weighted per-vertex deltas and recalculates normals on the deformed triangles. */
    fun apply(model: GltfModel, weights: Map<String, Float>): GltfModel {
        validate(weights)
        if (weights.values.all { it == 0f }) return model
        val targets = buildTargets(model).associateBy { it.id }
        val updated = model.primitives.map { primitive ->
            val active = weights.entries.filter { it.value > 0f && targets[it.key]?.primitiveDeltas?.containsKey(primitive.name) == true }
            if (active.isEmpty() || primitive.vertices.isEmpty()) primitive
            else {
                val moved = primitive.vertices.mapIndexed { index, vertex ->
                    var delta = Vec3()
                    active.forEach { (id, amount) ->
                        val deltas = targets.getValue(id).primitiveDeltas.getValue(primitive.name)
                        if (deltas.size == primitive.vertices.size) delta += deltas[index] * amount
                    }
                    vertex.position + delta
                }
                val normalSums = MutableList(moved.size) { Vec3() }
                val indices = primitive.indices
                for (i in indices.indices step 3) {
                    if (i + 2 >= indices.size) break
                    val a = indices[i]; val b = indices[i + 1]; val c = indices[i + 2]
                    if (a !in moved.indices || b !in moved.indices || c !in moved.indices) continue
                    val ab = moved[b] - moved[a]
                    val ac = moved[c] - moved[a]
                    val n = Vec3(
                        ab.y * ac.z - ab.z * ac.y,
                        ab.z * ac.x - ab.x * ac.z,
                        ab.x * ac.y - ab.y * ac.x
                    )
                    normalSums[a] = normalSums[a] + n
                    normalSums[b] = normalSums[b] + n
                    normalSums[c] = normalSums[c] + n
                }
                val vertices = primitive.vertices.mapIndexed { index, vertex ->
                    val n = normalSums[index]
                    val length = sqrt(n.x * n.x + n.y * n.y + n.z * n.z)
                    val normal = if (length > 1e-8f && length.isFinite()) {
                        Vec3(n.x / length, n.y / length, n.z / length)
                    } else vertex.normal
                    vertex.copy(position = moved[index], normal = normal)
                }
                primitive.copy(vertices = vertices)
            }
        }
        return model.copy(primitives = updated)
    }
}
