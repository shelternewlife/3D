package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable
data class DefenseShieldConfig(
    val id: String,
    val maximumEnergy: Float = 500f,
    val rechargePerSecond: Float = 24f,
    val rechargeDelaySeconds: Float = 3f,
    val breakCooldownSeconds: Float = 6f,
    val kineticResistance: Float = 1f,
    val energyResistance: Float = 1.15f,
    val explosiveResistance: Float = 0.75f,
    val meleeResistance: Float = 0.25f
) {
    init {
        require(id.isNotBlank())
        require(maximumEnergy.isFinite() && maximumEnergy > 0f)
        require(rechargePerSecond.isFinite() && rechargePerSecond >= 0f)
        require(rechargeDelaySeconds.isFinite() && rechargeDelaySeconds >= 0f)
        require(breakCooldownSeconds.isFinite() && breakCooldownSeconds >= 0f)
        require(listOf(kineticResistance, energyResistance, explosiveResistance, meleeResistance)
            .all { it.isFinite() && it in 0f..3f })
    }
}

@Serializable
data class DefenseShieldState(
    val targetId: String,
    val shieldId: String,
    val rootObjectId: String,
    val emitterObjectId: String,
    val maximumEnergy: Float,
    val energy: Float,
    val rechargePerSecond: Float,
    val rechargeDelaySeconds: Float,
    val breakCooldownSeconds: Float,
    val kineticResistance: Float,
    val energyResistance: Float,
    val explosiveResistance: Float,
    val meleeResistance: Float,
    val timeSinceHit: Float = Float.MAX_VALUE,
    val cooldownRemaining: Float = 0f,
    val enabled: Boolean = true
) {
    init {
        require(targetId.isNotBlank() && shieldId.isNotBlank())
        require(maximumEnergy.isFinite() && maximumEnergy > 0f)
        require(energy.isFinite() && energy in 0f..maximumEnergy)
        require(rechargePerSecond.isFinite() && rechargePerSecond >= 0f)
        require(timeSinceHit >= 0f && !timeSinceHit.isNaN())
        require(cooldownRemaining.isFinite() && cooldownRemaining >= 0f)
    }
    val active: Boolean get() = enabled && energy > 0f && cooldownRemaining <= 0f
}

data class ShieldAbsorption(val state: DefenseShieldState?, val absorbedDamage: Float, val remainingDamage: Float)

/** Gameplay shield layer: absorbs incoming weapon damage before armor and health. */
object ShieldSystem {
    fun install(
        scene: GameObjectScene,
        targetId: String,
        config: DefenseShieldConfig,
        battle: WeaponBattleState
    ): WeaponBattleState {
        require(scene.find(targetId) != null) { "Shield target does not exist in the scene." }
        require(targetId !in battle.shields) { "Target already has a shield." }
        val root = scene.create(GameObjectType.EMPTY_PARENT, "${config.id}-shield", targetId)
        val emitter = scene.create(GameObjectType.LIGHT, "${config.id}-shield-emitter", root.id)
        emitter.light = LightComponent(kind = "POINT", color = Float3(0.1f, 0.55f, 1f),
            intensity = 2f, range = 8f, enabled = true)
        val state = DefenseShieldState(targetId, config.id, root.id, emitter.id,
            config.maximumEnergy, config.maximumEnergy, config.rechargePerSecond,
            config.rechargeDelaySeconds, config.breakCooldownSeconds, config.kineticResistance,
            config.energyResistance, config.explosiveResistance, config.meleeResistance)
        syncVisual(scene, state)
        return battle.copy(shields = battle.shields + (targetId to state))
    }

    fun absorb(shield: DefenseShieldState?, incomingDamage: Float, damageType: WeaponDamageType): ShieldAbsorption {
        require(incomingDamage.isFinite() && incomingDamage >= 0f)
        if (shield == null || !shield.active || incomingDamage == 0f)
            return ShieldAbsorption(shield, 0f, incomingDamage)
        val resistance = when (damageType) {
            WeaponDamageType.KINETIC -> shield.kineticResistance
            WeaponDamageType.ENERGY -> shield.energyResistance
            WeaponDamageType.EXPLOSIVE -> shield.explosiveResistance
            WeaponDamageType.MELEE -> shield.meleeResistance
        }
        if (resistance <= 0f) return ShieldAbsorption(shield, 0f, incomingDamage)
        val absorbed = minOf(shield.energy, incomingDamage * resistance)
        val remaining = (incomingDamage - absorbed / resistance).coerceAtLeast(0f)
        val energy = (shield.energy - absorbed).coerceAtLeast(0f)
        val next = shield.copy(energy = energy, timeSinceHit = 0f,
            cooldownRemaining = if (energy <= 0f) shield.breakCooldownSeconds else shield.cooldownRemaining)
        return ShieldAbsorption(next, absorbed, remaining)
    }

    fun advance(scene: GameObjectScene, battle: WeaponBattleState, deltaSeconds: Float): WeaponBattleState {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..1f)
        val next = battle.shields.mapValues { (_, shield) ->
            val cooldown = (shield.cooldownRemaining - deltaSeconds).coerceAtLeast(0f)
            val sinceHit = shield.timeSinceHit + deltaSeconds
            val canRecharge = shield.enabled && cooldown <= 0f && sinceHit >= shield.rechargeDelaySeconds
            val energy = if (canRecharge) (shield.energy + shield.rechargePerSecond * deltaSeconds)
                .coerceAtMost(shield.maximumEnergy) else shield.energy
            shield.copy(energy = energy, cooldownRemaining = cooldown, timeSinceHit = sinceHit)
                .also { syncVisual(scene, it) }
        }
        return battle.copy(shields = next)
    }

    fun setEnabled(scene: GameObjectScene, battle: WeaponBattleState, targetId: String, enabled: Boolean): WeaponBattleState {
        val shield = battle.shields[targetId] ?: error("Target has no installed shield.")
        val updated = shield.copy(enabled = enabled)
        syncVisual(scene, updated)
        return battle.copy(shields = battle.shields + (targetId to updated))
    }

    fun repair(scene: GameObjectScene, battle: WeaponBattleState, targetId: String, energy: Float): WeaponBattleState {
        require(energy.isFinite() && energy > 0f)
        val shield = battle.shields[targetId] ?: error("Target has no installed shield.")
        val updated = shield.copy(energy = (shield.energy + energy).coerceAtMost(shield.maximumEnergy),
            cooldownRemaining = 0f, timeSinceHit = shield.rechargeDelaySeconds)
        syncVisual(scene, updated)
        return battle.copy(shields = battle.shields + (targetId to updated))
    }

    fun syncVisual(scene: GameObjectScene, shield: DefenseShieldState) {
        val emitter = scene.find(shield.emitterObjectId) ?: return
        val fraction = (shield.energy / shield.maximumEnergy).coerceIn(0f, 1f)
        val light = emitter.light ?: LightComponent()
        emitter.light = light.copy(
            color = if (!shield.enabled || fraction <= 0f) Float3(1f, 0.05f, 0.02f)
                else Float3(0.1f, 0.35f + 0.55f * fraction, 1f),
            intensity = if (shield.active) 1f + 5f * fraction else 0.15f,
            enabled = shield.enabled
        )
        scene.find(shield.rootObjectId)?.active = shield.enabled
    }
}
