package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

@Serializable
enum class DefenseSensorKind { RADAR, MOTION, THERMAL }

@Serializable
enum class SensorAlertLevel { CLEAR, WATCH, WARNING, CRITICAL }

@Serializable
enum class SensorEventType { TARGET_DETECTED, TARGET_LOST, ALERT_RAISED, ALERT_CLEARED }

@Serializable
enum class SensorTrackState { TRACKED, STALE, LOST }

@Serializable
data class DefenseSensorConfig(
    val id: String,
    val name: String = "Defense Sensor",
    val teamId: String,
    val position: Float3 = Float3(),
    val kind: DefenseSensorKind = DefenseSensorKind.RADAR,
    val maximumRange: Float = 250f,
    val scanArcDegrees: Float = 360f,
    val elevationArcDegrees: Float = 90f,
    val rotationSpeedDegrees: Float = 90f,
    val minimumSignature: Float = 0.15f,
    val detectionThreshold: Float = 0.25f,
    val staleAfterSeconds: Float = 2f,
    val lostAfterSeconds: Float = 8f
) {
    init {
        require(id.isNotBlank() && name.isNotBlank() && teamId.isNotBlank())
        require(listOf(position.x, position.y, position.z).all { it.isFinite() })
        require(maximumRange.isFinite() && maximumRange in 5f..5000f)
        require(scanArcDegrees.isFinite() && scanArcDegrees in 10f..360f)
        require(elevationArcDegrees.isFinite() && elevationArcDegrees in 5f..180f)
        require(rotationSpeedDegrees.isFinite() && rotationSpeedDegrees in 1f..720f)
        require(minimumSignature.isFinite() && minimumSignature in 0f..1f)
        require(detectionThreshold.isFinite() && detectionThreshold in 0f..1f)
        require(staleAfterSeconds.isFinite() && staleAfterSeconds > 0f)
        require(lostAfterSeconds.isFinite() && lostAfterSeconds > staleAfterSeconds)
    }
}

@Serializable
data class SensorTrack(
    val targetId: String,
    val teamId: String,
    val position: Float3,
    val velocity: Float3,
    val distance: Float,
    val confidence: Float,
    val lastDetectedSeconds: Float,
    val state: SensorTrackState = SensorTrackState.TRACKED
) {
    init {
        require(targetId.isNotBlank() && teamId.isNotBlank())
        require(distance.isFinite() && distance >= 0f)
        require(confidence.isFinite() && confidence in 0f..1f)
        require(lastDetectedSeconds.isFinite() && lastDetectedSeconds >= 0f)
    }
}

@Serializable
data class DefenseSensor(
    val id: String,
    val name: String,
    val teamId: String,
    val kind: DefenseSensorKind,
    val rootObjectId: String,
    val scannerObjectId: String,
    val alarmLightObjectId: String,
    val maximumRange: Float,
    val scanArcDegrees: Float,
    val elevationArcDegrees: Float,
    val rotationSpeedDegrees: Float,
    val minimumSignature: Float,
    val detectionThreshold: Float,
    val staleAfterSeconds: Float,
    val lostAfterSeconds: Float,
    val elapsedSeconds: Float = 0f,
    val sweepDegrees: Float = 0f,
    val alertLevel: SensorAlertLevel = SensorAlertLevel.CLEAR,
    val enabled: Boolean = true
)

@Serializable
data class DefenseSensorRuntime(
    val sensor: DefenseSensor,
    val tracks: Map<String, SensorTrack> = emptyMap(),
    val previousPositions: Map<String, Float3> = emptyMap()
)

@Serializable
data class SensorEvent(
    val type: SensorEventType,
    val sensorId: String,
    val targetId: String? = null,
    val alertLevel: SensorAlertLevel = SensorAlertLevel.CLEAR,
    val message: String = ""
)

data class DefenseSensorUpdate(
    val runtime: DefenseSensorRuntime,
    val events: List<SensorEvent>,
    val detectedTargets: List<SensorTrack>
)

/**
 * Functional scene-backed sensing and warning system.
 * Detection uses team hostility, range, scan/elevation arcs, target signature,
 * target movement/heat proxies and collider-based line-of-sight obstruction.
 */
