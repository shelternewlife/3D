package com.devimpact.gamestudio.core

import kotlin.math.*
import kotlinx.serialization.Serializable

@Serializable enum class VehicleMobility { ROAD, RAIL, AIR, WATER, SUBMERGED, HOVER, SPACE, BOARD }
@Serializable enum class VehicleKind {
    SEDAN, COUPE, HATCHBACK, CONVERTIBLE, SPORTS_CAR, SUPERCAR, HYPERCAR, LIMOUSINE,
    SUV, CROSSOVER, PICKUP, VAN, MINIVAN, DELIVERY_VAN, TAXI, BUS, SCHOOL_BUS, COACH,
    BOX_TRUCK, SEMI_TRUCK, DUMP_TRUCK, CEMENT_MIXER, TOW_TRUCK, GARBAGE_TRUCK,
    AMBULANCE, POLICE_CAR, POLICE_SUV, FIRE_ENGINE, FIRE_RESCUE, CIVIL_DEFENCE,
    MILITARY_JEEP, ARMORED_CAR, APC, MAIN_BATTLE_TANK, INFANTRY_FIGHTING_VEHICLE, MILITARY_TRUCK, MILITARY_TRANSPORT,
    MOTORCYCLE, SPORT_BIKE, CRUISER_BIKE, DIRT_BIKE, SCOOTER, ELECTRIC_SCOOTER,
    BICYCLE, MOUNTAIN_BIKE, ROAD_BIKE, ELECTRIC_BICYCLE, CARGO_BIKE,
    SKATEBOARD, ELECTRIC_SKATEBOARD, SNOWBOARD,
    LOCOMOTIVE, PASSENGER_TRAIN, FREIGHT_TRAIN, METRO, TRAM,
    AIRPLANE, JET, CARGO_PLANE, PROPELLER_PLANE, SEAPLANE, HELICOPTER, DRONE, QUADCOPTER,
    FLYING_BROOM, HOT_AIR_BALLOON, AIRSHIP,
    BOAT, SPEEDBOAT, SAILBOAT, YACHT, FERRY, CARGO_SHIP, CRUISE_SHIP, WARSHIP, PATROL_BOAT,
    SUBMARINE, HOVERCRAFT, ROCKET, SPACE_SHUTTLE, SATELLITE, SPACE_STATION
}
@Serializable enum class VehiclePartRole { BODY, CABIN, WHEEL, WING, TAIL, ROTOR, PROPELLER, ENGINE, DECK, FIN, TRACK, TRACK_LINK, TURRET, SIREN, FRAME, HANDLEBAR, SOLAR_PANEL, NOSE, MAST, GONDOLA }
@Serializable data class VehiclePartComponent(val role: VehiclePartRole)
@Serializable data class VehicleInput(
    val throttle: Float = 0f, val steering: Float = 0f, val brake: Float = 0f,
    val vertical: Float = 0f, val pitch: Float = 0f, val roll: Float = 0f,
    val weaponMountId: String? = null,
    val weaponTriggerHeld: Boolean = false,
    val weaponAimDirection: Float3 = Float3(0f, 0f, 1f),
    val weaponReloadRequested: Boolean = false
) {
    init {
        require(listOf(throttle,steering,brake,vertical,pitch,roll).all { it.isFinite() && it in -1f..1f })
        require(weaponMountId == null || weaponMountId.isNotBlank())
        require(listOf(weaponAimDirection.x, weaponAimDirection.y, weaponAimDirection.z).all { it.isFinite() })
    }
}
@Serializable data class VehicleDynamicsTuning(
    val suspensionStiffness: Float = 32f,
    val suspensionDamping: Float = 9f,
    val suspensionTravel: Float = 0.28f,
    val tireGrip: Float = 1.05f,
    val rollingResistance: Float = 0.018f,
    val absEnabled: Boolean = true,
    val tractionControlEnabled: Boolean = true,
    val frontBrakeBias: Float = 0.62f,
    val wingAreaSquareMeters: Float = 12f,
    val liftSlopePerDegree: Float = 0.075f,
    val maxAngleOfAttackDegrees: Float = 16f,
    val stallSpeedMetersPerSecond: Float = 28f,
    val zeroLiftDragCoefficient: Float = 0.035f,
    val inducedDragFactor: Float = 0.055f,
    val airDensityKgPerCubicMeter: Float = 1.225f,
    val hullWaterlineFraction: Float = 0.52f,
    val hullDragCoefficient: Float = 0.82f,
    val lateralWaterDragCoefficient: Float = 2.4f,
    val waterRudderEffectiveness: Float = 1.8f,
    val propellerEfficiency: Float = 0.72f,
    val ballastTrim: Float = 0f,
    val waterDensityKgPerCubicMeter: Float = 1025f
) {
    init {
        require(suspensionStiffness.isFinite() && suspensionStiffness in 1f..120f)
        require(suspensionDamping.isFinite() && suspensionDamping in 0f..40f)
        require(suspensionTravel.isFinite() && suspensionTravel in 0.02f..1.5f)
        require(tireGrip.isFinite() && tireGrip in 0.1f..3f)
        require(rollingResistance.isFinite() && rollingResistance in 0f..0.5f)
        require(frontBrakeBias.isFinite() && frontBrakeBias in 0.2f..0.8f)
        require(wingAreaSquareMeters.isFinite() && wingAreaSquareMeters in 0.5f..500f)
        require(liftSlopePerDegree.isFinite() && liftSlopePerDegree in 0.005f..0.2f)
        require(maxAngleOfAttackDegrees.isFinite() && maxAngleOfAttackDegrees in 5f..35f)
        require(stallSpeedMetersPerSecond.isFinite() && stallSpeedMetersPerSecond in 5f..150f)
        require(zeroLiftDragCoefficient.isFinite() && zeroLiftDragCoefficient in 0.005f..0.2f)
        require(inducedDragFactor.isFinite() && inducedDragFactor in 0f..0.5f)
        require(airDensityKgPerCubicMeter.isFinite() && airDensityKgPerCubicMeter in 0.1f..2f)
        require(hullWaterlineFraction.isFinite() && hullWaterlineFraction in 0.15f..0.85f)
        require(hullDragCoefficient.isFinite() && hullDragCoefficient in 0.1f..3f)
        require(lateralWaterDragCoefficient.isFinite() && lateralWaterDragCoefficient in 0.1f..8f)
        require(waterRudderEffectiveness.isFinite() && waterRudderEffectiveness in 0.1f..6f)
        require(propellerEfficiency.isFinite() && propellerEfficiency in 0.1f..1f)
        require(ballastTrim.isFinite() && ballastTrim in -0.4f..0.4f)
        require(waterDensityKgPerCubicMeter.isFinite() && waterDensityKgPerCubicMeter in 900f..1300f)
    }
}
@Serializable data class VehicleMotionState(
    val velocity: Float3 = Float3(), val speed: Float = 0f, val headingDegrees: Float = 0f,
    val wheelAngleDegrees: Float = 0f, val rotorAngleDegrees: Float = 0f,
    val throttle: Float = 0f, val grounded: Boolean = true,
    val lateralVelocity: Float = 0f,
    val yawRateDegrees: Float = 0f,
    val suspensionCompression: List<Float> = emptyList(),
    val wheelContactCount: Int = 0,
    val absActive: Boolean = false,
    val tractionControlActive: Boolean = false,
    val tireSlipRatio: Float = 0f,
    val frontWheelLocked: Boolean = false,
    val rearWheelLocked: Boolean = false,
    val pitchDegrees: Float = 0f,
    val rollDegrees: Float = 0f,
    val angleOfAttackDegrees: Float = 0f,
    val aerodynamicLiftNewtons: Float = 0f,
    val aerodynamicDragNewtons: Float = 0f,
    val stalled: Boolean = false,
    val loadFactor: Float = 1f,
    val submergedFraction: Float = 0f,
    val buoyancyForceNewtons: Float = 0f,
    val hydrodynamicDragNewtons: Float = 0f,
    val propulsiveThrustNewtons: Float = 0f,
    val waterPressurePascals: Float = 0f,
    val cavitating: Boolean = false
)
@Serializable enum class VehicleCombatAIStatus { DISABLED, IDLE, SEARCHING, ENGAGING, RELOADING, NO_TARGET, NO_USABLE_WEAPON }

