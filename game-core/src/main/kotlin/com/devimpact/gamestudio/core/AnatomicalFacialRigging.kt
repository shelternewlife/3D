package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.*

/**
 * Core anatomical facial skeleton and CPU reference skinning.
 *
 * This is a real joint hierarchy with bind matrices and per-vertex influences.
 * It deliberately does not claim volumetric tissue simulation or renderer/GPU integration.
 */
@Serializable
data class FacialJointDefinition(
    val id: String,
    val name: String,
    val parentIndex: Int,
    val bindPosition: Float3,
    val influenceRadius: Float,
    val enabled: Boolean = true
) {
    init {
        require(id.isNotBlank() && name.isNotBlank())
        require(parentIndex >= -1)
        require(listOf(bindPosition.x, bindPosition.y, bindPosition.z).all(Float::isFinite))
        require(influenceRadius.isFinite() && influenceRadius > 0f)
    }
}

@Serializable
data class FacialJointPose(
    val translation: Float3 = Float3(),
    /** Quaternion in glTF order x,y,z,w. */
    val rotation: List<Float> = listOf(0f, 0f, 0f, 1f),
    val scale: Float3 = Float3(1f, 1f, 1f)
) {
    init {
        require(rotation.size == 4 && rotation.all(Float::isFinite))
        require(listOf(translation.x, translation.y, translation.z, scale.x, scale.y, scale.z).all(Float::isFinite))
        require(scale.x > 0f && scale.y > 0f && scale.z > 0f)
        require(rotation.sumOf { (it * it).toDouble() } > 1e-12)
    }
}

@Serializable
data class FacialJointInfluence(val jointIndex: Int, val weight: Float) {
    init { require(jointIndex >= 0 && weight.isFinite() && weight >= 0f) }
}

@Serializable
data class FacialSkinWeights(
    val vertexCount: Int,
    val influences: List<List<FacialJointInfluence>>,
    val maximumInfluences: Int = 4
) {
    init {
        require(vertexCount >= 4 && influences.size == vertexCount)
        require(maximumInfluences in 1..8)
        require(influences.all { row ->
            row.size <= maximumInfluences &&
                row.map { it.jointIndex }.distinct().size == row.size &&
                row.all { it.weight.isFinite() && it.weight >= 0f } &&
                (row.isEmpty() || abs(row.sumOf { it.weight.toDouble() } - 1.0) < 1e-4)
        })
    }
}

@Serializable
enum class FacialJointConstraintKind {
    /** Independent local translation and Euler rotation envelopes. */
    LIMITED_6DOF,
    /** Rotation is restricted to twist around primaryAxis. */
    HINGE,
    /** Rotation is restricted to a cone around the neutral orientation. */
    BALL_AND_SOCKET
}

@Serializable
data class FacialJointConstraint(
    val minTranslation: Float3 = Float3(-0.05f, -0.05f, -0.05f),
    val maxTranslation: Float3 = Float3(0.05f, 0.05f, 0.05f),
    val minRotationRadians: Float3 = Float3(-0.35f, -0.35f, -0.35f),
    val maxRotationRadians: Float3 = Float3(0.35f, 0.35f, 0.35f),
    val stiffness: Float = 1f,
    val enabled: Boolean = true,
    val kind: FacialJointConstraintKind = FacialJointConstraintKind.LIMITED_6DOF,
    val primaryAxis: Float3 = Float3(1f, 0f, 0f),
    val coneAngleRadians: Float = PI.toFloat()
) {
    init {
        val values = listOf(minTranslation.x, minTranslation.y, minTranslation.z, maxTranslation.x, maxTranslation.y, maxTranslation.z,
            minRotationRadians.x, minRotationRadians.y, minRotationRadians.z, maxRotationRadians.x, maxRotationRadians.y, maxRotationRadians.z,
            stiffness, primaryAxis.x, primaryAxis.y, primaryAxis.z, coneAngleRadians)
        require(values.all(Float::isFinite) && stiffness in 0f..1f)
        require(minTranslation.x <= maxTranslation.x && minTranslation.y <= maxTranslation.y && minTranslation.z <= maxTranslation.z)
        require(minRotationRadians.x <= maxRotationRadians.x && minRotationRadians.y <= maxRotationRadians.y && minRotationRadians.z <= maxRotationRadians.z)
        require(primaryAxis.x * primaryAxis.x + primaryAxis.y * primaryAxis.y + primaryAxis.z * primaryAxis.z > 1e-12f)
        require(coneAngleRadians in 0f..PI.toFloat())
    }
}

