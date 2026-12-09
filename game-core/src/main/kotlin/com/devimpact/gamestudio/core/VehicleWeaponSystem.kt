package com.devimpact.gamestudio.core

import kotlin.math.atan2
import kotlin.math.sqrt
import kotlinx.serialization.Serializable

@Serializable
enum class VehicleWeaponRole { MACHINE_GUN, CANNON, ROCKET_POD, MISSILE_LAUNCHER, TORPEDO_TUBE, PULSE_CANNON }

@Serializable
data class VehicleWeaponMountComponent(
    val vehicleId: String, val mountId: String, val weaponId: String, val definitionId: String,
    val role: VehicleWeaponRole, val maxTraverseDegrees: Float = 180f,
    val minElevationDegrees: Float = -10f, val maxElevationDegrees: Float = 75f,
    val baseRotationDegrees: Float3 = Float3()
) {
    init {
        require(vehicleId.isNotBlank() && mountId.isNotBlank() && weaponId.isNotBlank() && definitionId.isNotBlank())
        require(maxTraverseDegrees.isFinite() && maxTraverseDegrees in 0f..180f)
        require(minElevationDegrees.isFinite() && minElevationDegrees in -90f..90f)
        require(maxElevationDegrees.isFinite() && maxElevationDegrees in minElevationDegrees..90f)
        require(listOf(baseRotationDegrees.x, baseRotationDegrees.y, baseRotationDegrees.z).all { it.isFinite() })
    }
}

@Serializable
data class VehicleWeaponLoadout(val battleState: WeaponBattleState = WeaponBattleState(), val mountIds: List<String> = emptyList()) {
    init { require(mountIds.size <= 32 && mountIds.distinct().size == mountIds.size) }
}

data class VehicleWeaponStation(
    val id: String, val displayName: String, val role: VehicleWeaponRole,
    val definition: WeaponDefinition, val localOffset: Float3,
    val localRotation: Float3 = Float3(), val maxTraverseDegrees: Float = 180f,
    val minElevationDegrees: Float = -10f, val maxElevationDegrees: Float = 75f
) {
    init {
        require(id.isNotBlank() && displayName.isNotBlank())
        require(listOf(localOffset.x, localOffset.y, localOffset.z, localRotation.x, localRotation.y, localRotation.z).all { it.isFinite() })
    }
}

/** Real vehicle hardpoints connected to shared ammunition, damage and projectile simulation. */
object VehicleWeaponSystem {
    fun install(scene: GameObjectScene, vehicleId: String, stations: List<VehicleWeaponStation>): VehicleWeaponLoadout {
        require(stations.size <= 32 && stations.map { it.id }.distinct().size == stations.size)
        val root = scene.find(vehicleId) ?: error("Vehicle root not found.")
        require(root.vehicle != null) { "Weapon hardpoints can only be installed on a vehicle." }
        require(root.vehicle!!.weaponLoadout == null || root.vehicle!!.weaponLoadout!!.mountIds.isEmpty()) { "Remove the current vehicle loadout before reinstalling it." }
        var battle = WeaponBattleState()
        val mountIds = mutableListOf<String>()
        stations.forEach { station ->
            val weaponId = "vehicle:$vehicleId:${station.id}"
            val anchor = scene.create(GameObjectType.EMPTY, "${root.name} ${station.displayName} hardpoint", root.id)
            anchor.transform = ObjectTransform(station.localOffset, station.localRotation)
            anchor.vehicleWeaponMount = VehicleWeaponMountComponent(vehicleId, anchor.id, weaponId,
                station.definition.id, station.role, station.maxTraverseDegrees, station.minElevationDegrees, station.maxElevationDegrees,
                station.localRotation)
            val visual = scene.create(GameObjectType.CUBE, "${station.displayName} weapon mesh", anchor.id)
            visual.editableMesh = WeaponModeling.build(station.definition)
            visual.material = WeaponModeling.material(station.definition)
            visual.meshRenderer = MeshRendererComponent()
            visual.meshFilter = MeshFilterComponent(GameObjectType.CUBE)
            visual.transform = visual.transform.copy(scale = Float3(2.2f, 2.2f, 2.2f))
            battle = WeaponSystem.equip(battle, weaponId, anchor.id, station.definition)
            mountIds += anchor.id
        }
        val loadout = VehicleWeaponLoadout(battle, mountIds)
        root.vehicle = root.vehicle!!.copy(weaponLoadout = loadout)
        return loadout
    }

