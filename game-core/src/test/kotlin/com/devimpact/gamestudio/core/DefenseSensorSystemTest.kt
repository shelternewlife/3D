package com.devimpact.gamestudio.core

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class DefenseSensorSystemTest {
    private data class Fixture(val scene: GameObjectScene, val teams: TeamSystem, val runtime: DefenseSensorRuntime)
    private fun fixture(kind: DefenseSensorKind = DefenseSensorKind.RADAR): Fixture {
        val scene = GameObjectScene()
        val teams = TeamSystem()
        teams.createTeam("guards", "Guards")
        teams.createTeam("intruders", "Intruders")
        teams.setRelation("guards", "intruders", TeamRelation.HOSTILE)
        val runtime = DefenseSensorSystem.install(scene, teams, DefenseSensorConfig(
            id = "radar-1", teamId = "guards", position = Float3(),
            kind = kind, maximumRange = 300f, scanArcDegrees = 360f,
            minimumSignature = 0.1f, detectionThreshold = 0.1f
        ))
        return Fixture(scene, teams, runtime)
    }

    @Test fun createsPhysicalSensorMastScannerAndAlarmLight() {
        val f = fixture()
        val sensor = f.runtime.sensor
        assertNotNull(f.scene.find(sensor.rootObjectId))
        assertNotNull(f.scene.find(sensor.scannerObjectId))
        assertNotNull(f.scene.find(sensor.alarmLightObjectId)?.light)
        assertNotNull(f.scene.children(sensor.rootObjectId).first { it.name.endsWith("-mast") }.collider)
    }

    @Test fun radarDetectsHostileAndRaisesWarningLight() {
        val f = fixture()
        val target = f.scene.create(GameObjectType.CUBE, "hostile")
        target.transform = ObjectTransform(position = Float3(0f, 0f, 40f))
        target.collider = ColliderComponent(ColliderShape.BOX, radius = 0.5f, height = 1f)
        f.teams.assign(f.scene, target.id, "intruders")
        val update = DefenseSensorSystem.update(f.scene, f.teams, f.runtime, 0.1f)
        assertEquals(1, update.detectedTargets.size)
        assertEquals(target.id, update.detectedTargets.first().targetId)
        assertEquals(SensorAlertLevel.WATCH, update.runtime.sensor.alertLevel)
        assertTrue(update.events.any { it.type == SensorEventType.TARGET_DETECTED })
        assertTrue(f.scene.find(f.runtime.sensor.alarmLightObjectId)!!.light!!.enabled)
    }

    @Test fun sensorIgnoresNeutralObjects() {
        val f = fixture()
        f.teams.createTeam("neutral", "Neutral")
        val target = f.scene.create(GameObjectType.CUBE, "neutral-object")
        target.transform = ObjectTransform(position = Float3(0f, 0f, 30f))
        f.teams.assign(f.scene, target.id, "neutral")
        val update = DefenseSensorSystem.update(f.scene, f.teams, f.runtime, 0.1f)
        assertTrue(update.detectedTargets.isEmpty())
        assertEquals(SensorAlertLevel.CLEAR, update.runtime.sensor.alertLevel)
    }

    @Test fun sensorSweepAdvancesAndTracksCanBeSerialized() {
        val f = fixture()
        val update = DefenseSensorSystem.update(f.scene, f.teams, f.runtime, 0.5f)
        assertTrue(update.runtime.sensor.sweepDegrees > 0f)
        val json = Json.encodeToString(DefenseSensorRuntime.serializer(), update.runtime)
        assertEquals(update.runtime, Json.decodeFromString(DefenseSensorRuntime.serializer(), json))
    }

    @Test fun disablingSensorTurnsOffAlarmAndClearsAlert() {
        val f = fixture()
        val target = f.scene.create(GameObjectType.CUBE, "hostile")
        target.transform = ObjectTransform(position = Float3(0f, 0f, 20f))
        f.teams.assign(f.scene, target.id, "intruders")
        val active = DefenseSensorSystem.update(f.scene, f.teams, f.runtime, 0.1f).runtime
        val disabled = DefenseSensorSystem.setEnabled(f.scene, active, false)
        assertFalse(disabled.sensor.enabled)
        assertFalse(f.scene.find(disabled.sensor.alarmLightObjectId)!!.light!!.enabled)
    }
}
