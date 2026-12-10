package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.*

@Serializable
data class MotionBoneSample3D(val bone: String, val rotation: Float3) {
    init { require(bone.isNotBlank() && bone.length <= 64) }
}

@Serializable
data class MotionFrame3D(
    val timeSeconds: Float,
    val rootTranslation: Float3 = Float3(),
    val bones: List<MotionBoneSample3D>
) {
    init {
        require(timeSeconds.isFinite() && timeSeconds >= 0f)
        require(bones.isNotEmpty() && bones.size <= 128)
        require(bones.map { it.bone.lowercase() }.distinct().size == bones.size)
    }
}

@Serializable
data class MotionCaptureClip3D(
    val formatVersion: Int = 1,
    val name: String,
    val durationSeconds: Float,
    val framesPerSecond: Int,
    val skeleton: List<String>,
    val frames: List<MotionFrame3D>
) {
    init {
        require(formatVersion == 1 && name.isNotBlank() && name.length <= 80)
        require(durationSeconds.isFinite() && durationSeconds > 0f && durationSeconds <= 3600f)
        require(framesPerSecond in 1..240 && skeleton.isNotEmpty() && skeleton.size <= 128)
        require(skeleton.distinctBy { it.lowercase() }.size == skeleton.size)
        require(frames.isNotEmpty() && frames.size <= 200000)
        require(frames.zipWithNext().all { it.first.timeSeconds < it.second.timeSeconds })
        require(frames.last().timeSeconds <= durationSeconds + 0.0001f)
        require(frames.all { frame -> frame.bones.all { sample -> skeleton.any { it.equals(sample.bone, true) } } })
    }
}

@Serializable
data class MotionRetargetProfile3D(
    val sourceToTargetBone: Map<String, String>,
    val translationScale: Float = 1f,
    val rotationScale: Float = 1f
) {
    init {
        require(sourceToTargetBone.isNotEmpty() && sourceToTargetBone.size <= 128)
        require(sourceToTargetBone.keys.all { it.isNotBlank() } && sourceToTargetBone.values.all { it.isNotBlank() })
        require(sourceToTargetBone.values.map { it.lowercase() }.distinct().size == sourceToTargetBone.size)
        require(translationScale.isFinite() && translationScale in 0.01f..100f)
        require(rotationScale.isFinite() && rotationScale in 0f..4f)
    }
}

data class MotionSurfaceSample3D(val point: Float3, val normal: Float3, val surfaceId: String) {
    init {
        require(surfaceId.isNotBlank())
        require(listOf(point.x,point.y,point.z,normal.x,normal.y,normal.z).all { it.isFinite() })
        require(normalLength(normal) > 0.0001f)
    }
    private fun normalLength(v: Float3)=sqrt(v.x*v.x+v.y*v.y+v.z*v.z)
}

/** JSON interchange, temporal filtering and resampling for motion-capture clips. */
object MotionCaptureCodec3D {
    private val json = Json { ignoreUnknownKeys = false; prettyPrint = false; isLenient = false }

    fun importJson(source: String): MotionCaptureClip3D {
        require(source.length in 2..32_000_000) { "Motion file is empty or exceeds 32 MB." }
        return json.decodeFromString<MotionCaptureClip3D>(source)
    }

    fun exportJson(clip: MotionCaptureClip3D): String = json.encodeToString(clip)

    fun smooth(clip: MotionCaptureClip3D, radius: Int = 1): MotionCaptureClip3D {
        require(radius in 0..12)
        if (radius == 0 || clip.frames.size < 3) return clip
        val frames = clip.frames.mapIndexed { index, frame ->
            val from = (index-radius).coerceAtLeast(0)
            val to = (index+radius).coerceAtMost(clip.frames.lastIndex)
            val names = frame.bones.map { it.bone }
            val filtered = names.map { name ->
                val values = (from..to).mapNotNull { i -> clip.frames[i].bones.firstOrNull { it.bone.equals(name,true) }?.rotation }
                MotionBoneSample3D(name, Float3(
                    values.map { it.x }.average().toFloat(),
                    values.map { it.y }.average().toFloat(),
                    values.map { it.z }.average().toFloat()
                ))
            }
            frame.copy(bones=filtered)
        }
        return clip.copy(frames=frames)
    }