    fun installDefault(scene: GameObjectScene, vehicleId: String): VehicleWeaponLoadout {
        val root = scene.find(vehicleId) ?: error("Vehicle root not found.")
        val kind = root.vehicle?.kind ?: error("GameObject is not a vehicle.")
        val gun = WeaponCatalog.find("support")!!
        val cannon = WeaponDefinition("vehicle-cannon", "Vehicle cannon", WeaponClass.LAUNCHER, 125f, 650f, 0.8f,
            8, 40, 4.2f, damageType = WeaponDamageType.EXPLOSIVE, projectileSpeed = 115f,
            projectileLifetime = 7f, projectileRadius = 0.3f, splashRadius = 4.5f, armorPiercing = 0.35f, recoil = 1.8f)
        val rocket = WeaponCatalog.find("launcher")!!
        val missile = WeaponDefinition("vehicle-missile", "Vehicle missile", WeaponClass.LAUNCHER, 145f, 900f, 0.45f,
            2, 12, 5f, damageType = WeaponDamageType.EXPLOSIVE, projectileSpeed = 72f,
            projectileLifetime = 12f, projectileRadius = 0.28f, splashRadius = 6f, armorPiercing = 0.5f, recoil = 1.5f)
        val pulse = WeaponCatalog.find("energy")!!
        val torpedo = WeaponDefinition("vehicle-torpedo", "Naval torpedo", WeaponClass.LAUNCHER, 170f, 1200f, 0.3f,
            1, 8, 6f, damageType = WeaponDamageType.EXPLOSIVE, projectileSpeed = 32f,
            projectileLifetime = 30f, projectileRadius = 0.4f, splashRadius = 8f, armorPiercing = 0.65f, recoil = 0.5f)
        val stations = when (kind) {
            VehicleKind.MILITARY_JEEP, VehicleKind.MILITARY_TRUCK, VehicleKind.ARMORED_CAR ->
                listOf(VehicleWeaponStation("roof-gun", "Roof machine gun", VehicleWeaponRole.MACHINE_GUN, gun,
                    Float3(0f, 1.35f, 0.15f), maxTraverseDegrees = 160f, maxElevationDegrees = 65f))
            VehicleKind.MAIN_BATTLE_TANK -> listOf(
                VehicleWeaponStation("120mm-main-gun", "120 mm main gun", VehicleWeaponRole.CANNON, cannon.copy(id = "tank-120mm-gameplay", damage = 210f, maximumRange = 1100f, magazineCapacity = 6, reserveCapacity = 30, projectileSpeed = 145f, projectileLifetime = 8f, splashRadius = 3.2f, armorPiercing = 0.72f), Float3(0f, 1.25f, 2.2f), maxTraverseDegrees = 180f, minElevationDegrees = -8f, maxElevationDegrees = 24f),
                VehicleWeaponStation("coaxial-machine-gun", "Coaxial machine gun", VehicleWeaponRole.MACHINE_GUN, gun, Float3(0f, 1.15f, 2.05f), maxTraverseDegrees = 12f, minElevationDegrees = -5f, maxElevationDegrees = 12f)
            )
            VehicleKind.INFANTRY_FIGHTING_VEHICLE, VehicleKind.APC ->
                listOf(VehicleWeaponStation("turret-cannon", "Armored turret cannon", VehicleWeaponRole.CANNON, cannon,
                    Float3(0f, 1.65f, 0.15f), maxTraverseDegrees = 180f, maxElevationDegrees = 55f))
            VehicleKind.JET, VehicleKind.AIRPLANE, VehicleKind.PROPELLER_PLANE ->
                listOf(
                    VehicleWeaponStation("nose-cannon", "Aircraft cannon", VehicleWeaponRole.CANNON, pulse,
                        Float3(0f, -0.05f, 2.8f), maxTraverseDegrees = 35f, minElevationDegrees = -20f, maxElevationDegrees = 35f),
                    VehicleWeaponStation("left-missile", "Left missile rail", VehicleWeaponRole.MISSILE_LAUNCHER, missile,
                        Float3(-2.4f, -0.25f, 0.15f), maxTraverseDegrees = 12f, minElevationDegrees = -10f, maxElevationDegrees = 35f),
                    VehicleWeaponStation("right-missile", "Right missile rail", VehicleWeaponRole.MISSILE_LAUNCHER, missile,
                        Float3(2.4f, -0.25f, 0.15f), maxTraverseDegrees = 12f, minElevationDegrees = -10f, maxElevationDegrees = 35f)
                )
            VehicleKind.HELICOPTER ->
                listOf(
                    VehicleWeaponStation("chin-gun", "Helicopter chin gun", VehicleWeaponRole.MACHINE_GUN, gun,
                        Float3(0f, -0.45f, 1.1f), maxTraverseDegrees = 80f, minElevationDegrees = -45f, maxElevationDegrees = 25f),
                    VehicleWeaponStation("rocket-pod", "Helicopter rocket pod", VehicleWeaponRole.ROCKET_POD, rocket,
                        Float3(0f, -0.35f, 0f), maxTraverseDegrees = 25f, minElevationDegrees = -15f, maxElevationDegrees = 45f)
                )
            VehicleKind.WARSHIP ->
                listOf(
                    VehicleWeaponStation("fore-cannon", "Forward naval cannon", VehicleWeaponRole.CANNON, cannon,
                        Float3(0f, 1.8f, 4.4f), maxTraverseDegrees = 150f, maxElevationDegrees = 65f),
                    VehicleWeaponStation("aft-cannon", "Aft naval cannon", VehicleWeaponRole.CANNON, cannon,
                        Float3(0f, 1.8f, -4.4f), localRotation = Float3(0f, 180f, 0f), maxTraverseDegrees = 150f, maxElevationDegrees = 65f),
                    VehicleWeaponStation("missile-deck", "Deck missile launcher", VehicleWeaponRole.MISSILE_LAUNCHER, missile,
                        Float3(0f, 2.3f, -1.2f), maxTraverseDegrees = 90f, maxElevationDegrees = 80f)
                )
            VehicleKind.PATROL_BOAT ->
                listOf(VehicleWeaponStation("bow-gun", "Patrol boat cannon", VehicleWeaponRole.CANNON, gun,
                    Float3(0f, 1.1f, 2.1f), maxTraverseDegrees = 150f, maxElevationDegrees = 55f))
            VehicleKind.SUBMARINE ->
                listOf(VehicleWeaponStation("torpedo-tube", "Torpedo tube", VehicleWeaponRole.TORPEDO_TUBE, torpedo,
                    Float3(0f, 0f, 4.5f), maxTraverseDegrees = 20f, minElevationDegrees = -8f, maxElevationDegrees = 8f))
            else -> emptyList()
        }
        return install(scene, vehicleId, stations)
    }