@Serializable data class VehicleCombatAIComponent(
    val enabled: Boolean = false,
    /** Explicit hostile object IDs prevent the AI from treating every registered entity as an enemy. */
    val hostileTargetIds: List<String> = emptyList(),
    val engagementRange: Float = 180f,
    val decisionIntervalSeconds: Float = 0.12f,
    val aimToleranceDegrees: Float = 7f,
    val allowMissiles: Boolean = true,
    val allowExplosives: Boolean = true,
    val currentTargetId: String? = null,
    val selectedMountId: String? = null,
    val decisionTimerSeconds: Float = 0f,
    val status: VehicleCombatAIStatus = VehicleCombatAIStatus.DISABLED
) {
    init {
        require(hostileTargetIds.size <= 128 && hostileTargetIds.all { it.isNotBlank() })
        require(engagementRange.isFinite() && engagementRange in 1f..5000f)
        require(decisionIntervalSeconds.isFinite() && decisionIntervalSeconds in 0.02f..2f)
        require(aimToleranceDegrees.isFinite() && aimToleranceDegrees in 0.1f..45f)
        require(currentTargetId == null || currentTargetId.isNotBlank())
        require(selectedMountId == null || selectedMountId.isNotBlank())
        require(decisionTimerSeconds.isFinite() && decisionTimerSeconds >= 0f)
    }
}

@Serializable data class VehicleComponent(
    val kind: VehicleKind, val mobility: VehicleMobility, val maxSpeed: Float,
    val acceleration: Float, val braking: Float, val steeringRate: Float, val wheelRadius: Float,
    val wheelPartIds: List<String> = emptyList(), val rotorPartIds: List<String> = emptyList(),
    val input: VehicleInput = VehicleInput(),
    val state: VehicleMotionState = VehicleMotionState(),
    val dynamics: VehicleDynamicsTuning = VehicleDynamicsTuning(),
    /** Optional authored glTF/GLB assets. Paths are resolved on the editor machine. */
    val exteriorModelPath: String? = null,
    val interiorModelPath: String? = null,
    val assetScale: Float = 1f,
    val assetOffset: Float3 = Float3(),
    val assetRotationDegrees: Float3 = Float3(),
    val headLightIds: List<String> = emptyList(),
    val emergencyLightIds: List<String> = emptyList(),
    val headLightsEnabled: Boolean = false,
    val emergencyLightsEnabled: Boolean = false,
    val sirenEnabled: Boolean = false,
    val emergencyFlashPhaseSeconds: Float = 0f,
    /** Persistent navigation plan and runtime progress; null keeps legacy/manual vehicles unchanged. */
    val navigation: VehicleNavigationComponent? = null,
    val weaponLoadout: VehicleWeaponLoadout? = null,
    val combatAI: VehicleCombatAIComponent? = null
) {
    init {
        require(exteriorModelPath == null || exteriorModelPath.length <= 4096)
        require(interiorModelPath == null || interiorModelPath.length <= 4096)
        require(assetScale.isFinite() && assetScale in 0.0001f..10000f)
        require(listOf(assetOffset.x, assetOffset.y, assetOffset.z, assetRotationDegrees.x, assetRotationDegrees.y, assetRotationDegrees.z).all { it.isFinite() })
        require(maxSpeed.isFinite() && maxSpeed > 0f && acceleration.isFinite() && acceleration > 0f)
        require(braking.isFinite() && braking > 0f && steeringRate.isFinite() && steeringRate >= 0f)
        require(wheelRadius.isFinite() && wheelRadius >= 0f)
        require(emergencyFlashPhaseSeconds.isFinite() && emergencyFlashPhaseSeconds in 0f..0.8f)
    }
}
data class VehicleSpec(
    val mobility: VehicleMobility, val length: Float, val width: Float, val height: Float,
    val maxSpeed: Float, val acceleration: Float, val braking: Float, val steeringRate: Float,
    val wheelRadius: Float, val wheelCount: Int, val rotorCount: Int = 0, val wings: Boolean = false
)
data class VehicleBuildResult(val rootId: String, val partIds: List<String>, val component: VehicleComponent)