    fun resample(clip: MotionCaptureClip3D, framesPerSecond: Int): MotionCaptureClip3D {
        require(framesPerSecond in 1..240)
        val count=(clip.durationSeconds*framesPerSecond).roundToInt().coerceIn(1,200000)
        val frames=(0..count).map { index ->
            val time=min(index.toFloat()/framesPerSecond,clip.durationSeconds)
            val right=clip.frames.indexOfFirst { it.timeSeconds>=time }.let { if(it<0) clip.frames.lastIndex else it }
            val a=clip.frames[(right-1).coerceAtLeast(0)]; val b=clip.frames[right]
            val span=(b.timeSeconds-a.timeSeconds).coerceAtLeast(0.000001f)
            val t=((time-a.timeSeconds)/span).coerceIn(0f,1f)
            val rotations=a.bones.mapNotNull { left ->
                val rightBone=b.bones.firstOrNull { it.bone.equals(left.bone,true) } ?: return@mapNotNull null
                MotionBoneSample3D(left.bone,lerpAngles(left.rotation,rightBone.rotation,t))
            }
            MotionFrame3D(time,a.rootTranslation+(b.rootTranslation-a.rootTranslation)*t,rotations)
        }.distinctBy { (it.timeSeconds*1000000f).roundToInt() }
        return clip.copy(framesPerSecond=framesPerSecond,frames=frames)
    }

    private fun lerpAngles(a: Float3,b: Float3,t: Float): Float3 {
        fun angle(x:Float,y:Float):Float=x+(((y-x+540f)%360f)-180f)*t
        return Float3(angle(a.x,b.x),angle(a.y,b.y),angle(a.z,b.z))
    }
}

/** Records live rig poses and root motion into a portable clip. */
class MotionCaptureRecorder3D(private val framesPerSecond: Int = 30, private val maxFrames: Int = 200000) {
    private val frames=mutableListOf<MotionFrame3D>()
    private var recordingName="Capture"
    private var elapsed=0f
    private var nextSample=0f
    init { require(framesPerSecond in 1..240 && maxFrames in 1..200000) }

    fun start(name: String) {
        require(name.isNotBlank() && name.length<=80)
        frames.clear(); recordingName=name; elapsed=0f; nextSample=0f
    }

    fun record(deltaSeconds: Float, rig: AutoRigComponent, rootTranslation: Float3 = Float3()): Boolean {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..0.25f)
        if(frames.size>=maxFrames) return false
        elapsed+=deltaSeconds
        val interval=1f/framesPerSecond
        if(elapsed+0.000001f<nextSample) return false
        val samples=rig.bones.map { MotionBoneSample3D(it.name,it.rotationDegrees) }
        frames+=MotionFrame3D(elapsed,rootTranslation,samples)
        nextSample=elapsed+interval
        return true
    }

    fun finish(): MotionCaptureClip3D {
        require(frames.isNotEmpty()) { "No motion samples have been recorded." }
        val duration=frames.last().timeSeconds.coerceAtLeast(1f/framesPerSecond)
        return MotionCaptureClip3D(name=recordingName,durationSeconds=duration,framesPerSecond=framesPerSecond,
            skeleton=frames.first().bones.map { it.bone },frames=frames.toList())
    }

    fun frameCount()=frames.size
    fun clear() { frames.clear(); elapsed=0f; nextSample=0f }
}

