package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class DefenseLogisticsSystemTest {
    @Test fun structureRepairConsumesMaterialsAndRestoresDestroyedCollider() {
        val scene = GameObjectScene()
        val base = DefenseConstructionSystem.buildBase(scene)
        val wall = base.structures.first { it.kind == DefenseStructureKind.WALL }
        val destroyed = DefenseConstructionSystem.applyDamage(scene, base, wall.id, wall.maxHealth)
        val result = DefenseLogisticsSystem.repairStructure(
            scene, destroyed, wall.id, 500f, DefenseSupplyStock(repairMaterial = 2f),
            DefenseLogisticsRates(materialPerHealth = 0.01f)
        )
        val repaired = result.base.structures.first { it.id == wall.id }
        assertEquals(200f, repaired.health, 0.001f)
        assertEquals(0f, result.stock.repairMaterial, 0.001f)
        assertTrue(scene.find(wall.objectIds.single())!!.active)
        assertTrue(scene.find(wall.objectIds.single())!!.collider!!.enabled)
        assertFalse(result.report.complete)
    }

    @Test fun shieldRechargeConsumesPowerCellsAndRespectsMaximumEnergy() {
        val scene = GameObjectScene()
        val target = scene.create(GameObjectType.CHARACTER, "shielded")
        var battle = ShieldSystem.install(scene, target.id, DefenseShieldConfig("base-shield", maximumEnergy = 300f), WeaponBattleState())
        battle = battle.copy(shields = battle.shields + (target.id to battle.shields.getValue(target.id).copy(energy = 50f)))
        val result = DefenseLogisticsSystem.rechargeShield(
            scene, battle, target.id, 500f, DefenseSupplyStock(powerCells = 1f),
            DefenseLogisticsRates(energyPerPowerCell = 100f)
        )
        assertEquals(150f, result.battle.shields.getValue(target.id).energy, 0.001f)
        assertEquals(0f, result.stock.powerCells, 0.001f)
        assertFalse(result.report.complete)
    }

    @Test fun turretRepairAndAmmoResupplyUseStockAndRespectCapacities() {
        val scene = GameObjectScene()
        val root = scene.create(GameObjectType.EMPTY_PARENT, "turret-root")
        val muzzle = scene.create(GameObjectType.EMPTY, "turret-muzzle", root.id)
        val definition = WeaponCatalog.find("rifle")!!
        val weaponId = "turret-weapon"
        val weapons = WeaponSystem.equip(WeaponBattleState(), weaponId, muzzle.id, definition, reserveAmmo = 10)
        val turret = DefenseTurret(
            id = "turret", name = "Test turret", teamId = "defenders", kind = DefenseTurretKind.LIGHT,
            rootObjectId = root.id, pivotObjectId = root.id, barrelObjectId = muzzle.id,
            muzzleObjectId = muzzle.id, weaponId = weaponId, maximumRange = 100f,
            yawRateDegrees = 90f, pitchRateDegrees = 60f, aimToleranceDegrees = 3f,
            maximumHealth = 100f, health = 40f, status = DefenseTurretStatus.DISABLED
        )
        val runtime = DefenseTurretRuntime(turret, weapons)
        val result = DefenseLogisticsSystem.maintainTurret(
            scene, runtime, 50f, 100, DefenseSupplyStock(repairMaterial = 0.5f, ammunition = 80),
            DefenseLogisticsRates(materialPerHealth = 0.01f)
        )
        assertEquals(90f, result.runtime.turret.health, 0.001f)
        assertEquals(80, result.ammunitionAdded)
        assertEquals(90, result.runtime.weapons.weapons.getValue(weaponId).reserveAmmo)
        assertEquals(0f, result.stock.repairMaterial, 0.001f)
        assertEquals(0, result.stock.ammunition)
        assertEquals(DefenseTurretStatus.IDLE, result.runtime.turret.status)
    }

    @Test fun zeroStockCannotCreateFreeRepairPowerOrAmmo() {
        val scene = GameObjectScene()
        val base = DefenseConstructionSystem.buildBase(scene)
        val wall = base.structures.first()
        val damaged = DefenseConstructionSystem.applyDamage(scene, base, wall.id, 10f)
        val result = DefenseLogisticsSystem.repairStructure(scene, damaged, wall.id, 10f, DefenseSupplyStock())
        assertEquals(damaged, result.base)
        assertEquals(0f, result.report.delivered, 0.0001f)
    }

    @Test fun crateConversionUsesConfiguredRoundsPerCrate() {
        assertEquals(90, DefenseLogisticsSystem.ammunitionFromCrates(3, DefenseLogisticsRates(ammoPerCrate = 30)))
    }
}
