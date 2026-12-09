package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

@Serializable
enum class ObjectInfluenceMode { ATTRACT, REPEL, SPRING, VELOCITY_COUPLING }

@Serializable
data class ObjectInfluenceRule(
    val id: String,
    val firstObjectId: String,
    val secondObjectId: String,
    val mode: ObjectInfluenceMode,
    /** Force coefficient in engine force units. */
    val strength: Float,
    val range: Float = 20f,
    /** Used by SPRING; ignored by other modes. */
    val restDistance: Float = 2f,
    val maximumForce: Float = 1000f,
    val enabled: Boolean = true
) {
    init {
        require(id.isNotBlank() && firstObjectId.isNotBlank() && secondObjectId.isNotBlank())
        require(firstObjectId != secondObjectId)
        require(strength.isFinite() && strength >= 0f)
        require(range.isFinite() && range > 0f)
        require(restDistance.isFinite() && restDistance >= 0f)
        require(maximumForce.isFinite() && maximumForce > 0f)
    }
}

@Serializable
data class ObjectInfluenceSnapshot(val rules: List<ObjectInfluenceRule> = emptyList()) {
    init { require(rules.map { it.id }.distinct().size == rules.size) }
}

data class ObjectInfluenceEvent(
    val ruleId: String,
    val firstObjectId: String,
    val secondObjectId: String,
    val distance: Float,
    /** Force applied to firstObject; secondObject receives the opposite force when dynamic. */
    val forceOnFirst: Float3,
    val firstAffected: Boolean,
    val secondAffected: Boolean
)

data class ObjectInfluenceStepResult(
    val events: List<ObjectInfluenceEvent>,
    val affectedObjectIds: Set<String>,
    val totalInteractions: Int
)

/**
 * Applies pairwise, equal-and-opposite physical influences to actual scene rigid bodies.
 * The scene physics step integrates the resulting velocities into world transforms.
 */
class ObjectInfluenceSystem(initial: ObjectInfluenceSnapshot = ObjectInfluenceSnapshot()) {
    private val rules = linkedMapOf<String, ObjectInfluenceRule>()

    init { initial.rules.forEach { rules[it.id] = it } }

    fun addRule(rule: ObjectInfluenceRule) {
        require(rule.id !in rules) { "Influence rule already exists." }
        rules[rule.id] = rule
    }

    fun updateRule(rule: ObjectInfluenceRule) {
        require(rule.id in rules) { "Influence rule does not exist." }
        rules[rule.id] = rule
    }

    fun removeRule(ruleId: String): Boolean = rules.remove(ruleId) != null

    fun rules(): List<ObjectInfluenceRule> = rules.values.sortedBy { it.id }

    fun snapshot(): ObjectInfluenceSnapshot = ObjectInfluenceSnapshot(rules())

    fun removeObject(objectId: String): Int {
        require(objectId.isNotBlank())
        val ids = rules.values.filter {
            it.firstObjectId == objectId || it.secondObjectId == objectId
        }.map { it.id }
        ids.forEach(rules::remove)
        return ids.size
    }

    fun advance(scene: GameObjectScene, deltaSeconds: Float): ObjectInfluenceStepResult {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..0.25f) {
            "Influence simulation accepts steps between 0 and 0.25 seconds."
        }
        if (deltaSeconds == 0f) return ObjectInfluenceStepResult(emptyList(), emptySet(), 0)
        val accumulated = mutableMapOf<String, Float3>()
        val events = mutableListOf<ObjectInfluenceEvent>()

        rules.values.filter { it.enabled }.sortedBy { it.id }.forEach { rule ->
            val first = scene.find(rule.firstObjectId) ?: return@forEach
            val second = scene.find(rule.secondObjectId) ?: return@forEach
            if (!first.active || !second.active) return@forEach
            val firstBody = first.rigidBody?.takeIf { !it.isKinematic }
            val secondBody = second.rigidBody?.takeIf { !it.isKinematic }
            if (firstBody == null && secondBody == null) return@forEach

            val dx = second.transform.position.x - first.transform.position.x
            val dy = second.transform.position.y - first.transform.position.y
            val dz = second.transform.position.z - first.transform.position.z
            val distanceSquared = dx*dx + dy*dy + dz*dz
            if (distanceSquared <= 1e-10f) return@forEach
            val distance = sqrt(distanceSquared)
            if (distance > rule.range) return@forEach
            val nx = dx / distance
            val ny = dy / distance
            val nz = dz / distance
            val falloff = (1f - distance / rule.range).coerceAtLeast(0f)
            val magnitude = when (rule.mode) {
                ObjectInfluenceMode.ATTRACT -> rule.strength * falloff / max(distanceSquared, 0.25f)
                ObjectInfluenceMode.REPEL -> -rule.strength * falloff / max(distanceSquared, 0.25f)
                ObjectInfluenceMode.SPRING -> rule.strength * (distance - rule.restDistance)
                ObjectInfluenceMode.VELOCITY_COUPLING -> {
                    val firstVelocity = firstBody?.linearVelocity ?: Float3()
                    val secondVelocity = secondBody?.linearVelocity ?: Float3()
                    val relativeAlongAxis = (secondVelocity.x-firstVelocity.x)*nx +
                        (secondVelocity.y-firstVelocity.y)*ny + (secondVelocity.z-firstVelocity.z)*nz
                    rule.strength * relativeAlongAxis
                }
            }.coerceIn(-rule.maximumForce, rule.maximumForce)

            val force = Float3(nx*magnitude, ny*magnitude, nz*magnitude)
            if (firstBody != null) accumulated[first.id] = add(accumulated[first.id] ?: Float3(), force)
            if (secondBody != null) accumulated[second.id] = add(accumulated[second.id] ?: Float3(),
                Float3(-force.x, -force.y, -force.z))
            events += ObjectInfluenceEvent(rule.id, first.id, second.id, distance, force,
                firstBody != null, secondBody != null)
        }

        accumulated.forEach { (id, force) ->
            val obj = scene.find(id) ?: return@forEach
            val body = obj.rigidBody ?: return@forEach
            val impulseScale = deltaSeconds / body.mass
            obj.rigidBody = body.copy(linearVelocity = add(body.linearVelocity,
                Float3(force.x*impulseScale, force.y*impulseScale, force.z*impulseScale)))
        }
        return ObjectInfluenceStepResult(events, accumulated.keys.toSet(), events.size)
    }

    private fun add(a: Float3, b: Float3) = Float3(a.x+b.x, a.y+b.y, a.z+b.z)
}