/** Maps captured source joints onto a target rig by explicit names and applies scale correction. */
object MotionRetargeter3D {
    fun retargetRootMotion(source: MotionCaptureClip3D, profile: MotionRetargetProfile3D): List<Float3> =\n        source.frames.map { it.rootTranslation * profile.translationScale }\n\n    fun retarget(source: MotionCaptureClip3D, target: AutoRigComponent, profile: MotionRetargetProfile3D): RigAnimationClip {
        val targetNames=target.bones.map { it.name.lowercase() }.toSet()
        require(profile.sourceToTargetBone.values.all { it.lowercase() in targetNames }) {
            "Retarget profile references a target bone that does not exist."
        }
        val tracks=profile.sourceToTargetBone.mapNotNull { (sourceName,targetName) ->
            val frames=source.frames.mapNotNull { frame ->
                frame.bones.firstOrNull { it.bone.equals(sourceName,true) }?.let { sample ->
                    BoneAnimationKeyframe(frame.timeSeconds,Float3(
                        sample.rotation.x*profile.rotationScale,
                        sample.rotation.y*profile.rotationScale,
                        sample.rotation.z*profile.rotationScale
                    ))
                }
            }
            if(frames.isEmpty()) null else BoneAnimationTrack(targetName,frames)
        }
        require(tracks.isNotEmpty()) { "No source joints matched the retarget profile." }
        return RigAnimationClip(source.name,source.durationSeconds,tracks,source.framesPerSecond)
    }
}

/** Stateful animation blending, pose application, end-effector IK and surface grounding. */
class SkeletalMotionController3D(
    private val bindRig: AutoRigComponent,
    private val transitionSeconds: Float = 0.18f
) {
    private val clips=linkedMapOf<String,RigAnimationClip>()
    private var currentClip: RigAnimationClip?=null
    private var playbackTime=0f
    private var transitionFrom: List<Float3>?=null
    private var transitionElapsed=0f
    private var transitionDuration=0f
    private var currentRig=bindRig

    init { require(transitionSeconds.isFinite() && transitionSeconds in 0f..5f) }

    fun addClip(clip: RigAnimationClip) {
        clip.tracks.forEach { track -> require(bindRig.bones.any { it.name.equals(track.boneName,true) }) {
            "Animation track references a missing target joint: ${track.boneName}"
        } }
        clips[clip.name.lowercase()]=clip
    }

    fun play(name: String, transition: Float = transitionSeconds, restart: Boolean = true) {
        require(transition.isFinite() && transition in 0f..5f)
        val next=clips[name.lowercase()] ?: error("Animation clip was not registered: $name")
        if(currentClip?.name.equals(next.name,true) && !restart) return
        transitionFrom=currentRig.bones.map { it.rotationDegrees }
        transitionElapsed=0f; transitionDuration=transition
        playbackTime=0f; currentClip=next
    }

    fun update(deltaSeconds: Float, speed: Float = 1f): AutoRigComponent {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..0.25f && speed.isFinite() && speed in 0f..20f)
        val clip=currentClip ?: return currentRig
        playbackTime+=deltaSeconds*speed
        val time=if(clip.tracks.isNotEmpty()) {
            if(playbackTime>clip.durationSeconds) playbackTime%clip.durationSeconds else playbackTime
        } else playbackTime
        val blend=if(transitionDuration<=0f) 1f else (transitionElapsed/transitionDuration).coerceIn(0f,1f)
        currentRig=RigAnimation.evaluate(bindRig,clip,time,transitionFrom,blend)
        if(transitionElapsed<transitionDuration) transitionElapsed=(transitionElapsed+deltaSeconds).coerceAtMost(transitionDuration)
        if(transitionElapsed>=transitionDuration) transitionFrom=null
        return currentRig
    }

    fun setPose(pose: List<Float3>) {
        require(pose.size==bindRig.bones.size)
        currentRig=bindRig.bones.indices.fold(bindRig) { rig,index -> AutoRigging.setBoneRotation(rig,index,pose[index]) }
        transitionFrom=null; transitionElapsed=transitionDuration
    }

    fun solveHand(side: String, targetLocal: Float3, poleWorld: Float3? = null, iterations: Int = 40): AutoRigComponent {
        require(side=="L" || side=="R")
        val names=listOf("UpperArm_$side","Forearm_$side","Hand_$side")
        return solveNamedChain(names,targetLocal,poleWorld,iterations)
    }

    fun solveFoot(side: String, targetWorld: Float3, poleWorld: Float3? = null, iterations: Int = 40): AutoRigComponent {
        require(side=="L" || side=="R")
        val names=listOf("Thigh_$side","Shin_$side","Foot_$side")
        return solveNamedChain(names,targetWorld,poleWorld,iterations)
    }

    fun groundFeet(sampleSurface: (Float3)->MotionSurfaceSample3D?, soleOffset: Float = 0.025f, weight: Float = 1f): AutoRigComponent {
        require(soleOffset.isFinite() && soleOffset in -0.1f..0.2f && weight.isFinite() && weight in 0f..1f)
        listOf("L","R").forEach { side ->
            val footIndex=currentRig.bones.indexOfFirst { it.name.equals("Foot_$side",true) }
            if(footIndex<0) return@forEach
            val foot=AutoRigging.posedTail(currentRig,footIndex)
            val contact=sampleSurface(foot) ?: return@forEach
            val normalLength=sqrt(contact.normal.x*contact.normal.x+contact.normal.y*contact.normal.y+contact.normal.z*contact.normal.z)
            val normal=Float3(contact.normal.x/normalLength,contact.normal.y/normalLength,contact.normal.z/normalLength)
            val target=contact.point+normal*soleOffset
            val corrected=foot+(target-foot)*weight
            solveFoot(side,corrected)
        }
        return currentRig
    }

    fun pose(): AutoRigComponent=currentRig
    fun activeClipName()=currentClip?.name
    fun playbackPosition()=playbackTime

    private fun solveNamedChain(names: List<String>,target: Float3,pole: Float3?,iterations: Int): AutoRigComponent {
        val indices=names.map { name -> currentRig.bones.indexOfFirst { it.name.equals(name,true) } }
        require(indices.all { it>=0 }) { "Rig does not contain the complete IK chain: ${names.joinToString(" -> ")}" }
        currentRig=AutoRigging.solveChainIk(currentRig,indices,target,iterations,pole)
        return currentRig
    }
}

