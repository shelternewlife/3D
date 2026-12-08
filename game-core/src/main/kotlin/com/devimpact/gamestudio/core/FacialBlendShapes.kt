package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.exp
import kotlin.math.sign

@Serializable
data class FacialBlendShapeComponent(
    val bindVertexCount: Int,
    val targetDeltas: Map<String, List<Float3>>,
    val weights: Map<String, Float> = emptyMap()
) {
    init {
        require(bindVertexCount >= 4)
        require(targetDeltas.isNotEmpty())
        require(targetDeltas.values.all { it.size == bindVertexCount })
        require(weights.all { (id, value) -> id in targetDeltas && value.isFinite() && value in 0f..1f })
    }
}

/**
 * Stores true per-vertex expression deltas relative to the original bind mesh.
 * Multiple expression targets are accumulated before a single mesh update.
 */
object FacialBlendShapes {
    val expressionIds = listOf(
        "smile", "frown", "blink_left", "blink_right",
        "brow_raise", "brow_furrow", "jaw_open", "surprise",
        "viseme_mbp", "viseme_fv", "viseme_aa", "viseme_ee", "viseme_oh", "viseme_oo",
        "smile_left", "smile_right", "cheek_raise_left", "cheek_raise_right",
        "brow_raise_left", "brow_raise_right", "brow_furrow_left", "brow_furrow_right",
        "eye_wide_left", "eye_wide_right", "eye_squint_left", "eye_squint_right",
        "upper_lip_raise", "lip_press", "nose_wrinkle", "sneer_left", "sneer_right",
        "pout", "jaw_shift_left", "jaw_shift_right",
        "left_eye_look_left", "left_eye_look_right", "left_eye_look_up", "left_eye_look_down",
        "right_eye_look_left", "right_eye_look_right", "right_eye_look_up", "right_eye_look_down",
        "upper_lid_left", "lower_lid_left", "upper_lid_right", "lower_lid_right"
    )

