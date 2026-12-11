package com.devimpact.gamestudio.core

import kotlin.math.max

/** Render-independent combat feedback produced from authoritative weapon events. */
enum class WeaponFeedbackKind { MUZZLE_FLASH, MUZZLE_SMOKE, EJECTED_CASING, TRACER, IMPACT_SPARK, IMPACT_DUST, ENERGY_PULSE }

enum class WeaponAudioCue { SHOT, EMPTY_CLICK, IMPACT, RELOAD_START, RELOAD_COMPLETE }

data class WeaponFeedbackParticle(
    val kind: WeaponFeedbackKind,
    val position: Float3,
    val velocity: Float3,
    val lifetimeSeconds: Float,
    val size: Float,
    val intensity: Float
) {
    init {
        require(listOf(position.x, position.y, position.z, velocity.x, velocity.y, velocity.z).all { it.isFinite() })
        require(lifetimeSeconds.isFinite() && lifetimeSeconds > 0f)
        require(size.isFinite() && size > 0f)
        require(intensity.isFinite() && intensity in 0f..10f)
    }
}

data class WeaponRecoilImpulse(
    val weaponId: String,
    val ownerId: String,
    val direction: Float3,
    val magnitude: Float,
    val angularMagnitude: Float,
    val durationSeconds: Float,
    val elapsedSeconds: Float = 0f
) {
    init {
        require(weaponId.isNotBlank() && ownerId.isNotBlank())
        require(magnitude.isFinite() && magnitude >= 0f)
        require(angularMagnitude.isFinite() && angularMagnitude >= 0f)
        require(durationSeconds.isFinite() && durationSeconds > 0f)
        require(elapsedSeconds.isFinite() && elapsedSeconds >= 0f)
    }
    val remainingFraction: Float get() = (1f - elapsedSeconds / durationSeconds).coerceIn(0f, 1f)
    val currentMagnitude: Float get() = magnitude * remainingFraction * remainingFraction
}

data class WeaponFeedbackFrame(
    val particles: List<WeaponFeedbackParticle> = emptyList(),
    val audioCues: List<WeaponAudioCue> = emptyList(),
    val recoilImpulses: List<WeaponRecoilImpulse> = emptyList()
)

/**
 * Converts authoritative WeaponSystem events into transient visual/audio/recoil instructions.
 * A renderer consumes particles, an audio backend consumes cues, and the character/weapon
 * controller applies recoil impulses. The simulation itself remains deterministic.
 */
object WeaponFeedbackSystem {
    fun fromEvents(events: List<WeaponEvent>): WeaponFeedbackFrame {
        val particles = mutableListOf<WeaponFeedbackParticle>()
        val audio = mutableListOf<WeaponAudioCue>()
        val recoil = mutableListOf<WeaponRecoilImpulse>()
        events.forEach { event ->
            val point = event.position ?: Float3()
            when (event.type) {
                WeaponEventType.FIRED -> {
                    val weaponId = event.weaponId ?: return@forEach
                    val ownerId = event.sourceId ?: return@forEach
                    val magnitude = event.amount.coerceAtLeast(0f)
                    val aim = event.direction ?: Float3(0f, 0f, 1f)
                    particles += WeaponFeedbackParticle(WeaponFeedbackKind.MUZZLE_FLASH, point, Float3(), 0.075f, 0.22f + magnitude * 0.12f, 1f)
                    particles += WeaponFeedbackParticle(WeaponFeedbackKind.MUZZLE_SMOKE, point, Float3(0f, 0.45f, 0.12f), 0.42f, 0.09f, 0.55f)
                    particles += WeaponFeedbackParticle(WeaponFeedbackKind.EJECTED_CASING, point, Float3(-0.8f, 1.4f, -0.25f), 0.7f, 0.035f, 0.8f)
                    particles += WeaponFeedbackParticle(WeaponFeedbackKind.TRACER, point, Float3(aim.x * 90f, aim.y * 90f, aim.z * 90f), 0.12f, 0.025f, 0.75f)
                    audio += WeaponAudioCue.SHOT
                    recoil += WeaponRecoilImpulse(weaponId, ownerId, Float3(-aim.x, -aim.y, -aim.z), magnitude, magnitude * 0.35f, 0.18f)
                }
                WeaponEventType.EMPTY -> audio += WeaponAudioCue.EMPTY_CLICK
                WeaponEventType.HIT -> {
                    particles += WeaponFeedbackParticle(WeaponFeedbackKind.IMPACT_SPARK, point, Float3(0f, 0.55f, 0f), 0.22f, 0.11f, 0.9f)
                    particles += WeaponFeedbackParticle(WeaponFeedbackKind.IMPACT_DUST, point, Float3(0f, 0.18f, 0f), 0.5f, 0.16f, 0.65f)
                    audio += WeaponAudioCue.IMPACT
                }
                WeaponEventType.RELOADING -> audio += WeaponAudioCue.RELOAD_START
                WeaponEventType.RELOADED -> audio += WeaponAudioCue.RELOAD_COMPLETE
                else -> Unit
            }
        }
        return WeaponFeedbackFrame(particles, audio, recoil)
    }

    fun advance(frame: WeaponFeedbackFrame, deltaSeconds: Float): WeaponFeedbackFrame {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..0.25f)
        val particles = frame.particles.mapNotNull { particle ->
            if (particle.lifetimeSeconds <= deltaSeconds) null
            else particle.copy(
                position = Float3(
                    particle.position.x + particle.velocity.x * deltaSeconds,
                    particle.position.y + particle.velocity.y * deltaSeconds,
                    particle.position.z + particle.velocity.z * deltaSeconds
                ),
                velocity = Float3(particle.velocity.x, particle.velocity.y - 2.8f * deltaSeconds, particle.velocity.z),
                lifetimeSeconds = particle.lifetimeSeconds - deltaSeconds,
                intensity = particle.intensity * (1f - deltaSeconds / particle.lifetimeSeconds).coerceIn(0f, 1f)
            )
        }
        val recoil = frame.recoilImpulses.mapNotNull { impulse ->
            val elapsed = impulse.elapsedSeconds + deltaSeconds
            if (elapsed >= impulse.durationSeconds) null else impulse.copy(elapsedSeconds = elapsed)
        }
        return WeaponFeedbackFrame(particles, emptyList(), recoil)
    }

    /** Add a fresh event frame without discarding particles/recoil already in flight. */
    fun merge(active: WeaponFeedbackFrame, incoming: WeaponFeedbackFrame): WeaponFeedbackFrame =
        WeaponFeedbackFrame(
            particles = (active.particles + incoming.particles).takeLast(512),
            audioCues = active.audioCues + incoming.audioCues,
            recoilImpulses = (active.recoilImpulses + incoming.recoilImpulses).takeLast(64)
        )

    fun consumeAudioCues(frame: WeaponFeedbackFrame): WeaponFeedbackFrame = frame.copy(audioCues = emptyList())

    fun totalRecoil(frame: WeaponFeedbackFrame, ownerId: String): Float =
        frame.recoilImpulses.filter { it.ownerId == ownerId }.sumOf { it.currentMagnitude.toDouble() }.toFloat()
}
