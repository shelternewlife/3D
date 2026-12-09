package com.devimpact.gamestudio.core

import java.io.File
import java.util.UUID
import kotlin.math.sqrt
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.PI
import kotlin.random.Random
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

/**
 * Data-driven, game-balanced weapon simulation. Values are gameplay units, not real-world
 * weapon specifications. A battle state is independent from rendering and can be saved.
 */
@Serializable
enum class WeaponClass { SIDEARM, SUBMACHINE, RIFLE, SHOTGUN, MARKSMAN, SNIPER, SUPPORT, LAUNCHER, ENERGY, MELEE, SPECIAL }
@Serializable
enum class WeaponFireMode { SINGLE, BURST, AUTOMATIC }
@Serializable
enum class WeaponDamageType { KINETIC, ENERGY, EXPLOSIVE, MELEE }
@Serializable
enum class WeaponEventType { FIRED, HIT, RELOADING, RELOADED, EMPTY, BLOCKED, DESTROYED }

@Serializable
data class WeaponDefinition(
    val id: String, val displayName: String, val weaponClass: WeaponClass,
    val damage: Float, val maximumRange: Float, val shotsPerSecond: Float,
    val magazineCapacity: Int, val reserveCapacity: Int, val reloadSeconds: Float,
    val fireMode: WeaponFireMode = WeaponFireMode.SINGLE, val burstSize: Int = 3,
    val damageType: WeaponDamageType = WeaponDamageType.KINETIC,
    val projectileSpeed: Float = 0f, val projectileLifetime: Float = 0f,
    val projectileRadius: Float = 0.08f, val spreadDegrees: Float = 0f,
    val pelletCount: Int = 1, val splashRadius: Float = 0f,
    val armorPiercing: Float = 0f, val recoil: Float = 0.1f
) {
    init {
        require(id.isNotBlank() && displayName.isNotBlank())
        require(damage.isFinite() && damage in 0.1f..10000f)
        require(maximumRange.isFinite() && maximumRange in 0.1f..100000f)
        require(shotsPerSecond.isFinite() && shotsPerSecond in 0.05f..100f)
        require(magazineCapacity in 1..10000 && reserveCapacity in 0..100000)
        require(reloadSeconds.isFinite() && reloadSeconds in 0.05f..120f)
        require(burstSize in 2..20)
        require(projectileSpeed.isFinite() && projectileSpeed in 0f..10000f)
        require(projectileLifetime.isFinite() && projectileLifetime in 0f..600f)
        require(projectileRadius.isFinite() && projectileRadius in 0.001f..100f)
        require(spreadDegrees.isFinite() && spreadDegrees in 0f..45f)
        require(pelletCount in 1..64)
        require(splashRadius.isFinite() && splashRadius in 0f..1000f)
        require(armorPiercing.isFinite() && armorPiercing in 0f..1f)
        require(recoil.isFinite() && recoil in 0f..10f)
        require((projectileSpeed == 0f) == (projectileLifetime == 0f)) {
            "Projectile speed and lifetime must either both be zero (instant hit) or both be positive."
        }
    }
}

