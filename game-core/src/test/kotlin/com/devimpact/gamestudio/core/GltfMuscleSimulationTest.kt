package com.devimpact.gamestudio.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class GltfMuscleSimulationTest {
    @Test
    fun generatedGltfSkinIsDeformedAndOtherMaterialPrimitivesRemainUntouched() {
        val model = ProceduralCharacterGenerator.create()
        val bind = GltfMuscleSimulation.extractSkinMesh(model)
        val other = model.primitives.first { it.name != "skin" }
        val result = GltfMuscleSimulation.simulate(
            model = model,
            bindMesh = bind,
            activations = CharacterMuscleGroup.values().associateWith { 1f },
            settings = MuscleSimulationSettings(relaxationIterations = 2)
        )

        val changed = result.model.primitives.single { it.name == "skin" }
        assertTrue(result.report.affectedVertexCount > 0)
        assertTrue(result.report.topologyPreserved)
        assertEquals(bind.vertices.size, result.editableMesh.vertices.size)
        assertEquals(bind.indices, result.editableMesh.indices)
        assertTrue(changed.vertices.indices.any { index ->
            changed.vertices[index].position != model.primitives.single { it.name == "skin" }.vertices[index].position
        })
        assertEquals(other.vertices, result.model.primitives.single { it.name == other.name }.vertices)
    }

    @Test
    fun zeroActivationKeepsGeneratedSkinPositionsUnchanged() {
        val model = ProceduralCharacterGenerator.create()
        val result = GltfMuscleSimulation.simulate(
            model = model,
            activations = CharacterMuscleGroup.values().associateWith { 0f }
        )
        val before = model.primitives.single { it.name == "skin" }
        val after = result.model.primitives.single { it.name == "skin" }
        assertEquals(before.vertices.map { it.position }, after.vertices.map { it.position })
        assertEquals(0, result.report.affectedVertexCount)
    }
}
