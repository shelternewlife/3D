package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.atan2
import kotlin.math.sqrt

@Serializable
enum class DefenseTurretKind { LIGHT, HEAVY, ANTI_AIR }

@Serializable
enum class DefenseTurretStatus { IDLE, TRACKING, FIRING, RELOADING, NO_LINE_OF_SIGHT, DISABLED, NO_AMMO }

@Serializable
data class DefenseTurretConfig(
    val id: String,
    val name: String = "Automated Defense Turret",
    val position: Float3 = Float3(),
    val teamId: String,
    val kind: DefenseTurretKind = DefenseTurretKind.LIGHT,
    val maximumRange: Float = 120f,
    val yawRateDegrees: Float = 100f,
    val pitchRateDegrees: Float = 75f,
    val aimToleranceDegrees: Float = 3f,
    val maximumHealth: Float = 1800f
) {
    init {
        require(id.isNotBlank() && name.isNotBlank() && teamId.isNotBlank())
        require(listOf(position.x, position.y, position.z).all { it.isFinite() })
        require(maximumRange.isFinite() && maximumRange in 10f..1000f)
        require(yawRateDegrees.isFinite() && yawRateDegrees in 1f..720f)
        require(pitchRateDegrees.isFinite() && pitchRateDegrees in 1f..360f)
        require(aimToleranceDegrees.isFinite() && aimToleranceDegrees in 0.1f..20f)
        require(maximumHealth.isFinite() && maximumHealth > 0f)
    }
}

@Serializable
data class DefenseTurret(
    val id: String,
    val name: String,
    val teamId: String,
    val kind: DefenseTurretKind,
    val rootObjectId: String,
    val pivotObjectId: String,
    val barrelObjectId: String,
    val muzzleObjectId: String,
    val weaponId: String,
    val maximumRange: Float,
    val yawRateDegrees: Float,
    val pitchRateDegrees: Float,
    val aimToleranceDegrees: Float,
    val maximumHealth: Float,
    val health: Float,
    val currentTargetId: String? = null,
    val status: DefenseTurretStatus = DefenseTurretStatus.IDLE
) {
    init {
        require(id.isNotBlank() && teamId.isNotBlank() && rootObjectId.isNotBlank())
        require(pivotObjectId.isNotBlank() && barrelObjectId.isNotBlank() && muzzleObjectId.isNotBlank())
        require(weaponId.isNotBlank() && maximumHealth > 0f && health in 0f..maximumHealth)
    }
    val destroyed: Boolean get() = health <= 0f
}

@Serializable
data class DefenseTurretRuntime(
    val turret: DefenseTurret,
    val weapons: WeaponBattleState
)

data class DefenseTurretUpdate(
    val runtime: DefenseTurretRuntime,
    val events: List<WeaponEvent>,
    val targetId: String?
)

/**
 * Scene-backed defensive turrets. Geometry, rotating mount, ammunition, line-of-sight,
 * faction filtering, damage, repair and weapon simulation all use the shared game systems.
 * Weapon presets are fictional gameplay balance values, not real-world weapon specifications.
 */
object DefenseTurretSystem {
    fun install(
        scene: GameObjectScene,
        teams: TeamSystem,
        config: DefenseTurretConfig,
        initialWeapons: WeaponBattleState = WeaponBattleState()
    ): DefenseTurretRuntime {
        require(scene.all().none { it.name == config.name }) { "A turret with this scene name already exists." }
        require(teams.team(config.teamId) != null) { "Turret team does not exist." }

        val root = scene.create(GameObjectType.EMPTY_PARENT, config.name)
        root.transform = ObjectTransform(position = config.position)

        val pedestal = scene.create(GameObjectType.CYLINDER, "${config.id}-pedestal", root.id)
        pedestal.transform = ObjectTransform(position = Float3(0f, 0.55f, 0f), scale = Float3(0.8f, 0.55f, 0.8f))
        pedestal.material = MaterialComponent(Float3(0.22f, 0.25f, 0.28f), 0.25f, 0.8f)
        pedestal.collider = ColliderComponent(ColliderShape.CAPSULE, radius = 0.8f, height = 1.1f)

        val pivot = scene.create(GameObjectType.EMPTY_PARENT, "${config.id}-traverse", root.id)
        pivot.transform = ObjectTransform(position = Float3(0f, 1.1f, 0f))
        val housing = scene.create(GameObjectType.CUBE, "${config.id}-housing", pivot.id)
        housing.transform = ObjectTransform(position = Float3(0f, 0.18f, 0f), scale = Float3(0.72f, 0.42f, 0.72f))
        housing.material = MaterialComponent(Float3(0.24f, 0.29f, 0.31f), 0.3f, 0.72f)
        housing.collider = ColliderComponent(ColliderShape.BOX, radius = 0.72f, height = 0.84f)

        val barrel = scene.create(GameObjectType.CYLINDER, "${config.id}-barrel", pivot.id)
        barrel.transform = ObjectTransform(position = Float3(0f, 0.12f, 0.92f),
            rotationDegrees = Float3(90f, 0f, 0f), scale = Float3(0.16f, 0.95f, 0.16f))
        barrel.material = MaterialComponent(Float3(0.12f, 0.14f, 0.16f), 0.55f, 0.5f)
        barrel.collider = ColliderComponent(ColliderShape.CAPSULE, radius = 0.16f, height = 1.9f)

        val muzzle = scene.create(GameObjectType.EMPTY, "${config.id}-muzzle", pivot.id)
        muzzle.transform = ObjectTransform(position = Float3(0f, 0.12f, 1.9f))

        val definition = weaponDefinition(config)
        val weaponId = "${config.id}-weapon"
        val weapons = WeaponSystem.equip(initialWeapons, weaponId, muzzle.id, definition)
        teams.assign(scene, root.id, config.teamId)

        return DefenseTurretRuntime(
            DefenseTurret(config.id, config.name, config.teamId, config.kind, root.id, pivot.id,
                barrel.id, muzzle.id, weaponId, config.maximumRange, config.yawRateDegrees,
                config.pitchRateDegrees, config.aimToleranceDegrees, config.maximumHealth,
                config.maximumHealth),
            weapons
        )
    }

