package com.devimpact.gamestudio.core

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class FacialLandmarkAndMuscleEngineTest {
    private fun mesh(): EditableMesh {
        val primitive = ProceduralCharacterGenerator.create().primitives.first { it.name == "skin" }
        return EditableMesh(
            vertices = primitive.vertices.map { Float3(it.position.x, it.position.y, it.position.z) },
            indices = primitive.indices.toList(),
            quadFaces = primitive.quadFaces
        )
    }

    @Test
    fun landmarkAttachmentsResolveAndPersistAgainstExactMeshTopology() {
        val mesh = mesh()
        val landmark = FacialLandmarkAuthoring.placeAtVertex(mesh, "pronasale", "Pronasale", "nose", 0)
        val set = FacialLandmarkAuthoring.addLandmark(mesh, null, landmark)
        assertEquals(mesh.vertices[0], set.landmarks.single().attachment.resolve(mesh))
        assertTrue(FacialLandmarkAuthoring.validate(mesh, set).isEmpty())
        assertTrue(FacialLandmarkAuthoring.validate(mesh.copy(vertices = mesh.vertices.dropLast(1)), set).isNotEmpty())
    }

    @Test
    fun mirroredLandmarkUsesNearestVertexOnOppositeSide() {
        val mesh = mesh()
        val sourceIndex = mesh.vertices.indices.maxBy { mesh.vertices[it].x }
        val source = FacialLandmarkAuthoring.placeAtVertex(mesh, "alare_left", "Alare", "nose", sourceIndex)
        val set = FacialLandmarkAuthoring.addLandmark(mesh, null, source)
        val mirrored = FacialLandmarkAuthoring.mirror(mesh, set, "alare_left", "alare_right")
        assertEquals(2, mirrored.landmarks.size)
        assertTrue(mirrored.landmarks.last().localPosition.x <= mirrored.landmarks.first().localPosition.x + 1e-4f)
    }

    @Test
    fun regionsAllowWeightedOverlappingMembershipAndRejectMissingLandmarks() {
        val mesh = mesh()
        val a = FacialLandmarkAuthoring.placeAtVertex(mesh, "cheek_left", "Left cheek", "cheek", 0)
        val b = FacialLandmarkAuthoring.placeAtVertex(mesh, "zygoma_left", "Left zygoma", "cheek", 1)
        var set = FacialLandmarkAuthoring.addLandmark(mesh, null, a)
        set = FacialLandmarkAuthoring.addLandmark(mesh, set, b)
        set = FacialLandmarkAuthoring.defineRegion(mesh, set, "cheek", "Cheek", setOf(a.id), mapOf(0 to 0.7f, 1 to 0.2f))
        set = FacialLandmarkAuthoring.defineRegion(mesh, set, "zygoma", "Zygomatic", setOf(b.id), mapOf(0 to 0.3f, 1 to 1f))
        assertEquals(0.7f, set.regions.first { it.id == "cheek" }.vertexWeights[0])
        assertEquals(0.3f, set.regions.first { it.id == "zygoma" }.vertexWeights[0])
        assertTrue(FacialLandmarkAuthoring.validate(mesh, set).isEmpty())
    }

    @Test
    fun authoredMuscleActivationProducesLocalizedGeometryAndAntagonistResolution() {
        val mesh = mesh()
        val muscle = FacialMuscleDefinition(
            id = "zygomaticus_major_left", anatomicalName = "Zygomaticus Major",
            group = "mouth", side = "left", origin = mesh.vertices[0], insertion = mesh.vertices[4],
            influenceRadius = 0.25f, maximumDisplacement = 0.04f,
            antagonistIds = setOf("depressor_anguli_oris_left")
        )
        val antagonist = FacialMuscleDefinition(
            id = "depressor_anguli_oris_left", anatomicalName = "Depressor Anguli Oris",
            group = "mouth", side = "left", origin = mesh.vertices[4], insertion = mesh.vertices[0],
            influenceRadius = 0.25f, maximumDisplacement = 0.03f
        )
        val state = FacialMuscleState(listOf(muscle, antagonist))
        val active = FacialMuscleEngine.setActivation(state, muscle.id, 0.65f)
        assertEquals(0.65f, active.activations[muscle.id])
        assertEquals(0.35f, active.activations[antagonist.id])
        val deformed = FacialMuscleEngine.deform(mesh, active)
        assertEquals(mesh.indices, deformed.indices)
        assertEquals(mesh.quadFaces, deformed.quadFaces)
        assertTrue(mesh.vertices.indices.any { mesh.vertices[it] != deformed.vertices[it] })
    }

    @Test
    fun expressionRequiresAllReferencedMusclesAndBlendsActivation() {
        val muscles = listOf("zygomaticus_major_left", "zygomaticus_major_right", "orbicularis_oculi_left", "orbicularis_oculi_right").map {
            FacialMuscleDefinition(it, it, "face", if (it.endsWith("left")) "left" else "right",
                Float3(0f, 1f, 0f), Float3(0f, 0f, 0f), 0.2f, 0.02f)
        }
        val expression = FacialMuscleEngine.applyExpression(FacialMuscleState(muscles), "smile", 0.5f)
        assertEquals(0.4f, expression.activations["zygomaticus_major_left"])
        assertEquals(0.09f, expression.activations["orbicularis_oculi_right"])
    }
}
