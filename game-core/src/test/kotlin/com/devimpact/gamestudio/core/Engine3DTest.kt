package com.devimpact.gamestudio.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Engine3DTest {
    @Test fun playerLaneMovementIsBounded() {
        val player = PlayerController(laneCount = 3, laneWidth = 2.5f)
        repeat(8) { player.moveLeft() }
        assertEquals(0, player.snapshot().lane)
        repeat(8) { player.moveRight() }
        assertEquals(2, player.snapshot().lane)
    }

    @Test fun jumpUsesSharedPhysicsAndReturnsToGround() {
        val player = PlayerController(laneCount = 3, laneWidth = 2.5f)
        player.jump()
        val first = player.update(0.05f)
        assertTrue(first.isJumping)
        repeat(40) { player.update(0.05f) }
        assertEquals(0f, player.snapshot().position.y, 0.0001f)
        assertFalse(player.snapshot().isJumping)
    }

    @Test fun engineProducesWorldAndCinematicCameraSnapshots() {
        val engine = EndlessRunnerEngine(
            EngineSettings(quality = RenderQuality.HIGH, cameraStyle = CameraStyle.CINEMATIC)
        )
        val before = engine.snapshot()
        assertEquals(6 * 5, before.entities.size)
        assertEquals(56f, before.camera.fieldOfViewDegrees, 0.001f)
        assertTrue(before.camera.position.z > 0f)

        val after = engine.update(0.016f)
        assertTrue(after.distanceMeters > 0f)
        assertTrue(after.speed >= before.speed)
        assertFalse(after.isGameOver)
    }

    @Test fun engineClampsFrameDeltaAndResetsDeterministically() {
        val engine = EndlessRunnerEngine(EngineSettings(randomSeed = 77L))
        val initial = engine.snapshot().entities
        val first = engine.update(5f)
        assertEquals(0.4f, first.distanceMeters, 0.0001f)
        engine.reset()
        assertEquals(0f, engine.distanceMeters, 0.0001f)
        assertEquals(initial, engine.snapshot().entities)
    }

    @Test fun renderPaletteRejectsOutOfRangeChannels() {
        val settings = EngineSettings(playerColor = Vec3(1.2f, 0f, 0f))
        assertTrue(settings.validate().any { it.contains("render color") })
    }

    @Test fun invalidEngineSettingsAreRejected() {
        val errors = EngineSettings(laneCount = 2).validate()
        assertTrue(errors.any { it.contains("laneCount") })
        try {
            EndlessRunnerEngine(EngineSettings(laneCount = 2))
            throw AssertionError("Invalid engine settings were accepted")
        } catch (_: IllegalArgumentException) {
            // Expected validation boundary.
        }
    }
}
