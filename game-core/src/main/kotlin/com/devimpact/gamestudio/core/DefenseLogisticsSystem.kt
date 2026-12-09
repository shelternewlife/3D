package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.ceil
import kotlin.math.min

/**
 * Resource-backed field maintenance for defensive installations.
 * All operations consume a shared, serializable stockpile and return the updated stockpile
 * together with the repaired/recharged/resupplied runtime object.
 */
@Serializable
data class DefenseSupplyStock(
    val repairMaterial: Float = 0f,
    val powerCells: Float = 0f,
    val ammunition: Int = 0
) {
    init {
        require(repairMaterial.isFinite() && repairMaterial >= 0f)
        require(powerCells.isFinite() && powerCells >= 0f)
        require(ammunition >= 0)
    }
}

@Serializable
data class DefenseLogisticsRates(
    val materialPerHealth: Float = 0.02f,
    val energyPerPowerCell: Float = 100f,
    val ammoPerCrate: Int = 30
) {
    init {
        require(materialPerHealth.isFinite() && materialPerHealth > 0f)
        require(energyPerPowerCell.isFinite() && energyPerPowerCell > 0f)
        require(ammoPerCrate > 0)
    }
}

@Serializable
data class DefenseLogisticsReport(
    val requested: Float,
    val delivered: Float,
    val resourceUsed: Float,
    val complete: Boolean
)

data class StructureMaintenanceResult(
    val base: DefenseBase,
    val stock: DefenseSupplyStock,
    val report: DefenseLogisticsReport
)

data class ShieldRechargeResult(
    val battle: WeaponBattleState,
    val stock: DefenseSupplyStock,
    val report: DefenseLogisticsReport
)

data class TurretMaintenanceResult(
    val runtime: DefenseTurretRuntime,
    val stock: DefenseSupplyStock,
    val repair: DefenseLogisticsReport,
    val ammunitionAdded: Int
)

object DefenseLogisticsSystem {
    /** Repair only as much structure health as the available material can pay for. */
    fun repairStructure(
        scene: GameObjectScene,
        base: DefenseBase,
        structureId: String,
        requestedHealth: Float,
        stock: DefenseSupplyStock,
        rates: DefenseLogisticsRates = DefenseLogisticsRates()
    ): StructureMaintenanceResult {
        require(requestedHealth.isFinite() && requestedHealth >= 0f)
        val structure = base.structures.firstOrNull { it.id == structureId }
            ?: error("Unknown defensive structure.")
        val missing = (structure.maxHealth - structure.health).coerceAtLeast(0f)
        val desired = min(requestedHealth, missing)
        val affordable = min(desired, stock.repairMaterial / rates.materialPerHealth)
        val materialUsed = affordable * rates.materialPerHealth
        val updatedBase = if (affordable > 0f)
            DefenseConstructionSystem.repair(scene, base, structureId, affordable) else base
        return StructureMaintenanceResult(
            updatedBase,
            stock.copy(repairMaterial = (stock.repairMaterial - materialUsed).coerceAtLeast(0f)),
            DefenseLogisticsReport(requestedHealth, affordable, materialUsed,
                affordable + 0.0001f >= requestedHealth || affordable + 0.0001f >= missing)
        )
    }

    /** Refill a shield's energy from stored power cells; disabled shields remain disabled. */
    fun rechargeShield(
        scene: GameObjectScene,
        battle: WeaponBattleState,
        targetId: String,
        requestedEnergy: Float,
        stock: DefenseSupplyStock,
        rates: DefenseLogisticsRates = DefenseLogisticsRates()
    ): ShieldRechargeResult {
        require(requestedEnergy.isFinite() && requestedEnergy >= 0f)
        val shield = battle.shields[targetId] ?: error("Target has no installed shield.")
        val missing = (shield.maximumEnergy - shield.energy).coerceAtLeast(0f)
        val desired = min(requestedEnergy, missing)
        val affordable = min(desired, stock.powerCells * rates.energyPerPowerCell)
        val cellsUsed = affordable / rates.energyPerPowerCell
        val updated = if (affordable > 0f) ShieldSystem.repair(scene, battle, targetId, affordable) else battle
        return ShieldRechargeResult(
            updated,
            stock.copy(powerCells = (stock.powerCells - cellsUsed).coerceAtLeast(0f)),
            DefenseLogisticsReport(requestedEnergy, affordable, cellsUsed,
                affordable + 0.0001f >= requestedEnergy || affordable + 0.0001f >= missing)
        )
    }

    /**
     * Restore turret structure integrity and replenish reserve ammunition.
     * Ammunition is added to reserve storage only; the turret's normal reload cycle
     * transfers it into the magazine, preserving reload timing and firing rules.
     */
    fun maintainTurret(
        scene: GameObjectScene,
        runtime: DefenseTurretRuntime,
        requestedHealth: Float,
        requestedAmmo: Int,
        stock: DefenseSupplyStock,
        rates: DefenseLogisticsRates = DefenseLogisticsRates()
    ): TurretMaintenanceResult {
        require(requestedHealth.isFinite() && requestedHealth >= 0f)
        require(requestedAmmo >= 0)
        val turret = runtime.turret
        val missingHealth = (turret.maximumHealth - turret.health).coerceAtLeast(0f)
        val desiredHealth = min(requestedHealth, missingHealth)
        val deliveredHealth = min(desiredHealth, stock.repairMaterial / rates.materialPerHealth)
        val materialUsed = deliveredHealth * rates.materialPerHealth
        val repairedRuntime = if (deliveredHealth > 0f)
            DefenseTurretSystem.repair(scene, runtime, deliveredHealth) else runtime

        val weapon = repairedRuntime.weapons.weapons[turret.weaponId]
            ?: error("Turret weapon instance is missing.")
        val reserveSpace = (weapon.definition.reserveCapacity - weapon.reserveAmmo).coerceAtLeast(0)
        val deliveredAmmo = min(requestedAmmo, min(reserveSpace, stock.ammunition))
        val updatedWeapon = weapon.copy(reserveAmmo = weapon.reserveAmmo + deliveredAmmo)
        val updatedRuntime = repairedRuntime.copy(
            weapons = repairedRuntime.weapons.copy(
                weapons = repairedRuntime.weapons.weapons + (turret.weaponId to updatedWeapon)
            )
        )
        val healthComplete = deliveredHealth + 0.0001f >= requestedHealth ||
            deliveredHealth + 0.0001f >= missingHealth
        return TurretMaintenanceResult(
            updatedRuntime,
            stock.copy(
                repairMaterial = (stock.repairMaterial - materialUsed).coerceAtLeast(0f),
                ammunition = stock.ammunition - deliveredAmmo
            ),
            DefenseLogisticsReport(requestedHealth, deliveredHealth, materialUsed, healthComplete),
            deliveredAmmo
        )
    }

    /** Convert whole ammunition crates to rounds without exceeding the requested amount. */
    fun ammunitionFromCrates(crates: Int, rates: DefenseLogisticsRates = DefenseLogisticsRates()): Int {
        require(crates >= 0)
        return Math.multiplyExact(crates, rates.ammoPerCrate)
    }
}