    /** Register a scene target in the shared combat health table so turret fire can damage it. */
    fun registerTarget(
        scene: GameObjectScene,
        runtime: DefenseTurretRuntime,
        targetId: String,
        maximumHealth: Float = 100f,
        armor: Float = 0f
    ): DefenseTurretRuntime {
        require(scene.find(targetId) != null) { "Target does not exist in the scene." }
        require(maximumHealth.isFinite() && maximumHealth > 0f)
        require(armor.isFinite() && armor >= 0f)
        val next = if (targetId in runtime.weapons.health) runtime.weapons
            else WeaponSystem.registerHealth(runtime.weapons, targetId, maximumHealth, armor)
        return runtime.copy(weapons = next)
    }

    /** Advances turret servos, faction target selection, LOS checks, firing, reload and projectiles. */
    fun update(
        scene: GameObjectScene,
        teams: TeamSystem,
        runtime: DefenseTurretRuntime,
        deltaSeconds: Float,
        maximumTargets: Int = 24
    ): DefenseTurretUpdate {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..0.25f)
        require(maximumTargets in 1..128)
        var turret = runtime.turret
        var weapons = runtime.weapons
        if (turret.destroyed || scene.find(turret.rootObjectId)?.active != true) {
            return DefenseTurretUpdate(runtime.copy(turret = turret.copy(status = DefenseTurretStatus.DISABLED)),
                emptyList(), null)
        }

        val advanced = WeaponSystem.advance(scene, weapons, deltaSeconds)
        weapons = advanced.state
        val events = advanced.events.toMutableList()
        val candidates = teams.selectTargets(scene, turret.rootObjectId, weapons.health,
            turret.maximumRange, maximumTargets)
        val candidate = candidates.firstOrNull()
        if (candidate == null) {
            turret = turret.copy(currentTargetId = null, status = if (weapons.weapons[turret.weaponId]?.reserveAmmo == 0 &&
                weapons.weapons[turret.weaponId]?.magazineAmmo == 0) DefenseTurretStatus.NO_AMMO else DefenseTurretStatus.IDLE)
            return DefenseTurretUpdate(DefenseTurretRuntime(turret, weapons), events, null)
        }

        val direction = WeaponSystem.directionToTarget(scene, weapons, turret.weaponId, candidate.objectId)
        if (direction == null) {
            turret = turret.copy(currentTargetId = candidate.objectId, status = DefenseTurretStatus.TRACKING)
            return DefenseTurretUpdate(DefenseTurretRuntime(turret, weapons), events, candidate.objectId)
        }

        val horizontal = sqrt(direction.x * direction.x + direction.z * direction.z)
        val desiredYaw = Math.toDegrees(atan2(direction.x.toDouble(), direction.z.toDouble())).toFloat()
        val desiredPitch = Math.toDegrees(atan2(direction.y.toDouble(), horizontal.toDouble())).toFloat()
        val pivot = scene.find(turret.pivotObjectId) ?: error("Turret traverse pivot is missing.")
        val current = pivot.transform.rotationDegrees
        val yawError = normalizeAngle(desiredYaw - current.y)
        val pitchError = desiredPitch - current.x
        val nextYaw = current.y + yawError.coerceIn(-turret.yawRateDegrees * deltaSeconds, turret.yawRateDegrees * deltaSeconds)
        val nextPitch = current.x + pitchError.coerceIn(-turret.pitchRateDegrees * deltaSeconds, turret.pitchRateDegrees * deltaSeconds)
        pivot.transform = pivot.transform.copy(rotationDegrees = current.copy(x = nextPitch, y = nextYaw))

        val aligned = kotlin.math.abs(normalizeAngle(desiredYaw - nextYaw)) <= turret.aimToleranceDegrees &&
            kotlin.math.abs(desiredPitch - nextPitch) <= turret.aimToleranceDegrees
        if (!aligned) {
            turret = turret.copy(currentTargetId = candidate.objectId, status = DefenseTurretStatus.TRACKING)
            return DefenseTurretUpdate(DefenseTurretRuntime(turret, weapons), events, candidate.objectId)
        }