private fun validateFacialJointHierarchy(joints: List<FacialJointDefinition>) {
    require(joints.isNotEmpty()) { "A facial skeleton must contain at least one joint." }
    require(joints.map { it.id }.distinct().size == joints.size) { "Facial joint identifiers must be unique." }
    require(joints.indices.all { index ->
        val parent = joints[index].parentIndex
        parent == -1 || parent in joints.indices && parent != index
    }) { "Facial joint parent indices must reference another joint or -1." }
    val state = IntArray(joints.size)
    fun visit(index: Int) {
        require(state[index] != 1) { "Facial skeleton hierarchy contains a cycle." }
        if (state[index] == 2) return
        state[index] = 1
        val parent = joints[index].parentIndex
        if (parent >= 0) visit(parent)
        state[index] = 2
    }
    joints.indices.forEach(::visit)
}

@Serializable
data class AnatomicalFacialRig(
    val joints: List<FacialJointDefinition>,
    /** Column-major inverse bind matrices, one 4x4 matrix per joint. */
    val inverseBindMatrices: List<List<Float>>,
    val weights: FacialSkinWeights,
    val constraints: Map<String, FacialJointConstraint> = emptyMap(),
    val schemaVersion: Int = 1
) {
    init {
        require(schemaVersion == 1)
        require(inverseBindMatrices.size == joints.size)
        require(inverseBindMatrices.all { it.size == 16 && it.all(Float::isFinite) })
        validateFacialJointHierarchy(joints)
        require(weights.influences.flatten().all { it.jointIndex in joints.indices })
        require(constraints.keys.all { key -> joints.any { it.id == key } })
    }
}

@Serializable
data class FacialActionUnitWeight(val id: String, val intensity: Float) {
    init {
        require(id.matches(Regex("AU[0-9]{1,2}")) && intensity.isFinite() && intensity in 0f..1f)
    }
}

object AnatomicalFacialRigging {
    private data class JointSeed(val id: String, val name: String, val parent: String, val x: Float, val y: Float, val z: Float, val radius: Float)

