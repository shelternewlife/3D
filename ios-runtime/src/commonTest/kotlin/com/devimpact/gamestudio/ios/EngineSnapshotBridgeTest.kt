package com.devimpact.gamestudio.ios

import com.devimpact.gamestudio.core.EndlessRunnerEngine
import kotlin.test.Test
import kotlin.test.assertTrue

class EngineSnapshotBridgeTest {
    @Test fun runnerFrameExportsLivePlayerCameraAndWorldEntities() {
        val engine = EndlessRunnerEngine()
        engine.moveLeft()
        val json = IosSceneBridge().updateRunnerSnapshotJson(engine, 1f / 30f)

        assertTrue(json.contains("\"player\""))
        assertTrue(json.contains("\"camera\""))
        assertTrue(json.contains("\"entities\""))
        assertTrue(json.contains("\"laneX\""))
        assertTrue(json.contains("\"score\":"))
        assertTrue(json.contains("\"coins\":"))
        assertTrue(json.contains("\"speed\":"))
        assertTrue(json.contains("\"gameOver\":"))
    }
}
