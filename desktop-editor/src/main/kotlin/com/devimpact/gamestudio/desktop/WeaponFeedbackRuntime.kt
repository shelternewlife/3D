package com.devimpact.gamestudio.desktop

import com.devimpact.gamestudio.core.*
import org.lwjgl.opengl.GL11.*
import java.util.concurrent.LinkedBlockingQueue
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import kotlin.math.PI
import kotlin.math.sin

/**
 * Desktop combat-feedback consumer. Submit each WeaponOperation once; the render loop advances
 * and draws its particles while a dedicated audio worker synthesizes the matching sound cues.
 */
object WeaponFeedbackRuntime : AutoCloseable {
    @Volatile private var active = WeaponFeedbackFrame()
    private val audioQueue = LinkedBlockingQueue<WeaponAudioCue>(128)
    @Volatile private var closed = false
    private val audioWorker = Thread(::runAudio, "weapon-feedback-audio").apply {
        isDaemon = true
        start()
    }

    /** Fire through the authoritative combat simulation and immediately dispatch its feedback. */
    fun fire(scene: GameObjectScene, state: WeaponBattleState, weaponId: String, aimDirection: Float3): WeaponOperation {
        val operation = WeaponSystem.fire(scene, state, weaponId, aimDirection)
        submit(operation)
        return operation
    }

    /** Start ammo reload and the character animation, then dispatch the reload sound cue. */
    fun reload(scene: GameObjectScene, state: WeaponBattleState, weaponId: String): WeaponOperation {
        val operation = WeaponSystem.reload(scene, state, weaponId)
        submit(operation)
        return operation
    }

    /** Advance combat simulation and dispatch impact/reload-complete feedback generated this frame. */
    fun advance(scene: GameObjectScene, state: WeaponBattleState, deltaSeconds: Float): WeaponOperation {
        val operation = WeaponSystem.advance(scene, state, deltaSeconds)
        submit(operation)
        return operation
    }

    @Synchronized
    fun submit(operation: WeaponOperation) {
        val incoming = operation.feedback
        active = WeaponFeedbackSystem.merge(active, incoming)
        incoming.audioCues.forEach { cue ->
            if (!audioQueue.offer(cue)) {
                audioQueue.poll()
                audioQueue.offer(cue)
            }
        }
    }

    /** Apply a time step and draw the resulting particles in the current OpenGL scene pass. */
    @Synchronized
    fun tickAndRender(deltaSeconds: Float) {
        if (closed) return
        active = WeaponFeedbackSystem.advance(active, deltaSeconds.coerceIn(0f, 0.25f))
        if (active.particles.isEmpty()) return
        val lighting = glIsEnabled(GL_LIGHTING)
        val blending = glIsEnabled(GL_BLEND)
        val texturing = glIsEnabled(GL_TEXTURE_2D)
        glDisable(GL_LIGHTING)
        glEnable(GL_BLEND)
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA)
        glDisable(GL_TEXTURE_2D)
        active.particles.forEach { particle ->
            val color = when (particle.kind) {
                WeaponFeedbackKind.MUZZLE_FLASH -> floatArrayOf(1f, 0.78f, 0.22f)
                WeaponFeedbackKind.MUZZLE_SMOKE -> floatArrayOf(0.42f, 0.45f, 0.48f)
                WeaponFeedbackKind.EJECTED_CASING -> floatArrayOf(0.88f, 0.58f, 0.16f)
                WeaponFeedbackKind.TRACER -> floatArrayOf(0.45f, 0.82f, 1f)
                WeaponFeedbackKind.IMPACT_SPARK -> floatArrayOf(1f, 0.68f, 0.22f)
                WeaponFeedbackKind.IMPACT_DUST -> floatArrayOf(0.62f, 0.55f, 0.43f)
                WeaponFeedbackKind.ENERGY_PULSE -> floatArrayOf(0.22f, 0.72f, 1f)
            }
            glPointSize((particle.size * 42f).coerceIn(2f, 22f))
            glColor4f(color[0], color[1], color[2], particle.intensity.coerceIn(0f, 1f))
            glBegin(GL_POINTS)
            glVertex3f(particle.position.x, particle.position.y, particle.position.z)
            glEnd()
        }
        if (!blending) glDisable(GL_BLEND)
        if (texturing) glEnable(GL_TEXTURE_2D)
        if (lighting) glEnable(GL_LIGHTING)
    }

    /** Current decaying recoil amount for a character; apply it to the weapon/camera pose. */
    fun recoilFor(ownerId: String): Float = WeaponFeedbackSystem.totalRecoil(active, ownerId)

    @Synchronized
    fun clear() { active = WeaponFeedbackFrame() }

    private fun runAudio() {
        while (!closed) {
            val cue = try { audioQueue.take() } catch (_: InterruptedException) { break }
            val settings = AudioSettingsRuntime.current
            if (!settings.enabled || settings.masterVolume <= 0f) continue
            playSynthesizedCue(cue, settings.masterVolume)
        }
    }

    private fun playSynthesizedCue(cue: WeaponAudioCue, volume: Float) {
        val sampleRate = 22050
        val duration = when (cue) {
            WeaponAudioCue.SHOT -> 0.16
            WeaponAudioCue.EMPTY_CLICK -> 0.055
            WeaponAudioCue.IMPACT -> 0.09
            WeaponAudioCue.RELOAD_START, WeaponAudioCue.RELOAD_COMPLETE -> 0.11
        }
        val count = (sampleRate * duration).toInt()
        val bytes = ByteArray(count * 2)
        var phase = 0.0
        for (i in 0 until count) {
            val t = i.toDouble() / sampleRate
            val envelope = when (cue) {
                WeaponAudioCue.SHOT -> kotlin.math.exp(-t * 25.0)
                WeaponAudioCue.EMPTY_CLICK -> kotlin.math.exp(-t * 65.0)
                WeaponAudioCue.IMPACT -> kotlin.math.exp(-t * 32.0)
                else -> kotlin.math.exp(-t * 18.0)
            }
            val frequency = when (cue) {
                WeaponAudioCue.SHOT -> 92.0 + 34.0 * sin(t * 47.0)
                WeaponAudioCue.EMPTY_CLICK -> 1250.0
                WeaponAudioCue.IMPACT -> 180.0
                WeaponAudioCue.RELOAD_START -> 480.0
                WeaponAudioCue.RELOAD_COMPLETE -> 760.0
            }
            phase += 2.0 * PI * frequency / sampleRate
            val waveform = when (cue) {
                WeaponAudioCue.SHOT -> sin(phase) * 0.75 + sin(phase * 2.7) * 0.25
                WeaponAudioCue.EMPTY_CLICK -> sin(phase) * 0.7
                WeaponAudioCue.IMPACT -> sin(phase) * 0.8 + sin(phase * 1.9) * 0.2
                else -> sin(phase) * 0.65
            }
            val sample = (waveform * envelope * volume.coerceIn(0f, 1f) * 10500.0).toInt().coerceIn(-32768, 32767)
            bytes[i * 2] = sample.toByte()
            bytes[i * 2 + 1] = (sample shr 8).toByte()
        }
        val format = AudioFormat(sampleRate.toFloat(), 16, 1, true, false)
        runCatching {
            AudioSystem.getSourceDataLine(format).use { line ->
                line.open(format, bytes.size)
                line.start()
                line.write(bytes, 0, bytes.size)
                line.drain()
            }
        }
    }

    override fun close() {
        closed = true
        audioWorker.interrupt()
        audioQueue.clear()
        clear()
    }
}
