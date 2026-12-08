package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class VehicleWeaponSystemTest {
    @Test fun militaryVehicleGetsRealEditableWeaponHardpointAndAmmoState() {
        val scene = GameObjectScene()
        val built = scene.createVehicle(VehicleKind.APC)
        val vehicle = scene.find(built.rootId)!!
        val loadout = vehicle.vehicle!!.weaponLoadout!!
        assertEquals(1, loadout.mountIds.size)
        val mount = scene.find(loadout.mountIds.single())!!
        assertEquals(VehicleWeaponRole.CANNON, mount.vehicleWeaponMount!!.role)
        assertTrue(scene.children(mount.id).any { it.editableMesh != null && it.meshRenderer?.enabled != false })
        val weapon = loadout.battleState.weapons.values.single()
        assertEquals(mount.id, weapon.ownerId)
        assertEquals(8, weapon.magazineAmmo)
    }

    @Test fun aircraftAndWarshipReceiveDifferentFunctionalWeaponStations() {
        val scene = GameObjectScene()
        val jet = scene.createVehicle(VehicleKind.JET)
        val ship = scene.createVehicle(VehicleKind.WARSHIP)
        val jetLoadout = scene.find(jet.rootId)!!.vehicle!!.weaponLoadout!!
        val shipLoadout = scene.find(ship.rootId)!!.vehicle!!.weaponLoadout!!
        assertEquals(3, jetLoadout.mountIds.size)
        assertEquals(3, shipLoadout.mountIds.size)
        assertTrue(jetLoadout.mountIds.map { scene.find(it)!!.vehicleWeaponMount!!.role }.contains(VehicleWeaponRole.MISSILE_LAUNCHER))
        assertTrue(shipLoadout.mountIds.map { scene.find(it)!!.vehicleWeaponMount!!.role }.contains(VehicleWeaponRole.CANNON))
        assertTrue(shipLoadout.mountIds.map { scene.find(it)!!.vehicleWeaponMount!!.role }.contains(VehicleWeaponRole.MISSILE_LAUNCHER))
    }

    @Test fun mountedHitscanWeaponConsumesAmmoAndDamagesRegisteredTarget() {
        val scene = GameObjectScene()
        val built = scene.createVehicle(VehicleKind.MILITARY_JEEP)
        val vehicle = scene.find(built.rootId)!!
        val mountId = vehicle.vehicle!!.weaponLoadout!!.mountIds.single()
        val target = scene.create(GameObjectType.SPHERE, "Armored test target")
        target.transform = ObjectTransform(Float3(0f, vehicle.transform.position.y + 1.35f, 18f))
        target.collider = ColliderComponent(ColliderShape.SPHERE, radius = 1.2f, height = 2f)
        VehicleWeaponSystem.registerTarget(scene, built.rootId, target.id, maximumHealth = 150f)
        val before = scene.find(built.rootId)!!.vehicle!!.weaponLoadout!!.battleState.weapons.values.single().magazineAmmo
        val operation = VehicleWeaponSystem.fire(scene, built.rootId, mountId, Float3(0f, 0f, 1f))
        assertTrue(operation.events.any { it.type == WeaponEventType.FIRED })
        assertTrue(operation.events.any { it.type == WeaponEventType.HIT && it.targetId == target.id })
        val updated = scene.find(built.rootId)!!.vehicle!!.weaponLoadout!!
        assertEquals(before - 1, updated.battleState.weapons.values.single().magazineAmmo)
        assertTrue(updated.battleState.health.getValue(target.id).current < 150f)
    }

    @Test fun aircraftMissileHardpointBlocksAimOutsideItsTraverseArc() {
        val scene = GameObjectScene()
        val built = scene.createVehicle(VehicleKind.JET)
        val vehicle = scene.find(built.rootId)!!
        val missileMount = vehicle.vehicle!!.weaponLoadout!!.mountIds.first {
            scene.find(it)!!.vehicleWeaponMount!!.role == VehicleWeaponRole.MISSILE_LAUNCHER
        }
        val result = VehicleWeaponSystem.fire(scene, built.rootId, missileMount, Float3(1f, 0f, 0f))
        assertTrue(result.events.any { it.type == WeaponEventType.BLOCKED })
        assertEquals(2, result.state.weapons.values.first { it.id.endsWith("left-missile") }.magazineAmmo)
    }

    @Test fun vehicleInputDrivesMountedWeaponFiringDuringPhysicsAdvance() {
        val scene = GameObjectScene()
        val built = scene.createVehicle(VehicleKind.MILITARY_JEEP)
        val vehicle = scene.find(built.rootId)!!
        val mountId = vehicle.vehicle!!.weaponLoadout!!.mountIds.single()
        val target = scene.create(GameObjectType.SPHERE, "Input-driven target")
        target.transform = ObjectTransform(Float3(0f, vehicle.transform.position.y + 1.35f, 18f))
        target.collider = ColliderComponent(ColliderShape.SPHERE, radius = 1.2f, height = 2f)
        VehicleWeaponSystem.registerTarget(scene, built.rootId, target.id, maximumHealth = 150f)
        scene.advanceVehicle(built.rootId, VehicleInput(
            weaponMountId = mountId,
            weaponTriggerHeld = true,
            weaponAimDirection = Float3(0f, 0f, 1f)
        ), 0.05f)
        val loadout = scene.find(built.rootId)!!.vehicle!!.weaponLoadout!!
        assertEquals(79, loadout.battleState.weapons.values.single().magazineAmmo)
        assertTrue(loadout.battleState.health.getValue(target.id).current < 150f)
    }

    @Test fun enabledCombatAISelectsAssignedHostileAndFiresDuringVehicleSimulation() {
        val scene = GameObjectScene()
        val built = scene.createVehicle(VehicleKind.MILITARY_JEEP)
        val vehicle = scene.find(built.rootId)!!
        val mountId = vehicle.vehicle!!.weaponLoadout!!.mountIds.single()
        val target = scene.create(GameObjectType.SPHERE, "AI hostile target")
        target.transform = ObjectTransform(Float3(0f, vehicle.transform.position.y + 1.35f, 18f))
        target.collider = ColliderComponent(ColliderShape.SPHERE, radius = 1.2f, height = 2f)
        VehicleWeaponSystem.registerTarget(scene, built.rootId, target.id, maximumHealth = 180f)
        VehicleWeaponSystem.configureCombatAI(scene, built.rootId, VehicleCombatAIComponent(
            enabled = true, hostileTargetIds = listOf(target.id), engagementRange = 100f,
            decisionIntervalSeconds = 0.05f
        ))
        scene.advanceVehicle(built.rootId, VehicleInput(), 0.05f)
        val updated = scene.find(built.rootId)!!.vehicle!!
        val weapon = updated.weaponLoadout!!.battleState.weapons.values.single()
        assertEquals(79, weapon.magazineAmmo)
        assertTrue(updated.weaponLoadout!!.battleState.health.getValue(target.id).current < 180f)
        assertEquals(VehicleCombatAIStatus.ENGAGING, updated.combatAI!!.status)
        assertEquals(target.id, updated.combatAI!!.currentTargetId)
    }

    @Test fun combatAIDoesNotFireAtRegisteredObjectsNotDeclaredHostile() {
        val scene = GameObjectScene()
        val built = scene.createVehicle(VehicleKind.MILITARY_JEEP)
        val vehicle = scene.find(built.rootId)!!
        val target = scene.create(GameObjectType.SPHERE, "Unassigned target")
        target.transform = ObjectTransform(Float3(0f, vehicle.transform.position.y + 1.35f, 18f))
        target.collider = ColliderComponent(ColliderShape.SPHERE, radius = 1.2f, height = 2f)
        VehicleWeaponSystem.registerTarget(scene, built.rootId, target.id, maximumHealth = 180f)
        VehicleWeaponSystem.configureCombatAI(scene, built.rootId, VehicleCombatAIComponent(enabled = true))
        scene.advanceVehicle(built.rootId, VehicleInput(), 0.05f)
        val updated = scene.find(built.rootId)!!.vehicle!!
        assertEquals(80, updated.weaponLoadout!!.battleState.weapons.values.single().magazineAmmo)
        assertEquals(180f, updated.weaponLoadout!!.battleState.health.getValue(target.id).current)
        assertEquals(VehicleCombatAIStatus.NO_TARGET, updated.combatAI!!.status)
    }

    @Test fun combatAIRejectsTargetsOutsideEngagementRange() {
        val scene = GameObjectScene()
        val built = scene.createVehicle(VehicleKind.MILITARY_JEEP)
        val vehicle = scene.find(built.rootId)!!
        val target = scene.create(GameObjectType.SPHERE, "Distant hostile")
        target.transform = ObjectTransform(Float3(0f, vehicle.transform.position.y + 1.35f, 240f))
        target.collider = ColliderComponent(ColliderShape.SPHERE, radius = 1.2f, height = 2f)
        VehicleWeaponSystem.registerTarget(scene, built.rootId, target.id, maximumHealth = 180f)
        VehicleWeaponSystem.configureCombatAI(scene, built.rootId, VehicleCombatAIComponent(
            enabled = true, hostileTargetIds = listOf(target.id), engagementRange = 50f
        ))
        scene.advanceVehicle(built.rootId, VehicleInput(), 0.05f)
        val updated = scene.find(built.rootId)!!.vehicle!!
        assertEquals(80, updated.weaponLoadout!!.battleState.weapons.values.single().magazineAmmo)
        assertEquals(VehicleCombatAIStatus.SEARCHING, updated.combatAI!!.status)
    }

    @Test fun combatAIWillNotFireThroughAnotherRegisteredEntity() {
        val scene = GameObjectScene()
        val built = scene.createVehicle(VehicleKind.MILITARY_JEEP)
        val vehicle = scene.find(built.rootId)!!
        val friendly = scene.create(GameObjectType.SPHERE, "Friendly blocker")
        friendly.transform = ObjectTransform(Float3(0f, vehicle.transform.position.y + 1.35f, 9f))
        friendly.collider = ColliderComponent(ColliderShape.SPHERE, radius = 1.4f, height = 2f)
        val hostile = scene.create(GameObjectType.SPHERE, "Hostile behind friendly")
        hostile.transform = ObjectTransform(Float3(0f, vehicle.transform.position.y + 1.35f, 18f))
        hostile.collider = ColliderComponent(ColliderShape.SPHERE, radius = 1.2f, height = 2f)
        VehicleWeaponSystem.registerTarget(scene, built.rootId, friendly.id, maximumHealth = 180f)
        VehicleWeaponSystem.registerTarget(scene, built.rootId, hostile.id, maximumHealth = 180f)
        VehicleWeaponSystem.configureCombatAI(scene, built.rootId, VehicleCombatAIComponent(
            enabled = true, hostileTargetIds = listOf(hostile.id), engagementRange = 100f,
            decisionIntervalSeconds = 0.05f
        ))
        scene.advanceVehicle(built.rootId, VehicleInput(), 0.05f)
        val updated = scene.find(built.rootId)!!.vehicle!!
        assertEquals(80, updated.weaponLoadout!!.battleState.weapons.values.single().magazineAmmo)
        assertEquals(180f, updated.weaponLoadout!!.battleState.health.getValue(hostile.id).current)
        assertEquals(VehicleCombatAIStatus.NO_USABLE_WEAPON, updated.combatAI!!.status)
    }

    @Test fun combatAIAimsTurretAtRateLimitBeforeFiring() {
        val scene = GameObjectScene()
        val built = scene.createVehicle(VehicleKind.MILITARY_JEEP)
        val vehicle = scene.find(built.rootId)!!
        val mountId = vehicle.vehicle!!.weaponLoadout!!.mountIds.single()
        val target = scene.create(GameObjectType.SPHERE, "Off-axis hostile")
        target.transform = ObjectTransform(Float3(12f, vehicle.transform.position.y + 1.35f, 18f))
        target.collider = ColliderComponent(ColliderShape.SPHERE, radius = 1.5f, height = 2f)
        VehicleWeaponSystem.registerTarget(scene, built.rootId, target.id, maximumHealth = 180f)
        VehicleWeaponSystem.configureCombatAI(scene, built.rootId, VehicleCombatAIComponent(
            enabled = true, hostileTargetIds = listOf(target.id), engagementRange = 100f,
            decisionIntervalSeconds = 0.05f, aimToleranceDegrees = 4f
        ))
        scene.advanceVehicle(built.rootId, VehicleInput(), 0.05f)
        val firstMount = scene.find(mountId)!!
        assertTrue(firstMount.transform.rotationDegrees.y > 0f)
        assertEquals(80, scene.find(built.rootId)!!.vehicle!!.weaponLoadout!!.battleState.weapons.values.single().magazineAmmo)
        repeat(8) { scene.advanceVehicle(built.rootId, VehicleInput(), 0.05f) }
        val updated = scene.find(built.rootId)!!.vehicle!!
        assertTrue(updated.weaponLoadout!!.battleState.weapons.values.single().magazineAmmo < 80)
        assertTrue(updated.weaponLoadout!!.battleState.health.getValue(target.id).current < 180f)
    }

    @Test fun combatAIStartsReloadWhenSelectedWeaponMagazineIsEmpty() {
        val scene = GameObjectScene()
        val built = scene.createVehicle(VehicleKind.MILITARY_JEEP)
        val vehicle = scene.find(built.rootId)!!
        val loadout = vehicle.vehicle!!.weaponLoadout!!
        val weapon = loadout.battleState.weapons.values.single()
        val depleted = weapon.copy(magazineAmmo = 0)
        val depletedState = loadout.battleState.copy(weapons = loadout.battleState.weapons + (weapon.id to depleted))
        scene.find(built.rootId)!!.vehicle = vehicle.vehicle!!.copy(weaponLoadout = loadout.copy(battleState = depletedState))
        val target = scene.create(GameObjectType.SPHERE, "Reload test hostile")
        target.transform = ObjectTransform(Float3(0f, vehicle.transform.position.y + 1.35f, 18f))
        target.collider = ColliderComponent(ColliderShape.SPHERE, radius = 1.2f, height = 2f)
        VehicleWeaponSystem.registerTarget(scene, built.rootId, target.id, maximumHealth = 180f)
        VehicleWeaponSystem.configureCombatAI(scene, built.rootId, VehicleCombatAIComponent(
            enabled = true, hostileTargetIds = listOf(target.id), engagementRange = 100f
        ))
        scene.advanceVehicle(built.rootId, VehicleInput(), 0.05f)
        val updated = scene.find(built.rootId)!!.vehicle!!
        val reloading = updated.weaponLoadout!!.battleState.weapons.values.single()
        assertTrue(reloading.reloadRemainingSeconds > 0f)
        assertEquals(VehicleCombatAIStatus.RELOADING, updated.combatAI!!.status)
    }
}
