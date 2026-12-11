package com.devimpact.gamestudio.core

/**
 * Runtime-facing adapters for gameplay authoring data. These classes deliberately
 * accept host callbacks: the desktop/mobile game host supplies its real audio,
 * action and animation backends, while the shared layer owns routing and state.
 */

class GameplayAudioEventDispatcher(
    private val router: AudioEventRouter,
    private val play: (AudioEventPlayback) -> Unit
) {
    fun advance(deltaSeconds: Float) = router.advance(deltaSeconds)

    /** Dispatches every matching event to the host audio backend, not just a returned list. */
    fun dispatch(eventName: String, sourceObjectId: String? = null): Int {
        val requests = router.emit(eventName, sourceObjectId)
        requests.forEach(play)
        return requests.size
    }
}

data class RuntimeHudElement(
    val definition: HudElementDefinition,
    val resolvedText: String
)

/** Runtime model for visible HUD data and actionable menu items. */
class GameplayUiRuntime(
    private val document: GameplayUiDocument,
    private val actionHandler: (String) -> Boolean
) {
    private val values = linkedMapOf<String, String>()

    fun setValue(key: String, value: String) {
        require(key.isNotBlank())
        values[key] = value
    }

    fun setValues(next: Map<String, String>) {
        require(next.keys.all { it.isNotBlank() })
        values.clear()
        values.putAll(next)
    }

    fun visibleHud(): List<RuntimeHudElement> = document.hud.asSequence()
        .filter { it.visible }
        .map { element -> RuntimeHudElement(element, resolveTemplate(element.text)) }
        .toList()

    fun activateMenuItem(itemId: String): Boolean {
        val item = findMenuItem(document.menus, itemId) ?: return false
        return item.enabled && actionHandler(item.action)
    }

    fun buttonStyle(): UiButtonStyle = document.buttonStyle

    private fun resolveTemplate(template: String): String =
        Regex("\\{([A-Za-z0-9_.-]+)}").replace(template) { match ->
            values[match.groupValues[1]] ?: ""
        }

    private fun findMenuItem(items: List<UiMenuItemDefinition>, id: String): UiMenuItemDefinition? {
        items.forEach { item ->
            if (item.id == id) return item
            findMenuItem(item.children, id)?.let { return it }
        }
        return null
    }
}

/** One independent behavior-tree instance per live character. */
class CharacterBehaviorRuntimeRegistry {
    private val runtimes = linkedMapOf<String, BehaviorTreeRuntime>()

    fun attach(characterId: String, definition: BehaviorTreeDefinition) {
        require(characterId.isNotBlank())
        runtimes[characterId] = BehaviorTreeRuntime(definition)
    }

    fun detach(characterId: String): Boolean = runtimes.remove(characterId) != null

    fun tick(
        characterId: String,
        numericBlackboard: Map<String, Float>,
        deltaSeconds: Float,
        executeGameAction: (String) -> BehaviorStatus
    ): BehaviorStatus? {
        val runtime = runtimes[characterId] ?: return null
        return runtime.tick(BehaviorTreeContext(numericBlackboard, deltaSeconds, executeGameAction))
    }

    fun reset(characterId: String) {
        runtimes[characterId]?.reset()
    }

    fun attachedCharacters(): Set<String> = runtimes.keys.toSet()
}

data class AnimationPlaybackCommand(
    val stateId: String,
    val clipName: String,
    val stateTimeSeconds: Float,
    val previousClipName: String?,
    val blendWeight: Float
)

/**
 * Binds graph states to actual animation clip identifiers. The game host resolves
 * clip identifiers against its asset/rig player and applies the returned blend.
 */
class CharacterAnimationGraphRuntime(
    private val graph: CharacterStateGraph,
    private val clipByState: Map<String, String>,
    initialState: String
) {
    private var currentState = initialState
    private var previousClip: String? = null
    private var stateTime = 0f
    private var blendDuration = 0f
    private var blendElapsed = 0f

    init {
        require(graph.nodes.any { it.id == initialState })
        require(graph.nodes.all { it.id in clipByState && !clipByState[it.id].isNullOrBlank() })
    }

    fun update(parameters: Map<String, Float>, deltaSeconds: Float): AnimationPlaybackCommand {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..2f)
        val transition = graph.nextState(currentState, parameters)
        if (transition != null) {
            previousClip = clipByState.getValue(currentState)
            currentState = transition.to
            stateTime = 0f
            blendDuration = transition.blendSeconds
            blendElapsed = 0f
        } else {
            stateTime += deltaSeconds
        }
        if (previousClip != null) {
            blendElapsed = (blendElapsed + deltaSeconds).coerceAtMost(blendDuration)
            if (blendDuration <= 0f || blendElapsed >= blendDuration) previousClip = null
        }
        val weight = if (previousClip == null || blendDuration <= 0f) 1f
            else (blendElapsed / blendDuration).coerceIn(0f, 1f)
        return AnimationPlaybackCommand(
            currentState, clipByState.getValue(currentState), stateTime,
            previousClip, weight
        )
    }

    fun currentStateId(): String = currentState
}

/** A live, bounded particle simulation that an editor viewport can render each frame. */
class ParticleEffectPreviewRuntime(
    profile: ParticleEmissionProfile3D,
    capacity: Int = 4096,
    seed: Long = 0x50524556L
) {
    private val system = ParticleEffectSystem3D(capacity, seed)
    private var activeProfile = profile

    fun setProfile(profile: ParticleEmissionProfile3D) {
        activeProfile = profile
        system.clear()
    }

    fun burst(origin: Vec3, count: Int): Int =
        system.emitConfigured(activeProfile, origin, count)

    fun update(deltaSeconds: Float): List<ParticleEffect3D> = system.update(deltaSeconds)

    fun snapshot(): List<ParticleEffect3D> = system.snapshot()

    fun clear() = system.clear()
}
