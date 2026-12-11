package com.devimpact.gamestudio.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HumanAnimationTopologyTest {
    @Test
    fun closedCharacterSurfaceBecomesAllQuadAndKeepsNormalizedSkinWeights() {
        val source = MeshSculpting.createFromPrimitive(GameObjectType.SPHERE, 8)
        val rig = AutoRigging.generate(source)
        val result = HumanAnimationTopology.build(source, rig)

        assertTrue(result.mesh.quadFaces.isNotEmpty())
        assertTrue(result.mesh.quadFaces.all { it.size == 4 })
        assertEquals(result.mesh.vertices.size, result.rig.bindVertexCount)
        assertEquals(result.mesh.vertices.size, result.rig.vertexWeights.size)
        assertTrue(result.rig.vertexWeights.all { weights ->
            weights.size in 1..4 && kotlin.math.abs(weights.sumOf { it.weight.toDouble() } - 1.0) < 0.002
        })
        assertEquals(0, result.report.boundaryEdgeCount)
        assertEquals(0, result.report.nonManifoldEdgeCount)
        assertEquals(1, result.report.connectedComponentCount)
        assertTrue(result.report.anatomicalLoops.size >= 4)
        val loopNames = result.report.anatomicalLoops.map { it.name }.toSet()
        assertTrue(loopNames.containsAll(setOf("Face_Jaw", "Face_EyeLine")))
        assertTrue(result.report.animationReady)
    }

    @Test
    fun anatomicalJointPlanesInsertRealSharedEdgesIntoTheSurface() {
        val source = MeshSculpting.createFromPrimitive(GameObjectType.SPHERE, 10)
        val rig = AutoRigging.generate(source)
        val result = HumanAnimationTopology.build(source, rig)

        assertTrue(result.mesh.vertices.size > source.vertices.size)
        assertTrue(result.mesh.quadFaces.size > source.quadFaces.size)
        assertTrue(result.report.quadFaceCount == result.report.faceCount)
        assertTrue(result.report.anatomicalLoops.all { loop ->
            loop.vertexIndices.size == loop.edgeCount && loop.edgeCount >= 6
        })
    }

    @Test
    fun rebuiltTopologyDeformsThroughTheBoundSkeletonWithoutChangingVertexIdentity() {
        val source = MeshSculpting.createFromPrimitive(GameObjectType.SPHERE, 8)
        val result = HumanAnimationTopology.build(source, AutoRigging.generate(source))
        val upperArm = result.rig.bones.indexOfFirst { it.name == "UpperArm_L" }
        val posedRig = AutoRigging.setBoneRotation(result.rig, upperArm, Float3(0f, 0f, 35f))
        val deformed = AutoRigging.deform(result.mesh, posedRig)

        assertEquals(result.mesh.vertices.size, deformed.vertices.size)
        assertEquals(result.mesh.indices, deformed.indices)
        assertTrue(result.mesh.vertices.zip(deformed.vertices).any { (before, after) ->
            kotlin.math.abs(before.x - after.x) + kotlin.math.abs(before.y - after.y) + kotlin.math.abs(before.z - after.z) > 1e-5f
        })
    }

    @Test
    fun analysisDetectsDisconnectedBodyShellsInsteadOfSilentlyBindingThem() {
        val first = MeshSculpting.createFromPrimitive(GameObjectType.CUBE, 4)
        val second = MeshSculpting.createFromPrimitive(GameObjectType.CUBE, 4)
        val offset = first.vertices.size
        val combined = EditableMesh(
            vertices = first.vertices + second.vertices.map { it.copy(x = it.x + 3f) },
            indices = first.indices + second.indices.map { it + offset },
            quadFaces = first.quadFaces + second.quadFaces.map { face -> face.map { it + offset } }
        )
        val report = HumanAnimationTopology.analyze(combined)

        assertEquals(2, report.connectedComponentCount)
        assertTrue(!report.animationReady)
    }

    @Test
    fun openSurfacesAreRejectedBeforeReplacingTheCharacterMesh() {
        val open = MeshSculpting.createFromPrimitive(GameObjectType.PLANE, 5)
        val failure = runCatching { HumanAnimationTopology.build(open) }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
    }


    @Test
    fun sceneBuildReplacesCharacterMeshAndPersistsReboundRig() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "Topology Character")
        character.editableMesh = MeshSculpting.createFromPrimitive(GameObjectType.SPHERE, 8)

        val report = scene.buildHumanAnimationTopology(character.id)
        val restored = GameObjectScene(scene.document()).find(character.id)!!

        assertTrue(report.animationReady)
        assertEquals(report.vertexCount, restored.editableMesh!!.vertices.size)
        assertEquals(report.vertexCount, restored.autoRig!!.bindVertexCount)
        assertEquals(report.vertexCount, restored.autoRig!!.vertexWeights.size)
    }

    @Test
    fun severeDeformationAnalysisDetectsCollapsedAndInvertedSurfaceFaces() {
        val bind = MeshSculpting.createFromPrimitive(GameObjectType.SPHERE, 8)
        val center = Float3(0f, 0f, 0f)
        val collapsed = bind.copy(vertices = bind.vertices.map { center })
        val report = SkeletalDeformationCorrection.analyze(bind, collapsed)

        assertTrue(report.hasSevereDeformation)
        assertTrue(report.collapsedFaceCount > 0)
        assertTrue(report.severeVertexIndices.isNotEmpty())
        assertTrue(report.minimumEdgeRatio <= 0.0001f)
    }

    @Test
    fun poseAwareCorrectionPreservesMeshIdentityAndNormalizedInfluences() {
        val bind = MeshSculpting.createFromPrimitive(GameObjectType.SPHERE, 8)
        val rig = AutoRigging.generate(bind)
        val arm = rig.bones.indexOfFirst { it.name == "UpperArm_L" }
        val posed = AutoRigging.setBoneRotation(rig, arm, Float3(0f, 0f, 115f))
        val result = SkeletalDeformationCorrection.deformWithCorrection(bind, rig, posed)

        assertEquals(bind.vertices.size, result.mesh.vertices.size)
        assertEquals(bind.indices, result.mesh.indices)
        assertEquals(bind.vertices.size, result.rig.vertexWeights.size)
        assertTrue(result.rig.vertexWeights.all { weights ->
            weights.size in 1..4 && kotlin.math.abs(weights.sumOf { it.weight.toDouble() } - 1.0) < 0.002
        })
        assertTrue(result.mesh.vertices.all { it.x.isFinite() && it.y.isFinite() && it.z.isFinite() })
        assertTrue(result.after.severityScore <= result.before.severityScore + 1e-6f)
    }

    @Test
    fun topologySafetySettingsRejectInvalidLimits() {
        assertTrue(runCatching { HumanTopologySettings(maxVertices = 3) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { HumanTopologySettings(maxInfluences = 5) }.exceptionOrNull() is IllegalArgumentException)
    }
}
