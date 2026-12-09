package com.devimpact.gamestudio.ios

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Platform-neutral scene primitives shared by iOS device and simulator builds. */
data class Vector3(val x: Float = 0f, val y: Float = 0f, val z: Float = 0f) {
    operator fun plus(other: Vector3) = Vector3(x + other.x, y + other.y, z + other.z)
    operator fun minus(other: Vector3) = Vector3(x - other.x, y - other.y, z - other.z)
    operator fun times(value: Float) = Vector3(x * value, y * value, z * value)
    fun isFinite() = x.isFinite() && y.isFinite() && z.isFinite()
}

data class RuntimeTransform(
    val position: Vector3 = Vector3(),
    val rotationDegrees: Vector3 = Vector3(),
    val scale: Vector3 = Vector3(1f, 1f, 1f)
) {
    init {
        require(position.isFinite() && rotationDegrees.isFinite() && scale.isFinite())
        require(scale.x > 0f && scale.y > 0f && scale.z > 0f)
    }
}

data class RuntimeBody(
    val mass: Float = 1f,
    val useGravity: Boolean = true,
    val isKinematic: Boolean = false,
    val velocity: Vector3 = Vector3(),
    val restitution: Float = 0.1f
) {
    init {
        require(mass.isFinite() && mass > 0f)
        require(velocity.isFinite() && restitution.isFinite() && restitution in 0f..1f)
    }
}

data class RuntimeCollider(
    val halfExtents: Vector3 = Vector3(0.5f, 0.5f, 0.5f),
    val isTrigger: Boolean = false,
    val enabled: Boolean = true
) {
    init { require(halfExtents.isFinite() && halfExtents.x > 0f && halfExtents.y > 0f && halfExtents.z > 0f) }
}

data class RuntimeEntity(
    val id: String,
    var transform: RuntimeTransform = RuntimeTransform(),
    var body: RuntimeBody? = null,
    var collider: RuntimeCollider? = null,
    var enabled: Boolean = true
) {
    init { require(id.isNotBlank()) }
}

data class RuntimeInput(
    val moveX: Float = 0f,
    val moveY: Float = 0f,
    val lookX: Float = 0f,
    val lookY: Float = 0f,
    val jumpPressed: Boolean = false,
    val primaryPressed: Boolean = false
) {
    init { require(listOf(moveX, moveY, lookX, lookY).all { it.isFinite() }) }
}

sealed class RuntimeEvent {
    data class Collision(val firstEntityId: String, val secondEntityId: String, val trigger: Boolean) : RuntimeEvent()
    data class AudioRequested(val entityId: String, val cue: String, val gain: Float) : RuntimeEvent()
    data class InputAction(val action: String) : RuntimeEvent()
}

data class RuntimeSnapshot(
    val elapsedSeconds: Double,
    val frame: Long,
    val entities: List<RuntimeEntitySnapshot>
)

data class RuntimeEntitySnapshot(
    val id: String,
    val transform: RuntimeTransform,
    val velocity: Vector3?,
    val enabled: Boolean
)

/**
 * Deterministic, platform-neutral game simulation core.
 * Rendering, native audio output and touch presentation are platform adapters;
 * input, rigid-body integration, trigger/collision events and state snapshots live here.
 */
