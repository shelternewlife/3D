package com.devimpact.gamestudio.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Small immutable vector used by the platform-independent 3D simulation core. */
data class Vec3(val x: Float = 0f, val y: Float = 0f, val z: Float = 0f) {
    operator fun plus(other: Vec3) = Vec3(x + other.x, y + other.y, z + other.z)
    operator fun minus(other: Vec3) = Vec3(x - other.x, y - other.y, z - other.z)
    operator fun times(scale: Float) = Vec3(x * scale, y * scale, z * scale)
    fun lerp(target: Vec3, amount: Float) = this + (target - this) * amount.coerceIn(0f, 1f)
}

enum class RenderQuality { HIGH, BALANCED, PERFORMANCE }
enum class CameraStyle { CINEMATIC, FOLLOW, FIXED }
enum class WorldEntityType { BARRIER, TRAIN, TUNNEL, COIN }

/** Render-independent camera data. Renderers translate this into their own view matrix. */
data class Camera3D(
    val position: Vec3,
    val target: Vec3,
    val fieldOfViewDegrees: Float = 58f,
    val nearPlane: Float = 0.1f,
    val farPlane: Float = 180f
) {
    init {
        require(fieldOfViewDegrees in 25f..110f)
        require(nearPlane > 0f && farPlane > nearPlane)
    }
}

data class EngineSettings(
    val laneCount: Int = 3,
    val laneWidth: Float = 2.5f,
    val startSpeed: Float = 8f,
    val maxSpeed: Float = 24f,
    val acceleration: Float = 0.22f,
    val quality: RenderQuality = RenderQuality.HIGH,
    val cameraStyle: CameraStyle = CameraStyle.CINEMATIC,
    val randomSeed: Long = 0x3D1L,
    val playerColor: Vec3 = Vec3(0.08f, 0.78f, 0.96f),
    val groundColor: Vec3 = Vec3(0.12f, 0.16f, 0.23f),
    val skyColor: Vec3 = Vec3(0.025f, 0.035f, 0.065f),
    val coinColor: Vec3 = Vec3(1f, 0.78f, 0.12f),
    val obstacleColor: Vec3 = Vec3(0.94f, 0.24f, 0.18f)
) {
    fun validate(): List<String> = buildList {
        if (laneCount !in 3..5) add("laneCount must be between 3 and 5.")
        if (!laneWidth.isFinite() || laneWidth !in 1.2f..5f) add("laneWidth must be between 1.2 and 5.")
        if (!startSpeed.isFinite() || startSpeed !in 2f..30f) add("startSpeed must be between 2 and 30.")
        if (!maxSpeed.isFinite() || maxSpeed < startSpeed || maxSpeed > 40f) add("maxSpeed must be between startSpeed and 40.")
        if (!acceleration.isFinite() || acceleration !in 0f..3f) add("acceleration must be between 0 and 3.")
        listOf(playerColor, groundColor, skyColor, coinColor, obstacleColor).forEachIndexed { index, color ->
            if (listOf(color.x, color.y, color.z).any { !it.isFinite() || it !in 0f..1f }) add("render color $index must contain normalized RGB values.")
        }
    }
}

data class PlayerSnapshot(
    val lane: Int,
    val position: Vec3,
    val verticalVelocity: Float,
    val isJumping: Boolean,
    val isSliding: Boolean
)

