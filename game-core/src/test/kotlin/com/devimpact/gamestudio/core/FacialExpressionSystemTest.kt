package com.devimpact.gamestudio.core

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class FacialExpressionSystemTest {
    private fun generatedShapes(): FacialBlendShapeComponent {
        val skin = ProceduralCharacterGenerator.create().primitives.first { it.name == "skin" }
        val mesh = EditableMesh(
            vertices = skin.vertices.map { Float3(it.position.x, it.position.y, it.position.z) },
            indices = skin.indices.toList(),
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
    fun independentEyeGazeAndEyelidTargetsAreGeneratedAndDeformVertices() {
        val skin = ProceduralCharacterGenerator.create().primitives.first { it.name == "skin" }
        val mesh = EditableMesh(
            vertices = skin.vertices.map { Float3(it.position.x, it.position.y, it.position.z) },
            indices = skin.indices.toList(),
            quadFaces = skin.quadFaces
        )
        val shapes = FacialBlendShapes.generate(mesh)
        val required = listOf(
            "left_eye_look_left", "left_eye_look_right", "left_eye_look_up", "left_eye_look_down",
            "right_eye_look_left", "right_eye_look_right", "right_eye_look_up", "right_eye_look_down",
            "upper_lid_left", "lower_lid_left", "upper_lid_right", "lower_lid_right"
        )
        assertTrue(required.all { it in shapes.targetDeltas })
        required.forEach { target ->
            val posed = FacialBlendShapes.deform(mesh, shapes.copy(weights = mapOf(target to 1f)))
            assertTrue(mesh.vertices.indices.any { mesh.vertices[it] != posed.vertices[it] }, target)
            assertEquals(mesh.indices, posed.indices)
        }
    }

    @Test
    fun coordinatedGazeCanBeCombinedWithBlinkAndExpressions() {
        val skin = ProceduralCharacterGenerator.create().primitives.first { it.name == "skin" }
        val mesh = EditableMesh(
            vertices = skin.vertices.map { Float3(it.position.x, it.position.y, it.position.z) },
            indices = skin.indices.toList(),
            quadFaces = skin.quadFaces
        )
        val shapes = FacialBlendShapes.generate(mesh)
        val combined = shapes.copy(weights = mapOf(
            "left_eye_look_up" to 0.7f,
            "upper_lid_left" to 0.3f,
            "blink_right" to 0.8f,
            "lower_lid_right" to 0.4f,
            "smile" to 0.5f
        ))
        val posed = FacialBlendShapes.deform(mesh, combined)
        assertTrue(mesh.vertices.indices.any { mesh.vertices[it] != posed.vertices[it] })
        assertEquals(mesh.indices, posed.indices)
    }

    @Test
    fun presetExpressionDeformsRealVerticesAndPreservesTopology() {
        val skin = ProceduralCharacterGenerator.create().primitives.first { it.name == "skin" }
        val mesh = EditableMesh(
            vertices = skin.vertices.map { Float3(it.position.x, it.position.y, it.position.z) },
            indices = skin.indices.toList(),
            quadFaces = skin.quadFaces
        )
        val shapes = generatedShapes()
        val posed = FacialBlendShapes.deform(mesh, shapes.copy(weights = FacialExpressionSystem.weights("disgust")))
        assertEquals(mesh.indices, posed.indices)
        assertEquals(mesh.quadFaces, posed.quadFaces)
        assertTrue(mesh.vertices.indices.any { mesh.vertices[it] != posed.vertices[it] })
    }
}
