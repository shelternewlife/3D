package com.devimpact.gamestudio.desktop

import java.io.File
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.Clip
import javax.sound.sampled.DataLine
import kotlin.math.sqrt

data class LipSyncFrame(
    val timeSeconds: Float,
    val amplitude: Float,
    val visemeWeights: Map<String, Float>,
    val playing: Boolean
)

/**
 * Desktop WAV/AIFF playback clock plus an audio RMS envelope and time-coded viseme track.
 * The envelope drives jaw opening; phoneme/viseme cues provide mouth-shape accuracy.
 */
class LipSyncAudioController : AutoCloseable {
    private var clip: Clip? = null
    private var amplitudeEnvelope = FloatArray(0)
    private var envelopeRate = 100
    private var cues: List<Pair<Float, String>> = emptyList()
    private var playbackStarted = false

    @Synchronized
    fun load(file: File) {
        require(file.isFile) { "Audio file does not exist: " + file.absolutePath }
        val opened = AudioSystem.getClip()
        try {
            AudioSystem.getAudioInputStream(file).use { stream -> opened.open(stream) }
            val envelope = extractEnvelope(file)
            clip?.stop()
            clip?.close()
            clip = opened
            amplitudeEnvelope = envelope
        } catch (failure: Throwable) {
            opened.close()
            throw failure
        }
        cues = emptyList()
        playbackStarted = false
    }

    @Synchronized
    fun setVisemeTrack(track: String) {
        val duration = (clip?.microsecondLength ?: 0L) / 1_000_000f
        cues = parseVisemeTrack(track, duration)
    }

    @Synchronized fun play() {
        val audio = clip ?: error("Load an audio file first.")
        if (audio.microsecondPosition >= audio.microsecondLength) audio.framePosition = 0
        playbackStarted = true
        audio.start()
    }

    @Synchronized fun pause() { clip?.stop() }

    @Synchronized fun stop() {
        clip?.let { it.stop(); it.framePosition = 0 }
        playbackStarted = false
    }

    @Synchronized fun isLoaded(): Boolean = clip != null

    @Synchronized
    fun durationSeconds(): Float = (clip?.microsecondLength ?: 0L) / 1_000_000f

    @Synchronized
    fun currentFrame(): LipSyncFrame? {
        val audio = clip ?: return null
        val time = audio.microsecondPosition / 1_000_000f
        val playing = audio.isRunning
        if (!playbackStarted || audio.microsecondPosition >= audio.microsecondLength) {
            return LipSyncFrame(time, 0f, emptyMap(), false)
        }
        val index = (time * envelopeRate).toInt().coerceIn(0, (amplitudeEnvelope.size - 1).coerceAtLeast(0))
        val amplitude = amplitudeEnvelope.getOrNull(index) ?: 0f
        val weights = sampleVisemes(time).filterKeys { it != "REST" }
        return LipSyncFrame(time, amplitude, weights, playing)
    }

    private fun sampleVisemes(time: Float): Map<String, Float> {
        if (cues.isEmpty()) return emptyMap()
        val previousIndex = cues.indexOfLast { it.first <= time }
        if (previousIndex < 0) return emptyMap()
        val current = cues[previousIndex]
        val next = cues.getOrNull(previousIndex + 1) ?: return mapOf(current.second to 1f)
        val fade = minOf(0.045f, (next.first - current.first) * 0.4f).coerceAtLeast(0.005f)
        val fadeStart = next.first - fade
        if (time < fadeStart) return mapOf(current.second to 1f)
        val amount = ((time - fadeStart) / fade).coerceIn(0f, 1f)
        return if (current.second == next.second) mapOf(current.second to 1f)
        else mapOf(current.second to 1f - amount, next.second to amount)
    }

    override fun close() {
        synchronized(this) {
            clip?.let { it.stop(); it.close() }
            clip = null
            amplitudeEnvelope = FloatArray(0)
            cues = emptyList()
            playbackStarted = false
        }
    }

    private fun extractEnvelope(file: File): FloatArray {
        val target = AudioFormat(AudioFormat.Encoding.PCM_SIGNED, 16_000f, 16, 1, 2, 16_000f, false)
        val pcmBytes = AudioSystem.getAudioInputStream(file).use { source ->
            val converted = if (source.format.matches(target)) source else {
                require(AudioSystem.isConversionSupported(target, source.format)) {
                    "This audio encoding cannot be converted to PCM for lip-sync analysis."
                }
                AudioSystem.getAudioInputStream(target, source)
            }
            if (converted === source) source.readAllBytes() else converted.use { it.readAllBytes() }
        }
        val samplesPerWindow = 160
        val totalSamples = pcmBytes.size / 2
        if (totalSamples == 0) return FloatArray(0)
        return FloatArray((totalSamples + samplesPerWindow - 1) / samplesPerWindow) { window ->
            val start = window * samplesPerWindow
            val end = minOf(totalSamples, start + samplesPerWindow)
            var sum = 0.0
            for (sample in start until end) {
                val offset = sample * 2
                val value = ((pcmBytes[offset + 1].toInt() shl 8) or (pcmBytes[offset].toInt() and 0xff)).toShort().toInt()
                val normalized = value / 32768.0
                sum += normalized * normalized
            }
            val rms = sqrt(sum / (end - start).coerceAtLeast(1)).toFloat()
            ((rms - 0.012f) / 0.16f).coerceIn(0f, 1f)
        }
    }

    companion object {
        val VISEME_IDS = setOf("REST", "MBP", "FV", "AA", "EE", "OH", "OO")

        fun parseVisemeTrack(track: String, durationSeconds: Float): List<Pair<Float, String>> {
            require(durationSeconds.isFinite() && durationSeconds >= 0f)
            val parsed = if (track.isBlank()) emptyList() else track.split(',')
                .map { token ->
                    val parts = token.trim().split('=', limit = 2)
                    require(parts.size == 2) { "Use timestamp=VISEME entries separated by commas." }
                    val time = parts[0].trim().toFloatOrNull()
                        ?: error("Invalid viseme timestamp: " + parts[0])
                    require(time.isFinite() && time >= 0f) { "Viseme timestamps must be non-negative." }
                    val viseme = parts[1].trim().uppercase()
                    require(viseme in VISEME_IDS) { "Unsupported viseme: " + viseme }
                    time to viseme
                }.sortedBy { it.first }
            require(parsed.map { it.first }.distinct().size == parsed.size) { "Viseme timestamps must be unique." }
            require(parsed.all { it.first <= durationSeconds }) { "A viseme cue is beyond the audio duration." }
            return parsed
        }
        val VISEME_TARGETS = mapOf(
            "MBP" to "viseme_mbp", "FV" to "viseme_fv", "AA" to "viseme_aa",
            "EE" to "viseme_ee", "OH" to "viseme_oh", "OO" to "viseme_oo"
        )
    }
}
