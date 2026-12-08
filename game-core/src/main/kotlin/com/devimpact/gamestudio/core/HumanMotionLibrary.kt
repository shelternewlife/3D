package com.devimpact.gamestudio.core

/**
 * Built-in, deterministic human motion assets. Each entry contains authored joint-pose samples
 * which are expanded into full skeletal animation tracks for the target rig.
 *
 * This is a procedural keyframe library, not a collection of motion-capture recordings.
 */
data class HumanMotionAsset(
    val id: String,
    val name: String,
    val category: String,
    val description: String,
    val durationSeconds: Float,
    val loop: Boolean,
    val framesPerSecond: Int,
    val tags: List<String>
)

private data class HumanMotionFrame(val joints: Map<String, Float3>)

private data class HumanMotionDefinition(
    val asset: HumanMotionAsset,
    val frames: List<HumanMotionFrame>
)

object HumanMotionLibrary {
    private fun p(vararg values: Pair<String, Float3>) = HumanMotionFrame(values.toMap())
    private fun v(x: Float = 0f, y: Float = 0f, z: Float = 0f) = Float3(x, y, z)

    private val definitions = listOf(
        HumanMotionDefinition(
            HumanMotionAsset("idle_relaxed", "Idle Relaxed", "Locomotion", "Subtle breathing and weight shift while standing.", 2f, true, 30, listOf("idle", "breathing", "standing")),
            listOf(
                p("Chest" to v(-1f), "Head" to v(0f, 0f, -1f), "UpperArm_L" to v(z = 2f), "UpperArm_R" to v(z = -2f)),
                p("Chest" to v(1.5f), "Head" to v(0f, 0f, 1f), "UpperArm_L" to v(z = 1f), "UpperArm_R" to v(z = -1f)),
                p("Chest" to v(-1f), "Head" to v(0f, 0f, -1f), "UpperArm_L" to v(z = 2f), "UpperArm_R" to v(z = -2f)),
                p("Chest" to v(1.5f), "Head" to v(0f, 0f, 1f), "UpperArm_L" to v(z = 1f), "UpperArm_R" to v(z = -1f)),
                p("Chest" to v(-1f), "Head" to v(0f, 0f, -1f), "UpperArm_L" to v(z = 2f), "UpperArm_R" to v(z = -2f))
            )
        ),
        HumanMotionDefinition(
            HumanMotionAsset("walk_forward", "Walk Forward", "Locomotion", "Alternating arm and leg gait cycle with torso counter-rotation.", 1f, true, 30, listOf("walk", "forward", "cycle")),
            listOf(
                p("UpperArm_L" to v(z = 24f), "UpperArm_R" to v(z = -24f), "Forearm_L" to v(z = -12f), "Forearm_R" to v(z = -12f), "Thigh_L" to v(z = -27f), "Thigh_R" to v(z = 27f), "Shin_L" to v(z = 8f), "Shin_R" to v(z = 4f), "Foot_L" to v(x = -4f), "Foot_R" to v(x = 4f), "Spine" to v(z = -2f)),
                p("UpperArm_L" to v(z = 3f), "UpperArm_R" to v(z = -3f), "Thigh_L" to v(z = 2f), "Thigh_R" to v(z = -2f), "Shin_L" to v(z = 3f), "Shin_R" to v(z = 3f)),
                p("UpperArm_L" to v(z = -24f), "UpperArm_R" to v(z = 24f), "Forearm_L" to v(z = -12f), "Forearm_R" to v(z = -12f), "Thigh_L" to v(z = 27f), "Thigh_R" to v(z = -27f), "Shin_L" to v(z = 4f), "Shin_R" to v(z = 8f), "Foot_L" to v(x = 4f), "Foot_R" to v(x = -4f), "Spine" to v(z = 2f)),
                p("UpperArm_L" to v(z = -3f), "UpperArm_R" to v(z = 3f), "Thigh_L" to v(z = -2f), "Thigh_R" to v(z = 2f), "Shin_L" to v(z = 3f), "Shin_R" to v(z = 3f)),
                p("UpperArm_L" to v(z = 24f), "UpperArm_R" to v(z = -24f), "Forearm_L" to v(z = -12f), "Forearm_R" to v(z = -12f), "Thigh_L" to v(z = -27f), "Thigh_R" to v(z = 27f), "Shin_L" to v(z = 8f), "Shin_R" to v(z = 4f), "Foot_L" to v(x = -4f), "Foot_R" to v(x = 4f), "Spine" to v(z = -2f))
            )
        ),
        HumanMotionDefinition(
            HumanMotionAsset("run_forward", "Run Forward", "Locomotion", "Faster gait with stronger knee lift, arm drive and forward lean.", 0.72f, true, 30, listOf("run", "sprint", "forward")),
            listOf(
                p("UpperArm_L" to v(z = 48f), "UpperArm_R" to v(z = -48f), "Forearm_L" to v(z = -48f), "Forearm_R" to v(z = -48f), "Thigh_L" to v(z = -42f), "Thigh_R" to v(z = 42f), "Shin_L" to v(z = -35f), "Shin_R" to v(z = -8f), "Spine" to v(z = -9f), "Chest" to v(z = -4f)),
                p("UpperArm_L" to v(z = 5f), "UpperArm_R" to v(z = -5f), "Forearm_L" to v(z = -28f), "Forearm_R" to v(z = -28f), "Thigh_L" to v(z = 4f), "Thigh_R" to v(z = -4f), "Shin_L" to v(z = -12f), "Shin_R" to v(z = -12f), "Spine" to v(z = -7f)),
                p("UpperArm_L" to v(z = -48f), "UpperArm_R" to v(z = 48f), "Forearm_L" to v(z = -48f), "Forearm_R" to v(z = -48f), "Thigh_L" to v(z = 42f), "Thigh_R" to v(z = -42f), "Shin_L" to v(z = -8f), "Shin_R" to v(z = -35f), "Spine" to v(z = -9f), "Chest" to v(z = -4f)),
                p("UpperArm_L" to v(z = -5f), "UpperArm_R" to v(z = 5f), "Forearm_L" to v(z = -28f), "Forearm_R" to v(z = -28f), "Thigh_L" to v(z = -4f), "Thigh_R" to v(z = 4f), "Shin_L" to v(z = -12f), "Shin_R" to v(z = -12f), "Spine" to v(z = -7f)),
                p("UpperArm_L" to v(z = 48f), "UpperArm_R" to v(z = -48f), "Forearm_L" to v(z = -48f), "Forearm_R" to v(z = -48f), "Thigh_L" to v(z = -42f), "Thigh_R" to v(z = 42f), "Shin_L" to v(z = -35f), "Shin_R" to v(z = -8f), "Spine" to v(z = -9f), "Chest" to v(z = -4f))
            )
        ),
        HumanMotionDefinition(
            HumanMotionAsset("jump_up", "Jump", "Locomotion", "Anticipation, take-off, airborne tuck and return to standing.", 1.1f, false, 30, listOf("jump", "airborne", "takeoff")),
            listOf(
                p("Thigh_L" to v(z = -8f), "Thigh_R" to v(z = 8f), "Shin_L" to v(z = 8f), "Shin_R" to v(z = 8f), "Spine" to v(z = 8f)),
                p("UpperArm_L" to v(z = 45f), "UpperArm_R" to v(z = -45f), "Thigh_L" to v(z = -20f), "Thigh_R" to v(z = 20f), "Shin_L" to v(z = -12f), "Shin_R" to v(z = -12f), "Spine" to v(z = -5f)),
                p("UpperArm_L" to v(z = 65f), "UpperArm_R" to v(z = -65f), "Thigh_L" to v(z = -12f), "Thigh_R" to v(z = 12f), "Shin_L" to v(z = -18f), "Shin_R" to v(z = -18f), "Spine" to v(z = -3f)),
                p("UpperArm_L" to v(z = 35f), "UpperArm_R" to v(z = -35f), "Thigh_L" to v(z = -38f), "Thigh_R" to v(z = 38f), "Shin_L" to v(z = -55f), "Shin_R" to v(z = -55f), "Spine" to v(z = 4f)),
                p("UpperArm_L" to v(z = 12f), "UpperArm_R" to v(z = -12f), "Thigh_L" to v(z = -8f), "Thigh_R" to v(z = 8f), "Shin_L" to v(z = 5f), "Shin_R" to v(z = 5f), "Spine" to v(z = 0f))
            )
        ),
        HumanMotionDefinition(
            HumanMotionAsset("fall_back", "Fall / Stumble", "Locomotion", "Loss of balance with arms extending and torso pitching.", 0.9f, false, 30, listOf("fall", "stumble", "balance")),
            listOf(
                p("Spine" to v(z = 0f), "UpperArm_L" to v(z = 0f), "UpperArm_R" to v(z = 0f)),
                p("Spine" to v(z = 16f), "Chest" to v(z = 12f), "UpperArm_L" to v(z = 55f), "UpperArm_R" to v(z = -55f), "Forearm_L" to v(z = -25f), "Forearm_R" to v(z = -25f), "Thigh_L" to v(z = -15f), "Thigh_R" to v(z = 15f)),
                p("Spine" to v(z = 28f), "Chest" to v(z = 18f), "UpperArm_L" to v(z = 72f), "UpperArm_R" to v(z = -72f), "Forearm_L" to v(z = -55f), "Forearm_R" to v(z = -55f), "Thigh_L" to v(z = -25f), "Thigh_R" to v(z = 25f), "Shin_L" to v(z = -25f), "Shin_R" to v(z = -25f)),
                p("Spine" to v(z = 35f), "UpperArm_L" to v(z = 45f), "UpperArm_R" to v(z = -45f), "Forearm_L" to v(z = -40f), "Forearm_R" to v(z = -40f), "Thigh_L" to v(z = -20f), "Thigh_R" to v(z = 20f))
            )
        ),
        HumanMotionDefinition(
            HumanMotionAsset("land_soft", "Soft Landing", "Locomotion", "Absorbs impact through hips, knees and torso before recovery.", 0.65f, false, 30, listOf("land", "impact", "recovery")),
            listOf(
                p("Thigh_L" to v(z = -5f), "Thigh_R" to v(z = 5f)),
                p("Thigh_L" to v(z = -38f), "Thigh_R" to v(z = 38f), "Shin_L" to v(z = -68f), "Shin_R" to v(z = -68f), "Spine" to v(z = 12f), "UpperArm_L" to v(z = 35f), "UpperArm_R" to v(z = -35f)),
                p("Thigh_L" to v(z = -28f), "Thigh_R" to v(z = 28f), "Shin_L" to v(z = -52f), "Shin_R" to v(z = -52f), "Spine" to v(z = 7f)),
                p("Thigh_L" to v(z = -8f), "Thigh_R" to v(z = 8f), "Shin_L" to v(z = -12f), "Shin_R" to v(z = -12f), "Spine" to v(z = 0f))
            )
        ),
        HumanMotionDefinition(
            HumanMotionAsset("crouch_down", "Crouch", "Body", "Controlled lowering of hips with knee and torso flexion.", 0.55f, false, 30, listOf("crouch", "squat", "body")),
            listOf(
                p("Thigh_L" to v(z = 0f), "Thigh_R" to v(z = 0f), "Shin_L" to v(z = 0f), "Shin_R" to v(z = 0f)),
                p("Thigh_L" to v(z = -25f), "Thigh_R" to v(z = 25f), "Shin_L" to v(z = -45f), "Shin_R" to v(z = -45f), "Spine" to v(z = 8f), "Chest" to v(z = 3f)),
                p("Thigh_L" to v(z = -45f), "Thigh_R" to v(z = 45f), "Shin_L" to v(z = -85f), "Shin_R" to v(z = -85f), "Spine" to v(z = 12f), "Chest" to v(z = 5f), "UpperArm_L" to v(z = 15f), "UpperArm_R" to v(z = -15f)),
                p("Thigh_L" to v(z = -45f), "Thigh_R" to v(z = 45f), "Shin_L" to v(z = -85f), "Shin_R" to v(z = -85f), "Spine" to v(z = 12f), "Chest" to v(z = 5f), "UpperArm_L" to v(z = 15f), "UpperArm_R" to v(z = -15f))
            )
        ),
        HumanMotionDefinition(
            HumanMotionAsset("wave_hello", "Wave Hello", "Gesture", "Raises the right arm and waves the forearm and hand.", 1.5f, false, 30, listOf("wave", "hello", "gesture")),
            listOf(
                p("UpperArm_R" to v(z = -8f), "Forearm_R" to v(z = -8f)),
                p("UpperArm_R" to v(z = -95f), "Forearm_R" to v(z = -30f), "Hand_R" to v(z = 12f)),
                p("UpperArm_R" to v(z = -95f), "Forearm_R" to v(z = -60f), "Hand_R" to v(z = -18f)),
                p("UpperArm_R" to v(z = -95f), "Forearm_R" to v(z = -28f), "Hand_R" to v(z = 18f)),
                p("UpperArm_R" to v(z = -8f), "Forearm_R" to v(z = -8f))
            )
        ),
        HumanMotionDefinition(
            HumanMotionAsset("punch_right", "Right Punch", "Combat", "Right-arm punch with shoulder drive, elbow extension and torso rotation.", 0.7f, false, 30, listOf("punch", "combat", "right")),
            listOf(
                p("UpperArm_R" to v(z = -28f), "Forearm_R" to v(z = -90f), "Spine" to v(y = -8f), "UpperArm_L" to v(z = 20f)),
                p("UpperArm_R" to v(z = -48f), "Forearm_R" to v(z = -100f), "Spine" to v(y = -12f), "Chest" to v(y = -6f)),
                p("UpperArm_R" to v(z = -12f), "Forearm_R" to v(z = -8f), "Spine" to v(y = 14f), "Chest" to v(y = 6f), "UpperArm_L" to v(z = 25f)),
                p("UpperArm_R" to v(z = -28f), "Forearm_R" to v(z = -90f), "Spine" to v(y = -8f), "UpperArm_L" to v(z = 20f))
            )
        ),
        HumanMotionDefinition(
            HumanMotionAsset("kick_right", "Right Kick", "Combat", "Right-leg front kick with hip lift, knee extension and recovery.", 0.85f, false, 30, listOf("kick", "combat", "right")),
            listOf(
                p("Thigh_R" to v(z = 0f), "Shin_R" to v(z = 5f), "UpperArm_L" to v(z = 18f), "UpperArm_R" to v(z = -18f)),
                p("Thigh_R" to v(z = -48f), "Shin_R" to v(z = -72f), "Spine" to v(z = -5f)),
                p("Thigh_R" to v(z = -72f), "Shin_R" to v(z = 8f), "Spine" to v(z = -10f), "UpperArm_L" to v(z = 28f), "UpperArm_R" to v(z = -28f)),
                p("Thigh_R" to v(z = -35f), "Shin_R" to v(z = -45f), "Spine" to v(z = -4f)),
                p("Thigh_R" to v(z = 0f), "Shin_R" to v(z = 5f), "Spine" to v(z = 0f))
            )
        ),
        HumanMotionDefinition(
            HumanMotionAsset("dance_groove", "Dance Groove", "Gesture", "Looping full-body groove with alternating arms, hips and knees.", 1.6f, true, 30, listOf("dance", "groove", "full-body")),
            listOf(
                p("UpperArm_L" to v(z = -35f), "UpperArm_R" to v(z = 35f), "Forearm_L" to v(z = -35f), "Forearm_R" to v(z = -35f), "Spine" to v(z = 8f), "Pelvis" to v(z = -8f), "Thigh_L" to v(z = -12f), "Thigh_R" to v(z = 12f)),
                p("UpperArm_L" to v(z = 10f), "UpperArm_R" to v(z = -10f), "Forearm_L" to v(z = -65f), "Forearm_R" to v(z = -65f), "Spine" to v(z = -8f), "Pelvis" to v(z = 8f), "Thigh_L" to v(z = 12f), "Thigh_R" to v(z = -12f)),
                p("UpperArm_L" to v(z = 35f), "UpperArm_R" to v(z = -35f), "Forearm_L" to v(z = -35f), "Forearm_R" to v(z = -35f), "Spine" to v(z = 8f), "Pelvis" to v(z = -8f), "Thigh_L" to v(z = 12f), "Thigh_R" to v(z = -12f)),
                p("UpperArm_L" to v(z = -10f), "UpperArm_R" to v(z = 10f), "Forearm_L" to v(z = -65f), "Forearm_R" to v(z = -65f), "Spine" to v(z = -8f), "Pelvis" to v(z = 8f), "Thigh_L" to v(z = -12f), "Thigh_R" to v(z = 12f)),
                p("UpperArm_L" to v(z = -35f), "UpperArm_R" to v(z = 35f), "Forearm_L" to v(z = -35f), "Forearm_R" to v(z = -35f), "Spine" to v(z = 8f), "Pelvis" to v(z = -8f), "Thigh_L" to v(z = -12f), "Thigh_R" to v(z = 12f))
            )
        ),
        HumanMotionDefinition(
            HumanMotionAsset("look_around", "Look Around", "Gesture", "Natural head and neck scanning with a slight shoulder response.", 2f, true, 30, listOf("look", "head", "gesture")),
            listOf(
                p("Head" to v(y = -28f), "Neck" to v(y = -10f), "Chest" to v(y = -2f)),
                p("Head" to v(y = 0f), "Neck" to v(y = 0f), "Chest" to v(y = 0f)),
                p("Head" to v(y = 28f), "Neck" to v(y = 10f), "Chest" to v(y = 2f)),
                p("Head" to v(y = 0f), "Neck" to v(y = 0f), "Chest" to v(y = 0f)),
                p("Head" to v(y = -28f), "Neck" to v(y = -10f), "Chest" to v(y = -2f))
            )
        )
    )

