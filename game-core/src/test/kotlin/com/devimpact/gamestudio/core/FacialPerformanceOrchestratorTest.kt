package com.devimpact.gamestudio.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FacialPerformanceOrchestratorTest {
    @Test fun opposingMouthCornersAreNormalizedAndReported() {
        val result = FacialPerformanceOrchestrator.resolve(
            listOf(
                FacialMotionLayer("smile", 20, mapOf("mouth_corner_angle" to 0.8f)),
                FacialMotionLayer("frown", 20, mapOf("mouth_corner_drop" to 0.8f))
            )
        )
        assertEquals(0.5f, result.weights.getValue("mouth_corner_angle"), 0.0001f)
        assertEquals(0.5f, result.weights.getValue("mouth_corner_drop"), 0.0001f)
        assertEquals(1, result.conflicts.size)
        assertEquals(FacialConflictRegion.MOUTH, result.conflicts.single().region)
        assertEquals(FacialConflictPolicy.NORMALIZED_BLEND, result.conflicts.single().policy)
    }

    @Test fun eyeClosureReducesOpeningWithoutRemovingIndependentTargets() {
        val result = FacialPerformanceOrchestrator.resolve(
            listOf(
                FacialMotionLayer("blink", 40, mapOf("eye_blink" to 0.75f)),
                FacialMotionLayer("surprise", 20, mapOf("eyelid_opening" to 0.8f, "brow_height" to 0.4f))
            )
        )
        assertEquals(0.75f, result.weights.getValue("eye_blink"), 0.0001f)
        assertEquals(0.2f, result.weights.getValue("eyelid_opening"), 0.0001f)
        assertEquals(0.4f, result.weights.getValue("brow_height"), 0.0001f)
        assertEquals(FacialConflictPolicy.CLOSURE_DOMINATES, result.conflicts.single().policy)
    }

    @Test fun disabledLayersAreIgnoredAndLayerOrderDoesNotChangeTheResult() {
        val layers = listOf(
            FacialMotionLayer("authored", 0, mapOf("jaw_width" to 0.2f)),
            FacialMotionLayer("expression", 20, mapOf("mouth_corner_angle" to 0.3f)),
            FacialMotionLayer("disabled", 100, mapOf("mouth_corner_drop" to 1f), enabled = false)
        )
        val first = FacialPerformanceOrchestrator.resolve(layers)
        val second = FacialPerformanceOrchestrator.resolve(layers.reversed())
        assertEquals(first.weights, second.weights)
        assertFalse("mouth_corner_drop" in first.weights)
        assertEquals(listOf("authored", "expression"), first.contributingSources)
    }

    @Test fun rejectsUnknownMorphTargetsAtTheLayerBoundary() {
        try {
            FacialPerformanceOrchestrator.resolve(
                listOf(FacialMotionLayer("invalid", 0, mapOf("not_a_morph_target" to 0.5f)))
            )
            throw AssertionError("Expected an unknown target to be rejected.")
        } catch (_: IllegalArgumentException) {
            assertTrue(true)
        }
    }
    @Test fun higherPriorityMouthActionWinsWithoutErasingTheLowerPriorityAction() {
        val result = FacialPerformanceOrchestrator.resolve(
            listOf(
                FacialMotionLayer("frown", 10, mapOf("mouth_corner_drop" to 0.8f)),
                FacialMotionLayer("user-smile", 100, mapOf("mouth_corner_angle" to 0.7f))
            )
        )
        assertEquals(0.7f, result.weights.getValue("mouth_corner_angle"), 0.0001f)
        assertEquals(0.3f, result.weights.getValue("mouth_corner_drop"), 0.0001f)
        assertEquals(FacialConflictPolicy.PRIORITY_OVERRIDE, result.conflicts.single().policy)
    }

    @Test fun editableBlendShapeSmileAndFrownAreArbitrated() {
        val result = FacialPerformanceOrchestrator.resolve(
            listOf(
                FacialMotionLayer("expression", 20, mapOf("smile" to 0.8f, "cheek_raise_left" to 0.3f)),
                FacialMotionLayer("manual", 20, mapOf("frown" to 0.8f))
            ),
            FacialBlendShapes.expressionIds.toSet()
        )
        assertEquals(0.5f, result.weights.getValue("smile"), 0.0001f)
        assertEquals(0.5f, result.weights.getValue("frown"), 0.0001f)
        assertEquals(0.3f, result.weights.getValue("cheek_raise_left"), 0.0001f)
        assertEquals(FacialConflictRegion.MOUTH, result.conflicts.single().region)
    }

    @Test fun editableBlendShapeBlinkDominatesEyeWidenPerSide() {
        val result = FacialPerformanceOrchestrator.resolve(
            listOf(
                FacialMotionLayer("blink", 30, mapOf("blink_left" to 0.75f)),
                FacialMotionLayer("surprise", 20, mapOf("eye_wide_left" to 0.8f, "eye_wide_right" to 0.6f))
            ),
            FacialBlendShapes.expressionIds.toSet()
        )
        assertEquals(0.2f, result.weights.getValue("eye_wide_left"), 0.0001f)
        assertEquals(0.6f, result.weights.getValue("eye_wide_right"), 0.0001f)
        assertEquals(1, result.conflicts.size)
        assertEquals(FacialConflictPolicy.CLOSURE_DOMINATES, result.conflicts.single().policy)
    }
}
