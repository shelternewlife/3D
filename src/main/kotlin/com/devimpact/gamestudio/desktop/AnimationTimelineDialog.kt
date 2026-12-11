package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.devimpact.gamestudio.core.*
import kotlin.math.max

@Composable
internal fun AnimationTimelineDialog(
    scene: GameObjectSceneDocument,
    selectedId: String?,
    onSelect: (String) -> Unit,
    onSceneChange: (GameObjectSceneDocument) -> Unit,
    onDismiss: () -> Unit
) {
    var playhead by remember { mutableFloatStateOf(0f) }
    var selectedKeyframe by remember { mutableIntStateOf(0) }
    var duration by remember(scene) { mutableFloatStateOf(scene.objects.mapNotNull { it.animator?.keyframes?.lastOrNull()?.timeSeconds }.maxOrNull() ?: 5f) }
    var previewPlaying by remember(selectedId) { mutableStateOf(false) }
    var previewOriginalTransform by remember(selectedId) { mutableStateOf<ObjectTransform?>(null) }
    var blendTargetId by remember(selectedId) { mutableStateOf<String?>(null) }
    var blendWeight by remember { mutableFloatStateOf(0.5f) }
    val selected = scene.objects.firstOrNull { it.id == selectedId }
    val animator = selected?.animator
    val frames = animator?.keyframes.orEmpty()
    val maxTime = max(1f, max(duration, frames.lastOrNull()?.timeSeconds ?: 0f))
    val latestScene by rememberUpdatedState(scene)
    val latestSelectedId by rememberUpdatedState(selectedId)
    val latestMaxTime by rememberUpdatedState(maxTime)
    val latestLoop by rememberUpdatedState(animator?.loop ?: true)
    val latestSpeed by rememberUpdatedState(animator?.speed ?: 1f)
    fun samplePose(track: List<AnimationKeyframeComponent>, time: Float): ObjectTransform? {
        if (track.isEmpty()) return null
        val before = track.lastOrNull { it.timeSeconds <= time } ?: track.first()
        val after = track.firstOrNull { it.timeSeconds >= time } ?: track.last()
        val span = (after.timeSeconds - before.timeSeconds).coerceAtLeast(0.0001f)
        val t = if (before === after) 0f else ((time - before.timeSeconds) / span).coerceIn(0f, 1f)
        fun mix(a: Float3, b: Float3) = Float3(a.x+(b.x-a.x)*t, a.y+(b.y-a.y)*t, a.z+(b.z-a.z)*t)
        return ObjectTransform(mix(before.position, after.position), mix(before.rotationDegrees, after.rotationDegrees), mix(before.scale, after.scale))
    }
    LaunchedEffect(previewPlaying, selectedId) {
        if (previewPlaying) {
            var previousFrame = 0L
            while (previewPlaying) {
                withFrameNanos { now ->
                    if (previousFrame == 0L) previousFrame = now
                    val delta = ((now - previousFrame).coerceAtLeast(0L) / 1_000_000_000f).coerceAtMost(0.05f)
                    previousFrame = now
                    val rawTime = playhead + delta * latestSpeed
                    val nextTime = if (rawTime >= latestMaxTime) { if (latestLoop) rawTime % latestMaxTime else latestMaxTime } else rawTime
                    playhead = nextTime
                    val activeId = latestSelectedId
                    val current = latestScene
                    val target = current.objects.firstOrNull { it.id == activeId }
                    val pose = target?.animator?.keyframes?.let { samplePose(it, nextTime) }
                    if (target != null && pose != null) onSceneChange(current.copy(objects = current.objects.map { if (it.id == target.id) it.copy(transform = pose) else it }))
                    if (rawTime >= latestMaxTime && !latestLoop) previewPlaying = false
                }
            }
        }
    }
    fun updateAnimator(next: AnimatorComponent) {
        val id = selected?.id ?: return
        onSceneChange(scene.copy(objects = scene.objects.map { if (it.id == id) it.copy(animator = next) else it }))
    }
    fun applyPose(time: Float) {
        if (selected == null || frames.isEmpty()) return
        val before = frames.lastOrNull { it.timeSeconds <= time } ?: frames.first()
        val after = frames.firstOrNull { it.timeSeconds >= time } ?: frames.last()
        val span = (after.timeSeconds - before.timeSeconds).coerceAtLeast(0.0001f)
        val t = if (before === after) 0f else ((time - before.timeSeconds) / span).coerceIn(0f, 1f)
        fun mix(a: Float3, b: Float3) = Float3(a.x+(b.x-a.x)*t, a.y+(b.y-a.y)*t, a.z+(b.z-a.z)*t)
        val pose = ObjectTransform(mix(before.position, after.position), mix(before.rotationDegrees, after.rotationDegrees), mix(before.scale, after.scale))
        onSceneChange(scene.copy(objects = scene.objects.map { if (it.id == selected.id) it.copy(transform = pose) else it }))
    }

    Dialog(onCloseRequest = onDismiss, title = "Animation Timeline") {
        Surface {
            Column(Modifier.widthIn(min = 760.dp, max = 1080.dp).heightIn(min = 520.dp, max = 760.dp).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("ANIMATION TIMELINE", style = MaterialTheme.typography.titleLarge)
                        Text("Edit real Animator keyframes attached to scene GameObjects", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    var menu by remember { mutableStateOf(false) }
                    Box {
                        OutlinedButton(onClick = { menu = true }) { Text(selected?.name ?: "Select GameObject") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            scene.objects.forEach { obj -> DropdownMenuItem(text = { Text(obj.name) }, onClick = { onSelect(obj.id); selectedKeyframe = 0; playhead = 0f; menu = false }) }
                        }
                    }
                    if (animator == null) Button(enabled = selected != null, onClick = {
                        val id = selected?.id ?: return@Button
                        onSceneChange(scene.copy(objects = scene.objects.map { if (it.id == id) it.copy(animator = AnimatorComponent()) else it }))
                    }) { Text("Add Animator") }
                    else {
                        Text("${frames.size} keyframes")
                        Text("Duration: ${"%.2f".format(maxTime)} s")
                    }
                }
                if (selected == null) {
                    Text("Create or select a GameObject to edit its animation.")
                    Spacer(Modifier.weight(1f))
                } else if (animator == null) {
                    Text("This GameObject has no Animator component. Add Animator to create an editable keyframe track.")
                    Spacer(Modifier.weight(1f))
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text("Playhead", style = MaterialTheme.typography.labelMedium)
                        Slider(value = playhead.coerceIn(0f, maxTime), onValueChange = { playhead = it }, valueRange = 0f..maxTime, modifier = Modifier.weight(1f))
                        Text("${"%.2f".format(playhead)} s")
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                        Button(enabled = !previewPlaying, onClick = {
                            previewOriginalTransform = selected.transform
                            if (playhead >= maxTime) playhead = 0f
                            previewPlaying = true
                        }) { Text("Play Preview") }
                        OutlinedButton(enabled = previewPlaying, onClick = { previewPlaying = false }) { Text("Pause") }
                        OutlinedButton(enabled = previewPlaying || previewOriginalTransform != null, onClick = {
                            previewPlaying = false
                            previewOriginalTransform?.let { original ->
                                val current = latestScene
                                onSceneChange(current.copy(objects = current.objects.map { if (it.id == selected.id) it.copy(transform = original) else it }))
                            }
                            previewOriginalTransform = null
                            playhead = 0f
                        }) { Text("Stop / Restore") }
                        Button(onClick = {
                            val time = playhead.coerceAtLeast(0f)
                            val frame = AnimationKeyframeComponent(time, selected.transform.position, selected.transform.rotationDegrees, selected.transform.scale)
                            val updated = (frames.filterNot { kotlin.math.abs(it.timeSeconds-time) < 0.0001f } + frame).sortedBy { it.timeSeconds }
                            updateAnimator(animator.copy(keyframes = updated))
                            selectedKeyframe = updated.indexOf(frame)
                        }) { Text("Add / Capture Keyframe") }
                        OutlinedButton(onClick = { applyPose(playhead) }) { Text("Apply Pose at Playhead") }
                        OutlinedButton(enabled = selectedKeyframe in frames.indices, onClick = {
                            val index = selectedKeyframe
                            val previous = frames.getOrNull(index - 1)?.timeSeconds ?: -0.001f
                            val next = frames.getOrNull(index + 1)?.timeSeconds ?: Float.MAX_VALUE
                            val lowerBound = previous + 0.0001f
                            val upperBound = next - 0.0001f
                            val newTime = if (index == 0) 0f else if (upperBound >= lowerBound) playhead.coerceIn(lowerBound, upperBound) else frames[index].timeSeconds
                            val updated = frames.toMutableList().also { it[index] = it[index].copy(timeSeconds = newTime) }.sortedBy { it.timeSeconds }
                            updateAnimator(animator.copy(keyframes = updated))
                            selectedKeyframe = updated.indexOfFirst { it.timeSeconds == newTime }
                            playhead = newTime
                        }) { Text("Set Key Time") }
                        OutlinedButton(onClick = { playhead = 0f; selectedKeyframe = 0 }) { Text("Go to Start") }
                        OutlinedButton(onClick = {
                            duration = maxTime + 1f
                            playhead = duration
                        }) { Text("Extend Timeline +1s") }
                    }
                    Text("KEYFRAME TRACK • Position / Rotation / Scale", style = MaterialTheme.typography.labelMedium)
                    LazyColumn(Modifier.weight(1f).fillMaxWidth()) {
                        itemsIndexed(frames) { index, frame ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                RadioButton(selected = selectedKeyframe == index, onClick = { selectedKeyframe = index; playhead = frame.timeSeconds })
                                Text("Key ${index+1}", modifier = Modifier.width(64.dp))
                                Text("${"%.2f".format(frame.timeSeconds)} s", modifier = Modifier.width(76.dp))
                                Text("P ${frame.position}  R ${frame.rotationDegrees}  S ${frame.scale}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                                OutlinedButton(onClick = { playhead = frame.timeSeconds; applyPose(frame.timeSeconds) }) { Text("Apply") }
                                OutlinedButton(enabled = frames.size > 1, onClick = {
                                    updateAnimator(animator.copy(keyframes = frames.filterIndexed { i, _ -> i != index }))
                                    selectedKeyframe = (index-1).coerceAtLeast(0)
                                }) { Text("Remove") }
                            }
                            HorizontalDivider()
                        }
                    }
                    Text("Clip blending • bake a weighted blend of this track and another object track", style = MaterialTheme.typography.labelMedium)
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        var blendMenu by remember { mutableStateOf(false) }
                        Box {
                            OutlinedButton(onClick = { blendMenu = true }) { Text(scene.objects.firstOrNull { it.id == blendTargetId }?.name ?: "Choose second clip") }
                            DropdownMenu(expanded = blendMenu, onDismissRequest = { blendMenu = false }) {
                                scene.objects.filter { it.id != selected.id && !it.animator?.keyframes.isNullOrEmpty() }.forEach { other ->
                                    DropdownMenuItem(text = { Text(other.name) }, onClick = { blendTargetId = other.id; blendMenu = false })
                                }
                            }
                        }
                        Text("Blend weight")
                        Slider(value = blendWeight, onValueChange = { blendWeight = it }, valueRange = 0f..1f, modifier = Modifier.weight(1f))
                        Button(enabled = scene.objects.any { it.id == blendTargetId && !it.animator?.keyframes.isNullOrEmpty() }, onClick = {
                            val other = scene.objects.firstOrNull { it.id == blendTargetId } ?: return@Button
                            val otherFrames = other.animator?.keyframes.orEmpty()
                            val times = (frames.map { it.timeSeconds } + otherFrames.map { it.timeSeconds }).distinct().sorted().take(256)
                            fun mix(a: Float, b: Float) = a + (b - a) * blendWeight
                            fun mix3(a: Float3, b: Float3) = Float3(mix(a.x,b.x), mix(a.y,b.y), mix(a.z,b.z))
                            val blended = times.map { time ->
                                val a = samplePose(frames, time) ?: selected.transform
                                val b = samplePose(otherFrames, time) ?: a
                                AnimationKeyframeComponent(time, mix3(a.position,b.position), mix3(a.rotationDegrees,b.rotationDegrees), mix3(a.scale,b.scale))
                            }
                            updateAnimator(animator.copy(keyframes = blended))
                            selectedKeyframe = 0
                            playhead = 0f
                        }) { Text("Bake Blend") }
                    }
                    Text("Animator controls", style = MaterialTheme.typography.labelMedium)
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        var enabled by remember(selected.id, animator.enabled) { mutableStateOf(animator.enabled) }
                        var loop by remember(selected.id, animator.loop) { mutableStateOf(animator.loop) }
                        var speed by remember(selected.id, animator.speed) { mutableStateOf(animator.speed.toString()) }
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { Checkbox(enabled, { enabled=it; updateAnimator(animator.copy(enabled=it)) }); Text("Enabled") }
                        Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { Checkbox(loop, { loop=it; updateAnimator(animator.copy(loop=it)) }); Text("Loop") }
                        OutlinedTextField(speed, { speed=it; it.toFloatOrNull()?.takeIf { v -> v >= 0f }?.let { v -> updateAnimator(animator.copy(speed=v)) } }, label={ Text("Speed") }, singleLine=true, modifier=Modifier.width(130.dp))
                    }
                }
                Text("Changes are written to the active scene through the editor's scene update/save pipeline.", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