    fun registerTarget(scene: GameObjectScene, vehicleId: String, targetId: String, maximumHealth: Float = 100f, armor: Float = 0f) {
        val root = scene.find(vehicleId) ?: error("Vehicle root not found.")
        val vehicle = root.vehicle ?: error("GameObject is not a vehicle.")
        val loadout = vehicle.weaponLoadout ?: error("Vehicle has no installed weapon loadout.")
        require(scene.find(targetId) != null) { "Target object does not exist." }
        root.vehicle = vehicle.copy(weaponLoadout = loadout.copy(
            battleState = WeaponSystem.registerHealth(loadout.battleState, targetId, maximumHealth, armor)
        ))
    }

    fun configureCombatAI(scene: GameObjectScene, vehicleId: String, configuration: VehicleCombatAIComponent) {
        val root = scene.find(vehicleId) ?: error("Vehicle root not found.")
        val vehicle = root.vehicle ?: error("GameObject is not a vehicle.")
        require(vehicle.weaponLoadout != null) { "Install vehicle weapons before enabling combat AI." }
        require(configuration.hostileTargetIds.all { it in vehicle.weaponLoadout!!.battleState.health }) {
            "Every hostile target must be registered in this vehicle's weapon battle state."
        }
        root.vehicle = vehicle.copy(combatAI = configuration.copy(
            currentTargetId = null, selectedMountId = null, decisionTimerSeconds = 0f,
            status = if (configuration.enabled) VehicleCombatAIStatus.SEARCHING else VehicleCombatAIStatus.DISABLED
        ))
    }

