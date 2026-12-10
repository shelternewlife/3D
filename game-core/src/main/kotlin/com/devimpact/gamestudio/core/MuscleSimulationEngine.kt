package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

import kotlin.math.sqrt

/**
 * A contractile muscle volume embedded in character-local mesh space.
 *
 * Attachments are explicit anatomical origin/insertion points. Activation is normalized
 * [0, 1]. The solver shortens the fascicle axis, produces a bounded radial bulge, and
 * propagates the displacement through neighboring surface vertices as soft tissue.
 */
@Serializable
data class MuscleAttachment(
    val id: String,
    val origin: Float3,
    val insertion: Float3,
    val influenceRadius: Float,
    val activation: Float = 0f,
    val maximumShortening: Float = 0.12f,
    val bulgeRatio: Float = 0.28f
) {
    init {
        require(id.isNotBlank())
        require(influenceRadius.isFinite() && influenceRadius > 1e-5f)
        require(activation.isFinite() && activation in 0f..1f)
        require(maximumShortening.isFinite() && maximumShortening in 0f..0.5f)
        require(bulgeRatio.isFinite() && bulgeRatio in 0f..1f)
        require(listOf(origin.x, origin.y, origin.z, insertion.x, insertion.y, insertion.z).all { it.isFinite() })
        val dx = insertion.x - origin.x
        val dy = insertion.y - origin.y
        val dz = insertion.z - origin.z
        require(sqrt(dx * dx + dy * dy + dz * dz) > 1e-5f) {
            "Muscle origin and insertion must be distinct."
        }
    }
}

/** Numerical controls for the soft-tissue relaxation pass. */
@Serializable
data class MuscleSimulationSettings(
    val tissueStiffness: Float = 0.35f,
    val relaxationIterations: Int = 3,
    val maximumVertexDisplacement: Float = 0.25f
) {
    init {
        require(tissueStiffness.isFinite() && tissueStiffness in 0f..1f)
        require(relaxationIterations in 0..12)
        require(maximumVertexDisplacement.isFinite() && maximumVertexDisplacement in 0.001f..1f)
    }
}

data class MuscleSimulationReport(
    val muscleCount: Int,
    val activeMuscleCount: Int,
    val affectedVertexCount: Int,
    val maximumDisplacement: Float,
    val meanDisplacement: Float,
    val topologyPreserved: Boolean
)

data class MuscleSimulationResult(val mesh: EditableMesh, val report: MuscleSimulationReport)

/**
 * Deterministic CPU soft-tissue muscle solver. It is intentionally independent of a
 * renderer so the same deformation can be tested and baked on desktop or mobile.
 *
 * This is a surface-deformation model, not a volumetric finite-element solver. It does
 * not claim physically calibrated muscle forces or GPU execution.
 */