class SharedGameRuntime(
    gravity: Vector3 = Vector3(0f, -9.81f, 0f),
    private val fixedStepSeconds: Float = 1f / 60f,
    private val maximumSubSteps: Int = 5
) {
    private val entities = linkedMapOf<String, RuntimeEntity>()
    private val events = mutableListOf<RuntimeEvent>()
    private var accumulator = 0f
    private var elapsed = 0.0
    private var frameNumber = 0L
    private val gravityVector = gravity

    init {
        require(gravity.isFinite())
        require(fixedStepSeconds.isFinite() && fixedStepSeconds in 0.001f..0.1f)
        require(maximumSubSteps in 1..32)
    }

    fun addEntity(entity: RuntimeEntity) {
        require(entities.putIfAbsent(entity.id, entity) == null) { "Duplicate runtime entity: ${entity.id}" }
    }

    fun removeEntity(id: String): Boolean = entities.remove(id) != null
    fun entity(id: String): RuntimeEntity? = entities[id]
    fun entities(): List<RuntimeEntity> = entities.values.toList()

    fun requestAudio(entityId: String, cue: String, gain: Float = 1f) {
        require(entityId in entities) { "Unknown audio source entity: $entityId" }
        require(cue.isNotBlank() && gain.isFinite() && gain in 0f..1f)
        events += RuntimeEvent.AudioRequested(entityId, cue, gain)
    }

    fun update(deltaSeconds: Float, input: RuntimeInput = RuntimeInput()): Int {
        require(deltaSeconds.isFinite() && deltaSeconds >= 0f)
        if (input.jumpPressed) events += RuntimeEvent.InputAction("jump")
        if (input.primaryPressed) events += RuntimeEvent.InputAction("primary")
        val acceptedDelta = min(deltaSeconds, fixedStepSeconds * maximumSubSteps)
        accumulator = min(accumulator + acceptedDelta, fixedStepSeconds * maximumSubSteps)
        var steps = 0
        while (accumulator + 0.0000001f >= fixedStepSeconds && steps < maximumSubSteps) {
            simulateStep(fixedStepSeconds)
            accumulator -= fixedStepSeconds
            elapsed += fixedStepSeconds.toDouble()
            frameNumber++
            steps++
        }
        return steps
    }

    private fun simulateStep(dt: Float) {
        entities.values.filter { it.enabled }.forEach { entity ->
            val body = entity.body ?: return@forEach
            if (body.isKinematic) return@forEach
            var velocity = body.velocity
            if (body.useGravity) velocity += gravityVector * dt
            val nextPosition = entity.transform.position + velocity * dt
            entity.transform = entity.transform.copy(position = nextPosition)
            entity.body = body.copy(velocity = velocity)
        }
        detectOverlaps()
    }

    private fun detectOverlaps() {
        val collidable = entities.values.filter { it.enabled && it.collider?.enabled == true }
        for (i in 0 until collidable.size) {
            for (j in i + 1 until collidable.size) {
                val a = collidable[i]
                val b = collidable[j]
                val ca = a.collider ?: continue
                val cb = b.collider ?: continue
                val pa = a.transform.position
                val pb = b.transform.position
                val overlapX = ca.halfExtents.x * a.transform.scale.x + cb.halfExtents.x * b.transform.scale.x - abs(pa.x - pb.x)
                val overlapY = ca.halfExtents.y * a.transform.scale.y + cb.halfExtents.y * b.transform.scale.y - abs(pa.y - pb.y)
                val overlapZ = ca.halfExtents.z * a.transform.scale.z + cb.halfExtents.z * b.transform.scale.z - abs(pa.z - pb.z)
                if (overlapX > 0f && overlapY > 0f && overlapZ > 0f) {
                    events += RuntimeEvent.Collision(a.id, b.id, ca.isTrigger || cb.isTrigger)
                    if (!ca.isTrigger && !cb.isTrigger) resolveVerticalContact(a, b, overlapY, pa.y <= pb.y)
                }
            }
        }
    }

    private fun resolveVerticalContact(a: RuntimeEntity, b: RuntimeEntity, overlapY: Float, aIsLower: Boolean) {
        val lower = if (aIsLower) a else b
        val upper = if (aIsLower) b else a
        val lowerBody = lower.body
        val upperBody = upper.body
        val lowerMovable = lowerBody != null && !lowerBody.isKinematic
        val upperMovable = upperBody != null && !upperBody.isKinematic
        if (!lowerMovable && !upperMovable) return
        val correction = when {
            lowerMovable && upperMovable -> overlapY * 0.5f
            lowerMovable -> overlapY
            else -> 0f
        }
        if (lowerMovable) {
            lower.transform = lower.transform.copy(position = lower.transform.position.copy(y = lower.transform.position.y - correction))
            lower.body = lowerBody!!.copy(velocity = lowerBody.velocity.copy(y = max(0f, lowerBody.velocity.y)))
        }
        if (upperMovable) {
            val upperCorrection = if (lowerMovable) overlapY * 0.5f else overlapY
            upper.transform = upper.transform.copy(position = upper.transform.position.copy(y = upper.transform.position.y + upperCorrection))
            upper.body = upperBody!!.copy(velocity = upperBody.velocity.copy(y = min(0f, upperBody.velocity.y)))
        }
    }

    fun drainEvents(): List<RuntimeEvent> = events.toList().also { events.clear() }

    fun snapshot(): RuntimeSnapshot = RuntimeSnapshot(
        elapsed, frameNumber,
        entities.values.map { RuntimeEntitySnapshot(it.id, it.transform, it.body?.velocity, it.enabled) }
    )

    fun restore(snapshot: RuntimeSnapshot) {
        require(snapshot.elapsedSeconds.isFinite() && snapshot.elapsedSeconds >= 0.0 && snapshot.frame >= 0L)
        require(snapshot.entities.map { it.id }.distinct().size == snapshot.entities.size)
        snapshot.entities.forEach { state ->
            val current = entities[state.id] ?: error("Cannot restore unknown entity: ${state.id}")
            current.transform = state.transform
            current.enabled = state.enabled
            if (state.velocity != null) {
                val body = current.body ?: error("Snapshot contains physics state for entity without a body: ${state.id}")
                current.body = body.copy(velocity = state.velocity)
            }
        }
        elapsed = snapshot.elapsedSeconds
        frameNumber = snapshot.frame
        accumulator = 0f
        events.clear()
    }

    fun reset() {
        accumulator = 0f
        elapsed = 0.0
        frameNumber = 0L
        events.clear()
    }
}
