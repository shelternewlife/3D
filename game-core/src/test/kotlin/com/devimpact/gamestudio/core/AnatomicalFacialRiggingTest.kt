package com.devimpact.gamestudio.core

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class AnatomicalFacialRiggingTest {
    private fun skinMesh(): EditableMesh {
        val skin = ProceduralCharacterGenerator.create().primitives.first { it.name == "skin" }
        return EditableMesh(
            vertices = skin.vertices.map { Float3(it.position.x, it.position.y, it.position.z) },
            indices = skin.indices,
            quadFaces = skin.quadFaces
        )
    }

    @Test
    fun generatesAValidatedFacialHierarchyAndNormalizedVertexWeights() {
        val mesh = skinMesh()
        val rig = AnatomicalFacialRigging.generate(mesh)
        assertTrue(rig.joints.size >= 20)
        assertEquals(rig.joints.size, rig.inverseBindMatrices.size)
        assertEquals(mesh.vertices.size, rig.weights.vertexCount)
        assertTrue(rig.joints.any { it.id == "jaw" })
        assertTrue(rig.joints.any { it.id == "left_eye" })
        assertTrue(rig.joints.any { it.id == "right_eye" })
        assertTrue(rig.weights.influences.any { it.isNotEmpty() })
        rig.weights.influences.filter { it.isNotEmpty() }.forEach { row ->
            assertEquals(1f, row.sumOf { it.weight.toDouble() }.toFloat(), 0.0001f)
            assertTrue(row.size <= 4)
        }
    }

    @Test
    fun bindPosePreservesMeshAndJointRotationDeformsBoundVertices() {
        val mesh = skinMesh()
        val rig = AnatomicalFacialRigging.generate(mesh)
        val rest = List(rig.joints.size) { FacialJointPose() }
        val unchanged = AnatomicalFacialRigging.deform(mesh, rig, rest)
        mesh.vertices.indices.forEach { index ->
            assertEquals(mesh.vertices[index].x, unchanged.vertices[index].x, 0.0001f)
            assertEquals(mesh.vertices[index].y, unchanged.vertices[index].y, 0.0001f)
            assertEquals(mesh.vertices[index].z, unchanged.vertices[index].z, 0.0001f)
        }

        val jawIndex = rig.joints.indexOfFirst { it.id == "jaw" }
        assertTrue(jawIndex >= 0)
        val posed = rest.toMutableList()
        posed[jawIndex] = FacialJointPose(rotation = listOf(0.18f, 0f, 0f, 0.983666f))
        val deformed = AnatomicalFacialRigging.deform(mesh, rig, posed)
        assertTrue(mesh.vertices.indices.any { mesh.vertices[it] != deformed.vertices[it] })
        assertEquals(mesh.indices, deformed.indices)
        assertEquals(mesh.quadFaces, deformed.quadFaces)
        assertEquals(mesh.uvSets, deformed.uvSets)
        assertEquals(mesh.cornerUvSets, deformed.cornerUvSets)
    }

    @Test
    fun rejectsCyclicHierarchyAndInvalidInfluenceWeights() {
        val joints = listOf(
            FacialJointDefinition("a", "A", 1, Float3(), 1f),
            FacialJointDefinition("b", "B", 0, Float3(0f, 1f, 0f), 1f)
        )
        assertThrows(IllegalArgumentException::class.java) {
            AnatomicalFacialRig(
                joints,
                listOf(GltfSkinning.identity().toList(), GltfSkinning.identity().toList()),
                FacialSkinWeights(4, List(4) { emptyList() })
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            FacialSkinWeights(4, List(4) { listOf(FacialJointInfluence(0, 0.25f)) })
        }
    }
}
