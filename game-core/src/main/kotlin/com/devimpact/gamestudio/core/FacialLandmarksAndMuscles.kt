package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * A persistent surface attachment. Exactly one representation is active:
 * a vertex index, or a triangle plus barycentric coordinates.
 */
@Serializable
data class FacialSurfaceAttachment(
    val vertexIndex: Int? = null,
    val triangleVertexIndices: List<Int> = emptyList(),
    val barycentricWeights: List<Float> = emptyList()
) {
    init {
        val vertex = vertexIndex != null
        val triangle = triangleVertexIndices.isNotEmpty() || barycentricWeights.isNotEmpty()
        require(vertex.xor(triangle)) { "A facial attachment must be either vertex-aligned or triangle-aligned." }
        if (vertex) require(vertexIndex!! >= 0 && triangleVertexIndices.isEmpty() && barycentricWeights.isEmpty())
        if (triangle) {
            require(triangleVertexIndices.size == 3 && triangleVertexIndices.distinct().size == 3)
            require(barycentricWeights.size == 3 && barycentricWeights.all { it.isFinite() && it >= 0f })
            require(kotlin.math.abs(barycentricWeights.sum() - 1f) <= 1e-4f)
        }
    }

    fun validate(mesh: EditableMesh) {
        vertexIndex?.let { require(it in mesh.vertices.indices) { "Facial attachment vertex $it is outside the current mesh." } }
        require(triangleVertexIndices.all { it in mesh.vertices.indices }) { "Facial triangle attachment is outside the current mesh." }
    }

    fun resolve(mesh: EditableMesh): Float3 {
        validate(mesh)
        vertexIndex?.let { return mesh.vertices[it] }
        val points = triangleVertexIndices.map { mesh.vertices[it] }
        return Float3(
            points.indices.sumOf { (points[it].x * barycentricWeights[it]).toDouble() }.toFloat(),
            points.indices.sumOf { (points[it].y * barycentricWeights[it]).toDouble() }.toFloat(),
            points.indices.sumOf { (points[it].z * barycentricWeights[it]).toDouble() }.toFloat()
        )
    }
}

@Serializable
data class FacialLandmark(
    val id: String,
    val anatomicalName: String,
    val group: String,
    val attachment: FacialSurfaceAttachment,
    val localPosition: Float3
) {
    init {
        require(id.isNotBlank() && anatomicalName.isNotBlank() && group.isNotBlank())
        require(listOf(localPosition.x, localPosition.y, localPosition.z).all { it.isFinite() })
    }
}

@Serializable
data class FacialAnatomicalRegion(
    val id: String,
    val anatomicalName: String,
    val landmarkIds: Set<String>,
    /** Per-vertex influence; overlapping regions are intentionally represented independently. */
    val vertexWeights: Map<Int, Float>,
    val falloff: Float = 1f,
    val mirroredRegionId: String? = null
) {
    init {
        require(id.isNotBlank() && anatomicalName.isNotBlank())
        require(falloff.isFinite() && falloff in 0f..1f)
        require(vertexWeights.all { (index, weight) -> index >= 0 && weight.isFinite() && weight in 0f..1f })
    }
}

@Serializable
data class FacialLandmarkSet(
    val meshVertexCount: Int,
    val landmarks: List<FacialLandmark> = emptyList(),
    val regions: List<FacialAnatomicalRegion> = emptyList(),
    val schemaVersion: Int = 1
) {
    init {
        require(schemaVersion == 1 && meshVertexCount >= 4)
        require(landmarks.map { it.id }.distinct().size == landmarks.size)
        require(regions.map { it.id }.distinct().size == regions.size)
    }
}

/** Explicit authoring API: no guessed coordinates or automatic detector is implied. */
object FacialLandmarkAuthoring {
    fun placeAtVertex(mesh: EditableMesh, id: String, anatomicalName: String, group: String, vertexIndex: Int): FacialLandmark {
        require(vertexIndex in mesh.vertices.indices)
        return FacialLandmark(id, anatomicalName, group, FacialSurfaceAttachment(vertexIndex = vertexIndex), mesh.vertices[vertexIndex])
    }

    fun placeOnTriangle(
        mesh: EditableMesh, id: String, anatomicalName: String, group: String,
        triangle: List<Int>, barycentric: List<Float>
    ): FacialLandmark {
        val attachment = FacialSurfaceAttachment(triangleVertexIndices = triangle, barycentricWeights = barycentric)
        return FacialLandmark(id, anatomicalName, group, attachment, attachment.resolve(mesh))
    }

    fun addLandmark(mesh: EditableMesh, set: FacialLandmarkSet?, landmark: FacialLandmark): FacialLandmarkSet {
        val current = set ?: FacialLandmarkSet(mesh.vertices.size)
        validate(mesh, current)
        require(current.meshVertexCount == mesh.vertices.size)
        landmark.attachment.validate(mesh)
        require(current.landmarks.none { it.id == landmark.id }) { "Facial landmark id already exists: ${landmark.id}" }
        val resolved = landmark.attachment.resolve(mesh)
        return current.copy(landmarks = current.landmarks + landmark.copy(localPosition = resolved))
    }