    fun generate(mesh: EditableMesh): FacialBlendShapeComponent {
        require(mesh.vertices.size >= 4 && mesh.indices.size >= 3)
        val minX = mesh.vertices.minOf { it.x }
        val maxX = mesh.vertices.maxOf { it.x }
        val minY = mesh.vertices.minOf { it.y }
        val maxY = mesh.vertices.maxOf { it.y }
        val minZ = mesh.vertices.minOf { it.z }
        val maxZ = mesh.vertices.maxOf { it.z }
        val width = (maxX - minX).coerceAtLeast(0.0001f)
        val height = (maxY - minY).coerceAtLeast(0.0001f)
        val depth = (maxZ - minZ).coerceAtLeast(0.0001f)
        val centerX = (minX + maxX) * 0.5f
        fun g(value: Float, center: Float, radius: Float): Float {
            val d = (value - center) / radius
            return exp(-0.5f * d * d)
        }
        val deltas = expressionIds.associateWith { id ->
            mesh.vertices.map { p ->
                val nx = (p.x - centerX) / width
                val ny = (p.y - minY) / height
                val front = g(p.z, minZ, depth * 0.22f)
                val leftEye = g(nx, -0.145f, 0.085f) * g(ny, 0.925f, 0.025f) * front
                val rightEye = g(nx, 0.145f, 0.085f) * g(ny, 0.925f, 0.025f) * front
                val eyeVertical = ((ny - 0.925f) / 0.025f).coerceIn(-1f, 1f)
                val leftMouth = g(nx, -0.105f, 0.055f) * g(ny, 0.875f, 0.025f) * front
                val rightMouth = g(nx, 0.105f, 0.055f) * g(ny, 0.875f, 0.025f) * front
                val mouth = g(nx, 0f, 0.105f) * g(ny, 0.875f, 0.035f) * front
                val browL = g(nx, -0.145f, 0.10f) * g(ny, 0.958f, 0.018f) * front
                val browR = g(nx, 0.145f, 0.10f) * g(ny, 0.958f, 0.018f) * front
                val jaw = g(nx, 0f, 0.19f) * g(ny, 0.835f, 0.055f) * front
                val upperLip = g(nx, 0f, 0.105f) * g(ny, 0.891f, 0.012f) * front
                val lowerLip = g(nx, 0f, 0.105f) * g(ny, 0.859f, 0.014f) * front
                val mouthCorners = g(kotlin.math.abs(nx), 0.105f, 0.035f) * g(ny, 0.875f, 0.022f) * front
                val mouthOpening = g(nx, 0f, 0.075f) * g(ny, 0.875f, 0.028f) * front
                val cheekL = g(nx, -0.19f, 0.075f) * g(ny, 0.885f, 0.045f) * front
                val cheekR = g(nx, 0.19f, 0.075f) * g(ny, 0.885f, 0.045f) * front
                val nose = g(nx, 0f, 0.07f) * g(ny, 0.915f, 0.025f) * front
                val eyeL = g(nx, -0.145f, 0.085f) * g(ny, 0.925f, 0.025f) * front
                val eyeR = g(nx, 0.145f, 0.085f) * g(ny, 0.925f, 0.025f) * front
                val browCenterL = g(nx, -0.145f, 0.10f) * g(ny, 0.958f, 0.018f) * front
                val browCenterR = g(nx, 0.145f, 0.10f) * g(ny, 0.958f, 0.018f) * front
                val eyeLocalL = g(nx, -0.145f, 0.085f) * front
                val eyeLocalR = g(nx, 0.145f, 0.085f) * front
                val upperLidL = eyeLocalL * g(ny, 0.942f, 0.012f)
                val lowerLidL = eyeLocalL * g(ny, 0.908f, 0.012f)
                val upperLidR = eyeLocalR * g(ny, 0.942f, 0.012f)
                val lowerLidR = eyeLocalR * g(ny, 0.908f, 0.012f)
                when (id) {
                    "smile" -> Float3(
                        (rightMouth - leftMouth) * width * 0.025f,
                        (leftMouth + rightMouth) * height * 0.055f,
                        (leftMouth + rightMouth) * depth * 0.018f
                    )
                    "frown" -> Float3(
                        (leftMouth - rightMouth) * width * 0.018f,
                        -(leftMouth + rightMouth) * height * 0.045f,
                        0f
                    )
                    "blink_left" -> Float3(0f, -leftEye * eyeVertical * height * 0.018f, 0f)
                    "blink_right" -> Float3(0f, -rightEye * eyeVertical * height * 0.018f, 0f)
                    "brow_raise" -> Float3(0f, (browL + browR) * height * 0.055f, 0f)
                    "brow_furrow" -> Float3(
                        nx.sign * (browL + browR) * width * -0.012f,
                        -(browL + browR) * height * 0.025f,
                        0f
                    )
                    "jaw_open" -> Float3(0f, -jaw * height * 0.11f, jaw * depth * 0.025f)
                    "surprise" -> Float3(
                        0f,
                        (browL + browR) * height * 0.075f - mouth * height * 0.09f,
                        mouth * depth * 0.02f
                    )
                    "viseme_mbp" -> Float3(
                        0f,
                        if (ny >= 0.875f) -upperLip * height * 0.012f else lowerLip * height * 0.012f,
                        mouthOpening * depth * 0.008f
                    )
                    "viseme_fv" -> Float3(0f, lowerLip * height * 0.018f, mouthOpening * depth * 0.018f)
                    "viseme_aa" -> Float3(0f, -lowerLip * height * 0.075f - mouthOpening * height * 0.035f, mouthOpening * depth * 0.018f)
                    "viseme_ee" -> Float3(nx.sign * mouthCorners * width * 0.035f, mouthCorners * height * 0.012f, mouthOpening * depth * 0.012f)
                    "viseme_oh" -> Float3(-nx * mouthOpening * width * 0.16f, (ny - 0.875f) * mouthOpening * height * 0.38f, mouthOpening * depth * 0.035f)
                    "viseme_oo" -> Float3(-nx * mouthOpening * width * 0.22f, (ny - 0.875f) * mouthOpening * height * 0.24f, mouthOpening * depth * 0.05f)
                    "smile_left" -> Float3(-leftMouth * width * 0.035f, leftMouth * height * 0.06f, leftMouth * depth * 0.012f)
                    "smile_right" -> Float3(rightMouth * width * 0.035f, rightMouth * height * 0.06f, rightMouth * depth * 0.012f)
                    "cheek_raise_left" -> Float3(0f, cheekL * height * 0.035f, cheekL * depth * 0.012f)
                    "cheek_raise_right" -> Float3(0f, cheekR * height * 0.035f, cheekR * depth * 0.012f)
                    "brow_raise_left" -> Float3(0f, browCenterL * height * 0.065f, 0f)
                    "brow_raise_right" -> Float3(0f, browCenterR * height * 0.065f, 0f)
                    "brow_furrow_left" -> Float3(nx.sign * browCenterL * width * 0.014f, -browCenterL * height * 0.032f, 0f)
                    "brow_furrow_right" -> Float3(nx.sign * browCenterR * width * -0.014f, -browCenterR * height * 0.032f, 0f)
                    "eye_wide_left" -> Float3(0f, eyeL * eyeVertical * height * 0.022f, 0f)
                    "eye_wide_right" -> Float3(0f, eyeR * eyeVertical * height * 0.022f, 0f)
                    "eye_squint_left" -> Float3(0f, -eyeL * eyeVertical * height * 0.012f, 0f)
                    "eye_squint_right" -> Float3(0f, -eyeR * eyeVertical * height * 0.012f, 0f)
                    "upper_lip_raise" -> Float3(0f, upperLip * height * 0.032f, upperLip * depth * 0.012f)
                    "lip_press" -> Float3(0f, if (ny >= 0.875f) -upperLip * height * 0.012f else lowerLip * height * 0.012f, -mouthOpening * depth * 0.012f)
                    "nose_wrinkle" -> Float3(nx.sign * nose * width * 0.012f, nose * height * 0.018f, nose * depth * 0.012f)
                    "sneer_left" -> Float3(-leftMouth * width * 0.025f, (upperLip + leftMouth) * height * 0.045f, leftMouth * depth * 0.015f)
                    "sneer_right" -> Float3(rightMouth * width * 0.025f, (upperLip + rightMouth) * height * 0.045f, rightMouth * depth * 0.015f)
                    "pout" -> Float3(-nx * mouthOpening * width * 0.10f, (ny - 0.875f) * mouthOpening * height * 0.12f, mouthOpening * depth * 0.065f)
                    "jaw_shift_left" -> Float3(-jaw * width * 0.055f, -jaw * height * 0.012f, 0f)
                    "jaw_shift_right" -> Float3(jaw * width * 0.055f, -jaw * height * 0.012f, 0f)
                    "left_eye_look_left" -> Float3(-eyeL * width * 0.018f, 0f, eyeL * depth * 0.008f)
                    "left_eye_look_right" -> Float3(eyeL * width * 0.018f, 0f, eyeL * depth * 0.008f)
                    "left_eye_look_up" -> Float3(0f, eyeL * height * 0.012f, eyeL * depth * 0.006f)
                    "left_eye_look_down" -> Float3(0f, -eyeL * height * 0.012f, eyeL * depth * 0.006f)
                    "right_eye_look_left" -> Float3(-eyeR * width * 0.018f, 0f, eyeR * depth * 0.008f)
                    "right_eye_look_right" -> Float3(eyeR * width * 0.018f, 0f, eyeR * depth * 0.008f)
                    "right_eye_look_up" -> Float3(0f, eyeR * height * 0.012f, eyeR * depth * 0.006f)
                    "right_eye_look_down" -> Float3(0f, -eyeR * height * 0.012f, eyeR * depth * 0.006f)
                    "upper_lid_left" -> Float3(0f, -upperLidL * height * 0.018f, 0f)
                    "lower_lid_left" -> Float3(0f, lowerLidL * height * 0.010f, 0f)
                    "upper_lid_right" -> Float3(0f, -upperLidR * height * 0.018f, 0f)
                    "lower_lid_right" -> Float3(0f, lowerLidR * height * 0.010f, 0f)
                    else -> Float3()
                }
            }
        }
        require(deltas.values.any { target -> target.any { delta -> delta.x != 0f || delta.y != 0f || delta.z != 0f } }) {
            "The selected mesh has no usable facial surface for expression blend shapes."
        }
        return FacialBlendShapeComponent(mesh.vertices.size, deltas)
    }

