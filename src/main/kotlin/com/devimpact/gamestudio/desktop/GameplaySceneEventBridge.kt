package com.devimpact.gamestudio.desktop

import com.devimpact.gamestudio.core.*

/** Dispatches authored gameplay events from the actual scene simulation update. */
internal class GameplaySceneEventBridge {
    private data class Target(var transform: ObjectTransform, var active: Boolean)
    private data class Entry(
        val source: String,
        val target: Target,
        val runtime: GameplayScriptRuntime,
        val pluginApiRevision: Long,
        var lastSceneInputTransform: ObjectTransform?,
        var lastOutputTransform: ObjectTransform? = null,
        var started: Boolean = false,
        var wasActive: Boolean = false
    )
    private val entries = mutableMapOf<String, Entry>()
    private val failedSources = mutableMapOf<String, String>()

    fun update(document: GameObjectSceneDocument, deltaSeconds: Float): GameObjectSceneDocument {
        val liveIds = document.objects.mapTo(mutableSetOf()) { it.id }
        entries.keys.retainAll(liveIds)
        failedSources.keys.retainAll(liveIds)
        val changed = document.objects.map { obj ->
            val component = obj.script?.takeIf { it.enabled }
            if (component == null || !isGameplayDsl(component.source)) {
                entries.remove(obj.id); failedSources.remove(obj.id)
                return@map obj
            }
            val entry = entries[obj.id]?.takeIf { it.source == component.source && it.pluginApiRevision == GameplayPluginManagerRegistry.revision } ?: run {
                entries.remove(obj.id)
                runCatching { createEntry(obj, component.source) }.getOrElse { failure ->
                    val reason = failure.message ?: failure.javaClass.simpleName
                    if (failedSources[obj.id] != component.source) {
                        failedSources[obj.id] = component.source
                        ConsoleLogStore.error("Gameplay Script", "Compile failed for ${obj.name}: $reason")
                    }
                    return@map obj
                }.also { entries[obj.id] = it }
            }
            if (entry.lastSceneInputTransform == null || obj.transform != entry.lastSceneInputTransform) {
                entry.target.transform = obj.transform
                entry.lastSceneInputTransform = obj.transform
            }
            entry.target.active = obj.active
            runCatching {
                if (obj.active && !entry.started) {
                    entry.runtime.dispatch("START", obj.id)
                    entry.started = true
                }
                if (obj.active) {
                    if (!entry.wasActive) entry.runtime.dispatch("ENABLE", obj.id)
                    if (deltaSeconds > 0f) entry.runtime.dispatch("UPDATE", obj.id)
                } else if (entry.wasActive) entry.runtime.dispatch("DISABLE", obj.id)
            }.onFailure { failure ->
                ConsoleLogStore.error("Gameplay Script", "Runtime error in ${obj.name}: ${failure.message}")
            }
            entry.wasActive = obj.active
            entry.lastOutputTransform = entry.target.transform
            obj.copy(transform = entry.target.transform, active = entry.target.active)
        }
        return if (changed == document.objects) document else document.copy(objects = changed)
    }

    private fun createEntry(obj: GameObject, source: String): Entry {
        val program = GameplayScriptCompiler.compile(source)
        val target = Target(obj.transform, obj.active)
        val api = GameplayPluginManagerRegistry.apiBindings().toMutableMap().apply { putAll(mapOf<String, (List<Double>) -> Double>(
            "set_position" to { args ->
                require(args.size == 3) { "set_position requires x y z." }
                target.transform = target.transform.copy(position = Float3(args[0].toFloat(), args[1].toFloat(), args[2].toFloat()))
                1.0
            },
            "translate" to { args ->
                require(args.size == 3) { "translate requires x y z." }
                val p = target.transform.position
                target.transform = target.transform.copy(position = Float3(p.x + args[0].toFloat(), p.y + args[1].toFloat(), p.z + args[2].toFloat()))
                1.0
            },
            "set_rotation" to { args ->
                require(args.size == 3) { "set_rotation requires x y z." }
                target.transform = target.transform.copy(rotationDegrees = Float3(args[0].toFloat(), args[1].toFloat(), args[2].toFloat()))
                1.0
            },
            "set_scale" to { args ->
                require(args.size == 3 && args.all { it > 0.0 }) { "set_scale requires three positive values." }
                target.transform = target.transform.copy(scale = Float3(args[0].toFloat(), args[1].toFloat(), args[2].toFloat()))
                1.0
            },
            "set_active" to { args ->
                require(args.size == 1) { "set_active requires 1 or 0." }
                target.active = args[0] != 0.0
                1.0
            },
            "log" to { args ->
                ConsoleLogStore.info("Gameplay Script", "${obj.name}: ${args.joinToString()}")
                0.0
            }
        )) }
        return Entry(source, target, GameplayScriptRuntime(program, api), GameplayPluginManagerRegistry.revision, lastSceneInputTransform = obj.transform)
    }

    private fun isGameplayDsl(source: String): Boolean = source.lineSequence().any { line ->
        val value = line.trim()
        value.startsWith("on ") || value.startsWith("var ") || value.startsWith("fn ") || value.startsWith("bind ")
    }
}
