package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.abs

@Serializable
data class BoneAnimationKeyframe(val timeSeconds: Float, val rotationDegrees: Float3) {
    init {
        require(timeSeconds.isFinite() && timeSeconds >= 0f)
        require(listOf(rotationDegrees.x, rotationDegrees.y, rotationDegrees.z).all { it.isFinite() })
    }
}

@Serializable
data class BoneAnimationTrack(val boneName: String, val keyframes: List<BoneAnimationKeyframe>) {
    init {
        require(boneName.isNotBlank() && boneName.length <= 64)
        require(keyframes.isNotEmpty() && keyframes.size <= 2048)
        require(keyframes.zipWithNext().all { it.first.timeSeconds < it.second.timeSeconds })
    }
}

@Serializable
data class RigAnimationClip(
    val name: String,
    val durationSeconds: Float,
    val tracks: List<BoneAnimationTrack>,
    val framesPerSecond: Int = 30
) {
    init {
        require(name.isNotBlank() && name.length <= 80)
        require(durationSeconds.isFinite() && durationSeconds > 0f && durationSeconds <= 3600f)
        require(framesPerSecond in 1..240)
        require(tracks.isNotEmpty() && tracks.map { it.boneName.lowercase() }.distinct().size == tracks.size)
        require(tracks.all { it.keyframes.last().timeSeconds <= durationSeconds })
    }
}

@Serializable
data class RigAnimationComponent(
    val clips: List<RigAnimationClip> = emptyList(),
    val activeClip: String? = null,
    val playbackTimeSeconds: Float = 0f,
    val playing: Boolean = false,
    val loop: Boolean = true,
    val speed: Float = 1f,
    val transitionSourcePose: List<Float3>? = null,
    val transitionElapsedSeconds: Float = 0f,
    val transitionDurationSeconds: Float = 0f
) {
    init {
        require(clips.size <= 128 && clips.map { it.name.lowercase() }.distinct().size == clips.size)
        require(activeClip == null || clips.any { it.name.equals(activeClip, true) })
        require(playbackTimeSeconds.isFinite() && playbackTimeSeconds >= 0f)
        require(speed.isFinite() && speed in 0f..20f)
        require(transitionElapsedSeconds.isFinite() && transitionElapsedSeconds >= 0f)
        require(transitionDurationSeconds.isFinite() && transitionDurationSeconds >= 0f)
        require(transitionSourcePose == null || transitionSourcePose.all { listOf(it.x,it.y,it.z).all { value -> value.isFinite() } })
    }
}

/** Deterministic bone-pose sampling and blending. Rotations use shortest-arc Euler interpolation,
 * then pass through the rig's real joint-limit constraints when applied. */
object RigAnimation {
    fun sample(track: BoneAnimationTrack, timeSeconds: Float): Float3 {
        require(timeSeconds.isFinite() && timeSeconds >= 0f)
        val frames = track.keyframes
        if (timeSeconds <= frames.first().timeSeconds) return frames.first().rotationDegrees
        if (timeSeconds >= frames.last().timeSeconds) return frames.last().rotationDegrees
        val right = frames.indexOfFirst { it.timeSeconds >= timeSeconds }.coerceAtLeast(1)
        val a = frames[right - 1]
        val b = frames[right]
        val t = ((timeSeconds - a.timeSeconds) / (b.timeSeconds - a.timeSeconds)).coerceIn(0f, 1f)
        fun angle(from: Float, to: Float): Float {
            val delta = ((to - from + 540f) % 360f) - 180f
            return from + delta * t
        }
        return Float3(
            angle(a.rotationDegrees.x, b.rotationDegrees.x),
            angle(a.rotationDegrees.y, b.rotationDegrees.y),
            angle(a.rotationDegrees.z, b.rotationDegrees.z)
        )
    }

    fun evaluate(rig: AutoRigComponent, clip: RigAnimationClip, timeSeconds: Float, blendFrom: List<Float3>? = null, blendWeight: Float = 1f): AutoRigComponent {
        require(blendWeight.isFinite() && blendWeight in 0f..1f)
        require(blendFrom == null || blendFrom.size == rig.bones.size)
        var result = rig
        clip.tracks.forEach { track ->
            val index = rig.bones.indexOfFirst { it.name.equals(track.boneName, true) }
            require(index >= 0) { "Animation track references missing bone: ${track.boneName}" }
            val sampled = sample(track, timeSeconds.coerceIn(0f, clip.durationSeconds))
            val source = blendFrom?.get(index)
            fun blend(a: Float, b: Float): Float {
                val delta = ((b - a + 540f) % 360f) - 180f
                return a + delta * blendWeight
            }
            val pose = if (source == null) sampled else Float3(
                blend(source.x, sampled.x), blend(source.y, sampled.y), blend(source.z, sampled.z)
            )
            result = AutoRigging.setBoneRotation(result, index, pose)
        }
        return result
    }

    fun upsertKeyframe(clip: RigAnimationClip, boneName: String, timeSeconds: Float, rotation: Float3): RigAnimationClip {
        require(timeSeconds.isFinite() && timeSeconds >= 0f && timeSeconds <= clip.durationSeconds)
        val existing = clip.tracks.firstOrNull { it.boneName.equals(boneName, true) }
        val frames = (existing?.keyframes.orEmpty().filterNot { abs(it.timeSeconds-timeSeconds) < 0.0001f } +
            BoneAnimationKeyframe(timeSeconds, rotation)).sortedBy { it.timeSeconds }
        val track = BoneAnimationTrack(boneName, frames)
        val tracks = clip.tracks.filterNot { it.boneName.equals(boneName, true) } + track
        return clip.copy(tracks = tracks)
    }
}