    fun setWeight(component: FacialBlendShapeComponent, expressionId: String, value: Float): FacialBlendShapeComponent {
        require(expressionId in component.targetDeltas) { "Unknown facial expression: " + expressionId }
        require(value.isFinite() && value in 0f..1f) { "Blend shape weights must be between 0 and 1." }
        val updated = component.weights.toMutableMap()
        if (value == 0f) updated.remove(expressionId) else updated[expressionId] = value
        return component.copy(weights = updated)
    }

    fun reset(component: FacialBlendShapeComponent): FacialBlendShapeComponent = component.copy(weights = emptyMap())

    fun deform(mesh: EditableMesh, component: FacialBlendShapeComponent): EditableMesh {
        require(mesh.vertices.size == component.bindVertexCount) {
            "Mesh topology changed after blend shape generation. Regenerate facial expressions."
        }
        if (component.weights.isEmpty()) return mesh
        val active = component.weights.filterValues { it > 0f }
        if (active.isEmpty()) return mesh
        val moved = mesh.vertices.mapIndexed { index, position ->
            var dx = 0f
            var dy = 0f
            var dz = 0f
            active.forEach { (id, weight) ->
                val delta = component.targetDeltas.getValue(id)[index]
                dx += delta.x * weight
                dy += delta.y * weight
                dz += delta.z * weight
            }
            Float3(position.x + dx, position.y + dy, position.z + dz)
        }
        return mesh.copy(vertices = moved)
    }
}
