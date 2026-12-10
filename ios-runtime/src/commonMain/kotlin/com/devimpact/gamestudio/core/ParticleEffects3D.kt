package com.devimpact.gamestudio.core

import kotlin.math.*

enum class ParticleEffectKind {
    EXPLOSION, SPARKS, METAL_SPARK, SMOKE, DUST, FIRE, ELECTRIC_ARC,
    MAGIC_ENERGY, RAIN, SNOW, EMBER, SPRAY, MOVING
}

data class ParticleEffect3D(
    val kind: ParticleEffectKind,
    val position: Vec3,
    val velocity: Vec3,
    val ageSeconds: Float,
    val lifetimeSeconds: Float,
    val size: Float,
    val color: Vec3,
    val rotationRadians: Float,
    val drag: Float,
    val gravity: Float
) {
    val normalizedAge: Float get() = (ageSeconds / lifetimeSeconds).coerceIn(0f, 1f)
    val alpha: Float get() = when (kind) {
        ParticleEffectKind.SMOKE, ParticleEffectKind.DUST -> (1f - normalizedAge) * 0.62f
        ParticleEffectKind.RAIN, ParticleEffectKind.SPRAY -> (1f - normalizedAge) * 0.72f
        else -> 1f - normalizedAge
    }
}


/** Per-emitter authoring controls for lifetime, velocity spread, size, gravity and drag. */
data class ParticleEmissionProfile3D(
    val kind: ParticleEffectKind,
    val direction: Vec3 = Vec3(0f, 1f, 0f),
    val spread: Vec3 = Vec3(0.5f, 0.5f, 0.5f),
    val speedMin: Float = 1f,
    val speedMax: Float = 4f,
    val lifetimeMin: Float = 0.5f,
    val lifetimeMax: Float = 2f,
    val sizeMin: Float = 0.04f,
    val sizeMax: Float = 0.16f,
    val color: Vec3 = Vec3(1f, 1f, 1f),
    val gravity: Float = 9.81f,
    val drag: Float = 0.1f
) {
    init {
        require(listOf(direction.x,direction.y,direction.z,spread.x,spread.y,spread.z,color.x,color.y,color.z).all { it.isFinite() })
        require(spread.x >= 0f && spread.y >= 0f && spread.z >= 0f)
        require(speedMin.isFinite() && speedMax.isFinite() && speedMin >= 0f && speedMax >= speedMin && speedMax <= 500f)
        require(lifetimeMin.isFinite() && lifetimeMax.isFinite() && lifetimeMin > 0f && lifetimeMax >= lifetimeMin && lifetimeMax <= 3600f)
        require(sizeMin.isFinite() && sizeMax.isFinite() && sizeMin > 0f && sizeMax >= sizeMin && sizeMax <= 100f)
        require(gravity.isFinite() && gravity in -100f..100f && drag.isFinite() && drag in 0f..100f)
    }
}
\ndata class ContinuousParticleEmitter3D(
    val id: String,
    val kind: ParticleEffectKind,
    val position: Vec3,
    val particlesPerSecond: Float,
    val particlesPerEmission: Int = 1
) {
    init {
        require(id.isNotBlank())
        require(particlesPerSecond.isFinite() && particlesPerSecond in 0f..5000f)
        require(particlesPerEmission in 1..128)
    }
}