object VehicleCatalog {
    fun spec(kind: VehicleKind): VehicleSpec {
        val mobility = when (kind) {
            VehicleKind.LOCOMOTIVE,VehicleKind.PASSENGER_TRAIN,VehicleKind.FREIGHT_TRAIN,VehicleKind.METRO,VehicleKind.TRAM -> VehicleMobility.RAIL
            VehicleKind.AIRPLANE,VehicleKind.JET,VehicleKind.CARGO_PLANE,VehicleKind.PROPELLER_PLANE,VehicleKind.SEAPLANE,
            VehicleKind.HELICOPTER,VehicleKind.DRONE,VehicleKind.QUADCOPTER,VehicleKind.FLYING_BROOM,VehicleKind.HOT_AIR_BALLOON,VehicleKind.AIRSHIP -> VehicleMobility.AIR
            VehicleKind.BOAT,VehicleKind.SPEEDBOAT,VehicleKind.SAILBOAT,VehicleKind.YACHT,VehicleKind.FERRY,VehicleKind.CARGO_SHIP,
            VehicleKind.CRUISE_SHIP,VehicleKind.WARSHIP,VehicleKind.PATROL_BOAT -> VehicleMobility.WATER
            VehicleKind.SUBMARINE -> VehicleMobility.SUBMERGED
            VehicleKind.HOVERCRAFT -> VehicleMobility.HOVER
            VehicleKind.ROCKET,VehicleKind.SPACE_SHUTTLE,VehicleKind.SATELLITE,VehicleKind.SPACE_STATION -> VehicleMobility.SPACE
            VehicleKind.SKATEBOARD,VehicleKind.ELECTRIC_SKATEBOARD,VehicleKind.SNOWBOARD -> VehicleMobility.BOARD
            else -> VehicleMobility.ROAD
        }
        val wheels = when (kind) {
            VehicleKind.MAIN_BATTLE_TANK,VehicleKind.INFANTRY_FIGHTING_VEHICLE -> 0
            VehicleKind.BICYCLE,VehicleKind.MOUNTAIN_BIKE,VehicleKind.ROAD_BIKE,VehicleKind.ELECTRIC_BICYCLE,VehicleKind.CARGO_BIKE,
            VehicleKind.MOTORCYCLE,VehicleKind.SPORT_BIKE,VehicleKind.CRUISER_BIKE,VehicleKind.DIRT_BIKE,VehicleKind.SCOOTER,VehicleKind.ELECTRIC_SCOOTER -> 2
            VehicleKind.SKATEBOARD,VehicleKind.ELECTRIC_SKATEBOARD -> 4
            VehicleKind.SNOWBOARD -> 0
            VehicleKind.LOCOMOTIVE,VehicleKind.PASSENGER_TRAIN,VehicleKind.FREIGHT_TRAIN,VehicleKind.METRO,VehicleKind.TRAM -> 8
            VehicleKind.AIRPLANE,VehicleKind.JET,VehicleKind.CARGO_PLANE,VehicleKind.PROPELLER_PLANE,VehicleKind.SEAPLANE -> 3
            VehicleKind.SEMI_TRUCK,VehicleKind.BOX_TRUCK,VehicleKind.DUMP_TRUCK,VehicleKind.CEMENT_MIXER,VehicleKind.MILITARY_TRUCK,VehicleKind.GARBAGE_TRUCK,
            VehicleKind.BUS,VehicleKind.SCHOOL_BUS,VehicleKind.COACH,VehicleKind.FIRE_ENGINE,VehicleKind.AMBULANCE,VehicleKind.CIVIL_DEFENCE -> 6
            else -> if (mobility==VehicleMobility.ROAD) 4 else 0
        }
        val rotors = when(kind) {
            VehicleKind.HELICOPTER -> 2
            VehicleKind.DRONE,VehicleKind.QUADCOPTER -> 4
            VehicleKind.FLYING_BROOM,VehicleKind.PROPELLER_PLANE,VehicleKind.SEAPLANE,VehicleKind.BOAT,VehicleKind.SPEEDBOAT,VehicleKind.YACHT,VehicleKind.FERRY,VehicleKind.CARGO_SHIP,VehicleKind.CRUISE_SHIP,VehicleKind.WARSHIP,VehicleKind.PATROL_BOAT,VehicleKind.SUBMARINE -> 1
            else -> 0
        }
        val (l,w,h)=when(kind) {
            VehicleKind.BICYCLE,VehicleKind.MOUNTAIN_BIKE,VehicleKind.ROAD_BIKE,VehicleKind.ELECTRIC_BICYCLE -> Triple(1.9f,0.55f,1.1f)
            VehicleKind.MOTORCYCLE,VehicleKind.SPORT_BIKE,VehicleKind.CRUISER_BIKE,VehicleKind.DIRT_BIKE -> Triple(2.2f,0.8f,1.35f)
            VehicleKind.SKATEBOARD,VehicleKind.ELECTRIC_SKATEBOARD,VehicleKind.SNOWBOARD -> Triple(0.9f,0.28f,0.12f)
            VehicleKind.LOCOMOTIVE,VehicleKind.PASSENGER_TRAIN,VehicleKind.FREIGHT_TRAIN,VehicleKind.METRO,VehicleKind.TRAM -> Triple(12f,2.8f,3.6f)
            VehicleKind.BUS,VehicleKind.SCHOOL_BUS,VehicleKind.COACH -> Triple(10f,2.6f,3.3f)
            VehicleKind.MAIN_BATTLE_TANK -> Triple(8.6f,3.7f,2.9f)
            VehicleKind.INFANTRY_FIGHTING_VEHICLE -> Triple(7.4f,3.4f,2.8f)
            VehicleKind.SEMI_TRUCK,VehicleKind.BOX_TRUCK,VehicleKind.CARGO_SHIP,VehicleKind.CRUISE_SHIP,VehicleKind.FERRY,VehicleKind.WARSHIP -> Triple(14f,3.5f,4f)
            VehicleKind.AIRPLANE,VehicleKind.JET,VehicleKind.CARGO_PLANE,VehicleKind.PROPELLER_PLANE -> Triple(12f,12f,3.2f)
            VehicleKind.HELICOPTER -> Triple(8f,8f,3.5f)
            VehicleKind.BOAT,VehicleKind.SPEEDBOAT,VehicleKind.SAILBOAT,VehicleKind.YACHT,VehicleKind.PATROL_BOAT,VehicleKind.SUBMARINE,VehicleKind.HOVERCRAFT -> Triple(8f,3f,2.5f)
            VehicleKind.ROCKET,VehicleKind.SPACE_SHUTTLE,VehicleKind.SATELLITE,VehicleKind.SPACE_STATION -> Triple(5f,3f,5f)
            VehicleKind.HOT_AIR_BALLOON,VehicleKind.AIRSHIP -> Triple(7f,5f,8f)
            else -> Triple(4.4f,1.9f,1.65f)
        }
        val speed=when(kind){VehicleKind.MAIN_BATTLE_TANK->22f;VehicleKind.INFANTRY_FIGHTING_VEHICLE->28f;else->when(mobility){VehicleMobility.RAIL->48f;VehicleMobility.AIR->if(kind==VehicleKind.FLYING_BROOM)22f else 90f;VehicleMobility.WATER->24f;VehicleMobility.SUBMERGED->16f;VehicleMobility.HOVER->28f;VehicleMobility.SPACE->120f;VehicleMobility.BOARD->16f;else->55f}}
        return VehicleSpec(mobility,l,w,h,speed,when(kind){VehicleKind.MAIN_BATTLE_TANK->3.2f;VehicleKind.INFANTRY_FIGHTING_VEHICLE->4.5f;else->if(mobility==VehicleMobility.SPACE)28f else if(mobility==VehicleMobility.AIR)12f else 8f},
            if(mobility==VehicleMobility.AIR)5f else if(kind==VehicleKind.MAIN_BATTLE_TANK)9f else 12f,if(mobility==VehicleMobility.RAIL)0f else 55f,
            if(kind==VehicleKind.MAIN_BATTLE_TANK)0.42f else if(kind==VehicleKind.INFANTRY_FIGHTING_VEHICLE)0.38f else if(wheels==0)0f else if(wheels<=2)0.32f else 0.38f,wheels,rotors,
            kind in setOf(VehicleKind.AIRPLANE,VehicleKind.JET,VehicleKind.CARGO_PLANE,VehicleKind.PROPELLER_PLANE,VehicleKind.SEAPLANE))
    }
}