    fun setHostileTargets(scene: GameObjectScene, vehicleId: String, targetIds: List<String>) {
        require(targetIds.size <= 128 && targetIds.distinct().size == targetIds.size && targetIds.all { it.isNotBlank() })
        val root = scene.find(vehicleId) ?: error("Vehicle root not found.")
        val vehicle = root.vehicle ?: error("GameObject is not a vehicle.")
        val loadout = vehicle.weaponLoadout ?: error("Vehicle has no installed weapon loadout.")
        require(targetIds.all { it in loadout.battleState.health }) {
            "Register each hostile target with registerTarget before assigning it to the AI."
        }
        val ai = vehicle.combatAI ?: VehicleCombatAIComponent()
        root.vehicle = vehicle.copy(combatAI = ai.copy(hostileTargetIds = targetIds,
            currentTargetId = null, status = if (ai.enabled) VehicleCombatAIStatus.SEARCHING else VehicleCombatAIStatus.DISABLED))
    }

    /** Deterministic target selection, line-of-fire checks, weapon choice, firing and reload decisions. */
    fun updateCombatAI(scene: GameObjectScene, vehicleId: String, deltaSeconds: Float): List<WeaponEvent> {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..0.25f)
        val root = scene.find(vehicleId) ?: error("Vehicle root not found.")
        val vehicle = root.vehicle ?: error("GameObject is not a vehicle.")
        val loadout = vehicle.weaponLoadout ?: return emptyList()
        val ai = vehicle.combatAI ?: return emptyList()
        if (!ai.enabled) return emptyList()
        val remaining = (ai.decisionTimerSeconds - deltaSeconds).coerceAtLeast(0f)
        if (remaining > 0f) {
            root.vehicle = vehicle.copy(combatAI = ai.copy(decisionTimerSeconds = remaining))
            return emptyList()
        }
        var state = loadout.battleState
        val events = mutableListOf<WeaponEvent>()
        data class Candidate(val targetId: String, val mountId: String, val weaponId: String, val aim: Float3, val distance: Float, val score: Float)
        val candidates = mutableListOf<Candidate>()
        val reloadCandidates = mutableListOf<Pair<String, String>>()
        var hasInRangeHostile = false
        ai.hostileTargetIds.forEach targetLoop@ { targetId ->
            val target = scene.find(targetId) ?: return@targetLoop
            val health = state.health[targetId] ?: return@targetLoop
            if (!target.active || health.eliminated) return@targetLoop
            val dx = target.transform.position.x - root.transform.position.x
            val dy = target.transform.position.y - root.transform.position.y
            val dz = target.transform.position.z - root.transform.position.z
            val distance = sqrt(dx * dx + dy * dy + dz * dz)
            if (!distance.isFinite() || distance <= 0.001f || distance > ai.engagementRange) return@targetLoop
            hasInRangeHostile = true
            loadout.mountIds.forEach mountLoop@ { mountId ->
                val mount = scene.find(mountId) ?: return@mountLoop
                val component = mount.vehicleWeaponMount ?: return@mountLoop
                val weapon = state.weapons[component.weaponId] ?: return@mountLoop
                val definition = weapon.definition
                val leadSeconds = if (definition.projectileSpeed > 0f)
                    (distance / definition.projectileSpeed).coerceIn(0f, 2f) else 0f
                val aim = WeaponSystem.directionToTarget(scene, state, component.weaponId, targetId, leadSeconds) ?: return@mountLoop
                if (distance > definition.maximumRange ||
                    (!ai.allowMissiles && component.role in setOf(VehicleWeaponRole.MISSILE_LAUNCHER, VehicleWeaponRole.TORPEDO_TUBE)) ||
                    (!ai.allowExplosives && definition.damageType == WeaponDamageType.EXPLOSIVE) ||
                    !isMountWithinTraverseArc(root, component, aim)) return@mountLoop
                if (weapon.magazineAmmo <= 0) {
                    if (weapon.reserveAmmo > 0) reloadCandidates += mountId to targetId
                    return@mountLoop
                }
                if (!WeaponSystem.canHitTarget(scene, state, component.weaponId, targetId)) return@mountLoop
                val preferredRole = when {
                    distance > 80f -> component.role in setOf(VehicleWeaponRole.MISSILE_LAUNCHER, VehicleWeaponRole.TORPEDO_TUBE)
                    distance > 25f -> component.role in setOf(VehicleWeaponRole.CANNON, VehicleWeaponRole.ROCKET_POD, VehicleWeaponRole.PULSE_CANNON)
                    else -> component.role == VehicleWeaponRole.MACHINE_GUN || component.role == VehicleWeaponRole.CANNON
                }
                val rolePenalty = if (preferredRole) 0f else 0.18f
                val ammoPenalty = if (weapon.magazineAmmo <= 1) 0.12f else 0f
                candidates += Candidate(targetId, mountId, component.weaponId, aim, distance,
                    distance / ai.engagementRange + rolePenalty + ammoPenalty)
            }
        }
        val selected = candidates.minByOrNull { it.score }
        if (selected == null) {
            val reload = reloadCandidates.minByOrNull { pair ->
                val target = scene.find(pair.second)!!
                val dx = target.transform.position.x - root.transform.position.x
                val dy = target.transform.position.y - root.transform.position.y
                val dz = target.transform.position.z - root.transform.position.z
                dx * dx + dy * dy + dz * dz
            }
            if (reload != null) {
                val component = scene.find(reload.first)!!.vehicleWeaponMount!!
                val operation = WeaponSystem.reload(state, component.weaponId)
                state = operation.state
                events += operation.events
                releaseAITriggers(scene, loadout.mountIds, state).also { state = it }
                root.vehicle = vehicle.copy(weaponLoadout = loadout.copy(battleState = state),
                    combatAI = ai.copy(currentTargetId = reload.second, selectedMountId = reload.first,
                        decisionTimerSeconds = ai.decisionIntervalSeconds, status = VehicleCombatAIStatus.RELOADING))
                return events
            }
            state = releaseAITriggers(scene, loadout.mountIds, state)
            val status = if (ai.hostileTargetIds.isEmpty()) VehicleCombatAIStatus.NO_TARGET
                else if (hasInRangeHostile) VehicleCombatAIStatus.NO_USABLE_WEAPON
                else VehicleCombatAIStatus.SEARCHING
            root.vehicle = vehicle.copy(weaponLoadout = loadout.copy(battleState = state),
                combatAI = ai.copy(currentTargetId = null, selectedMountId = null,
                    decisionTimerSeconds = ai.decisionIntervalSeconds, status = status))
            return events
        }
        val mount = scene.find(selected.mountId)!!
        val component = mount.vehicleWeaponMount!!
        val weapon = state.weapons[selected.weaponId]!!
        val aligned = aimMountTowardTarget(root, mount, component, selected.aim, deltaSeconds, ai.aimToleranceDegrees)
        if (!aligned) {
            state = releaseAITriggers(scene, loadout.mountIds, state)
            root.vehicle = vehicle.copy(weaponLoadout = loadout.copy(battleState = state),
                combatAI = ai.copy(currentTargetId = selected.targetId, selectedMountId = selected.mountId,
                    decisionTimerSeconds = ai.decisionIntervalSeconds, status = VehicleCombatAIStatus.ENGAGING))
            return events
        }
        if (weapon.definition.fireMode == WeaponFireMode.SINGLE) {
            val operation = WeaponSystem.fire(scene, state, selected.weaponId, selected.aim)
            state = operation.state
            events += operation.events
        } else {
            state = WeaponSystem.setTrigger(state, selected.weaponId, false, selected.aim)
            state = WeaponSystem.setTrigger(state, selected.weaponId, true, selected.aim)
        }
        state = releaseAITriggers(scene, loadout.mountIds.filter { it != selected.mountId }, state)
        root.vehicle = vehicle.copy(weaponLoadout = loadout.copy(battleState = state),
            combatAI = ai.copy(currentTargetId = selected.targetId, selectedMountId = selected.mountId,
                decisionTimerSeconds = ai.decisionIntervalSeconds, status = VehicleCombatAIStatus.ENGAGING))
        return events
    }

    private fun releaseAITriggers(scene: GameObjectScene, mountIds: List<String>, initial: WeaponBattleState): WeaponBattleState {
        var state = initial
        mountIds.forEach { mountId ->
            val component = scene.find(mountId)?.vehicleWeaponMount ?: return@forEach
            val weapon = state.weapons[component.weaponId] ?: return@forEach
            if (weapon.triggerHeld) state = WeaponSystem.setTrigger(state, component.weaponId, false, weapon.aimDirection)
        }
        return state
    }

    fun setTrigger(scene: GameObjectScene, vehicleId: String, mountId: String, held: Boolean, aimDirection: Float3) {
        val root = scene.find(vehicleId) ?: error("Vehicle root not found.")
        val vehicle = root.vehicle ?: error("GameObject is not a vehicle.")
        val loadout = vehicle.weaponLoadout ?: error("Vehicle has no installed weapon loadout.")
        require(mountId in loadout.mountIds) { "Mount does not belong to this vehicle." }
        val mount = scene.find(mountId) ?: error("Weapon hardpoint no longer exists.")
        val component = mount.vehicleWeaponMount ?: error("Object is not a weapon hardpoint.")
        val aimLength = sqrt(aimDirection.x * aimDirection.x + aimDirection.y * aimDirection.y + aimDirection.z * aimDirection.z)
        require(aimLength > 0.0001f && aimLength.isFinite()) { "Weapon aim direction must be non-zero." }
        val state = if (held && isAimWithinMountLimits(root, mount, component, aimDirection)) {
            WeaponSystem.setTrigger(loadout.battleState, component.weaponId, true, aimDirection)
        } else {
            WeaponSystem.setTrigger(loadout.battleState, component.weaponId, false, aimDirection)
        }
        root.vehicle = vehicle.copy(weaponLoadout = loadout.copy(battleState = state))
    }

    /** Consumes weapon controls from the same input frame used to drive the vehicle. */
    fun applyInput(scene: GameObjectScene, vehicleId: String, input: VehicleInput): List<WeaponEvent> {
        val root = scene.find(vehicleId) ?: error("Vehicle root not found.")
        val loadout = root.vehicle?.weaponLoadout ?: return emptyList()
        val selected = input.weaponMountId ?: loadout.mountIds.firstOrNull()
        if (selected == null) return emptyList()
        require(selected in loadout.mountIds) { "Selected weapon mount does not belong to this vehicle." }
        val events = mutableListOf<WeaponEvent>()
        loadout.mountIds.filter { it != selected }.forEach { otherId ->
            val other = scene.find(otherId)?.vehicleWeaponMount ?: return@forEach
            val current = scene.find(vehicleId)?.vehicle?.weaponLoadout?.battleState?.weapons?.get(other.weaponId)
            if (current?.triggerHeld == true) setTrigger(scene, vehicleId, otherId, false, current.aimDirection)
        }
        val aimLength = sqrt(input.weaponAimDirection.x * input.weaponAimDirection.x +
            input.weaponAimDirection.y * input.weaponAimDirection.y + input.weaponAimDirection.z * input.weaponAimDirection.z)
        require(aimLength > 0.0001f && aimLength.isFinite()) { "Weapon aim direction must be non-zero." }
        val selectedMount = scene.find(selected)!!
        val selectedComponent = selectedMount.vehicleWeaponMount!!
        if (input.weaponTriggerHeld && !isAimWithinMountLimits(root, selectedMount, selectedComponent, input.weaponAimDirection)) {
            setTrigger(scene, vehicleId, selected, false, input.weaponAimDirection)
            events += WeaponEvent(WeaponEventType.BLOCKED, selectedComponent.weaponId, selected,
                message = "Aim is outside the hardpoint traverse/elevation limits.")
        } else {
            setTrigger(scene, vehicleId, selected, input.weaponTriggerHeld, input.weaponAimDirection)
            if (input.weaponTriggerHeld) {
                val vehicle = scene.find(vehicleId)!!.vehicle!!
                val current = vehicle.weaponLoadout!!.battleState.weapons[selectedComponent.weaponId]
                if (current?.magazineAmmo == 0 && current.reloadRemainingSeconds <= 0f) {
                    events += WeaponEvent(WeaponEventType.EMPTY, selectedComponent.weaponId, selectedMount.id, message = "Magazine empty")
                }
            }
        }
        if (input.weaponReloadRequested) events += reload(scene, vehicleId, selected).events
        return events
    }

    fun fire(scene: GameObjectScene, vehicleId: String, mountId: String, aimDirection: Float3): WeaponOperation {
        val root = scene.find(vehicleId) ?: error("Vehicle root not found.")
        val vehicle = root.vehicle ?: error("GameObject is not a vehicle.")
        val loadout = vehicle.weaponLoadout ?: error("Vehicle has no installed weapon loadout.")
        require(mountId in loadout.mountIds) { "Mount does not belong to this vehicle." }
        val mount = scene.find(mountId) ?: error("Weapon hardpoint no longer exists.")
        val component = mount.vehicleWeaponMount ?: error("Object is not a weapon hardpoint.")
        if (!isAimWithinMountLimits(root, mount, component, aimDirection)) {
            return WeaponOperation(loadout.battleState, listOf(WeaponEvent(WeaponEventType.BLOCKED,
                component.weaponId, mount.id, message = "Aim is outside the hardpoint traverse/elevation limits.")))
        }
        val operation = WeaponSystem.fire(scene, loadout.battleState, component.weaponId, aimDirection)
        root.vehicle = vehicle.copy(weaponLoadout = loadout.copy(battleState = operation.state))
        return operation
    }

    fun reload(scene: GameObjectScene, vehicleId: String, mountId: String): WeaponOperation {
        val root = scene.find(vehicleId) ?: error("Vehicle root not found.")
        val vehicle = root.vehicle ?: error("GameObject is not a vehicle.")
        val loadout = vehicle.weaponLoadout ?: error("Vehicle has no installed weapon loadout.")
        require(mountId in loadout.mountIds) { "Mount does not belong to this vehicle." }
        val component = scene.find(mountId)?.vehicleWeaponMount ?: error("Weapon hardpoint no longer exists.")
        val operation = WeaponSystem.reload(loadout.battleState, component.weaponId)
        root.vehicle = vehicle.copy(weaponLoadout = loadout.copy(battleState = operation.state))
        return operation
    }

    fun advance(scene: GameObjectScene, vehicleId: String, deltaSeconds: Float): WeaponOperation {
        val root = scene.find(vehicleId) ?: error("Vehicle root not found.")
        val vehicle = root.vehicle ?: error("GameObject is not a vehicle.")
        val loadout = vehicle.weaponLoadout ?: return WeaponOperation(WeaponBattleState())
        val operation = WeaponSystem.advance(scene, loadout.battleState, deltaSeconds)
        root.vehicle = vehicle.copy(weaponLoadout = loadout.copy(battleState = operation.state))
        return operation
    }

    fun remove(scene: GameObjectScene, vehicleId: String) {
        val root = scene.find(vehicleId) ?: error("Vehicle root not found.")
        val vehicle = root.vehicle ?: error("GameObject is not a vehicle.")
        vehicle.weaponLoadout?.mountIds?.forEach { scene.remove(it) }
        root.vehicle = vehicle.copy(weaponLoadout = null)
    }

    private fun isMountWithinTraverseArc(root: GameObject, component: VehicleWeaponMountComponent, direction: Float3): Boolean {
        val horizontal = sqrt(direction.x * direction.x + direction.z * direction.z)
        if (horizontal <= 0.0001f) return false
        val yaw = Math.toDegrees(atan2(direction.x.toDouble(), direction.z.toDouble())).toFloat()
        val relativeYaw = normalizeAngle(yaw - root.transform.rotationDegrees.y - component.baseRotationDegrees.y)
        val elevation = Math.toDegrees(atan2(direction.y.toDouble(), horizontal.toDouble())).toFloat()
        return kotlin.math.abs(relativeYaw) <= component.maxTraverseDegrees &&
            elevation in component.minElevationDegrees..component.maxElevationDegrees
    }

    /** Servo movement is rate-limited; the AI only fires after the mount reaches its aim tolerance. */
    private fun aimMountTowardTarget(
        root: GameObject, mount: GameObject, component: VehicleWeaponMountComponent,
        direction: Float3, deltaSeconds: Float, toleranceDegrees: Float
    ): Boolean {
        val horizontal = sqrt(direction.x * direction.x + direction.z * direction.z)
        if (horizontal <= 0.0001f) return false
        val desiredYawWorld = Math.toDegrees(atan2(direction.x.toDouble(), direction.z.toDouble())).toFloat()
        val desiredYaw = desiredYawWorld - root.transform.rotationDegrees.y
        val relativeYaw = normalizeAngle(desiredYaw - component.baseRotationDegrees.y)
        val desiredElevation = Math.toDegrees(atan2(direction.y.toDouble(), horizontal.toDouble())).toFloat()
        if (kotlin.math.abs(relativeYaw) > component.maxTraverseDegrees ||
            desiredElevation !in component.minElevationDegrees..component.maxElevationDegrees) return false
        val targetYaw = component.baseRotationDegrees.y + relativeYaw
        val current = mount.transform.rotationDegrees
        val yawError = normalizeAngle(targetYaw - current.y)
        val pitchError = desiredElevation - current.x
        val maxYawStep = 120f * deltaSeconds
        val maxPitchStep = 90f * deltaSeconds
        val nextYaw = current.y + yawError.coerceIn(-maxYawStep, maxYawStep)
        val nextPitch = current.x + pitchError.coerceIn(-maxPitchStep, maxPitchStep)
        mount.transform = mount.transform.copy(rotationDegrees = current.copy(x = nextPitch, y = nextYaw))
        return kotlin.math.abs(normalizeAngle(targetYaw - nextYaw)) <= toleranceDegrees &&
            kotlin.math.abs(desiredElevation - nextPitch) <= toleranceDegrees
    }

    private fun isAimWithinMountLimits(
        root: GameObject, mount: GameObject, component: VehicleWeaponMountComponent, direction: Float3
    ): Boolean {
        val length = sqrt(direction.x * direction.x + direction.y * direction.y + direction.z * direction.z)
        if (length <= 0.0001f || !length.isFinite()) return false
        val yaw = Math.toDegrees(atan2(direction.x.toDouble(), direction.z.toDouble())).toFloat()
        val relativeYaw = normalizeAngle(yaw - root.transform.rotationDegrees.y - mount.transform.rotationDegrees.y)
        val elevation = Math.toDegrees(atan2(direction.y.toDouble(),
            sqrt(direction.x * direction.x + direction.z * direction.z).toDouble())).toFloat()
        return kotlin.math.abs(relativeYaw) <= component.maxTraverseDegrees &&
            elevation in component.minElevationDegrees..component.maxElevationDegrees
    }

    private fun normalizeAngle(value: Float): Float {
        var angle = value % 360f
        if (angle > 180f) angle -= 360f
        if (angle < -180f) angle += 360f
        return angle
    }
}
