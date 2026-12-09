package com.devimpact.gamestudio.core

import java.io.File
import java.util.UUID
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.atan2
import kotlin.math.PI
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

@Serializable
enum class GameObjectType {
    EMPTY, EMPTY_PARENT, CUBE, SPHERE, PLANE, CYLINDER, CAPSULE,
    CAMERA, LIGHT, TERRAIN, CHARACTER, PARTICLE_SYSTEM
}

@Serializable
data class ObjectTransform(
    val position: Float3 = Float3(),
    val rotationDegrees: Float3 = Float3(),
    val scale: Float3 = Float3(1f, 1f, 1f)
) {
    init {
        require(listOf(position.x, position.y, position.z, rotationDegrees.x, rotationDegrees.y,
            rotationDegrees.z, scale.x, scale.y, scale.z).all { it.isFinite() })
        require(scale.x > 0f && scale.y > 0f && scale.z > 0f)
    }
}

@Serializable
data class Float3(val x: Float = 0f, val y: Float = 0f, val z: Float = 0f)

@Serializable
data class MeshComponent(
    val primitive: GameObjectType,
    val color: Float3 = Float3(0.42f, 0.62f, 0.88f)
)

@Serializable
data class CameraComponent(
    val fieldOfViewDegrees: Float = 60f,
    val nearPlane: Float = 0.1f,
    val farPlane: Float = 1000f,
    val primary: Boolean = false
) {
    init {
        require(fieldOfViewDegrees.isFinite() && fieldOfViewDegrees in 25f..110f)
        require(nearPlane.isFinite() && nearPlane > 0f && farPlane.isFinite() && farPlane > nearPlane)
    }
}

@Serializable
data class LightComponent(
    val kind: String = "DIRECTIONAL",
    val color: Float3 = Float3(1f, 0.96f, 0.88f),
    val intensity: Float = 1f,
    val range: Float = 12f,
    val spotAngleDegrees: Float = 38f,
    val enabled: Boolean = true
) {
    init {
        require(kind in setOf("DIRECTIONAL", "POINT", "SPOT"))
        require(listOf(color.x, color.y, color.z).all { it.isFinite() && it in 0f..1f })
        require(intensity.isFinite() && intensity in 0f..16f)
        require(range.isFinite() && range > 0f)
        require(spotAngleDegrees.isFinite() && spotAngleDegrees in 1f..90f)
    }
}

@Serializable
data class TerrainComponent(
    val width: Float = 32f,
    val depth: Float = 32f,
    val resolution: Int = 32,
    val amplitude: Float = 1.5f,
    val seed: Int = 7
) {
    init {
        require(width > 0f && depth > 0f && resolution in 2..256)
        require(amplitude.isFinite() && amplitude >= 0f)
    }
}

@Serializable
data class CharacterComponent(
    val height: Float = 1.8f,
    val radius: Float = 0.35f,
    val moveSpeed: Float = 5f,
    val jumpHeight: Float = 1.2f,
    val gravity: Float = 9.81f,
    /** Maximum vertical rise accepted by one grounded movement step, in world units. */
    val stepHeight: Float = 0.35f,
    /** Maximum downward support change followed without entering a fall, in world units per frame. */
    val stepDownDistance: Float = 0.55f,
    /** Maximum ground-normal angle accepted for walking rather than sliding/blocking. */
    val maximumSlopeDegrees: Float = 50f,
    /** Ground distance travelled by the character for one complete left/right gait cycle. */
    val strideLength: Float = 1.4f,
    /** Horizontal speed at which authored Walk/Run clips play at their configured base speed. */
    val gaitReferenceSpeed: Float = 2f,
    /** Fraction of each foot cycle spent in stance and eligible for world-space foot planting. */
    val stanceRatio: Float = 0.62f
) {
    init {
        require(height > 0f && radius > 0f && moveSpeed >= 0f && jumpHeight >= 0f && gravity > 0f)
        require(stepHeight.isFinite() && stepHeight in 0f..1f)
        require(stepDownDistance.isFinite() && stepDownDistance in 0f..2f)
        require(maximumSlopeDegrees.isFinite() && maximumSlopeDegrees in 0f..89f)
        require(strideLength.isFinite() && strideLength in 0.3f..4f)
        require(gaitReferenceSpeed.isFinite() && gaitReferenceSpeed in 0.1f..12f)
        require(stanceRatio.isFinite() && stanceRatio in 0.5f..0.85f)
    }
}

data class CharacterMotionSnapshot(val position: Float3, val verticalVelocity: Float, val grounded: Boolean)

/** Reusable local-space character movement and jump controller for scene characters. */
class CharacterController3D(private val settings: CharacterComponent, movementMultiplier: Float = 1f) {
    var movementMultiplier: Float = movementMultiplier
        set(value) {
            require(value.isFinite() && value in 0.1f..3f)
            field = value
        }
    private var localPosition = Float3()
    private var verticalVelocity = 0f
    init { require(movementMultiplier.isFinite() && movementMultiplier in 0.1f..3f) }

    fun move(directionX: Float, directionZ: Float, durationSeconds: Float = 0.25f): Float3 {
        require(directionX.isFinite() && directionZ.isFinite() && durationSeconds.isFinite())
        val length = sqrt(directionX * directionX + directionZ * directionZ)
        if (length > 0.0001f && durationSeconds > 0f) {
            val distance = settings.moveSpeed * movementMultiplier * durationSeconds.coerceAtMost(2f)
            localPosition = localPosition.copy(
                x = localPosition.x + directionX / length * distance,
                z = localPosition.z + directionZ / length * distance
            )
        }
        return localPosition
    }

    fun jump(): Boolean {
        if (localPosition.y > 0.001f || verticalVelocity > 0.001f || settings.jumpHeight <= 0f) return false
        verticalVelocity = sqrt(2f * settings.gravity * settings.jumpHeight)
        return true
    }

    fun update(deltaSeconds: Float): CharacterMotionSnapshot {
        val dt = if (deltaSeconds.isFinite()) deltaSeconds.coerceIn(0f, 0.05f) else 0f
        if (verticalVelocity != 0f || localPosition.y > 0f) {
            verticalVelocity -= settings.gravity * dt
            val nextHeight = localPosition.y + verticalVelocity * dt
            if (nextHeight <= 0f) {
                localPosition = localPosition.copy(y = 0f)
                verticalVelocity = 0f
            } else {
                localPosition = localPosition.copy(y = nextHeight)
            }
        }
        return CharacterMotionSnapshot(localPosition, verticalVelocity, localPosition.y <= 0.001f)
    }

    fun snapshot() = CharacterMotionSnapshot(localPosition, verticalVelocity, localPosition.y <= 0.001f)

    fun reset() {
        localPosition = Float3()
        verticalVelocity = 0f
    }
}

@Serializable
data class ParticleSystemComponent(
    val capacity: Int = 256,
    val emissionRate: Float = 24f,
    val lifetimeSeconds: Float = 1.5f,
    val startSpeed: Float = 2f,
    val gravity: Float = 9.81f
) {
    init {
        require(capacity in 1..4096 && emissionRate.isFinite() && emissionRate >= 0f)
        require(lifetimeSeconds.isFinite() && lifetimeSeconds > 0f)
        require(startSpeed.isFinite() && startSpeed >= 0f && gravity.isFinite())
    }
}


@Serializable
enum class ColliderShape { BOX, SPHERE, CAPSULE }

@Serializable
data class MeshRendererComponent(val enabled: Boolean = true)

@Serializable
data class MeshFilterComponent(val primitive: GameObjectType = GameObjectType.CUBE, val visible: Boolean = true) {
    init { require(primitive in setOf(GameObjectType.CUBE, GameObjectType.SPHERE, GameObjectType.PLANE, GameObjectType.CYLINDER, GameObjectType.CAPSULE)) }
}

@Serializable
data class MaterialComponent(
    val color: Float3 = Float3(0.42f, 0.62f, 0.88f),
    val metallic: Float = 0f,
    val roughness: Float = 0.65f,
    val emissive: Float3 = Float3()
) {
    init {
        require(listOf(color.x,color.y,color.z,emissive.x,emissive.y,emissive.z).all { it.isFinite() && it in 0f..1f })
        require(metallic.isFinite() && metallic in 0f..1f && roughness.isFinite() && roughness in 0f..1f)
    }
}

@Serializable
data class ColliderComponent(val shape: ColliderShape = ColliderShape.BOX, val isTrigger: Boolean = false, val radius: Float = 0.5f, val height: Float = 1f, val enabled: Boolean = true, val showGizmo: Boolean = false) {
    init { require(radius.isFinite() && radius > 0f && height.isFinite() && height > 0f) }
}

@Serializable
data class RigidBodyComponent(
    val mass: Float = 1f, val useGravity: Boolean = true, val isKinematic: Boolean = false,
    val linearDamping: Float = 0.05f, val restitution: Float = 0.1f,
    val linearVelocity: Float3 = Float3()
) {
    init {
        require(mass.isFinite() && mass > 0f && linearDamping.isFinite() && linearDamping >= 0f && restitution.isFinite() && restitution in 0f..1f)
        require(listOf(linearVelocity.x, linearVelocity.y, linearVelocity.z).all { it.isFinite() })
    }
}

@Serializable
data class AudioSourceComponent(
    val filePath: String = "",
    val volume: Float = 1f,
    val loop: Boolean = false,
    val playOnStart: Boolean = false,
    val enabled: Boolean = true
) {
    init {
        require(volume.isFinite() && volume in 0f..1f)
        require(filePath.length <= 4096)
    }
}

@Serializable
data class AnimationKeyframeComponent(val timeSeconds: Float, val position: Float3 = Float3(), val rotationDegrees: Float3 = Float3(), val scale: Float3 = Float3(1f,1f,1f)) {
    init { require(timeSeconds.isFinite() && timeSeconds >= 0f && listOf(position.x,position.y,position.z,rotationDegrees.x,rotationDegrees.y,rotationDegrees.z,scale.x,scale.y,scale.z).all { it.isFinite() } && scale.x > 0f && scale.y > 0f && scale.z > 0f) }
}

@Serializable
data class AnimatorComponent(
    val enabled: Boolean = true,
    val playing: Boolean = true,
    val loop: Boolean = true,
    val speed: Float = 1f,
    val keyframes: List<AnimationKeyframeComponent> = listOf(
        AnimationKeyframeComponent(0f),
        AnimationKeyframeComponent(1f, position = Float3(0f,1f,0f))
    )
) {
    init {
        require(speed.isFinite() && speed in 0f..20f)
        require(keyframes.isNotEmpty() && keyframes.size <= 256)
        require(keyframes.first().timeSeconds == 0f) { "The first animation keyframe must start at 0 seconds." }
        require(keyframes.zipWithNext().all { it.first.timeSeconds < it.second.timeSeconds })
    }
}

@Serializable
data class ScriptComponent(
    val enabled: Boolean = true,
    val source: String = "# Per-frame commands: move x y z | rotate x y z | set-position x y z | set-rotation x y z | set-scale x y z | set-active true/false"
)

private data class ScriptInstruction(
    val command: String,
    val values: List<Float> = emptyList(),
    val booleanValue: Boolean? = null
)

/** Parses a deliberately small, safe scene-script language; no arbitrary JVM code is executed. */
private fun compileSceneScript(source: String): List<ScriptInstruction> {
    require(source.length <= 8192) { "Script is too long (maximum 8192 characters)." }
    val lines = source.lineSequence().toList()
    require(lines.size <= 128) { "A script may contain at most 128 lines." }
    return lines.mapIndexedNotNull { index, raw ->
        val line = raw.substringBefore("#").trim()
        if (line.isEmpty()) return@mapIndexedNotNull null
        val parts = line.split(Regex("\\s+"))
        val command = parts.first().lowercase()
        fun fail(message: String): Nothing = error("Script line \${index + 1}: $message")
        if (command == "set-active") {
            if (parts.size != 2) fail("Use: set-active true|false")
            val value = parts[1].toBooleanStrictOrNull() ?: fail("set-active accepts only true or false.")
            ScriptInstruction(command, booleanValue = value)
        } else {
            if (command !in setOf("move", "rotate", "set-position", "set-rotation", "set-scale")) {
                fail("Unknown command '$command'.")
            }
            if (parts.size != 4) fail("Use: $command x y z")
            val values = parts.drop(1).map { it.toFloatOrNull()?.takeIf { value -> value.isFinite() } ?: fail("Coordinates must be finite numbers.") }
            if (command == "set-scale" && values.any { it <= 0f }) fail("Scale values must be greater than zero.")
            ScriptInstruction(command, values)
        }
    }
}

@Serializable
data class SubdivisionModifierComponent(
    val enabled: Boolean = true,
    val levels: Int = 1,
    val smoothness: Float = 1f
) {
    init {
        require(levels in 1..4) { "Subdivision modifier levels must be from 1 to 4." }
        require(smoothness.isFinite() && smoothness in 0f..1f) { "Subdivision smoothness must be from 0 to 1." }
    }
}

@Serializable
data class GameObject(
    val id: String = UUID.randomUUID().toString(),
    var name: String,
    val type: GameObjectType,
    var parentId: String? = null,
    var transform: ObjectTransform = ObjectTransform(),
    var active: Boolean = true,
    var mesh: MeshComponent? = null,
    var camera: CameraComponent? = null,
    var light: LightComponent? = null,
    var terrain: TerrainComponent? = null,
    var character: CharacterComponent? = null,
    var particleSystem: ParticleSystemComponent? = null,
    var meshRenderer: MeshRendererComponent? = null,
    var meshFilter: MeshFilterComponent? = null,
    var editableMesh: EditableMesh? = null,
    var material: MaterialComponent? = null,
    var collider: ColliderComponent? = null,
    var rigidBody: RigidBodyComponent? = null,
    var audioSource: AudioSourceComponent? = null,
    var animator: AnimatorComponent? = null,
    var script: ScriptComponent? = null,
    var subdivisionModifier: SubdivisionModifierComponent? = null,
    var autoRig: AutoRigComponent? = null,
    var facialRig: FacialRigComponent? = null,
    var facialBlendShapes: FacialBlendShapeComponent? = null,
    var rigAnimation: RigAnimationComponent? = null,
    var animationStateMachine: AnimationStateMachineComponent? = null,
    var characterControllerState: CharacterControllerState? = null,
    var footIkSettings: FootIkSettings? = null,
    var footPlantState: FootPlantState? = null,
    var hairGroom: HairGroomComponent? = null,
    var garment: GarmentComponent? = null,
    var clothSimulation: ClothSimulationComponent? = null,
    var garmentSkinning: GarmentSkinningComponent? = null,
    var garmentFitReport: GarmentFitReport? = null,
    var accessory: AccessoryComponent? = null,
    var weaponAttachment: WeaponAttachmentComponent? = null,
    var characterBalanceSettings: CharacterBalanceSettings? = null,
    var characterBalanceState: CharacterBalanceState? = null,
    var bodyPartCollisionSettings: BodyPartCollisionSettings? = null,
    var bodyPartCollisionState: BodyPartCollisionState? = null,
    var secondaryMotionSettings: SecondaryMotionSettings? = null,
    var secondaryMotionState: SecondaryMotionState? = null,
    var bodyPhysicsConstraintSettings: BodyPhysicsConstraintSettings? = null,
    var bodyPhysicsConstraintState: BodyPhysicsConstraintState? = null,
    var surfacePhysics: SurfacePhysicsComponent? = null,
    var characterEnvironmentState: CharacterEnvironmentState? = null,
    var vehicle: VehicleComponent? = null,
    var vehiclePart: VehiclePartComponent? = null,
    var vehicleWeaponMount: VehicleWeaponMountComponent? = null,
    var railTrack: RailTrackComponent? = null,
    var railTrain: RailTrainComponent? = null,
    var infantryEquipment: InfantryEquipmentComponent? = null,
    var fieldStealth: FieldStealthComponent? = null,
    var fieldSignal: FieldSignalComponent? = null,
    var fieldIntegrity: FieldIntegrityComponent? = null
) {
    init {
        require(id.isNotBlank() && name.isNotBlank())
        require(vehicle == null || (rigidBody != null && collider != null && mesh != null)) { "A vehicle root requires a renderable mesh, collider and rigid body." }
        require(vehiclePart == null || (mesh != null && parentId != null)) { "A vehicle part must be a renderable child of its vehicle root." }
        require(rigidBody == null || collider != null) { "A Rigidbody requires a Collider." }
        require(accessory == null || (mesh != null && editableMesh != null)) {
            "An accessory requires a renderable object and editable mesh geometry."
        }
        require(weaponAttachment == null || (mesh != null && editableMesh != null)) { "A weapon attachment requires a renderable object with editable geometry." }
        require(weaponAttachment?.characterId == null || parentId == weaponAttachment.characterId) { "An equipped weapon must be parented to its target character." }
        require(accessory?.characterId == null || parentId == accessory.characterId) {
            "An attached accessory must be parented to its target character."
        }
        require(secondaryMotionSettings == null || accessory != null) {
            "Secondary motion settings can only be assigned to an accessory or strap."
        }
        require(surfacePhysics == null || type == GameObjectType.TERRAIN || collider != null) {
            "Surface Physics requires a Terrain or an object with a Collider."
        }
        when (type) {
            GameObjectType.CUBE, GameObjectType.SPHERE, GameObjectType.PLANE,
            GameObjectType.CYLINDER, GameObjectType.CAPSULE, GameObjectType.CHARACTER ->
                require(mesh != null) { "$type requires a mesh component." }
            GameObjectType.CAMERA -> require(camera != null)
            GameObjectType.LIGHT -> require(light != null)
            GameObjectType.TERRAIN -> require(terrain != null && mesh != null)
            GameObjectType.PARTICLE_SYSTEM -> require(particleSystem != null)
            else -> Unit
        }
    }
}

@Serializable
data class SceneSettings(
    val gridVisible: Boolean = true,
    val gridSize: Float = 1f,
    val gridExtent: Int = 20,
    val snapToGrid: Boolean = false,
    val ambientIntensity: Float = 0.22f,
    val environmentColor: Float3 = Float3(0.035f, 0.045f, 0.075f),
    val environmentEnabled: Boolean = true
) {
    init {
        require(gridSize.isFinite() && gridSize in 0.1f..100f && gridExtent in 1..200)
        require(ambientIntensity.isFinite() && ambientIntensity in 0f..1f)
        require(listOf(environmentColor.x, environmentColor.y, environmentColor.z).all { it.isFinite() && it in 0f..1f })
    }
}

@Serializable
data class GameObjectSceneDocument(
    val formatVersion: Int = 1,
    val objects: List<GameObject> = emptyList(),
    val settings: SceneSettings = SceneSettings(),
    val resourceGathering: GatheringSnapshot = GatheringSnapshot(),
    val farming: FarmingSnapshot = FarmingSnapshot(),
    val fieldOperations: FieldOperationsSnapshot = FieldOperationsSnapshot(),
    val hunting: HuntGatherSnapshot = HuntGatherSnapshot(),
    val foodService:FoodServiceSnapshot = FoodServiceSnapshot(),
    val miningIndustry:MiningIndustrySnapshot = MiningIndustrySnapshot(),
    val financeProperty:FinancePropertySnapshot = FinancePropertySnapshot(),
    val businessOperations:BusinessOperationsSnapshot = BusinessOperationsSnapshot()
) {
    init { require(formatVersion == 1) }
}

/** Mutable scene graph with referential integrity and cycle-safe parenting. */
class GameObjectScene(initial: GameObjectSceneDocument = GameObjectSceneDocument()) {
    private val entries = linkedMapOf<String, GameObject>()
    var resourceGatheringSnapshot: GatheringSnapshot = initial.resourceGathering
    var farmingSnapshot: FarmingSnapshot = initial.farming
    var fieldOperationsSnapshot: FieldOperationsSnapshot = initial.fieldOperations
    var huntingSnapshot: HuntGatherSnapshot = initial.hunting
    var foodServiceSnapshot:FoodServiceSnapshot=initial.foodService
    var miningIndustrySnapshot:MiningIndustrySnapshot=initial.miningIndustry
    var financePropertySnapshot:FinancePropertySnapshot=initial.financeProperty
    private var financePropertyRuntime:FinancePropertySystem=FinancePropertySystem(initial.financeProperty)
    fun financePropertySystem():FinancePropertySystem=financePropertyRuntime
    fun bindFinanceProperty(runtime:FinancePropertySystem=FinancePropertySystem(financePropertySnapshot)) { financePropertyRuntime=runtime;financePropertySnapshot=runtime.snapshot() }
    var businessOperationsSnapshot:BusinessOperationsSnapshot=initial.businessOperations
    private var businessOperationsRuntime:BusinessOperationsSystem=BusinessOperationsSystem(initial.businessOperations)
    fun businessOperationsSystem():BusinessOperationsSystem=businessOperationsRuntime
    fun bindBusinessOperations(runtime:BusinessOperationsSystem=BusinessOperationsSystem(businessOperationsSnapshot)) { businessOperationsRuntime=runtime;businessOperationsSnapshot=runtime.snapshot() }
    private var miningIndustryRuntime:MiningIndustrySystem=MiningIndustrySystem(initial.miningIndustry)
    fun miningIndustrySystem():MiningIndustrySystem=miningIndustryRuntime
    fun bindMiningIndustry(runtime:MiningIndustrySystem=MiningIndustrySystem(miningIndustrySnapshot)) { miningIndustryRuntime=runtime;miningIndustrySnapshot=runtime.snapshot() }
    private var foodServiceRuntime:FoodServiceSystem=FoodServiceSystem(initial.foodService)
    fun foodServiceSystem():FoodServiceSystem=foodServiceRuntime
    fun bindFoodService(runtime:FoodServiceSystem=FoodServiceSystem(foodServiceSnapshot)) { foodServiceRuntime=runtime;foodServiceSnapshot=runtime.snapshot() }
    private var huntingSimulationRuntime: HuntingGatheringSystem? = HuntingGatheringSystem(initial.hunting)
    fun bindHuntingSimulation(runtime:HuntingGatheringSystem=HuntingGatheringSystem(huntingSnapshot)) { huntingSimulationRuntime=runtime;huntingSnapshot=runtime.snapshot() }
    fun huntingGatheringSystem():HuntingGatheringSystem? = huntingSimulationRuntime
    fun unbindHuntingSimulation() { huntingSimulationRuntime?.let { huntingSnapshot=it.snapshot() };huntingSimulationRuntime=null }
    private var societySimulationRuntime: SocietySimulationRuntime? = null
    private var farmingSimulationRuntime: FarmingLivestockSystem? = FarmingLivestockSystem(initial.farming)
    fun bindFarmingSimulation(runtime: FarmingLivestockSystem = FarmingLivestockSystem(farmingSnapshot)) {
        farmingSimulationRuntime = runtime
        farmingSnapshot = runtime.snapshot()
    }
    fun farmingLivestockSystem(): FarmingLivestockSystem? = farmingSimulationRuntime
    fun unbindFarmingSimulation() {
        farmingSimulationRuntime?.let { farmingSnapshot = it.snapshot() }
        farmingSimulationRuntime = null
    }

    /** Binds society, police, fines, population and civilization growth to fixed world-physics ticks. */
    fun bindSocietySimulation(runtime: SocietySimulationRuntime) { societySimulationRuntime = runtime }
    fun societySimulationRuntime(): SocietySimulationRuntime? = societySimulationRuntime
    fun unbindSocietySimulation() { societySimulationRuntime = null }
    /** Runtime-only cloth state; never serialized as a replacement for the garment bind mesh. */
    private val clothRuntimes = mutableMapOf<String, ClothSimulationRuntime>()
    /** Transient spring velocities; only settings and the last inspectable state are serialized. */
    private val secondaryMotionRuntimes = mutableMapOf<String, SecondaryMotionRuntime>()
    /** Collision primitives generated by the environment system (roads, sidewalks and buildings). */
    private var environmentPhysicsAssets: List<EnvironmentAsset> = emptyList()
    private var environmentPhysicsColliders: List<EnvironmentCollider> = emptyList()
    private val environmentAssetObjectIds = mutableMapOf<String,String>()
    /** Shared water state consumed by rigid bodies and character controllers. */
    private var waterSimulation = WaterSimulationRuntime(
        EnvironmentWorldSettings(),
        terrainHeightAt = { x, z ->
            sampleGroundContact(x, 10000f, z, "__water_probe__", 10000f)?.second?.y
                ?: (EnvironmentWorldSettings().seaLevel - 2f)
        }
    )
    private var marineHydrology: MarineHydrologyGeologySystem? = null
    private var fluidSimulation: IncompressibleFluid3D? = null
    private var multiphaseMaterialSimulation: MultiphaseMaterialSimulation? = null
    private val multiphaseSurfaceObjectIds = mutableMapOf<String,String>()
    var lastMultiphaseAdvance: MultiphaseAdvanceReport? = null
        private set
    private var survivalGameplayRuntime: SurvivalGameplayRuntime? = null
    private var medicalEmergencyRuntime: MedicalEmergencySystem? = null
    var lastMedicalEmergencyUpdate: MedicalEmergencyUpdate? = null
        private set
    var lastSurvivalGameplayUpdates: List<SurvivalGameplayUpdate> = emptyList()
        private set
    private var hazardSimulation: PollutionFireDisasterSystem? = null
    private var combustionSimulation: ThermalCombustionSystem? = null
    private val combustionFieldSolver = CombustionFieldSolver()
    var lastCombustionAdvance: CombustionAdvanceReport? = null
        private set
    var lastCombustionFieldReports: List<CombustionFieldReport> = emptyList()
        private set
    var lastMaterialAutoRegistration: MaterialAutoRegistrationReport? = null
        private set
    private var hazardDestruction: EnvironmentDestructionSystem? = null
    private var hazardCharacterHealth: Map<String,CharacterHealthState> = emptyMap()
    var lastHazardAdvance: HazardAdvanceResult? = null
        private set

    /** Bind hazards once; the fixed-step advanceWorldPhysics loop then advances them automatically. */
    fun bindHazardSimulation(system:PollutionFireDisasterSystem=PollutionFireDisasterSystem(),
        destruction:EnvironmentDestructionSystem?=null,
        characterHealth:Map<String,CharacterHealthState> = emptyMap()) {
        hazardSimulation=system
        hazardDestruction=destruction
        hazardCharacterHealth=characterHealth.toMap()
        val registered=system.terrainCells().map{it.id}.toMutableSet()
        entries.values.filter{it.active&&it.type==GameObjectType.TERRAIN&&it.terrain!=null}.forEach{obj->
            val t=obj.terrain!!
            val nx=8;val nz=8
            val cellWidth=t.width*obj.transform.scale.x/nx
            val cellDepth=t.depth*obj.transform.scale.z/nz
            val vertices=obj.editableMesh?.vertices.orEmpty()
            fun sampleHeight(worldX:Float,worldZ:Float):Float {
                if(vertices.isEmpty())return obj.transform.position.y
                val lx=(worldX-obj.transform.position.x)/obj.transform.scale.x
                val lz=(worldZ-obj.transform.position.z)/obj.transform.scale.z
                val nearest=vertices.minByOrNull{v->(v.x-lx)*(v.x-lx)+(v.z-lz)*(v.z-lz)}
                    ?:return obj.transform.position.y
                return obj.transform.position.y+nearest.y*obj.transform.scale.y
            }
            for(z in 0 until nz)for(x in 0 until nx) {
                val id="scene-hazard-terrain-${obj.id}-${x}-${z}"
                if(!registered.add(id))continue
                val px=obj.transform.position.x+(x+0.5f-nx*0.5f)*cellWidth
                val pz=obj.transform.position.z+(z+0.5f-nz*0.5f)*cellDepth
                val elevation=sampleHeight(px,pz)
                val gradientX=(sampleHeight(px+cellWidth,pz)-sampleHeight(px-cellWidth,pz))/(2f*cellWidth)
                val gradientZ=(sampleHeight(px,pz+cellDepth)-sampleHeight(px,pz-cellDepth))/(2f*cellDepth)
                val gradient=sqrt(gradientX*gradientX+gradientZ*gradientZ)
                val slope=(atan(gradient)*180f/PI.toFloat()).coerceIn(0f,89f)
                val downhillLength=sqrt(gradientX*gradientX+gradientZ*gradientZ).coerceAtLeast(0.0001f)
                val downhill=if(gradient<0.0001f)Float3(0.7f,0f,0.7f) else Float3(-gradientX/downhillLength,0f,-gradientZ/downhillLength)
                system.registerTerrainCell(HazardTerrainCell(id,Float3(px,elevation,pz),
                    (min(cellWidth,cellDepth)*0.55f).coerceAtLeast(0.1f),elevation,
                    slopeDegrees=slope,downhillDirection=downhill))
            }
        }
    }

    fun bindMarineHydrology(system:MarineHydrologyGeologySystem) { marineHydrology=system }
    fun marineHydrologySystem():MarineHydrologyGeologySystem? = marineHydrology
    fun unbindMarineHydrology() { marineHydrology=null }

    /** Binds the 3-D pressure-projected fluid domain to the fixed-step world physics loop. */
    fun bindFluidSimulation(system:IncompressibleFluid3D) { fluidSimulation=system }
    fun fluidSimulationRuntime():IncompressibleFluid3D? = fluidSimulation
    fun unbindFluidSimulation() { fluidSimulation=null }

    /** Binds liquid, gas and solid phase simulation to every fixed world-physics step. */
    fun bindMultiphaseMaterialSimulation(system: MultiphaseMaterialSimulation = MultiphaseMaterialSimulation()) {
        if (system.materialIds().isEmpty()) {
            listOf(PhaseMaterial.water(), PhaseMaterial.air(), PhaseMaterial.iron(), PhaseMaterial.rock()).forEach(system::registerMaterial)
        }
        multiphaseMaterialSimulation = system
        system.syncSceneObstacles(this)
    }
    fun multiphaseMaterialRuntime(): MultiphaseMaterialSimulation? = multiphaseMaterialSimulation
    fun unbindMultiphaseMaterialSimulation() {
        multiphaseSurfaceObjectIds.values.toList().forEach { remove(it) }
        multiphaseSurfaceObjectIds.clear()
        multiphaseMaterialSimulation = null
        lastMultiphaseAdvance = null
    }