object VehicleSystem {
    fun create(scene: GameObjectScene, kind: VehicleKind, name: String = kind.name.replace('_',' '), position: Float3 = Float3()): VehicleBuildResult {
        val s=VehicleCatalog.spec(kind)
        val root=scene.create(GameObjectType.CUBE,name)
        root.transform=ObjectTransform(position=if(s.mobility in setOf(VehicleMobility.ROAD,VehicleMobility.RAIL,VehicleMobility.BOARD)) position.copy(y=position.y+s.height*0.5f) else position)
        root.meshRenderer=MeshRendererComponent(enabled=false)
        val baseMesh=MeshSculpting.createFromPrimitive(GameObjectType.CUBE)
        root.editableMesh=baseMesh.copy(vertices=baseMesh.vertices.map { Float3(it.x*s.width*0.5f,it.y*s.height*0.28f,it.z*s.length*0.5f) })
        root.material=MaterialComponent(vehicleColor(kind),0.28f,0.42f)
        root.collider=ColliderComponent(ColliderShape.BOX,radius=max(s.width,s.height)*0.5f,height=s.height)
        val chassisMass=when(kind){VehicleKind.MAIN_BATTLE_TANK->62000f;VehicleKind.INFANTRY_FIGHTING_VEHICLE->28000f;else->vehicleMass(s.mobility)}
        root.rigidBody=RigidBodyComponent(mass=chassisMass,useGravity=s.mobility !in setOf(VehicleMobility.AIR,VehicleMobility.SPACE),linearDamping=0.08f)
        val parts=mutableListOf<GameObject>()
        fun part(role:VehiclePartRole,primitive:GameObjectType,offset:Float3,scale:Float3,color:Float3,rotation:Float3=Float3()):GameObject {
            val p=scene.create(primitive,name + " " + role.name.lowercase(),root.id)
            p.transform=ObjectTransform(offset,rotation,scale)
            p.editableMesh=MeshSculpting.createFromPrimitive(primitive,12)
            p.material=MaterialComponent(color,if(role==VehiclePartRole.WHEEL)0.7f else 0.2f,0.4f)
            p.vehiclePart=VehiclePartComponent(role)
            parts+=p
            return p
        }
        part(VehiclePartRole.BODY,GameObjectType.CUBE,Float3(),Float3(s.width*0.5f,s.height*0.28f,s.length*0.5f),vehicleColor(kind))
        if(kind !in setOf(VehicleKind.SKATEBOARD,VehicleKind.ELECTRIC_SKATEBOARD,VehicleKind.SNOWBOARD,VehicleKind.BICYCLE,VehicleKind.MOUNTAIN_BIKE,VehicleKind.ROAD_BIKE,VehicleKind.ELECTRIC_BICYCLE,VehicleKind.CARGO_BIKE,VehicleKind.FLYING_BROOM))
            part(VehiclePartRole.CABIN,GameObjectType.CUBE,Float3(0f,s.height*0.42f,0f),Float3(s.width*0.32f,s.height*0.36f,s.length*0.26f),Float3(0.14f,0.2f,0.28f))
        if(s.wings) {
            part(VehiclePartRole.WING,GameObjectType.CUBE,Float3(0f,0.05f,0f),Float3(s.width*0.9f,0.07f,s.length*0.06f),vehicleColor(kind))
            part(VehiclePartRole.TAIL,GameObjectType.CUBE,Float3(0f,s.height*0.2f,-s.length*0.42f),Float3(s.width*0.2f,0.08f,s.length*0.05f),vehicleColor(kind))
            part(VehiclePartRole.ENGINE,GameObjectType.CYLINDER,Float3(0f,-s.height*0.1f,s.length*0.22f),Float3(s.width*0.08f,s.height*0.08f,s.length*0.12f),Float3(0.18f,0.19f,0.2f),Float3(90f,0f,0f))
        }
        if(s.mobility==VehicleMobility.AIR && !s.wings) repeat(max(1,s.rotorCount)) { i ->
            val a=2f*PI.toFloat()*i/max(1,s.rotorCount)
            part(VehiclePartRole.ROTOR,GameObjectType.CUBE,Float3(cos(a)*s.width*0.32f,s.height*0.5f,sin(a)*s.length*0.28f),Float3(s.width*0.22f,0.035f,s.width*0.025f),Float3(0.12f,0.12f,0.13f))
        }
        if(s.mobility in setOf(VehicleMobility.WATER,VehicleMobility.SUBMERGED,VehicleMobility.HOVER)) {
            part(VehiclePartRole.DECK,GameObjectType.CUBE,Float3(0f,s.height*0.32f,0f),Float3(s.width*0.42f,s.height*0.06f,s.length*0.42f),Float3(0.62f,0.66f,0.7f))
            part(VehiclePartRole.FIN,GameObjectType.CUBE,Float3(0f,-s.height*0.05f,-s.length*0.42f),Float3(s.width*0.08f,s.height*0.14f,0.08f),Float3(0.15f,0.18f,0.2f))
        }

        val trackRollerIds=mutableListOf<String>()
        when(kind) {
            VehicleKind.BICYCLE,VehicleKind.MOUNTAIN_BIKE,VehicleKind.ROAD_BIKE,VehicleKind.ELECTRIC_BICYCLE,VehicleKind.CARGO_BIKE,
            VehicleKind.MOTORCYCLE,VehicleKind.SPORT_BIKE,VehicleKind.CRUISER_BIKE,VehicleKind.DIRT_BIKE -> {
                part(VehiclePartRole.FRAME,GameObjectType.CYLINDER,Float3(0f,-s.height*0.08f,0f),Float3(0.07f,0.07f,s.length*0.3f),Float3(0.72f,0.12f,0.08f),Float3(90f,0f,0f))
                part(VehiclePartRole.HANDLEBAR,GameObjectType.CYLINDER,Float3(0f,s.height*0.12f,s.length*0.36f),Float3(0.05f,0.05f,s.width*0.42f),Float3(0.08f,0.08f,0.09f),Float3(0f,0f,90f))
            }
            VehicleKind.MAIN_BATTLE_TANK,VehicleKind.INFANTRY_FIGHTING_VEHICLE -> {
                val tank = kind == VehicleKind.MAIN_BATTLE_TANK
                val trackColor=Float3(0.12f,0.14f,0.11f)
                repeat(2) { side ->
                    val x=if(side==0)-1f else 1f
                    part(VehiclePartRole.TRACK,GameObjectType.CUBE,Float3(x*s.width*0.43f,-s.height*0.30f,0f),Float3(s.width*0.13f,s.height*0.22f,s.length*0.46f),trackColor)
                    repeat(12) { index ->
                        val z=-s.length*0.36f+index*(s.length*0.72f/11f)
                        part(VehiclePartRole.TRACK_LINK,GameObjectType.CUBE,Float3(x*s.width*0.43f,-s.height*0.18f,z),Float3(s.width*0.14f,s.height*0.025f,s.length*0.035f),Float3(0.18f,0.2f,0.16f))
                        part(VehiclePartRole.TRACK_LINK,GameObjectType.CUBE,Float3(x*s.width*0.43f,-s.height*0.42f,z),Float3(s.width*0.14f,s.height*0.025f,s.length*0.035f),Float3(0.18f,0.2f,0.16f))
                    }
                    repeat(3) { index ->
                        val y=-s.height*0.40f+index*s.height*0.10f
                        part(VehiclePartRole.TRACK_LINK,GameObjectType.CUBE,Float3(x*s.width*0.43f,y,s.length*0.43f),Float3(s.width*0.14f,s.height*0.035f,s.length*0.025f),Float3(0.18f,0.2f,0.16f))
                        part(VehiclePartRole.TRACK_LINK,GameObjectType.CUBE,Float3(x*s.width*0.43f,y,-s.length*0.43f),Float3(s.width*0.14f,s.height*0.035f,s.length*0.025f),Float3(0.18f,0.2f,0.16f))
                    }
                    repeat(if(tank)7 else 6) { index ->
                        val z=-s.length*0.36f+index*(s.length*0.72f/(if(tank)6 else 5))
                        val roller=part(VehiclePartRole.WHEEL,GameObjectType.CYLINDER,Float3(x*s.width*0.43f,-s.height*0.30f,z),Float3(s.height*0.17f,s.height*0.17f,0.12f),Float3(0.22f,0.24f,0.21f),Float3(0f,0f,90f))
                        trackRollerIds+=roller.id
                    }
                    val idler=part(VehiclePartRole.WHEEL,GameObjectType.CYLINDER,Float3(x*s.width*0.43f,-s.height*0.30f,s.length*0.43f),Float3(s.height*0.19f,s.height*0.19f,0.14f),Float3(0.18f,0.2f,0.17f),Float3(0f,0f,90f))
                    trackRollerIds+=idler.id
                }
                part(VehiclePartRole.BODY,GameObjectType.CUBE,Float3(0f,-s.height*0.05f,0f),Float3(s.width*0.43f,s.height*0.22f,s.length*0.42f),vehicleColor(kind),Float3(if(tank)-7f else -3f,0f,0f))
                part(VehiclePartRole.CABIN,GameObjectType.CUBE,Float3(0f,s.height*0.18f,-s.length*0.08f),Float3(s.width*0.36f,s.height*0.18f,s.length*0.22f),Float3(0.18f,0.24f,0.16f))
                if(tank) {
                    part(VehiclePartRole.TURRET,GameObjectType.CYLINDER,Float3(0f,s.height*0.38f,-s.length*0.04f),Float3(s.width*0.25f,s.height*0.12f,s.width*0.25f),Float3(0.2f,0.27f,0.17f))
                    part(VehiclePartRole.TURRET,GameObjectType.CUBE,Float3(0f,s.height*0.43f,-s.length*0.02f),Float3(s.width*0.23f,s.height*0.12f,s.length*0.17f),Float3(0.21f,0.28f,0.18f))
                    part(VehiclePartRole.ENGINE,GameObjectType.CYLINDER,Float3(0f,s.height*0.44f,s.length*0.20f),Float3(0.10f,0.10f,s.length*0.32f),Float3(0.19f,0.22f,0.17f),Float3(90f,0f,0f))
                    part(VehiclePartRole.NOSE,GameObjectType.CYLINDER,Float3(0f,s.height*0.44f,s.length*0.39f),Float3(0.075f,0.075f,s.length*0.28f),Float3(0.12f,0.14f,0.12f),Float3(90f,0f,0f))
                    part(VehiclePartRole.CABIN,GameObjectType.CYLINDER,Float3(-s.width*0.22f,s.height*0.40f,-s.length*0.20f),Float3(0.10f,0.10f,0.10f),Float3(0.08f,0.1f,0.08f))
                    part(VehiclePartRole.CABIN,GameObjectType.CYLINDER,Float3(s.width*0.22f,s.height*0.40f,-s.length*0.20f),Float3(0.10f,0.10f,0.10f),Float3(0.08f,0.1f,0.08f))
                } else part(VehiclePartRole.TURRET,GameObjectType.CYLINDER,Float3(0f,s.height*0.36f,-s.length*0.02f),Float3(s.width*0.19f,s.height*0.10f,s.width*0.19f),Float3(0.19f,0.26f,0.16f))
            }
            VehicleKind.MILITARY_JEEP,VehicleKind.ARMORED_CAR,VehicleKind.APC,VehicleKind.MILITARY_TRUCK,VehicleKind.MILITARY_TRANSPORT -> {
                repeat(2) { side ->
                    val x=if(side==0)-1f else 1f
                    part(VehiclePartRole.TRACK,GameObjectType.CUBE,Float3(x*(s.width*0.48f),-s.height*0.28f,0f),Float3(s.width*0.09f,s.height*0.18f,s.length*0.43f),Float3(0.12f,0.14f,0.11f))
                }
                part(VehiclePartRole.TURRET,GameObjectType.CYLINDER,Float3(0f,s.height*0.45f,0f),Float3(s.width*0.24f,s.height*0.16f,s.width*0.24f),Float3(0.2f,0.27f,0.16f))
            }
            VehicleKind.AMBULANCE,VehicleKind.POLICE_CAR,VehicleKind.POLICE_SUV,VehicleKind.FIRE_ENGINE,VehicleKind.FIRE_RESCUE,VehicleKind.CIVIL_DEFENCE -> {
                part(VehiclePartRole.SIREN,GameObjectType.CUBE,Float3(0f,s.height*0.82f,s.length*0.02f),Float3(s.width*0.24f,0.07f,s.length*0.07f),Float3(0.95f,0.12f,0.08f))
            }
            VehicleKind.HOT_AIR_BALLOON -> {
                part(VehiclePartRole.BODY,GameObjectType.SPHERE,Float3(0f,s.height*0.35f,0f),Float3(s.width*0.48f,s.height*0.42f,s.length*0.48f),Float3(0.85f,0.28f,0.12f))
                part(VehiclePartRole.GONDOLA,GameObjectType.CUBE,Float3(0f,-s.height*0.38f,0f),Float3(s.width*0.16f,s.height*0.12f,s.length*0.16f),Float3(0.32f,0.18f,0.08f))
            }
            VehicleKind.AIRSHIP -> {
                part(VehiclePartRole.BODY,GameObjectType.SPHERE,Float3(0f,s.height*0.15f,0f),Float3(s.width*0.46f,s.height*0.28f,s.length*0.48f),Float3(0.72f,0.74f,0.78f))
            }
            VehicleKind.ROCKET,VehicleKind.SPACE_SHUTTLE -> {
                part(VehiclePartRole.NOSE,GameObjectType.SPHERE,Float3(0f,0f,s.length*0.48f),Float3(s.width*0.22f,s.height*0.2f,s.length*0.12f),Float3(0.78f,0.8f,0.82f))
                repeat(3) { i ->
                    val a=2f*PI.toFloat()*i/3f
                    part(VehiclePartRole.FIN,GameObjectType.CUBE,Float3(cos(a)*s.width*0.25f,-s.height*0.25f,-s.length*0.32f),Float3(s.width*0.08f,s.height*0.22f,s.length*0.08f),Float3(0.72f,0.12f,0.08f),Float3(0f,0f,a*57.2958f))
                }
            }
            VehicleKind.SATELLITE,VehicleKind.SPACE_STATION -> {
                repeat(2) { side ->
                    val x=if(side==0)-1f else 1f
                    part(VehiclePartRole.SOLAR_PANEL,GameObjectType.CUBE,Float3(x*s.width*0.72f,0f,0f),Float3(s.width*0.42f,0.04f,s.length*0.38f),Float3(0.08f,0.18f,0.42f))
                }
            }
            VehicleKind.SAILBOAT -> part(VehiclePartRole.MAST,GameObjectType.CYLINDER,Float3(0f,s.height*0.7f,0f),Float3(0.06f,s.height*0.65f,0.06f),Float3(0.32f,0.22f,0.12f))
            VehicleKind.FLYING_BROOM -> {
                part(VehiclePartRole.ENGINE,GameObjectType.CYLINDER,Float3(0f,-s.height*0.2f,-s.length*0.42f),Float3(0.12f,0.12f,s.length*0.18f),Float3(0.42f,0.22f,0.08f),Float3(90f,0f,0f))
                part(VehiclePartRole.TAIL,GameObjectType.CUBE,Float3(0f,-s.height*0.2f,-s.length*0.58f),Float3(s.width*0.3f,s.height*0.16f,s.length*0.1f),Float3(0.55f,0.32f,0.12f))
            }
            else -> Unit
        }

        if(s.rotorCount>0 && (s.mobility in setOf(VehicleMobility.WATER,VehicleMobility.SUBMERGED) || kind==VehicleKind.PROPELLER_PLANE || kind==VehicleKind.SEAPLANE)) {
            val z=if(s.mobility==VehicleMobility.WATER) -s.length*0.48f else s.length*0.52f
            part(VehiclePartRole.PROPELLER,GameObjectType.CUBE,Float3(0f,-s.height*0.12f,z),Float3(s.width*0.18f,0.035f,0.045f),Float3(0.12f,0.13f,0.15f))
            part(VehiclePartRole.PROPELLER,GameObjectType.CUBE,Float3(0f,-s.height*0.12f,z),Float3(0.035f,s.height*0.18f,0.045f),Float3(0.12f,0.13f,0.15f))
        }
        val wheels=mutableListOf<String>().apply { addAll(trackRollerIds) }
        repeat(s.wheelCount) { i ->
            val side=if(i%2==0)-1f else 1f
            val row=i/2
            val axles=s.wheelCount/2
            val fraction=if(axles<=2) (if(row==0)-0.34f else 0.34f) else -0.36f+(row.toFloat()/(axles-1).coerceAtLeast(1))*0.72f
            val z=fraction*s.length
            val p=part(VehiclePartRole.WHEEL,GameObjectType.CYLINDER,Float3(side*(s.width*0.5f+0.04f),-s.height*0.25f,z),Float3(s.wheelRadius,s.wheelRadius,0.13f),Float3(0.055f,0.06f,0.065f),Float3(0f,0f,90f))
            wheels+=p.id
        }
        val rotors=parts.filter{it.vehiclePart?.role==VehiclePartRole.ROTOR || it.vehiclePart?.role==VehiclePartRole.PROPELLER}.map{it.id}
        val headLights=mutableListOf<String>()
        repeat(2) { side ->
            val lamp=scene.create(GameObjectType.LIGHT, "$name headlight ${side+1}", root.id)
            lamp.transform=ObjectTransform(Float3(if(side==0)-s.width*0.28f else s.width*0.28f,s.height*0.02f,s.length*0.48f))
            lamp.light=LightComponent(kind="SPOT",color=Float3(1f,0.94f,0.78f),intensity=0f,range=32f,spotAngleDegrees=34f,enabled=false)
            headLights+=lamp.id
        }
        val emergencyLights=mutableListOf<String>()
        val emergencyKind=kind in setOf(VehicleKind.AMBULANCE,VehicleKind.POLICE_CAR,VehicleKind.POLICE_SUV,VehicleKind.FIRE_ENGINE,VehicleKind.FIRE_RESCUE,VehicleKind.CIVIL_DEFENCE)
        if(emergencyKind) repeat(2) { side ->
            val lamp=scene.create(GameObjectType.LIGHT, "$name emergency beacon ${side+1}", root.id)
            lamp.transform=ObjectTransform(Float3(if(side==0)-s.width*0.22f else s.width*0.22f,s.height*0.82f,0f))
            lamp.light=LightComponent(kind="POINT",color=if(side==0) Float3(1f,0.04f,0.02f) else Float3(0.02f,0.18f,1f),intensity=0f,range=18f,enabled=false)
            emergencyLights+=lamp.id
        }
        val component=VehicleComponent(kind,s.mobility,s.maxSpeed,s.acceleration,s.braking,s.steeringRate,s.wheelRadius,wheels,rotors,state=VehicleMotionState(grounded=s.mobility in setOf(VehicleMobility.ROAD,VehicleMobility.RAIL,VehicleMobility.BOARD)),headLightIds=headLights,emergencyLightIds=emergencyLights)
        root.vehicle=component
        VehicleWeaponSystem.installDefault(scene, root.id)
        return VehicleBuildResult(root.id,parts.map{it.id},root.vehicle ?: component)
    }

