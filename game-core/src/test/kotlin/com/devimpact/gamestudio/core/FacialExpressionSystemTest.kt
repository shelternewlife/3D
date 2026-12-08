package com.devimpact.gamestudio.core

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class FacialExpressionSystemTest {
    private fun generatedShapes(): FacialBlendShapeComponent {
        val skin = ProceduralCharacterGenerator.create().primitives.first { it.name == "skin" }
        val mesh = EditableMesh(
            vertices = skin.vertices.map { Float3(it.position.x, it.position.y, it.position.z) },
            indices = skin.indices,
            quadFaces = skin.quadFaces
        )
        return FacialBlendShapes.generate(mesh)
    }

    @Test
    fun everyPresetReferencesRealGeneratedTargets() {
        val shapes = generatedShapes()
        assertTrue(FacialExpressionSystem.expressionIds.size >= 20)
        FacialExpressionSystem.expressionIds.forEach { expression ->
            val weights = FacialExpressionSystem.weights(expression)
            assertTrue(weights.isNotEmpty(), expression)
            assertTrue(weights.keys.all { it in shapes.targetDeltas }, expression)
            assertTrue(weights.values.all { it in 0f..1f }, expression)
        }
    }

    @Test
    fun asymmetricPresetsDriveDifferentLeftAndRightTargets() {
        val left = FacialExpressionSystem.weights("smirk_left")
        val right = FacialExpressionSystem.weights("smirk_right")
        assertTrue((left["smile_left"] ?: 0f) > 0f)
        assertEquals(0f, left["smile_right"] ?: 0f)
        assertTrue((right["smile_right"] ?: 0f) > 0f)
        assertEquals(0f, right["smile_left"] ?: 0f)
    }

    @Test
    fun expressionIntensityAndTransitionBlendAreDeterministic() {
        val target = FacialExpressionSystem.weights("joy", 0.5f)
        assertEquals(0.5f, target["smile"]!!, 0.0001f)
        val mixed = FacialExpressionSystem.blend(
            mapOf("smile" to 1f, "frown" to 0.4f),
            mapOf("frown" to 1f, "jaw_open" to 0.8f),
            0.5f
        )
        assertEquals(0.5f, mixed["smile"]!!, 0.0001f)
        assertEquals(0.7f, mixed["frown"]!!, 0.0001f)
        assertEquals(0.4f, mixed["jaw_open"]!!, 0.0001f)
        assertThrows(IllegalArgumentException::class.java) {
            FacialExpressionSystem.weights("happy", 1.1f)
        }
        assertThrows(IllegalStateException::class.java) {
            FacialExpressionSystem.weights("not_an_expression")
        }
    }

    @Test
    fun presetExpressionDeformsRealVerticesAndPreservesTopology() {
        val skin = ProceduralCharacterGenerator.create().primitives.first { it.name == "skin" }
        val mesh = EditableMesh(
            vertices = skin.vertices.map { Float3(it.position.x, it.position.y, it.position.z) },
            indices = skin.indices,
            quadFaces = skin.quadFaces
        )
        val shapes = generatedShapes()
        val posed = FacialBlendShapes.deform(mesh, shapes.copy(weights = FacialExpressionSystem.weights("disgust")))
        assertEquals(mesh.indices, posed.indices)
        assertEquals(mesh.quadFaces, posed.quadFaces)
        assertTrue(mesh.vertices.indices.any { mesh.vertices[it] != posed.vertices[it] })
    }
}
