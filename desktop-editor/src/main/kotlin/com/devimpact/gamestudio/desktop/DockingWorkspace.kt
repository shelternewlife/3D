package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.util.prefs.Preferences
import kotlin.math.roundToInt

@Serializable internal enum class DockAxis { HORIZONTAL, VERTICAL }
@Serializable internal enum class DockZone { CENTER, LEFT, RIGHT, TOP, BOTTOM }
@Serializable internal sealed interface DockNode
@Serializable @SerialName("tabs") internal data class DockTabs(val panelIds: List<String>, val activePanelId: String) : DockNode
@Serializable @SerialName("split") internal data class DockSplit(val axis: DockAxis, val first: DockNode, val second: DockNode, val ratio: Float) : DockNode
@Serializable internal data class FloatingDockPanel(val panelId: String, val x: Int = 180, val y: Int = 120, val width: Int = 420, val height: Int = 360)
@Serializable internal data class DockWorkspaceLayout(val schemaVersion: Int = 1, val root: DockNode, val floating: List<FloatingDockPanel> = emptyList(), val hiddenPanelIds: Set<String> = emptySet())
internal data class DockPanelSpec(val id: String, val title: String, val content: @Composable () -> Unit)

internal object DockWorkspaceModel {
    fun defaultLayout() = DockWorkspaceLayout(root = DockSplit(DockAxis.HORIZONTAL,
        DockSplit(DockAxis.HORIZONTAL, DockTabs(listOf("hierarchy"), "hierarchy"), DockTabs(listOf("viewport"), "viewport"), .25f),
        DockTabs(listOf("properties"), "properties"), .76f))
    fun allIds(node: DockNode): List<String> = when (node) {
        is DockTabs -> node.panelIds
        is DockSplit -> allIds(node.first) + allIds(node.second)
    }
    private fun remove(node: DockNode, id: String): DockNode? = when (node) {
        is DockTabs -> node.panelIds.filterNot { it == id }.takeIf { it.isNotEmpty() }?.let { DockTabs(it, node.activePanelId.takeIf(it::contains) ?: it.first()) }
        is DockSplit -> {
            val a = remove(node.first, id); val b = remove(node.second, id)
            when { a == null -> b; b == null -> a; else -> node.copy(first = a, second = b) }
        }
    }
    private fun insert(node: DockNode, source: String, target: String, zone: DockZone): DockNode = when (node) {
        is DockTabs -> if (target !in node.panelIds) node else when (zone) {
            DockZone.CENTER -> node.copy(panelIds = node.panelIds + source, activePanelId = source)
            DockZone.LEFT, DockZone.RIGHT -> {
                val moving = DockTabs(listOf(source), source)
                DockSplit(DockAxis.HORIZONTAL, if (zone == DockZone.LEFT) moving else node, if (zone == DockZone.LEFT) node else moving, .30f)
            }
            DockZone.TOP, DockZone.BOTTOM -> {
                val moving = DockTabs(listOf(source), source)
                DockSplit(DockAxis.VERTICAL, if (zone == DockZone.TOP) moving else node, if (zone == DockZone.TOP) node else moving, .30f)
            }
        }
        is DockSplit -> {
            val a = insert(node.first, source, target, zone)
            if (a != node.first) node.copy(first = a) else {
                val b = insert(node.second, source, target, zone)
                if (b != node.second) node.copy(second = b) else node
            }
        }
    }
    fun dock(layout: DockWorkspaceLayout, source: String, target: String, zone: DockZone): DockWorkspaceLayout {
        if (source == target) return layout
        val root = remove(layout.root, source) ?: DockTabs(emptyList(), "")
        return layout.copy(root = insert(root, source, target, zone), floating = layout.floating.filterNot { it.panelId == source }, hiddenPanelIds = layout.hiddenPanelIds - source)
    }
    fun float(layout: DockWorkspaceLayout, id: String) = if (layout.floating.any { it.panelId == id }) layout else layout.copy(
        root = remove(layout.root, id) ?: DockTabs(emptyList(), ""), floating = layout.floating + FloatingDockPanel(id), hiddenPanelIds = layout.hiddenPanelIds - id)
    fun close(layout: DockWorkspaceLayout, id: String) = layout.copy(
        root = remove(layout.root, id) ?: DockTabs(emptyList(), ""), floating = layout.floating.filterNot { it.panelId == id }, hiddenPanelIds = layout.hiddenPanelIds + id)
    fun reopen(layout: DockWorkspaceLayout, id: String, target: String?): DockWorkspaceLayout {
        if (id !in layout.hiddenPanelIds) return layout
        val clean = layout.copy(hiddenPanelIds = layout.hiddenPanelIds - id)
        val dest = target?.takeIf { it in allIds(clean.root) } ?: allIds(clean.root).firstOrNull()
        return if (dest == null) clean.copy(root = DockTabs(listOf(id), id)) else dock(clean, id, dest, DockZone.CENTER)
    }
    fun select(node: DockNode, id: String): DockNode = when (node) {
        is DockTabs -> if (id in node.panelIds) node.copy(activePanelId = id) else node
        is DockSplit -> node.copy(first = select(node.first, id), second = select(node.second, id))
    }
    fun moveTab(node: DockNode, id: String, delta: Int): DockNode = when (node) {
        is DockTabs -> {
            val index = node.panelIds.indexOf(id)
            if (index < 0) node else {
                val values = node.panelIds.toMutableList()
                val item = values.removeAt(index)
                values.add((index + delta).coerceIn(0, values.size), item)
                node.copy(panelIds = values)
            }
        }
        is DockSplit -> node.copy(first = moveTab(node.first, id, delta), second = moveTab(node.second, id, delta))
    }
    fun resize(node: DockNode, path: List<Int>, ratio: Float): DockNode {
        if (path.isEmpty()) return if (node is DockSplit) node.copy(ratio = ratio.coerceIn(.12f, .88f)) else node
        if (node !is DockSplit) return node
        return if (path.first() == 0) node.copy(first = resize(node.first, path.drop(1), ratio)) else node.copy(second = resize(node.second, path.drop(1), ratio))
    }
    fun validate(layout: DockWorkspaceLayout, ids: Set<String>): DockWorkspaceLayout {
        fun clean(node: DockNode, allowed: Set<String>): DockNode? = when (node) {
            is DockTabs -> node.panelIds.filter { it in allowed }.distinct().takeIf { it.isNotEmpty() }?.let { DockTabs(it, node.activePanelId.takeIf(it::contains) ?: it.first()) }
            is DockSplit -> {
                val a = clean(node.first, allowed); val b = clean(node.second, allowed)
                when { a == null -> b; b == null -> a; else -> node.copy(first = a, second = b, ratio = node.ratio.coerceIn(.12f, .88f)) }
            }
        }
        val floatingIds = layout.floating.map { it.panelId }.filter { it in ids }.toSet()
        val root = clean(layout.root, ids - floatingIds - layout.hiddenPanelIds) ?: DockTabs(emptyList(), "")
        val seen = mutableSetOf<String>()
        fun unique(node: DockNode): DockNode = when (node) {
            is DockTabs -> node.panelIds.filter(seen::add).let { DockTabs(it, node.activePanelId.takeIf(it::contains) ?: it.firstOrNull().orEmpty()) }
            is DockSplit -> {
                val a = unique(node.first); val b = unique(node.second)
                when { a is DockTabs && a.panelIds.isEmpty() -> b; b is DockTabs && b.panelIds.isEmpty() -> a; else -> node.copy(first = a, second = b) }
            }
        }
        val safe = unique(root); val docked = allIds(safe).toSet()
        val floats = layout.floating.filter { it.panelId in ids && it.panelId !in docked && it.panelId !in layout.hiddenPanelIds }.distinctBy { it.panelId }
            .map { it.copy(width = it.width.coerceIn(220, 1600), height = it.height.coerceIn(160, 1200)) }
        return DockWorkspaceLayout(1, safe, floats, layout.hiddenPanelIds.intersect(ids))
    }
    fun includeUnplacedPanels(layout: DockWorkspaceLayout, ids: Set<String>): DockWorkspaceLayout {
        var result = validate(layout, ids)
        val placed = (allIds(result.root) + result.floating.map { it.panelId } + result.hiddenPanelIds).toSet()
        ids.filterNot { it in placed }.sorted().forEach { id ->
            val existingIds = allIds(result.root)
            val target = "viewport".takeIf { it in existingIds } ?: existingIds.firstOrNull()
            result = if (target == null) result.copy(root = DockTabs(listOf(id), id))
                else dock(result, id, target, DockZone.CENTER)
        }
        return result
    }