object DefenseSensorSystem {
    fun install(scene: GameObjectScene, teams: TeamSystem, config: DefenseSensorConfig): DefenseSensorRuntime {
        require(teams.team(config.teamId) != null) { "Sensor team does not exist." }
        require(scene.all().none { it.name == config.name }) { "A scene object with this sensor name already exists." }

        val root = scene.create(GameObjectType.EMPTY_PARENT, config.name)
        root.transform = ObjectTransform(position = config.position)
        root.fieldSignal = FieldSignalComponent(FieldSignalKind.RADAR, frequencyMHz = 3500f,
            transmitPower = 15f, effectiveRange = config.maximumRange, bandwidthMHz = 20f)

        val mast = scene.create(GameObjectType.CYLINDER, "${config.id}-mast", root.id)
        mast.transform = ObjectTransform(position = Float3(0f, 1.3f, 0f), scale = Float3(0.16f, 1.3f, 0.16f))
        mast.material = MaterialComponent(Float3(0.22f, 0.27f, 0.3f), 0.45f, 0.65f)
        mast.collider = ColliderComponent(ColliderShape.CAPSULE, radius = 0.16f, height = 2.6f)

        val scanner = scene.create(GameObjectType.EMPTY_PARENT, "${config.id}-scanner", root.id)
        scanner.transform = ObjectTransform(position = Float3(0f, 2.55f, 0f))
        val dish = scene.create(GameObjectType.CYLINDER, "${config.id}-dish", scanner.id)
        dish.transform = ObjectTransform(position = Float3(0f, 0f, 0f),
            rotationDegrees = Float3(90f, 0f, 0f), scale = Float3(0.95f, 0.12f, 0.95f))
        dish.material = MaterialComponent(Float3(0.18f, 0.38f, 0.42f), 0.55f, 0.35f)
        dish.collider = ColliderComponent(ColliderShape.BOX, radius = 0.95f, height = 0.24f)

        val alarm = scene.create(GameObjectType.LIGHT, "${config.id}-alarm", root.id)
        alarm.transform = ObjectTransform(position = Float3(0f, 2.9f, 0f))
        alarm.light = LightComponent(kind = "POINT", color = Float3(0.1f, 1f, 0.2f),
            intensity = 0f, range = 18f, enabled = false)

        teams.assign(scene, root.id, config.teamId)
        return DefenseSensorRuntime(DefenseSensor(config.id, config.name, config.teamId, config.kind,
            root.id, scanner.id, alarm.id, config.maximumRange, config.scanArcDegrees,
            config.elevationArcDegrees, config.rotationSpeedDegrees, config.minimumSignature,
            config.detectionThreshold, config.staleAfterSeconds, config.lostAfterSeconds))
    }

    fun update(
        scene: GameObjectScene,
        teams: TeamSystem,
        runtime: DefenseSensorRuntime,
        deltaSeconds: Float
    ): DefenseSensorUpdate {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..1f)
        var sensor = runtime.sensor
        if (!sensor.enabled || scene.find(sensor.rootObjectId)?.active != true) {
            val disabled = runtime.copy(sensor = sensor.copy(alertLevel = SensorAlertLevel.CLEAR))
            return DefenseSensorUpdate(disabled, emptyList(), emptyList())
        }
        val elapsed = sensor.elapsedSeconds + deltaSeconds
        val sweep = (sensor.sweepDegrees + sensor.rotationSpeedDegrees * deltaSeconds) % 360f
        scene.find(sensor.scannerObjectId)?.let { scanner ->
            scanner.transform = scanner.transform.copy(rotationDegrees =
                scanner.transform.rotationDegrees.copy(y = sweep))
        }

        val sensorObject = scene.find(sensor.rootObjectId) ?: return DefenseSensorUpdate(runtime, emptyList(), emptyList())
        val origin = sensorObject.transform.position
        val tracks = runtime.tracks.toMutableMap()
        val positions = runtime.previousPositions.toMutableMap()
        val events = mutableListOf<SensorEvent>()
        val detected = mutableListOf<SensorTrack>()