/** Fictional gameplay archetypes. Projects can register their own balance presets. */
object WeaponCatalog {
    private val definitions = listOf(
        WeaponDefinition("sidearm", "Sidearm", WeaponClass.SIDEARM, 24f, 90f, 3.2f, 12, 72, 1.25f),
        WeaponDefinition("smg", "Compact automatic", WeaponClass.SUBMACHINE, 15f, 75f, 11f, 30, 180, 1.8f, WeaponFireMode.AUTOMATIC, spreadDegrees = 2.2f, recoil = 0.22f),
        WeaponDefinition("rifle", "Service rifle", WeaponClass.RIFLE, 23f, 160f, 8f, 30, 180, 2f, WeaponFireMode.AUTOMATIC, spreadDegrees = 1.1f, recoil = 0.3f),
        WeaponDefinition("shotgun", "Scatter blaster", WeaponClass.SHOTGUN, 9f, 38f, 1.1f, 8, 48, 2.4f, pelletCount = 8, spreadDegrees = 7f, recoil = 0.8f),
        WeaponDefinition("marksman", "Precision rifle", WeaponClass.MARKSMAN, 58f, 240f, 1.6f, 10, 60, 2.2f, spreadDegrees = 0.25f, recoil = 0.55f),
        WeaponDefinition("sniper", "Long-range precision", WeaponClass.SNIPER, 95f, 500f, 0.7f, 5, 30, 2.8f, spreadDegrees = 0.05f, recoil = 1.1f),
        WeaponDefinition("support", "Support blaster", WeaponClass.SUPPORT, 18f, 130f, 12f, 80, 320, 4.5f, WeaponFireMode.AUTOMATIC, spreadDegrees = 2.8f, recoil = 0.42f),
        WeaponDefinition("launcher", "Arc launcher", WeaponClass.LAUNCHER, 110f, 220f, 0.55f, 1, 8, 3.1f, damageType = WeaponDamageType.EXPLOSIVE, projectileSpeed = 42f, projectileLifetime = 5f, projectileRadius = 0.22f, splashRadius = 5f, recoil = 1.4f),
        WeaponDefinition("energy", "Pulse emitter", WeaponClass.ENERGY, 32f, 125f, 5f, 24, 144, 1.9f, damageType = WeaponDamageType.ENERGY, projectileSpeed = 95f, projectileLifetime = 2f, projectileRadius = 0.12f, recoil = 0.08f),
        WeaponDefinition("melee", "Training blade", WeaponClass.MELEE, 42f, 2.8f, 1.5f, 1, 0, 0.7f, damageType = WeaponDamageType.MELEE)
    ).associateBy { it.id }
    fun all(): List<WeaponDefinition> = definitions.values.sortedBy { it.id }
    fun find(id: String): WeaponDefinition? = definitions[id]
}

@Serializable
enum class BodyRegion { HEAD, TORSO, PELVIS, LEFT_ARM, RIGHT_ARM, LEFT_LEG, RIGHT_LEG }

@Serializable
data class WeaponHealth(val maximum: Float = 100f, val current: Float = maximum, val armor: Float = 0f, val eliminated: Boolean = false,
    val regionHealth: Map<BodyRegion, Float> = emptyMap()) {
    init {
        require(maximum.isFinite() && maximum in 0.1f..1000000f)
        require(current.isFinite() && current in 0f..maximum)
        require(armor.isFinite() && armor in 0f..1000000f)
        require(regionHealth.values.all { it.isFinite() && it >= 0f && it <= maximum })
        require(eliminated == (current <= 0f))
    }
}

@Serializable
data class WeaponProjectile(
    val id: String = UUID.randomUUID().toString(), val ownerId: String,
    val position: Float3, val velocity: Float3, val remainingSeconds: Float,
    val radius: Float, val damage: Float, val damageType: WeaponDamageType,
    val splashRadius: Float, val armorPiercing: Float
) {
    init {
        require(ownerId.isNotBlank())
        require(listOf(position.x, position.y, position.z, velocity.x, velocity.y, velocity.z).all { it.isFinite() })
        require(remainingSeconds.isFinite() && remainingSeconds > 0f)
        require(radius.isFinite() && radius > 0f && damage.isFinite() && damage > 0f)
        require(splashRadius.isFinite() && splashRadius >= 0f && armorPiercing.isFinite() && armorPiercing in 0f..1f)
    }
}

@Serializable
data class WeaponInstance(
    val id: String, val ownerId: String, val definition: WeaponDefinition,
    val magazineAmmo: Int, val reserveAmmo: Int, val cooldownSeconds: Float = 0f,
    val reloadRemainingSeconds: Float = 0f, val triggerHeld: Boolean = false,
    val aimDirection: Float3 = Float3(0f, 0f, 1f), val burstRemaining: Int = 0
) {
    init {
        require(id.isNotBlank() && ownerId.isNotBlank())
        require(magazineAmmo in 0..definition.magazineCapacity && reserveAmmo in 0..definition.reserveCapacity)
        require(cooldownSeconds.isFinite() && cooldownSeconds >= 0f)
        require(reloadRemainingSeconds.isFinite() && reloadRemainingSeconds >= 0f)
        require(listOf(aimDirection.x, aimDirection.y, aimDirection.z).all { it.isFinite() })
        require(burstRemaining in 0..definition.burstSize)
    }
}

