package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

/**
 * Independent garment bind data. Weights and bind-space vertices belong to the garment,
 * never to the character mesh, so one character rig can drive many garments independently.
 */
@Serializable
data class GarmentSkinningComponent(
    val characterId: String,
    val bindBones: List<BonePose>,
    val bindVerticesCharacterLocal: List<Float3>,
    val vertexWeights: List<List<VertexBoneWeight>>,
    val bindVertexCount: Int,
    val bindTopologyHash: Int
) {
    init {
        require(characterId.isNotBlank())
        require(bindBones.size in 5..128 && bindBones.indices.all { bindBones[it].parentIndex < it })
        require(bindVertexCount >= 3 && bindVerticesCharacterLocal.size == bindVertexCount)
        require(vertexWeights.size == bindVertexCount)
        require(vertexWeights.all { influences ->
            influences.size in 1..4 &&
                influences.all { it.boneIndex in bindBones.indices } &&
                kotlin.math.abs(influences.sumOf { it.weight.toDouble() } - 1.0) < 0.002
        })
    }
}

/** Independent linear-blend skinning and binding utilities for garment meshes. */
object GarmentSkinning {
    fun bind(
        garmentMesh: EditableMesh,
        garmentTransform: ObjectTransform,
        characterTransform: ObjectTransform,
        characterId: String,
        characterRig: AutoRigComponent
    ): GarmentSkinningComponent {
        require(garmentMesh.vertices.size >= 3 && garmentMesh.indices.size >= 3)
        require(characterRig.bones.size in 5..128)
        val bindVertices = garmentMesh.vertices.map { point ->
            worldToLocal(localToWorld(point, garmentTransform), characterTransform)
        }
        val weights = bindVertices.map { point ->
            val nearest = characterRig.bones.indices
                .map { index -> index to segmentDistanceSquared(point, characterRig.bones[index].head, characterRig.bones[index].tail) }
                .sortedBy { it.second }
                .take(4)
            val raw = nearest.map { it.first to (1f / (it.second + 0.0004f)) }
            val total = raw.sumOf { it.second.toDouble() }.toFloat().coerceAtLeast(0.000001f)
            raw.map { VertexBoneWeight(it.first, it.second / total) }
        }
        return GarmentSkinningComponent(
            characterId = characterId,
            bindBones = characterRig.bones.map { it.copy() },
            bindVerticesCharacterLocal = bindVertices,
            vertexWeights = weights,
            bindVertexCount = garmentMesh.vertices.size,
            bindTopologyHash = topologyHash(garmentMesh)
        )
    }

    fun deform(
        mesh: EditableMesh,
        component: GarmentSkinningComponent,
        characterRig: AutoRigComponent,
        garmentTransform: ObjectTransform,
        characterTransform: ObjectTransform
    ): EditableMesh {
        require(mesh.vertices.size == component.bindVertexCount && topologyHash(mesh) == component.bindTopologyHash) {
            "Garment topology changed after skin binding. Rebind the garment to rebuild its weights."
        }
        require(characterRig.bones.size == component.bindBones.size &&
            characterRig.bones.map { it.name } == component.bindBones.map { it.name } &&
            characterRig.bones.map { it.parentIndex } == component.bindBones.map { it.parentIndex } &&
            characterRig.bones.indices.all { index ->
                characterRig.bones[index].head == component.bindBones[index].head &&
                    characterRig.bones[index].tail == component.bindBones[index].tail
            }) {
            "The bound character skeleton changed. Rebind the garment to the updated skeleton."
        }
        val source = EditableMesh(
            vertices = component.bindVerticesCharacterLocal,
            indices = mesh.indices,
            quadFaces = mesh.quadFaces,
            creaseWeights = mesh.creaseWeights
        )
        val bindRig = characterRig.copy(
            bones = component.bindBones,
            vertexWeights = component.vertexWeights,
            bindVertexCount = component.bindVertexCount
        )
        val currentRig = characterRig.copy(
            vertexWeights = component.vertexWeights,
            bindVertexCount = component.bindVertexCount
        )
        val bindPose = AutoRigging.deform(source, bindRig)
        val posed = AutoRigging.deform(source, currentRig)
        val output = posed.vertices.mapIndexed { index, posedPoint ->
            val bindPoint = bindPose.vertices[index]
            val sourcePoint = component.bindVerticesCharacterLocal[index]
            val corrected = Float3(
                sourcePoint.x + posedPoint.x - bindPoint.x,
                sourcePoint.y + posedPoint.y - bindPoint.y,
                sourcePoint.z + posedPoint.z - bindPoint.z
            )
            worldToLocal(localToWorld(corrected, characterTransform), garmentTransform)
        }
        return mesh.copy(vertices = output)
    }