    fun mirror(mesh: EditableMesh, set: FacialLandmarkSet, sourceId: String, mirroredId: String): FacialLandmarkSet {
        validate(mesh, set)
        require(set.landmarks.none { it.id == mirroredId }) { "Mirrored landmark id already exists: $mirroredId" }
        val source = set.landmarks.firstOrNull { it.id == sourceId } ?: error("Unknown source landmark: $sourceId")
        val centerX = (mesh.vertices.minOf { it.x } + mesh.vertices.maxOf { it.x }) * 0.5f
        val target = Float3(2f * centerX - source.localPosition.x, source.localPosition.y, source.localPosition.z)
        val index = mesh.vertices.indices.minByOrNull { i ->
            val p = mesh.vertices[i]
            val dx = p.x - target.x; val dy = p.y - target.y; val dz = p.z - target.z
            dx * dx + dy * dy + dz * dz
        } ?: error("Mesh has no vertices for mirrored landmark placement.")
        val mirrored = placeAtVertex(mesh, mirroredId, source.anatomicalName, source.group, index)
        return set.copy(landmarks = set.landmarks + mirrored)
    }

    fun defineRegion(
        mesh: EditableMesh, set: FacialLandmarkSet?, id: String, anatomicalName: String,
        landmarkIds: Set<String>, vertexWeights: Map<Int, Float>, falloff: Float = 1f,
        mirroredRegionId: String? = null
    ): FacialLandmarkSet {
        val current = set ?: FacialLandmarkSet(mesh.vertices.size)
        validate(mesh, current)
        require(current.meshVertexCount == mesh.vertices.size)
        require(landmarkIds.all { id -> current.landmarks.any { it.id == id } }) { "Region references an unknown facial landmark." }
        require(vertexWeights.keys.all { it in mesh.vertices.indices }) { "Region contains an out-of-range mesh vertex." }
        val region = FacialAnatomicalRegion(id, anatomicalName, landmarkIds, vertexWeights.toMap(), falloff, mirroredRegionId)
        require(current.regions.none { it.id == id }) { "Facial region id already exists: $id" }
        return current.copy(regions = current.regions + region)
    }

    fun validate(mesh: EditableMesh, set: FacialLandmarkSet): List<String> {
        val errors = mutableListOf<String>()
        if (set.meshVertexCount != mesh.vertices.size) errors += "Landmark set vertex count no longer matches the mesh."
        set.landmarks.forEach { landmark ->
            runCatching { landmark.attachment.validate(mesh) }.onFailure { errors += "${landmark.id}: ${it.message}" }
        }
        val ids = set.landmarks.map { it.id }.toSet()
        set.regions.forEach { region ->
            if (!region.landmarkIds.all { it in ids }) errors += "Region ${region.id} references missing landmarks."
            if (!region.vertexWeights.keys.all { it in mesh.vertices.indices }) errors += "Region ${region.id} contains invalid vertex membership."
        }
        return errors
    }
}

@Serializable
data class FacialMuscleDefinition(
    val id: String,
    val anatomicalName: String,
    val group: String,
    val side: String,
    val origin: Float3,
    val insertion: Float3,
    val influenceRadius: Float,
    val maximumDisplacement: Float,
    val regionId: String? = null,
    val antagonistIds: Set<String> = emptySet(),
    val synergistIds: Set<String> = emptySet()
) {
    init {
        require(id.isNotBlank() && anatomicalName.isNotBlank() && group.isNotBlank())
        require(side in setOf("left", "right", "both"))
        require(listOf(origin.x, origin.y, origin.z, insertion.x, insertion.y, insertion.z, influenceRadius, maximumDisplacement).all { it.isFinite() })
        require(influenceRadius > 0f && maximumDisplacement in 0f..0.15f)
        require(distanceSquared(origin, insertion) > 1e-10f)
    }
}

@Serializable
data class FacialMuscleState(
    val muscles: List<FacialMuscleDefinition>,
    val activations: Map<String, Float> = emptyMap(),
    val schemaVersion: Int = 1
) {
    init {
        require(schemaVersion == 1)
        require(muscles.map { it.id }.distinct().size == muscles.size)
        val ids = muscles.map { it.id }.toSet()
        require(activations.all { (id, value) -> id in ids && value.isFinite() && value in 0f..1f })
        require(muscles.all { muscle -> muscle.antagonistIds.all { it in ids } && muscle.synergistIds.all { it in ids } })
    }
}

private fun distanceSquared(a: Float3, b: Float3): Float {
    val x = a.x - b.x; val y = a.y - b.y; val z = a.z - b.z
    return x * x + y * y + z * z
}

