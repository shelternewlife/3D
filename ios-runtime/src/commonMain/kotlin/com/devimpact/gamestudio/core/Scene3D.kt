package com.devimpact.gamestudio.core

import kotlin.math.max
import kotlin.math.min

data class Transform3D(
    val position: Vec3 = Vec3(),
    val rotationDegrees: Vec3 = Vec3(),
    val scale: Vec3 = Vec3(1f, 1f, 1f)
) {
    init {
        require(scale.x > 0f && scale.y > 0f && scale.z > 0f)
    }
}

data class Material3D(
    val name: String,
    val baseColor: Vec3,
    val metallic: Float = 0f,
    val roughness: Float = 0.65f,
    val emissive: Vec3 = Vec3(),
    val opacity: Float = 1f
) {
    init {
        require(name.isNotBlank())
        require(metallic in 0f..1f && roughness in 0.04f..1f && opacity.isFinite() && opacity in 0f..1f)
        require(listOf(baseColor.x, baseColor.y, baseColor.z, emissive.x, emissive.y, emissive.z).all { it.isFinite() && it >= 0f })
    }
}

enum class MeshPrimitive { CUBE, SPHERE, PLANE, CAPSULE, CYLINDER }

data class MeshAsset(
    val id: String,
    val primitive: MeshPrimitive,
    val material: Material3D,
    val bounds: Vec3 = Vec3(1f, 1f, 1f),
    val sourceFile: String? = null,
    /** Optional indexed local-space geometry for editable meshes; empty means use primitive geometry. */
    val customVertices: List<Vec3> = emptyList(),
    val customIndices: List<Int> = emptyList()
) {
    init {
        require(id.isNotBlank() && (sourceFile == null || sourceFile.isNotBlank()))
        require(customVertices.isEmpty() == customIndices.isEmpty()) { "Custom mesh vertices and indices must be supplied together." }
        if (customVertices.isNotEmpty()) {
            require(customVertices.size in 3..100_000 && customVertices.all { it.x.isFinite() && it.y.isFinite() && it.z.isFinite() })
            require(customIndices.size in 3..300_000 && customIndices.size % 3 == 0 && customIndices.all { it in customVertices.indices })
        }
    }
}

enum class PhysicsBodyType3D { STATIC, DYNAMIC, KINEMATIC }

data class PhysicsBody3D(
    val type: PhysicsBodyType3D = PhysicsBodyType3D.STATIC,
    val mass: Float = 1f,
    val restitution: Float = 0.1f,
    val friction: Float = 0.5f,
    val usesGravity: Boolean = true,
    val isTrigger: Boolean = false
) {
    init {
        require(mass.isFinite() && mass > 0f)
        require(restitution.isFinite() && restitution in 0f..1f)
        require(friction.isFinite() && friction in 0f..1f)
    }
}

data class SceneNode(
    val id: String,
    val assetId: String,
    var transform: Transform3D = Transform3D(),
    var visible: Boolean = true,
    val children: MutableList<SceneNode> = mutableListOf(),
    var animation: AnimationClip? = null,
    var physics: PhysicsBody3D? = null,
    var renderOrder: Int = 0
) {
    init { require(id.isNotBlank() && assetId.isNotBlank()) }
}

data class CameraRig(
    var style: CameraStyle = CameraStyle.CINEMATIC,
    var camera: Camera3D = Camera3D(Vec3(0f, 5f, 10f), Vec3(0f, 1f, -8f))
) {
    fun follow(snapshot: EngineSnapshot) {
        style = CameraStyle.CINEMATIC
        camera = snapshot.camera
    }
}

data class AnimationKeyframe(val timeSeconds: Float, val transform: Transform3D) {
    init { require(timeSeconds.isFinite() && timeSeconds >= 0f) }
}

data class AnimationClip(val id: String, val durationSeconds: Float, val keyframes: List<AnimationKeyframe>, val loop: Boolean = true) {
    init {
        require(id.isNotBlank() && durationSeconds.isFinite() && durationSeconds > 0f)
        require(keyframes.isNotEmpty())
        require(keyframes.zipWithNext().all { it.first.timeSeconds <= it.second.timeSeconds })
        require(keyframes.all { it.timeSeconds <= durationSeconds })
    }

    fun sample(timeSeconds: Float): Transform3D {
        val time = if (loop) timeSeconds.coerceAtLeast(0f) % durationSeconds else timeSeconds.coerceIn(0f, durationSeconds)
        val nextIndex = keyframes.indexOfFirst { it.timeSeconds >= time }.let { if (it < 0) keyframes.lastIndex else it }
        if (nextIndex == 0) return keyframes.first().transform
        val a = keyframes[nextIndex - 1]
        val b = keyframes[nextIndex]
        val span = (b.timeSeconds - a.timeSeconds).coerceAtLeast(0.0001f)
        val t = ((time - a.timeSeconds) / span).coerceIn(0f, 1f)
        return Transform3D(
            a.transform.position.lerp(b.transform.position, t),
            a.transform.rotationDegrees.lerp(b.transform.rotationDegrees, t),
            a.transform.scale.lerp(b.transform.scale, t)
        )
    }
}

class Animator3D(private val clip: AnimationClip) {
    var timeSeconds: Float = 0f
        private set
    var current: Transform3D = clip.sample(0f)
        private set

    fun update(deltaSeconds: Float): Transform3D {
        if (deltaSeconds.isFinite() && deltaSeconds > 0f) timeSeconds += min(deltaSeconds, 0.1f)
        current = clip.sample(timeSeconds)
        return current
    }

    fun reset() { timeSeconds = 0f; current = clip.sample(0f) }
}