/** Drives imported glTF skeletal clips through evaluated node transforms and skin palettes. */
class GltfSkeletalAnimationPlayer3D(private val model: GltfModel) {
    var timeSeconds: Float=0f
        private set
    var primaryAnimation: Int=0
        private set
    var secondaryAnimation: Int=-1
        private set
    var blendWeight: Float=0f
        private set

    fun play(animationIndex: Int, restart: Boolean = true) {
        require(animationIndex in model.animations.indices)
        if(restart || primaryAnimation!=animationIndex) timeSeconds=0f
        primaryAnimation=animationIndex; secondaryAnimation=-1; blendWeight=0f
    }

    fun blendTo(animationIndex: Int, weight: Float) {
        require(animationIndex in model.animations.indices && weight.isFinite() && weight in 0f..1f)
        secondaryAnimation=animationIndex; blendWeight=weight
    }

    fun update(deltaSeconds: Float, speed: Float = 1f, loop: Boolean = true): GltfPose {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..0.25f && speed.isFinite() && speed in 0f..20f)
        timeSeconds+=deltaSeconds*speed
        val duration=model.animations.getOrNull(primaryAnimation)?.durationSeconds ?: 0f
        if(loop && duration>0f) timeSeconds%=duration
        else if(duration>0f) timeSeconds=timeSeconds.coerceAtMost(duration)
        return GltfSkinning.evaluate(model,timeSeconds,primaryAnimation,secondaryAnimation,blendWeight)
    }

    fun seek(time: Float): GltfPose {
        require(time.isFinite() && time>=0f)
        timeSeconds=time
        return GltfSkinning.evaluate(model,timeSeconds,primaryAnimation,secondaryAnimation,blendWeight)
    }
}