    /**
     * Creates a facial joint hierarchy from the selected head mesh bounds and binds it
     * to that exact vertex order. Landmark placement is a deterministic anatomical
     * template; production characters can subsequently edit joint positions/weights.
     */
    fun generate(mesh: EditableMesh, maximumInfluences: Int = 4): AnatomicalFacialRig {
        require(mesh.vertices.size >= 4)
        require(maximumInfluences in 1..8)
        val minX = mesh.vertices.minOf { it.x }; val maxX = mesh.vertices.maxOf { it.x }
        val minY = mesh.vertices.minOf { it.y }; val maxY = mesh.vertices.maxOf { it.y }
        val minZ = mesh.vertices.minOf { it.z }; val maxZ = mesh.vertices.maxOf { it.z }
        val width = (maxX - minX).coerceAtLeast(1e-5f)
        val height = (maxY - minY).coerceAtLeast(1e-5f)
        val depth = (maxZ - minZ).coerceAtLeast(1e-5f)
        val cx = (minX + maxX) * 0.5f
        val cz = (minZ + maxZ) * 0.5f
        val front = minZ + depth * 0.18f
        fun p(nx: Float, ny: Float, nz: Float = 0f) = Float3(cx + nx * width, minY + ny * height, front + nz * depth)
        val seeds = listOf(
            JointSeed("head","Head","",-0f,0.94f,0f,0.30f),
            JointSeed("jaw","Jaw","head",0f,0.79f,0.02f,0.20f),
            JointSeed("chin","Chin","jaw",0f,0.72f,0.10f,0.11f),
            JointSeed("left_eye","Left Eye","head",-0.16f,0.88f,0.12f,0.09f),
            JointSeed("right_eye","Right Eye","head",0.16f,0.88f,0.12f,0.09f),
            JointSeed("left_upper_lid","Left Upper Eyelid","left_eye",-0.16f,0.905f,0.13f,0.065f),
            JointSeed("left_lower_lid","Left Lower Eyelid","left_eye",-0.16f,0.865f,0.13f,0.065f),
            JointSeed("right_upper_lid","Right Upper Eyelid","right_eye",0.16f,0.905f,0.13f,0.065f),
            JointSeed("right_lower_lid","Right Lower Eyelid","right_eye",0.16f,0.865f,0.13f,0.065f),
            JointSeed("left_brow_inner","Left Inner Brow","head",-0.09f,0.93f,0.10f,0.075f),
            JointSeed("left_brow_outer","Left Outer Brow","left_brow_inner",-0.23f,0.93f,0.08f,0.075f),
            JointSeed("right_brow_inner","Right Inner Brow","head",0.09f,0.93f,0.10f,0.075f),
            JointSeed("right_brow_outer","Right Outer Brow","right_brow_inner",0.23f,0.93f,0.08f,0.075f),
            JointSeed("nose_root","Nose Root","head",0f,0.87f,0.15f,0.075f),
            JointSeed("nose_tip","Nose Tip","nose_root",0f,0.82f,0.19f,0.065f),
            JointSeed("left_nostril","Left Nostril","nose_tip",-0.045f,0.805f,0.16f,0.05f),
            JointSeed("right_nostril","Right Nostril","nose_tip",0.045f,0.805f,0.16f,0.05f),
            JointSeed("upper_lip_center","Upper Lip Center","head",0f,0.765f,0.15f,0.065f),
            JointSeed("lower_lip_center","Lower Lip Center","head",0f,0.735f,0.15f,0.065f),
            JointSeed("left_mouth_corner","Left Mouth Corner","upper_lip_center",-0.105f,0.75f,0.13f,0.07f),
            JointSeed("right_mouth_corner","Right Mouth Corner","upper_lip_center",0.105f,0.75f,0.13f,0.07f),
            JointSeed("left_cheek","Left Cheek","head",-0.19f,0.79f,0.06f,0.12f),
            JointSeed("right_cheek","Right Cheek","head",0.19f,0.79f,0.06f,0.12f),
            JointSeed("forehead","Forehead","head",0f,0.975f,0f,0.12f)
        )
        val indices = seeds.mapIndexed { index, seed ->
            val parent = if (seed.parent.isBlank()) -1 else seeds.indexOfFirst { it.id == seed.parent }
            require(seed.parent.isBlank() || parent >= 0)
            FacialJointDefinition(seed.id, seed.name, parent, p(seed.x, seed.y, seed.z), seed.radius * height)
        }
        val bindWorld = evaluateWorldMatrices(indices, List(indices.size) { FacialJointPose() })
        val inverseBind = bindWorld.map { GltfSkinning.inverse(it).toList() }
        val weights = generateWeights(mesh, indices, maximumInfluences)
        val constraints = indices.associate { joint ->
            joint.id to when {
                joint.id == "jaw" -> FacialJointConstraint(
                    minTranslation = Float3(-width * 0.025f, -height * 0.04f, -depth * 0.025f),
                    maxTranslation = Float3(width * 0.025f, height * 0.015f, depth * 0.035f),
                    minRotationRadians = Float3(-0.15f, -0.20f, -0.18f),
                    maxRotationRadians = Float3(0.62f, 0.20f, 0.18f), stiffness = 0.9f,
                    kind = FacialJointConstraintKind.HINGE, primaryAxis = Float3(1f, 0f, 0f))
                joint.id.endsWith("_eye") -> FacialJointConstraint(
                    minTranslation = Float3(-width * 0.01f, -height * 0.01f, -depth * 0.01f),
                    maxTranslation = Float3(width * 0.01f, height * 0.01f, depth * 0.01f),
                    kind = FacialJointConstraintKind.BALL_AND_SOCKET,
                    coneAngleRadians = 0.85f)
                joint.id.contains("lid") -> FacialJointConstraint(
                    minTranslation = Float3(-width * 0.015f, -height * 0.025f, -depth * 0.01f),
                    maxTranslation = Float3(width * 0.015f, height * 0.025f, depth * 0.01f),
                    minRotationRadians = Float3(-0.18f, -0.18f, -0.18f),
                    maxRotationRadians = Float3(0.18f, 0.18f, 0.18f), stiffness = 0.95f)
                joint.id.contains("brow") -> FacialJointConstraint(
                    minTranslation = Float3(-width * 0.02f, -height * 0.025f, -depth * 0.015f),
                    maxTranslation = Float3(width * 0.02f, height * 0.035f, depth * 0.015f),
                    minRotationRadians = Float3(-0.20f, -0.20f, -0.25f),
                    maxRotationRadians = Float3(0.20f, 0.20f, 0.25f), stiffness = 0.8f)
                else -> FacialJointConstraint(
                    minTranslation = Float3(-width * 0.035f, -height * 0.035f, -depth * 0.035f),
                    maxTranslation = Float3(width * 0.035f, height * 0.035f, depth * 0.035f),
                    minRotationRadians = Float3(-0.30f, -0.30f, -0.30f),
                    maxRotationRadians = Float3(0.30f, 0.30f, 0.30f), stiffness = 0.75f)
            }
        }
        return AnatomicalFacialRig(indices, inverseBind, weights, constraints)
    }