data class Particle3D(val position: Vec3, val velocity: Vec3, val ageSeconds: Float, val lifetimeSeconds: Float)

class ParticleEmitter3D(
    private val capacity: Int = 96,
    private val lifetimeSeconds: Float = 0.8f,
    private val seed: Long = 0x51A7L,
    private val gravity: Float = 4.5f,
    private val startSpeed: Float = 2.4f
) {
    private val particles = mutableListOf<Particle3D>()
    private var randomState = seed
    init { require(capacity in 1..100000 && lifetimeSeconds.isFinite() && lifetimeSeconds > 0f && gravity.isFinite() && gravity >= 0f && startSpeed.isFinite() && startSpeed >= 0f) }

    fun burst(origin: Vec3, count: Int) {
        repeat(count.coerceIn(0, capacity - particles.size)) {
            val vx = randomSigned() * startSpeed
            val vy = startSpeed * (0.5f + randomUnit())
            val vz = randomSigned() * startSpeed
            particles += Particle3D(origin, Vec3(vx, vy, vz), 0f, lifetimeSeconds)
        }
    }

    fun update(deltaSeconds: Float): List<Particle3D> {
        val dt = if (deltaSeconds.isFinite()) deltaSeconds.coerceIn(0f, 0.05f) else 0f
        val next = particles.mapNotNull { p ->
            val age = p.ageSeconds + dt
            if (age >= p.lifetimeSeconds) null
            else p.copy(position = p.position + p.velocity * dt + Vec3(0f, -gravity * dt * dt * 0.5f, 0f), velocity = p.velocity + Vec3(0f, -gravity * dt, 0f), ageSeconds = age)
        }
        particles.clear()
        particles.addAll(next)
        return particles.toList()
    }

    fun snapshot(): List<Particle3D> = particles.toList()
    fun clear() = particles.clear()

    private fun randomUnit(): Float {
        randomState = randomState * 6364136223846793005L + 1442695040888963407L
        return ((randomState ushr 40) and 0xFFFFFF).toFloat() / 0xFFFFFF
    }
    private fun randomSigned() = randomUnit() * 2f - 1f
}

data class AudioCue3D(
    val id: String,
    val file: String,
    val gain: Float = 1f,
    val loop: Boolean = false,
    val positional: Boolean = true
) {
    init {
        require(id.isNotBlank() && file.isNotBlank())
        require(gain.isFinite() && gain in 0f..1f)
    }
}

class Scene3D {
    private val meshes = linkedMapOf<String, MeshAsset>()
    private val roots = linkedMapOf<String, SceneNode>()
    private val audio = linkedMapOf<String, AudioCue3D>()

    fun registerAsset(asset: MeshAsset) {
        require(meshes.putIfAbsent(asset.id, asset) == null) { "Asset already registered: ${asset.id}" }
    }

    fun registerAudioCue(cue: AudioCue3D) {
        require(audio.putIfAbsent(cue.id, cue) == null) { "Audio cue already registered: ${cue.id}" }
    }

    fun audioCues(): List<AudioCue3D> = audio.values.toList()

    fun addNode(node: SceneNode) {
        val subtree = buildList { collectNodes(node, this) }
        require(subtree.all { it.assetId in meshes }) { "A scene node references an unregistered mesh asset." }
        require(subtree.map { it.id }.distinct().size == subtree.size) { "Scene node IDs must be unique within a hierarchy." }
        require(subtree.none { findNode(it.id) != null }) { "A scene node ID is already registered." }
        roots[node.id] = node
    }

    fun addChild(parentId: String, child: SceneNode): Boolean {
        val parent = findNode(parentId) ?: return false
        val subtree = buildList { collectNodes(child, this) }
        require(subtree.all { it.assetId in meshes }) { "A scene node references an unregistered mesh asset." }
        require(subtree.map { it.id }.distinct().size == subtree.size && subtree.none { findNode(it.id) != null }) {
            "Scene node IDs must be unique within the scene."
        }
        parent.children += child
        return true
    }

    fun removeNode(id: String): Boolean {
        if (roots.remove(id) != null) return true
        fun removeFrom(parent: SceneNode): Boolean {
            val child = parent.children.firstOrNull { it.id == id }
            if (child != null) return parent.children.remove(child)
            return parent.children.any { removeFrom(it) }
        }
        return roots.values.any { removeFrom(it) }
    }
    fun asset(id: String): MeshAsset? = meshes[id]

    /** Removes an asset only after every scene node has released its reference. */
    fun removeAsset(id: String): Boolean {
        if (nodes().any { it.assetId == id }) return false
        return meshes.remove(id) != null
    }

    fun nodes(): List<SceneNode> = buildList {
        roots.values.forEach { root -> collectNodes(root, this) }
    }

    fun findNode(id: String): SceneNode? = nodes().firstOrNull { it.id == id }

    fun visibleNodes(): List<Pair<SceneNode, MeshAsset>> = buildList {
        fun collect(node: SceneNode, parentVisible: Boolean) {
            val visible = parentVisible && node.visible
            if (visible) meshes[node.assetId]?.let { add(node to it) }
            node.children.forEach { collect(it, visible) }
        }
        roots.values.forEach { collect(it, true) }
    }

    private fun collectNodes(node: SceneNode, output: MutableList<SceneNode>) {
        output += node
        node.children.forEach { collectNodes(it, output) }
    }

    fun clear() { roots.clear(); meshes.clear(); audio.clear() }
}

private fun Vec3.lerp(other: Vec3, amount: Float) = this + (other - this) * amount.coerceIn(0f, 1f)