    /** Binds needs, hygiene, health, weather exposure, inventory and emergency assessment to fixed physics steps. */
    fun bindSurvivalGameplay(runtime: SurvivalGameplayRuntime) {
        survivalGameplayRuntime = runtime
        all().filter { it.active && it.type == GameObjectType.CHARACTER && it.character != null }
            .forEach { runtime.registerCharacter(this, it.id) }
    }
    fun survivalGameplayRuntime(): SurvivalGameplayRuntime? = survivalGameplayRuntime
    fun bindMedicalEmergency(
        system: MedicalEmergencySystem,
        createDefaultInfrastructure: Boolean = true,
        center: Float3 = Float3()
    ) {
        require(survivalGameplayRuntime != null) { "Bind survival gameplay before medical emergency simulation." }
        if (createDefaultInfrastructure && system.snapshot().hospitals.isEmpty()) {
            system.createHospital(this, "auto-medical-center", "Medical Center", center)
        }
        if (createDefaultInfrastructure && all().none { it.vehicle?.kind == VehicleKind.AMBULANCE }) {
            system.createAmbulance(this, "Emergency Ambulance", Float3(center.x + 5f, center.y, center.z + 7f))
        }
        val registeredCrews = system.advancedCareSnapshot().ambulanceCrews.map { it.ambulanceId }.toSet()
        all().filter { it.active && it.vehicle?.kind == VehicleKind.AMBULANCE && it.id !in registeredCrews }
            .forEach { ambulance ->
                system.configureAmbulanceCrew(ambulance.id, paramedics = 2, firstAidKits = 3, bandages = 6, oxygenUnits = 2)
            }
        medicalEmergencyRuntime = system
    }

    /** Creates a working hospital and ambulance fleet, then binds the medical runtime to fixed physics. */
    fun bootstrapMedicalEmergency(
        system: MedicalEmergencySystem,
        center: Float3 = Float3(),
        ambulanceCount: Int = 1
    ): MedicalInfrastructure {
        require(survivalGameplayRuntime != null) { "Bind survival gameplay before bootstrapping medical infrastructure." }
        require(ambulanceCount in 1..12)
        val hospital = system.createHospital(this, "default-medical-center", "Medical Center", center)
        val ambulances = (0 until ambulanceCount).map { index ->
            val offset = (index + 1) * 4f
            val ambulanceId = system.createAmbulance(
                this, "Ambulance ${index + 1}",
                Float3(center.x + offset, center.y, center.z + 7f)
            )
            system.configureAmbulanceCrew(ambulanceId, 2, 3, 6, 2)
            ambulanceId
        }
        bindMedicalEmergency(system, createDefaultInfrastructure = false)
        return MedicalInfrastructure(hospital.id, ambulances)
    }
    fun medicalEmergencySystem(): MedicalEmergencySystem? = medicalEmergencyRuntime
    fun unbindMedicalEmergency() { medicalEmergencyRuntime = null; lastMedicalEmergencyUpdate = null }
    fun unbindSurvivalGameplay() {
        survivalGameplayRuntime = null
        lastSurvivalGameplayUpdates = emptyList()
    }

    fun hazardSimulationSystem():PollutionFireDisasterSystem? = hazardSimulation

    fun bindCombustionSimulation(system:ThermalCombustionSystem=ThermalCombustionSystem()) {
        combustionSimulation=system
        lastMaterialAutoRegistration=system.autoRegisterSceneMaterials(this)
    }
    fun combustionRuntime():ThermalCombustionSystem? = combustionSimulation
    fun unbindCombustionSimulation() {
        combustionSimulation=null
        lastCombustionAdvance=null
        lastCombustionFieldReports=emptyList()
        lastMaterialAutoRegistration=null
    }

    fun updateHazardCharacterHealth(states:Map<String,CharacterHealthState>) {
        hazardCharacterHealth=states.toMap()
    }

    fun unbindHazardSimulation() {
        hazardSimulation=null;hazardDestruction=null;hazardCharacterHealth=emptyMap();lastHazardAdvance=null
    }

    init {
        initial.objects.forEach { obj ->
            require(entries.putIfAbsent(obj.id, obj.copy()) == null) { "Duplicate GameObject id: ${obj.id}" }
        }
        validateGraph()
    }

    fun all(): List<GameObject> = entries.values.toList()

    /** Creates a fully componentized procedural vehicle and its editable mesh parts. */
    fun createVehicle(kind: VehicleKind, name: String = kind.name.replace('_', ' '), position: Float3 = Float3()): VehicleBuildResult =
        VehicleSystem.create(this, kind, name, position)

    /** Synchronizes equipped headlamps to real scene spot lights consumed by the OpenGL renderer. */
    private fun syncInfantryEquipmentLighting() {
        val characters = entries.values.filter { it.type == GameObjectType.CHARACTER }.toList()
        val validLightNames = characters.map { "runtime-headlamp-" + it.id }.toSet()
        entries.values.filter { it.name.startsWith("runtime-headlamp-") && it.name !in validLightNames }
            .toList().forEach { remove(it.id) }
        characters.forEach { character ->
            val item = character.infantryEquipment?.items?.firstOrNull { it.kind == InfantryEquipmentKind.HEADLAMP }
            val lightName = "runtime-headlamp-" + character.id
            val existing = entries.values.firstOrNull { it.name == lightName }
            if (item == null) {
                existing?.let { remove(it.id) }
                return@forEach
            }
            val lamp = existing ?: create(GameObjectType.LIGHT, lightName)
            val rotation = character.transform.rotationDegrees
            val yaw = Math.toRadians(rotation.y.toDouble())
            val pitch = Math.toRadians(rotation.x.toDouble())
            val forwardX = (kotlin.math.sin(yaw) * kotlin.math.cos(pitch)).toFloat()
            val forwardY = (-kotlin.math.sin(pitch)).toFloat()
            val forwardZ = (-kotlin.math.cos(yaw) * kotlin.math.cos(pitch)).toFloat()
            val origin = character.transform.position
            val height = character.character?.height ?: 1.8f
            lamp.transform = ObjectTransform(
                position = Float3(origin.x + forwardX * 0.38f, origin.y + height * 0.78f + forwardY * 0.38f, origin.z + forwardZ * 0.38f),
                rotationDegrees = rotation
            )
            val working = character.active && !item.broken
            val condition = item.condition
            lamp.active = working
            lamp.light = LightComponent(
                kind = "SPOT",
                color = Float3(1f, 0.91f, 0.72f),
                intensity = if (working) 5f * condition else 0f,
                range = (18f * condition).coerceAtLeast(0.1f),
                spotAngleDegrees = 38f,
                enabled = working
            )
        }
    }

    /** Advances vehicle controls and synchronizes its wheel and rotor parts. */
    fun advanceVehicle(rootId: String, input: VehicleInput, deltaSeconds: Float): VehicleMotionState =
        VehicleSystem.advance(this, rootId, input, deltaSeconds)

    fun setVehicleLighting(rootId: String, headlights: Boolean, emergency: Boolean) {
        val root=entries[rootId] ?: error("Vehicle root not found.")
        val vehicle=root.vehicle ?: error("GameObject is not a vehicle.")
        vehicle.headLightIds.forEach { id -> entries[id]?.let { lamp -> lamp.light=lamp.light?.copy(enabled=headlights,intensity=if(headlights) 5f else 0f) } }
        vehicle.emergencyLightIds.forEachIndexed { index,id ->
            entries[id]?.let { lamp ->
                val phaseOn=emergency && (if(index==0) vehicle.emergencyFlashPhaseSeconds<0.4f else vehicle.emergencyFlashPhaseSeconds>=0.4f)
                lamp.light=lamp.light?.copy(enabled=phaseOn,intensity=if(phaseOn) 8f else 0f)
            }
        }
        root.vehicle=vehicle.copy(headLightsEnabled=headlights,emergencyLightsEnabled=emergency)
    }

    fun setVehicleSiren(rootId: String, enabled: Boolean) {
        val root=entries[rootId] ?: error("Vehicle root not found.")
        val vehicle=root.vehicle ?: error("GameObject is not a vehicle.")
        require(vehicle.emergencyLightIds.isNotEmpty()) { "Siren is available only on emergency vehicles." }
        root.vehicle=vehicle.copy(sirenEnabled=enabled)
    }


    /** Stores player/AI input; advanceWorldPhysics consumes it on every fixed physics step. */
    fun setVehicleInput(rootId: String, input: VehicleInput) {
        val vehicle = entries[rootId] ?: error("Vehicle root not found.")
        val component = vehicle.vehicle ?: error("GameObject is not a vehicle.")
        vehicle.vehicle = component.copy(input = input)
    }

    /** Starts persistent waypoint-based autonomous driving for a vehicle. */
    fun startVehicleAutopilot(
        rootId: String,
        destinations: List<Float3>,
        targetSpeed: Float = 8f,
        waypointRadius: Float = 2.5f
    ) = VehicleNavigationSystem.start(this, rootId, destinations, targetSpeed, waypointRadius)

    /** Cancels autonomous control and applies service braking before manual takeover. */
    fun stopVehicleAutopilot(rootId: String) = VehicleNavigationSystem.stop(this, rootId)