        scene.all().forEach { target ->
            if (!target.active || target.id == sensor.rootObjectId || isDescendant(scene, target.id, sensor.rootObjectId)) return@forEach
            if (!teams.areHostile(sensor.rootObjectId, target.id)) return@forEach
            val targetPosition = target.transform.position
            val dx = targetPosition.x - origin.x
            val dy = targetPosition.y - (origin.y + 2.4f)
            val dz = targetPosition.z - origin.z
            val distance = sqrt(dx * dx + dy * dy + dz * dz)
            if (!distance.isFinite() || distance <= 0.001f || distance > sensor.maximumRange) return@forEach
            val bearing = Math.toDegrees(atan2(dx.toDouble(), dz.toDouble())).toFloat()
            val relativeBearing = normalizeAngle(bearing - sweep)
            val elevation = Math.toDegrees(atan2(dy.toDouble(), sqrt(dx * dx + dz * dz).toDouble())).toFloat()
            if (sensor.scanArcDegrees < 359.9f && abs(relativeBearing) > sensor.scanArcDegrees * 0.5f) return@forEach
            if (abs(elevation) > sensor.elevationArcDegrees * 0.5f) return@forEach
            if (isOccluded(scene, sensor.rootObjectId, origin.copy(y = origin.y + 2.4f), targetPosition)) return@forEach

            val previous = positions[target.id]
            val velocity = if (previous == null || deltaSeconds <= 0f) Float3() else Float3(
                (targetPosition.x - previous.x) / deltaSeconds,
                (targetPosition.y - previous.y) / deltaSeconds,
                (targetPosition.z - previous.z) / deltaSeconds
            )
            val signature = signature(target, sensor.kind, velocity)
            val confidence = (signature * (1f - distance / sensor.maximumRange * 0.35f)).coerceIn(0f, 1f)
            if (signature < sensor.minimumSignature || confidence < sensor.detectionThreshold) return@forEach

            val old = tracks[target.id]
            val track = SensorTrack(target.id, teams.teamOf(target.id)?.id ?: return@forEach,
                targetPosition, velocity, distance, confidence, elapsed, SensorTrackState.TRACKED)
            tracks[target.id] = track
            positions[target.id] = targetPosition
            detected += track
            if (old == null || old.state == SensorTrackState.LOST) {
                events += SensorEvent(SensorEventType.TARGET_DETECTED, sensor.id, target.id,
                    message = "Hostile target detected by ${sensor.kind.name.lowercase()} sensor.")
            }
        }

        val trackedIds = detected.map { it.targetId }.toSet()
        tracks.toMap().forEach { (targetId, track) ->
            if (targetId in trackedIds) return@forEach
            val age = elapsed - track.lastDetectedSeconds
            val state = when {
                age >= sensor.lostAfterSeconds -> SensorTrackState.LOST
                age >= sensor.staleAfterSeconds -> SensorTrackState.STALE
                else -> track.state
            }
            if (state != track.state) {
                tracks[targetId] = track.copy(state = state, confidence = (track.confidence * 0.75f).coerceIn(0f, 1f))
                if (state == SensorTrackState.LOST) {
                    events += SensorEvent(SensorEventType.TARGET_LOST, sensor.id, targetId,
                        message = "Sensor track expired.")
                }
            }
        }