/** Deterministic, bounded particle simulation for transient and continuous world effects. */
class ParticleEffectSystem3D(
    private val capacity: Int = 12000,
    seed: Long = 0x3DFA71L
) {
    private val particles = mutableListOf<ParticleEffect3D>()
    private val emitters = linkedMapOf<String, ContinuousParticleEmitter3D>()
    private val emitterAccumulators = mutableMapOf<String, Float>()
    private var randomState = seed
    var wind: Vec3 = Vec3()
        set(value) {
            require(listOf(value.x, value.y, value.z).all { it.isFinite() })
            field = value
        }

    init { require(capacity in 1..100000) }

    fun emit(kind: ParticleEffectKind, origin: Vec3, count: Int): Int {
        require(listOf(origin.x, origin.y, origin.z).all { it.isFinite() })
        val amount = count.coerceIn(0, capacity - particles.size)
        repeat(amount) { particles += createParticle(kind, origin) }
        return amount
    }

    /** Emits particles using editable velocity spread, speed, lifetime and size ranges. */
    fun emitConfigured(profile: ParticleEmissionProfile3D, origin: Vec3, count: Int): Int {
        require(listOf(origin.x,origin.y,origin.z).all { it.isFinite() })
        val amount = count.coerceIn(0, capacity - particles.size)
        val length = sqrt(profile.direction.x*profile.direction.x + profile.direction.y*profile.direction.y + profile.direction.z*profile.direction.z).coerceAtLeast(0.000001f)
        val direction = Vec3(profile.direction.x/length, profile.direction.y/length, profile.direction.z/length)
        repeat(amount) {
            val vx = direction.x * randomRange(profile.speedMin, profile.speedMax) + randomSigned() * profile.spread.x
            val vy = direction.y * randomRange(profile.speedMin, profile.speedMax) + randomSigned() * profile.spread.y
            val vz = direction.z * randomRange(profile.speedMin, profile.speedMax) + randomSigned() * profile.spread.z
            particles += ParticleEffect3D(profile.kind, origin, Vec3(vx,vy,vz), 0f,
                randomRange(profile.lifetimeMin,profile.lifetimeMax), randomRange(profile.sizeMin,profile.sizeMax),
                profile.color, randomUnit()*6.2831853f, profile.drag, profile.gravity)
        }
        return amount
    }

    fun startEmitter(emitter: ContinuousParticleEmitter3D) {
        emitters[emitter.id] = emitter
        emitterAccumulators.putIfAbsent(emitter.id, 0f)
    }

    fun moveEmitter(id: String, position: Vec3) {
        val current = emitters[id] ?: return
        emitters[id] = current.copy(position = position)
    }

    fun stopEmitter(id: String) {
        emitters.remove(id)
        emitterAccumulators.remove(id)
    }

    fun clear() {
        particles.clear()
        emitters.clear()
        emitterAccumulators.clear()
    }

    fun snapshot(): List<ParticleEffect3D> = particles.toList()

    fun update(deltaSeconds: Float): List<ParticleEffect3D> {
        val dt = if (deltaSeconds.isFinite()) deltaSeconds.coerceIn(0f, 0.05f) else 0f
        if (dt <= 0f) return snapshot()
        emitters.values.toList().forEach { emitter ->
            val accumulated = (emitterAccumulators[emitter.id] ?: 0f) + emitter.particlesPerSecond * dt
            val emissions = floor(accumulated).toInt()
            emitterAccumulators[emitter.id] = accumulated - emissions
            if (emissions > 0) emit(emitter.kind, emitter.position, emissions * emitter.particlesPerEmission)
        }
        val next = ArrayList<ParticleEffect3D>(particles.size)
        particles.forEach { particle ->
            val age = particle.ageSeconds + dt
            if (age < particle.lifetimeSeconds) {
                val acceleration = Vec3(
                    wind.x - particle.velocity.x * particle.drag,
                    -particle.gravity - particle.velocity.y * particle.drag,
                    wind.z - particle.velocity.z * particle.drag
                )
                val velocity = particle.velocity + acceleration * dt
                val position = particle.position + particle.velocity * dt + acceleration * (0.5f * dt * dt)
                next += particle.copy(
                    position = position,
                    velocity = velocity,
                    ageSeconds = age,
                    rotationRadians = particle.rotationRadians + dt * (0.8f + particle.size * 2f)
                )
            }
        }
        particles.clear()
        particles.addAll(next)
        return snapshot()
    }

    private fun createParticle(kind: ParticleEffectKind, origin: Vec3): ParticleEffect3D {
        val a = randomSigned()
        val b = randomSigned()
        val c = randomSigned()
        val profile = when (kind) {
            ParticleEffectKind.EXPLOSION -> Profile(Vec3(a * 7f, randomUnit() * 8f + 1f, b * 7f), 0.65f + randomUnit() * 0.8f, 0.08f + randomUnit() * 0.18f, Vec3(1f, 0.34f + randomUnit() * 0.5f, 0.035f), 2.4f, 0.12f)
            ParticleEffectKind.SPARKS -> Profile(Vec3(a * 5f, randomUnit() * 5f, b * 5f), 0.25f + randomUnit() * 0.4f, 0.025f + randomUnit() * 0.045f, Vec3(1f, 0.78f, 0.22f), 8f, 0.25f)
            ParticleEffectKind.METAL_SPARK -> Profile(Vec3(a * 9f, randomUnit() * 6f, b * 9f), 0.35f + randomUnit() * 0.55f, 0.018f + randomUnit() * 0.035f, Vec3(1f, 0.9f, 0.58f), 10f, 0.2f)
            ParticleEffectKind.SMOKE -> Profile(Vec3(a * 0.45f, 0.45f + randomUnit() * 1.2f, b * 0.45f), 1.8f + randomUnit() * 2.4f, 0.12f + randomUnit() * 0.28f, Vec3(0.28f, 0.3f, 0.34f), 0.5f, -0.15f)
            ParticleEffectKind.DUST -> Profile(Vec3(a * 1.8f, randomUnit() * 1.4f, b * 1.8f), 0.45f + randomUnit() * 0.8f, 0.07f + randomUnit() * 0.16f, Vec3(0.58f, 0.48f, 0.34f), 2.2f, -0.05f)
            ParticleEffectKind.FIRE -> Profile(Vec3(a * 0.55f, 1f + randomUnit() * 2.2f, b * 0.55f), 0.35f + randomUnit() * 0.5f, 0.06f + randomUnit() * 0.13f, Vec3(1f, 0.22f + randomUnit() * 0.5f, 0.025f), 1.8f, -0.2f)
            ParticleEffectKind.ELECTRIC_ARC -> Profile(Vec3(a * 6f, b * 6f, c * 6f), 0.12f + randomUnit() * 0.22f, 0.025f + randomUnit() * 0.04f, Vec3(0.2f, 0.68f, 1f), 1f, 0f)
            ParticleEffectKind.MAGIC_ENERGY -> Profile(Vec3(a * 2.5f, 1f + randomUnit() * 3f, b * 2.5f), 0.7f + randomUnit() * 1.3f, 0.04f + randomUnit() * 0.1f, Vec3(0.62f, 0.28f + randomUnit() * 0.35f, 1f), 0.8f, -0.1f)
            ParticleEffectKind.RAIN -> Profile(Vec3(a * 0.35f, -12f - randomUnit() * 8f, b * 0.35f), 0.65f + randomUnit() * 0.5f, 0.012f + randomUnit() * 0.018f, Vec3(0.42f, 0.68f, 0.92f), 0f, 0.04f)
            ParticleEffectKind.SNOW -> Profile(Vec3(a * 0.8f, -0.9f - randomUnit() * 0.8f, b * 0.8f), 1.8f + randomUnit() * 2f, 0.025f + randomUnit() * 0.045f, Vec3(0.88f, 0.94f, 1f), 0.25f, 0.03f)
            ParticleEffectKind.EMBER -> Profile(Vec3(a * 1.2f, 1.4f + randomUnit() * 2f, b * 1.2f), 1.2f + randomUnit() * 1.8f, 0.025f + randomUnit() * 0.055f, Vec3(1f, 0.38f, 0.06f), 0.7f, -0.1f)
            ParticleEffectKind.SPRAY -> Profile(Vec3(a * 2.2f, randomUnit() * 3.5f, b * 2.2f), 0.55f + randomUnit() * 0.9f, 0.018f + randomUnit() * 0.04f, Vec3(0.62f, 0.82f, 0.94f), 0.12f, 0.02f)
            ParticleEffectKind.MOVING -> Profile(Vec3(a * 2f, b * 2f, 2f + randomUnit() * 4f), 0.8f + randomUnit() * 1.5f, 0.035f + randomUnit() * 0.08f, Vec3(0.35f, 0.86f, 0.72f), 0.18f, 0f)
        }
        return ParticleEffect3D(kind, origin, profile.velocity, 0f, profile.life, profile.size, profile.color, randomUnit() * 6.2831853f, profile.drag, profile.gravity)
    }

    private data class Profile(val velocity: Vec3, val life: Float, val size: Float, val color: Vec3, val drag: Float, val gravity: Float)
    private fun randomUnit(): Float {
        randomState = randomState * 6364136223846793005L + 1442695040888963407L
        return ((randomState ushr 40) and 0xFFFFFF).toFloat() / 0xFFFFFF
    }
    private fun randomSigned() = randomUnit() * 2f - 1f\n    private fun randomRange(min: Float, max: Float) = min + (max-min)*randomUnit()
}