class PlayerController(
    private val laneCount: Int,
    private val laneWidth: Float,
    private val jumpVelocity: Float = 8.5f,
    private val gravity: Float = 22f
) {
    var lane: Int = laneCount / 2
        private set
    var height: Float = 0f
        private set
    private var verticalVelocity = 0f
    private var slideRemaining = 0f
    private var jumpRequested = false

    init {
        require(laneCount in 3..5)
        require(laneWidth > 0f)
    }

    fun moveLeft() { lane = (lane - 1).coerceAtLeast(0) }
    fun moveRight() { lane = (lane + 1).coerceAtMost(laneCount - 1) }
    fun jump() { if (height <= 0.001f) jumpRequested = true }
    fun slide(durationSeconds: Float = 0.65f) {
        if (durationSeconds.isFinite() && durationSeconds > 0f && height <= 0.1f) {
            slideRemaining = max(slideRemaining, durationSeconds.coerceAtMost(1.5f))
        }
    }

    fun update(deltaSeconds: Float): PlayerSnapshot {
        val dt = deltaSeconds.coerceIn(0f, 0.05f)
        if (jumpRequested && height <= 0.001f && slideRemaining <= 0f) {
            verticalVelocity = jumpVelocity
        }
        jumpRequested = false
        if (verticalVelocity != 0f || height > 0f) {
            verticalVelocity -= gravity * dt
            height = max(0f, height + verticalVelocity * dt)
            if (height == 0f) verticalVelocity = 0f
        }
        slideRemaining = max(0f, slideRemaining - dt)
        return snapshot()
    }

    fun snapshot(): PlayerSnapshot {
        val centerX = (lane - (laneCount - 1) / 2f) * laneWidth
        return PlayerSnapshot(lane, Vec3(centerX, height, 0f), verticalVelocity, height > 0.01f, slideRemaining > 0f)
    }

    fun reset() {
        lane = laneCount / 2
        height = 0f
        verticalVelocity = 0f
        slideRemaining = 0f
        jumpRequested = false
    }
}

data class WorldEntity(
    val id: Long,
    val type: WorldEntityType,
    val lane: Int,
    var z: Float,
    val width: Float,
    val height: Float,
    val depth: Float,
    var collected: Boolean = false
)

data class EngineSnapshot(
    val player: PlayerSnapshot,
    val camera: Camera3D,
    val entities: List<WorldEntity>,
    val distanceMeters: Float,
    val score: Int,
    val coins: Int,
    val speed: Float,
    val isGameOver: Boolean
)

/**
 * Shared deterministic endless-runner simulation.
 *
 * It contains no Android, OpenGL, desktop or UI dependencies. The Android renderer
 * consumes snapshots from this simulation, so JVM tests exercise the actual game rules
 * rather than a separate mock implementation.
 */
class EndlessRunnerEngine(val settings: EngineSettings = EngineSettings()) {
    private val player = PlayerController(settings.laneCount, settings.laneWidth)
    private val entities = mutableListOf<WorldEntity>()
    private var randomState = settings.randomSeed
    private var nextEntityId = 1L
    private var spawnDistance = 28f
    private var cameraPosition = Vec3(0f, 5.2f, 10.5f)
    private var currentCamera = Camera3D(cameraPosition, Vec3(0f, 1f, -8f), if (settings.cameraStyle == CameraStyle.CINEMATIC) 56f else 60f)
    private var elapsedSeconds = 0f

    var distanceMeters: Float = 0f
        private set
    var score: Int = 0
        private set
    var coins: Int = 0
        private set
    var speed: Float = settings.startSpeed
        private set
    var isGameOver: Boolean = false
        private set

    init {
        require(settings.validate().isEmpty()) { settings.validate().joinToString("\n") }
        repeat(6) { spawnPattern(42f + it * 18f) }
    }

    fun moveLeft() { if (!isGameOver) player.moveLeft() }
    fun moveRight() { if (!isGameOver) player.moveRight() }
    fun jump() { if (!isGameOver) player.jump() }
    fun slide() { if (!isGameOver) player.slide() }

    fun update(deltaSeconds: Float): EngineSnapshot {
        if (!isGameOver && deltaSeconds.isFinite() && deltaSeconds > 0f) {
            val dt = deltaSeconds.coerceAtMost(0.05f)
            elapsedSeconds += dt
            distanceMeters += speed * dt
            speed = min(settings.maxSpeed, speed + settings.acceleration * dt)
            val playerNow = player.update(dt)
            updateCamera(playerNow)
            entities.forEach { it.z += speed * dt }
            collectCoins(playerNow)
            detectCollisions(playerNow)
            score = distanceMeters.toInt() + coins * 25
            entities.removeAll { it.z > 12f || it.collected }
            while (distanceMeters >= spawnDistance) {
                spawnPattern()
                spawnDistance += 18f
            }
        }
        return snapshot()
    }

    fun snapshot(): EngineSnapshot {
        val p = player.snapshot()
        return EngineSnapshot(p, currentCamera, entities.map { it.copy() }, distanceMeters, score, coins, speed, isGameOver)
    }