    fun topologyHash(mesh: EditableMesh): Int = 31 * mesh.vertices.hashCode() + mesh.indices.hashCode()

    private fun segmentDistanceSquared(point: Float3, start: Float3, end: Float3): Float {
        val delta = subtract(end, start)
        val lengthSquared = dot(delta, delta).coerceAtLeast(0.000001f)
        val t = (dot(subtract(point, start), delta) / lengthSquared).coerceIn(0f, 1f)
        val closest = add(start, multiply(delta, t))
        return dot(subtract(point, closest), subtract(point, closest))
    }

    private fun localToWorld(point: Float3, transform: ObjectTransform): Float3 {
        val scaled = Float3(point.x * transform.scale.x, point.y * transform.scale.y, point.z * transform.scale.z)
        val rotated = rotate(scaled, transform.rotationDegrees)
        return add(rotated, transform.position)
    }

    private fun worldToLocal(point: Float3, transform: ObjectTransform): Float3 {
        val relative = subtract(point, transform.position)
        val unrotated = inverseRotate(relative, transform.rotationDegrees)
        return Float3(unrotated.x / transform.scale.x, unrotated.y / transform.scale.y, unrotated.z / transform.scale.z)
    }

    private fun rotate(point: Float3, rotation: Float3): Float3 {
        val rx = Math.toRadians(rotation.x.toDouble())
        val ry = Math.toRadians(rotation.y.toDouble())
        val rz = Math.toRadians(rotation.z.toDouble())
        val cx = kotlin.math.cos(rx).toFloat(); val sx = kotlin.math.sin(rx).toFloat()
        val cy = kotlin.math.cos(ry).toFloat(); val sy = kotlin.math.sin(ry).toFloat()
        val cz = kotlin.math.cos(rz).toFloat(); val sz = kotlin.math.sin(rz).toFloat()
        val x1 = point.x
        val y1 = point.y * cx - point.z * sx
        val z1 = point.y * sx + point.z * cx
        val x2 = x1 * cy + z1 * sy
        val y2 = y1
        val z2 = -x1 * sy + z1 * cy
        return Float3(x2 * cz - y2 * sz, x2 * sz + y2 * cz, z2)
    }

    private fun inverseRotate(point: Float3, rotation: Float3): Float3 {
        val rz = Math.toRadians(-rotation.z.toDouble())
        val ry = Math.toRadians(-rotation.y.toDouble())
        val rx = Math.toRadians(-rotation.x.toDouble())
        val cz = kotlin.math.cos(rz).toFloat(); val sz = kotlin.math.sin(rz).toFloat()
        val cy = kotlin.math.cos(ry).toFloat(); val sy = kotlin.math.sin(ry).toFloat()
        val cx = kotlin.math.cos(rx).toFloat(); val sx = kotlin.math.sin(rx).toFloat()
        val x1 = point.x * cz - point.y * sz
        val y1 = point.x * sz + point.y * cz
        val z1 = point.z
        val x2 = x1 * cy + z1 * sy
        val y2 = y1
        val z2 = -x1 * sy + z1 * cy
        return Float3(x2, y2 * cx - z2 * sx, y2 * sx + z2 * cx)
    }

    private fun add(a: Float3, b: Float3) = Float3(a.x + b.x, a.y + b.y, a.z + b.z)
    private fun subtract(a: Float3, b: Float3) = Float3(a.x - b.x, a.y - b.y, a.z - b.z)
    private fun multiply(a: Float3, value: Float) = Float3(a.x * value, a.y * value, a.z * value)
    private fun dot(a: Float3, b: Float3) = a.x * b.x + a.y * b.y + a.z * b.z
}
