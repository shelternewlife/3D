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
    @Test fun aircraftGeneratesAerodynamicLiftAndDragFromAirSpeedAndAngleOfAttack() {
        val scene = GameObjectScene()
        val built = scene.createVehicle(VehicleKind.AIRPLANE)
        val root = scene.find(built.rootId)!!
        root.vehicle = root.vehicle!!.copy(
            state = VehicleMotionState(speed=50f, velocity=Float3(0f,0f,50f))
        )
        val state = scene.advanceVehicle(built.rootId, VehicleInput(throttle=0.5f,pitch=1f), 0.25f)
        assertTrue(state.aerodynamicLiftNewtons > 0f)
        assertTrue(state.aerodynamicDragNewtons > 0f)
        assertTrue(state.angleOfAttackDegrees > 0f)
        assertTrue(state.velocity.y > 0f)
        assertTrue(scene.find(built.rootId)!!.transform.position.y > 0f)
    }

    @Test fun aircraftStallsAtLowAirspeedAndReportsReducedLift() {
        val scene = GameObjectScene()
        val built = scene.createVehicle(VehicleKind.JET)
        val root = scene.find(built.rootId)!!
        root.vehicle = root.vehicle!!.copy(
            state = VehicleMotionState(speed=8f, velocity=Float3(0f,0f,8f))
        )
        val state = scene.advanceVehicle(built.rootId, VehicleInput(pitch=1f), 0.1f)
        assertTrue(state.stalled)
        assertTrue(state.aerodynamicLiftNewtons < 1000f)
        assertTrue(state.loadFactor < 1f)
    }

    @Test fun aircraftPitchRollAndYawInputsProduceFlightManeuvers() {
        val scene = GameObjectScene()
        val built = scene.createVehicle(VehicleKind.AIRPLANE)
        val root = scene.find(built.rootId)!!
        root.vehicle = root.vehicle!!.copy(
            state = VehicleMotionState(speed=55f, velocity=Float3(0f,0f,55f))
        )
        val state = scene.advanceVehicle(built.rootId, VehicleInput(throttle=0.6f,pitch=0.8f,roll=1f,steering=0.7f), 0.2f)
        val updated = scene.find(built.rootId)!!
        assertTrue(state.pitchDegrees > 0f)
        assertTrue(state.rollDegrees > 0f)
        assertTrue(state.yawRateDegrees > 0f)
        assertEquals(state.pitchDegrees, updated.transform.rotationDegrees.x, 0.001f)
        assertEquals(-state.rollDegrees, updated.transform.rotationDegrees.z, 0.001f)
    }

    @Test fun aerodynamicTuningAndFlightTelemetrySurviveSceneSerialization() {
        val scene = GameObjectScene()
        val built = scene.createVehicle(VehicleKind.AIRPLANE)
        val root = scene.find(built.rootId)!!
        root.vehicle = root.vehicle!!.copy(
            dynamics = VehicleDynamicsTuning(wingAreaSquareMeters=22f,stallSpeedMetersPerSecond=34f)
        )
        root.vehicle = root.vehicle!!.copy(
            state = VehicleMotionState(speed=40f,angleOfAttackDegrees=8f,aerodynamicLiftNewtons=1200f,stalled=true)
        )
        val restored = GameObjectScene(scene.document()).find(built.rootId)!!.vehicle!!
        assertEquals(22f,restored.dynamics.wingAreaSquareMeters,0.0001f)
        assertEquals(34f,restored.dynamics.stallSpeedMetersPerSecond,0.0001f)
        assertEquals(1200f,restored.state.aerodynamicLiftNewtons,0.0001f)
        assertTrue(restored.state.stalled)
    }

    @Test fun aircraftBankProducesCoordinatedYawWithoutRudderInput() {
        val scene = GameObjectScene()
        val built = scene.createVehicle(VehicleKind.AIRPLANE)
        val root = scene.find(built.rootId)!!
        root.vehicle = root.vehicle!!.copy(
            state = VehicleMotionState(speed=60f,rollDegrees=30f,velocity=Float3(0f,0f,60f))
        )
        val state = scene.advanceVehicle(built.rootId, VehicleInput(throttle=0.3f), 0.1f)
        assertTrue(state.yawRateDegrees > 0f)
        assertTrue(state.headingDegrees > 0f)
    }

    @Test fun shipHydrodynamicsSamplesWaterAndComputesForcesAndRudder() {
        val scene=GameObjectScene()
        val built=scene.createVehicle(VehicleKind.BOAT)
        val root=scene.find(built.rootId)!!
        root.vehicle=root.vehicle!!.copy(state=VehicleMotionState(speed=12f,velocity=Float3(0f,0f,12f)))
        val state=scene.advanceVehicle(built.rootId,VehicleInput(throttle=0.7f,steering=0.8f),0.1f)
        assertTrue(state.buoyancyForceNewtons>0f)
        assertTrue(state.hydrodynamicDragNewtons>0f)
        assertTrue(state.propulsiveThrustNewtons>0f)
        assertTrue(state.submergedFraction in 0f..1f)
        assertTrue(state.yawRateDegrees>0f)
    }

    @Test fun submarineBallastAndDiveInputAffectDepthAndPressure() {
        val scene=GameObjectScene()
        val built=scene.createVehicle(VehicleKind.SUBMARINE,position=Float3(0f,-2f,0f))
        val root=scene.find(built.rootId)!!
        root.vehicle=root.vehicle!!.copy(dynamics=VehicleDynamicsTuning(ballastTrim=0.12f),state=VehicleMotionState(speed=6f,velocity=Float3(0f,0f,6f)))
        val before=root.transform.position.y
        val state=scene.advanceVehicle(built.rootId,VehicleInput(throttle=0.4f,vertical=-0.8f),0.1f)
        assertTrue(state.waterPressurePascals>0f)
        assertTrue(state.buoyancyForceNewtons>0f)
        assertTrue(state.hydrodynamicDragNewtons>0f)
        assertTrue(scene.find(built.rootId)!!.transform.position.y<before)
    }

    @Test fun hydrodynamicTuningAndTelemetrySurviveSceneSerialization() {
        val scene=GameObjectScene()
        val built=scene.createVehicle(VehicleKind.CARGO_SHIP)
        val root=scene.find(built.rootId)!!
        root.vehicle=root.vehicle!!.copy(dynamics=VehicleDynamicsTuning(hullDragCoefficient=1.4f,ballastTrim=-0.12f,propellerEfficiency=0.83f),state=VehicleMotionState(submergedFraction=0.63f,buoyancyForceNewtons=18000f,cavitating=true))
        val restored=GameObjectScene(scene.document()).find(built.rootId)!!.vehicle!!
        assertEquals(1.4f,restored.dynamics.hullDragCoefficient,0.0001f)
        assertEquals(-0.12f,restored.dynamics.ballastTrim,0.0001f)
        assertEquals(0.83f,restored.dynamics.propellerEfficiency,0.0001f)
        assertEquals(0.63f,restored.state.submergedFraction,0.0001f)
        assertTrue(restored.state.cavitating)
    }

    @Test fun vehicleHeadlightsAndEmergencyBeaconsAreRealSceneLightsAndPersist() {
        val scene=GameObjectScene()
        val built=scene.createVehicle(VehicleKind.AMBULANCE)
        val root=scene.find(built.rootId)!!
        assertEquals(2,root.vehicle!!.headLightIds.size)
        assertEquals(2,root.vehicle!!.emergencyLightIds.size)
        scene.setVehicleLighting(built.rootId,headlights=true,emergency=true)
        val enabled=scene.find(built.rootId)!!.vehicle!!
        assertTrue(enabled.headLightsEnabled)
        assertTrue(enabled.emergencyLightsEnabled)
        assertTrue(enabled.headLightIds.all { scene.find(it)!!.light!!.enabled })
        assertTrue(enabled.emergencyLightIds.any { scene.find(it)!!.light!!.enabled })
        scene.setVehicleSiren(built.rootId,true)
        val restored=GameObjectScene(scene.document())
        assertTrue(restored.find(built.rootId)!!.vehicle!!.sirenEnabled)
        assertTrue(restored.find(built.rootId)!!.vehicle!!.headLightIds.all { restored.find(it)!!.light!!.enabled })
    }

    @Test fun ordinaryVehiclesHaveHeadlightsButCannotActivateEmergencySiren() {
        val scene=GameObjectScene()
        val built=scene.createVehicle(VehicleKind.SEDAN)
        val vehicle=scene.find(built.rootId)!!.vehicle!!
        assertEquals(2,vehicle.headLightIds.size)
        assertTrue(vehicle.emergencyLightIds.isEmpty())
        scene.setVehicleLighting(built.rootId,headlights=true,emergency=true)
        assertTrue(scene.find(built.rootId)!!.vehicle!!.headLightsEnabled)
        assertThrows(IllegalArgumentException::class.java) { scene.setVehicleSiren(built.rootId,true) }
    }

    @Test fun emergencyBeaconLightsAlternateDuringVehicleSimulation() {
        val scene=GameObjectScene()
        val built=scene.createVehicle(VehicleKind.POLICE_CAR)
        scene.setVehicleLighting(built.rootId,headlights=true,emergency=true)
        val vehicle=scene.find(built.rootId)!!.vehicle!!
        val first=scene.find(vehicle.emergencyLightIds[0])!!.light!!
        val second=scene.find(vehicle.emergencyLightIds[1])!!.light!!
        assertTrue(first.enabled)
        assertFalse(second.enabled)
        scene.advanceVehicle(built.rootId,VehicleInput(throttle=0.2f),0.25f)
        scene.advanceVehicle(built.rootId,VehicleInput(throttle=0.2f),0.25f)
        val afterFirst=scene.find(vehicle.emergencyLightIds[0])!!.light!!
        val afterSecond=scene.find(vehicle.emergencyLightIds[1])!!.light!!
        assertFalse(afterFirst.enabled)
        assertTrue(afterSecond.enabled)
    }

}