    /** Advances autonomous navigation and vehicle physics together on each fixed simulation step. */
    fun advanceVehicleSimulations(deltaSeconds: Float) {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..0.25f)
        entries.values.filter { it.active && it.vehicle != null }.map { it.id }.forEach { id ->
            val obj = entries[id] ?: return@forEach
            if (obj.railTrain != null) {
                RailwaySystem.advance(this, id, deltaSeconds)
            } else {
                val vehicle = entries[id]?.vehicle ?: return@forEach
                val input = if (vehicle.navigation?.enabled == true) {
                    VehicleNavigationSystem.advance(this, id, deltaSeconds)
                } else vehicle.input
                VehicleSystem.advance(this, id, input, deltaSeconds)
            }
        }
    }

    fun createRailTrack(name: String, points: List<Float3>, type: RailTrackType = RailTrackType.STANDARD): RailTrackBuildResult =
        RailwaySystem.createTrack(this, name, points, type)

    fun assignRailRoute(trainId: String, trackIds: List<String>, requestedSpeed: Float = 20f) =
        RailwaySystem.assignRoute(this, trainId, trackIds, requestedSpeed)

    fun advanceRailTrain(trainId: String, deltaSeconds: Float): RailTrainComponent =
        RailwaySystem.advance(this, trainId, deltaSeconds)

    fun roots(): List<GameObject> = entries.values.filter { it.parentId == null }
    fun find(id: String): GameObject? = entries[id]
    fun children(parentId: String): List<GameObject> = entries.values.filter { it.parentId == parentId }

    /** Registers the actual collision volumes produced for roads, sidewalks and buildings. */
    fun environmentPhysicsAssets(): List<EnvironmentAsset> = environmentPhysicsAssets.toList()

    fun setEnvironmentCollisionAssets(assets: List<EnvironmentAsset>) {
        environmentPhysicsAssets = assets.toList()
        environmentPhysicsColliders = assets.filter { it.kind != EnvironmentAssetKind.TERRAIN && it.kind != EnvironmentAssetKind.MOUNTAIN }
            .flatMap { it.colliders }.filterNot { it.isTrigger }
    }

    /** Creates a renderable scene object from generated environment geometry and registers its collision assets. */
    fun instantiateEnvironmentAsset(asset: EnvironmentAsset): GameObject {
        val existingId = environmentAssetObjectIds[asset.id]
        val obj = existingId?.let { entries[it] } ?: create(GameObjectType.CUBE, asset.id).also {
            environmentAssetObjectIds[asset.id] = it.id
        }
        obj.name = asset.id
        obj.mesh = MeshComponent(GameObjectType.CUBE, asset.material.baseColor)
        obj.meshRenderer = MeshRendererComponent()
        obj.meshFilter = MeshFilterComponent(GameObjectType.CUBE)
        obj.editableMesh = asset.mesh
        obj.material = MaterialComponent(asset.material.baseColor, asset.material.metallic, asset.material.roughness)
        obj.collider = null
        setEnvironmentCollisionAssets(environmentPhysicsAssets.filterNot { it.id == asset.id } + asset)
        return obj
    }

    fun updateEnvironmentAsset(asset: EnvironmentAsset): GameObject {
        require(environmentAssetObjectIds.containsKey(asset.id)) { "Environment asset is not instantiated in this scene." }
        return instantiateEnvironmentAsset(asset)
    }

    /** Door interaction changes the visible mesh and the collision set together. */
    fun setEnvironmentDoorOpen(assetId: String, doorId: String, open: Boolean): GameObject {
        val asset = environmentPhysicsAssets.firstOrNull { it.id == assetId }
            ?: error("Environment asset is not registered in this scene: $assetId")
        return updateEnvironmentAsset(BuildingInteriorSystem.setDoorOpen(asset, doorId, open))
    }

    /** Binds a generated/persisted environment world directly to scene collision and water physics. */
    fun vehicleGroundHeightAt(vehicleId: String, x: Float, z: Float, probeY: Float): Float =
        sampleGroundContact(x,probeY,z,vehicleId,10000f)?.second?.y ?: 0f

    fun environmentCollisionAt(center: Float3, halfExtents: Float3): Boolean =
        environmentPhysicsColliders.any { collider ->
            collider.surface == EnvironmentSurface.BUILDING &&
                abs(center.x-collider.center.x) < halfExtents.x+collider.halfExtents.x &&
                abs(center.y-collider.center.y) < halfExtents.y+collider.halfExtents.y &&
                abs(center.z-collider.center.z) < halfExtents.z+collider.halfExtents.z
        }

    fun attachEnvironmentWorld(world: EnvironmentWorldDocument) {
        setEnvironmentCollisionAssets(world.assets)
        configureWaterPhysics(world.settings)
        if(hazardSimulation==null)bindHazardSimulation()
    }

    /** Configures the shared water solver; its shoreline depth samples the scene's terrain/colliders. */
    fun configureWaterPhysics(
        worldSettings: EnvironmentWorldSettings,
        settings: WaterSimulationSettings = WaterSimulationSettings()
    ) {
        waterSimulation = WaterSimulationRuntime(worldSettings, settings) { x, z ->
            sampleGroundContact(x, worldSettings.seaLevel + 10000f, z, "__water_probe__", 20000f)
                ?.second?.y ?: (worldSettings.seaLevel - 2f)
        }
    }

    fun addWaterImpulse(x: Float, z: Float, radius: Float, amplitude: Float): Long =
        waterSimulation.addImpulse(x, z, radius, amplitude)

    fun waterSurfaceSample(x: Float, z: Float): WaterSurfaceSample = waterSimulation.sample(x, z)

    /**
     * Unified fixed-step world update: rigid bodies collide with triangle terrain, road/building
     * collision volumes and water; character movement then consumes the same contact world.
     */
    fun advanceWorldPhysics(deltaSeconds: Float) {
        require(deltaSeconds.isFinite() && deltaSeconds >= 0f)
        val physics = PhysicsSettingsRuntime.current
        val total = deltaSeconds.coerceAtMost(1f)
        if (total <= 0f) return
        val steps = ceil(total / physics.fixedDelta).toInt().coerceAtLeast(1)
        val dt = total / steps
        repeat(steps) {
            societySimulationRuntime?.advance(dt)
            farmingSimulationRuntime?.let { farm ->
                farm.advance(this,dt)
    package com.devimpact.gamestudio.core

import java.io.File
import java.util.UUID
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.sqrt
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.atan2
import kotlin.math.PI
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

@Serializable
enum class GameObjectType {
    EMPTY, EMPTY_PARENT, CUBE, SPHERE, PLANE, CYLINDER, CAPSULE,
    CAMERA, LIGHT, TERRAIN, CHARACTER, PARTICLE_SYSTEM
}

@Serializable
data class ObjectTransform(
    val position: Float3 = Float3(),
    val rotationDegrees: Float3 = Float3(),
    val scale: Float3 = Float3(1f, 1f, 1f)
) {
    init {
        require(listOf(position.x, position.y, position.z, rotationDegrees.x, rotationDegrees.y,
            rotationDegrees.z, scale.x, scale.y, scale.z).all { it.isFinite() })
        require(scale.x > 0f && scale.y > 0f && scale.z > 0f)
    }
}

@Serializable
data class Float3(val x: Float = 0f, val y: Float = 0f, val z: Float = 0f)

@Serializable
data class MeshComponent(
    val primitive: GameObjectType,
    val color: Float3 = Float3(0.42f, 0.62f, 0.88f)
)

@Serializable
data class CameraComponent(
    val fieldOfViewDegrees: Float = 60f,
    val nearPlane: Float = 0.1f,
    val farPlane: Float = 1000f,
    val primary: Boolean = false
) {
    init {
        require(fieldOfViewDegrees.isFinite() && fieldOfViewDegrees in 25f..110f)
        require(nearPlane.isFinite() && nearPlane > 0f && farPlane.isFinite() && farPlane > nearPlane)
    }
}

@Serializable
data class LightComponent(
    val kind: String = "DIRECTIONAL",
    val color: Float3 = Float3(1f, 0.96f, 0.88f),
    val intensity: Float = 1f,
    val range: Float = 12f,
    val spotAngleDegrees: Float = 38f,
    val enabled: Boolean = true
) {
    init {
        require(kind in setOf("DIRECTIONAL", "POINT", "SPOT"))
        require(listOf(color.x, color.y, color.z).all { it.isFinite() && it in 0f..1f })
        require(intensity.isFinite() && intensity in 0f..16f)
        require(range.isFinite() && range > 0f)
        require(spotAngleDegrees.isFinite() && spotAngleDegrees in 1f..90f)
    }
}

@Serializable
data class TerrainComponent(
    val width: Float = 32f,
    val depth: Float = 32f,
    val resolution: Int = 32,
    val amplitude: Float = 1.5f,
    val seed: Int = 7
) {
    init {
        require(width > 0f && depth > 0f && resolution in 2..256)
        require(amplitude.isFinite() && amplitude >= 0f)
    }
}

@Serializable
data class CharacterComponent(
    val height: Float = 1.8f,
    val radius: Float = 0.35f,
    val moveSpeed: Float = 5f,
    val jumpHeight: Float = 1.2f,
    val gravity: Float = 9.81f,
    /** Maximum vertical rise accepted by one grounded movement step, in world units. */
    val stepHeight: Float = 0.35f,
    /** Maximum downward support change followed without entering a fall, in world units per frame. */
    val stepDownDistance: Float = 0.55f,
    /** Maximum ground-normal angle accepted for walking rather than sliding/blocking. */
    val maximumSlopeDegrees: Float = 50f,
    /** Ground distance travelled by the character for one complete left/right gait cycle. */
    val strideLength: Float = 1.4f,
    /** Horizontal speed at which authored Walk/Run clips play at their configured base speed. */
    val gaitReferenceSpeed: Float = 2f,
    /** Fraction of each foot cycle spent in stance and eligible for world-space foot planting. */
    val stanceRatio: Float = 0.62f
) {
    init {
        require(height > 0f && radius > 0f && moveSpeed >= 0f && jumpHeight >= 0f && gravity > 0f)
        require(stepHeight.isFinite() && stepHeight in 0f..1f)
        require(stepDownDistance.isFinite() && stepDownDistance in 0f..2f)
        require(maximumSlopeDegrees.isFinite() && maximumSlopeDegrees in 0f..89f)
        require(strideLength.isFinite() && strideLength in 0.3f..4f)
        require(gaitReferenceSpeed.isFinite() && gaitReferenceSpeed in 0.1f..12f)
        require(stanceRatio.isFinite() && stanceRatio in 0.5f..0.85f)
    }
}

data class CharacterMotionSnapshot(val position: Float3, val verticalVelocity: Float, val grounded: Boolean)

/** Reusable local-space character movement and jump controller for scene characters. */
class CharacterController3D(private val settings: CharacterComponent, movementMultiplier: Float = 1f) {
    var movementMultiplier: Float = movementMultiplier
        set(value) {
            require(value.isFinite() && value in 0.1f..3f)
            field = value
        }
    private var localPosition = Float3()
    private var verticalVelocity = 0f
    init { require(movementMultiplier.isFinite() && movementMultiplier in 0.1f..3f) }

    fun move(directionX: Float, directionZ: Float, durationSeconds: Float = 0.25f): Float3 {
        require(directionX.isFinite() && directionZ.isFinite() && durationSeconds.isFinite())
        val length = sqrt(directionX * directionX + directionZ * directionZ)
        if (length > 0.0001f && durationSeconds > 0f) {
            val distance = settings.moveSpeed * movementMultiplier * durationSeconds.coerceAtMost(2f)
            localPosition = localPosition.copy(
                x = localPosition.x + directionX / length * distance,
                z = localPosition.z + directionZ / length * distance
            )
        }
        return localPosition
    }

    fun jump(): Boolean {
        if (localPosition.y > 0.001f || verticalVelocity > 0.001f || settings.jumpHeight <= 0f) return false
        verticalVelocity = sqrt(2f * settings.gravity * settings.jumpHeight)
        return true
    }

    fun update(deltaSeconds: Float): CharacterMotionSnapshot {
        val dt = if (deltaSeconds.isFinite()) deltaSeconds.coerceIn(0f, 0.05f) else 0f
        if (verticalVelocity != 0f || localPosition.y > 0f) {
            verticalVelocity -= settings.gravity * dt
            val nextHeight = localPosition.y + verticalVelocity * dt
            if (nextHeight <= 0f) {
                localPosition = localPosition.copy(y = 0f)
                verticalVelocity = 0f
            } else {
                localPosition = localPosition.copy(y = nextHeight)
            }
        }
        return CharacterMotionSnapshot(localPosition, verticalVelocity, localPosition.y <= 0.001f)
    }

    fun snapshot() = CharacterMotionSnapshot(localPosition, verticalVelocity, localPosition.y <= 0.001f)

    fun reset() {
        localPosition = Float3()
        verticalVelocity = 0f
    }
}

@Serializable
data class ParticleSystemComponent(
    val capacity: Int = 256,
    val emissionRate: Float = 24f,
    val lifetimeSeconds: Float = 1.5f,
    val startSpeed: Float = 2f,
    val gravity: Float = 9.81f
) {
    init {
        require(capacity in 1..4096 && emissionRate.isFinite() && emissionRate >= 0f)
        require(lifetimeSeconds.isFinite() && lifetimeSeconds > 0f)
        require(startSpeed.isFinite() && startSpeed >= 0f && gravity.isFinite())
    }
}


@Serializable
enum class ColliderShape { BOX, SPHERE, CAPSULE }

@Serializable
data class MeshRendererComponent(val enabled: Boolean = true)

@Serializable
data class MeshFilterComponent(val primitive: GameObjectType = GameObjectType.CUBE, val visible: Boolean = true) {
    init { require(primitive in setOf(GameObjectType.CUBE, GameObjectType.SPHERE, GameObjectType.PLANE, GameObjectType.CYLINDER, GameObjectType.CAPSULE)) }
}

@Serializable
data class MaterialComponent(
    val color: Float3 = Float3(0.42f, 0.62f, 0.88f),
    val metallic: Float = 0f,
    val roughness: Float = 0.65f,
    val emissive: Float3 = Float3()
) {
    init {
        require(listOf(color.x,color.y,color.z,emissive.x,emissive.y,emissive.z).all { it.isFinite() && it in 0f..1f })
        require(metallic.isFinite() && metallic in 0f..1f && roughness.isFinite() && roughness in 0f..1f)
    }
}

@Serializable
data class ColliderComponent(val shape: ColliderShape = ColliderShape.BOX, val isTrigger: Boolean = false, val radius: Float = 0.5f, val height: Float = 1f, val enabled: Boolean = true, val showGizmo: Boolean = false) {
    init { require(radius.isFinite() && radius > 0f && height.isFinite() && height > 0f) }
}

@Serializable
data class RigidBodyComponent(
    val mass: Float = 1f, val useGravity: Boolean = true, val isKinematic: Boolean = false,
    val linearDamping: Float = 0.05f, val restitution: Float = 0.1f,
    val linearVelocity: Float3 = Float3()
) {
    init {
        require(mass.isFinite() && mass > 0f && linearDamping.isFinite() && linearDamping >= 0f && restitution.isFinite() && restitution in 0f..1f)
        require(listOf(linearVelocity.x, linearVelocity.y, linearVelocity.z).all { it.isFinite() })
    }
}

@Serializable
data class AudioSourceComponent(
    val filePath: String = "",
    val volume: Float = 1f,
    val loop: Boolean = false,
    val playOnStart: Boolean = false,
    val enabled: Boolean = true
) {
    init {
        require(volume.isFinite() && volume in 0f..1f)
        require(filePath.length <= 4096)
    }
}

@Serializable
data class AnimationKeyframeComponent(val timeSeconds: Float, val position: Float3 = Float3(), val rotationDegrees: Float3 = Float3(), val scale: Float3 = Float3(1f,1f,1f)) {
    init { require(timeSeconds.isFinite() && timeSeconds >= 0f && listOf(position.x,position.y,position.z,rotationDegrees.x,rotationDegrees.y,rotationDegrees.z,scale.x,scale.y,scale.z).all { it.isFinite() } && scale.x > 0f && scale.y > 0f && scale.z > 0f) }
}

@Serializable
data class AnimatorComponent(
    val enabled: Boolean = true,
    val playing: Boolean = true,
    val loop: Boolean = true,
    val speed: Float = 1f,
    val keyframes: List<AnimationKeyframeComponent> = listOf(
        AnimationKeyframeComponent(0f),
        AnimationKeyframeComponent(1f, position = Float3(0f,1f,0f))
    )
) {
    init {
        require(speed.isFinite() && speed in 0f..20f)
        require(keyframes.isNotEmpty() && keyframes.size <= 256)
        require(keyframes.first().timeSeconds == 0f) { "The first animation keyframe must start at 0 seconds." }
        require(keyframes.zipWithNext().all { it.first.timeSeconds < it.second.timeSeconds })
    }
}

@Serializable
data class ScriptComponent(
    val enabled: Boolean = true,
    val source: String = "# Per-frame commands: move x y z | rotate x y z | set-position x y z | set-rotation x y z | set-scale x y z | set-active true/false"
)

private data class ScriptInstruction(
    val command: String,
    val values: List<Float> = emptyList(),
    val booleanValue: Boolean? = null
)

/** Parses a deliberately small, safe scene-script language; no arbitrary JVM code is executed. */
private fun compileSceneScript(source: String): List<ScriptInstruction> {
    require(source.length <= 8192) { "Script is too long (maximum 8192 characters)." }
    val lines = source.lineSequence().toList()
    require(lines.size <= 128) { "A script may contain at most 128 lines." }
    return lines.mapIndexedNotNull { index, raw ->
        val line = raw.substringBefore("#").trim()
        if (line.isEmpty()) return@mapIndexedNotNull null
        val parts = line.split(Regex("\\s+"))
        val command = parts.first().lowercase()
        fun fail(message: String): Nothing = error("Script line \${index + 1}: $message")
        if (command == "set-active") {
            if (parts.size != 2) fail("Use: set-active true|false")
            val value = parts[1].toBooleanStrictOrNull() ?: fail("set-active accepts only true or false.")
            ScriptInstruction(command, booleanValue = value)
        } else {
            if (command !in setOf("move", "rotate", "set-position", "set-rotation", "set-scale")) {
                fail("Unknown command '$command'.")
            }
            if (parts.size != 4) fail("Use: $command x y z")
            val values = parts.drop(1).map { it.toFloatOrNull()?.takeIf { value -> value.isFinite() } ?: fail("Coordinates must be finite numbers.") }
            if (command == "set-scale" && values.any { it <= 0f }) fail("Scale values must be greater than zero.")
            ScriptInstruction(command, values)
        }
    }
}

@Serializable
data class SubdivisionModifierComponent(
    val enabled: Boolean = true,
    val levels: Int = 1,
    val smoothness: Float = 1f
) {
    init {
        require(levels in 1..4) { "Subdivision modifier levels must be from 1 to 4." }
        require(smoothness.isFinite() && smoothness in 0f..1f) { "Subdivision smoothness must be from 0 to 1." }
    }
}

@Serializable
data class GameObject(
    val id: String = UUID.randomUUID().toString(),
    var name: String,
    val type: GameObjectType,
    var parentId: String? = null,
    var transform: ObjectTransform = ObjectTransform(),
    var active: Boolean = true,
    var mesh: MeshComponent? = null,
    var camera: CameraComponent? = null,
    var light: LightComponent? = null,
    var terrain: TerrainComponent? = null,
    var character: CharacterComponent? = null,
    var particleSystem: ParticleSystemComponent? = null,
    var meshRenderer: MeshRendererComponent? = null,
    var meshFilter: MeshFilterComponent? = null,
    var editableMesh: EditableMesh? = null,
    var material: MaterialComponent? = null,
    var collider: ColliderComponent? = null,
    var rigidBody: RigidBodyComponent? = null,
    var audioSource: AudioSourceComponent? = null,
    var animator: AnimatorComponent? = null,
    var script: ScriptComponent? = null,
    var subdivisionModifier: SubdivisionModifierComponent? = null,
    var autoRig: AutoRigComponent? = null,
    var facialRig: FacialRigComponent? = null,
    var facialBlendShapes: FacialBlendShapeComponent? = null,
    var rigAnimation: RigAnimationComponent? = null,
    var animationStateMachine: AnimationStateMachineComponent? = null,
    var characterControllerState: CharacterControllerState? = null,
    var footIkSettings: FootIkSettings? = null,
    var footPlantState: FootPlantState? = null,
    var hairGroom: HairGroomComponent? = null,
    var garment: GarmentComponent? = null,
    var clothSimulation: ClothSimulationComponent? = null,
    var garmentSkinning: GarmentSkinningComponent? = null,
    var garmentFitReport: GarmentFitReport? = null,
    var accessory: AccessoryComponent? = null,
    var weaponAttachment: WeaponAttachmentComponent? = null,
    var characterBalanceSettings: CharacterBalanceSettings? = null,
    var characterBalanceState: CharacterBalanceState? = null,
    var bodyPartCollisionSettings: BodyPartCollisionSettings? = null,
    var bodyPartCollisionState: BodyPartCollisionState? = null,
    var secondaryMotionSettings: SecondaryMotionSettings? = null,
    var secondaryMotionState: SecondaryMotionState? = null,
    var bodyPhysicsConstraintSettings: BodyPhysicsConstraintSettings? = null,
    var bodyPhysicsConstraintState: BodyPhysicsConstraintState? = null,
    var surfacePhysics: SurfacePhysicsComponent? = null,
    var characterEnvironmentState: CharacterEnvironmentState? = null,
    var vehicle: VehicleComponent? = null,
    var vehiclePart: VehiclePartComponent? = null,
    var vehicleWeaponMount: VehicleWeaponMountComponent? = null,
    var railTrack: RailTrackComponent? = null,
    var railTrain: RailTrainComponent? = null,
    var infantryEquipment: InfantryEquipmentComponent? = null,
    var fieldStealth: FieldStealthComponent? = null,
    var fieldSignal: FieldSignalComponent? = null,
    var fieldIntegrity: FieldIntegrityComponent? = null
) {
    init {
        require(id.isNotBlank() && name.isNotBlank())
        require(vehicle == null || (rigidBody != null && collider != null && mesh != null)) { "A vehicle root requires a renderable mesh, collider and rigid body." }
        require(vehiclePart == null || (mesh != null && parentId != null)) { "A vehicle part must be a renderable child of its vehicle root." }
        require(rigidBody == null || collider != null) { "A Rigidbody requires a Collider." }
        require(accessory == null || (mesh != null && editableMesh != null)) {
            "An accessory requires a renderable object and editable mesh geometry."
        }
        require(weaponAttachment == null || (mesh != null && editableMesh != null)) { "A weapon attachment requires a renderable object with editable geometry." }
        require(weaponAttachment?.characterId == null || parentId == weaponAttachment.characterId) { "An equipped weapon must be parented to its target character." }
        require(accessory?.characterId == null || parentId == accessory.characterId) {
            "An attached accessory must be parented to its target character."
        }
        require(secondaryMotionSettings == null || accessory != null) {
            "Secondary motion settings can only be assigned to an accessory or strap."
        }
        require(surfacePhysics == null || type == GameObjectType.TERRAIN || collider != null) {
            "Surface Physics requires a Terrain or an object with a Collider."
        }
        when (type) {
            GameObjectType.CUBE, GameObjectType.SPHERE, GameObjectType.PLANE,
            GameObjectType.CYLINDER, GameObjectType.CAPSULE, GameObjectType.CHARACTER ->
                require(mesh != null) { "$type requires a mesh component." }
            GameObjectType.CAMERA -> require(camera != null)
            GameObjectType.LIGHT -> require(light != null)
            GameObjectType.TERRAIN -> require(terrain != null && mesh != null)
            GameObjectType.PARTICLE_SYSTEM -> require(particleSystem != null)
            else -> Unit
        }
    }
}

@Serializable
data class SceneSettings(
    val gridVisible: Boolean = true,
    val gridSize: Float = 1f,
    val gridExtent: Int = 20,
    val snapToGrid: Boolean = false,
    val ambientIntensity: Float = 0.22f,
    val environmentColor: Float3 = Float3(0.035f, 0.045f, 0.075f),
    val environmentEnabled: Boolean = true
) {
    init {
        require(gridSize.isFinite() && gridSize in 0.1f..100f && gridExtent in 1..200)
        require(ambientIntensity.isFinite() && ambientIntensity in 0f..1f)
        require(listOf(environmentColor.x, environmentColor.y, environmentColor.z).all { it.isFinite() && it in 0f..1f })
    }
}

@Serializable
data class GameObjectSceneDocument(
    val formatVersion: Int = 1,
    val objects: List<GameObject> = emptyList(),
    val settings: SceneSettings = SceneSettings(),
    val resourceGathering: GatheringSnapshot = GatheringSnapshot(),
    val farming: FarmingSnapshot = FarmingSnapshot(),
    val fieldOperations: FieldOperationsSnapshot = FieldOperationsSnapshot(),
    val hunting: HuntGatherSnapshot = HuntGatherSnapshot()
) {
    init { require(formatVersion == 1) }
}

/** Mutable scene graph with referential integrity and cycle-safe parenting. */
class GameObjectScene(initial: GameObjectSceneDocument = GameObjectSceneDocument()) {
    private val entries = linkedMapOf<String, GameObject>()
    var resourceGatheringSnapshot: GatheringSnapshot = initial.resourceGathering
    var farmingSnapshot: FarmingSnapshot = initial.farming
    var fieldOperationsSnapshot: FieldOperationsSnapshot = initial.fieldOperations
    var huntingSnapshot: HuntGatherSnapshot = initial.hunting
    private var huntingSimulationRuntime: HuntingGatheringSystem? = HuntingGatheringSystem(initial.hunting)
    fun bindHuntingSimulation(runtime:HuntingGatheringSystem=HuntingGatheringSystem(huntingSnapshot)) { huntingSimulationRuntime=runtime;huntingSnapshot=runtime.snapshot() }
    fun huntingGatheringSystem():HuntingGatheringSystem? = huntingSimulationRuntime
    fun unbindHuntingSimulation() { huntingSimulationRuntime?.let { huntingSnapshot=it.snapshot() };huntingSimulationRuntime=null }
    private var societySimulationRuntime: SocietySimulationRuntime? = null
    private var farmingSimulationRuntime: FarmingLivestockSystem? = FarmingLivestockSystem(initial.farming)
    fun bindFarmingSimulation(runtime: FarmingLivestockSystem = FarmingLivestockSystem(farmingSnapshot)) {
        farmingSimulationRuntime = runtime
        farmingSnapshot = runtime.snapshot()
    }
    fun farmingLivestockSystem(): FarmingLivestockSystem? = farmingSimulationRuntime
    fun unbindFarmingSimulation() {
        farmingSimulationRuntime?.let { farmingSnapshot = it.snapshot() }
        farmingSimulationRuntime = null
    }

    /** Binds society, police, fines, population and civilization growth to fixed world-physics ticks. */
    fun bindSocietySimulation(runtime: SocietySimulationRuntime) { societySimulationRuntime = runtime }
    fun societySimulationRuntime(): SocietySimulationRuntime? = societySimulationRuntime
    fun unbindSocietySimulation() { societySimulationRuntime = null }
    /** Runtime-only cloth state; never serialized as a replacement for the garment bind mesh. */
    private val clothRuntimes = mutableMapOf<String, ClothSimulationRuntime>()
    /** Transient spring velocities; only settings and the last inspectable state are serialized. */
    private val secondaryMotionRuntimes = mutableMapOf<String, SecondaryMotionRuntime>()
    /** Collision primitives generated by the environment system (roads, sidewalks and buildings). */
    private var environmentPhysicsAssets: List<EnvironmentAsset> = emptyList()
    private var environmentPhysicsColliders: List<EnvironmentCollider> = emptyList()
    private val environmentAssetObjectIds = mutableMapOf<String,String>()
    /** Shared water state consumed by rigid bodies and character controllers. */
    private var waterSimulation = WaterSimulationRuntime(
        EnvironmentWorldSettings(),
        terrainHeightAt = { x, z ->
            sampleGroundContact(x, 10000f, z, "__water_probe__", 10000f)?.second?.y
                ?: (EnvironmentWorldSettings().seaLevel - 2f)
        }
    )
    private var marineHydrology: MarineHydrologyGeologySystem? = null
    private var fluidSimulation: IncompressibleFluid3D? = null
    private var multiphaseMaterialSimulation: MultiphaseMaterialSimulation? = null
    private val multiphaseSurfaceObjectIds = mutableMapOf<String,String>()
    var lastMultiphaseAdvance: MultiphaseAdvanceReport? = null
        private set
    private var survivalGameplayRuntime: SurvivalGameplayRuntime? = null
    private var medicalEmergencyRuntime: MedicalEmergencySystem? = null
    var lastMedicalEmergencyUpdate: MedicalEmergencyUpdate? = null
        private set
    var lastSurvivalGameplayUpdates: List<SurvivalGameplayUpdate> = emptyList()
        private set
    private var hazardSimulation: PollutionFireDisasterSystem? = null
    private var combustionSimulation: ThermalCombustionSystem? = null
    private val combustionFieldSolver = CombustionFieldSolver()
    var lastCombustionAdvance: CombustionAdvanceReport? = null
        private set
    var lastCombustionFieldReports: List<CombustionFieldReport> = emptyList()
        private set
    var lastMaterialAutoRegistration: MaterialAutoRegistrationReport? = null
        private set
    private var hazardDestruction: EnvironmentDestructionSystem? = null
    private var hazardCharacterHealth: Map<String,CharacterHealthState> = emptyMap()
    var lastHazardAdvance: HazardAdvanceResult? = null
        private set

    /** Bind hazards once; the fixed-step advanceWorldPhysics loop then advances them automatically. */
    fun bindHazardSimulation(system:PollutionFireDisasterSystem=PollutionFireDisasterSystem(),
        destruction:EnvironmentDestructionSystem?=null,
        characterHealth:Map<String,CharacterHealthState> = emptyMap()) {
        hazardSimulation=system
        hazardDestruction=destruction
        hazardCharacterHealth=characterHealth.toMap()
        val registered=system.terrainCells().map{it.id}.toMutableSet()
        entries.values.filter{it.active&&it.type==GameObjectType.TERRAIN&&it.terrain!=null}.forEach{obj->
            val t=obj.terrain!!
            val nx=8;val nz=8
            val cellWidth=t.width*obj.transform.scale.x/nx
            val cellDepth=t.depth*obj.transform.scale.z/nz
            val vertices=obj.editableMesh?.vertices.orEmpty()
            fun sampleHeight(worldX:Float,worldZ:Float):Float {
                if(vertices.isEmpty())return obj.transform.position.y
                val lx=(worldX-obj.transform.position.x)/obj.transform.scale.x
                val lz=(worldZ-obj.transform.position.z)/obj.transform.scale.z
                val nearest=vertices.minByOrNull{v->(v.x-lx)*(v.x-lx)+(v.z-lz)*(v.z-lz)}
                    ?:return obj.transform.position.y
                return obj.transform.position.y+nearest.y*obj.transform.scale.y
            }
            for(z in 0 until nz)for(x in 0 until nx) {
                val id="scene-hazard-terrain-${obj.id}-${x}-${z}"
                if(!registered.add(id))continue
                val px=obj.transform.position.x+(x+0.5f-nx*0.5f)*cellWidth
                val pz=obj.transform.position.z+(z+0.5f-nz*0.5f)*cellDepth
                val elevation=sampleHeight(px,pz)
                val gradientX=(sampleHeight(px+cellWidth,pz)-sampleHeight(px-cellWidth,pz))/(2f*cellWidth)
                val gradientZ=(sampleHeight(px,pz+cellDepth)-sampleHeight(px,pz-cellDepth))/(2f*cellDepth)
                val gradient=sqrt(gradientX*gradientX+gradientZ*gradientZ)
                val slope=(atan(gradient)*180f/PI.toFloat()).coerceIn(0f,89f)
                val downhillLength=sqrt(gradientX*gradientX+gradientZ*gradientZ).coerceAtLeast(0.0001f)
                val downhill=if(gradient<0.0001f)Float3(0.7f,0f,0.7f) else Float3(-gradientX/downhillLength,0f,-gradientZ/downhillLength)
                system.registerTerrainCell(HazardTerrainCell(id,Float3(px,elevation,pz),
                    (min(cellWidth,cellDepth)*0.55f).coerceAtLeast(0.1f),elevation,
                    slopeDegrees=slope,downhillDirection=downhill))
            }
        }
    }

    fun bindMarineHydrology(system:MarineHydrologyGeologySystem) { marineHydrology=system }
    fun marineHydrologySystem():MarineHydrologyGeologySystem? = marineHydrology
    fun unbindMarineHydrology() { marineHydrology=null }

    /** Binds the 3-D pressure-projected fluid domain to the fixed-step world physics loop. */
    fun bindFluidSimulation(system:IncompressibleFluid3D) { fluidSimulation=system }
    fun fluidSimulationRuntime():IncompressibleFluid3D? = fluidSimulation
    fun unbindFluidSimulation() { fluidSimulation=null }

    /** Binds liquid, gas and solid phase simulation to every fixed world-physics step. */
    fun bindMultiphaseMaterialSimulation(system: MultiphaseMaterialSimulation = MultiphaseMaterialSimulation()) {
        if (system.materialIds().isEmpty()) {
            listOf(PhaseMaterial.water(), PhaseMaterial.air(), PhaseMaterial.iron(), PhaseMaterial.rock()).forEach(system::registerMaterial)
        }
        multiphaseMaterialSimulation = system
        system.syncSceneObstacles(this)
    }
    fun multiphaseMaterialRuntime(): MultiphaseMaterialSimulation? = multiphaseMaterialSimulation
    fun unbindMultiphaseMaterialSimulation() {
        multiphaseSurfaceObjectIds.values.toList().forEach { remove(it) }
        multiphaseSurfaceObjectIds.clear()
        multiphaseMaterialSimulation = null
        lastMultiphaseAdvance = null
    }

    /** Binds needs, hygiene, health, weather exposure, inventory and emergency assessment to fixed physics steps. */
    fun bindSurvivalGameplay(runtime: SurvivalGameplayRuntime) {
        survivalGameplayRuntime = runtime
        all().filter { it.active && it.type == GameObjectType.CHARACTER && it.character != null }
            .forEach { runtime.registerCharacter(this, it.id) }
    }
    fun survivalGameplayRuntime(): SurvivalGameplayRuntime? = survivalGameplayRuntime
    fun bindMedicalEmergency(
        system: MedicalEmergencySystem,
        createDefaultInfrastructure: Boolean = true,
        center: Float3 = Float3()
    ) {
        require(survivalGameplayRuntime != null) { "Bind survival gameplay before medical emergency simulation." }
        if (createDefaultInfrastructure && system.snapshot().hospitals.isEmpty()) {
            system.createHospital(this, "auto-medical-center", "Medical Center", center)
        }
        if (createDefaultInfrastructure && all().none { it.vehicle?.kind == VehicleKind.AMBULANCE }) {
            system.createAmbulance(this, "Emergency Ambulance", Float3(center.x + 5f, center.y, center.z + 7f))
        }
        val registeredCrews = system.advancedCareSnapshot().ambulanceCrews.map { it.ambulanceId }.toSet()
        all().filter { it.active && it.vehicle?.kind == VehicleKind.AMBULANCE && it.id !in registeredCrews }
            .forEach { ambulance ->
                system.configureAmbulanceCrew(ambulance.id, paramedics = 2, firstAidKits = 3, bandages = 6, oxygenUnits = 2)
            }
        medicalEmergencyRuntime = system
    }

    /** Creates a working hospital and ambulance fleet, then binds the medical runtime to fixed physics. */
    fun bootstrapMedicalEmergency(
        system: MedicalEmergencySystem,
        center: Float3 = Float3(),
        ambulanceCount: Int = 1
    ): MedicalInfrastructure {
        require(survivalGameplayRuntime != null) { "Bind survival gameplay before bootstrapping medical infrastructure." }
        require(ambulanceCount in 1..12)
        val hospital = system.createHospital(this, "default-medical-center", "Medical Center", center)
        val ambulances = (0 until ambulanceCount).map { index ->
            val offset = (index + 1) * 4f
            val ambulanceId = system.createAmbulance(
                this, "Ambulance ${index + 1}",
                Float3(center.x + offset, center.y, center.z + 7f)
            )
            system.configureAmbulanceCrew(ambulanceId, 2, 3, 6, 2)
            ambulanceId
        }
        bindMedicalEmergency(system, createDefaultInfrastructure = false)
        return MedicalInfrastructure(hospital.id, ambulances)
    }
    fun medicalEmergencySystem(): MedicalEmergencySystem? = medicalEmergencyRuntime
    fun unbindMedicalEmergency() { medicalEmergencyRuntime = null; lastMedicalEmergencyUpdate = null }
    fun unbindSurvivalGameplay() {
        survivalGameplayRuntime = null
        lastSurvivalGameplayUpdates = emptyList()
    }

    fun hazardSimulationSystem():PollutionFireDisasterSystem? = hazardSimulation

    fun bindCombustionSimulation(system:ThermalCombustionSystem=ThermalCombustionSystem()) {
        combustionSimulation=system
        lastMaterialAutoRegistration=system.autoRegisterSceneMaterials(this)
    }
    fun combustionRuntime():ThermalCombustionSystem? = combustionSimulation
    fun unbindCombustionSimulation() {
        combustionSimulation=null
        lastCombustionAdvance=null
        lastCombustionFieldReports=emptyList()
        lastMaterialAutoRegistration=null
    }

    fun updateHazardCharacterHealth(states:Map<String,CharacterHealthState>) {
        hazardCharacterHealth=states.toMap()
    }

    fun unbindHazardSimulation() {
        hazardSimulation=null;hazardDestruction=null;hazardCharacterHealth=emptyMap();lastHazardAdvance=null
    }

    init {
        initial.objects.forEach { obj ->
            require(entries.putIfAbsent(obj.id, obj.copy()) == null) { "Duplicate GameObject id: ${obj.id}" }
        }
        validateGraph()
    }

    fun all(): List<GameObject> = entries.values.toList()

    /** Creates a fully componentized procedural vehicle and its editable mesh parts. */
    fun createVehicle(kind: VehicleKind, name: String = kind.name.replace('_', ' '), position: Float3 = Float3()): VehicleBuildResult =
        VehicleSystem.create(this, kind, name, position)

    /** Synchronizes equipped headlamps to real scene spot lights consumed by the OpenGL renderer. */
    private fun syncInfantryEquipmentLighting() {
        val characters = entries.values.filter { it.type == GameObjectType.CHARACTER }.toList()
        val validLightNames = characters.map { "runtime-headlamp-" + it.id }.toSet()
        entries.values.filter { it.name.startsWith("runtime-headlamp-") && it.name !in validLightNames }
            .toList().forEach { remove(it.id) }
        characters.forEach { character ->
            val item = character.infantryEquipment?.items?.firstOrNull { it.kind == InfantryEquipmentKind.HEADLAMP }
            val lightName = "runtime-headlamp-" + character.id
            val existing = entries.values.firstOrNull { it.name == lightName }
            if (item == null) {
                existing?.let { remove(it.id) }
                return@forEach
            }
            val lamp = existing ?: create(GameObjectType.LIGHT, lightName)
            val rotation = character.transform.rotationDegrees
            val yaw = Math.toRadians(rotation.y.toDouble())
            val pitch = Math.toRadians(rotation.x.toDouble())
            val forwardX = (kotlin.math.sin(yaw) * kotlin.math.cos(pitch)).toFloat()
            val forwardY = (-kotlin.math.sin(pitch)).toFloat()
            val forwardZ = (-kotlin.math.cos(yaw) * kotlin.math.cos(pitch)).toFloat()
            val origin = character.transform.position
            val height = character.character?.height ?: 1.8f
            lamp.transform = ObjectTransform(
                position = Float3(origin.x + forwardX * 0.38f, origin.y + height * 0.78f + forwardY * 0.38f, origin.z + forwardZ * 0.38f),
                rotationDegrees = rotation
            )
            val working = character.active && !item.broken
            val condition = item.condition
            lamp.active = working
            lamp.light = LightComponent(
                kind = "SPOT",
                color = Float3(1f, 0.91f, 0.72f),
                intensity = if (working) 5f * condition else 0f,
                range = (18f * condition).coerceAtLeast(0.1f),
                spotAngleDegrees = 38f,
                enabled = working
            )
        }
    }

    /** Advances vehicle controls and synchronizes its wheel and rotor parts. */
    fun advanceVehicle(rootId: String, input: VehicleInput, deltaSeconds: Float): VehicleMotionState =
        VehicleSystem.advance(this, rootId, input, deltaSeconds)

    fun setVehicleLighting(rootId: String, headlights: Boolean, emergency: Boolean) {
        val root=entries[rootId] ?: error("Vehicle root not found.")
        val vehicle=root.vehicle ?: error("GameObject is not a vehicle.")
        vehicle.headLightIds.forEach { id -> entries[id]?.let { lamp -> lamp.light=lamp.light?.copy(enabled=headlights,intensity=if(headlights) 5f else 0f) } }
        vehicle.emergencyLightIds.forEachIndexed { index,id ->
            entries[id]?.let { lamp ->
                val phaseOn=emergency && (if(index==0) vehicle.emergencyFlashPhaseSeconds<0.4f else vehicle.emergencyFlashPhaseSeconds>=0.4f)
                lamp.light=lamp.light?.copy(enabled=phaseOn,intensity=if(phaseOn) 8f else 0f)
            }
        }
        root.vehicle=vehicle.copy(headLightsEnabled=headlights,emergencyLightsEnabled=emergency)
    }

    fun setVehicleSiren(rootId: String, enabled: Boolean) {
        val root=entries[rootId] ?: error("Vehicle root not found.")
        val vehicle=root.vehicle ?: error("GameObject is not a vehicle.")
        require(vehicle.emergencyLightIds.isNotEmpty()) { "Siren is available only on emergency vehicles." }
        root.vehicle=vehicle.copy(sirenEnabled=enabled)
    }


    /** Stores player/AI input; advanceWorldPhysics consumes it on every fixed physics step. */
    fun setVehicleInput(rootId: String, input: VehicleInput) {
        val vehicle = entries[rootId] ?: error("Vehicle root not found.")
        val component = vehicle.vehicle ?: error("GameObject is not a vehicle.")
        vehicle.vehicle = component.copy(input = input)
    }

    /** Starts persistent waypoint-based autonomous driving for a vehicle. */
    fun startVehicleAutopilot(
        rootId: String,
        destinations: List<Float3>,
        targetSpeed: Float = 8f,
        waypointRadius: Float = 2.5f
    ) = VehicleNavigationSystem.start(this, rootId, destinations, targetSpeed, waypointRadius)

    /** Cancels autonomous control and applies service braking before manual takeover. */
    fun stopVehicleAutopilot(rootId: String) = VehicleNavigationSystem.stop(this, rootId)

    /** Advances autonomous navigation and vehicle physics together on each fixed simulation step. */
    fun advanceVehicleSimulations(deltaSeconds: Float) {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..0.25f)
        entries.values.filter { it.active && it.vehicle != null }.map { it.id }.forEach { id ->
            val obj = entries[id] ?: return@forEach
            if (obj.railTrain != null) {
                RailwaySystem.advance(this, id, deltaSeconds)
            } else {
                val vehicle = entries[id]?.vehicle ?: return@forEach
                val input = if (vehicle.navigation?.enabled == true) {
                    VehicleNavigationSystem.advance(this, id, deltaSeconds)
                } else vehicle.input
                VehicleSystem.advance(this, id, input, deltaSeconds)
            }
        }
    }

    fun createRailTrack(name: String, points: List<Float3>, type: RailTrackType = RailTrackType.STANDARD): RailTrackBuildResult =
        RailwaySystem.createTrack(this, name, points, type)

    fun assignRailRoute(trainId: String, trackIds: List<String>, requestedSpeed: Float = 20f) =
        RailwaySystem.assignRoute(this, trainId, trackIds, requestedSpeed)

    fun advanceRailTrain(trainId: String, deltaSeconds: Float): RailTrainComponent =
        RailwaySystem.advance(this, trainId, deltaSeconds)

    fun roots(): List<GameObject> = entries.values.filter { it.parentId == null }
    fun find(id: String): GameObject? = entries[id]
    fun children(parentId: String): List<GameObject> = entries.values.filter { it.parentId == parentId }

    /** Registers the actual collision volumes produced for roads, sidewalks and buildings. */
    fun environmentPhysicsAssets(): List<EnvironmentAsset> = environmentPhysicsAssets.toList()

    fun setEnvironmentCollisionAssets(assets: List<EnvironmentAsset>) {
        environmentPhysicsAssets = assets.toList()
        environmentPhysicsColliders = assets.filter { it.kind != EnvironmentAssetKind.TERRAIN && it.kind != EnvironmentAssetKind.MOUNTAIN }
            .flatMap { it.colliders }.filterNot { it.isTrigger }
    }

    /** Creates a renderable scene object from generated environment geometry and registers its collision assets. */
    fun instantiateEnvironmentAsset(asset: EnvironmentAsset): GameObject {
        val existingId = environmentAssetObjectIds[asset.id]
        val obj = existingId?.let { entries[it] } ?: create(GameObjectType.CUBE, asset.id).also {
            environmentAssetObjectIds[asset.id] = it.id
        }
        obj.name = asset.id
        obj.mesh = MeshComponent(GameObjectType.CUBE, asset.material.baseColor)
        obj.meshRenderer = MeshRendererComponent()
        obj.meshFilter = MeshFilterComponent(GameObjectType.CUBE)
        obj.editableMesh = asset.mesh
        obj.material = MaterialComponent(asset.material.baseColor, asset.material.metallic, asset.material.roughness)
        obj.collider = null
        setEnvironmentCollisionAssets(environmentPhysicsAssets.filterNot { it.id == asset.id } + asset)
        return obj
    }

    fun updateEnvironmentAsset(asset: EnvironmentAsset): GameObject {
        require(environmentAssetObjectIds.containsKey(asset.id)) { "Environment asset is not instantiated in this scene." }
        return instantiateEnvironmentAsset(asset)
    }

    /** Door interaction changes the visible mesh and the collision set together. */
    fun setEnvironmentDoorOpen(assetId: String, doorId: String, open: Boolean): GameObject {
        val asset = environmentPhysicsAssets.firstOrNull { it.id == assetId }
            ?: error("Environment asset is not registered in this scene: $assetId")
        return updateEnvironmentAsset(BuildingInteriorSystem.setDoorOpen(asset, doorId, open))
    }

    /** Binds a generated/persisted environment world directly to scene collision and water physics. */
    fun vehicleGroundHeightAt(vehicleId: String, x: Float, z: Float, probeY: Float): Float =
        sampleGroundContact(x,probeY,z,vehicleId,10000f)?.second?.y ?: 0f

    fun environmentCollisionAt(center: Float3, halfExtents: Float3): Boolean =
        environmentPhysicsColliders.any { collider ->
            collider.surface == EnvironmentSurface.BUILDING &&
                abs(center.x-collider.center.x) < halfExtents.x+collider.halfExtents.x &&
                abs(center.y-collider.center.y) < halfExtents.y+collider.halfExtents.y &&
                abs(center.z-collider.center.z) < halfExtents.z+collider.halfExtents.z
        }

    fun attachEnvironmentWorld(world: EnvironmentWorldDocument) {
        setEnvironmentCollisionAssets(world.assets)
        configureWaterPhysics(world.settings)
        if(hazardSimulation==null)bindHazardSimulation()
    }

    /** Configures the shared water solver; its shoreline depth samples the scene's terrain/colliders. */
    fun configureWaterPhysics(
        worldSettings: EnvironmentWorldSettings,
        settings: WaterSimulationSettings = WaterSimulationSettings()
    ) {
        waterSimulation = WaterSimulationRuntime(worldSettings, settings) { x, z ->
            sampleGroundContact(x, worldSettings.seaLevel + 10000f, z, "__water_probe__", 20000f)
                ?.second?.y ?: (worldSettings.seaLevel - 2f)
        }
    }

    fun addWaterImpulse(x: Float, z: Float, radius: Float, amplitude: Float): Long =
        waterSimulation.addImpulse(x, z, radius, amplitude)

    fun waterSurfaceSample(x: Float, z: Float): WaterSurfaceSample = waterSimulation.sample(x, z)

    /**
     * Unified fixed-step world update: rigid bodies collide with triangle terrain, road/building
     * collision volumes and water; character movement then consumes the same contact world.
     */
    fun advanceWorldPhysics(deltaSeconds: Float) {
        require(deltaSeconds.isFinite() && deltaSeconds >= 0f)
        val physics = PhysicsSettingsRuntime.current
        val total = deltaSeconds.coerceAtMost(1f)
        if (total <= 0f) return
        val steps = ceil(total / physics.fixedDelta).toInt().coerceAtLeast(1)
        val dt = total / steps
        repeat(steps) {
            societySimulationRuntime?.advance(dt)
            farmingSimulationRuntime?.let { farm ->
                farm.advance(this,dt)
                farmingSnapshot = farm.snapshot()
            }
            huntingSimulationRuntime?.let { hunting ->
                hunting.advance(this,dt)
                huntingSnapshot=hunting.snapshot()
            }
            foodServiceRuntime.advance(dt)
            foodServiceSnapshot=foodServiceRuntime.snapshot()
            miningIndustryRuntime.advance(dt)
            miningIndustryRuntime.advanceShipments(this)
            miningIndustrySnapshot=miningIndustryRuntime.snapshot()
            financePropertyRuntime.advance(dt.toDouble())
            financePropertySnapshot=financePropertyRuntime.snapshot()
            businessOperationsRuntime.advance(this,dt)
            businessOperationsSnapshot=businessOperationsRuntime.snapshot()
            waterSimulation.advance(dt)
            fluidSimulation?.advance(dt)
            multiphaseMaterialSimulation?.let { materials ->
                materials.syncSceneObstacles(this)
                lastMultiphaseAdvance = materials.advance(dt)
                materials.applyForcesToScene(this, dt)
                materials.materialIds().forEach { materialId ->
                    val (solidMass, liquidMass, gasMass) = materials.totalMassByPhase(materialId)
                    val liquidId = "multiphase-surface-$materialId-liquid"
                    val gasId = "multiphase-surface-$materialId-gas"
                    multiphaseSurfaceObjectIds["$materialId:LIQUID"] = liquidId
                    multiphaseSurfaceObjectIds["$materialId:GAS"] = gasId
                    if (liquidMass > 1e-6f) MultiphaseSceneCoupling.syncSurfaceObject(
                        this, materials, materialId, MultiphaseSceneCoupling.SurfacePhase.LIQUID, liquidId
                    ) else if (all().any { it.id == liquidId }) remove(liquidId)
                    if (gasMass > 1e-6f) MultiphaseSceneCoupling.syncSurfaceObject(
                        this, materials, materialId, MultiphaseSceneCoupling.SurfacePhase.GAS, gasId
                    ) else if (all().any { it.id == gasId }) remove(gasId)
                }
            }
            marineHydrology?.let { hydro -> hydro.advance(dt); hydro.applyToScene(this,dt); hydro.syncWaterfallSprayToScene(this) }
            advanceVehicleSimulations(dt)
            entries.values.filter { it.active && it.vehicle == null && it.rigidBody?.let { body -> !body.isKinematic } == true }
                .forEach { bodyObject ->
                    val body = bodyObject.rigidBody ?: return@forEach
                    val collider = bodyObject.collider?.takeIf { it.enabled && !it.isTrigger } ?: return@forEach
                    val scale = bodyObject.transform.scale
                    val half = when (collider.shape) {
                        ColliderShape.BOX -> Float3(0.5f*scale.x, 0.5f*scale.y, 0.5f*scale.z)
                        ColliderShape.SPHERE -> Float3(collider.radius*scale.x, collider.radius*scale.y, collider.radius*scale.z)
                        ColliderShape.CAPSULE -> Float3(collider.radius*scale.x, collider.height*0.5f*scale.y, collider.radius*scale.z)
                    }
                    val p = bodyObject.transform.position
                    var velocity = body.linearVelocity
                    if (body.useGravity) velocity = Float3(
                        velocity.x + physics.gravityX*dt,
                        velocity.y + physics.gravityY*dt,
                        velocity.z + physics.gravityZ*dt
                    )
                    val waterBefore = waterSimulation.sample(p.x, p.z)
                    val response = waterSimulation.interactWithBody(
                        WaterBodyState(bodyObject.id, p, half, velocity, body.mass),
                        createImpactRipple = false
                    )
                    val dragFactor = 1f / body.mass
                    velocity = Float3(
                        velocity.x + response.dragForce.x*dragFactor*dt,
                        velocity.y + (response.buoyancyForceNewtons + response.dragForce.y)*dragFactor*dt,
                        velocity.z + response.dragForce.z*dragFactor*dt
                    )
                    val damping = (1f-body.linearDamping*dt).coerceAtLeast(0f)
                    velocity = Float3(velocity.x*damping, velocity.y*damping, velocity.z*damping)
                    var next = Float3(p.x+velocity.x*dt,p.y+velocity.y*dt,p.z+velocity.z*dt)

                    // Static scene colliders and generated environment colliders block horizontal travel.
                    fun overlapsStatic(x: Float, z: Float, y: Float): Boolean {
                        val sceneHit = entries.values.any { obstacle ->
                            if (obstacle.id == bodyObject.id || !obstacle.active || obstacle.vehiclePart != null) false
                            else {
                                val c = obstacle.collider
                                if (c == null || !c.enabled || c.isTrigger || obstacle.rigidBody?.isKinematic == false) false
                                else {
                                    val vehicleSpec = obstacle.vehicle?.let { VehicleCatalog.spec(it.kind) }
                                    val hx = vehicleSpec?.let { it.width*0.5f } ?: if (c.shape == ColliderShape.BOX) 0.5f*obstacle.transform.scale.x else c.radius*obstacle.transform.scale.x
                                    val hz = vehicleSpec?.let { it.length*0.5f } ?: if (c.shape == ColliderShape.BOX) 0.5f*obstacle.transform.scale.z else c.radius*obstacle.transform.scale.z
                                    val hy = vehicleSpec?.let { it.height*0.5f } ?: if (c.shape == ColliderShape.SPHERE) c.radius*obstacle.transform.scale.y else c.height*0.5f*obstacle.transform.scale.y
                                    abs(x-obstacle.transform.position.x) < half.x+hx &&
                                        abs(z-obstacle.transform.position.z) < half.z+hz &&
                                        y-half.y < obstacle.transform.position.y+hy &&
                                        y+half.y > obstacle.transform.position.y-hy
                                }
                            }
                        }
                        val environmentHit = environmentPhysicsColliders.any { c ->
                            abs(x-c.center.x) < half.x+c.halfExtents.x &&
                                abs(z-c.center.z) < half.z+c.halfExtents.z &&
                                y-half.y < c.center.y+c.halfExtents.y &&
                                y+half.y > c.center.y-c.halfExtents.y
                        }
                        return sceneHit || environmentHit
                    }
                    if (overlapsStatic(next.x,p.z,p.y)) { next = next.copy(x=p.x); velocity = velocity.copy(x=0f) }
                    if (overlapsStatic(next.x,next.z,p.y)) { next = next.copy(z=p.z); velocity = velocity.copy(z=0f) }

                    val support = sampleGroundContact(
                        next.x, next.y+half.y+1f, next.z, bodyObject.id,
                        half.y+2f
                    )
                    if (support != null && next.y-half.y <= support.second.y && velocity.y <= 0f) {
                        next = next.copy(y=support.second.y+half.y)
                        velocity = velocity.copy(y=if (velocity.y < -0.5f) -velocity.y*max(body.restitution,0f) else 0f)
                    }
                    if (p.y-half.y > waterBefore.height && next.y-half.y <= waterBefore.height) {
                        waterSimulation.addImpulse(p.x,p.z,max(half.x,half.z)*2.2f,abs(velocity.y)*0.12f)
                    }
                    bodyObject.transform = bodyObject.transform.copy(position=next)
                    bodyObject.rigidBody = body.copy(linearVelocity=velocity)
                }
            advanceCharacterControllers(dt)
            syncInfantryEquipmentLighting()
            hazardSimulation?.let { hazards ->
                lastHazardAdvance=hazards.advance(this,dt,hazardDestruction,hazardCharacterHealth)
                hazardCharacterHealth=lastHazardAdvance!!.updatedHealth
            }
            combustionSimulation?.let {
                lastCombustionAdvance=it.advance(this,dt)
                lastCombustionFieldReports=combustionFieldSolver.advance(this,it,dt)
            }
            survivalGameplayRuntime?.let { runtime ->
                runtime.worldClockAdvance(dt)
                lastSurvivalGameplayUpdates = runtime.advance(this,dt)
                medicalEmergencyRuntime?.let { medical ->
                    lastMedicalEmergencyUpdate = medical.advance(this, runtime, dt)
                }
            }
        }
    }

    private fun surfacePhysicsFor(surfaceId: String?): SurfacePhysicsComponent {
        if (surfaceId == null) return SurfacePhysicsComponent()
        entries[surfaceId]?.surfacePhysics?.let { return it }
        if (surfaceId.startsWith("environment-asset-")) {
            val assetId = surfaceId.removePrefix("environment-asset-")
            val preset = when (environmentPhysicsAssets.firstOrNull { it.id == assetId }?.surface) {
                EnvironmentSurface.GRASS -> SurfaceMaterialPreset.GRASS
                EnvironmentSurface.SAND -> SurfaceMaterialPreset.SAND
                EnvironmentSurface.ROCK, EnvironmentSurface.CONCRETE -> SurfaceMaterialPreset.ROCK
                EnvironmentSurface.ASPHALT, EnvironmentSurface.STEEL -> SurfaceMaterialPreset.METAL
                EnvironmentSurface.DIRT, EnvironmentSurface.RAIL_BALLAST -> SurfaceMaterialPreset.MUD
                EnvironmentSurface.WATER -> SurfaceMaterialPreset.ICE
                EnvironmentSurface.BUILDING -> SurfaceMaterialPreset.ROCK
                null -> SurfaceMaterialPreset.DEFAULT
            }
            return SurfacePhysicsComponent.preset(preset)
        }
        if (surfaceId.startsWith("environment-collider-")) {
            val index = surfaceId.substringAfterLast('-').toIntOrNull()
            val surface = index?.let { environmentPhysicsColliders.getOrNull(it)?.surface }
            val preset = when (surface) {
                EnvironmentSurface.GRASS -> SurfaceMaterialPreset.GRASS
                EnvironmentSurface.SAND -> SurfaceMaterialPreset.SAND
                EnvironmentSurface.ROCK, EnvironmentSurface.CONCRETE -> SurfaceMaterialPreset.ROCK
                EnvironmentSurface.ASPHALT, EnvironmentSurface.STEEL -> SurfaceMaterialPreset.METAL
                EnvironmentSurface.DIRT, EnvironmentSurface.RAIL_BALLAST -> SurfaceMaterialPreset.MUD
                EnvironmentSurface.WATER -> SurfaceMaterialPreset.ICE
                EnvironmentSurface.BUILDING -> SurfaceMaterialPreset.ROCK
                null -> SurfaceMaterialPreset.DEFAULT
            }
            return SurfacePhysicsComponent.preset(preset)
        }
        return SurfacePhysicsComponent()
    }

    private fun refreshBoundGarmentSkinning(characterId: String) {
        val character = entries[characterId] ?: return
        val rig = character.autoRig ?: return
        entries.values.filter { it.garmentSkinning?.characterId == characterId }.forEach { garment ->
            val mesh = garment.editableMesh
            if (mesh == null) {
                garment.garmentSkinning = null
            } else {
                garment.garmentSkinning = GarmentSkinning.bind(
                    mesh, garment.transform, character.transform, character.id, rig
                )
            }
        }
    }


    fun create(type: GameObjectType, name: String = defaultName(type), parentId: String? = null): GameObject {
        require(parentId == null || entries.containsKey(parentId)) { "Parent GameObject does not exist." }
        val obj = GameObject(
            name = name,
            type = type,
            parentId = parentId,
            transform = when (type) {
                GameObjectType.CAMERA -> ObjectTransform(Float3(0f, 3f, 8f))
                GameObjectType.LIGHT -> ObjectTransform(Float3(2f, 5f, 2f))
                GameObjectType.TERRAIN -> ObjectTransform(Float3(0f, -1f, 0f))
                else -> ObjectTransform()
            },
            mesh = when (type) {
                GameObjectType.CUBE, GameObjectType.SPHERE, GameObjectType.PLANE,
                GameObjectType.CYLINDER, GameObjectType.CAPSULE, GameObjectType.CHARACTER,
                GameObjectType.TERRAIN -> MeshComponent(
                    primitive = if (type == GameObjectType.CHARACTER) GameObjectType.CAPSULE else type,
                    color = if (type == GameObjectType.TERRAIN) Float3(0.24f, 0.48f, 0.22f) else Float3(0.42f, 0.62f, 0.88f)
                )
                else -> null
            },
            meshRenderer = if (type in setOf(GameObjectType.CUBE, GameObjectType.SPHERE, GameObjectType.PLANE, GameObjectType.CYLINDER, GameObjectType.CAPSULE, GameObjectType.TERRAIN, GameObjectType.CHARACTER)) MeshRendererComponent() else null,
            meshFilter = when (type) { GameObjectType.TERRAIN -> MeshFilterComponent(GameObjectType.CUBE); GameObjectType.CHARACTER -> MeshFilterComponent(GameObjectType.CAPSULE); GameObjectType.CUBE, GameObjectType.SPHERE, GameObjectType.PLANE, GameObjectType.CYLINDER, GameObjectType.CAPSULE -> MeshFilterComponent(type); else -> null },
            material = if (type in setOf(GameObjectType.CUBE, GameObjectType.SPHERE, GameObjectType.PLANE, GameObjectType.CYLINDER, GameObjectType.CAPSULE, GameObjectType.TERRAIN, GameObjectType.CHARACTER, GameObjectType.PARTICLE_SYSTEM)) MaterialComponent(color = when (type) { GameObjectType.TERRAIN -> Float3(0.24f, 0.48f, 0.22f); GameObjectType.CHARACTER -> Float3(0.18f, 0.48f, 0.86f); GameObjectType.PARTICLE_SYSTEM -> Float3(1f, 0.58f, 0.12f); else -> Float3(0.42f, 0.62f, 0.88f) }) else null,
            collider = when (type) {
                GameObjectType.SPHERE -> ColliderComponent(shape = ColliderShape.SPHERE)
                GameObjectType.CAPSULE -> ColliderComponent(shape = ColliderShape.CAPSULE)
                GameObjectType.CUBE, GameObjectType.PLANE, GameObjectType.CYLINDER -> ColliderComponent(shape = ColliderShape.BOX)
                GameObjectType.CHARACTER -> ColliderComponent(shape = ColliderShape.CAPSULE, radius = CharacterComponent().radius, height = CharacterComponent().height)
                else -> null
            },
            camera = if (type == GameObjectType.CAMERA) CameraComponent() else null,
            light = if (type == GameObjectType.LIGHT) LightComponent() else null,
            terrain = if (type == GameObjectType.TERRAIN) TerrainComponent() else null,
            surfacePhysics = if (type == GameObjectType.TERRAIN) SurfacePhysicsComponent() else null,
            character = if (type == GameObjectType.CHARACTER) CharacterComponent() else null,
            particleSystem = if (type == GameObjectType.PARTICLE_SYSTEM) ParticleSystemComponent() else null
        )
        require(entries.putIfAbsent(obj.id, obj) == null)
        return obj
    }

    /**
     * Wraps an existing object in a new transform-only parent without changing
     * its world-space transform. The wrapper inherits the object's former local
     * transform and the object becomes an identity-local child.
     */
    fun createEmptyParentFor(id: String, name: String = defaultName(GameObjectType.EMPTY_PARENT)): GameObject {
        val child = entries[id] ?: error("GameObject does not exist.")
        val previousParentId = child.parentId
        val previousTransform = child.transform
        val parent = create(GameObjectType.EMPTY_PARENT, name, previousParentId)
        parent.transform = previousTransform
        child.parentId = parent.id
        child.transform = ObjectTransform()
        validateGraph()
        return parent
    }

    fun add(obj: GameObject) {
        require(!entries.containsKey(obj.id)) { "GameObject id already exists." }
        require(obj.parentId == null || entries.containsKey(obj.parentId)) { "Parent GameObject does not exist." }
        entries[obj.id] = obj.copy()
        validateGraph()
    }



    /**
     * Creates a real editable garment object from measured pattern dimensions.
     * The generated thick shell is stored in EditableMesh and therefore participates
     * in ordinary scene persistence, sculpting, subdivision, material editing and export.
     */
    fun createGarment(
        pattern: GarmentPattern,
        shape: GarmentShape = GarmentShape(),
        name: String = when (pattern.kind) {
            GarmentKind.TOP -> "Garment Top"
            GarmentKind.SKIRT -> "Garment Skirt"
            GarmentKind.TROUSERS -> "Garment Trousers"
        },
        parentId: String? = null
    ): GameObject {
        val result = GarmentModeling.build(pattern, shape)
        val garment = create(GameObjectType.CUBE, name, parentId)
        garment.editableMesh = result.mesh
        garment.mesh = garment.mesh?.copy(color = Float3(0.24f, 0.38f, 0.72f))
        garment.material = MaterialComponent(color = Float3(0.24f, 0.38f, 0.72f), metallic = 0f, roughness = 0.82f)
        garment.collider = null
        garment.garment = GarmentComponent(pattern, shape)
        garment.clothSimulation = ClothSimulationComponent()
        // Tops and skirts are placed at the pelvis/waist; trousers extend upward from the feet.
        garment.transform = ObjectTransform(
            position = if (pattern.kind == GarmentKind.TROUSERS) Float3() else Float3(0f, 0.88f, 0f)
        )
        return garment
    }

    /** Rebuilds a garment from its source pattern; edits are deterministic and non-accumulating. */
    fun reshapeGarment(id: String, pattern: GarmentPattern, shape: GarmentShape): GarmentBuildResult {
        val garment = entries[id] ?: error("Garment object does not exist.")
        require(garment.editableMesh != null) { "The selected object has no editable garment mesh." }
        val previousBinding = garment.garmentSkinning
        clothRuntimes.remove(id)
        val result = GarmentModeling.reshape(pattern, shape)
        garment.editableMesh = result.mesh
        garment.garment = GarmentComponent(pattern, shape)
        garment.garmentFitReport = null
        garment.garmentSkinning = previousBinding?.let { binding ->
            val character = entries[binding.characterId]
            character?.autoRig?.let { rig ->
                GarmentSkinning.bind(result.mesh, garment.transform, character.transform, character.id, rig)
            }
        }
        return result
    }

    /** Measures the target character mesh and rebuilds the garment pattern to the measured body. */
    fun fitGarmentToCharacter(
        garmentId: String,
        characterId: String,
        settings: GarmentFitSettings = GarmentFitSettings()
    ): GarmentFitReport {
        val garment = entries[garmentId] ?: error("Garment object does not exist.")
        val pattern = garment.garment?.pattern ?: error("The selected object has no procedural garment pattern.")
        val character = entries[characterId] ?: error("Character object does not exist.")
        require(character.type == GameObjectType.CHARACTER) { "Fit target must be a character object." }
        val bodyMesh = character.editableMesh
            ?: character.mesh?.let { MeshSculpting.createFromPrimitive(it.primitive) }
            ?: error("The character has no measurable body mesh.")
        val measurements = GarmentFitting.measureCharacter(bodyMesh, character.transform, settings)
        val currentShape = garment.garment!!.shape
        val report = GarmentFitting.fit(pattern, measurements, settings, garment.transform, currentShape)
            .copy(characterId = character.id)
        val fittedLengthWorld = report.fittedPattern.length * currentShape.lengthScale * garment.transform.scale.y
        val bodyBottomY = measurements.hipLevel - measurements.bodyHeight * settings.hipHeightFraction
        val garmentBaseY = when (pattern.kind) {
            GarmentKind.TOP -> measurements.hipLevel
            GarmentKind.SKIRT -> measurements.waistLevel - fittedLengthWorld
            GarmentKind.TROUSERS -> bodyBottomY
        }
        garment.transform = garment.transform.copy(
            position = Float3(
                character.transform.position.x,
                character.transform.position.y + garmentBaseY,
                character.transform.position.z
            ),
            rotationDegrees = character.transform.rotationDegrees
        )
        reshapeGarment(garmentId, report.fittedPattern, currentShape)
        garment.garmentFitReport = report
        return report
    }

    /** Creates, fits, skeleton-binds and enables a real simulated garment on a character. */
    fun equipSimulatedGarment(
        characterId: String,
        pattern: GarmentPattern,
        shape: GarmentShape = GarmentShape(),
        settings: ClothSimulationSettings = ClothSimulationSettings()
    ): GameObject {
        val character = entries[characterId] ?: error("Character object does not exist.")
        require(character.type == GameObjectType.CHARACTER && character.autoRig != null) {
            "Generate the character skeleton before equipping simulated clothing."
        }
        val garment = createGarment(pattern,shape,parentId=null)
        fitGarmentToCharacter(garment.id,characterId)
        bindGarmentToCharacter(garment.id,characterId)
        setClothSimulation(garment.id,ClothSimulationComponent(enabled=true,settings=settings))
        return garment
    }

    /** Changes the live wind force applied to an equipped garment's cloth particles. */
    fun setGarmentWind(garmentId: String, wind: Float3) {
        require(listOf(wind.x,wind.y,wind.z).all { it.isFinite() })
        val garment=entries[garmentId] ?: error("Garment object does not exist.")
        val cloth=garment.clothSimulation ?: error("The selected garment has no cloth simulation.")
        setClothSimulation(garmentId,cloth.copy(settings=cloth.settings.copy(wind=wind)))
    }

    /** Creates a real editable accessory mesh and parents it to a named character bone. */
    fun createAccessory(
        characterId: String,
        kind: AccessoryKind,
        name: String = kind.name.lowercase().replaceFirstChar { it.uppercase() },
        boneName: String = AccessoryModeling.defaultBone(kind)
    ): GameObject {
        val character = entries[characterId] ?: error("Character object does not exist.")
        require(character.type == GameObjectType.CHARACTER) { "Accessories can only attach to a CHARACTER object." }
        val rig = character.autoRig ?: error("Generate the character skeleton before creating attached accessories.")
        require(boneName.isNotBlank() && rig.bones.any { it.name.equals(boneName, ignoreCase = true) }) {
            "The character skeleton does not contain the required $boneName attachment bone."
        }
        val bodyHeight = character.editableMesh?.let { mesh ->
            mesh.vertices.maxOf { it.y } - mesh.vertices.minOf { it.y }
        } ?: rig.bones.maxOf { it.tail.y } - rig.bones.minOf { it.head.y }
        require(bodyHeight.isFinite() && bodyHeight > 0.05f) { "Character geometry is too small to size accessories." }
        val accessory = create(GameObjectType.CUBE, name, characterId)
        accessory.editableMesh = AccessoryModeling.build(kind, bodyHeight)
        accessory.material = AccessoryModeling.material(kind)
        accessory.mesh = MeshComponent(GameObjectType.CUBE, accessory.material!!.color)
        accessory.meshFilter = MeshFilterComponent(GameObjectType.CUBE)
        accessory.meshRenderer = MeshRendererComponent()
        accessory.accessory = AccessoryComponent(
            kind = kind,
            characterId = characterId,
            boneName = boneName,
            anchorAtTail = kind == AccessoryKind.HAT,
            offset = AccessoryModeling.defaultOffset(kind, bodyHeight)
        )
        accessory.secondaryMotionSettings = when (kind) {
            AccessoryKind.EARRINGS -> SecondaryMotionSettings(stiffness=34f,damping=5.5f,mass=0.12f,maximumDisplacement=0.12f,collisionRadius=0.012f)
            AccessoryKind.NECKLACE -> SecondaryMotionSettings(stiffness=26f,damping=4.8f,mass=0.22f,maximumDisplacement=0.16f,collisionRadius=0.018f)
            AccessoryKind.BACKPACK -> SecondaryMotionSettings(stiffness=58f,damping=10f,mass=1.4f,maximumDisplacement=0.10f,collisionRadius=0.045f)
            AccessoryKind.STRAP -> SecondaryMotionSettings(stiffness=42f,damping=7f,mass=0.28f,maximumDisplacement=0.20f,collisionRadius=0.014f)
            else -> null
        }
        return accessory
    }


    fun createWeapon(characterId:String,definition:WeaponDefinition,boneName:String="Hand_R",name:String=definition.displayName):GameObject{
        val character=entries[characterId]?:error("Character object does not exist.")
        require(character.type==GameObjectType.CHARACTER){"Weapons can only attach to a CHARACTER."}
        val rig=character.autoRig?:error("Generate the character skeleton before equipping a weapon.")
        require(rig.bones.any{it.name.equals(boneName,true)}){"Character skeleton has no $boneName hand bone."}
        val weapon=create(GameObjectType.CUBE,name+" Model",characterId)
        weapon.editableMesh=WeaponModeling.build(definition);weapon.material=WeaponModeling.material(definition)
        weapon.mesh=MeshComponent(GameObjectType.CUBE,weapon.material!!.color);weapon.meshFilter=MeshFilterComponent(GameObjectType.CUBE);weapon.meshRenderer=MeshRendererComponent()
        weapon.weaponAttachment=WeaponAttachmentComponent(definition.id,definition.displayName,characterId,boneName,offset=WeaponModeling.defaultOffset(definition.weaponClass),rotationDegrees=WeaponModeling.defaultRotation(definition.weaponClass))
        return weapon
    }
    /** Starts a real skeletal reload clip on a character whose modeled weapon is attached. */
    fun playWeaponReloadAnimation(characterId: String, weaponInstanceId: String, durationSeconds: Float): RigAnimationClip {
        val character = entries[characterId] ?: error("Reloading character does not exist.")
        require(character.type == GameObjectType.CHARACTER) { "Reload animation target must be a CHARACTER." }
        val rig = character.autoRig ?: error("Generate the character skeleton before playing a reload animation.")
        require(entries.values.any { it.weaponAttachment?.characterId == characterId }) {
            "Attach a modeled weapon to this character before playing its reload animation."
        }
        val safeId = weaponInstanceId.filter { it.isLetterOrDigit() || it == '_' || it == '-' }.take(28)
        require(safeId.isNotBlank()) { "Weapon instance ID must contain letters or digits." }
        val clipName = "Reload_$safeId"
        val clip = HandWeaponAnimation.createReloadClip(rig,durationSeconds,clipName)
        val state = character.rigAnimation ?: RigAnimationComponent()
        val retained = state.clips.filterNot { it.name.equals(clipName,true) }
        require(retained.size < 128) { "The rig has reached its 128-clip limit." }
        character.rigAnimation = state.copy(clips = retained + clip)
        playRigAnimation(characterId,clipName,minOf(0.12f,durationSeconds*0.08f),loop=false,speed=1f)
        return clip
    }

    /** WeaponSystem reload plus the matching character hand/finger animation in one scene operation. */
    fun reloadWeapon(state: WeaponBattleState, weaponInstanceId: String): WeaponOperation {
        val weapon = state.weapons[weaponInstanceId] ?: error("Weapon instance does not exist.")
        val operation = WeaponSystem.reload(state,weaponInstanceId)
        if (operation.events.any { it.type == WeaponEventType.RELOADING }) {
            val character = entries[weapon.ownerId]
            val hasMatchingModel = entries.values.any {
                val attachment = it.weaponAttachment
                attachment?.characterId == weapon.ownerId && attachment.definitionId == weapon.definition.id
            }
            if (character?.autoRig != null && hasMatchingModel) {
                playWeaponReloadAnimation(weapon.ownerId,weaponInstanceId,weapon.definition.reloadSeconds)
            }
        }
        return operation
    }

    fun detachWeapon(id:String){
        val weapon=entries[id]?:error("Weapon scene object does not exist.")
        val a=weapon.weaponAttachment?:error("Selected object is not a modeled weapon.")
        val character=a.characterId?.let(entries::get);val rig=character?.autoRig
        val index=rig?.bones?.indexOfFirst{it.name.equals(a.boneName,true)}?:-1
        if(character!=null&&rig!=null&&index>=0){
            val h=AutoRigging.posedHead(rig,index);val t=AutoRigging.posedTail(rig,index);val anchor=if(a.anchorAtTail)t else h
            val o=rotateAccessoryOffsetToBone(a.offset,h,t)
            weapon.transform=weapon.transform.copy(position=transformLocalPointToWorld(Float3(anchor.x+o.x,anchor.y+o.y,anchor.z+o.z),character.transform))
        }
        weapon.parentId=null;weapon.weaponAttachment=a.copy(characterId=null)
    }
    fun attachWeapon(id:String,characterId:String,boneName:String="Hand_R"){
        val weapon=entries[id]?:error("Weapon scene object does not exist.");val a=weapon.weaponAttachment?:error("Selected mesh has no weapon metadata.")
        val character=entries[characterId]?:error("Character object does not exist.")
        require(character.type==GameObjectType.CHARACTER){"Weapon target must be a CHARACTER."}
        val rig=character.autoRig?:error("Generate a skeleton on the target character first.")
        require(rig.bones.any{it.name.equals(boneName,true)}){"Target skeleton has no $boneName hand bone."}
        weapon.parentId=characterId;weapon.transform=weapon.transform.copy(position=Float3(),rotationDegrees=Float3())
        weapon.weaponAttachment=a.copy(characterId=characterId,boneName=boneName)
    }
    fun setWeaponAttachment(id:String,offset:Float3,rotationDegrees:Float3=Float3(),boneName:String?=null){
        val weapon=entries[id]?:error("Weapon scene object does not exist.");val a=weapon.weaponAttachment?:error("Selected object is not a modeled weapon.")
        require(listOf(offset.x,offset.y,offset.z,rotationDegrees.x,rotationDegrees.y,rotationDegrees.z).all{it.isFinite()}){"Grip offsets and rotations must be finite."}
        val target=boneName?:a.boneName;require(target.isNotBlank())
        a.characterId?.let{characterId->val rig=entries[characterId]?.autoRig?:error("Weapon target no longer has a skeleton.");require(rig.bones.any{it.name.equals(target,true)}){"Target skeleton has no $target hand bone."}}
        weapon.weaponAttachment=a.copy(offset=offset,rotationDegrees=rotationDegrees,boneName=target)
    }

    private fun rotateAccessoryOffsetToBone(offset: Float3, head: Float3, tail: Float3): Float3 {
        val dx = tail.x - head.x
        val dy = tail.y - head.y
        val dz = tail.z - head.z
        val length = kotlin.math.sqrt(dx * dx + dy * dy + dz * dz).coerceAtLeast(0.00001f)
        val axisX = dz / length
        val axisZ = -dx / length
        val axisLength = kotlin.math.sqrt(axisX * axisX + axisZ * axisZ)
        if (axisLength <= 0.00001f) return if (dy < 0f) offset.copy(y = -offset.y, z = -offset.z) else offset
        val kx = axisX / axisLength
        val kz = axisZ / axisLength
        val angle = kotlin.math.acos((dy / length).coerceIn(-1f, 1f).toDouble()).toFloat()
        val cosine = kotlin.math.cos(angle)
        val sine = kotlin.math.sin(angle)
        val crossX = -kz * offset.y
        val crossY = kz * offset.x - kx * offset.z
        val crossZ = kx * offset.y
        val dot = kx * offset.x + kz * offset.z
        val factor = 1f - cosine
        return Float3(
            offset.x * cosine + crossX * sine + kx * dot * factor,
            offset.y * cosine + crossY * sine,
            offset.z * cosine + crossZ * sine + kz * dot * factor
        )
    }

    private fun transformLocalPointToWorld(point: Float3, transform: ObjectTransform): Float3 {
        var x = point.x.toDouble() * transform.scale.x
        var y = point.y.toDouble() * transform.scale.y
        var z = point.z.toDouble() * transform.scale.z
        val rx = Math.toRadians(transform.rotationDegrees.x.toDouble())
        val ry = Math.toRadians(transform.rotationDegrees.y.toDouble())
        val rz = Math.toRadians(transform.rotationDegrees.z.toDouble())
        var nextY = y * kotlin.math.cos(rx) - z * kotlin.math.sin(rx)
        var nextZ = y * kotlin.math.sin(rx) + z * kotlin.math.cos(rx)
        y = nextY; z = nextZ
        val nextX = x * kotlin.math.cos(ry) + z * kotlin.math.sin(ry)
        nextZ = -x * kotlin.math.sin(ry) + z * kotlin.math.cos(ry)
        x = nextX; z = nextZ
        val finalX = x * kotlin.math.cos(rz) - y * kotlin.math.sin(rz)
        nextY = x * kotlin.math.sin(rz) + y * kotlin.math.cos(rz)
        return Float3(
            transform.position.x + finalX.toFloat(),
            transform.position.y + nextY.toFloat(),
            transform.position.z + z.toFloat()
        )
    }

    /** Detaches an accessory while retaining its editable mesh and kind metadata. */
    fun detachAccessory(accessoryId: String) {
        val accessory = entries[accessoryId] ?: error("Accessory object does not exist.")
        val component = accessory.accessory ?: error("The selected object is not an attached accessory.")
        val character = component.characterId?.let { entries[it] }
        val rig = character?.autoRig
        val boneIndex = rig?.bones?.indexOfFirst { it.name.equals(component.boneName, ignoreCase = true) } ?: -1
        if (character != null && rig != null && boneIndex >= 0) {
            val head = AutoRigging.posedHead(rig, boneIndex)
            val tail = AutoRigging.posedTail(rig, boneIndex)
            val anchor = if (component.anchorAtTail) tail else head
            val rotatedOffset = rotateAccessoryOffsetToBone(component.offset, head, tail)
            val bindPoint = Float3(anchor.x + rotatedOffset.x, anchor.y + rotatedOffset.y, anchor.z + rotatedOffset.z)
            val localPoint = accessory.secondaryMotionState?.position ?: bindPoint
            accessory.transform = accessory.transform.copy(position = transformLocalPointToWorld(localPoint, character.transform))
        }
        secondaryMotionRuntimes.remove(accessoryId)
        accessory.parentId = null
        accessory.accessory = component.copy(characterId = null)
        accessory.secondaryMotionState = null
    }

    /** Reattaches a detached accessory to a validated bone on another rigged character. */
    fun attachAccessory(accessoryId: String, characterId: String, boneName: String? = null) {
        val accessory = entries[accessoryId] ?: error("Accessory object does not exist.")
        val component = accessory.accessory ?: error("The selected mesh has no accessory metadata.")
        val character = entries[characterId] ?: error("Character object does not exist.")
        require(character.type == GameObjectType.CHARACTER) { "Accessory target must be a CHARACTER object." }
        val rig = character.autoRig ?: error("Generate a skeleton on the target character first.")
        val targetBone = boneName ?: component.boneName
        require(rig.bones.any { it.name.equals(targetBone, ignoreCase = true) }) {
            "The target skeleton does not contain the $targetBone bone."
        }
        secondaryMotionRuntimes.remove(accessoryId)
        accessory.parentId = characterId
        accessory.transform = accessory.transform.copy(position = Float3())
        accessory.secondaryMotionState = null
        accessory.accessory = component.copy(characterId = characterId, boneName = targetBone)
    }

    fun setAccessoryAttachment(
        accessoryId: String,
        offset: Float3,
        rotationDegrees: Float3 = Float3(),
        boneName: String? = null
    ) {
        val accessory = entries[accessoryId] ?: error("Accessory object does not exist.")
        val component = accessory.accessory ?: error("The selected mesh has no accessory metadata.")
        require(listOf(offset.x, offset.y, offset.z, rotationDegrees.x, rotationDegrees.y, rotationDegrees.z).all { it.isFinite() })
        val targetBone = boneName ?: component.boneName
        require(targetBone.isNotBlank())
        component.characterId?.let { characterId ->
            val rig = entries[characterId]?.autoRig ?: error("The accessory target character no longer has a skeleton.")
            require(rig.bones.any { it.name.equals(targetBone, ignoreCase = true) }) {
                "The target skeleton does not contain the $targetBone bone."
            }
        }
        accessory.accessory = component.copy(offset = offset, rotationDegrees = rotationDegrees, boneName = targetBone)
        secondaryMotionRuntimes.remove(accessoryId)
        accessory.secondaryMotionState = null
    }

    /** Updates spring settings on a bone-attached accessory or strap. */
    fun setSecondaryMotionSettings(id: String, settings: SecondaryMotionSettings) {
        val obj=entries[id] ?: error("Accessory object does not exist.")
        require(obj.accessory != null) { "Secondary motion requires an accessory or strap attached to a character." }
        obj.secondaryMotionSettings=settings
        if(!settings.enabled) {
            secondaryMotionRuntimes.remove(id)
            obj.secondaryMotionState=null
        } else {
            secondaryMotionRuntimes[id]?.settings=settings
        }
    }

    fun resetSecondaryMotion(id: String) {
        val obj=entries[id] ?: error("Accessory object does not exist.")
        val component=obj.accessory ?: error("The selected object is not an accessory.")
        val characterId=component.characterId ?: error("Attach the accessory to a character before resetting its motion.")
        val character=entries[characterId] ?: error("Accessory character no longer exists.")
        val rig=character.autoRig ?: error("Accessory character has no skeleton.")
        val index=rig.bones.indexOfFirst { it.name.equals(component.boneName,true) }
        require(index>=0) { "Accessory attachment bone no longer exists." }
        val head=AutoRigging.posedHead(rig,index)
        val tail=AutoRigging.posedTail(rig,index)
        val anchor=if(component.anchorAtTail) tail else head
        val offset=rotateAccessoryOffsetToBone(component.offset,head,tail)
        val target=Float3(anchor.x+offset.x,anchor.y+offset.y,anchor.z+offset.z)
        secondaryMotionRuntimes[id]?.reset(target)
        obj.secondaryMotionState=SecondaryMotionState(target,target=target)
        obj.transform=obj.transform.copy(position=target)
    }

    /** Advances all attached secondary objects against the character's live skeletal pose. */
    fun advanceSecondaryMotion(deltaSeconds: Float): Map<String,SecondaryMotionState> {
        require(deltaSeconds.isFinite() && deltaSeconds>=0f)
        val live=entries.values.filter { it.active && it.accessory?.characterId!=null }
        secondaryMotionRuntimes.keys.retainAll(live.map { it.id }.toSet())
        val updated=linkedMapOf<String,SecondaryMotionState>()
        live.forEach { accessoryObject ->
            val component=accessoryObject.accessory ?: return@forEach
            val characterId=component.characterId ?: return@forEach
            val character=entries[characterId] ?: return@forEach
            val rig=character.autoRig ?: return@forEach
            val boneIndex=rig.bones.indexOfFirst { it.name.equals(component.boneName,true) }
            if(boneIndex<0) return@forEach
            val head=AutoRigging.posedHead(rig,boneIndex)
            val tail=AutoRigging.posedTail(rig,boneIndex)
            val anchor=if(component.anchorAtTail) tail else head
            val rotatedOffset=rotateAccessoryOffsetToBone(component.offset,head,tail)
            val target=Float3(anchor.x+rotatedOffset.x,anchor.y+rotatedOffset.y,anchor.z+rotatedOffset.z)
            val dx=tail.x-head.x; val dy=tail.y-head.y; val dz=tail.z-head.z
            val pitch=Math.toDegrees(kotlin.math.atan2(-dz.toDouble(),dy.toDouble())).toFloat()
            val roll=Math.toDegrees(kotlin.math.atan2(dx.toDouble(),dy.toDouble())).toFloat()
            val settings=accessoryObject.secondaryMotionSettings
            if(settings==null || !settings.enabled) {
                secondaryMotionRuntimes.remove(accessoryObject.id)
                accessoryObject.secondaryMotionState=null
                accessoryObject.transform=accessoryObject.transform.copy(
                    position=target,
                    rotationDegrees=Float3(pitch+component.rotationDegrees.x,
                        component.rotationDegrees.y,roll+component.rotationDegrees.z)
                )
                return@forEach
            }
            val runtime=secondaryMotionRuntimes.getOrPut(accessoryObject.id) {
                SecondaryMotionRuntime(target,settings)
            }
            runtime.settings=settings
            val obstacles=rig.bones.mapIndexedNotNull { index,bone ->
                if(index==boneIndex || bone.parentIndex==boneIndex || rig.bones[boneIndex].parentIndex==index) return@mapIndexedNotNull null
                val name=bone.name.lowercase()
                if(name=="root" || name.contains("finger") || name.contains("toe")) return@mapIndexedNotNull null
                val a=AutoRigging.posedHead(rig,index)
                val b=AutoRigging.posedTail(rig,index)
                val factor=when {
                    name.contains("head") -> .075f
                    name.contains("neck") -> .045f
                    name.contains("spine") || name.contains("chest") -> .085f
                    name.contains("pelvis") -> .095f
                    name.contains("thigh") -> .055f
                    name.contains("upperarm") || name.contains("forearm") -> .035f
                    else -> .03f
                }
                SecondaryMotionCapsule(bone.name,a,b,max(settings.collisionRadius*1.5f,
                    sqrt((b.x-a.x)*(b.x-a.x)+(b.y-a.y)*(b.y-a.y)+(b.z-a.z)*(b.z-a.z))*factor))
            }
            val state=runtime.advance(target,deltaSeconds,obstacles)
            accessoryObject.transform=accessoryObject.transform.copy(
                position=state.position,
                rotationDegrees=Float3(pitch+component.rotationDegrees.x,
                    component.rotationDegrees.y,roll+component.rotationDegrees.z)
            )
            accessoryObject.secondaryMotionState=state
            updated[accessoryObject.id]=state
        }
        return updated
    }

    /** Binds an independently weighted garment mesh to a character's existing skeleton. */
    fun bindGarmentToCharacter(garmentId: String, characterId: String): GarmentSkinningComponent {
        val garment = entries[garmentId] ?: error("Garment object does not exist.")
        val character = entries[characterId] ?: error("Character object does not exist.")
        require(garment.editableMesh != null) {
            "Skin binding requires an editable clothing mesh."
        }
        require(character.type == GameObjectType.CHARACTER && character.autoRig != null) {
            "Select a character with a generated skeleton before binding the garment."
        }
        val bindMesh = clothRuntimes[garmentId]?.bindMesh ?: garment.editableMesh!!
        garment.editableMesh = bindMesh
        val component = GarmentSkinning.bind(
            bindMesh, garment.transform, character.transform, character.id, character.autoRig!!
        )
        garment.garmentSkinning = component
        garment.clothSimulation = garment.clothSimulation ?: ClothSimulationComponent()
        clothRuntimes.remove(garmentId)
        return component
    }

    fun unbindGarmentFromCharacter(garmentId: String) {
        val garment = entries[garmentId] ?: error("Garment object does not exist.")
        require(garment.editableMesh != null) { "Select an editable clothing mesh." }
        garment.garmentSkinning = null
        clothRuntimes.remove(garmentId)?.let { garment.editableMesh = it.bindMesh }
    }

    /** Rebuilds garment weights and bind-space data against the character's current skeleton. */
    fun rebindGarmentToCharacter(garmentId: String): GarmentSkinningComponent {
        val garment = entries[garmentId] ?: error("Garment object does not exist.")
        val binding = garment.garmentSkinning ?: error("The clothing mesh is not bound to a character.")
        val character = entries[binding.characterId] ?: error("The bound character no longer exists.")
        require(character.autoRig != null) { "The bound character no longer has a skeleton." }
        val bindMesh = clothRuntimes[garmentId]?.bindMesh
            ?: garment.editableMesh ?: error("The clothing mesh has no editable geometry.")
        garment.editableMesh = bindMesh
        val component = GarmentSkinning.bind(
            bindMesh, garment.transform, character.transform, character.id, character.autoRig!!
        )
        garment.garmentSkinning = component
        clothRuntimes.remove(garmentId)
        return component
    }

    /** Stores validated cloth solver settings on an existing generated garment. */
    fun setClothSimulation(id: String, component: ClothSimulationComponent) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        require(obj.garment != null && obj.editableMesh != null) { "Cloth Simulation requires a generated garment with editable geometry." }
        obj.clothSimulation = component
        clothRuntimes[id]?.updateSettings(component.settings)
        if (!component.enabled) clothRuntimes.remove(id)?.let { obj.editableMesh = it.bindMesh }
    }

    /**
     * Advances every enabled garment after the character rig has been evaluated.
     * The output mesh is the actual simulated geometry consumed by the scene renderer.
     * Called automatically at the end of advanceRigAnimations(); custom runtimes may call it directly.
     */
    fun advanceClothSimulations(
        deltaSeconds: Float,
        groundLocalY: Float = Float.NEGATIVE_INFINITY
    ): Map<String, ClothSimulationFrame> {
        require(deltaSeconds.isFinite() && deltaSeconds >= 0f)
        val frames = linkedMapOf<String, ClothSimulationFrame>()
        entries.values.filter { it.active && it.garment != null && it.clothSimulation?.enabled == true }.forEach { garment ->
            val pattern = garment.garment!!.pattern
            val shape = garment.garment!!.shape
            val existing = clothRuntimes[garment.id]
            val runtime = if (existing != null && existing.pattern == pattern && existing.shape == shape) {
                existing.updateSettings(garment.clothSimulation!!.settings)
                existing
            } else {
                ClothSimulationRuntime(
                    existing?.bindMesh ?: garment.editableMesh
                        ?: error("Enabled garment has no editable mesh: ${garment.id}"),
                    pattern, shape, garment.clothSimulation!!.settings
                ).also { clothRuntimes[garment.id] = it }
            }
            val binding = garment.garmentSkinning
            var posedGarment: EditableMesh? = null
            var bodyCollider: ClothBodyCollider? = null
            if (binding != null) {
                val character = entries[binding.characterId]
                    ?: error("The garment's bound character no longer exists.")
                val rig = character.autoRig
                    ?: error("The garment's bound character no longer has a skeleton.")
                posedGarment = GarmentSkinning.deform(
                    runtime.bindMesh, binding, rig, garment.transform, character.transform
                )
                val bodySource = character.editableMesh
                if (bodySource != null) {
                    val posedBody = AutoRigging.deform(bodySource, rig)
                    bodyCollider = runCatching {
                        ClothSimulationRuntime.bodyColliderInGarmentSpace(
                            posedBody, character.transform, garment.transform
                        )
                    }.getOrNull()
                }
            }
            val frame = runtime.advance(deltaSeconds, posedGarment, bodyCollider, groundLocalY)
            garment.editableMesh = frame.mesh
            frames[garment.id] = frame
        }
        return frames
    }

    /** Discards transient cloth velocities and rebuilds them from the current garment bind mesh. */
    fun resetClothSimulation(id: String) {
        val garment = entries[id] ?: error("GameObject does not exist.")
        require(garment.garment != null && garment.editableMesh != null)
        clothRuntimes.remove(id)?.let { garment.editableMesh = it.bindMesh }
    }

    /** Applies live fitting controls to an existing garment using its persisted source measurements. */
    fun reshapeGarment(id: String, shape: GarmentShape): GarmentBuildResult {
        val garment = entries[id] ?: error("Garment object does not exist.")
        val component = garment.garment ?: error("The selected mesh was not created by the garment pattern system.")
        return reshapeGarment(id, component.pattern, shape)
    }

    fun setHairGrooming(id: String, component: HairGroomComponent) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        require(obj.type == GameObjectType.CHARACTER) { "Hair Grooming can only be attached to a CHARACTER object." }
        obj.hairGroom = component
    }

    fun updateHairGrooming(id: String, component: HairGroomComponent) = setHairGrooming(id, component)

    fun removeHairGrooming(id: String): Boolean {
        val obj = entries[id] ?: return false
        val existed = obj.hairGroom != null
        obj.hairGroom = null
        return existed
    }

    fun addComponent(id: String, component: String) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        when (component.uppercase()) {
            "TRANSFORM" -> Unit
            "MESH_RENDERER" -> { require(obj.mesh != null); obj.meshRenderer = obj.meshRenderer ?: MeshRendererComponent() }
            "MESH_FILTER" -> { require(obj.mesh != null); obj.meshFilter = obj.meshFilter ?: MeshFilterComponent(obj.mesh!!.primitive) }
            "MATERIAL" -> { require(obj.mesh != null); obj.material = obj.material ?: MaterialComponent(obj.mesh!!.color) }
            "COLLIDER" -> obj.collider = obj.collider ?: ColliderComponent()
            "SURFACE_PHYSICS" -> {
                require(obj.type == GameObjectType.TERRAIN || obj.collider != null) {
                    "Surface Physics requires a Terrain or an object with a Collider."
                }
                obj.surfacePhysics = obj.surfacePhysics ?: SurfacePhysicsComponent()
            }
            "RIGIDBODY" -> { require(obj.collider != null) { "Add a Collider before a Rigidbody." }; obj.rigidBody = obj.rigidBody ?: RigidBodyComponent() }
            "CAMERA" -> obj.camera = obj.camera ?: CameraComponent()
            "LIGHT" -> obj.light = obj.light ?: LightComponent()
            "AUDIO_SOURCE" -> obj.audioSource = obj.audioSource ?: AudioSourceComponent()
            "ANIMATOR" -> obj.animator = obj.animator ?: AnimatorComponent()
            "SCRIPT" -> obj.script = obj.script ?: ScriptComponent()
            else -> error("Unsupported component: $component")
        }
    }

    /** Validates and stores a scene script; scripts use a safe command DSL, never arbitrary JVM execution. */
    fun setScript(id: String, script: ScriptComponent) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        require(obj.script != null) { "Add a Script Component before editing its source." }
        compileSceneScript(script.source)
        obj.script = script
    }

    /** Returns a readable validation result for the script editor. */
    fun validateScript(id: String, source: String): List<String> {
        require(entries.containsKey(id)) { "GameObject does not exist." }
        return runCatching { compileSceneScript(source); emptyList<String>() }
            .getOrElse { listOf(it.message ?: "Script validation failed.") }
    }

    /** Updates animator playback settings and its ordered transform keyframes. */
    fun setAnimator(id: String, animator: AnimatorComponent) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        require(obj.animator != null) { "Add an Animator component before editing animation settings." }
        obj.animator = animator
    }

    /** Appends a transform keyframe while keeping the timeline strictly ordered. */
    fun addAnimatorKeyframe(id: String, keyframe: AnimationKeyframeComponent) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val animator = obj.animator ?: error("Add an Animator component first.")
        require(animator.keyframes.size < 256) { "An Animator supports up to 256 keyframes." }
        require(keyframe.timeSeconds > animator.keyframes.last().timeSeconds) { "A new keyframe must be later than the last keyframe." }
        obj.animator = animator.copy(keyframes = animator.keyframes + keyframe)
    }

    /** Replaces one keyframe without allowing duplicate or unordered timestamps. */
    fun updateAnimatorKeyframe(id: String, index: Int, keyframe: AnimationKeyframeComponent) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val animator = obj.animator ?: error("Add an Animator component first.")
        require(index in animator.keyframes.indices) { "Animation keyframe index is out of range." }
        val updated = animator.keyframes.toMutableList().also { it[index] = keyframe }
        require(updated.first().timeSeconds == 0f) { "The first animation keyframe must start at 0 seconds." }
        require(updated.zipWithNext().all { it.first.timeSeconds < it.second.timeSeconds }) { "Keyframe times must be strictly increasing." }
        obj.animator = animator.copy(keyframes = updated)
    }

    /** Removes the last keyframe; at least the initial keyframe must remain. */
    fun removeLastAnimatorKeyframe(id: String) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val animator = obj.animator ?: error("Add an Animator component first.")
        require(animator.keyframes.size > 1) { "An Animator must retain its initial keyframe." }
        obj.animator = animator.copy(keyframes = animator.keyframes.dropLast(1))
    }

    /** Updates a configured audio source after validating its settings. */
    fun setAudioSource(id: String, audioSource: AudioSourceComponent) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        require(obj.audioSource != null) { "Add an Audio Source component before editing its settings." }
        obj.audioSource = audioSource
    }

    /** Changes whether this source is allowed to play in the preview/runtime. */
    fun setAudioSourceEnabled(id: String, enabled: Boolean) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val source = obj.audioSource ?: error("Add an Audio Source component first.")
        obj.audioSource = source.copy(enabled = enabled)
    }

    /** Updates a light's color, type, intensity, range and spotlight cone. */
    fun setLight(id: String, light: LightComponent) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        require(obj.type == GameObjectType.LIGHT || obj.light != null) { "Add a Light Component before editing light settings." }
        obj.light = light
    }

    /** Enables or disables this light without deactivating its GameObject. */
    fun setLightEnabled(id: String, enabled: Boolean) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val light = obj.light ?: error("Add a Light Component first.")
        obj.light = light.copy(enabled = enabled)
    }

    /** Updates camera optics and optionally makes this the sole active scene camera. */
    fun setCamera(id: String, camera: CameraComponent) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        require(obj.type == GameObjectType.CAMERA || obj.camera != null) { "Add a Camera Component before editing camera settings." }
        if (camera.primary) entries.values.forEach { other ->
            if (other.id != id && other.camera?.primary == true) other.camera = other.camera!!.copy(primary = false)
        }
        obj.camera = camera
    }

    /** Makes one enabled camera the unique primary camera used by the scene renderer. */
    fun setPrimaryCamera(id: String) {
        val target = entries[id] ?: error("GameObject does not exist.")
        require(target.active && target.camera != null) { "Select an active GameObject with a Camera Component." }
        entries.values.forEach { obj ->
            obj.camera?.let { camera -> obj.camera = camera.copy(primary = obj.id == id) }
        }
    }

    /** Sets the physical response of a walkable terrain or collider surface. */
    fun setSurfacePhysics(id: String, component: SurfacePhysicsComponent) {
        val obj=entries[id] ?: error("GameObject does not exist.")
        require(obj.type == GameObjectType.TERRAIN || obj.collider != null) {
            "Surface Physics requires a Terrain or an object with a Collider."
        }
        obj.surfacePhysics=component
    }

    fun setSurfacePreset(id: String, preset: SurfaceMaterialPreset): SurfacePhysicsComponent {
        val component=SurfacePhysicsComponent.preset(preset)
        setSurfacePhysics(id,component)
        return component
    }

    /** Replaces Rigidbody settings after validating the required collider and all physical values. */
    fun setRigidBody(id: String, body: RigidBodyComponent) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        require(obj.collider != null) { "A Rigidbody requires a Collider." }
        obj.rigidBody = body
    }

    /** Applies an instantaneous impulse. The resulting velocity change is impulse / mass. */
    fun applyRigidBodyImpulse(id: String, impulse: Float3) {
        require(listOf(impulse.x, impulse.y, impulse.z).all { it.isFinite() }) { "Impulse values must be finite." }
        val obj = entries[id] ?: error("GameObject does not exist.")
        val body = obj.rigidBody ?: error("Add a Rigidbody component first.")
        require(!body.isKinematic) { "A kinematic Rigidbody cannot receive impulses." }
        obj.rigidBody = body.copy(linearVelocity = Float3(
            body.linearVelocity.x + impulse.x / body.mass,
            body.linearVelocity.y + impulse.y / body.mass,
            body.linearVelocity.z + impulse.z / body.mass
        ))
    }

    /** Clears the configured launch velocity for the next simulation start/update. */
    fun resetRigidBodyVelocity(id: String) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val body = obj.rigidBody ?: error("Add a Rigidbody component first.")
        obj.rigidBody = body.copy(linearVelocity = Float3())
    }

    fun removeComponent(id: String, component: String) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        when (component.uppercase()) {
            "TRANSFORM" -> error("Transform is mandatory and cannot be removed.")
            "MESH_RENDERER" -> obj.meshRenderer = null
            "MESH_FILTER" -> obj.meshFilter = null
            "MATERIAL" -> obj.material = null
            "COLLIDER" -> { obj.collider = null; obj.rigidBody = null; if(obj.type != GameObjectType.TERRAIN) obj.surfacePhysics = null }
            "SURFACE_PHYSICS" -> obj.surfacePhysics = null
            "RIGIDBODY" -> obj.rigidBody = null
            "CAMERA" -> { require(obj.type != GameObjectType.CAMERA) { "A Camera GameObject requires its Camera component." }; obj.camera = null }
            "LIGHT" -> { require(obj.type != GameObjectType.LIGHT) { "A Light GameObject requires its Light component." }; obj.light = null }
            "AUDIO_SOURCE" -> obj.audioSource = null
            "ANIMATOR" -> obj.animator = null
            "SCRIPT" -> obj.script = null
            else -> error("Unsupported component: $component")
        }
    }

    /** Updates an object's local transform after validating the target object. */
    fun setTransform(id: String, transform: ObjectTransform) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        obj.transform = transform
    }

    /** Restores the selected object's local position, rotation and scale defaults. */
    fun resetTransform(id: String) {
        setTransform(id, ObjectTransform())
    }

    /** Updates collider shape, dimensions and trigger/debug state used by the scene physics runtime. */
    fun setCollider(id: String, collider: ColliderComponent) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        require(obj.collider != null) { "Add a Collider component first." }
        obj.collider = collider
    }

    /** Enables or disables collision participation without removing the component. */
    fun setColliderEnabled(id: String, enabled: Boolean) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val collider = obj.collider ?: error("Add a Collider component first.")
        obj.collider = collider.copy(enabled = enabled)
    }

    /** Stores validated editable triangle geometry on the selected mesh object. */
    fun setEditableMesh(id: String, geometry: EditableMesh) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        require(obj.mesh != null) { "Editable geometry requires a mesh component." }
        val previous = obj.editableMesh
        val topologyChanged = previous != null &&
            (previous.vertices.size != geometry.vertices.size || previous.indices != geometry.indices || previous.quadFaces != geometry.quadFaces)
        var acceptedGeometry = geometry
        if (topologyChanged) {
            val oldMesh = previous ?: error("Previous mesh disappeared during attribute transfer.")
            val hasTransferableAttributes = oldMesh.uvSets.isNotEmpty() ||
                oldMesh.cornerUvSets.isNotEmpty() || obj.autoRig != null || obj.facialBlendShapes != null
            if (hasTransferableAttributes) {
                // Reject a destructive edit if its new surface cannot be mapped back
                // to the old one within the transfer tolerance; never silently drop data.
                val transferred = MeshAttributeTransfer.transfer(
                    oldMesh, geometry, obj.autoRig, obj.facialBlendShapes
                )
                acceptedGeometry = transferred.mesh
                obj.autoRig = transferred.rig
                obj.facialBlendShapes = transferred.facialBlendShapes
            } else {
                obj.autoRig = null
                obj.facialBlendShapes = null
            }
            obj.facialRig = null
            obj.rigAnimation = null
            obj.animationStateMachine = null
        }
        obj.editableMesh = acceptedGeometry
    }

    /** Adds or updates a non-destructive Catmull-Clark modifier without replacing control geometry. */
    fun setSubdivisionModifier(id: String, modifier: SubdivisionModifierComponent) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        require(obj.mesh != null) { "Subdivision requires a mesh component." }
        obj.subdivisionModifier = modifier.copy()
    }

    /** Removes the modifier while leaving the original editable mesh untouched. */
    fun clearSubdivisionModifier(id: String) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        obj.subdivisionModifier = null
    }

    /** Generates a persisted biped skeleton and normalized skin weights for this mesh. */
    /** Rebuilds a character surface into joint-loop quad topology and rebinds its existing skeleton. */
    fun buildHumanAnimationTopology(
        id: String,
        settings: HumanTopologySettings = HumanTopologySettings()
    ): HumanTopologyReport {
        val obj = entries[id] ?: error("GameObject does not exist.")
        require(obj.type == GameObjectType.CHARACTER) { "Human animation topology can only be built for a CHARACTER object." }
        val source = obj.editableMesh ?: obj.mesh?.let { MeshSculpting.createFromPrimitive(it.primitive) }
            ?: error("The character has no editable body surface.")
        val result = HumanAnimationTopology.build(source, obj.autoRig, settings, obj.facialBlendShapes)
        obj.editableMesh = result.mesh
        obj.autoRig = result.rig
        obj.bodyPartCollisionSettings = obj.bodyPartCollisionSettings ?: BodyPartCollisionSettings()
        obj.bodyPartCollisionState = BodyPartCollisionState()
        obj.rigAnimation = null
        obj.animationStateMachine = null
        obj.facialRig = null
        obj.facialBlendShapes = result.facialBlendShapes
        refreshBoundGarmentSkinning(id)
        return result.report
    }

    fun generateAutoRig(id: String): AutoRigComponent {
        val obj = entries[id] ?: error("GameObject does not exist.")
        require(obj.mesh != null) { "Automatic rigging requires a mesh object." }
        val currentMesh = obj.editableMesh ?: MeshSculpting.createFromPrimitive(obj.mesh!!.primitive)
        // Repeated generation starts from the original body surface, never from previously
        // appended procedural finger geometry.
        val mesh = obj.autoRig?.let { HandWeaponAnimation.stripGeneratedHandGeometry(currentMesh,it) } ?: currentMesh
        obj.rigAnimation = null
        obj.animationStateMachine = null
        val built = if (obj.type == GameObjectType.CHARACTER) {
            HandWeaponAnimation.buildRiggedCharacterMesh(mesh).also { obj.editableMesh = it.mesh }
        } else {
            obj.editableMesh = mesh
            HandRigBuildResult(mesh,AutoRigging.generate(mesh))
        }
        return built.rig.also {
            obj.autoRig = it
            obj.bodyPartCollisionSettings = obj.bodyPartCollisionSettings ?: BodyPartCollisionSettings()
            obj.bodyPartCollisionState = BodyPartCollisionState()
            obj.bodyPhysicsConstraintSettings = obj.bodyPhysicsConstraintSettings ?: BodyPhysicsConstraintSettings()
            obj.bodyPhysicsConstraintState = BodyPhysicsConstraintState()
            refreshBoundGarmentSkinning(id)
        }
    }

    fun removeAutoRig(id: String) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        entries.values.filter { it.accessory?.characterId == id }.map { it.id }.forEach(::detachAccessory)
        entries.values.filter { it.weaponAttachment?.characterId == id }.map { it.id }.forEach(::detachWeapon)
        obj.autoRig?.let { rig ->
            obj.editableMesh?.let { mesh -> obj.editableMesh = HandWeaponAnimation.stripGeneratedHandGeometry(mesh,rig) }
        }
        obj.autoRig = null
        obj.bodyPartCollisionState = BodyPartCollisionState()
        obj.bodyPhysicsConstraintState = BodyPhysicsConstraintState()
        obj.rigAnimation = null
        obj.animationStateMachine = null
        entries.values.filter { it.garmentSkinning?.characterId == id }.forEach { it.garmentSkinning = null }
    }

    /** Builds persistent per-vertex facial controls for the selected editable head mesh. */
    fun generateFacialRig(id: String): FacialRigComponent {
        val obj = entries[id] ?: error("GameObject does not exist.")
        require(obj.mesh != null) { "Facial rigging requires a mesh object." }
        val mesh = obj.editableMesh ?: MeshSculpting.createFromPrimitive(obj.mesh!!.primitive)
        obj.editableMesh = mesh
        return FacialRigging.generate(mesh).also { obj.facialRig = it }
    }

    fun setFacialControl(id: String, control: String, value: Float): FacialRigComponent {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val rig = obj.facialRig ?: error("Generate a facial rig first.")
        return FacialRigging.setControl(rig, control, value).also { obj.facialRig = it }
    }

    fun resetFacialPose(id: String): FacialRigComponent {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val rig = obj.facialRig ?: error("Generate a facial rig first.")
        return FacialRigging.reset(rig).also { obj.facialRig = it }
    }

    fun removeFacialRig(id: String) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        obj.facialRig = null
    }

    /** Builds and persists reusable vertex-delta targets for facial expressions. */
    fun generateFacialBlendShapes(id: String): FacialBlendShapeComponent {
        val obj = entries[id] ?: error("GameObject does not exist.")
        require(obj.mesh != null) { "Facial blend shapes require a mesh object." }
        val mesh = obj.editableMesh ?: MeshSculpting.createFromPrimitive(obj.mesh!!.primitive)
        obj.editableMesh = mesh
        return FacialBlendShapes.generate(mesh).also { obj.facialBlendShapes = it }
    }

    fun setFacialBlendShapeWeight(id: String, expressionId: String, value: Float): FacialBlendShapeComponent {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val component = obj.facialBlendShapes ?: error("Generate facial blend shapes first.")
        return FacialBlendShapes.setWeight(component, expressionId, value).also { obj.facialBlendShapes = it }
    }

    fun resetFacialBlendShapes(id: String): FacialBlendShapeComponent {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val component = obj.facialBlendShapes ?: error("Generate facial blend shapes first.")
        return FacialBlendShapes.reset(component).also { obj.facialBlendShapes = it }
    }

    fun applyFacialExpression(id: String, expressionId: String, intensity: Float = 1f): FacialBlendShapeComponent {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val component = obj.facialBlendShapes ?: error("Generate facial blend shapes first.")
        val expressionWeights = FacialExpressionSystem.weights(expressionId, intensity)
        require(expressionWeights.keys.all { it in component.targetDeltas }) {
            "The facial blend-shape set is missing targets required by this expression. Regenerate facial blend shapes."
        }
        return component.copy(weights = expressionWeights).also { obj.facialBlendShapes = it }
    }

    fun setFacialExpressionWeights(id: String, weights: Map<String, Float>): FacialBlendShapeComponent {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val component = obj.facialBlendShapes ?: error("Generate facial blend shapes first.")
        require(weights.all { (target, value) -> target in component.targetDeltas && value.isFinite() && value in 0f..1f })
        return component.copy(weights = weights.filterValues { it > 0f }).also { obj.facialBlendShapes = it }
    }

    fun removeFacialBlendShapes(id: String) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        obj.facialBlendShapes = null
    }

    fun addBone(id: String, name: String, parentIndex: Int, head: Float3, tail: Float3): AutoRigComponent {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val rig = obj.autoRig ?: error("Generate an automatic skeleton first.")
        obj.rigAnimation = null
        obj.animationStateMachine = null
        return AutoRigging.addBone(rig, name, parentIndex, head, tail).also { obj.autoRig = it; refreshBoundGarmentSkinning(id) }
    }

    fun removeBone(id: String, boneIndex: Int): AutoRigComponent {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val rig = obj.autoRig ?: error("Generate an automatic skeleton first.")
        obj.rigAnimation = null
        obj.animationStateMachine = null
        return AutoRigging.removeBone(rig, boneIndex).also { obj.autoRig = it; refreshBoundGarmentSkinning(id) }
    }

    fun reparentBone(id: String, boneIndex: Int, parentIndex: Int): AutoRigComponent {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val rig = obj.autoRig ?: error("Generate an automatic skeleton first.")
        obj.animationStateMachine = null
        return AutoRigging.reparentBone(rig, boneIndex, parentIndex).also { obj.autoRig = it; refreshBoundGarmentSkinning(id) }
    }

    fun translateBone(id: String, boneIndex: Int, delta: Float3): AutoRigComponent {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val rig = obj.autoRig ?: error("Generate an automatic skeleton first.")
        return AutoRigging.translateBone(rig, boneIndex, delta).also { obj.autoRig = it; refreshBoundGarmentSkinning(id) }
    }

    fun setBoneRotation(id: String, boneIndex: Int, rotation: Float3): AutoRigComponent {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val rig = obj.autoRig ?: error("Generate an automatic skeleton first.")
        return AutoRigging.setBoneRotation(rig, boneIndex, rotation).also { obj.autoRig = it }
    }

    fun solveTwoBoneIk(
        id: String,
        rootBoneName: String,
        middleBoneName: String,
        endEffectorBoneName: String,
        target: Float3,
        poleTarget: Float3? = null
    ): AutoRigComponent {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val rig = obj.autoRig ?: error("Generate an automatic skeleton first.")
        val root = rig.bones.indexOfFirst { it.name.equals(rootBoneName, ignoreCase = true) }
        val middle = rig.bones.indexOfFirst { it.name.equals(middleBoneName, ignoreCase = true) }
        val end = rig.bones.indexOfFirst { it.name.equals(endEffectorBoneName, ignoreCase = true) }
        require(root >= 0 && middle >= 0 && end >= 0) { "The selected limb chain is not available in this skeleton." }
        return AutoRigging.solveTwoBoneIk(rig, root, middle, end, target, poleTarget = poleTarget).also { obj.autoRig = it }
    }

    fun solveMultiTargetIk(id: String, targets: List<IkChainTarget>, passes: Int = 8): AutoRigComponent {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val rig = obj.autoRig ?: error("Generate an automatic skeleton first.")
        return AutoRigging.solveMultiTargetIk(rig, targets, passes).also { obj.autoRig = it }
    }

    /** Installs a built-in human motion as a real, serialized skeletal clip on this rig. */
    fun addHumanMotionClip(id: String, motionId: String, clipName: String? = null): RigAnimationClip {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val rig = obj.autoRig ?: error("Generate an automatic skeleton first.")
        val state = obj.rigAnimation ?: RigAnimationComponent()
        require(state.clips.size < 128) { "The rig has reached its 128-clip limit." }
        val clip = HumanMotionLibrary.createClip(rig, motionId, clipName)
        require(state.clips.none { it.name.equals(clip.name, true) }) {
            "An animation clip named '${clip.name}' already exists. Choose another clip name or remove the existing clip."
        }
        obj.rigAnimation = state.copy(clips = state.clips + clip)
        return clip
    }

    /** Installs the four locomotion assets and wires them into the real state machine. */
    fun installHumanLocomotionSet(id: String): AnimationStateMachineComponent {
        val obj = entries[id] ?: error("GameObject does not exist.")
        require(obj.autoRig != null) { "Generate a humanoid skeleton first." }
        val mapping = linkedMapOf(
            "Idle" to "idle_relaxed",
            "Walk" to "walk_forward",
            "Run" to "run_forward",
            "Jump" to "jump_up"
        )
        mapping.forEach { (stateName, motionId) ->
            val asset = HumanMotionLibrary.find(motionId) ?: error("Missing built-in locomotion asset: " + motionId)
            val existing = obj.rigAnimation?.clips?.firstOrNull { it.name.equals(asset.name, true) }
            if (existing == null) addHumanMotionClip(id, motionId)
        }
        val clipNames = mapping.mapValues { (_, motionId) ->
            HumanMotionLibrary.find(motionId)!!.name
        }
        return createAnimationStateMachine(id, clipNames)
    }

    /** Creates a persistent clip with a rest-pose key at time zero for every current bone. */
    fun createRigAnimationClip(id: String, name: String, durationSeconds: Float, framesPerSecond: Int = 30): RigAnimationClip {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val rig = obj.autoRig ?: error("Generate an automatic skeleton first.")
        require(obj.rigAnimation?.clips?.none { it.name.equals(name, true) } != false) { "An animation clip with this name already exists." }
        val tracks = rig.bones.map { bone -> BoneAnimationTrack(bone.name, listOf(BoneAnimationKeyframe(0f, bone.rotationDegrees))) }
        val clip = RigAnimationClip(name.trim(), durationSeconds, tracks, framesPerSecond)
        val state = obj.rigAnimation ?: RigAnimationComponent()
        obj.rigAnimation = state.copy(clips = state.clips + clip)
        return clip
    }

    /** Records every current bone pose at the requested timeline time (including IK-solved poses). */
    fun recordRigAnimationKeyframe(id: String, clipName: String, timeSeconds: Float): RigAnimationClip {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val rig = obj.autoRig ?: error("Generate an automatic skeleton first.")
        val state = obj.rigAnimation ?: error("Create an animation clip first.")
        val clip = state.clips.firstOrNull { it.name.equals(clipName, true) } ?: error("Animation clip does not exist.")
        require(timeSeconds.isFinite() && timeSeconds in 0f..clip.durationSeconds)
        val updated = rig.bones.fold(clip) { current, bone ->
            RigAnimation.upsertKeyframe(current, bone.name, timeSeconds, bone.rotationDegrees)
        }
        obj.rigAnimation = state.copy(clips = state.clips.map { if (it.name == clip.name) updated else it })
        return updated
    }

    /** Starts a clip and optionally blends from the current constrained rig pose. */
    fun playRigAnimation(id: String, clipName: String, transitionSeconds: Float = 0f, loop: Boolean = true, speed: Float = 1f) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val rig = obj.autoRig ?: error("Generate an automatic skeleton first.")
        val state = obj.rigAnimation ?: error("Create an animation clip first.")
        require(transitionSeconds.isFinite() && transitionSeconds in 0f..30f)
        require(speed.isFinite() && speed in 0f..20f)
        val clip = state.clips.firstOrNull { it.name.equals(clipName, true) } ?: error("Animation clip does not exist.")
        obj.rigAnimation = state.copy(
            activeClip = clip.name, playbackTimeSeconds = 0f, playing = true, loop = loop, speed = speed,
            transitionSourcePose = if (transitionSeconds > 0f) rig.bones.map { it.rotationDegrees } else null,
            transitionElapsedSeconds = 0f, transitionDurationSeconds = transitionSeconds
        )
    }

    fun pauseRigAnimation(id: String) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val state = obj.rigAnimation ?: error("This rig has no animation component.")
        obj.rigAnimation = state.copy(playing = false)
    }

    /** Scrubs a clip to an exact timeline position and immediately evaluates its constrained pose. */
    fun seekRigAnimation(id: String, clipName: String, timeSeconds: Float) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val rig = obj.autoRig ?: error("Generate an automatic skeleton first.")
        val state = obj.rigAnimation ?: error("This rig has no animation component.")
        val clip = state.clips.firstOrNull { it.name.equals(clipName, true) } ?: error("Animation clip does not exist.")
        require(timeSeconds.isFinite() && timeSeconds in 0f..clip.durationSeconds)
        obj.autoRig = RigAnimation.evaluate(rig, clip, timeSeconds)
        obj.rigAnimation = state.copy(activeClip = clip.name, playbackTimeSeconds = timeSeconds, playing = false,
            transitionSourcePose = null, transitionElapsedSeconds = 0f, transitionDurationSeconds = 0f)
    }

    fun stopRigAnimation(id: String, restoreRestPose: Boolean = false) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val rig = obj.autoRig ?: error("Generate an automatic skeleton first.")
        val state = obj.rigAnimation ?: error("This rig has no animation component.")
        obj.rigAnimation = state.copy(playing = false, playbackTimeSeconds = 0f, transitionSourcePose = null,
            transitionElapsedSeconds = 0f, transitionDurationSeconds = 0f)
        if (restoreRestPose) {
            val clip = state.activeClip?.let { name -> state.clips.firstOrNull { it.name == name } }
            if (clip != null) {
                val restored = clip.tracks.fold(rig) { current, track ->
                    val index = current.bones.indexOfFirst { it.name.equals(track.boneName, true) }
                    if (index < 0) current else AutoRigging.setBoneRotation(current, index, track.keyframes.first().rotationDegrees)
                }
                obj.autoRig = restored
            }
        }
    }

    /** Enables persistent movement simulation for an object with a Character component. */
    /** Updates live character movement limits and synchronizes its capsule collider dimensions. */
    fun setCharacterSettings(id: String, settings: CharacterComponent) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        require(obj.character != null) { "The selected object does not have a Character component." }
        obj.character = settings
        obj.collider?.let { collider ->
            if (collider.shape == ColliderShape.CAPSULE) {
                obj.collider = collider.copy(radius = settings.radius, height = settings.height)
            }
        }
    }

    fun enableCharacterController(id: String, footIk: FootIkSettings = FootIkSettings()) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        require(obj.character != null) { "Add a Character component before enabling its controller." }
        val footOffset = characterFootOffset(obj)
        val ground = sampleGroundHeight(obj.transform.position.x,obj.transform.position.z,obj.id,obj.transform.position.y)
        obj.transform = obj.transform.copy(position=obj.transform.position.copy(y=ground+footOffset))
        obj.characterControllerState = obj.characterControllerState ?: CharacterControllerState()
        obj.footIkSettings = footIk
        obj.footPlantState = obj.footPlantState ?: FootPlantState()
    }

    private fun characterFootOffset(obj: GameObject): Float {
        val rig = obj.autoRig ?: return (obj.character?.height ?: 1f)*0.5f
        val footBones = rig.bones.filter { it.name.equals("Foot_L",true) || it.name.equals("Foot_R",true) }
        val lowest = if (footBones.isNotEmpty()) footBones.minOf { minOf(it.head.y,it.tail.y) }
            else rig.bones.minOf { minOf(it.head.y,it.tail.y) }
        return (-lowest).coerceAtLeast(0f)
    }

    /** Configures automatic self-collision between non-adjacent skeletal body parts. */
    fun setBodyPartCollisionSettings(id: String, settings: BodyPartCollisionSettings) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        require(obj.autoRig != null) { "Generate or import a skeleton before enabling body-part collisions." }
        obj.bodyPartCollisionSettings = settings
        if (!settings.enabled) obj.bodyPartCollisionState = BodyPartCollisionState()
    }

    fun enableBodyPartCollisions(id: String, settings: BodyPartCollisionSettings = BodyPartCollisionSettings()) {
        setBodyPartCollisionSettings(id,settings.copy(enabled=true))
    }

    fun disableBodyPartCollisions(id: String) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val current = obj.bodyPartCollisionSettings ?: BodyPartCollisionSettings()
        obj.bodyPartCollisionSettings = current.copy(enabled=false)
        obj.bodyPartCollisionState = BodyPartCollisionState()
    }

    /** Evaluates body self-collision immediately after manual bone edits or timeline scrubbing. */
    fun updateBodyPartCollisions(id: String): BodyPartCollisionState {
        val obj = entries[id] ?: error("GameObject does not exist.")
        require(obj.autoRig != null) { "Generate or import a skeleton before solving body-part collisions." }
        if (obj.bodyPartCollisionSettings == null) {
            obj.bodyPartCollisionSettings = BodyPartCollisionSettings()
        }
        applyBodyPartCollisions(obj)
        return obj.bodyPartCollisionState ?: BodyPartCollisionState()
    }

    private fun applyBodyPartCollisions(obj: GameObject) {
        val settings = obj.bodyPartCollisionSettings ?: return
        val rig = obj.autoRig ?: return
        if (!settings.enabled) {
            obj.bodyPartCollisionState = BodyPartCollisionState()
            return
        }
        val result = BodyPartCollisionSolver.solve(rig,settings)
        obj.autoRig = result.rig
        obj.bodyPartCollisionState = result.state
        obj.animationStateMachine?.let { machine ->
            obj.animationStateMachine = machine.copy(parameters = machine.parameters +
                ("bodyCollisionContacts" to result.state.contacts.size.toFloat()) +
                ("bodyCollisionMaxPenetration" to result.state.maximumPenetration) +
                ("bodyCollisionCorrections" to result.state.correctedPairs.toFloat()))
        }
    }

    /** Configures hard joint limits and damped angular-velocity constraints for a character rig. */
    fun setBodyPhysicsConstraintSettings(id: String, settings: BodyPhysicsConstraintSettings) {
        val obj=entries[id] ?: error("GameObject does not exist.")
        require(obj.autoRig != null) { "Generate or import a skeleton before configuring body physics constraints." }
        obj.bodyPhysicsConstraintSettings=settings
        if(!settings.enabled) obj.bodyPhysicsConstraintState=BodyPhysicsConstraintState()
    }

    fun disableBodyPhysicsConstraints(id: String) {
        val obj=entries[id] ?: error("GameObject does not exist.")
        val current=obj.bodyPhysicsConstraintSettings ?: BodyPhysicsConstraintSettings()
        obj.bodyPhysicsConstraintSettings=current.copy(enabled=false)
        obj.bodyPhysicsConstraintState=BodyPhysicsConstraintState()
    }

    fun enableBodyPhysicsConstraints(id: String, settings: BodyPhysicsConstraintSettings = BodyPhysicsConstraintSettings()) {
        setBodyPhysicsConstraintSettings(id,settings.copy(enabled=true))
    }

    /** Runs the physical joint solver immediately after a manual pose edit or timeline scrub. */
    fun updateBodyPhysicsConstraints(id: String, deltaSeconds: Float = 1f/60f): BodyPhysicsConstraintState {
        val obj=entries[id] ?: error("GameObject does not exist.")
        require(obj.autoRig != null) { "Generate or import a skeleton before solving body physics constraints." }
        if(obj.bodyPhysicsConstraintSettings==null) obj.bodyPhysicsConstraintSettings=BodyPhysicsConstraintSettings()
        applyBodyPhysicsConstraints(obj,deltaSeconds)
        return obj.bodyPhysicsConstraintState ?: BodyPhysicsConstraintState()
    }

    private fun applyBodyPhysicsConstraints(obj: GameObject, deltaSeconds: Float) {
        val settings=obj.bodyPhysicsConstraintSettings ?: return
        val rig=obj.autoRig ?: return
        if(!settings.enabled) {
            obj.bodyPhysicsConstraintState=BodyPhysicsConstraintState()
            return
        }
        val result=BodyPhysicsConstraintSolver.solve(
            rig,settings,obj.bodyPhysicsConstraintState ?: BodyPhysicsConstraintState(),deltaSeconds
        )
        obj.autoRig=result.rig
        obj.bodyPhysicsConstraintState=result.state
        obj.animationStateMachine?.let { machine ->
            obj.animationStateMachine=machine.copy(parameters=machine.parameters+
                ("bodyConstraintJoints" to result.state.constrainedJoints.toFloat())+
                ("bodyConstraintLimitViolation" to result.state.maximumLimitViolationDegrees)+
                ("bodyConstraintSpeedViolationDegreesPerSecond" to result.state.maximumAngularSpeedViolationDegreesPerSecond))
        }
    }

    /** Updates balance-controller tuning while preserving runtime measurements. */
    fun setCharacterBalanceSettings(id: String, settings: CharacterBalanceSettings) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        require(obj.character != null) { "The selected object does not have a Character component." }
        obj.characterBalanceSettings = settings
        if (!settings.enabled) obj.characterBalanceState = CharacterBalanceState()
    }

    fun setCharacterMoveInput(id: String, x: Float, z: Float) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        require(x.isFinite() && z.isFinite() && abs(x) <= 1f && abs(z) <= 1f)
        val state = obj.characterControllerState ?: error("Enable the Character Controller first.")
        obj.characterControllerState = state.copy(moveInput = Float3(x,0f,z))
    }

    fun requestCharacterJump(id: String): Boolean {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val state = obj.characterControllerState ?: error("Enable the Character Controller first.")
        if (!state.grounded || state.jumpRequested || (obj.character?.jumpHeight ?: 0f) <= 0f) return false
        obj.characterControllerState = state.copy(jumpRequested = true)
        return true
    }

    fun setFootIkSettings(id: String, settings: FootIkSettings) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        require(obj.autoRig != null) { "Generate a skeleton before configuring Foot IK." }
        obj.footIkSettings = settings
    }

    fun disableCharacterController(id: String) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        obj.characterControllerState = obj.characterControllerState?.copy(enabled = false,moveInput = Float3())
        obj.footPlantState = FootPlantState()
    }

    /** Integrates input, acceleration, gravity, ground contact and obstacle blocking for every enabled character. */
    fun advanceCharacterControllers(deltaSeconds: Float) {
        require(deltaSeconds.isFinite() && deltaSeconds >= 0f)
        val dt = deltaSeconds.coerceAtMost(0.05f)
        if (dt <= 0f) return
        entries.values.toList().forEach { obj ->
            val state = obj.characterControllerState ?: return@forEach
            val settings = obj.character ?: return@forEach
            if (!state.enabled) return@forEach
            val equipmentItems = obj.infantryEquipment?.items.orEmpty()
            val boots = equipmentItems.firstOrNull { it.kind == InfantryEquipmentKind.BOOTS && !it.broken }
            val harness = equipmentItems.firstOrNull { it.kind == InfantryEquipmentKind.CLIMBING_HARNESS && !it.broken }
            val rope = equipmentItems.firstOrNull { it.kind == InfantryEquipmentKind.ROPE && !it.broken }
            val climbingCondition = if (harness != null && rope != null) minOf(harness.condition, rope.condition) else 0f
            val effectiveSlopeDegrees = (settings.maximumSlopeDegrees + 18f * climbingCondition).coerceAtMost(75f)
            val inputLength = sqrt(state.moveInput.x*state.moveInput.x + state.moveInput.z*state.moveInput.z)
            val inputScale = if (inputLength > 1f) 1f/inputLength else 1f
            val initialPosition=obj.transform.position
            val initialFootOffset=characterFootOffset(obj)
            val initialGround=sampleGroundContact(
                initialPosition.x,initialPosition.y-initialFootOffset+settings.stepHeight,
                initialPosition.z,obj.id,settings.stepHeight+settings.stepDownDistance
            )
            val initialSurface=initialGround?.first?.let { surfacePhysicsFor(it) }
                ?: SurfacePhysicsComponent()
            val desiredSpeed=settings.moveSpeed*initialSurface.movementSpeedMultiplier*(1f+0.12f*(boots?.condition ?: 0f))
            val desiredX = state.moveInput.x*inputScale*desiredSpeed
            val desiredZ = state.moveInput.z*inputScale*desiredSpeed
            val horizontalAcceleration = (settings.moveSpeed*12f*(0.15f+0.85f*initialSurface.traction)).coerceAtLeast(0.1f)
            fun approach(current: Float, target: Float) = current + (target-current).coerceIn(-horizontalAcceleration*dt,horizontalAcceleration*dt)
            var vx = approach(state.velocity.x,desiredX)
            var vz = approach(state.velocity.z,desiredZ)
            if (inputLength < 0.0001f) {
                // Low-friction surfaces preserve momentum; sand/mud stop the character quickly.
                val damping = kotlin.math.exp(-initialSurface.friction*4f*dt)
                vx *= damping; vz *= damping
            }
            var vertical = state.verticalVelocity
            var y = obj.transform.position.y
            val footOffset = characterFootOffset(obj)
            var grounded = state.grounded
            val priorEnvironment = obj.characterEnvironmentState ?: CharacterEnvironmentState()
            val waterAtCharacter = waterSimulation.sample(initialPosition.x, initialPosition.z)
            val characterBottom = initialPosition.y-footOffset
            val characterTop = initialPosition.y+settings.height-footOffset
            val submergedFraction = ((waterAtCharacter.height-characterBottom) /
                (characterTop-characterBottom).coerceAtLeast(0.001f)).coerceIn(0f,1f)
            if (submergedFraction > 0f) {
                val waterDrag = kotlin.math.exp(-1.8f*submergedFraction*dt)
                vx *= waterDrag
                vz *= waterDrag
                vertical += settings.gravity*submergedFraction*1.12f*dt
                if (!priorEnvironment.inWater && submergedFraction > 0.05f) {
                    waterSimulation.addImpulse(initialPosition.x,initialPosition.z,settings.radius*3f,0.45f)
                }
                grounded = false
            }
            if (state.jumpRequested && grounded) {
                vertical = sqrt(2f*settings.gravity*settings.jumpHeight)
                grounded = false
            }
            vertical -= settings.gravity*dt
            val current = obj.transform.position
            val candidateX = current.x+vx*dt
            val candidateZ = current.z+vz*dt
            fun blocked(
                x: Float,z: Float,rootY: Float = y,ignoreSurfaceId: String? = null,
                stepDownFromY: Float? = null
            ): Boolean = entries.values.any { obstacle ->
                if (obstacle.id == obj.id || obstacle.id == ignoreSurfaceId || obstacle.collider?.let { !it.enabled || it.isTrigger } != false) false
                else {
                    val collider = obstacle.collider!!
                    val halfX = collider.radius*obstacle.transform.scale.x
                    val halfZ = collider.radius*obstacle.transform.scale.z
                    val centerY = obstacle.transform.position.y
                    val halfHeight = collider.height*obstacle.transform.scale.y*0.5f
                    val bottom = centerY-halfHeight
                    val top = if (obstacle.type == GameObjectType.PLANE || obstacle.type == GameObjectType.TERRAIN) centerY else centerY+halfHeight
                    val targetFootY = rootY-footOffset
                    val leavingStepTop = stepDownFromY != null && top <= stepDownFromY+0.015f &&
                        top > targetFootY+0.015f
                    val moveX = x-obj.transform.position.x
                    val moveZ = z-obj.transform.position.z
                    val movingAway = moveX*(x-obstacle.transform.position.x)+
                        moveZ*(z-obstacle.transform.position.z) > 1e-6f
                    val leavingLowObstacleBehind = movingAway && top > targetFootY+0.015f &&
                        top <= targetFootY+settings.stepHeight+0.015f
                    val verticalOverlap = !leavingStepTop && !leavingLowObstacleBehind &&
                        targetFootY < top-0.015f && targetFootY+settings.height > bottom+0.015f
                    verticalOverlap && abs(x-obstacle.transform.position.x) < settings.radius+halfX &&
                        abs(z-obstacle.transform.position.z) < settings.radius+halfZ
                }
            } || environmentPhysicsColliders.any { collider ->
                val targetFootY = rootY-footOffset
                targetFootY < collider.center.y+collider.halfExtents.y-0.015f &&
                    targetFootY+settings.height > collider.center.y-collider.halfExtents.y+0.015f &&
                    abs(x-collider.center.x) < settings.radius+collider.halfExtents.x &&
                    abs(z-collider.center.z) < settings.radius+collider.halfExtents.z
            }

            // Ground-aware horizontal movement: sample the destination before collision resolution.
            // This lets the capsule rise onto a walkable step instead of treating every stair riser
            // as a full-height wall, while still rejecting steps above the configured limit.
            fun moveAcrossAxis(targetX: Float,targetZ: Float): Boolean {
                val currentFootY = y-footOffset
                if (vertical <= 0f) {
                    val probeY = currentFootY+settings.stepHeight
                    val probeDepth = settings.stepHeight+settings.stepDownDistance
                    val centerSupport = sampleGroundContact(targetX,probeY,targetZ,obj.id,probeDepth)
                    // The capsule's leading edge reaches a stair before its center does.
                    // Use a forward support probe only when the center has no ground sample;
                    // on continuous slopes the center sample remains authoritative.
                    val moveX = targetX-obj.transform.position.x
                    val moveZ = targetZ-obj.transform.position.z
                    val moveLength = sqrt(moveX*moveX+moveZ*moveZ)
                    val frontSupport = if ((centerSupport == null || centerSupport.first == "world-ground") && moveLength > 1e-6f) {
                        sampleGroundContact(
                            targetX+moveX/moveLength*settings.radius,probeY,
                            targetZ+moveZ/moveLength*settings.radius,obj.id,probeDepth
                        )
                    } else null
                    val support = when {
                        centerSupport == null -> frontSupport
                        centerSupport.first == "world-ground" && frontSupport != null &&
                            frontSupport.second.y > centerSupport.second.y+0.001f -> frontSupport
                        else -> centerSupport
                    }
                    if (support != null) {
                        val slopeLimit = kotlin.math.cos(Math.toRadians(effectiveSlopeDegrees.toDouble())).toFloat()
                        // A steep triangle is a real obstruction to walking, not a missing floor
                        // that the capsule may silently cross.
                        if (support.third.y < slopeLimit) return false
                        val rise = support.second.y-currentFootY
                        if (rise <= settings.stepHeight+0.001f &&
                            rise >= -settings.stepDownDistance-0.001f) {
                            val steppedRootY = support.second.y+footOffset
                            val descendingStep = if (rise < -0.001f) currentFootY else null
                            if (!blocked(targetX,targetZ,steppedRootY,stepDownFromY=descendingStep)) {
                                obj.transform = obj.transform.copy(position=obj.transform.position.copy(x=targetX,z=targetZ,y=steppedRootY))
                                y = steppedRootY
                                vertical = 0f
                                grounded = true
                                return true
                            }
                        }
                    }
                }
                if (!blocked(targetX,targetZ)) {
                    obj.transform = obj.transform.copy(position=obj.transform.position.copy(x=targetX,z=targetZ))
                    return true
                }
                return false
            }
            if (abs(candidateX-current.x)>1e-6f && !moveAcrossAxis(candidateX,current.z)) vx=0f
            if (abs(candidateZ-current.z)>1e-6f && !moveAcrossAxis(obj.transform.position.x,candidateZ)) vz=0f

            val currentFootY = y-footOffset
            val groundHit = sampleGroundContact(
                obj.transform.position.x,currentFootY+settings.stepHeight,
                obj.transform.position.z,obj.id,settings.stepHeight+settings.stepDownDistance
            )
            val slopeLimit = kotlin.math.cos(Math.toRadians(settings.maximumSlopeDegrees.toDouble())).toFloat()
            val groundRise = groundHit?.second?.y?.minus(currentFootY)
            val walkableGround = groundHit != null && groundHit.third.y >= slopeLimit &&
                groundRise != null && groundRise <= settings.stepHeight+0.001f &&
                groundRise >= -settings.stepDownDistance-0.001f
            val groundRootY = if (walkableGround) groundHit!!.second.y+footOffset else Float.NEGATIVE_INFINITY
            val steepGround = groundHit != null && !walkableGround && groundHit.third.y > 0f &&
                groundRise != null && groundRise <= settings.stepHeight+0.001f &&
                groundRise >= -settings.stepDownDistance-0.001f
            val preContactVerticalSpeed=vertical
            val contactSurface=groundHit?.first?.let { surfacePhysicsFor(it) } ?: SurfacePhysicsComponent()
            if (walkableGround && nextY <= groundRootY && vertical <= 0f) {
                y = groundRootY
                val bounceSpeed=if(preContactVerticalSpeed < -1.5f && contactSurface.restitution > 0.08f)
                    -preContactVerticalSpeed*contactSurface.restitution else 0f
                if(bounceSpeed>0.2f) {
                    vertical=bounceSpeed
                    grounded=false
                } else {
                    vertical=0f
                    grounded=true
                }
            } else if (steepGround && vertical <= 0f && nextY <= groundHit!!.second.y+footOffset) {
                // Keep contact on an over-steep surface and project gravity onto its plane.
                // This produces a real downhill slide instead of allowing the character to fall
                // through the terrain or climb it as if it were horizontal ground.
                val normal = groundHit.third
                val slopeSlip=(1f-contactSurface.slopeGrip)*(1f-0.65f*climbingCondition)
                val slideDamping=kotlin.math.exp(-contactSurface.friction*dt)
                val slideAccelerationX = settings.gravity*normal.x*normal.y*slopeSlip
                val slideAccelerationZ = settings.gravity*normal.z*normal.y*slopeSlip
                val slideVx = (state.velocity.x+slideAccelerationX*dt)*slideDamping
                val slideVz = (state.velocity.z+slideAccelerationZ*dt)*slideDamping
                val slideX = obj.transform.position.x+slideVx*dt
                val slideZ = obj.transform.position.z+slideVz*dt
                val slideHit = sampleGroundContact(
                    slideX,groundHit.second.y+settings.stepHeight,slideZ,obj.id,
                    settings.stepHeight+settings.stepDownDistance
                )
                if (slideHit != null && slideHit.third.y > 0f &&
                    !blocked(slideX,slideZ,slideHit.second.y+footOffset,slideHit.first)) {
                    obj.transform = obj.transform.copy(position=obj.transform.position.copy(x=slideX,z=slideZ))
                    y = slideHit.second.y+footOffset
                    vertical = 0f
                    grounded = true
                } else {
                    y = nextY
                    grounded = false
                }
            } else {
                y = nextY; grounded = false
            }
            obj.transform = obj.transform.copy(position=obj.transform.position.copy(y=y))
            val actualVx = (obj.transform.position.x-current.x)/dt
            val actualVz = (obj.transform.position.z-current.z)/dt
            val actualSpeed = sqrt(actualVx*actualVx+actualVz*actualVz)
            val speedSmoothing = 1f-kotlin.math.exp(-10f*dt)
            val smoothedSpeed = state.smoothedSpeed+(actualSpeed-state.smoothedSpeed)*speedSmoothing
            val landedThisFrame = !state.grounded && groundHit != null && walkableGround && preContactVerticalSpeed < 0f
            val travelledDistance = sqrt(
                (obj.transform.position.x-current.x)*(obj.transform.position.x-current.x) +
                    (obj.transform.position.z-current.z)*(obj.transform.position.z-current.z)
            )
            if (travelledDistance > 0.001f && obj.infantryEquipment != null) {
                val slopeAngle = groundHit?.third?.y?.let { Math.toDegrees(kotlin.math.acos(it.coerceIn(-1f,1f)).toDouble()).toFloat() } ?: 0f
                val climbingOnSteepGround = climbingCondition > 0f && slopeAngle > settings.maximumSlopeDegrees + 1f
                val currentItems = obj.infantryEquipment!!.items
                obj.infantryEquipment = InfantryEquipmentComponent(currentItems.map { item ->
                    val wear = when {
                        item.kind == InfantryEquipmentKind.BOOTS && !item.broken -> travelledDistance * 0.025f
                        climbingOnSteepGround && (item.kind == InfantryEquipmentKind.CLIMBING_HARNESS || item.kind == InfantryEquipmentKind.ROPE) && !item.broken -> travelledDistance * 0.06f
                        else -> 0f
                    }
                    if (wear > 0f) item.copy(durability = (item.durability - wear).coerceAtLeast(0f)) else item
                })
            }
            val gaitPhase = if (grounded && actualSpeed > 0.08f)
                (state.gaitPhase+travelledDistance/settings.strideLength)%1f else state.gaitPhase
            val landingThisFrame=!state.grounded && groundHit!=null && walkableGround && preContactVerticalSpeed<0f
            val footstepDelta=if(grounded && actualSpeed>0.08f) {
                val before=(state.gaitPhase*2f).toInt()
                val advanced=state.gaitPhase*2f+travelledDistance/settings.strideLength*2f
                (kotlin.math.floor(advanced).toInt()-before).coerceAtLeast(0)
            } else 0
            val activeSurface=if(grounded) groundHit else null
            val activeSurfacePhysics=activeSurface?.first?.let { entries[it]?.surfacePhysics } ?: SurfacePhysicsComponent()
            val environment=priorEnvironment
            val environmentWater = waterSimulation.sample(obj.transform.position.x,obj.transform.position.z)
            val finalBottom = obj.transform.position.y-footOffset
            val finalTop = obj.transform.position.y+settings.height-footOffset
            val finalSubmerged = ((environmentWater.height-finalBottom)/(finalTop-finalBottom).coerceAtLeast(0.001f)).coerceIn(0f,1f)
            obj.characterEnvironmentState=CharacterEnvironmentState(
                surfaceId=activeSurface?.first,
                surfacePreset=activeSurface?.first?.let { surfacePhysicsFor(it).preset } ?: SurfaceMaterialPreset.DEFAULT,
                surfaceNormal=activeSurface?.third ?: Float3(0f,1f,0f),
                friction=activeSurfacePhysics.friction,
                traction=activeSurfacePhysics.traction,
                movementSpeedMultiplier=activeSurfacePhysics.movementSpeedMultiplier,
                grounded=grounded,
                landingImpactSpeed=if(landingThisFrame) abs(preContactVerticalSpeed) else environment.landingImpactSpeed,
                landingCount=environment.landingCount+(if(landingThisFrame) 1 else 0),
                footstepCount=environment.footstepCount+footstepDelta,
                inWater=finalSubmerged>0.01f,
                submergedFraction=finalSubmerged
            )
            val leftStance = gaitPhase < settings.stanceRatio
            val rightPhase = (gaitPhase+0.5f)%1f
            val rightStance = rightPhase < settings.stanceRatio
            obj.characterControllerState = state.copy(
                velocity=Float3(actualVx,vertical,actualVz),verticalVelocity=vertical,
                grounded=grounded,jumpRequested=false,gaitPhase=gaitPhase,smoothedSpeed=smoothedSpeed
            )
            obj.animationStateMachine?.let { machine ->
                obj.animationStateMachine = machine.copy(parameters=machine.parameters +
                    ("speed" to smoothedSpeed) + ("actualSpeed" to actualSpeed) +
                    ("grounded" to if (grounded) 1f else 0f) +
                    ("landed" to if (landedThisFrame) 1f else 0f) +
                    ("directionX" to if (settings.moveSpeed > 0f) (actualVx/settings.moveSpeed).coerceIn(-1f,1f) else 0f) +
                    ("directionZ" to if (settings.moveSpeed > 0f) (actualVz/settings.moveSpeed).coerceIn(-1f,1f) else 0f) +
                    ("verticalSpeed" to vertical) + ("falling" to if (!grounded && vertical < -0.1f) 1f else 0f) +
                    ("jump" to if (state.jumpRequested && !grounded) 1f else 0f) +
                    ("gaitPhase" to gaitPhase) +
                    ("surfaceMaterialIndex" to (obj.characterEnvironmentState?.surfacePreset?.ordinal ?: 0).toFloat()) +
                    ("surfaceFriction" to (obj.characterEnvironmentState?.friction ?: 0.65f)) +
                    ("surfaceTraction" to (obj.characterEnvironmentState?.traction ?: 0.8f)) +
                    ("surfaceSpeedMultiplier" to (obj.characterEnvironmentState?.movementSpeedMultiplier ?: 1f)) +
                    ("surfaceNormalX" to (obj.characterEnvironmentState?.surfaceNormal?.x ?: 0f)) +
                    ("surfaceNormalY" to (obj.characterEnvironmentState?.surfaceNormal?.y ?: 1f)) +
                    ("surfaceNormalZ" to (obj.characterEnvironmentState?.surfaceNormal?.z ?: 0f)) +
                    ("footstepCount" to (obj.characterEnvironmentState?.footstepCount ?: 0).toFloat()) +
                    ("landingImpactSpeed" to (obj.characterEnvironmentState?.landingImpactSpeed ?: 0f)) +
                    ("leftFootStance" to if (grounded && (actualSpeed <= 0.08f || leftStance)) 1f else 0f) +
                    ("rightFootStance" to if (grounded && (actualSpeed <= 0.08f || rightStance)) 1f else 0f))
                val locomotionState = machine.states.firstOrNull { it.name.equals(machine.currentState,true) }
                val animation = obj.rigAnimation
                if (locomotionState != null && animation?.playing == true &&
                    (machine.currentState.equals("Walk",true) || machine.currentState.equals("Run",true)) &&
                    actualSpeed > 0.08f) {
                    val synchronizedSpeed = locomotionState.speed*
                        (smoothedSpeed/settings.gaitReferenceSpeed).coerceIn(0.1f,3.5f)
                    obj.rigAnimation = animation.copy(speed=synchronizedSpeed)
                }
            }
        }
    }

    private fun groundWorldPoint(obj: GameObject, point: Float3): Float3 {
        val scaled = Float3(point.x*obj.transform.scale.x,point.y*obj.transform.scale.y,point.z*obj.transform.scale.z)
        val rx=Math.toRadians(obj.transform.rotationDegrees.x.toDouble()).toFloat()
        val ry=Math.toRadians(obj.transform.rotationDegrees.y.toDouble()).toFloat()
        val rz=Math.toRadians(obj.transform.rotationDegrees.z.toDouble()).toFloat()
        val cz=kotlin.math.cos(rz); val sz=kotlin.math.sin(rz)
        val zRot=Float3(scaled.x*cz-scaled.y*sz,scaled.x*sz+scaled.y*cz,scaled.z)
        val cy=kotlin.math.cos(ry); val sy=kotlin.math.sin(ry)
        val yRot=Float3(zRot.x*cy+zRot.z*sy,zRot.y,-zRot.x*sy+zRot.z*cy)
        val cx=kotlin.math.cos(rx); val sx=kotlin.math.sin(rx)
        val rotated=Float3(yRot.x,yRot.y*cx-yRot.z*sx,yRot.y*sx+yRot.z*cx)
        return Float3(rotated.x+obj.transform.position.x,rotated.y+obj.transform.position.y,rotated.z+obj.transform.position.z)
    }

    private fun sampleTriangleHeight(x: Float,z: Float,a: Float3,b: Float3,c: Float3): Float? {
        val denominator=(b.z-c.z)*(a.x-c.x)+(c.x-b.x)*(a.z-c.z)
        if (abs(denominator)<0.000001f) return null
        val u=((b.z-c.z)*(x-c.x)+(c.x-b.x)*(z-c.z))/denominator
        val v=((c.z-a.z)*(x-c.x)+(a.x-c.x)*(z-c.z))/denominator
        val w=1f-u-v
        if (u < -0.0001f || v < -0.0001f || w < -0.0001f) return null
        return u*a.y+v*b.y+w*c.y
    }

    private fun sampleGroundHeight(x: Float,z: Float,ignoreId: String,referenceY: Float = 0f): Float {
        var height = 0f
        entries.values.forEach { surface ->
            if (surface.id == ignoreId || surface.vehiclePart != null) return@forEach
            val mesh = surface.editableMesh
            if (mesh != null && (surface.type == GameObjectType.TERRAIN || surface.collider?.enabled == true)) {
                for (index in mesh.indices.indices step 3) {
                    val a=groundWorldPoint(surface,mesh.vertices[mesh.indices[index]])
                    val b=groundWorldPoint(surface,mesh.vertices[mesh.indices[index+1]])
                    val c=groundWorldPoint(surface,mesh.vertices[mesh.indices[index+2]])
                    val triangleHeight=sampleTriangleHeight(x,z,a,b,c)
                    if (triangleHeight != null && triangleHeight <= referenceY+0.35f) height=max(height,triangleHeight)
                }
            }
            val collider = surface.collider
            if (collider != null && collider.enabled && !collider.isTrigger) {
                val halfX = collider.radius*surface.transform.scale.x
                val halfZ = collider.radius*surface.transform.scale.z
                if (abs(x-surface.transform.position.x) <= halfX && abs(z-surface.transform.position.z) <= halfZ) {
                    val centerY = surface.transform.position.y
                    val top = if (surface.type == GameObjectType.PLANE || surface.type == GameObjectType.TERRAIN) centerY else centerY+collider.height*surface.transform.scale.y*0.5f
                    if (top <= referenceY+0.35f) height=max(height,top)
                }
            }
        }
        return height
    }

    private fun characterWorldPoint(obj: GameObject, point: Float3): Float3 =
        groundWorldPoint(obj, point)

    /** Inverse of the scene object's scale and Z/Y/X rotation order used by groundWorldPoint. */
    private fun characterLocalPoint(obj: GameObject, world: Float3): Float3 {
        var p = Float3(world.x-obj.transform.position.x,world.y-obj.transform.position.y,world.z-obj.transform.position.z)
        val rx=Math.toRadians(-obj.transform.rotationDegrees.x.toDouble()).toFloat()
        val ry=Math.toRadians(-obj.transform.rotationDegrees.y.toDouble()).toFloat()
        val rz=Math.toRadians(-obj.transform.rotationDegrees.z.toDouble()).toFloat()
        val cx=kotlin.math.cos(rx); val sx=kotlin.math.sin(rx)
        p=Float3(p.x,p.y*cx-p.z*sx,p.y*sx+p.z*cx)
        val cy=kotlin.math.cos(ry); val sy=kotlin.math.sin(ry)
        p=Float3(p.x*cy+p.z*sy,p.y,-p.x*sy+p.z*cy)
        val cz=kotlin.math.cos(rz); val sz=kotlin.math.sin(rz)
        p=Float3(p.x*cz-p.y*sz,p.x*sz+p.y*cz,p.z)
        return Float3(
            p.x/obj.transform.scale.x,
            p.y/obj.transform.scale.y,
            p.z/obj.transform.scale.z
        )
    }

    /** Vertical foot probe against actual scene triangles and enabled solid colliders. */
    private fun sampleGroundContact(
        x: Float,
        probeY: Float,
        z: Float,
        ignoreId: String,
        maximumDistance: Float
    ): Triple<String,Float3,Float3>? {
        var best: Triple<String,Float,Float3>? = null
        var bestY = Float.NEGATIVE_INFINITY
        entries.values.forEach { surface ->
            if (surface.id == ignoreId) return@forEach
            val mesh = surface.editableMesh
            if (mesh != null && (surface.type == GameObjectType.TERRAIN || surface.collider?.let { it.enabled && !it.isTrigger } == true)) {
                for (index in mesh.indices.indices step 3) {
                    val a=groundWorldPoint(surface,mesh.vertices[mesh.indices[index]])
                    val b=groundWorldPoint(surface,mesh.vertices[mesh.indices[index+1]])
                    val c=groundWorldPoint(surface,mesh.vertices[mesh.indices[index+2]])
                    val height=sampleTriangleHeight(x,z,a,b,c) ?: continue
                    if (height > probeY+0.001f || height < probeY-maximumDistance || height <= bestY) continue
                    val ab=Float3(b.x-a.x,b.y-a.y,b.z-a.z)
                    val ac=Float3(c.x-a.x,c.y-a.y,c.z-a.z)
                    var normal=Float3(
                        ab.y*ac.z-ab.z*ac.y,
                        ab.z*ac.x-ab.x*ac.z,
                        ab.x*ac.y-ab.y*ac.x
                    )
                    val length=sqrt(normal.x*normal.x+normal.y*normal.y+normal.z*normal.z)
                    if (length < 1e-8f) continue
                    normal=Float3(normal.x/length,normal.y/length,normal.z/length)
                    if (normal.y < 0f) normal=Float3(-normal.x,-normal.y,-normal.z)
                    bestY=height
                    best=Triple(surface.id,height,Float3(normal.x,normal.y,normal.z))
                }
            }
            val collider=surface.collider
            if (collider != null && collider.enabled && !collider.isTrigger && mesh == null) {
                val halfX=collider.radius*surface.transform.scale.x
                val halfZ=collider.radius*surface.transform.scale.z
                val centerY=surface.transform.position.y
                val top=if (surface.type==GameObjectType.PLANE || surface.type==GameObjectType.TERRAIN)
                    centerY else centerY+collider.height*surface.transform.scale.y*0.5f
                if (abs(x-surface.transform.position.x)<=halfX &&
                    abs(z-surface.transform.position.z)<=halfZ &&
                    top<=probeY+0.001f && top>=probeY-maximumDistance && top>bestY) {
                    bestY=top
                    best=Triple(surface.id,top,Float3(0f,1f,0f))
                }
            }
        }
        environmentPhysicsAssets.filter { it.kind == EnvironmentAssetKind.TERRAIN || it.kind == EnvironmentAssetKind.MOUNTAIN }
            .forEach { asset ->
                val mesh = asset.mesh
                for (index in mesh.indices.indices step 3) {
                    val a = mesh.vertices[mesh.indices[index]]
                    val b = mesh.vertices[mesh.indices[index+1]]
                    val c = mesh.vertices[mesh.indices[index+2]]
                    val height = sampleTriangleHeight(x,z,a,b,c) ?: continue
                    if (height > probeY+0.001f || height < probeY-maximumDistance || height <= bestY) continue
                    val ab = Float3(b.x-a.x,b.y-a.y,b.z-a.z)
                    val ac = Float3(c.x-a.x,c.y-a.y,c.z-a.z)
                    var normal = Float3(
                        ab.y*ac.z-ab.z*ac.y,
                        ab.z*ac.x-ab.x*ac.z,
                        ab.x*ac.y-ab.y*ac.x
                    )
                    val length = sqrt(normal.x*normal.x+normal.y*normal.y+normal.z*normal.z)
                    if (length <= 1e-8f) continue
                    normal = Float3(normal.x/length,normal.y/length,normal.z/length)
                    if (normal.y < 0f) normal = Float3(-normal.x,-normal.y,-normal.z)
                    bestY = height
                    best = Triple("environment-asset-" + asset.id,height,normal)
                }
            }
        environmentPhysicsColliders.forEachIndexed { index, collider ->
            val top = collider.center.y + collider.halfExtents.y
            if (x >= collider.center.x-collider.halfExtents.x &&
                x <= collider.center.x+collider.halfExtents.x &&
                z >= collider.center.z-collider.halfExtents.z &&
                z <= collider.center.z+collider.halfExtents.z &&
                top <= probeY+0.001f && top >= probeY-maximumDistance && top > bestY) {
                bestY = top
                best = Triple("environment-collider-$index",top,Float3(0f,1f,0f))
            }
        }
        // The editor's default world floor is y=0 even when no explicit floor object exists.
        if (bestY < 0f && probeY >= -0.001f && probeY <= maximumDistance) {
            bestY=0f
            best=Triple("world-ground",0f,Float3(0f,1f,0f))
        }
        return best?.let { (surfaceId,height,normal) ->
            Triple(surfaceId,Float3(x,height,z),normal)
        }
    }

    /** Detects each foot independently and applies IK only while that foot is physically near a walkable surface. */
    private fun applyCharacterFootIk(obj: GameObject) {
        val settings = obj.footIkSettings ?: return
        val sourceRig = obj.autoRig ?: return
        if (!settings.enabled || settings.weight <= 0f) {
            obj.footPlantState = FootPlantState()
            return
        }
        val previous = obj.footPlantState ?: FootPlantState()
        var rig = sourceRig

        fun solve(
            side: String,
            previousPlanted: Boolean,
            previousAnchor: Float3?,
            previousContact: FootGroundContact?
        ): Triple<Boolean,Float3?,FootGroundContact?> {
            val controller = obj.characterControllerState
            if (controller?.enabled == true) {
                if (!controller.grounded) return Triple(false,null,null)
                val horizontalSpeed = sqrt(
                    controller.velocity.x*controller.velocity.x+controller.velocity.z*controller.velocity.z
                )
                if (horizontalSpeed > 0.08f) {
                    val cyclePhase = if (side.equals("L",true)) controller.gaitPhase
                        else (controller.gaitPhase+0.5f)%1f
                    val stanceRatio = obj.character?.stanceRatio ?: 0.62f
                    // During swing the authored locomotion clip owns the foot trajectory.
                    // During stance, world-space IK takes over and prevents ground sliding.
                    if (cyclePhase >= stanceRatio) return Triple(false,null,null)
                }
            }
            val chainNames = listOf("Thigh_"+side,"Shin_"+side,"Foot_"+side)
            val indices = chainNames.map { name -> rig.bones.indexOfFirst { it.name.equals(name,true) } }
            if (indices.any { it < 0 }) return Triple(false,null,null)

            val headWorld = characterWorldPoint(obj,AutoRigging.posedHead(rig,indices.last()))
            val tailWorld = characterWorldPoint(obj,AutoRigging.posedTail(rig,indices.last()))
            val solePoint = if (headWorld.y < tailWorld.y) headWorld else tailWorld
            val probeY = solePoint.y + settings.probeDistance
            val probeDepth = settings.probeDistance + max(settings.releaseTolerance,settings.maximumPenetration)

            // Sample heel, center and toe along the actual foot-bone direction. The highest
            // valid support height prevents the sole from cutting through a raised ridge.
            val footAxisX = tailWorld.x-headWorld.x
            val footAxisZ = tailWorld.z-headWorld.z
            val axisLength = sqrt(footAxisX*footAxisX+footAxisZ*footAxisZ)
            val axisX = if (axisLength > 1e-5f) footAxisX/axisLength else 1f
            val axisZ = if (axisLength > 1e-5f) footAxisZ/axisLength else 0f
            val offsets = if (settings.terrainProbeRadius <= 1e-6f) listOf(0f)
                else listOf(-settings.terrainProbeRadius,0f,settings.terrainProbeRadius)
            val supportHits = offsets.mapNotNull { offset ->
                sampleGroundContact(
                    solePoint.x+axisX*offset,probeY,solePoint.z+axisZ*offset,obj.id,probeDepth
                )
            }
            val hit = supportHits.maxByOrNull { it.second.y } ?: return Triple(false,null,null)

            val surfaceId = hit.first
            val groundY = hit.second.y
            val gap = solePoint.y-groundY
            val allowedGap = if (previousPlanted) settings.releaseTolerance else settings.contactTolerance
            val normal = hit.third
            val minimumNormalY = kotlin.math.cos(Math.toRadians(settings.maximumSlopeDegrees.toDouble())).toFloat()
            if (gap > allowedGap || gap < -settings.maximumPenetration || normal.y < minimumNormalY) {
                return Triple(false,null,null)
            }

            val contact = FootGroundContact(
                surfaceId = surfaceId,
                pointWorld = hit.second,
                normalWorld = normal,
                distance = gap.coerceAtLeast(0f),
                penetration = (-gap).coerceAtLeast(0f)
            )
            val keepAnchor = previousPlanted && previousAnchor != null && previousContact?.surfaceId == surfaceId
            val terrainAdjustedTarget = Float3(
                solePoint.x + normal.x*settings.soleOffset,
                groundY + normal.y*settings.soleOffset,
                solePoint.z + normal.z*settings.soleOffset
            )
            val anchor = if (keepAnchor) previousAnchor!! else terrainAdjustedTarget
            val currentWorld = characterWorldPoint(obj,AutoRigging.posedTail(rig,indices.last()))
            val dx=anchor.x-currentWorld.x
            val dy=anchor.y-currentWorld.y
            val dz=anchor.z-currentWorld.z
            // A planted foot must be reachable by the leg chain. If not, this is swing/release, not a valid lock.
            if (sqrt(dx*dx+dy*dy+dz*dz) > settings.maxCorrection) return Triple(false,null,null)

            val targetLocal = characterLocalPoint(obj,anchor)
            val knee = AutoRigging.posedTail(rig,indices[1])
            val solved = AutoRigging.solveChainIk(rig,indices,targetLocal,settings.iterations,knee)
            indices.forEach { boneIndex ->
                val before=rig.bones[boneIndex].rotationDegrees
                val after=solved.bones[boneIndex].rotationDegrees
                rig=AutoRigging.setBoneRotation(rig,boneIndex,Float3(
                    before.x+(after.x-before.x)*settings.weight,
                    before.y+(after.y-before.y)*settings.weight,
                    before.z+(after.z-before.z)*settings.weight
                ))
            }
            return Triple(true,anchor,contact)
        }

        val left=solve("L",previous.leftPlanted,previous.leftAnchorWorld,previous.leftContact)
        val right=solve("R",previous.rightPlanted,previous.rightAnchorWorld,previous.rightContact)
        obj.autoRig=rig
        obj.footPlantState=FootPlantState(
            leftAnchorWorld=left.second,
            rightAnchorWorld=right.second,
            leftPlanted=left.first,
            rightPlanted=right.first,
            leftContact=left.third,
            rightContact=right.third
        )
        obj.animationStateMachine?.let { machine ->
            obj.animationStateMachine = machine.copy(parameters = machine.parameters +
                ("leftFootContact" to if (left.third != null) 1f else 0f) +
                ("rightFootContact" to if (right.third != null) 1f else 0f))
        }
    }

    /** Estimates the rig mass center and applies acceleration/support-aware counter-lean. */
    private fun applyCharacterBalance(obj: GameObject, deltaSeconds: Float) {
        val tuning = obj.characterBalanceSettings ?: CharacterBalanceSettings()
        if (!tuning.enabled || deltaSeconds <= 0f) {
            if (!tuning.enabled) obj.characterBalanceState = CharacterBalanceState()
            return
        }
        val rig = obj.autoRig ?: return
        val previous = obj.characterBalanceState ?: CharacterBalanceState()
        val dt = deltaSeconds.coerceAtMost(0.05f)
        val weights = listOf(
            "pelvis" to 0.22f, "spine" to 0.18f, "chest" to 0.16f, "neck" to 0.035f,
            "head" to 0.075f, "thigh" to 0.105f, "shin" to 0.065f, "foot" to 0.025f,
            "upperarm" to 0.045f, "forearm" to 0.025f, "hand" to 0.01f
        )
        var sumX=0f; var sumY=0f; var sumZ=0f; var total=0f
        rig.bones.forEachIndexed { index,bone ->
            val key=bone.name.lowercase().substringBeforeLast('_')
            val mass=weights.firstOrNull { key == it.first || key.startsWith(it.first) }?.second ?: 0.015f
            val head=AutoRigging.posedHead(rig,index)
            val tail=AutoRigging.posedTail(rig,index)
            val point=characterWorldPoint(obj,Float3((head.x+tail.x)*0.5f,(head.y+tail.y)*0.5f,(head.z+tail.z)*0.5f))
            sumX+=point.x*mass; sumY+=point.y*mass; sumZ+=point.z*mass; total+=mass
        }
        val center=if(total>1e-6f) Float3(sumX/total,sumY/total,sumZ/total) else
            Float3(obj.transform.position.x,obj.transform.position.y+(obj.character?.height ?: 1f)*0.55f,obj.transform.position.z)
        val plants=obj.footPlantState
        val anchors=listOfNotNull(plants?.leftAnchorWorld,plants?.rightAnchorWorld)
        val feet=if(anchors.isEmpty()) listOf("Foot_L","Foot_R").mapNotNull { name ->
            val index=rig.bones.indexOfFirst { it.name.equals(name,true) }
            if(index<0) null else characterWorldPoint(obj,AutoRigging.posedTail(rig,index))
        } else emptyList()
        val support=if(anchors.isNotEmpty()) anchors else feet
        val supportCenter=if(support.isNotEmpty()) Float3(
            support.map { it.x }.average().toFloat(),support.map { it.y }.average().toFloat(),
            support.map { it.z }.average().toFloat()
        ) else Float3(obj.transform.position.x,obj.transform.position.y,obj.transform.position.z)
        val halfSpan=if(support.size>=2) {
            val a=support.first(); val b=support.last()
            sqrt((a.x-b.x)*(a.x-b.x)+(a.z-b.z)*(a.z-b.z))*0.5f
        } else 0f
        val offsetX=center.x-supportCenter.x
        val offsetZ=center.z-supportCenter.z
        val margin=tuning.supportRadius+halfSpan-sqrt(offsetX*offsetX+offsetZ*offsetZ)
        val velocity=obj.characterControllerState?.velocity ?: Float3()
        val ax=if(previous.initialized) (velocity.x-previous.previousVelocity.x)/dt else 0f
        val az=if(previous.initialized) (velocity.z-previous.previousVelocity.z)/dt else 0f
        val gravity=(obj.character?.gravity ?: 9.81f).coerceAtLeast(0.1f)
        val degrees=180f/Math.PI.toFloat()
        val pitchTarget=(kotlin.math.atan2(-az,gravity)*degrees+
            kotlin.math.atan2(-offsetZ,gravity)*degrees*0.65f).coerceIn(-tuning.maximumLeanDegrees,tuning.maximumLeanDegrees)
        val rollTarget=(kotlin.math.atan2(ax,gravity)*degrees+
            kotlin.math.atan2(offsetX,gravity)*degrees*0.65f).coerceIn(-tuning.maximumLeanDegrees,tuning.maximumLeanDegrees)
        val blend=1f-kotlin.math.exp(-tuning.response*dt)
        val pitch=previous.leanPitchDegrees+(pitchTarget-previous.leanPitchDegrees)*blend
        val roll=previous.leanRollDegrees+(rollTarget-previous.leanRollDegrees)*blend
        var adjusted=rig
        val pelvis=adjusted.bones.indexOfFirst { it.name.equals("Pelvis",true) || it.name.equals("Hips",true) }
        val spine=adjusted.bones.indexOfFirst { it.name.equals("Spine",true) || it.name.equals("Spine_01",true) }
        fun addLean(index:Int,fraction:Float) {
            if(index<0 || fraction<=0f) return
            val before=adjusted.bones[index].rotationDegrees
            adjusted=AutoRigging.setBoneRotation(adjusted,index,Float3(
                before.x+pitch*fraction,before.y,before.z+roll*fraction
            ))
        }
        addLean(pelvis,tuning.pelvisContribution)
        addLean(spine,1f-tuning.pelvisContribution)
        obj.autoRig=adjusted
        obj.characterBalanceState=CharacterBalanceState(center,supportCenter,margin,pitch,roll,velocity,true)
        obj.animationStateMachine?.let { machine ->
            obj.animationStateMachine=machine.copy(parameters=machine.parameters+
                ("centerOfMassX" to center.x)+("centerOfMassY" to center.y)+("centerOfMassZ" to center.z)+
                ("stabilityMargin" to margin)+("balancePitch" to pitch)+("balanceRoll" to roll))
        }
    }

    /** Evaluates state transitions, clip blending and animated IK in one deterministic frame step. */
    fun advanceRigAnimations(deltaSeconds: Float) {
        require(deltaSeconds.isFinite() && deltaSeconds >= 0f)
        entries.values.forEach { obj ->
            var machine = obj.animationStateMachine
            if (machine != null && machine.enabled) {
                val landingComplete = machine.currentState.equals("Landing",true) &&
                    machine.stateTimeSeconds >= (machine.parameters["landingDuration"] ?: 0.2f) &&
                    (machine.parameters["grounded"] ?: 0f) >= 1f
                machine = machine.copy(parameters = machine.parameters +
                    ("landingComplete" to if (landingComplete) 1f else 0f))
                obj.animationStateMachine = machine
                val transition = machine.transitions.filter { it.fromState.equals(machine.currentState,true) }
                    .sortedByDescending { it.priority }
                    .firstOrNull { edge -> edge.conditions.all { condition ->
                        condition.matches(machine.parameters[condition.parameter] ?: 0f)
                    } }
                if (transition != null) {
                    val destination = machine.states.first { it.name.equals(transition.toState,true) }
                    playRigAnimation(obj.id,destination.clipName,transition.blendSeconds,destination.loop,destination.speed)
                    machine = machine.copy(currentState = destination.name,stateTimeSeconds = 0f,
                        parameters = machine.parameters + ("jump" to 0f))
                    obj.animationStateMachine = machine
                } else {
                    machine = machine.copy(stateTimeSeconds = machine.stateTimeSeconds + deltaSeconds)
                    obj.animationStateMachine = machine
                }
            }
            var animation = obj.rigAnimation
            if (animation?.playing == true) {
                val clip = animation.activeClip?.let { name -> animation.clips.firstOrNull { it.name == name } }
                val rig = obj.autoRig
                if (clip != null && rig != null) {
                    val rawTime = animation.playbackTimeSeconds + deltaSeconds * animation.speed
                    val time = if (animation.loop) rawTime % clip.durationSeconds else rawTime.coerceAtMost(clip.durationSeconds)
                    val transitionElapsed = (animation.transitionElapsedSeconds + deltaSeconds).coerceAtMost(animation.transitionDurationSeconds)
                    val blend = if (animation.transitionDurationSeconds <= 0f) 1f else (transitionElapsed / animation.transitionDurationSeconds).coerceIn(0f,1f)
                    obj.autoRig = RigAnimation.evaluate(rig,clip,time,animation.transitionSourcePose,blend)
                    val finished = !animation.loop && rawTime >= clip.durationSeconds
                    animation = animation.copy(playbackTimeSeconds = time,playing = !finished,
                        transitionSourcePose = if (blend >= 1f) null else animation.transitionSourcePose,
                        transitionElapsedSeconds = transitionElapsed)
                    obj.rigAnimation = animation
                }
            }
            machine = obj.animationStateMachine
            animation = obj.rigAnimation
            var rig = obj.autoRig
            if (machine != null && machine.enabled && obj.autoRig != null && machine.layers.isNotEmpty()) {
                var layeredRig = obj.autoRig!!
                val updatedLayers = machine.layers.map { layer ->
                    if (!layer.enabled || layer.weight <= 0f) layer else {
                        val sourceClip = animation?.clips?.firstOrNull { it.name.equals(layer.clipName,true) }
                            ?: error("Animation blend layer clip is missing: ${layer.clipName}")
                        val maskedTracks = sourceClip.tracks.filter { track -> layer.boneNames.any { it.equals(track.boneName,true) } }
                        require(maskedTracks.isNotEmpty()) { "Animation blend layer has no tracks for its bone mask." }
                        val layerClip = sourceClip.copy(tracks = maskedTracks)
                        val rawLayerTime = layer.timeSeconds + deltaSeconds * layer.speed
                        val layerTime = if (layer.loop) rawLayerTime % sourceClip.durationSeconds else rawLayerTime.coerceAtMost(sourceClip.durationSeconds)
                        layeredRig = RigAnimation.evaluate(layeredRig,layerClip,layerTime,
                            layeredRig.bones.map { it.rotationDegrees },layer.weight)
                        layer.copy(timeSeconds = layerTime)
                    }
                }
                obj.autoRig = layeredRig
                obj.animationStateMachine = machine.copy(layers = updatedLayers)
            }
            machine = obj.animationStateMachine
            rig = obj.autoRig
            if (machine != null && machine.enabled && rig != null && machine.ikBindings.isNotEmpty()) {
                val clipTime = animation?.playbackTimeSeconds ?: 0f
                var solved = rig
                machine.ikBindings.filter { it.enabled }.forEach { binding ->
                    val indices = binding.boneNames.map { name -> solved.bones.indexOfFirst { it.name.equals(name,true) } }
                    require(indices.all { it >= 0 }) { "Animated IK binding references a removed bone." }
                    require(indices.zipWithNext().all { (a,b) -> solved.bones[b].parentIndex == a }) {
                        "Animated IK chain is no longer connected."
                    }
                    val sample = AnimationStateMachine.sampleTarget(binding,clipTime)
                    solved = AutoRigging.solveChainIk(solved,indices,sample.target,binding.iterations,sample.poleTarget)
                }
                obj.autoRig = solved
            }
            applyCharacterBalance(obj,deltaSeconds)
            applyCharacterFootIk(obj)
            applyBodyPartCollisions(obj)
            applyBodyPhysicsConstraints(obj,deltaSeconds)
        }
        // Bone-attached secondary objects consume the final animated, balanced and collision-corrected pose.
        advanceSecondaryMotion(deltaSeconds)
        // Cloth consumes the final blended/IK-adjusted skeleton pose for this frame.
        advanceClothSimulations(deltaSeconds)
    }

    /** Creates the standard Idle/Walk/Run/Jump graph, mapped to existing rig clips. */
    fun createAnimationStateMachine(id: String, clipByState: Map<String, String>): AnimationStateMachineComponent {
        val obj = entries[id] ?: error("GameObject does not exist.")
        require(obj.autoRig != null) { "Generate an automatic skeleton first." }
        val animation = obj.rigAnimation ?: error("Create rig animation clips first.")
        val required = listOf("Idle", "Walk", "Run", "Jump")
        val suppliedStates = clipByState.keys.map { it.lowercase() }.toSet()
        require(suppliedStates == required.map { it.lowercase() }.toSet() ||
            suppliedStates == (required + "Landing").map { it.lowercase() }.toSet()) {
            "Map Idle, Walk, Run and Jump clips; an optional Landing clip can provide a dedicated touchdown pose."
        }
        val normalizedClips = clipByState.entries.associate { it.key.lowercase() to it.value }
        required.forEach { state ->
            require(animation.clips.any { it.name.equals(normalizedClips.getValue(state.lowercase()), true) }) {
                "Missing animation clip for $state."
            }
        }
        val dedicatedLandingClip = normalizedClips["landing"]?.also { clipName ->
            require(animation.clips.any { it.name.equals(clipName,true) }) { "Landing animation clip does not exist." }
        } ?: animation.clips.firstOrNull { it.name.equals("Landing",true) }?.name
        val landingClip = dedicatedLandingClip ?: normalizedClips.getValue("idle")
        val landingDuration = dedicatedLandingClip?.let { name ->
            animation.clips.first { it.name.equals(name,true) }.durationSeconds
        } ?: 0.2f
        val moveSpeed = (obj.character?.moveSpeed ?: 5f).coerceAtLeast(0.5f)
        val runEnter = (moveSpeed*0.82f).coerceAtLeast(0.5f)
        val runExit = (moveSpeed*0.68f).coerceAtLeast(0.35f)
        val transitions = listOf(
            AnimationStateTransition("Idle","Walk",listOf(AnimationTransitionCondition("speed","GTE",0.14f)),0.2f,10),
            AnimationStateTransition("Walk","Idle",listOf(AnimationTransitionCondition("speed","LT",0.09f)),0.22f,10),
            AnimationStateTransition("Walk","Run",listOf(AnimationTransitionCondition("speed","GTE",runEnter)),0.22f,20),
            AnimationStateTransition("Run","Walk",listOf(AnimationTransitionCondition("speed","LT",runExit)),0.24f,20),
            AnimationStateTransition("Idle","Jump",listOf(AnimationTransitionCondition("jump","GTE",1f)),0.08f,100),
            AnimationStateTransition("Walk","Jump",listOf(AnimationTransitionCondition("jump","GTE",1f)),0.08f,100),
            AnimationStateTransition("Run","Jump",listOf(AnimationTransitionCondition("jump","GTE",1f)),0.08f,100),
            AnimationStateTransition("Landing","Jump",listOf(AnimationTransitionCondition("jump","GTE",1f)),0.08f,110),
            AnimationStateTransition("Jump","Landing",listOf(AnimationTransitionCondition("grounded","GTE",1f)),0.14f,100),
            AnimationStateTransition("Landing","Run",listOf(AnimationTransitionCondition("landingComplete","GTE",1f),AnimationTransitionCondition("speed","GTE",runEnter)),0.2f,30),
            AnimationStateTransition("Landing","Walk",listOf(AnimationTransitionCondition("landingComplete","GTE",1f),AnimationTransitionCondition("speed","GTE",0.14f)),0.2f,20),
            AnimationStateTransition("Landing","Idle",listOf(AnimationTransitionCondition("landingComplete","GTE",1f),AnimationTransitionCondition("speed","LT",0.14f)),0.24f,10)
        )
        val states = required.map { AnimationStateDefinition(it, normalizedClips.getValue(it.lowercase()), loop = it != "Jump") } +
            AnimationStateDefinition("Landing",landingClip,loop=false)
        val machine = AnimationStateMachineComponent(
            states = states,
            transitions = transitions,
            parameters = mapOf("speed" to 0f, "jump" to 0f, "grounded" to 1f,"landingComplete" to 0f,"landingDuration" to landingDuration)
        )
        obj.animationStateMachine = machine
        playRigAnimation(id, normalizedClips.getValue("idle"), 0f, true, 1f)
        return machine
    }

    fun setAnimationParameter(id: String, name: String, value: Float) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val machine = obj.animationStateMachine ?: error("Create an Animation State Machine first.")
        require(name.isNotBlank() && name.length <= 40 && value.isFinite())
        if (name.equals("speed",true)) require(value >= 0f) { "Speed cannot be negative." }
        if (name.equals("jump",true) || name.equals("grounded",true)) require(value in 0f..1f) { "$name must be 0 or 1." }
        obj.animationStateMachine = machine.copy(parameters = machine.parameters + (name to value))
    }

    fun setAnimationStateMachineEnabled(id: String, enabled: Boolean) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val machine = obj.animationStateMachine ?: error("Create an Animation State Machine first.")
        obj.animationStateMachine = machine.copy(enabled = enabled)
    }

    /** Adds a time-varying end-effector target; the IK solver runs after clip pose evaluation each frame. */
    fun addAnimatedIkBinding(id: String, boneNames: List<String>, keyframes: List<IkTargetKeyframe>, iterations: Int = 32) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val rig = obj.autoRig ?: error("Generate an automatic skeleton first.")
        require(boneNames.all { name -> rig.bones.any { it.name.equals(name,true) } }) { "IK binding references an unknown bone." }
        val machine = obj.animationStateMachine ?: error("Create an Animation State Machine first.")
        val binding = AnimatedIkBinding(boneNames,keyframes,iterations)
        obj.animationStateMachine = machine.copy(ikBindings = machine.ikBindings + binding)
    }

    fun addAnimationBlendLayer(id: String, layer: AnimationBlendLayer) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val rig = obj.autoRig ?: error("Generate an automatic skeleton first.")
        val animation = obj.rigAnimation ?: error("Create rig animation clips first.")
        val machine = obj.animationStateMachine ?: error("Create an Animation State Machine first.")
        require(animation.clips.any { it.name.equals(layer.clipName,true) }) { "Blend layer clip does not exist." }
        require(layer.boneNames.all { name -> rig.bones.any { it.name.equals(name,true) } }) { "Blend layer references an unknown bone." }
        require(machine.layers.none { it.name.equals(layer.name,true) }) { "A blend layer with this name already exists." }
        obj.animationStateMachine = machine.copy(layers = machine.layers + layer)
    }

    fun setAnimationBlendLayerWeight(id: String, name: String, weight: Float) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val machine = obj.animationStateMachine ?: error("Create an Animation State Machine first.")
        require(weight.isFinite() && weight in 0f..1f)
        require(machine.layers.any { it.name.equals(name,true) }) { "Animation blend layer does not exist." }
        obj.animationStateMachine = machine.copy(layers = machine.layers.map {
            if (it.name.equals(name,true)) it.copy(weight = weight) else it
        })
    }

    fun setAnimatedIkBindingEnabled(id: String, index: Int, enabled: Boolean) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val machine = obj.animationStateMachine ?: error("Create an Animation State Machine first.")
        require(index in machine.ikBindings.indices)
        obj.animationStateMachine = machine.copy(ikBindings = machine.ikBindings.toMutableList().also {
            it[index] = it[index].copy(enabled = enabled)
        })
    }

    fun recordAnimatedIkTargetKeyframe(id: String, bindingIndex: Int, keyframe: IkTargetKeyframe) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        val machine = obj.animationStateMachine ?: error("Create an Animation State Machine first.")
        require(bindingIndex in machine.ikBindings.indices)
        val binding = machine.ikBindings[bindingIndex]
        val frames = (binding.keyframes.filterNot { kotlin.math.abs(it.timeSeconds-keyframe.timeSeconds) < 0.0001f } +
            keyframe).sortedBy { it.timeSeconds }
        require(frames.size <= 2048)
        obj.animationStateMachine = machine.copy(ikBindings = machine.ikBindings.toMutableList().also {
            it[bindingIndex] = binding.copy(keyframes = frames)
        })
    }

    /** Enables or disables actual mesh drawing for an object in the 3D viewport. */
    fun setMeshRendererEnabled(id: String, enabled: Boolean) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        require(obj.mesh != null) { "Mesh Renderer requires a mesh." }
        val renderer = obj.meshRenderer ?: error("Add a Mesh Renderer component first.")
        obj.meshRenderer = renderer.copy(enabled = enabled)
    }

    /** Changes the mesh source selected by Mesh Filter; the viewport consumes this value when drawing. */
    fun setMeshFilterPrimitive(id: String, primitive: GameObjectType) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        require(obj.mesh != null) { "Mesh Filter requires a mesh." }
        val filter = obj.meshFilter ?: error("Add a Mesh Filter component first.")
        require(primitive in setOf(GameObjectType.CUBE, GameObjectType.SPHERE, GameObjectType.PLANE, GameObjectType.CYLINDER, GameObjectType.CAPSULE)) {
            "Mesh Filter supports Cube, Sphere, Plane, Cylinder and Capsule geometry."
        }
        obj.meshFilter = filter.copy(primitive = primitive)
    }

    /** Controls whether Mesh Filter supplies geometry to the renderer. */
    fun setMeshFilterVisible(id: String, visible: Boolean) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        require(obj.mesh != null) { "Mesh Filter requires a mesh." }
        val filter = obj.meshFilter ?: error("Add a Mesh Filter component first.")
        obj.meshFilter = filter.copy(visible = visible)
    }

    /** Applies validated material properties to the selected mesh; the viewport reads them on its next frame. */
    fun setMaterial(id: String, material: MaterialComponent) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        require(obj.mesh != null) { "Material requires a mesh." }
        require(obj.material != null) { "Add a Material component first." }
        // Constructing MaterialComponent validates all color and surface values.
        obj.material = material.copy()
    }

    /** Restores the material to the object's source mesh color and neutral surface settings. */
    fun resetMaterial(id: String) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        require(obj.mesh != null) { "Material requires a mesh." }
        require(obj.material != null) { "Add a Material component first." }
        obj.material = MaterialComponent(color = obj.mesh!!.color)
    }

    fun setParent(id: String, parentId: String?) {
        val obj = entries[id] ?: error("GameObject does not exist.")
        require(parentId == null || entries.containsKey(parentId)) { "Parent GameObject does not exist." }
        require(parentId != id) { "A GameObject cannot parent itself." }
        var cursor = parentId
        while (cursor != null) {
            require(cursor != id) { "Parenting would create a hierarchy cycle." }
            cursor = entries[cursor]?.parentId
        }
        obj.parentId = parentId
    }

    fun remove(id: String): Boolean {
        if (!entries.containsKey(id)) return false
        val descendants = mutableSetOf<String>()
        fun collect(parent: String) {
            entries.values.filter { it.parentId == parent }.forEach { child ->
                descendants += child.id
                collect(child.id)
            }
        }
        collect(id)
        val removedIds = descendants + id
        removedIds.forEach { entries.remove(it) }
        clothRuntimes.keys.removeAll(removedIds)
        entries.values.filter { obj -> obj.garmentSkinning?.characterId?.let { it in removedIds } == true }.forEach { it.garmentSkinning = null }
        return true
    }

    fun subtree(id: String): List<GameObject> {
        require(entries.containsKey(id)) { "GameObject does not exist." }
        val result = mutableListOf<GameObject>()
        fun collect(currentId: String) {
            val current = entries[currentId] ?: return
            result += current.copy()
            entries.values.filter { it.parentId == currentId }.forEach { collect(it.id) }
        }
        collect(id)
        return result
    }

    fun duplicate(id: String): GameObject {
        val originals = subtree(id)
        val newIds = originals.associate { it.id to UUID.randomUUID().toString() }
        val rootId = originals.first().id
        val copies = originals.map { source ->
            source.copy(
                id = newIds.getValue(source.id),
                name = if (source.id == rootId) source.name + " Copy" else source.name,
                parentId = if (source.id == rootId) source.parentId else source.parentId?.let { newIds[it] }
            )
        }
        copies.forEach { entries[it.id] = it }
        return entries.getValue(newIds.getValue(rootId))
    }

    /** Replaces an object in-place while retaining its identity, hierarchy and compatible components. */
    fun replace(id: String, newType: GameObjectType): GameObject {
        val old = entries[id] ?: error("GameObject does not exist.")
        val supportsMesh = newType in setOf(
            GameObjectType.CUBE, GameObjectType.SPHERE, GameObjectType.PLANE,
            GameObjectType.CYLINDER, GameObjectType.CAPSULE, GameObjectType.CHARACTER,
            GameObjectType.TERRAIN
        )
        val mesh = if (supportsMesh) old.mesh?.copy(primitive = if (newType == GameObjectType.CHARACTER) GameObjectType.CAPSULE else newType)
            ?: MeshComponent(if (newType == GameObjectType.CHARACTER) GameObjectType.CAPSULE else newType) else null
        val collider = old.collider
        val replacement = GameObject(
            id = old.id, name = old.name, type = newType, parentId = old.parentId,
            transform = old.transform, active = old.active, mesh = mesh,
            camera = if (newType == GameObjectType.CAMERA) old.camera ?: CameraComponent() else null,
            light = if (newType == GameObjectType.LIGHT) old.light ?: LightComponent() else null,
            terrain = if (newType == GameObjectType.TERRAIN) old.terrain ?: TerrainComponent() else null,
            surfacePhysics = if (newType == GameObjectType.TERRAIN) old.surfacePhysics ?: SurfacePhysicsComponent() else old.surfacePhysics?.takeIf { collider != null },
            character = if (newType == GameObjectType.CHARACTER) old.character ?: CharacterComponent() else null,
            particleSystem = if (newType == GameObjectType.PARTICLE_SYSTEM) old.particleSystem ?: ParticleSystemComponent() else null,
            meshRenderer = if (supportsMesh) old.meshRenderer ?: MeshRendererComponent() else null,
            meshFilter = if (supportsMesh) {
                val filterPrimitive = if (newType == GameObjectType.TERRAIN) GameObjectType.CUBE else mesh!!.primitive
                old.meshFilter?.copy(primitive = filterPrimitive) ?: MeshFilterComponent(filterPrimitive)
            } else null,
            material = if (supportsMesh) old.material ?: MaterialComponent(mesh!!.color) else null,
            collider = collider, rigidBody = if (collider != null) old.rigidBody else null,
            audioSource = old.audioSource, animator = old.animator, script = old.script
        )
        entries[id] = replacement
        return replacement
    }

    fun document() = GameObjectSceneDocument(
        objects = all().map { obj ->
            // Persist the original bind geometry, not transient deformed cloth vertices.
            obj.copy(editableMesh = clothRuntimes[obj.id]?.bindMesh ?: obj.editableMesh)
        },
        resourceGathering = resourceGatheringSnapshot,
        farming = farmingSimulationRuntime?.snapshot() ?: farmingSnapshot,
        fieldOperations = fieldOperationsSnapshot,
        hunting = huntingSimulationRuntime?.snapshot() ?: huntingSnapshot,
        foodService = foodServiceRuntime.snapshot(),
        miningIndustry = miningIndustryRuntime.snapshot(),
        financeProperty = financePropertyRuntime.snapshot(),
        businessOperations = businessOperationsRuntime.snapshot()
    )

    private fun validateGraph() {
        entries.values.forEach { obj ->
            require(obj.parentId == null || entries.containsKey(obj.parentId)) {
                "GameObject '${obj.name}' references a missing parent."
            }
            val visited = mutableSetOf<String>()
            var cursor: String? = obj.id
            while (cursor != null) {
                require(visited.add(cursor)) { "Scene hierarchy contains a parenting cycle." }
                cursor = entries[cursor]?.parentId
            }
        }
    }

    companion object {
        fun defaultName(type: GameObjectType): String = when (type) {
            GameObjectType.EMPTY -> "Empty"
            GameObjectType.EMPTY_PARENT -> "Empty Parent"
            GameObjectType.CUBE -> "Cube"
            GameObjectType.SPHERE -> "Sphere"
            GameObjectType.PLANE -> "Plane"
            GameObjectType.CYLINDER -> "Cylinder"
            GameObjectType.CAPSULE -> "Capsule"
            GameObjectType.CAMERA -> "Camera"
            GameObjectType.LIGHT -> "Directional Light"
            GameObjectType.TERRAIN -> "Terrain"
            GameObjectType.CHARACTER -> "Character"
            GameObjectType.PARTICLE_SYSTEM -> "Particle System"
        }
    }
}


