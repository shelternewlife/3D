package com.devimpact.gamestudio.core

import kotlin.math.sqrt

enum class CharacterMuscleGroup { PECTORALS, BICEPS, QUADRICEPS, CALVES }

data class GltfMuscleSimulationResult(
    val model: GltfModel,
    val editableMesh: EditableMesh,
    val report: MuscleSimulationReport
)

/**
 * Bridges the character generator's actual glTF skin primitive to the editable-mesh
 * muscle solver. Only the anatomical "skin" primitive is deformed; clothing, hair,
 * eyes and other material primitives remain unchanged.
 */
object GltfMuscleSimulation {
    fun extractSkinMesh(model: GltfModel): EditableMesh {
        val skin = model.primitives.singleOrNull { it.name.equals("skin", ignoreCase = true) }
            ?: error("Generated glTF model must contain exactly one anatomical 'skin' primitive.")
        require(skin.vertices.size in 4..100_000) { "The skin primitive is outside EditableMesh vertex limits." }
        require(skin.indices.size >= 6 && skin.indices.size % 3 == 0) {
            "The skin primitive does not contain indexed triangles."
        }
        return EditableMesh(
            vertices = skin.vertices.map { Float3(it.position.x, it.position.y, it.position.z) },
            indices = skin.indices.toList(),
            quadFaces = skin.quadFaces
        )
    }

    fun createAttachments(
        mesh: EditableMesh,
        activations: Map<CharacterMuscleGroup, Float>
    ): List<MuscleAttachment> {
        activations.values.forEach { require(it.isFinite() && it in 0f..1f) }
        val minX = mesh.vertices.minOf { it.x }
        val maxX = mesh.vertices.maxOf { it.x }
        val minY = mesh.vertices.minOf { it.y }
        val maxY = mesh.vertices.maxOf { it.y }
        val minZ = mesh.vertices.minOf { it.z }
        val maxZ = mesh.vertices.maxOf { it.z }
        val width = (maxX - minX).coerceAtLeast(0.1f)
        val height = (maxY - minY).coerceAtLeast(0.1f)
        val depth = (maxZ - minZ).coerceAtLeast(0.1f)
        val cx = (minX + maxX) * 0.5f
        val cy = (minY + maxY) * 0.5f
        val cz = (minZ + maxZ) * 0.5f
        val front = cz + depth * 0.28f
        val radius = (width * 0.075f).coerceIn(0.035f, 0.12f)
        val muscles = mutableListOf<MuscleAttachment>()

        fun addPair(group: CharacterMuscleGroup, y0: Float, y1: Float, x0: Float, x1: Float, z: Float, influence: Float) {
            val activation = activations[group] ?: 0f
            for (side in listOf(-1f, 1f)) {
                muscles += MuscleAttachment(
                    id = "${group.name.lowercase()}.${if (side < 0f) "L" else "R"}",
                    origin = Float3(cx + side * width * x0, minY + height * y0, z),
                    insertion = Float3(cx + side * width * x1, minY + height * y1, z),
                    influenceRadius = influence,
                    activation = activation,
                    maximumShortening = 0.08f,
                    bulgeRatio = 0.24f
                )
            }
        }

        addPair(CharacterMuscleGroup.PECTORALS, 0.72f, 0.68f, 0.045f, 0.19f, front, radius)
        addPair(CharacterMuscleGroup.BICEPS, 0.78f, 0.66f, 0.22f, 0.19f, cz, radius * 0.9f)
        addPair(CharacterMuscleGroup.QUADRICEPS, 0.51f, 0.31f, 0.105f, 0.105f, cz + depth * 0.12f, radius * 1.15f)
        addPair(CharacterMuscleGroup.CALVES, 0.27f, 0.09f, 0.105f, 0.105f, cz, radius * 0.85f)
        return muscles
    }

    fun simulate(
        model: GltfModel,
        bindMesh: EditableMesh = extractSkinMesh(model),
        activations: Map<CharacterMuscleGroup, Float>,
        settings: MuscleSimulationSettings = MuscleSimulationSettings()
    ): GltfMuscleSimulationResult {
        val skinIndex = model.primitives.indexOfFirst { it.name.equals("skin", ignoreCase = true) }
        require(skinIndex >= 0) { "The generated glTF model has no anatomical skin primitive." }
        val skin = model.primitives[skinIndex]
        require(bindMesh.vertices.size == skin.vertices.size && bindMesh.indices == skin.indices.toList()) {
            "The muscle bind mesh no longer matches the generated glTF skin primitive."
        }
        val attachments = createAttachments(bindMesh, activations)
        val solved = MuscleSimulationEngine.simulate(bindMesh, attachments, settings)
        val normals = vertexNormals(solved.mesh)
        val updatedSkin = skin.copy(vertices = skin.vertices.mapIndexed { index, vertex ->
            val point = solved.mesh.vertices[index]
            vertex.copy(
                position = Vec3(point.x, point.y, point.z),
                normal = normals[index]
            )
        })
        val primitives = model.primitives.toMutableList().also { it[skinIndex] = updatedSkin }
        return GltfMuscleSimulationResult(
            model = model.copy(primitives = primitives),
            editableMesh = solved.mesh,
            report = solved.report
        )
    }

    private fun vertexNormals(mesh: EditableMesh): List<Vec3> {
        val nx = FloatArray(mesh.vertices.size)
        val ny = FloatArray(mesh.vertices.size)
        val nz = FloatArray(mesh.vertices.size)
        mesh.indices.chunked(3).forEach { face ->
            val a = mesh.vertices[face[0]]
            val b = mesh.vertices[face[1]]
            val c = mesh.vertices[face[2]]
            val abx = b.x - a.x; val aby = b.y - a.y; val abz = b.z - a.z
            val acx = c.x - a.x; val acy = c.y - a.y; val acz = c.z - a.z
            val x = aby * acz - abz * acy
            val y = abz * acx - abx * acz
            val z = abx * acy - aby * acx
            for (index in face) { nx[index] += x; ny[index] += y; nz[index] += z }
        }
        return mesh.vertices.indices.map { index ->
            val length = sqrt(nx[index] * nx[index] + ny[index] * ny[index] + nz[index] * nz[index])
                .coerceAtLeast(1e-8f)
            Vec3(nx[index] / length, ny[index] / length, nz[index] / length)
        }
    }
}