        val liveThreats = tracks.values.filter { it.state != SensorTrackState.LOST }
        val alert = when {
            liveThreats.any { it.distance < sensor.maximumRange * 0.15f } -> SensorAlertLevel.CRITICAL
            liveThreats.size >= 4 -> SensorAlertLevel.WARNING
            liveThreats.isNotEmpty() -> SensorAlertLevel.WATCH
            else -> SensorAlertLevel.CLEAR
        }
        if (alert != sensor.alertLevel) {
            events += SensorEvent(if (alert == SensorAlertLevel.CLEAR) SensorEventType.ALERT_CLEARED
                else SensorEventType.ALERT_RAISED, sensor.id, alertLevel = alert,
                message = "Defense sensor alert: ${alert.name}.")
        }
        sensor = sensor.copy(elapsedSeconds = elapsed, sweepDegrees = sweep, alertLevel = alert)
        scene.find(sensor.alarmLightObjectId)?.let { lightObject ->
            val light = lightObject.light ?: LightComponent()
            val color = when (alert) {
                SensorAlertLevel.CLEAR -> Float3(0.1f, 1f, 0.2f)
                SensorAlertLevel.WATCH -> Float3(1f, 0.75f, 0.05f)
                SensorAlertLevel.WARNING -> Float3(1f, 0.25f, 0.02f)
                SensorAlertLevel.CRITICAL -> Float3(1f, 0.02f, 0.02f)
            }
            lightObject.light = light.copy(color = color, enabled = alert != SensorAlertLevel.CLEAR,
                intensity = if (alert == SensorAlertLevel.CLEAR) 0f else if (alert == SensorAlertLevel.CRITICAL) 8f else 4f)
        }
        return DefenseSensorUpdate(DefenseSensorRuntime(sensor, tracks, positions), events, detected)
    }

    fun setEnabled(scene: GameObjectScene, runtime: DefenseSensorRuntime, enabled: Boolean): DefenseSensorRuntime {
        scene.find(runtime.sensor.rootObjectId)?.active = enabled
        if (!enabled) scene.find(runtime.sensor.alarmLightObjectId)?.light =
            scene.find(runtime.sensor.alarmLightObjectId)?.light?.copy(enabled = false, intensity = 0f)
        return runtime.copy(sensor = runtime.sensor.copy(enabled = enabled,
            alertLevel = if (enabled) runtime.sensor.alertLevel else SensorAlertLevel.CLEAR))
    }

    fun clearTracks(runtime: DefenseSensorRuntime): DefenseSensorRuntime =
        runtime.copy(tracks = emptyMap(), previousPositions = emptyMap(),
            sensor = runtime.sensor.copy(alertLevel = SensorAlertLevel.CLEAR))

    private fun signature(target: GameObject, kind: DefenseSensorKind, velocity: Float3): Float {
        val speed = sqrt(velocity.x * velocity.x + velocity.y * velocity.y + velocity.z * velocity.z)
        val base = when (kind) {
            DefenseSensorKind.RADAR -> when {
                target.vehicle != null -> 1f
                target.character != null -> 0.55f
                target.collider != null -> 0.35f
                else -> 0.2f
            }
            DefenseSensorKind.MOTION -> (speed / 3f).coerceIn(0f, 1f)
            DefenseSensorKind.THERMAL -> when {
                target.character != null -> 1f
                target.vehicle != null -> 0.8f
                target.light?.enabled == true -> 0.7f
                else -> 0.1f
            }
        }
        val stealth = target.fieldStealth ?: return base
        val multiplier = when (kind) {
            DefenseSensorKind.RADAR -> stealth.radarSignature
            DefenseSensorKind.MOTION -> stealth.noiseSignature
            DefenseSensorKind.THERMAL -> stealth.thermalSignature
        }
        return (base * multiplier).coerceIn(0f, 1f)
    }

    private fun isOccluded(scene: GameObjectScene, sensorRootId: String, origin: Float3, target: Float3): Boolean {
        val dx = target.x - origin.x; val dy = target.y - origin.y; val dz = target.z - origin.z
        val lengthSquared = dx * dx + dy * dy + dz * dz
        if (lengthSquared <= 0.0001f) return false
        return scene.all().any { obstacle ->
            if (!obstacle.active || obstacle.id == sensorRootId || isDescendant(scene, obstacle.id, sensorRootId)) return@any false
            if (obstacle.transform.position == target) return@any false
            val collider = obstacle.collider?.takeIf { it.enabled && !it.isTrigger } ?: return@any false
            val ox = obstacle.transform.position.x - origin.x
            val oy = obstacle.transform.position.y - origin.y
            val oz = obstacle.transform.position.z - origin.z
            val t = ((ox * dx + oy * dy + oz * dz) / lengthSquared).coerceIn(0f, 1f)
            if (t >= 0.995f) return@any false
            val px = origin.x + dx * t; val py = origin.y + dy * t; val pz = origin.z + dz * t
            val rx = obstacle.transform.position.x - px
            val ry = obstacle.transform.position.y - py
            val rz = obstacle.transform.position.z - pz
            val radius = when (collider.shape) {
                ColliderShape.SPHERE -> collider.radius
                ColliderShape.CAPSULE -> sqrt(collider.radius * collider.radius + collider.height * collider.height * 0.25f)
                ColliderShape.BOX -> sqrt(0.25f * (obstacle.transform.scale.x * obstacle.transform.scale.x +
                    obstacle.transform.scale.y * obstacle.transform.scale.y + obstacle.transform.scale.z * obstacle.transform.scale.z))
            } * maxOf(obstacle.transform.scale.x, obstacle.transform.scale.y, obstacle.transform.scale.z)
            rx * rx + ry * ry + rz * rz <= radius * radius
        }
    }

    private fun isDescendant(scene: GameObjectScene, objectId: String, ancestorId: String): Boolean {
        var parent = scene.find(objectId)?.parentId
        val visited = mutableSetOf<String>()
        while (parent != null && visited.add(parent)) {
            if (parent == ancestorId) return true
            parent = scene.find(parent)?.parentId
        }
        return false
    }

    private fun normalizeAngle(value: Float): Float {
        var angle = value % 360f
        if (angle > 180f) angle -= 360f
        if (angle < -180f) angle += 360f
        return angle
    }
}