        if (!WeaponSystem.canHitTarget(scene, weapons, turret.weaponId, candidate.objectId)) {
            turret = turret.copy(currentTargetId = candidate.objectId, status = DefenseTurretStatus.NO_LINE_OF_SIGHT)
            return DefenseTurretUpdate(DefenseTurretRuntime(turret, weapons), events, candidate.objectId)
        }

        val weapon = weapons.weapons[turret.weaponId] ?: error("Turret weapon instance is missing.")
        if (weapon.magazineAmmo == 0) {
            if (weapon.reserveAmmo > 0 && weapon.reloadRemainingSeconds <= 0f) {
                val reload = WeaponSystem.reload(weapons, turret.weaponId)
                weapons = reload.state
                events += reload.events
                turret = turret.copy(currentTargetId = candidate.objectId, status = DefenseTurretStatus.RELOADING)
            } else {
                turret = turret.copy(currentTargetId = candidate.objectId, status = DefenseTurretStatus.NO_AMMO)
            }
        } else if (weapon.reloadRemainingSeconds > 0f) {
            turret = turret.copy(currentTargetId = candidate.objectId, status = DefenseTurretStatus.RELOADING)
        } else if (weapon.cooldownSeconds <= 0f) {
            val shot = WeaponSystem.fire(scene, weapons, turret.weaponId, direction)
            weapons = shot.state
            events += shot.events
            turret = turret.copy(currentTargetId = candidate.objectId,
                status = if (shot.events.any { it.type == WeaponEventType.FIRED }) DefenseTurretStatus.FIRING
                    else DefenseTurretStatus.TRACKING)
        } else {
            turret = turret.copy(currentTargetId = candidate.objectId, status = DefenseTurretStatus.TRACKING)
        }
        return DefenseTurretUpdate(DefenseTurretRuntime(turret, weapons), events, candidate.objectId)
    }

    fun applyDamage(scene: GameObjectScene, runtime: DefenseTurretRuntime, damage: Float): DefenseTurretRuntime {
        require(damage.isFinite() && damage >= 0f)
        val turret = runtime.turret
        if (turret.destroyed || damage == 0f) return runtime
        val health = (turret.health - damage).coerceAtLeast(0f)
        if (health == 0f) {
            scene.subtree(turret.rootObjectId).forEach { part ->
                scene.find(part.id)?.active = false
                scene.find(part.id)?.collider = scene.find(part.id)?.collider?.copy(enabled = false)
            }
        }
        return runtime.copy(turret = turret.copy(health = health,
            currentTargetId = if (health == 0f) null else turret.currentTargetId,
            status = if (health == 0f) DefenseTurretStatus.DISABLED else turret.status))
    }

    fun repair(scene: GameObjectScene, runtime: DefenseTurretRuntime, amount: Float): DefenseTurretRuntime {
        require(amount.isFinite() && amount >= 0f)
        val turret = runtime.turret
        if (amount == 0f || turret.health >= turret.maximumHealth) return runtime
        val health = (turret.health + amount).coerceAtMost(turret.maximumHealth)
        scene.subtree(turret.rootObjectId).forEach { part ->
            scene.find(part.id)?.let { obj ->
                obj.active = true
                obj.collider = obj.collider?.copy(enabled = true)
            }
        }
        return runtime.copy(turret = turret.copy(health = health,
            status = if (health > 0f) DefenseTurretStatus.IDLE else DefenseTurretStatus.DISABLED))
    }

    fun remove(scene: GameObjectScene, runtime: DefenseTurretRuntime): Boolean =
        scene.remove(runtime.turret.rootObjectId)

    private fun weaponDefinition(config: DefenseTurretConfig): WeaponDefinition = when (config.kind) {
        DefenseTurretKind.LIGHT -> WeaponDefinition("defense-light", "Light defense emitter",
            WeaponClass.SUPPORT, 14f, config.maximumRange, 5f, 60, 240, 3.2f,
            WeaponFireMode.AUTOMATIC, spreadDegrees = 0.8f, recoil = 0.12f)
        DefenseTurretKind.HEAVY -> WeaponDefinition("defense-heavy", "Heavy defense cannon",
            WeaponClass.SUPPORT, 42f, config.maximumRange, 1.6f, 18, 72, 4.5f,
            WeaponFireMode.AUTOMATIC, spreadDegrees = 0.35f, recoil = 0.5f)
        DefenseTurretKind.ANTI_AIR -> WeaponDefinition("defense-air", "Anti-air defense system",
            WeaponClass.ENERGY, 28f, config.maximumRange, 3.5f, 32, 128, 3.8f,
            WeaponFireMode.AUTOMATIC, projectileSpeed = 110f, projectileLifetime = 1.8f,
            projectileRadius = 0.12f, spreadDegrees = 0.5f)
    }

    private fun normalizeAngle(value: Float): Float {
        var angle = value % 360f
        if (angle > 180f) angle -= 360f
        if (angle < -180f) angle += 360f
        return angle
    }
}