/** Project-level physics parameters consumed by the deterministic scene runtime. */
data class PhysicsSettings(
    val gravityX: Float = 0f,
    val gravityY: Float = -9.81f,
    val gravityZ: Float = 0f,
    val fixedDelta: Float = 0.02f,
    val solverIterations: Int = 8
) {
    init {
        require(listOf(gravityX, gravityY, gravityZ).all { it.isFinite() && it in -1000f..1000f })
        require(fixedDelta.isFinite() && fixedDelta in 0.001f..0.1f)
        require(solverIterations in 1..128)
    }
}

/** Active project physics configuration shared by editor preview runtime instances. */
object PhysicsSettingsRuntime {
    @Volatile
    var current: PhysicsSettings = PhysicsSettings()
        private set

    fun apply(settings: PhysicsSettings) {
        current = settings
    }
}

/** Deterministic scene component runtime used by the desktop preview and JVM tests. */
class GameObjectRuntime3D {
    private val velocities = mutableMapOf<String, Float3>()
    private val clocks = mutableMapOf<String, Float>()
    private val runtimeTransforms = mutableMapOf<String, ObjectTransform>()
    private val inputTransforms = mutableMapOf<String, ObjectTransform>()
    private val runtimeActive = mutableMapOf<String, Boolean>()
    private val inputActive = mutableMapOf<String, Boolean>()
    private val inputRigidBodies = mutableMapOf<String, RigidBodyComponent?>()