    /** Computes deterministic, normalized anatomical influence weights using joint volumes. */
    fun generateWeights(mesh: EditableMesh, joints: List<FacialJointDefinition>, maximumInfluences: Int = 4): FacialSkinWeights {
        require(joints.isNotEmpty() && maximumInfluences in 1..8)
        val rows = mesh.vertices.map { vertex ->
            val candidates = joints.mapIndexedNotNull { index, joint ->
                if (!joint.enabled) return@mapIndexedNotNull null
                val dx = vertex.x - joint.bindPosition.x
                val dy = vertex.y - joint.bindPosition.y
                val dz = vertex.z - joint.bindPosition.z
                val distance = sqrt(dx*dx + dy*dy + dz*dz)
                if (distance >= joint.influenceRadius * 2.5f) null else {
                    val t = (distance / joint.influenceRadius).coerceAtLeast(0f)
                    val falloff = exp(-0.5f * t * t)
                    index to falloff
                }
            }.sortedByDescending { it.second }.take(maximumInfluences)
            if (candidates.isEmpty()) {
                val root = joints.indexOfFirst { it.id == "head" }.takeIf { it >= 0 } ?: 0
                listOf(FacialJointInfluence(root, 1f))
            }
            else {
                val total = candidates.sumOf { it.second.toDouble() }.toFloat().coerceAtLeast(1e-12f)
                candidates.map { FacialJointInfluence(it.first, it.second / total) }
            }
        }
        return FacialSkinWeights(mesh.vertices.size, rows, maximumInfluences)
    }

    /** Evaluates local joint poses into column-major world matrices in hierarchy order. */
    fun evaluateWorldMatrices(joints: List<FacialJointDefinition>, poses: List<FacialJointPose>): List<FloatArray> {
        require(joints.isNotEmpty() && poses.size == joints.size)
        validateFacialJointHierarchy(joints)
        val world = MutableList(joints.size) { GltfSkinning.identity() }
        val done = BooleanArray(joints.size)
        fun visit(index: Int) {
            if (done[index]) return
            val joint = joints[index]
            val parent = joint.parentIndex
            val parentPosition = if (parent >= 0) joints[parent].bindPosition else Float3()
            val local = compose(
                Float3(
                    joint.bindPosition.x - parentPosition.x + poses[index].translation.x,
                    joint.bindPosition.y - parentPosition.y + poses[index].translation.y,
                    joint.bindPosition.z - parentPosition.z + poses[index].translation.z
                ),
                poses[index].rotation,
                poses[index].scale
            )
            if (parent >= 0) {
                visit(parent)
                world[index] = GltfSkinning.multiply(world[parent], local)
            } else world[index] = local
            done[index] = true
        }
        joints.indices.forEach(::visit)
        return world
    }