    fun catalog(): List<HumanMotionAsset> = definitions.map { it.asset }

    fun find(idOrName: String): HumanMotionAsset? = definitions.firstOrNull {
        it.asset.id.equals(idOrName, true) || it.asset.name.equals(idOrName, true)
    }?.asset

    fun createClip(rig: AutoRigComponent, idOrName: String, clipName: String? = null): RigAnimationClip {
        val definition = definitions.firstOrNull {
            it.asset.id.equals(idOrName, true) || it.asset.name.equals(idOrName, true)
        } ?: error("Human motion asset was not found: $idOrName")
        val canonical = rig.bones.associateBy { it.name.lowercase() }
        val required = setOf("pelvis", "spine", "head")
        require(required.all { it in canonical }) {
            "This motion library currently targets the GPlatform humanoid rig (Pelvis, Spine and Head bones are required)."
        }
        val duration = definition.asset.durationSeconds
        val frames = definition.frames
        val tracks = rig.bones.map { bone ->
            val keys = frames.mapIndexed { index, frame ->
                val time = duration * index.toFloat() / (frames.size - 1).toFloat()
                val offset = frame.joints[bone.name] ?: frame.joints.entries.firstOrNull { it.key.equals(bone.name, true) }?.value ?: Float3()
                val base = bone.rotationDegrees
                BoneAnimationKeyframe(time, Float3(base.x + offset.x, base.y + offset.y, base.z + offset.z))
            }
            BoneAnimationTrack(bone.name, keys)
        }
        return RigAnimationClip(
            name = (clipName ?: definition.asset.name).trim().take(80),
            durationSeconds = duration,
            tracks = tracks,
            framesPerSecond = definition.asset.framesPerSecond
        )
    }
}