    /**
     * Advances the complete elapsed time in stable substeps. The public frame delta may
     * exceed one simulation step (for example, a paused debugger or test frame), but
     * physics integration remains bounded to the configured fixed timestep. A one-second catch-up
     * ceiling prevents a stalled editor from causing an unbounded simulation loop.
     */
    fun update(document: GameObjectSceneDocument, deltaSeconds: Float): GameObjectSceneDocument {
        val physics = PhysicsSettingsRuntime.current
        val totalDelta = if (deltaSeconds.isFinite() && deltaSeconds > 0f) deltaSeconds.coerceAtMost(1f) else 0f
        val stepCount = ceil(totalDelta / physics.fixedDelta).toInt().coerceAtLeast(1)
        val stepDelta = if (totalDelta == 0f) 0f else totalDelta / stepCount
        var frame = document
        repeat(stepCount) { frame = updateStep(frame, stepDelta, physics) }
        return frame
    }

    private fun updateStep(
        document: GameObjectSceneDocument,
        deltaSeconds: Float,
        physics: PhysicsSettings
    ): GameObjectSceneDocument {
        val dt = if (deltaSeconds.isFinite()) deltaSeconds.coerceIn(0f, physics.fixedDelta) else 0f
        val objects = document.objects.map { it.copy() }.toMutableList()
        val liveIds = objects.map { it.id }.toSet()
        runtimeTransforms.keys.retainAll(liveIds); inputTransforms.keys.retainAll(liveIds)
        runtimeActive.keys.retainAll(liveIds); inputActive.keys.retainAll(liveIds)
        inputRigidBodies.keys.retainAll(liveIds)
        velocities.keys.retainAll(liveIds); clocks.keys.retainAll(liveIds)
        objects.indices.forEach { index ->
            val obj = objects[index]
            val previousInput = inputTransforms.put(obj.id, obj.transform)
            if (previousInput != obj.transform) runtimeTransforms[obj.id] = obj.transform
            val previousActiveInput = inputActive.put(obj.id, obj.active)
            if (previousActiveInput != obj.active) runtimeActive[obj.id] = obj.active
            obj.active = runtimeActive[obj.id] ?: obj.active
            if (!obj.active) return@forEach
            var transform = runtimeTransforms[obj.id] ?: obj.transform
            val currentBody = obj.rigidBody
            val previousBodyInput = inputRigidBodies.put(obj.id, currentBody)
            if (currentBody == null) velocities.remove(obj.id)
            else if (previousBodyInput != currentBody) velocities[obj.id] = currentBody.linearVelocity
            currentBody?.takeUnless { it.isKinematic }?.let { body ->
                var velocity = velocities[obj.id] ?: body.linearVelocity
                if (body.useGravity) velocity = Float3(velocity.x + physics.gravityX * dt, velocity.y + physics.gravityY * dt, velocity.z + physics.gravityZ * dt)
                val damping = (1f - body.linearDamping * dt).coerceAtLeast(0f)
                velocity = Float3(velocity.x*damping, velocity.y*damping, velocity.z*damping)
                var position = Float3(transform.position.x + velocity.x*dt, transform.position.y + velocity.y*dt, transform.position.z + velocity.z*dt)
                val floor = obj.collider?.takeIf { it.enabled }?.let { collider -> when (collider.shape) { ColliderShape.SPHERE -> collider.radius * transform.scale.y; ColliderShape.CAPSULE, ColliderShape.BOX -> collider.height * 0.5f * transform.scale.y } } ?: 0f
                if (body.useGravity && position.y < floor) {
                    position = position.copy(y = floor)
                    velocity = velocity.copy(y = if (velocity.y < -0.5f) -velocity.y * body.restitution else 0f)
                }
                transform = transform.copy(position = position)
                velocities[obj.id] = velocity
            }
            obj.animator?.takeIf { it.enabled && it.playing && it.keyframes.isNotEmpty() }?.let { animator ->
                val duration = animator.keyframes.last().timeSeconds
                val clock = (clocks[obj.id] ?: 0f) + dt * animator.speed
                val time = if (animator.loop && duration > 0f) clock % duration else clock.coerceAtMost(duration)
                clocks[obj.id] = if (animator.loop) time else clock
                val next = animator.keyframes.firstOrNull { it.timeSeconds >= time } ?: animator.keyframes.last()
                val previous = animator.keyframes.lastOrNull { it.timeSeconds <= time } ?: animator.keyframes.first()
                val span = (next.timeSeconds - previous.timeSeconds).coerceAtLeast(0.0001f)
                val alpha = ((time - previous.timeSeconds) / span).coerceIn(0f,1f)
                fun mix(a: Float, b: Float) = a + (b-a)*alpha
                fun mix3(a: Float3,b: Float3) = Float3(mix(a.x,b.x),mix(a.y,b.y),mix(a.z,b.z))
                transform = ObjectTransform(mix3(previous.position,next.position),mix3(previous.rotationDegrees,next.rotationDegrees),mix3(previous.scale,next.scale))
            }
            if (dt > 0f) obj.script?.takeIf { it.enabled }?.let { script ->
                // Scripts run only during active simulation steps, never while the preview is paused.
                // Invalid legacy or externally edited scripts are safely skipped; the Inspector reports validation errors.
                runCatching { compileSceneScript(script.source) }.getOrDefault(emptyList()).forEach { instruction ->
                    val v = instruction.values
                    when (instruction.command) {
                        "move" -> transform = transform.copy(position = Float3(
                            transform.position.x + v[0] * dt,
                            transform.position.y + v[1] * dt,
                            transform.position.z + v[2] * dt
                        ))
                        "rotate" -> transform = transform.copy(rotationDegrees = Float3(
                            transform.rotationDegrees.x + v[0] * dt,
                            transform.rotationDegrees.y + v[1] * dt,
                            transform.rotationDegrees.z + v[2] * dt
                        ))
                        "set-position" -> transform = transform.copy(position = Float3(v[0], v[1], v[2]))
                        "set-rotation" -> transform = transform.copy(rotationDegrees = Float3(v[0], v[1], v[2]))
                        "set-scale" -> transform = transform.copy(scale = Float3(v[0], v[1], v[2]))
                        "set-active" -> obj.active = instruction.booleanValue ?: obj.active
                    }
                }
            }
            obj.transform = transform
            runtimeTransforms[obj.id] = transform
            runtimeActive[obj.id] = obj.active
            objects[index] = obj
        }
        // Shape-aware axis-aligned collider solver. BOX uses scaled half-extents;
        // SPHERE and CAPSULE use their configured dimensions. Rotated collider SAT is not yet supported.
        repeat(physics.solverIterations) {
            for (i in objects.indices) for (j in i+1 until objects.size) {
                val a = objects[i]; val b = objects[j]
                val ca = a.collider; val cb = b.collider
                if (!a.active || !b.active || ca == null || cb == null || !ca.enabled || !cb.enabled || ca.isTrigger || cb.isTrigger) continue
                val body = when {
                    a.rigidBody != null && !a.rigidBody!!.isKinematic -> a
                    b.rigidBody != null && !b.rigidBody!!.isKinematic -> b
                    else -> null
                } ?: continue
                val other = if (body.id == a.id) b else a
                val bodyCollider = body.collider!!
                val otherCollider = other.collider!!
                fun halfExtents(collider: ColliderComponent, transform: ObjectTransform): Float3 = when (collider.shape) {
                    ColliderShape.BOX -> Float3(0.5f * transform.scale.x, 0.5f * transform.scale.y, 0.5f * transform.scale.z)
                    ColliderShape.SPHERE -> Float3(collider.radius * transform.scale.x, collider.radius * transform.scale.y, collider.radius * transform.scale.z)
                    ColliderShape.CAPSULE -> Float3(collider.radius * transform.scale.x, collider.height * 0.5f * transform.scale.y, collider.radius * transform.scale.z)
                }
                val eb = halfExtents(bodyCollider, body.transform)
                val eo = halfExtents(otherCollider, other.transform)
                val dx = body.transform.position.x - other.transform.position.x
                val dy = body.transform.position.y - other.transform.position.y
                val dz = body.transform.position.z - other.transform.position.z
                val px = eb.x + eo.x - kotlin.math.abs(dx)
                val py = eb.y + eo.y - kotlin.math.abs(dy)
                val pz = eb.z + eo.z - kotlin.math.abs(dz)
                if (px <= 0f || py <= 0f || pz <= 0f) continue
                val velocity = velocities[body.id] ?: Float3()
                val position = body.transform.position
                val corrected = when {
                    px <= py && px <= pz -> position.copy(x = position.x + if (dx >= 0f) px else -px)
                    py <= pz -> position.copy(y = position.y + if (dy >= 0f) py else -py)
                    else -> position.copy(z = position.z + if (dz >= 0f) pz else -pz)
                }
                body.transform = body.transform.copy(position = corrected)
                val nextVelocity = when {
                    px <= py && px <= pz -> velocity.copy(x = 0f)
                    py <= pz -> velocity.copy(y = if (velocity.y < 0f && dy > 0f) -velocity.y * (body.rigidBody?.restitution ?: 0f) else 0f)
                    else -> velocity.copy(z = 0f)
                }
                velocities[body.id] = nextVelocity
                runtimeTransforms[body.id] = body.transform
            }
        }
        return GameObjectSceneDocument(document.formatVersion, objects, document.settings)
    }