    /** Drives skeletal joints from weighted FACS Action Units; multiple units accumulate before constraints. */
    fun applyActionUnits(
        rig: AnatomicalFacialRig,
        basePoses: List<FacialJointPose>,
        actionUnits: List<FacialActionUnitWeight>
    ): List<FacialJointPose> {
        require(basePoses.size == rig.joints.size)
        val supported = setOf("AU1", "AU2", "AU4", "AU5", "AU6", "AU7", "AU9", "AU10", "AU12", "AU15", "AU17", "AU20", "AU23", "AU25", "AU26", "AU27")
        require(actionUnits.all { it.id in supported }) { "One or more FACS Action Units are not supported by this skeletal driver." }
        val poses = basePoses.toMutableList()
        fun move(id: String, x: Float = 0f, y: Float = 0f, z: Float = 0f, amount: Float) {
            val index = rig.joints.indexOfFirst { it.id == id }
            if (index < 0) return
            val current = poses[index]
            val t = current.translation
            poses[index] = current.copy(translation = Float3(t.x + x * amount, t.y + y * amount, t.z + z * amount))
        }
        fun jaw(amount: Float) {
            val index = rig.joints.indexOfFirst { it.id == "jaw" }
            if (index < 0) return
            val current = poses[index]
            val e = quaternionToEuler(normalizeQuaternion(current.rotation))
            poses[index] = current.copy(rotation = eulerToQuaternion(Float3(e.x + 0.45f * amount, e.y, e.z)).toList())
        }
        actionUnits.forEach { au ->
            val a = au.intensity
            when (au.id) {
                "AU1" -> { move("left_brow_inner", y = 0.025f, amount = a); move("right_brow_inner", y = 0.025f, amount = a) }
                "AU2" -> { move("left_brow_outer", y = 0.025f, amount = a); move("right_brow_outer", y = 0.025f, amount = a) }
                "AU4" -> { move("left_brow_inner", y = -0.02f, amount = a); move("right_brow_inner", y = -0.02f, amount = a) }
                "AU5" -> { move("left_upper_lid", y = 0.02f, amount = a); move("right_upper_lid", y = 0.02f, amount = a) }
                "AU6" -> { move("left_cheek", y = 0.025f, amount = a); move("right_cheek", y = 0.025f, amount = a) }
                "AU7" -> { move("left_upper_lid", y = -0.012f, amount = a); move("right_upper_lid", y = -0.012f, amount = a) }
                "AU9" -> move("nose_tip", y = 0.012f, amount = a)
                "AU10" -> move("upper_lip_center", y = 0.02f, amount = a)
                "AU12" -> { move("left_mouth_corner", x = -0.018f, y = 0.012f, amount = a); move("right_mouth_corner", x = 0.018f, y = 0.012f, amount = a) }
                "AU15" -> { move("left_mouth_corner", y = -0.02f, amount = a); move("right_mouth_corner", y = -0.02f, amount = a) }
                "AU17" -> move("chin", y = 0.015f, amount = a)
                "AU20" -> { move("left_mouth_corner", x = -0.025f, amount = a); move("right_mouth_corner", x = 0.025f, amount = a) }
                "AU23" -> { move("upper_lip_center", z = 0.008f, amount = a); move("lower_lip_center", z = 0.008f, amount = a) }
                "AU25" -> move("lower_lip_center", y = -0.012f, amount = a)
                "AU26", "AU27" -> jaw(a * if (au.id == "AU27") 1.5f else 1f)
            }
        }
        return constrainPoses(rig, poses)
    }

