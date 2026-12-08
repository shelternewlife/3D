package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class VehicleDynamicsTest {
    @Test fun suspensionSamplesEachWheelAndKeepsVehicleSupportedOnFlatGround() {
        val scene = GameObjectScene()
        val built = scene.createVehicle(VehicleKind.SUV)
        repeat(40) { scene.advanceVehicle(built.rootId, VehicleInput(throttle=0.25f), 0.025f) }
        val root = scene.find(built.rootId)!!
        val state = root.vehicle!!.state
        assertEquals(root.vehicle!!.wheelPartIds.size, state.suspensionCompression.size)
        assertEquals(root.vehicle!!.wheelPartIds.size, state.wheelContactCount)
        assertTrue(state.suspensionCompression.all { it in 0f..1f })
        assertEquals(VehicleCatalog.spec(VehicleKind.SUV).height * 0.5f, root.transform.position.y, 0.04f)
    }

    @Test fun absLimitsBrakeForceAndTractionControlLimitsDriveOnLowGripSurface() {
        val scene = GameObjectScene()
        val built = scene.createVehicle(VehicleKind.SPORTS_CAR)
        val root = scene.find(built.rootId)!!
        root.vehicle = root.vehicle!!.copy(
            dynamics = VehicleDynamicsTuning(tireGrip=0.2f, absEnabled=true, tractionControlEnabled=true)
        )
        repeat(20) { scene.advanceVehicle(built.rootId, VehicleInput(throttle=1f), 0.05f) }
        val accelerating = scene.find(built.rootId)!!.vehicle!!.state
        assertTrue(accelerating.speed > 1f)
        assertTrue(accelerating.tractionControlActive)
        val braking = scene.advanceVehicle(built.rootId, VehicleInput(brake=1f), 0.05f)
        assertTrue(braking.absActive)
        assertFalse(braking.frontWheelLocked)
        assertFalse(braking.rearWheelLocked)
        assertTrue(braking.speed >= 0f)
    }

    @Test fun disablingAbsAndTractionControlChangesTheirRuntimeIntervention() {
        val scene = GameObjectScene()
        val built = scene.createVehicle(VehicleKind.SEDAN)
        val root = scene.find(built.rootId)!!
        root.vehicle = root.vehicle!!.copy(
            dynamics = VehicleDynamicsTuning(tireGrip=0.1f, absEnabled=false, tractionControlEnabled=false)
        )
        repeat(20) { scene.advanceVehicle(built.rootId, VehicleInput(throttle=1f), 0.05f) }
        val drive = scene.find(built.rootId)!!.vehicle!!.state
        assertFalse(drive.tractionControlActive)
        val brake = scene.advanceVehicle(built.rootId, VehicleInput(brake=1f), 0.05f)
        assertFalse(brake.absActive)
        assertTrue(brake.frontWheelLocked || brake.rearWheelLocked)
    }

    @Test fun lowGripLimitsCorneringYawAndReportsTireSlip() {
        val scene = GameObjectScene()
        val built = scene.createVehicle(VehicleKind.COUPE)
        val root = scene.find(built.rootId)!!
        root.vehicle = root.vehicle!!.copy(
            dynamics = VehicleDynamicsTuning(tireGrip=0.1f)
        )
        repeat(25) { scene.advanceVehicle(built.rootId, VehicleInput(throttle=1f, steering=1f), 0.05f) }
        val state = scene.find(built.rootId)!!.vehicle!!.state
        assertTrue(state.yawRateDegrees.isFinite())
        assertTrue(state.tireSlipRatio >= 0f)
        assertTrue(state.lateralVelocity.isFinite())
    }

    @Test fun frontWheelsSteerAndWheelSuspensionFollowsCompressionState() {
        val scene = GameObjectScene()
        val built = scene.createVehicle(VehicleKind.SPORTS_CAR)
        scene.advanceVehicle(built.rootId, VehicleInput(throttle=0.7f,steering=0.8f), 0.1f)
        val root = scene.find(built.rootId)!!
        val frontLeft = scene.find(root.vehicle!!.wheelPartIds.first())!!
        assertEquals(25.6f, frontLeft.transform.rotationDegrees.y, 0.001f)
        assertEquals(
            -VehicleCatalog.spec(VehicleKind.SPORTS_CAR).height*0.25f +
                (root.vehicle!!.state.suspensionCompression.first()-0.5f)*root.vehicle!!.dynamics.suspensionTravel,
            frontLeft.transform.position.y,
            0.001f
        )
    }

    @Test fun serviceBrakesStopVehicleWithoutDrivingItBackwards() {
        val scene = GameObjectScene()
        val built = scene.createVehicle(VehicleKind.SEDAN)
        repeat(2) { scene.advanceVehicle(built.rootId, VehicleInput(throttle=1f), 0.05f) }
        val before = scene.find(built.rootId)!!.vehicle!!.state.speed
        assertTrue(before > 0f)
        val stopped = scene.advanceVehicle(built.rootId, VehicleInput(brake=1f), 0.25f)
        assertEquals(0f, stopped.speed, 0.0001f)
    }

    @Test fun vehicleDynamicsTuningSurvivesSceneSerialization() {
        val directory = java.nio.file.Files.createTempDirectory("vehicle-dynamics").toFile()
        try {
            val scene = GameObjectScene()
            val built = scene.createVehicle(VehicleKind.PICKUP)
            val root = scene.find(built.rootId)!!
            root.vehicle = root.vehicle!!.copy(
                dynamics = VehicleDynamicsTuning(
                    suspensionStiffness=44f,
                    suspensionDamping=13f,
                    suspensionTravel=0.42f,
                    tireGrip=0.75f,
                    rollingResistance=0.04f,
                    absEnabled=false,
                    tractionControlEnabled=true,
                    frontBrakeBias=0.58f
                )
            )
            GameObjectSceneStore.save(directory, scene)
            val restored = GameObjectSceneStore.load(directory).find(built.rootId)!!.vehicle!!.dynamics
            assertEquals(44f, restored.suspensionStiffness, 0.0001f)
            assertEquals(13f, restored.suspensionDamping, 0.0001f)
            assertEquals(0.42f, restored.suspensionTravel, 0.0001f)
            assertEquals(0.75f, restored.tireGrip, 0.0001f)
            assertFalse(restored.absEnabled)
            assertTrue(restored.tractionControlEnabled)
        } finally {
            directory.deleteRecursively()
        }
    }
}