object MuscleSimulationEngine {
    fun simulate(
        bindMesh: EditableMesh,
        muscles: List<MuscleAttachment>,
        settings: MuscleSimulationSettings = MuscleSimulationSettings()
    ): MuscleSimulationResult {
        require(bindMesh.vertices.size >= 3)
        require(muscles.map { it.id }.distinct().size == muscles.size) { "Muscle ids must be unique." }
        require(muscles.size <= 512) { "A maximum of 512 muscle volumes is supported per solve." }
        if (muscles.isEmpty() || muscles.none { it.activation > 0f }) {
            return MuscleSimulationResult(bindMesh, MuscleSimulationReport(
                muscles.size, 0, 0, 0f, 0f, true
            ))
        }

        val original = bindMesh.vertices
        val displacement = MutableList(original.size) { Float3() }
        val influence = FloatArray(original.size)

        muscles.filter { it.activation > 0f }.forEach { muscle ->
            val axis = subtract(muscle.insertion, muscle.origin)
            val axisLength = length(axis)
            val direction = scale(axis, 1f / axisLength)
            original.forEachIndexed { index, point ->
                val fromOrigin = subtract(point, muscle.origin)
                val t = (dot(fromOrigin, direction) / axisLength).coerceIn(0f, 1f)
                val closest = add(muscle.origin, scale(axis, t))
                val radial = subtract(point, closest)
                val radialDistance = length(radial)
                val normalized = radialDistance / muscle.influenceRadius
                if (normalized >= 1f) return@forEachIndexed

                val falloff = 1f - smoothstep(normalized)
                // The axial envelope vanishes at both attachments to keep them anchored.
                val attachmentEnvelope = smoothstep((t / 0.18f).coerceIn(0f, 1f)) *
                    smoothstep(((1f - t) / 0.18f).coerceIn(0f, 1f))
                val activation = muscle.activation * falloff
                val axial = scale(direction,
                    (0.5f - t) * muscle.maximumShortening * attachmentEnvelope * activation)
                val radialDirection = if (radialDistance > 1e-6f) scale(radial, 1f / radialDistance) else Float3()
                val bulge = scale(radialDirection,
                    muscle.influenceRadius * muscle.bulgeRatio * activation * attachmentEnvelope)
                displacement[index] = add(displacement[index], add(axial, bulge))
                influence[index] = (influence[index] + activation).coerceAtMost(1f)
            }
        }

        val adjacency = Array(original.size) { linkedSetOf<Int>() }
        fun connect(a: Int, b: Int) {
            if (a in original.indices && b in original.indices && a != b) {
                adjacency[a].add(b)
                adjacency[b].add(a)
            }
        }
        bindMesh.indices.toList().chunked(3).filter { it.size == 3 }.forEach { face ->
            connect(face[0], face[1]); connect(face[1], face[2]); connect(face[2], face[0])
        }
        bindMesh.quadFaces.forEach { face ->
            if (face.size >= 3) face.indices.forEach { i -> connect(face[i], face[(i + 1) % face.size]) }
        }

        // Jacobi relaxation spreads muscle motion to neighboring skin vertices while
        // retaining a larger share of the locally computed displacement.
        var relaxed = displacement.toList()
        repeat(settings.relaxationIterations) {
            relaxed = relaxed.indices.map { index ->
                val neighbors = adjacency[index]
                if (neighbors.isEmpty() || influence[index] <= 0f) relaxed[index]
                else {
                    val average = neighbors.map { relaxed[it] }.reduce(::add).let { scale(it, 1f / neighbors.size) }
                    lerp(relaxed[index], average, settings.tissueStiffness * 0.35f)
                }
            }
        }

        val finalVertices = original.indices.map { index ->
            val delta = relaxed[index]
            val magnitude = length(delta)
            val limited = if (magnitude > settings.maximumVertexDisplacement)
                scale(delta, settings.maximumVertexDisplacement / magnitude) else delta
            add(original[index], limited)
        }
        val distances = original.indices.map { length(subtract(finalVertices[it], original[it])) }
        val affected = distances.count { it > 1e-7f }
        val maxDisplacement = distances.maxOrNull() ?: 0f
        val result = bindMesh.copy(vertices = finalVertices)
        val topologyPreserved = result.indices == bindMesh.indices &&
            result.quadFaces == bindMesh.quadFaces && result.vertices.size == bindMesh.vertices.size
        return MuscleSimulationResult(result, MuscleSimulationReport(
            muscles.size, muscles.count { it.activation > 0f }, affected, maxDisplacement,
            if (distances.isEmpty()) 0f else distances.average().toFloat(), topologyPreserved
        ))
    }

    private fun distance(a: Float3, b: Float3) = length(subtract(a, b))
    private fun add(a: Float3, b: Float3) = Float3(a.x + b.x, a.y + b.y, a.z + b.z)
    private fun subtract(a: Float3, b: Float3) = Float3(a.x - b.x, a.y - b.y, a.z - b.z)
    private fun scale(a: Float3, s: Float) = Float3(a.x * s, a.y * s, a.z * s)
    private fun dot(a: Float3, b: Float3) = a.x * b.x + a.y * b.y + a.z * b.z
    private fun length(a: Float3) = sqrt(dot(a, a))
    private fun lerp(a: Float3, b: Float3, t: Float) =
        Float3(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t, a.z + (b.z - a.z) * t)
    private fun smoothstep(value: Float) = value * value * (3f - 2f * value)
}
