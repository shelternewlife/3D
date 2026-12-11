package com.devimpact.gamestudio.core

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class AnatomicalFacialRiggingTest {
    private fun skinMesh(): EditableMesh {
        val skin = ProceduralCharacterGenerator.create().primitives.first { it.name == "skin" }
        return EditableMesh(
            vertices = skin.vertices.map { Float3(it.position.x, it.position.y, it.position.z) },
            indices = skin.indices.toList(),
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
        assertTrue(rig.weights.influences.all { it.isNotEmpty() })
        assertTrue(rig.constraints.containsKey("jaw"))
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
    fun facsActionUnitsDriveSkeletalJointsAndProduceMeshDeformation() {
        val mesh = skinMesh()
        val rig = AnatomicalFacialRigging.generate(mesh)
        val neutral = List(rig.joints.size) { FacialJointPose() }
        val posed = AnatomicalFacialRigging.applyActionUnits(
            rig,
            neutral,
            listOf(FacialActionUnitWeight("AU12", 0.8f), FacialActionUnitWeight("AU26", 0.7f))
        )
        val jawIndex = rig.joints.indexOfFirst { it.id == "jaw" }
        val leftCorner = rig.joints.indexOfFirst { it.id == "left_mouth_corner" }
        assertNotEquals(neutral[jawIndex], posed[jawIndex])
        assertNotEquals(neutral[leftCorner], posed[leftCorner])
        val deformed = AnatomicalFacialRigging.deform(mesh, rig, posed)
        assertTrue(mesh.vertices.indices.any { mesh.vertices[it] != deformed.vertices[it] })
    }

    @Test
    fun anatomicalJointConstraintsClampJawRotationAndTranslation() {
        val rig = AnatomicalFacialRigging.generate(skinMesh())
        val jawIndex = rig.joints.indexOfFirst { it.id == "jaw" }
        val poses = List(rig.joints.size) { index ->
            if (index == jawIndex) FacialJointPose(
                translation = Float3(10f, -10f, 10f),
                rotation = listOf(kotlin.math.sin(1.2f), 0f, 0f, kotlin.math.cos(1.2f))
            ) else FacialJointPose()
        }
        val constrained = AnatomicalFacialRigging.constrainPoses(rig, poses)[jawIndex]
        val angle = 2f * kotlin.math.atan2(constrained.rotation[0], constrained.rotation[3])
        val limits = rig.constraints.getValue("jaw")
        assertTrue(angle <= limits.maxRotationRadians.x + 0.0001f)
        assertTrue(angle >= limits.minRotationRadians.x - 0.0001f)
        assertEquals(limits.maxTranslation.x, constrained.translation.x, 0.0001f)
        assertEquals(limits.minTranslation.y, constrained.translation.y, 0.0001f)
        assertEquals(limits.maxTranslation.z, constrained.translation.z, 0.0001f)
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
    @Test
    fun hingeConstraintRemovesSwingAndClampsRotationToItsPrimaryAxis() {
        val generated = AnatomicalFacialRigging.generate(skinMesh())
        val jawIndex = generated.joints.indexOfFirst { it.id == "jaw" }
        val hinge = FacialJointConstraint(
            minRotationRadians = Float3(-0.2f, -1f, -1f),
            maxRotationRadians = Float3(0.4f, 1f, 1f),
            kind = FacialJointConstraintKind.HINGE,
            primaryAxis = Float3(1f, 0f, 0f)
        )
        val rig = generated.copy(constraints = generated.constraints + ("jaw" to hinge))
        val poses = List(rig.joints.size) { index ->
            if (index == jawIndex) FacialJointPose(
                rotation = listOf(0f, kotlin.math.sin(0.6f), 0f, kotlin.math.cos(0.6f))
            ) else FacialJointPose()
        }
        val constrained = AnatomicalFacialRigging.constrainPoses(rig, poses)[jawIndex]
        assertEquals(0f, constrained.rotation[1], 0.0001f)
        assertEquals(0f, constrained.rotation[2], 0.0001f)

        val excessive = poses.toMutableList()
        excessive[jawIndex] = FacialJointPose(
            rotation = listOf(kotlin.math.sin(0.8f), 0f, 0f, kotlin.math.cos(0.8f))
        )
        val clamped = AnatomicalFacialRigging.constrainPoses(rig, excessive)[jawIndex]
        val angle = 2f * kotlin.math.atan2(clamped.rotation[0], clamped.rotation[3])
        assertEquals(0.4f, angle, 0.0001f)
    }

    @Test
    fun ballAndSocketConstraintClampsTotalAngularDisplacement() {
        val generated = AnatomicalFacialRigging.generate(skinMesh())
        val eyeIndex = generated.joints.indexOfFirst { it.id == "left_eye" }
        val rig = generated.copy(constraints = generated.constraints + (
            "left_eye" to FacialJointConstraint(
                kind = FacialJointConstraintKind.BALL_AND_SOCKET,
                coneAngleRadians = 0.3f
            )
        ))
        val poses = List(rig.joints.size) { index ->
            if (index == eyeIndex) FacialJointPose(
                rotation = listOf(0f, kotlin.math.sin(0.7f), 0f, kotlin.math.cos(0.7f))
            ) else FacialJointPose()
        }
        val constrained = AnatomicalFacialRigging.constrainPoses(rig, poses)[eyeIndex]
        val angle = 2f * kotlin.math.acos(constrained.rotation[3].coerceIn(-1f, 1f))
        assertEquals(0.3f, angle, 0.0001f)
    }

    @Test
    fun duplicateJointIdentifiersAreRejected() {
        val duplicate = listOf(
            FacialJointDefinition("same", "Root", -1, Float3(), 1f),
            FacialJointDefinition("same", "Child", 0, Float3(0f, 1f, 0f), 1f)
        )
        assertThrows(IllegalArgumentException::class.java) {
            AnatomicalFacialRig(
                duplicate,
                listOf(GltfSkinning.identity().toList(), GltfSkinning.identity().toList()),
                FacialSkinWeights(4, List(4) { emptyList() })
            )
        }
    }

}