    fun reset() { velocities.clear(); clocks.clear(); runtimeTransforms.clear(); inputTransforms.clear(); runtimeActive.clear(); inputActive.clear(); inputRigidBodies.clear() }

    private companion object { }
}

object GameObjectSceneStore {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = false }

    fun save(projectDirectory: File, scene: GameObjectScene): File =
        saveTo(projectDirectory, File(projectDirectory, "scenes/main.scene.json"), scene.document())

    fun saveTo(projectDirectory: File, target: File, document: GameObjectSceneDocument): File {
        require(projectDirectory.isDirectory) { "Open a project before saving the scene." }
        val scenesRoot = File(projectDirectory, "scenes").canonicalFile
        val canonicalTarget = target.canonicalFile
        require(canonicalTarget.toPath().startsWith(scenesRoot.toPath())) { "Scene files must remain inside the project's scenes directory." }
        canonicalTarget.parentFile.mkdirs()
        target.parentFile.mkdirs()
        val temporary = File(canonicalTarget.parentFile, canonicalTarget.name + ".tmp")
        temporary.writeText(json.encodeToString(document), Charsets.UTF_8)
        if (!temporary.renameTo(canonicalTarget)) {
            temporary.copyTo(canonicalTarget, overwrite = true)
            temporary.delete()
        }
        return canonicalTarget
    }

    fun load(projectDirectory: File): GameObjectScene {
        val source = File(projectDirectory, "scenes/main.scene.json")
        return if (source.isFile) loadFrom(source) else GameObjectScene()
    }

    fun loadFrom(source: File): GameObjectScene {
        require(source.isFile) { "Scene file does not exist." }
        return GameObjectScene(json.decodeFromString<GameObjectSceneDocument>(source.readText(Charsets.UTF_8)))
    }

    fun readDocument(source: File): GameObjectSceneDocument {
        require(source.isFile) { "Scene file does not exist." }
        return json.decodeFromString(source.readText(Charsets.UTF_8))
    }
}