@Serializable
data class WeaponBattleState(
    val weapons: Map<String, WeaponInstance> = emptyMap(),
    val health: Map<String, WeaponHealth> = emptyMap(),
    val projectiles: List<WeaponProjectile> = emptyList(),
    val sequence: Long = 0L,
    val shields: Map<String, DefenseShieldState> = emptyMap()
) {
    init {
        require(sequence >= 0L)
        require(weapons.size <= 10000 && health.size <= 100000 && projectiles.size <= 100000)
        require(weapons.all { it.key == it.value.id })
        require(shields.size <= 100000 && shields.all { it.key == it.value.targetId })
    }
}

@Serializable
data class WeaponEvent(
    val type: WeaponEventType, val weaponId: String? = null,
    val sourceId: String? = null, val targetId: String? = null,
    val amount: Float = 0f, val position: Float3? = null, val direction: Float3? = null,
    val bodyRegion: BodyRegion? = null, val message: String = ""
)
data class WeaponOperation(val state: WeaponBattleState, val events: List<WeaponEvent> = emptyList()) {
    /** Ready-to-consume particles, audio cues and recoil generated from this operation's events. */
    val feedback: WeaponFeedbackFrame get() = WeaponFeedbackSystem.fromEvents(events)
}

/** Deterministic game-combat simulation: hitscan, projectiles, armor, health, reload and events. */
object WeaponSystem {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = false }

    fun registerHealth(state: WeaponBattleState, objectId: String, maximum: Float = 100f, armor: Float = 0f): WeaponBattleState {
        require(objectId.isNotBlank())
        return state.copy(health = state.health + (objectId to WeaponHealth(maximum, maximum, armor,
            regionHealth = BodyRegion.values().associateWith { maximum })))
    }

    fun equip(state: WeaponBattleState, weaponId: String, ownerId: String, definition: WeaponDefinition,
              reserveAmmo: Int = definition.reserveCapacity): WeaponBattleState {
        require(weaponId.isNotBlank() && ownerId.isNotBlank())
        require(reserveAmmo in 0..definition.reserveCapacity)
        val instance = WeaponInstance(weaponId, ownerId, definition, definition.magazineCapacity, reserveAmmo)
        return state.copy(weapons = state.weapons + (weaponId to instance))
    }

    /** Scene-aware reload entry point: ammo timing and the attached character's hand animation start together. */
    fun reload(scene: GameObjectScene, state: WeaponBattleState, weaponId: String): WeaponOperation =
        scene.reloadWeapon(state,weaponId)

    fun reload(state: WeaponBattleState, weaponId: String): WeaponOperation {
        val weapon = state.weapons[weaponId] ?: error("Weapon instance does not exist.")
        if (weapon.reloadRemainingSeconds > 0f || weapon.magazineAmmo == weapon.definition.magazineCapacity || weapon.reserveAmmo == 0)
            return WeaponOperation(state)
        val next = weapon.copy(reloadRemainingSeconds = weapon.definition.reloadSeconds, triggerHeld = false, burstRemaining = 0)
        return WeaponOperation(state.copy(weapons = state.weapons + (weaponId to next)),
            listOf(WeaponEvent(WeaponEventType.RELOADING, weaponId, weapon.ownerId, amount = weapon.definition.reloadSeconds)))
    }

    fun setTrigger(state: WeaponBattleState, weaponId: String, held: Boolean, aimDirection: Float3): WeaponBattleState {
        val weapon = state.weapons[weaponId] ?: error("Weapon instance does not exist.")
        val normalized = normalize(aimDirection) ?: error("Aim direction must be a non-zero finite vector.")
        val pressed = held && !weapon.triggerHeld
        val burst = when {
            !held -> 0
            pressed && weapon.definition.fireMode == WeaponFireMode.BURST -> weapon.definition.burstSize
            pressed && weapon.definition.fireMode == WeaponFireMode.SINGLE -> 1
            else -> weapon.burstRemaining
        }
        return state.copy(weapons = state.weapons + (weaponId to weapon.copy(triggerHeld = held, aimDirection = normalized, burstRemaining = burst)))
    }

    fun fire(scene: GameObjectScene, state: WeaponBattleState, weaponId: String, aimDirection: Float3): WeaponOperation {
        val weapon = state.weapons[weaponId] ?: error("Weapon instance does not exist.")
        val normalized = normalize(aimDirection) ?: error("Aim direction must be a non-zero finite vector.")
        return discharge(scene, state, weapon.copy(aimDirection = normalized), weaponId)
    }

    fun advance(scene: GameObjectScene, state: WeaponBattleState, deltaSeconds: Float): WeaponOperation {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..0.25f)
        var next = state
        val events = mutableListOf<WeaponEvent>()
        next.weapons.values.toList().forEach { original ->
            var weapon = next.weapons[original.id] ?: return@forEach
            if (weapon.reloadRemainingSeconds > 0f) {
                val remaining = (weapon.reloadRemainingSeconds - deltaSeconds).coerceAtLeast(0f)
                if (remaining == 0f) {
                    val loaded = minOf(weapon.definition.magazineCapacity - weapon.magazineAmmo, weapon.reserveAmmo)
                    weapon = weapon.copy(magazineAmmo = weapon.magazineAmmo + loaded, reserveAmmo = weapon.reserveAmmo - loaded, reloadRemainingSeconds = 0f)
                    events += WeaponEvent(WeaponEventType.RELOADED, weapon.id, weapon.ownerId, amount = loaded.toFloat())
                } else weapon = weapon.copy(reloadRemainingSeconds = remaining)
                next = next.copy(weapons = next.weapons + (weapon.id to weapon))
            } else {
                weapon = weapon.copy(cooldownSeconds = (weapon.cooldownSeconds - deltaSeconds).coerceAtLeast(0f))
                next = next.copy(weapons = next.weapons + (weapon.id to weapon))
                val shouldFire = weapon.cooldownSeconds <= 0f && when (weapon.definition.fireMode) {
                    WeaponFireMode.SINGLE, WeaponFireMode.BURST -> weapon.burstRemaining > 0
                    WeaponFireMode.AUTOMATIC -> weapon.triggerHeld
                }
                if (shouldFire) {
                    val operation = discharge(scene, next, weapon, weapon.id)
                    next = operation.state
                    events += operation.events
                }
            }
        }

        val survivors = mutableListOf<WeaponProjectile>()
        next.projectiles.forEach { projectile ->
            val travel = length(projectile.velocity) * deltaSeconds
            val direction = normalize(projectile.velocity)
            val hit = direction?.let { raycast(scene, next, projectile.ownerId, projectile.position, it, travel + projectile.radius) }
            if (hit != null) {
                val impact = applyImpact(scene, next, projectile.ownerId, hit.first, hit.second, projectile.damage,
                    projectile.damageType, projectile.armorPiercing, projectile.splashRadius)
                next = impact.first
                events += impact.second
            } else if (projectile.remainingSeconds > deltaSeconds) {
                val moved = if (direction == null) projectile.position else add(projectile.position, scale(direction, travel))
                survivors += projectile.copy(position = moved, remainingSeconds = projectile.remainingSeconds - deltaSeconds)
            }
        }
        next = next.copy(projectiles = survivors)
        return WeaponOperation(next, events)
    }

    /** Direction from a weapon's actual muzzle to a target's world-space origin. */
    fun directionToTarget(
        scene: GameObjectScene, state: WeaponBattleState, weaponId: String, targetId: String,
        leadSeconds: Float = 0f
    ): Float3? {
        require(leadSeconds.isFinite() && leadSeconds in 0f..10f)
        val weapon = state.weapons[weaponId] ?: return null
        val target = scene.find(targetId) ?: return null
        val origin = worldPosition(scene, weapon.ownerId) ?: return null
        val velocity = target.vehicle?.state?.velocity ?: target.rigidBody?.linearVelocity ?: Float3()
        val predicted = Float3(
            target.transform.position.x + velocity.x * leadSeconds,
            target.transform.position.y + velocity.y * leadSeconds,
            target.transform.position.z + velocity.z * leadSeconds
        )
        val offset = subtract(predicted, origin)
        val distance = length(offset)
        if (!distance.isFinite() || distance <= 0.001f || distance > weapon.definition.maximumRange) return null
        return normalize(offset)
    }

    /** Returns true only when the requested registered target is the first collider hit by this weapon. */
    fun canHitTarget(scene: GameObjectScene, state: WeaponBattleState, weaponId: String, targetId: String): Boolean {
        val weapon = state.weapons[weaponId] ?: return false
        val target = scene.find(targetId) ?: return false
        val origin = worldPosition(scene, weapon.ownerId) ?: return false
        val direction = directionToTarget(scene, state, weaponId, targetId) ?: return false
        val distance = length(subtract(target.transform.position, origin))
        return raycast(scene, state, weapon.ownerId, origin, direction, distance + 0.5f)?.first == targetId
    }

    fun save(state: WeaponBattleState, file: File) {
        file.parentFile?.mkdirs()
        val temporary = File(file.parentFile ?: File("."), file.name + ".tmp")
        temporary.writeText(json.encodeToString(state), Charsets.UTF_8)
        if (!temporary.renameTo(file)) { temporary.copyTo(file, overwrite = true); temporary.delete() }
    }

    fun load(file: File): WeaponBattleState = json.decodeFromString(file.readText(Charsets.UTF_8))

    /** Resolves parented hardpoint anchors into world-space muzzle positions. */
    private fun worldPosition(scene: GameObjectScene, objectId: String): Float3? {
        var current = scene.find(objectId) ?: return null
        var position = current.transform.position
        var parentId = current.parentId
        val visited = mutableSetOf(current.id)
        while (parentId != null) {
            if (!visited.add(parentId)) return null
            current = scene.find(parentId) ?: return null
            val rx = Math.toRadians(current.transform.rotationDegrees.x.toDouble())
            val ry = Math.toRadians(current.transform.rotationDegrees.y.toDouble())
            val rz = Math.toRadians(current.transform.rotationDegrees.z.toDouble())
            val cx = kotlin.math.cos(rx).toFloat(); val sx = kotlin.math.sin(rx).toFloat()
            val cy = kotlin.math.cos(ry).toFloat(); val sy = kotlin.math.sin(ry).toFloat()
            val cz = kotlin.math.cos(rz).toFloat(); val sz = kotlin.math.sin(rz).toFloat()
            val x1 = position.x
            val y1 = position.y * cx - position.z * sx
            val z1 = position.y * sx + position.z * cx
            val x2 = x1 * cy + z1 * sy
            val y2 = y1
            val z2 = -x1 * sy + z1 * cy
            val rotated = Float3(x2 * cz - y2 * sz, x2 * sz + y2 * cz, z2)
            position = Float3(rotated.x + current.transform.position.x,
                rotated.y + current.transform.position.y, rotated.z + current.transform.position.z)
            parentId = current.parentId
        }
        return position
    }

    private fun discharge(scene: GameObjectScene, state: WeaponBattleState, current: WeaponInstance, key: String): WeaponOperation {
        val weapon = current
        if (weapon.reloadRemainingSeconds > 0f || weapon.cooldownSeconds > 0f) return WeaponOperation(state)
        if (weapon.magazineAmmo <= 0)
            return WeaponOperation(state, listOf(WeaponEvent(WeaponEventType.EMPTY, weapon.id, weapon.ownerId, message = "Magazine empty")))
        val muzzle = worldPosition(scene, weapon.ownerId) ?: error("Weapon owner is not in the scene.")
        val definition = weapon.definition
        val updatedWeapon = weapon.copy(
            magazineAmmo = weapon.magazineAmmo - 1,
            cooldownSeconds = 1f / definition.shotsPerSecond,
            burstRemaining = (weapon.burstRemaining - 1).coerceAtLeast(0)
        )
        var next = state.copy(weapons = state.weapons + (weapon.id to updatedWeapon), sequence = state.sequence + 1L)
        val shotDirections = calculateShotDirections(
            weapon.aimDirection, definition.spreadDegrees, definition.pelletCount,
            (weapon.id.hashCode().toLong() shl 32) xor state.sequence
        )
        val events = mutableListOf(WeaponEvent(WeaponEventType.FIRED, weapon.id, weapon.ownerId, amount = definition.recoil, position = muzzle, direction = shotDirections.first()))
        if (definition.projectileSpeed > 0f) {
            val projectiles = shotDirections.map { shotDirection ->
                WeaponProjectile(
                    ownerId = weapon.ownerId, position = muzzle, velocity = scale(shotDirection, definition.projectileSpeed),
                    remainingSeconds = definition.projectileLifetime, radius = definition.projectileRadius,
                    damage = definition.damage, damageType = definition.damageType,
                    splashRadius = definition.splashRadius, armorPiercing = definition.armorPiercing
                )
            }
            next = next.copy(projectiles = next.projectiles + projectiles)
        } else shotDirections.forEach { shotDirection ->
            val hit = raycast(scene, next, weapon.ownerId, muzzle, shotDirection, definition.maximumRange)
            if (hit != null) {
                val impact = applyImpact(scene, next, weapon.ownerId, hit.first, hit.second, definition.damage,
                    definition.damageType, definition.armorPiercing, definition.splashRadius)
                next = impact.first
                events += impact.second
            }
        }
        return WeaponOperation(next, events)
    }

    private fun raycast(scene: GameObjectScene, state: WeaponBattleState, ownerId: String, origin: Float3,
                        direction: Float3, maximumDistance: Float): Pair<String, Float3>? {
        var closestDistance = maximumDistance
        var closest: Pair<String, Float3>? = null
        val ownerHierarchy = mutableSetOf(ownerId)
        var ownerParent = scene.find(ownerId)?.parentId
        while (ownerParent != null && ownerHierarchy.add(ownerParent)) {
            ownerParent = scene.find(ownerParent)?.parentId
        }
        scene.all().forEach { target ->
            if (!target.active || target.id in ownerHierarchy || target.id !in state.health || state.health[target.id]?.eliminated == true) return@forEach
            val collider = target.collider?.takeIf { it.enabled && !it.isTrigger }
            val radius = collider?.let {
                when (it.shape) {
                    ColliderShape.SPHERE -> it.radius * maxScale(target.transform.scale)
                    ColliderShape.CAPSULE -> sqrt(it.radius * it.radius + it.height * it.height * 0.25f) * maxScale(target.transform.scale)
                    ColliderShape.BOX -> sqrt(0.25f * (target.transform.scale.x * target.transform.scale.x +
                        target.transform.scale.y * target.transform.scale.y + target.transform.scale.z * target.transform.scale.z))
                }
            } ?: 0.5f * maxScale(target.transform.scale)
            val offset = subtract(target.transform.position, origin)
            val along = dot(offset, direction)
            if (along < 0f || along > closestDistance) return@forEach
            val perpendicularSquared = dot(offset, offset) - along * along
            if (perpendicularSquared > radius * radius) return@forEach
            val entry = (along - sqrt((radius * radius - perpendicularSquared).coerceAtLeast(0f))).coerceAtLeast(0f)
            if (entry <= closestDistance) {
                closestDistance = entry
                closest = target.id to add(origin, scale(direction, entry))
            }
        }
        return closest
    }

    private fun applyImpact(scene: GameObjectScene, state: WeaponBattleState, sourceId: String, targetId: String,
                            position: Float3, damage: Float, damageType: WeaponDamageType,
                            armorPiercing: Float, splashRadius: Float): Pair<WeaponBattleState, List<WeaponEvent>> {
        var next = state
        val events = mutableListOf<WeaponEvent>()
        val targets = if (splashRadius > 0f) {
            state.health.keys.mapNotNull { id ->
                val health = state.health[id] ?: return@mapNotNull null
                if (health.eliminated) return@mapNotNull null
                val targetPosition = scene.find(id)?.transform?.position ?: return@mapNotNull null
                val distance = length(subtract(targetPosition, position))
                if (distance <= splashRadius) id to (1f - 0.65f * distance / splashRadius).coerceAtLeast(0.1f) else null
            }.ifEmpty { listOf(targetId to 1f) }
        } else listOf(targetId to 1f)
        targets.forEach { (id, falloff) ->
            val health = next.health[id] ?: return@forEach
            if (health.eliminated) return@forEach
            val target = scene.find(id)
            val region = target?.let { resolveBodyRegion(it, position) } ?: BodyRegion.TORSO
            val multiplier = when (region) {
                BodyRegion.HEAD -> 2.0f
                BodyRegion.TORSO -> 1.0f
                BodyRegion.PELVIS -> 1.1f
                BodyRegion.LEFT_ARM, BodyRegion.RIGHT_ARM -> 0.75f
                BodyRegion.LEFT_LEG, BodyRegion.RIGHT_LEG -> 0.8f
            }
            val rawDamage = damage * falloff
            val shieldResult = ShieldSystem.absorb(next.shields[id], rawDamage, damageType)
            if (shieldResult.state != null) {
                next = next.copy(shields = next.shields + (id to shieldResult.state))
                ShieldSystem.syncVisual(scene, shieldResult.state)
            }
            val armorAbsorption = if (damageType == WeaponDamageType.MELEE) 0f else (1f - armorPiercing) * 0.65f
            val absorbed = minOf(health.armor, shieldResult.remainingDamage * armorAbsorption)
            val healthDamage = ((shieldResult.remainingDamage - absorbed) * multiplier).coerceAtLeast(0f)
            val current = (health.current - healthDamage).coerceAtLeast(0f)
            val regional = health.regionHealth[region] ?: health.maximum
            val regionDamage = (regional - rawDamage * multiplier).coerceAtLeast(0f)
            val updated = health.copy(current = current, armor = health.armor - absorbed,
                eliminated = current <= 0f, regionHealth = health.regionHealth + (region to regionDamage))
            next = next.copy(health = next.health + (id to updated))
            events += WeaponEvent(if (updated.eliminated) WeaponEventType.DESTROYED else WeaponEventType.HIT,
                sourceId = sourceId, targetId = id, amount = healthDamage, position = position, bodyRegion = region)
        }
        return next to events
    }

    /** Applies a direct gameplay hit through the same shield -> armor -> health pipeline used by weapons. */
    fun applyDamageForTesting(scene: GameObjectScene, state: WeaponBattleState, targetId: String,
                              damage: Float, damageType: WeaponDamageType): WeaponBattleState {
        require(damage.isFinite() && damage >= 0f)
        val health = state.health[targetId] ?: error("Target health is not registered.")
        if (health.eliminated) return state
        val shieldResult = ShieldSystem.absorb(state.shields[targetId], damage, damageType)
        var next = if (shieldResult.state != null) state.copy(shields = state.shields + (targetId to shieldResult.state)) else state
        shieldResult.state?.let { ShieldSystem.syncVisual(scene, it) }
        val absorbed = minOf(health.armor, shieldResult.remainingDamage * if (damageType == WeaponDamageType.MELEE) 0f else 0.65f)
        val remaining = (shieldResult.remainingDamage - absorbed).coerceAtLeast(0f)
        val updated = health.copy(current = (health.current - remaining).coerceAtLeast(0f),
            armor = health.armor - absorbed, eliminated = health.current - remaining <= 0f)
        return next.copy(health = next.health + (targetId to updated))
    }

    /** Maps a world-space impact point to an anatomical region of the target. */
    fun resolveBodyRegion(target: GameObject, impactPosition: Float3): BodyRegion {
        val height = (target.character?.height ?: target.collider?.height ?: 1.8f) * target.transform.scale.y
        val width = (target.character?.radius ?: target.collider?.radius ?: 0.35f) * target.transform.scale.x
        val localY = ((impactPosition.y - target.transform.position.y + height * 0.5f) / height).coerceIn(0f, 1f)
        val localX = (impactPosition.x - target.transform.position.x) / width.coerceAtLeast(0.001f)
        val left = localX < 0f
        return when {
            localY >= 0.84f -> BodyRegion.HEAD
            localY < 0.27f -> if (left) BodyRegion.LEFT_LEG else BodyRegion.RIGHT_LEG
            localY < 0.40f -> BodyRegion.PELVIS
            localY < 0.82f && kotlin.math.abs(localX) >= 0.55f ->
                if (left) BodyRegion.LEFT_ARM else BodyRegion.RIGHT_ARM
            else -> BodyRegion.TORSO
        }
    }

    /**
     * Generates deterministic, independently distributed directions inside a cone.
     * The seed makes replays/network simulation reproducible while successive shot sequences
     * and individual pellets receive different trajectories.
     */
    fun calculateShotDirections(aimDirection: Float3, spreadDegrees: Float, pelletCount: Int, seed: Long): List<Float3> {
        require(spreadDegrees.isFinite() && spreadDegrees in 0f..45f)
        require(pelletCount in 1..64)
        val forward = normalize(aimDirection) ?: error("Aim direction must be a non-zero finite vector.")
        if (spreadDegrees == 0f) return List(pelletCount) { forward }
        val reference = if (kotlin.math.abs(forward.y) < 0.95f) Float3(0f, 1f, 0f) else Float3(1f, 0f, 0f)
        val right = normalize(cross(reference, forward)) ?: error("Cannot construct spread basis.")
        val up = normalize(cross(forward, right)) ?: error("Cannot construct spread basis.")
        val random = Random(seed)
        val maximumAngle = spreadDegrees.toDouble() * PI / 180.0
        return List(pelletCount) {
            val cosTheta = 1.0 - random.nextDouble() * (1.0 - cos(maximumAngle))
            val sinTheta = sqrt((1.0 - cosTheta * cosTheta).coerceAtLeast(0.0))
            val phi = random.nextDouble() * 2.0 * PI
            val lateral = cos(phi) * sinTheta
            val vertical = sin(phi) * sinTheta
            normalize(Float3(
                (forward.x * cosTheta + right.x * lateral + up.x * vertical).toFloat(),
                (forward.y * cosTheta + right.y * lateral + up.y * vertical).toFloat(),
                (forward.z * cosTheta + right.z * lateral + up.z * vertical).toFloat()
            )) ?: forward
        }
    }

    private fun cross(a: Float3, b: Float3) = Float3(
        a.y * b.z - a.z * b.y,
        a.z * b.x - a.x * b.z,
        a.x * b.y - a.y * b.x
    )

    private fun normalize(v: Float3): Float3? {
        val magnitude = length(v)
        return if (!magnitude.isFinite() || magnitude < 0.00001f) null else scale(v, 1f / magnitude)
    }
    private fun length(v: Float3) = sqrt(v.x * v.x + v.y * v.y + v.z * v.z)
    private fun dot(a: Float3, b: Float3) = a.x * b.x + a.y * b.y + a.z * b.z
    private fun add(a: Float3, b: Float3) = Float3(a.x + b.x, a.y + b.y, a.z + b.z)
    private fun subtract(a: Float3, b: Float3) = Float3(a.x - b.x, a.y - b.y, a.z - b.z)
    private fun scale(a: Float3, s: Float) = Float3(a.x * s, a.y * s, a.z * s)
    private fun maxScale(s: Float3) = maxOf(s.x, s.y, s.z)
}
