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

    /**
     * Advances the shared simulation and returns the complete render snapshot as JSON.
     * The native SceneKit render loop can call this once per frame without duplicating game rules.
     */
    fun updateRunnerSnapshotJson(engine: EndlessRunnerEngine, deltaSeconds: Float): String {
        val snapshot = engine.update(deltaSeconds)
        val laneWidth = engine.settings.laneWidth
        val laneCount = engine.settings.laneCount
        val playerX = (snapshot.player.lane - (laneCount - 1) / 2f) * laneWidth
        return buildString {
            append("{\"player\":{")
            append("\"lane\":").append(snapshot.player.lane).append(',')
            append("\"position\":[")
            appendJsonFloat(playerX).append(',')
            appendJsonFloat(snapshot.player.position.y).append(',')
            appendJsonFloat(snapshot.player.position.z).append("],")
            append("\"jumping\":").append(snapshot.player.isJumping).append(',')
            append("\"sliding\":").append(snapshot.player.isSliding).append("},")
            append("\"camera\":{")
            append("\"position\":")
            appendJsonVector(snapshot.camera.position)
            append(",\"target\":")
            appendJsonVector(snapshot.camera.target)
            append(",\"fieldOfView\":")
            appendJsonFloat(snapshot.camera.fieldOfViewDegrees)
            append("},\"entities\":[")
            snapshot.entities.forEachIndexed { index, entity ->
                if (index > 0) append(',')
                append("{\"id\":").append(entity.id).append(',')
                append("\"type\":\"").append(entity.type.name.lowercase()).append("\",")
                append("\"laneX\":")
                appendJsonFloat((entity.lane - (laneCount - 1) / 2f) * laneWidth)
                append(",\"z\":")
                appendJsonFloat(entity.z)
                append(",\"width\":")
                appendJsonFloat(entity.width)
                append(",\"height\":")
                appendJsonFloat(entity.height)
                append(",\"depth\":")
                appendJsonFloat(entity.depth)
                append('}')
            }
            append("],\"score\":").append(snapshot.score)
            append(",\"coins\":").append(snapshot.coins)
            append(",\"speed\":")
            appendJsonFloat(snapshot.speed)
            append(",\"gameOver\":").append(snapshot.isGameOver)
            append('}')
        }
    }

    private fun StringBuilder.appendJsonVector(value: com.devimpact.gamestudio.core.Vec3) {
        append('[')
        appendJsonFloat(value.x).append(',')
        appendJsonFloat(value.y).append(',')
        appendJsonFloat(value.z).append(']')
    }

    private fun StringBuilder.appendJsonFloat(value: Float) {
        require(value.isFinite()) { "Engine snapshots cannot contain non-finite render values." }
        append(value)
    }
}


/**
 * Stable, zero-argument Swift-facing session that owns the authoritative shared runner.
 * The Xcode host calls this API instead of reimplementing game rules in Swift.
 */
class IosGameSession {
    private val engine = EndlessRunnerEngine()
    private val bridge = IosSceneBridge()

    fun applyAction(action: String) {
        bridge.applyRunnerAction(engine, action)
    }

    fun updateSnapshotJson(deltaSeconds: Float): String =
        bridge.updateRunnerSnapshotJson(engine, deltaSeconds)
}
