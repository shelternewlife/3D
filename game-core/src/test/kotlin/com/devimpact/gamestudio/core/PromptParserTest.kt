package com.devimpact.gamestudio.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptParserTest {
    @Test fun parsesThemeAndObstacles() {
        val spec = PromptParser.parse("A futuristic runner with trains and barriers")
        assertEquals(EnvironmentTheme.FUTURISTIC, spec.theme)
        assertTrue(spec.obstacles.contains("train"))
        assertTrue(spec.obstacles.contains("barrier"))
    }

    @Test fun validatesLaneBoundsAndMovement() {
        val state = RunnerState()
        state.moveLeft(3)
        state.moveLeft(3)
        state.moveLeft(3)
        assertEquals(0, state.lane)
        state.moveRight(3)
        assertEquals(1, state.lane)
    }

    @Test fun serializesPromptIntoProjectJson() {
        val json = PromptParser.parse("مدينة مستقبلية بثلاثة مسارات").toJson()
        assertTrue(json.contains("\"schemaVersion\": 1"))
        assertTrue(json.contains("\"laneCount\": 3"))
    }
}