    /** Applies anatomical translation and Euler rotation envelopes before hierarchy evaluation. */
    fun constrainPoses(rig: AnatomicalFacialRig, poses: List<FacialJointPose>): List<FacialJointPose> {
        require(poses.size == rig.joints.size)
        return poses.mapIndexed { index, pose ->
            val constraint = rig.constraints[rig.joints[index].id]?.takeIf { it.enabled } ?: return@mapIndexed pose
            val t = pose.translation
            val translation = Float3(t.x.coerceIn(constraint.minTranslation.x, constraint.maxTranslation.x),
                t.y.coerceIn(constraint.minTranslation.y, constraint.maxTranslation.y),
                t.z.coerceIn(constraint.minTranslation.z, constraint.maxTranslation.z))
            val q = normalizeQuaternion(pose.rotation)
            val limited = when (constraint.kind) {
                FacialJointConstraintKind.HINGE -> constrainHinge(q, constraint)
                FacialJointConstraintKind.BALL_AND_SOCKET -> constrainBallAndSocket(q, constraint.coneAngleRadians)
                FacialJointConstraintKind.LIMITED_6DOF -> {
                    val angles = quaternionToEuler(q)
                    val resisted = Float3(angles.x * constraint.stiffness, angles.y * constraint.stiffness, angles.z * constraint.stiffness)
                    eulerToQuaternion(Float3(
                        resisted.x.coerceIn(constraint.minRotationRadians.x, constraint.maxRotationRadians.x),
                        resisted.y.coerceIn(constraint.minRotationRadians.y, constraint.maxRotationRadians.y),
                        resisted.z.coerceIn(constraint.minRotationRadians.z, constraint.maxRotationRadians.z)))
                }
            }
            pose.copy(translation = translation, rotation = limited.toList())
        }
    }

    private fun constrainHinge(qValues: FloatArray, constraint: FacialJointConstraint): FloatArray {
        val axisLength = sqrt(
            constraint.primaryAxis.x * constraint.primaryAxis.x +
                constraint.primaryAxis.y * constraint.primaryAxis.y +
                constraint.primaryAxis.z * constraint.primaryAxis.z
        )
        val ax = constraint.primaryAxis.x / axisLength
        val ay = constraint.primaryAxis.y / axisLength
        val az = constraint.primaryAxis.z / axisLength
        val q = canonicalQuaternion(qValues)
        val projected = q[0] * ax + q[1] * ay + q[2] * az
        var twist = normalizeQuaternion(listOf(ax * projected, ay * projected, az * projected, q[3]))
        twist = canonicalQuaternion(twist)
        var angle = 2f * atan2(twist[0] * ax + twist[1] * ay + twist[2] * az, twist[3])
        angle = atan2(sin(angle), cos(angle))
        val minimum = constraint.minRotationRadians.x * ax +
            constraint.minRotationRadians.y * ay + constraint.minRotationRadians.z * az
        val maximum = constraint.maxRotationRadians.x * ax +
            constraint.maxRotationRadians.y * ay + constraint.maxRotationRadians.z * az
        val low = min(minimum, maximum)
        val high = max(minimum, maximum)
        angle = angle.coerceIn(low, high)
        val half = angle * 0.5f
        return normalizeQuaternion(listOf(ax * sin(half), ay * sin(half), az * sin(half), cos(half)))
    }

