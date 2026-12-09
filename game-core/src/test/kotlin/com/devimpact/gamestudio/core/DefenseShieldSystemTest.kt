package com.devimpact.gamestudio.core

import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class DefenseShieldSystemTest {
    private data class Fixture(val scene: GameObjectScene, val target: GameObject, val battle: WeaponBattleState)
    private fun fixture(): Fixture {
        val scene = GameObjectScene()
        val target = scene.create(GameObjectType.CUBE, "shielded-player")
        target.collider = ColliderComponent(ColliderShape.BOX, radius = 0.5f, height = 1.8f)
        val battle = WeaponSystem.registerHealth(WeaponBattleState(), target.id, 100f)
        return Fixture(scene, target, ShieldSystem.install(scene, target.id, DefenseShieldConfig(
            id = "personal-shield", maximumEnergy = 100f, rechargePerSecond = 20f,
            rechargeDelaySeconds = 2f, breakCooldownSeconds = 3f
        ), battle))
    }

    @Test fun weaponImpactConsumesShieldBeforeHealth() {
        val f = fixture()
        val operation = WeaponSystem.applyDamageForTesting(f.scene, f.battle, f.target.id, 30f, WeaponDamageType.KINETIC)
        assertEquals(70f, operation.health.getValue(f.target.id).current, 0.001f)
        assertEquals(70f, operation.shields.getValue(f.target.id).energy, 0.001f)
    }

    @Test fun depletedShieldBreaksAndEntersCooldown() {
        val f = fixture()
        val operation = WeaponSystem.applyDamageForTesting(f.scene, f.battle, f.target.id, 150f, WeaponDamageType.KINETIC)
        assertEquals(0f, operation.shields.getValue(f.target.id).energy, 0.001f)
        assertEquals(3f, operation.shields.getValue(f.target.id).cooldownRemaining, 0.001f)
        assertEquals(50f, operation.health.getValue(f.target.id).current, 0.001f)
    }

    @Test fun shieldRechargesOnlyAfterDelayAndCooldown() {
        val f = fixture()
        val damaged = WeaponSystem.applyDamageForTesting(f.scene, f.battle, f.target.id, 40f, WeaponDamageType.KINETIC)
        val waiting = ShieldSystem.advance(f.scene, damaged, 1f)
        assertEquals(60f, waiting.shields.getValue(f.target.id).energy, 0.001f)
        val recharged = ShieldSystem.advance(f.scene, waiting, 2f)
        assertEquals(80f, recharged.shields.getValue(f.target.id).energy, 0.001f)
    }

    @Test fun shieldCanBeDisabledAndRepaired() {
        val f = fixture()
        val disabled = ShieldSystem.setEnabled(f.scene, f.battle, f.target.id, false)
        assertFalse(disabled.shields.getValue(f.target.id).active)
        val repaired = ShieldSystem.repair(f.scene, disabled, f.target.id, 25f)
        assertEquals(100f, repaired.shields.getValue(f.target.id).energy, 0.001f)
        assertTrue(f.scene.find(repaired.shields.getValue(f.target.id).emitterObjectId)!!.light!!.enabled)
    }

    @Test fun shieldStateCanBeSerialized() {
        val f = fixture()
        val json = Json.encodeToString(WeaponBattleState.serializer(), f.battle)
        assertEquals(f.battle, Json.decodeFromString(WeaponBattleState.serializer(), json))
    }
}