    fun advance(scene:GameObjectScene,rootId:String,input:VehicleInput,deltaSeconds:Float):VehicleMotionState {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..0.25f)
        val root=scene.find(rootId)?:error("Vehicle root not found.")
        val v=root.vehicle?:error("GameObject is not a vehicle.")
        val spec=VehicleCatalog.spec(v.kind)
        if(deltaSeconds==0f)return v.state
        val dt=deltaSeconds
        val tuning=v.dynamics
        val roadLike=v.mobility==VehicleMobility.ROAD || v.mobility==VehicleMobility.BOARD
        val throttle=v.state.throttle+(input.throttle-v.state.throttle)*(1f-exp(-dt*4f))
        val gripAcceleration=tuning.tireGrip*9.81f
        val demandedDrive=abs(throttle*v.acceleration)
        val tractionLimited=roadLike && tuning.tractionControlEnabled && demandedDrive>gripAcceleration && abs(v.state.speed)>1f
        val effectiveThrottle=if(tractionLimited) throttle*(gripAcceleration/demandedDrive) else throttle
        val requestedBrake=input.brake*v.braking
        val loadTransfer=(requestedBrake/(9.81f*spec.length.coerceAtLeast(1f))*0.5f).coerceIn(0f,0.22f)
        val frontBrakeCapacity=gripAcceleration*(0.5f+loadTransfer)
        val rearBrakeCapacity=gripAcceleration*(0.5f-loadTransfer)
        val frontBrakeLock=roadLike && requestedBrake*tuning.frontBrakeBias>frontBrakeCapacity
        val rearBrakeLock=roadLike && requestedBrake*(1f-tuning.frontBrakeBias)>rearBrakeCapacity
        val absActive=roadLike && tuning.absEnabled && (frontBrakeLock || rearBrakeLock) && abs(v.state.speed)>0.5f
        val effectiveBrake=if(absActive)min(requestedBrake,gripAcceleration) else requestedBrake
        val frontWheelLocked=frontBrakeLock && !tuning.absEnabled
        val rearWheelLocked=rearBrakeLock && !tuning.absEnabled
        val rolling=if(roadLike) tuning.rollingResistance*abs(v.state.speed) else 0f
        val rawSpeed=v.state.speed+(effectiveThrottle*v.acceleration-sign(v.state.speed)*(effectiveBrake+rolling))*dt
        val brakingThroughZero=input.brake>0f && abs(v.state.speed)>0.001f && sign(rawSpeed)!=sign(v.state.speed)
        var speed=if(brakingThroughZero)0f else rawSpeed.coerceIn(-v.maxSpeed*0.35f,v.maxSpeed)
        val airVehicle=v.mobility==VehicleMobility.AIR
        val airSpeed=abs(v.state.speed)
        val aerodynamicDragForce=if(airVehicle) 0.5f*tuning.airDensityKgPerCubicMeter*airSpeed*airSpeed*tuning.zeroLiftDragCoefficient*tuning.wingAreaSquareMeters else 0f
        val aerodynamicDragAcceleration=if(airVehicle) aerodynamicDragForce/vehicleMass(v.mobility) else 0f
        if(airVehicle) speed=sign(speed)*(abs(speed)-aerodynamicDragAcceleration*dt).coerceAtLeast(0f)
        val wheelbase=(spec.length*0.58f).coerceAtLeast(0.8f)
        val steeringAngle=input.steering*0.55f
        var yawRate=if(roadLike && v.mobility==VehicleMobility.ROAD) {
            (speed/wheelbase*tan(steeringAngle)).toFloat()
        } else if(v.mobility==VehicleMobility.WATER || v.mobility==VehicleMobility.SUBMERGED) {
            if(abs(speed)>0.5f) input.steering*tuning.waterRudderEffectiveness*(speed/wheelbase)*(1f-0.45f*v.state.submergedFraction) else 0f
        } else {
            (input.steering*v.steeringRate*(abs(speed)/v.maxSpeed).coerceIn(0f,1f)*PI.toFloat()/180f)
        }
        if (airVehicle && abs(speed) > 5f) {
            val bankRadians=Math.toRadians(v.state.rollDegrees.toDouble()).toFloat()
            yawRate += 9.81f*tan(bankRadians)/abs(speed)
        }
        val lateralDemand=abs(speed*yawRate)
        val lateralLimited=roadLike && lateralDemand>gripAcceleration
        if(lateralLimited && abs(speed)>0.01f) yawRate*=gripAcceleration/lateralDemand
        val heading=v.state.headingDegrees+Math.toDegrees(yawRate.toDouble()).toFloat()*dt
        val a=Math.toRadians(heading.toDouble())
        val forward=Float3(sin(a).toFloat(),0f,cos(a).toFloat())
        val right=Float3(cos(a).toFloat(),0f,-sin(a).toFloat())
        val lateralAcceleration=(-v.state.lateralVelocity*min(12f,tuning.tireGrip*7f))
            .coerceIn(-gripAcceleration,gripAcceleration)
        val lateralVelocity=if(roadLike) v.state.lateralVelocity+lateralAcceleration*dt else 0f
        var velocity=Float3(forward.x*speed+right.x*lateralVelocity,0f,forward.z*speed+right.z*lateralVelocity)
        val p=root.transform.position
        var next=Float3(p.x+velocity.x*dt,p.y,p.z+velocity.z*dt)
        val halfX=spec.width*0.5f
        val halfZ=spec.length*0.5f
        val blocked=scene.environmentCollisionAt(next,Float3(halfX,spec.height*0.5f,halfZ)) || scene.all().any { obstacle ->
            if(obstacle.id==root.id || obstacle.parentId==root.id || obstacle.vehiclePart!=null || obstacle.type==GameObjectType.PLANE || !obstacle.active) false
            else {
                val c=obstacle.collider
                if(c==null || !c.enabled || c.isTrigger || obstacle.rigidBody?.isKinematic==false) false
                else {
                    val obstacleSpec=obstacle.vehicle?.let { VehicleCatalog.spec(it.kind) }
                    val hx=obstacleSpec?.let { it.width*0.5f } ?: if(c.shape==ColliderShape.BOX)0.5f*obstacle.transform.scale.x else c.radius*obstacle.transform.scale.x
                    val hz=obstacleSpec?.let { it.length*0.5f } ?: if(c.shape==ColliderShape.BOX)0.5f*obstacle.transform.scale.z else c.radius*obstacle.transform.scale.z
                    val hy=obstacleSpec?.let { it.height*0.5f } ?: if(c.shape==ColliderShape.SPHERE)c.radius*obstacle.transform.scale.y else c.height*0.5f*obstacle.transform.scale.y
                    abs(next.x-obstacle.transform.position.x)<halfX+hx &&
                        abs(next.z-obstacle.transform.position.z)<halfZ+hz &&
                        next.y-spec.height*0.5f<obstacle.transform.position.y+hy &&
                        next.y+spec.height*0.5f>obstacle.transform.position.y-hy
                }
            }
        }
        if(blocked) { next=Float3(p.x,p.y,p.z); velocity=Float3(); }
        val grounded=v.mobility in setOf(VehicleMobility.ROAD,VehicleMobility.RAIL,VehicleMobility.BOARD)
        var verticalVelocity=v.state.velocity.y
        var pitchDegrees=v.state.pitchDegrees
        var rollDegrees=v.state.rollDegrees
        var angleOfAttack=0f
        var liftForce=0f
        var dragForce=aerodynamicDragForce
        var stalled=false
        var loadFactor=1f
        var submergedFraction=0f
        var buoyancyForce=0f
        var hydrodynamicDrag=0f
        var propulsiveThrust=0f
        var waterPressure=0f
        var cavitating=false
        var suspension=emptyList<Float>()
        var contactCount=0
        val finalPosition=when(v.mobility) {
            VehicleMobility.ROAD,VehicleMobility.BOARD -> {
                val wheelSamples=v.wheelPartIds.mapNotNull { wheelId ->
                    val wheel=scene.find(wheelId) ?: return@mapNotNull null
                    val local=wheel.transform.position
                    val wx=p.x+local.x*cos(a).toFloat()+local.z*sin(a).toFloat()
                    val wz=p.z-local.x*sin(a).toFloat()+local.z*cos(a).toFloat()
                    val ground=scene.vehicleGroundHeightAt(root.id,wx,wz,p.y+spec.height+2f)
                    val wheelCenterY=p.y-spec.height*0.25f
                    Triple(ground,wheelCenterY,wheelId)
                }
                contactCount=wheelSamples.count { (ground,wheelY,_) ->
                    wheelY-v.wheelRadius<=ground+tuning.suspensionTravel && wheelY+v.wheelRadius>=ground-tuning.suspensionTravel
                }
                if(wheelSamples.isEmpty()) {
                    next.copy(y=scene.vehicleGroundHeightAt(root.id,next.x,next.z,next.y+spec.height+2f)+spec.height*0.5f)
                } else {
                    val meanGround=wheelSamples.map { it.first }.average().toFloat()
                    val targetY=meanGround+spec.height*0.5f
                    val springAcceleration=((targetY-p.y)*tuning.suspensionStiffness-verticalVelocity*tuning.suspensionDamping)
                        .coerceIn(-35f,35f)
                    verticalVelocity=(verticalVelocity+springAcceleration*dt).coerceIn(-8f,8f)
                    var sprungY=p.y+verticalVelocity*dt
                    val minY=targetY-tuning.suspensionTravel
                    if(sprungY<minY) { sprungY=minY; verticalVelocity=max(0f,verticalVelocity) }
                    if(abs(sprungY-targetY)<0.002f && abs(verticalVelocity)<0.02f) { sprungY=targetY; verticalVelocity=0f }
                    suspension=wheelSamples.map { (ground,wheelY,_) ->
                        ((ground+v.wheelRadius+tuning.suspensionTravel*0.5f-wheelY)/tuning.suspensionTravel).coerceIn(0f,1f)
                    }
                    next.copy(y=sprungY)
                }
            }
            VehicleMobility.RAIL -> next.copy(y=scene.vehicleGroundHeightAt(root.id,next.x,next.z,next.y+spec.height+2f)+spec.height*0.5f)
            VehicleMobility.WATER, VehicleMobility.SUBMERGED -> {
                val submarine=v.mobility==VehicleMobility.SUBMERGED
                val halfLength=spec.length*0.42f
                val halfBeam=spec.width*0.38f
                val halfDraft=spec.height*0.28f
                val offsets=listOf(Float3(0f,0f,halfLength),Float3(0f,0f,-halfLength),Float3(-halfBeam,0f,0f),Float3(halfBeam,0f,0f),Float3())
                val samples=offsets.map { o ->
                    val sx=p.x+o.x*cos(a).toFloat()+o.z*sin(a).toFloat()
                    val sz=p.z-o.x*sin(a).toFloat()+o.z*cos(a).toFloat()
                    scene.waterSurfaceSample(sx,sz)
                }
                val waterline=samples.map { it.height }.average().toFloat()
                submergedFraction=((waterline-(p.y-halfDraft))/(2f*halfDraft).coerceAtLeast(0.01f)).coerceIn(0f,1f)
                val target=(tuning.hullWaterlineFraction+tuning.ballastTrim).coerceIn(0.15f,0.85f)
                val mass=vehicleMass(v.mobility)
                val displacement=mass/(tuning.waterDensityKgPerCubicMeter*target)
                buoyancyForce=tuning.waterDensityKgPerCubicMeter*9.81f*displacement*submergedFraction
                val forwardSpeed=velocity.x*forward.x+velocity.z*forward.z
                val lateralSpeed=velocity.x*right.x+velocity.z*right.z
                val frontalArea=(spec.width*spec.height*0.32f).coerceAtLeast(0.2f)
                val sideArea=(spec.length*spec.height*0.24f).coerceAtLeast(0.2f)
                val fDrag=0.5f*tuning.waterDensityKgPerCubicMeter*tuning.hullDragCoefficient*frontalArea*forwardSpeed*abs(forwardSpeed)
                val lDrag=0.5f*tuning.waterDensityKgPerCubicMeter*tuning.lateralWaterDragCoefficient*sideArea*lateralSpeed*abs(lateralSpeed)
                hydrodynamicDrag=sqrt(fDrag*fDrag+lDrag*lDrag)
                propulsiveThrust=abs(effectiveThrottle)*mass*v.acceleration*tuning.propellerEfficiency
                speed=(v.state.speed+(effectiveThrottle*v.acceleration*tuning.propellerEfficiency-sign(v.state.speed)*(abs(fDrag/mass)+requestedBrake))*dt).coerceIn(-v.maxSpeed*0.65f,v.maxSpeed)
                val rollTarget=((samples[2].height-samples[3].height)/spec.width.coerceAtLeast(0.5f)*28f).coerceIn(-18f,18f)
                val pitchTarget=((samples[0].height-samples[1].height)/spec.length.coerceAtLeast(0.5f)*24f).coerceIn(-14f,14f)
                rollDegrees+=((rollTarget-rollDegrees)*2.8f+input.steering*speed*0.025f)*dt
                pitchDegrees+=(pitchTarget-pitchDegrees)*2.2f*dt
                val restoring=(target-submergedFraction)*9.81f+tuning.ballastTrim*9.81f-verticalVelocity*if(submarine)1.8f else 2.6f
                verticalVelocity=(verticalVelocity+restoring*dt).coerceIn(-12f,12f)
                if(submarine) verticalVelocity+=input.vertical*v.acceleration*dt
                cavitating=abs(speed)>(if(submarine)18f else 24f) && abs(effectiveThrottle)>0.7f
                if(cavitating) propulsiveThrust*=0.72f
                waterPressure=tuning.waterDensityKgPerCubicMeter*9.81f*(waterline-p.y).coerceAtLeast(0f)
                loadFactor=(buoyancyForce/(mass*9.81f)).coerceIn(0f,3f)
                next.copy(y=p.y+verticalVelocity*dt)
            }
            VehicleMobility.AIR -> {
                pitchDegrees=(pitchDegrees+input.pitch*28f*dt).coerceIn(-45f,45f)
                rollDegrees=(rollDegrees+input.roll*55f*dt).coerceIn(-80f,80f)
                val horizontalSpeed=sqrt(velocity.x*velocity.x+velocity.z*velocity.z)
                val flightPathAngle=Math.toDegrees(atan2(verticalVelocity.toDouble(),horizontalSpeed.coerceAtLeast(0.1f).toDouble())).toFloat()
                angleOfAttack=(pitchDegrees-flightPathAngle).coerceIn(-tuning.maxAngleOfAttackDegrees*1.8f,tuning.maxAngleOfAttackDegrees*1.8f)
                val clampedAoA=angleOfAttack.coerceIn(-tuning.maxAngleOfAttackDegrees,tuning.maxAngleOfAttackDegrees)
                val liftCoefficient=(clampedAoA*tuning.liftSlopePerDegree).coerceIn(-1.2f,1.2f)
                val dynamicPressure=0.5f*tuning.airDensityKgPerCubicMeter*airSpeed*airSpeed
                val stallRatio=(airSpeed/tuning.stallSpeedMetersPerSecond).coerceIn(0f,1f)
                stalled=airSpeed<tuning.stallSpeedMetersPerSecond || abs(angleOfAttack)>tuning.maxAngleOfAttackDegrees
                val stallEffect=if(stalled) (stallRatio*stallRatio).coerceIn(0.08f,1f)*if(abs(angleOfAttack)>tuning.maxAngleOfAttackDegrees)0.55f else 1f else 1f
                liftForce=dynamicPressure*tuning.wingAreaSquareMeters*liftCoefficient*stallEffect
                val inducedDrag=tuning.inducedDragFactor*liftCoefficient*liftCoefficient
                dragForce=dynamicPressure*tuning.wingAreaSquareMeters*(tuning.zeroLiftDragCoefficient+inducedDrag)
                val liftAcceleration=liftForce/vehicleMass(v.mobility)
                val gravity=9.81f
                verticalVelocity=(verticalVelocity+(liftAcceleration*cos(Math.toRadians(rollDegrees.toDouble())).toFloat()-gravity+input.vertical*v.acceleration)*dt).coerceIn(-120f,120f)
                loadFactor=(liftAcceleration*cos(Math.toRadians(rollDegrees.toDouble())).toFloat()/gravity).coerceIn(-5f,12f)
                next.copy(y=p.y+verticalVelocity*dt)
            }
            VehicleMobility.SPACE,VehicleMobility.SUBMERGED,VehicleMobility.HOVER -> {
                verticalVelocity=v.state.velocity.y+input.vertical*v.acceleration*dt
                next.copy(y=p.y+verticalVelocity*dt)
            }
        }
        val actualSpeed=if(blocked) 0f else speed
        if(blocked) { verticalVelocity=0f }
        val actualVelocity=if(blocked)Float3() else Float3(velocity.x,verticalVelocity,velocity.z)
        val state=VehicleMotionState(
            velocity=actualVelocity,
            speed=actualSpeed,
            headingDegrees=heading,
            wheelAngleDegrees=v.state.wheelAngleDegrees+if(v.wheelRadius>0f)Math.toDegrees((actualSpeed*dt/v.wheelRadius).toDouble()).toFloat() else 0f,
            rotorAngleDegrees=(v.state.rotorAngleDegrees+dt*if(abs(throttle)>0.05f)900f else 120f)%360f,
            throttle=throttle,
            grounded=grounded,
            lateralVelocity=lateralVelocity,
            yawRateDegrees=Math.toDegrees(yawRate.toDouble()).toFloat(),
            suspensionCompression=suspension,
            wheelContactCount=contactCount,
            absActive=absActive,
            tractionControlActive=tractionLimited,
            tireSlipRatio=if(roadLike) (lateralDemand/gripAcceleration.coerceAtLeast(0.01f)).coerceAtMost(2f) else 0f,
            frontWheelLocked=frontWheelLocked,
            rearWheelLocked=rearWheelLocked,
            pitchDegrees=if(airVehicle)pitchDegrees else input.pitch*20f,
            rollDegrees=if(airVehicle)rollDegrees else input.roll*20f,
            angleOfAttackDegrees=angleOfAttack,
            aerodynamicLiftNewtons=liftForce,
            aerodynamicDragNewtons=dragForce,
            stalled=stalled,
            loadFactor=loadFactor,
            submergedFraction=submergedFraction,
            buoyancyForceNewtons=buoyancyForce,
            hydrodynamicDragNewtons=hydrodynamicDrag,
            propulsiveThrustNewtons=propulsiveThrust,
            waterPressurePascals=waterPressure,
            cavitating=cavitating
        )
        root.transform=root.transform.copy(position=finalPosition,rotationDegrees=Float3(if(airVehicle || v.mobility in setOf(VehicleMobility.WATER,VehicleMobility.SUBMERGED))pitchDegrees else input.pitch*20f,heading+if(v.mobility in setOf(VehicleMobility.WATER,VehicleMobility.SUBMERGED))0f else input.steering*15f,if(airVehicle || v.mobility in setOf(VehicleMobility.WATER,VehicleMobility.SUBMERGED))-rollDegrees else input.roll*20f))
        root.rigidBody=root.rigidBody?.copy(linearVelocity=actualVelocity)
        val flashPhase=(v.emergencyFlashPhaseSeconds+dt)%0.8f
        root.vehicle=v.copy(input=input,state=state,emergencyFlashPhaseSeconds=flashPhase)
        if(v.emergencyLightsEnabled) {
            v.emergencyLightIds.forEachIndexed { index,id ->
                scene.find(id)?.let { lamp ->
                    val active=(index==0 && flashPhase<0.4f) || (index==1 && flashPhase>=0.4f)
                    lamp.light=lamp.light?.copy(enabled=active,intensity=if(active) 8f else 0f)
                }
            }
        }
        v.wheelPartIds.forEachIndexed { index,id ->
            scene.find(id)?.let { wheel ->
                val compression=state.suspensionCompression.getOrNull(index) ?: 0.5f
                val localY=-spec.height*0.25f+(compression-0.5f)*tuning.suspensionTravel
                val frontAxle=index%2==0
                val tracked=v.kind==VehicleKind.MAIN_BATTLE_TANK || v.kind==VehicleKind.INFANTRY_FIGHTING_VEHICLE
                val frontSteer=if(roadLike && !tracked && index<2)input.steering*32f else 0f
                val locked=if(frontAxle)state.frontWheelLocked else state.rearWheelLocked
                wheel.transform=wheel.transform.copy(
                    position=wheel.transform.position.copy(y=localY),
                    rotationDegrees=wheel.transform.rotationDegrees.copy(x=if(locked)wheel.transform.rotationDegrees.x else state.wheelAngleDegrees,y=frontSteer)
                )
            }
        }
        v.rotorPartIds.forEach { id -> scene.find(id)?.let { it.transform=it.transform.copy(rotationDegrees=it.transform.rotationDegrees.copy(y=state.rotorAngleDegrees)) } }
        if (root.vehicle?.weaponLoadout != null) {
            if (root.vehicle?.combatAI?.enabled == true) VehicleWeaponSystem.updateCombatAI(scene, rootId, dt)
            else VehicleWeaponSystem.applyInput(scene, rootId, input)
            VehicleWeaponSystem.advance(scene, rootId, dt)
        }
        return state
    }
    private fun sign(x:Float)=when { x>0.001f->1f;x< -0.001f->-1f;else->0f }
    private fun vehicleMass(m:VehicleMobility)=when(m){VehicleMobility.SPACE->1200f;VehicleMobility.WATER,VehicleMobility.SUBMERGED->1800f;else->900f}
    private fun vehicleColor(k:VehicleKind)=when(k){
        VehicleKind.AMBULANCE,VehicleKind.FIRE_ENGINE,VehicleKind.FIRE_RESCUE,VehicleKind.CIVIL_DEFENCE->Float3(0.88f,0.12f,0.1f)
        VehicleKind.POLICE_CAR,VehicleKind.POLICE_SUV->Float3(0.08f,0.18f,0.48f)
        VehicleKind.MILITARY_JEEP,VehicleKind.ARMORED_CAR,VehicleKind.APC,VehicleKind.MAIN_BATTLE_TANK,VehicleKind.INFANTRY_FIGHTING_VEHICLE,VehicleKind.MILITARY_TRUCK,VehicleKind.MILITARY_TRANSPORT->Float3(0.22f,0.3f,0.18f)
        else->Float3(0.22f,0.48f,0.72f)
    }
}