    private fun constrainBallAndSocket(qValues: FloatArray, coneAngleRadians: Float): FloatArray {
        val q = canonicalQuaternion(qValues)
        val angle = 2f * acos(q[3].coerceIn(-1f, 1f))
        if (angle <= coneAngleRadians) return q
        val axisLength = sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2])
        if (axisLength <= 1e-8f || coneAngleRadians <= 0f) {
            return floatArrayOf(0f, 0f, 0f, 1f)
        }
        val half = coneAngleRadians * 0.5f
        val scale = sin(half) / axisLength
        return floatArrayOf(q[0] * scale, q[1] * scale, q[2] * scale, cos(half))
    }

    private fun canonicalQuaternion(values: FloatArray): FloatArray {
        val normalized = normalizeQuaternion(values.toList())
        return if (normalized[3] < 0f) FloatArray(4) { -normalized[it] } else normalized
    }

    private fun normalizeQuaternion(values: List<Float>): FloatArray {
        val length = sqrt(values.sumOf { (it * it).toDouble() }).toFloat().coerceAtLeast(1e-8f)
        return FloatArray(4) { values[it] / length }
    }

    private fun quaternionToEuler(q: FloatArray): Float3 {
        val x=q[0]; val y=q[1]; val z=q[2]; val w=q[3]
        val sinr=2f*(w*x+y*z); val cosr=1f-2f*(x*x+y*y)
        val sinp=(2f*(w*y-z*x)).coerceIn(-1f,1f)
        val siny=2f*(w*z+x*y); val cosy=1f-2f*(y*y+z*z)
        return Float3(atan2(sinr,cosr), asin(sinp), atan2(siny,cosy))
    }

    private fun eulerToQuaternion(e: Float3): FloatArray {
        val cx=cos(e.x*0.5f); val sx=sin(e.x*0.5f)
        val cy=cos(e.y*0.5f); val sy=sin(e.y*0.5f)
        val cz=cos(e.z*0.5f); val sz=sin(e.z*0.5f)
        return normalizeQuaternion(listOf(sx*cy*cz-cx*sy*sz, cx*sy*cz+sx*cy*sz,
            cx*cy*sz-sx*sy*cz, cx*cy*cz+sx*sy*sz))
    }

    /** Applies linear blend skinning to the actual EditableMesh positions. */
    fun deform(mesh: EditableMesh, rig: AnatomicalFacialRig, poses: List<FacialJointPose>): EditableMesh {
        require(mesh.vertices.size == rig.weights.vertexCount) { "Facial skin weights no longer match mesh topology." }
        require(poses.size == rig.joints.size)
        val constrainedPoses = constrainPoses(rig, poses)
        val world = evaluateWorldMatrices(rig.joints, constrainedPoses)
        val palette = world.indices.map { i ->
            GltfSkinning.multiply(world[i], rig.inverseBindMatrices[i].toFloatArray())
        }
        val vertices = mesh.vertices.mapIndexed { vertexIndex, vertex ->
            val influences = rig.weights.influences[vertexIndex]
            if (influences.isEmpty()) vertex else {
                val source = floatArrayOf(vertex.x, vertex.y, vertex.z, 1f)
                var x = 0f; var y = 0f; var z = 0f; var total = 0f
                influences.forEach { influence ->
                    val m = palette[influence.jointIndex]
                    val w = influence.weight
                    x += (m[0]*source[0] + m[4]*source[1] + m[8]*source[2] + m[12]) * w
                    y += (m[1]*source[0] + m[5]*source[1] + m[9]*source[2] + m[13]) * w
                    z += (m[2]*source[0] + m[6]*source[1] + m[10]*source[2] + m[14]) * w
                    total += w
                }
                if (total <= 1e-8f) vertex else Float3(x/total, y/total, z/total)
            }
        }
        return mesh.copy(vertices = vertices)
    }

    private fun compose(t: Float3, qValues: List<Float>, s: Float3): FloatArray {
        val qLength = sqrt(qValues.sumOf { (it * it).toDouble() }).toFloat().coerceAtLeast(1e-8f)
        val x=qValues[0]/qLength; val y=qValues[1]/qLength; val z=qValues[2]/qLength; val w=qValues[3]/qLength
        val out=GltfSkinning.identity()
        out[0]=(1f-2f*(y*y+z*z))*s.x; out[1]=(2f*(x*y+z*w))*s.x; out[2]=(2f*(x*z-y*w))*s.x
        out[4]=(2f*(x*y-z*w))*s.y; out[5]=(1f-2f*(x*x+z*z))*s.y; out[6]=(2f*(y*z+x*w))*s.y
        out[8]=(2f*(x*z+y*w))*s.z; out[9]=(2f*(y*z-x*w))*s.z; out[10]=(1f-2f*(x*x+y*y))*s.z
        out[12]=t.x; out[13]=t.y; out[14]=t.z
        return out
    }
}
