package com.devimpact.gamestudio.ios

import com.devimpact.gamestudio.core.EndlessRunnerEngine
import com.devimpact.gamestudio.core.EngineSnapshot
import com.devimpact.gamestudio.core.Scene3D
import com.devimpact.gamestudio.core.exportNativeManifestJson

/**
 * Objective-C/Swift-friendly entry point for the iOS host.
 * The exact same Scene3D and EndlessRunnerEngine classes are used by common/JVM consumers.
 */
class IosSceneBridge {
    fun exportSceneManifest(scene: Scene3D): String = scene.exportNativeManifestJson()

    fun applyRunnerAction(engine: EndlessRunnerEngine, action: String) {
        when (action) {
            "moveLeft" -> engine.moveLeft()
            "moveRight" -> engine.moveRight()
            "jump" -> engine.jump()
            "slide" -> engine.slide()
        }
    }

    fun updateRunner(engine: EndlessRunnerEngine, deltaSeconds: Float): EngineSnapshot =
        engine.update(deltaSeconds)
}