    fun moveFloat(layout: DockWorkspaceLayout, id: String, dx: Int, dy: Int) = layout.copy(floating = layout.floating.map { if (it.panelId == id) it.copy(x = (it.x + dx).coerceAtLeast(0), y = (it.y + dy).coerceAtLeast(0)) else it })
    fun resizeFloat(layout: DockWorkspaceLayout, id: String, dw: Int, dh: Int) = layout.copy(floating = layout.floating.map { if (it.panelId == id) it.copy(width = (it.width + dw).coerceIn(220, 1600), height = (it.height + dh).coerceIn(160, 1200)) else it })
}

private object DockWorkspaceStore {
    private const val KEY = "character.creator.docking.layout.v1"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; classDiscriminator = "kind" }
    private val prefs = Preferences.userNodeForPackage(DockWorkspaceStore::class.java)
    fun load(ids: Set<String>): DockWorkspaceLayout = runCatching {
        val raw = prefs.get(KEY, null) ?: return@runCatching DockWorkspaceModel.includeUnplacedPanels(DockWorkspaceModel.defaultLayout(), ids)
        val parsed = json.decodeFromString<DockWorkspaceLayout>(raw)
        require(parsed.schemaVersion == 1)
        DockWorkspaceModel.includeUnplacedPanels(parsed, ids)
    }.getOrElse { DockWorkspaceModel.includeUnplacedPanels(DockWorkspaceModel.defaultLayout(), ids) }
    fun save(layout: DockWorkspaceLayout) { runCatching { prefs.put(KEY, json.encodeToString(layout)); prefs.flush() } }
}

