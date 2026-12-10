package com.devimpact.gamestudio.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FacialPerformanceEngineTest {
    @Test fun happyExpressionResolvesToRealMorphTargets() {
        val weights = FacialPerformanceEngine.resolve(
            FacialPerformanceFrame(expression = FacialExpression.HAPPY, expressionWeight = 0.5f)
        )
        assertEquals(0.425f, weights.getValue("mouth_corner_angle"), 0.0001f)
        assertEquals(0.125f, weights.getValue("cheek_fullness"), 0.0001f)
    }

    @Test fun visemeAndExpressionBlendWithoutDiscardingAuthoredShape() {
        val weights = FacialPerformanceEngine.resolve(
            FacialPerformanceFrame(
                expression = FacialExpression.HAPPY,
                expressionWeight = 0.5f,
                viseme = FacialViseme.AA,
                visemeWeight = 0.5f
            ),
            authoredWeights = mapOf("jaw_width" to 0.3f)
        )
        assertEquals(0.3f, weights.getValue("jaw_width"), 0.0001f)
        assertEquals(0.325f, weights.getValue("mouth_width"), 0.0001f)
        assertTrue(weights.getValue("mouth_corner_angle") > 0f)
    }

    @Test fun asymmetricBlinkAndBrowControlsAreResolved() {
        val weights = FacialPerformanceEngine.resolve(
            FacialPerformanceFrame(leftBlink = 1f, rightBrowRaise = 0.7f)
        )
        assertEquals(0.9f, weights.getValue("eyelid_opening"), 0.0001f)
        assertEquals(0.7f, weights.getValue("right_brow_height"), 0.0001f)
        assertTrue("left_brow_height" !in weights)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsOutOfRangePerformanceInput() {
        FacialPerformanceFrame(leftBlink = 1.1f)
    }
}