/** Deterministic, surface-space muscle pull solver; it is not a volumetric FEM simulation. */
object FacialMuscleEngine {
    fun setActivation(state: FacialMuscleState, muscleId: String, activation: Float): FacialMuscleState {
        require(activation.isFinite() && activation in 0f..1f)
        require(state.muscles.any { it.id == muscleId }) { "Unknown authored facial muscle: $muscleId" }
        val adjusted = state.muscles.first { it.id == muscleId }
        val next = state.activations.toMutableMap().apply { put(muscleId, activation) }
        adjusted.antagonistIds.forEach { antagonist ->
            if (activation > 0f) next[antagonist] = minOf(next[antagonist] ?: 0f, 1f - activation)
        }
        return state.copy(activations = next.filterValues { it > 0f })
    }

    fun applyExpression(state: FacialMuscleState, expression: String, intensity: Float = 1f): FacialMuscleState {
        require(intensity.isFinite() && intensity in 0f..1f)
        val aliases = when (expression.lowercase()) {
            "smile" -> mapOf("zygomaticus_major_left" to 0.8f, "zygomaticus_major_right" to 0.8f, "orbicularis_oculi_left" to 0.18f, "orbicularis_oculi_right" to 0.18f)
            "frown" -> mapOf("depressor_anguli_oris_left" to 0.7f, "depressor_anguli_oris_right" to 0.7f, "corrugator_supercilii_left" to 0.35f, "corrugator_supercilii_right" to 0.35f)
            "surprise" -> mapOf("frontalis_left" to 0.75f, "frontalis_right" to 0.75f, "orbicularis_oculi_left" to 0.0f, "orbicularis_oculi_right" to 0.0f)
            "eye_closure" -> mapOf("orbicularis_oculi_left" to 1f, "orbicularis_oculi_right" to 1f)
            "lip_pucker" -> mapOf("orbicularis_oris" to 0.85f)
            else -> error("Unsupported authored facial muscle expression: $expression")
        }
        require(aliases.keys.all { id -> state.muscles.any { it.id == id } }) {
            "The authored muscle set is missing one or more muscles required by expression '$expression'."
        }
        val blended = state.activations.toMutableMap()
        aliases.forEach { (id, weight) -> blended[id] = weight * intensity }
        return state.copy(activations = blended.filterValues { it > 0f })
    }

    fun deform(bindMesh: EditableMesh, state: FacialMuscleState, regions: FacialLandmarkSet? = null): EditableMesh {
        require(regions == null || FacialLandmarkAuthoring.validate(bindMesh, regions).isEmpty()) {
            "Facial landmark or region attachments are invalid for this bind mesh."
        }
        val ids = state.muscles.map { it.id }.toSet()
        require(state.activations.keys.all { it in ids })
        val displacement = MutableList(bindMesh.vertices.size) { Float3() }
        state.muscles.forEach { muscle ->
            val activation = state.activations[muscle.id] ?: 0f
            if (activation <= 0f) return@forEach
            val ax = muscle.origin.x - muscle.insertion.x
            val ay = muscle.origin.y - muscle.insertion.y
            val az = muscle.origin.z - muscle.insertion.z
            val length = sqrt(ax * ax + ay * ay + az * az).coerceAtLeast(1e-8f)
            val dx = ax / length; val dy = ay / length; val dz = az / length
            val sx = muscle.insertion.x - muscle.origin.x
            val sy = muscle.insertion.y - muscle.origin.y
            val sz = muscle.insertion.z - muscle.origin.z
            val segmentLength2 = sx * sx + sy * sy + sz * sz
            val regionWeights = muscle.regionId?.let { regionId ->
                regions?.regions?.firstOrNull { it.id == regionId }?.vertexWeights
                    ?: error("Muscle ${muscle.id} references a missing anatomical region: $regionId")
            }
            bindMesh.vertices.forEachIndexed { index, vertex ->
                val px = vertex.x - muscle.origin.x; val py = vertex.y - muscle.origin.y; val pz = vertex.z - muscle.origin.z
                val t = ((px * sx + py * sy + pz * sz) / segmentLength2).coerceIn(0f, 1f)
                val qx = muscle.origin.x + sx * t; val qy = muscle.origin.y + sy * t; val qz = muscle.origin.z + sz * t
                val ex = vertex.x - qx; val ey = vertex.y - qy; val ez = vertex.z - qz
                val distance = sqrt(ex * ex + ey * ey + ez * ez)
                if (distance >= muscle.influenceRadius) return@forEachIndexed
                val regionWeight = regionWeights?.get(index) ?: if (regionWeights == null) 1f else 0f
                if (regionWeight <= 0f) return@forEachIndexed
                val falloff = exp(-4f * distance * distance / (muscle.influenceRadius * muscle.influenceRadius)) * regionWeight
                val amount = muscle.maximumDisplacement * activation * falloff
                val old = displacement[index]
                displacement[index] = Float3(old.x + dx * amount, old.y + dy * amount, old.z + dz * amount)
            }
        }
        return bindMesh.copy(vertices = bindMesh.vertices.mapIndexed { index, vertex ->
            val delta = displacement[index]
            Float3(vertex.x + delta.x, vertex.y + delta.y, vertex.z + delta.z)
        })
    }
}