@Composable
internal fun DockingWorkspace(modifier: Modifier = Modifier, panelDefinitions: List<DockPanelSpec>) {
    val panels = panelDefinitions.associateBy { it.id }
    val ids = remember(panels.keys) { panels.keys }
    var layout by remember { mutableStateOf(DockWorkspaceStore.load(ids)) }
    val undo = remember { mutableStateListOf<DockWorkspaceLayout>() }
    val redo = remember { mutableStateListOf<DockWorkspaceLayout>() }
    val headerBounds = remember { mutableStateMapOf<String, Rect>() }
    val panelBounds = remember { mutableStateMapOf<String, Rect>() }
    var dragged by remember { mutableStateOf<String?>(null) }
    var target by remember { mutableStateOf<Pair<String, DockZone>?>(null) }
    var panelMenu by remember { mutableStateOf(false) }
    fun commit(next: DockWorkspaceLayout) {
        if (next == layout) return
        undo.add(layout); if (undo.size > 40) undo.removeAt(0)
        redo.clear(); layout = DockWorkspaceModel.validate(next, ids); DockWorkspaceStore.save(layout)
    }
    fun endDrag(source: String) {
        target?.let { commit(DockWorkspaceModel.dock(layout, source, it.first, it.second)) }
        dragged = null; target = null
    }

    @Composable
    fun Panel(id: String, modifier: Modifier) {
        val spec = panels[id] ?: return
        Column(modifier.fillMaxSize().background(Color(0xFF202630)).onGloballyPositioned { panelBounds[id] = it.boundsInRoot() }) {
            Row(Modifier.fillMaxWidth().background(if (target?.first == id) Color(0xFF34516D) else Color(0xFF293442))
                .onGloballyPositioned { headerBounds[id] = it.boundsInRoot() }
                .pointerInput(id) {
                    detectDragGestures(onDragStart = { dragged = id }, onDragEnd = { endDrag(id) },
                        onDragCancel = { dragged = null; target = null }, onDrag = { change, _ ->
                            change.consume()
                            val rect = headerBounds[id]
                            if (rect != null) {
                                val point = rect.topLeft + change.position
                                val hit = panelBounds.entries.firstOrNull { (other, bounds) -> other != id && bounds.contains(point) }
                                target = hit?.let { (other, bounds) ->
                                    val x = (point.x - bounds.left) / bounds.width
                                    val y = (point.y - bounds.top) / bounds.height
                                    val zone = when { x < .22f -> DockZone.LEFT; x > .78f -> DockZone.RIGHT; y < .24f -> DockZone.TOP; y > .76f -> DockZone.BOTTOM; else -> DockZone.CENTER }
                                    other to zone
                                }
                            }
                        })
                }.padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(spec.title, color = Color.White, modifier = Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                TextButton(onClick = { commit(DockWorkspaceModel.float(layout, id)) }, contentPadding = PaddingValues(3.dp)) { Text("Float") }
                TextButton(onClick = { commit(DockWorkspaceModel.close(layout, id)) }, contentPadding = PaddingValues(3.dp)) { Text("×") }
            }
            Box(Modifier.fillMaxSize().padding(6.dp)) { spec.content() }
        }
    }

    @Composable
    fun Render(node: DockNode, path: List<Int>, modifier: Modifier) {
        when (node) {
            is DockTabs -> {
                val visible = node.panelIds.filter(panels::containsKey)
                if (visible.isEmpty()) Box(modifier.background(Color(0xFF202630)), contentAlignment = Alignment.Center) {
                    Text("Empty area — reopen panels from Window > Panels", color = Color(0xFFADB7C5))
                } else {
                    val active = node.activePanelId.takeIf(visible::contains) ?: visible.first()
                    Column(modifier.background(Color(0xFF202630))) {
                        Row(Modifier.fillMaxWidth().background(Color(0xFF293442)), verticalAlignment = Alignment.CenterVertically) {
                            visible.forEach { id -> TextButton(onClick = { commit(layout.copy(root = DockWorkspaceModel.select(layout.root, id))) }) {
                                Text(panels[id]?.title ?: id, color = if (id == active) Color.White else Color(0xFFADB7C5))
                            } }
                            if (visible.size > 1) {
                                TextButton(onClick = { commit(layout.copy(root = DockWorkspaceModel.moveTab(layout.root, active, -1))) }, contentPadding = PaddingValues(2.dp)) { Text("‹") }
                                TextButton(onClick = { commit(layout.copy(root = DockWorkspaceModel.moveTab(layout.root, active, 1))) }, contentPadding = PaddingValues(2.dp)) { Text("›") }
                            }
                        }
                        Panel(active, Modifier.weight(1f).fillMaxWidth())
                    }
                }
            }
            is DockSplit -> BoxWithConstraints(modifier) {
                val extent = if (node.axis == DockAxis.HORIZONTAL) maxWidth.value else maxHeight.value
                if (node.axis == DockAxis.HORIZONTAL) Row(Modifier.fillMaxSize()) {
                    Render(node.first, path + 0, Modifier.weight(node.ratio).fillMaxHeight())
                    Box(Modifier.width(7.dp).fillMaxHeight().background(Color(0xFF111820)).pointerInput(path, extent) {
                        var before: DockWorkspaceLayout? = null
                        var ratio = node.ratio
                        detectDragGestures(onDragStart = { before = layout }, onDragEnd = {
                            before?.let { if (it != layout) { undo.add(it); redo.clear(); DockWorkspaceStore.save(layout) } }
                            before = null
                        }, onDrag = { change, delta ->
                            change.consume()
                            if (extent > 0f) { ratio = (ratio + delta.x / (extent * density)).coerceIn(.12f, .88f); layout = layout.copy(root = DockWorkspaceModel.resize(layout.root, path, ratio)) }
                        })
                    })
                    Render(node.second, path + 1, Modifier.weight(1f - node.ratio).fillMaxHeight())
                } else Column(Modifier.fillMaxSize()) {
                    Render(node.first, path + 0, Modifier.weight(node.ratio).fillMaxWidth())
                    Box(Modifier.height(7.dp).fillMaxWidth().background(Color(0xFF111820)).pointerInput(path, extent, node.ratio) {
                        var before: DockWorkspaceLayout? = null
                        var ratio = node.ratio
                        detectDragGestures(onDragStart = { before = layout }, onDragEnd = {
                            before?.let { if (it != layout) { undo.add(it); redo.clear(); DockWorkspaceStore.save(layout) } }
                            before = null
                        }, onDrag = { change, delta ->
                            change.consume()
                            if (extent > 0f) { ratio = (ratio + delta.y / (extent * density)).coerceIn(.12f, .88f); layout = layout.copy(root = DockWorkspaceModel.resize(layout.root, path, ratio)) }
                        })
                    })
                    Render(node.second, path + 1, Modifier.weight(1f - node.ratio).fillMaxWidth())
                }
            }
        }
    }

    Column(modifier.fillMaxSize().background(Color(0xFF171A20))) {
        Row(Modifier.fillMaxWidth().background(Color(0xFF202630)), verticalAlignment = Alignment.CenterVertically) {
            Box {
                TextButton(onClick = { panelMenu = true }) { Text("Window ▾", color = Color.White) }
                DropdownMenu(expanded = panelMenu, onDismissRequest = { panelMenu = false }) {
                    panels.values.forEach { spec ->
                        val hidden = spec.id in layout.hiddenPanelIds
                        DropdownMenuItem(text = { Text((if (hidden) "Show " else "Hide ") + spec.title) }, onClick = {
                            commit(if (hidden) DockWorkspaceModel.reopen(layout, spec.id, "viewport") else DockWorkspaceModel.close(layout, spec.id))
                            panelMenu = false
                        })
                    }
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text("Reset Character Creation layout") }, onClick = { commit(DockWorkspaceModel.defaultLayout()); panelMenu = false })
                }
            }
            Spacer(Modifier.weight(1f))
            TextButton(enabled = undo.isNotEmpty(), onClick = { if (undo.isNotEmpty()) { redo.add(layout); layout = undo.removeAt(undo.lastIndex); DockWorkspaceStore.save(layout) } }) { Text("Undo layout") }
            TextButton(enabled = redo.isNotEmpty(), onClick = { if (redo.isNotEmpty()) { undo.add(layout); layout = redo.removeAt(redo.lastIndex); DockWorkspaceStore.save(layout) } }) { Text("Redo layout") }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Render(layout.root, emptyList(), Modifier.fillMaxSize())
            layout.floating.forEach { item ->
                val spec = panels[item.panelId] ?: return@forEach
                Column(Modifier.offset { IntOffset(item.x, item.y) }.size(item.width.dp, item.height.dp)
                    .border(1.dp, Color(0xFF6688AA), RoundedCornerShape(5.dp)).background(Color(0xFF202630))) {
                    Row(Modifier.fillMaxWidth().background(Color(0xFF34465D)).pointerInput(item.panelId) {
                        var before: DockWorkspaceLayout? = null
                        detectDragGestures(onDragStart = { before = layout }, onDragEnd = {
                            before?.let { if (it != layout) { undo.add(it); redo.clear(); DockWorkspaceStore.save(layout) } }; before = null
                        }, onDrag = { change, delta ->
                            change.consume()
                            layout = DockWorkspaceModel.moveFloat(layout, item.panelId, (delta.x / density).roundToInt(), (delta.y / density).roundToInt())
                        })
                    }.padding(5.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(spec.title, color = Color.White, modifier = Modifier.weight(1f))
                        TextButton(onClick = { commit(DockWorkspaceModel.dock(layout, item.panelId, "viewport", DockZone.CENTER)) }) { Text("Dock") }
                        TextButton(onClick = { commit(DockWorkspaceModel.close(layout, item.panelId)) }) { Text("×") }
                    }
                    Box(Modifier.weight(1f).fillMaxWidth().padding(5.dp)) { spec.content() }
                    Box(Modifier.align(Alignment.End).size(18.dp).background(Color(0xFF6688AA)).pointerInput(item.panelId) {
                        var before: DockWorkspaceLayout? = null
                        detectDragGestures(onDragStart = { before = layout }, onDragEnd = {
                            before?.let { if (it != layout) { undo.add(it); redo.clear(); DockWorkspaceStore.save(layout) } }; before = null
                        }, onDrag = { change, delta ->
                            change.consume()
                            layout = DockWorkspaceModel.resizeFloat(layout, item.panelId, (delta.x / density).roundToInt(), (delta.y / density).roundToInt())
                        })
                    })
                }
            }
            if (dragged != null) {
                Text("Drag to a panel header to dock", color = Color.White, modifier = Modifier.align(Alignment.TopCenter).background(Color(0xDD26384B), RoundedCornerShape(4.dp)).padding(7.dp))
                target?.let { (id, zone) ->
                    Text("Dock preview: \${zone.name.lowercase()} of \${panels[id]?.title ?: id}", color = Color.White,
                        modifier = Modifier.align(Alignment.BottomCenter).background(Color(0xDD345C7A), RoundedCornerShape(4.dp)).padding(7.dp))
                }
            }
        }
    }
}