    fun reset() {
        player.reset()
        entities.clear()
        randomState = settings.randomSeed
        nextEntityId = 1L
        spawnDistance = 28f
        cameraPosition = Vec3(0f, 5.2f, 10.5f)
        currentCamera = Camera3D(cameraPosition, Vec3(0f, 1f, -8f), if (settings.cameraStyle == CameraStyle.CINEMATIC) 56f else 60f)
        elapsedSeconds = 0f
        distanceMeters = 0f
        score = 0
        coins = 0
        speed = settings.startSpeed
        isGameOver = false
        repeat(6) { spawnPattern(42f + it * 18f) }
    }

    private fun updateCamera(p: PlayerSnapshot) {
        val style = settings.cameraStyle
        val cinematicWave = sin(elapsedSeconds * 0.42f) * 0.32f
        val targetPosition = when (style) {
            CameraStyle.CINEMATIC -> Vec3(p.position.x * 0.34f + cinematicWave, 5.0f + p.position.y * 0.12f, 10.8f)
            CameraStyle.FOLLOW -> Vec3(p.position.x * 0.55f, 4.2f + p.position.y * 0.1f, 8.2f)
            CameraStyle.FIXED -> Vec3(0f, 5.2f, 10.5f)
        }
        cameraPosition = cameraPosition.lerp(targetPosition, if (style == CameraStyle.CINEMATIC) 0.055f else 0.12f)
        val target = Vec3(p.position.x * 0.28f, 1.0f + p.position.y * 0.35f, -8f)
        currentCamera = Camera3D(cameraPosition, target, if (style == CameraStyle.CINEMATIC) 56f else 60f)
    }

    private fun spawnPattern(distanceAhead: Float = 42f) {
        val obstacleLane = nextRandom(settings.laneCount)
        val obstacleType = when (nextRandom(3)) {
            0 -> WorldEntityType.BARRIER
            1 -> WorldEntityType.TRAIN
            else -> WorldEntityType.TUNNEL
        }
        val obstacle = when (obstacleType) {
            WorldEntityType.BARRIER -> Triple(0.9f, 1.15f, 0.7f)
            WorldEntityType.TRAIN -> Triple(1.8f, 2.8f, 4.8f)
            WorldEntityType.TUNNEL -> Triple(1.9f, 1.2f, 1.5f)
            WorldEntityType.COIN -> Triple(0.45f, 0.45f, 0.25f)
        }
        entities += WorldEntity(nextEntityId++, obstacleType, obstacleLane, -distanceAhead, obstacle.first, obstacle.second, obstacle.third)
        val coinLane = if (nextRandom(4) == 0) (obstacleLane + 1) % settings.laneCount else obstacleLane
        repeat(4) { index ->
            entities += WorldEntity(nextEntityId++, WorldEntityType.COIN, coinLane, -distanceAhead + 7f - index * 2.2f, 0.45f, 0.45f, 0.25f)
        }
    }

    private fun collectCoins(p: PlayerSnapshot) {
        entities.filter { it.type == WorldEntityType.COIN && !it.collected }.forEach { coin ->
            if (coin.lane == p.lane && abs(coin.z) < 0.9f) {
                coin.collected = true
                coins += 1
                score += 25
            }
        }
    }

    private fun detectCollisions(p: PlayerSnapshot) {
        val collision = entities.firstOrNull { entity ->
            entity.type != WorldEntityType.COIN && !entity.collected &&
                entity.lane == p.lane && abs(entity.z) < (entity.depth * 0.5f + 0.4f) &&
                when (entity.type) {
                    WorldEntityType.BARRIER -> p.position.y < entity.height * 0.72f && !p.isSliding
                    WorldEntityType.TRAIN -> true
                    WorldEntityType.TUNNEL -> !p.isSliding
                    WorldEntityType.COIN -> false
                }
        }
        if (collision != null) isGameOver = true
    }

    private fun nextRandom(bound: Int): Int {
        randomState = randomState * 6364136223846793005L + 1442695040888963407L
        val positive = (randomState ushr 1).toInt() and Int.MAX_VALUE
        return positive % bound.coerceAtLeast(1)
    }
}
