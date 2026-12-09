package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.devimpact.gamestudio.core.*
import java.io.File

@Composable
internal fun EnvironmentAssetEditorDialog(
    projectDirectory: File?,
    scene: GameObjectSceneDocument,
    onSceneChange: (GameObjectSceneDocument) -> Unit,
    onStatus: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val projectKey = projectDirectory?.absolutePath ?: "none"
    var world by remember(projectKey) {
        mutableStateOf(projectDirectory?.let { runCatching { EnvironmentWorldStore.load(it) }.getOrDefault(EnvironmentWorldDocument()) }
            ?: EnvironmentWorldDocument())
    }
    var selectedId by remember(projectKey) { mutableStateOf(world.assets.firstOrNull()?.id) }
    var kind by remember { mutableStateOf(EnvironmentAssetKind.RESIDENTIAL_BUILDING) }
    var width by remember { mutableStateOf("14") }
    var depth by remember { mutableStateOf("12") }
    var floors by remember { mutableStateOf("3") }
    var resolution by remember { mutableStateOf("32") }
    var roadWidth by remember { mutableStateOf("7") }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val selected = world.assets.firstOrNull { it.id == selectedId }

    fun synchronize(next: EnvironmentWorldDocument) {
        val graph = GameObjectScene(scene)
        graph.all().filter { it.name.startsWith("environment:") }.forEach { graph.remove(it.id) }
        next.assets.forEach { asset ->
            val obj = graph.instantiateEnvironmentAsset(asset)
            obj.name = "environment:" + asset.id
        }
        graph.attachEnvironmentWorld(next)
        onSceneChange(graph.document())
    }
    fun apply(next: EnvironmentWorldDocument, status: String) {
        world = next
        selectedId = selectedId?.takeIf { id -> next.assets.any { it.id == id } } ?: next.assets.firstOrNull()?.id
        synchronize(next)
        errorMessage = null
        onStatus(status)
    }
    LaunchedEffect(world) { synchronize(world) }

    fun generate(id: String, assetKind: EnvironmentAssetKind): EnvironmentAsset {
        val w = width.toFloatOrNull()?.takeIf { it.isFinite() && it > 0f } ?: error("Width must be positive.")
        val d = depth.toFloatOrNull()?.takeIf { it.isFinite() && it > 0f } ?: error("Depth must be positive.")
        val f = floors.toIntOrNull()?.takeIf { it in 1..40 } ?: error("Floors must be 1–40.")
        val n = resolution.toIntOrNull()?.takeIf { it in 8..256 } ?: error("Resolution must be 8–256.")
        val settings = world.settings.copy(terrainWidth = w.coerceIn(8f,100000f), terrainDepth = d.coerceIn(8f,100000f), terrainResolution = n)
        return when (assetKind) {
            EnvironmentAssetKind.TERRAIN -> EnvironmentWorldSystem.generateTerrain(settings,id)
            EnvironmentAssetKind.MOUNTAIN -> EnvironmentWorldSystem.generateMountain(settings,id)
            EnvironmentAssetKind.OCEAN -> EnvironmentWorldSystem.generateWater(settings,w,d,false,n.coerceIn(4,128),id)
            EnvironmentAssetKind.POND -> EnvironmentWorldSystem.generateWater(settings,w,d,true,n.coerceIn(4,128),id)
            EnvironmentAssetKind.RESIDENTIAL_BUILDING -> EnvironmentWorldSystem.generateBuilding(w.coerceIn(8f,100f),d.coerceIn(8f,100f),f,false,id)
            EnvironmentAssetKind.COMMERCIAL_BUILDING -> EnvironmentWorldSystem.generateBuilding(w.coerceIn(8f,100f),d.coerceIn(8f,100f),f,true,id)
            EnvironmentAssetKind.ROAD, EnvironmentAssetKind.SIDEWALK -> EnvironmentWorldSystem.generateRoad(
                listOf(Float3(-w,0f,0f),Float3(w,0f,0f)), roadWidth.toFloatOrNull()?.coerceIn(0.5f,100f) ?: 7f,
                0.22f,assetKind == EnvironmentAssetKind.SIDEWALK,id)
            EnvironmentAssetKind.RAILWAY -> EnvironmentWorldSystem.generateRailway(listOf(Float3(-w,0f,0f),Float3(w,0f,0f)),id=id)
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(Modifier.fillMaxWidth().fillMaxHeight(0.94f), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Environment Asset Editor", style = MaterialTheme.typography.titleLarge)
                        Text("Create, regenerate, delete, save and preview real world geometry.", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
                Divider()
                if (projectDirectory == null) Text("Open or save a project to persist environment data.", color = MaterialTheme.colorScheme.error)
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(0.9f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("World assets: " + world.assets.size, style = MaterialTheme.typography.titleMedium)
                        LazyColumn(Modifier.weight(1f)) {
                            items(world.assets, key = { it.id }) { asset ->
                                OutlinedButton(onClick = {
                                    selectedId = asset.id
                                    kind = asset.kind
                                    width = asset.metadata["width"] ?: width
                                    depth = asset.metadata["depth"] ?: depth
                                    floors = asset.metadata["floors"] ?: floors
                                    resolution = asset.metadata["resolution"] ?: resolution
                                }, modifier = Modifier.fillMaxWidth()) {
                                    Column(Modifier.fillMaxWidth()) {
                                        Text(asset.id)
                                        Text(asset.kind.name + " • " + asset.mesh.triangleCount + " triangles • " + asset.colliders.size + " colliders",
                                            style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                        if (selected != null) {
                            Text("Selected: " + selected.id, style = MaterialTheme.typography.bodyMedium)
                            Text("Rooms " + (selected.interior?.rooms?.size ?: 0) + " • Doors " +
                                (selected.interior?.doors?.size ?: 0) + " • Fixtures " + (selected.interior?.fixtures?.size ?: 0),
                                style = MaterialTheme.typography.bodySmall)
                            Button(onClick = {
                                runCatching {
                                    val graph = GameObjectScene(scene)
                                    graph.all().filter { it.name == "environment:" + selected.id }.forEach { graph.remove(it.id) }
                                    val obj = graph.instantiateEnvironmentAsset(selected)
                                    obj.name = "environment:" + selected.id
                                    graph.attachEnvironmentWorld(world)
                                    onSceneChange(graph.document())
                                    onStatus("Previewed " + selected.id + " in the active 3D viewport.")
                                }.onFailure { errorMessage = it.message ?: "Preview failed." }
                            }, modifier = Modifier.fillMaxWidth()) { Text("Preview selected in viewport") }
                            OutlinedButton(onClick = {
                                apply(world.copy(assets = world.assets.filterNot { it.id == selected.id }),"Deleted " + selected.id + ".")
                            }, modifier = Modifier.fillMaxWidth()) { Text("Delete selected asset") }
                        }
                    }
                    Spacer(Modifier.width(1.dp).fillMaxHeight())
                    Column(Modifier.weight(1.1f), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                        Text("Asset creation and editing", style = MaterialTheme.typography.titleMedium)
                        var expanded by remember { mutableStateOf(false) }
                        ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { expanded = it }) {
                            OutlinedTextField(kind.name.replace('_',' '),{},readOnly=true,label={Text("Asset type")},
                                trailingIcon={ExposedDropdownMenuDefaults.TrailingIcon(expanded)},
                                modifier=Modifier.menuAnchor().fillMaxWidth())
                            ExposedDropdownMenu(expanded=expanded,onDismissRequest={expanded=false}) {
                                EnvironmentAssetKind.values().forEach { option ->
                                    DropdownMenuItem(text={Text(option.name.replace('_',' '))},onClick={kind=option;expanded=false})
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(width,{width=it},label={Text("Width")},modifier=Modifier.weight(1f),singleLine=true)
                            OutlinedTextField(depth,{depth=it},label={Text("Depth")},modifier=Modifier.weight(1f),singleLine=true)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedTextField(floors,{floors=it},label={Text("Floors")},modifier=Modifier.weight(1f),singleLine=true)
                            OutlinedTextField(resolution,{resolution=it},label={Text("Resolution")},modifier=Modifier.weight(1f),singleLine=true)
                        }
                        OutlinedTextField(roadWidth,{roadWidth=it},label={Text("Road width")},modifier=Modifier.fillMaxWidth(),singleLine=true)
                        Button(onClick = {
                            runCatching {
                                val id = "environment-" + java.util.UUID.randomUUID().toString().take(8)
                                val asset = generate(id,kind)
                                apply(world.copy(assets=world.assets+asset),"Created " + asset.kind + " with mesh, material and collision data.")
                            }.onFailure { errorMessage=it.message ?: "Create failed." }
                        },modifier=Modifier.fillMaxWidth()) { Text("Create new asset") }
                        OutlinedButton(onClick = {
                            val current=selected ?: return@OutlinedButton
                            runCatching {
                                val asset=generate(current.id,current.kind)
                                apply(world.copy(assets=world.assets.map { if(it.id==current.id) asset else it }),
                                    "Regenerated " + current.id + " and refreshed its scene preview.")
                            }.onFailure { errorMessage=it.message ?: "Update failed." }
                        },enabled=selected!=null,modifier=Modifier.fillMaxWidth()) { Text("Apply geometry edits") }
                        if (selected != null) {
                            var roughness by remember(selected.id,selected.material.roughness) { mutableFloatStateOf(selected.material.roughness) }
                            var metallic by remember(selected.id,selected.material.metallic) { mutableFloatStateOf(selected.material.metallic) }
                            Text("Material roughness: " + "%.2f".format(roughness))
                            Slider(roughness,{roughness=it},valueRange=0f..1f)
                            Text("Material metallic: " + "%.2f".format(metallic))
                            Slider(metallic,{metallic=it},valueRange=0f..1f)
                            Button(onClick = {
                                val updated=selected.copy(material=selected.material.copy(roughness=roughness,metallic=metallic))
                                apply(world.copy(assets=world.assets.map { if(it.id==selected.id) updated else it }),
                                    "Updated PBR material and refreshed the preview.")
                            },modifier=Modifier.fillMaxWidth()) { Text("Apply material changes") }
                        }
                    }
                }
                if (errorMessage != null) Text(errorMessage ?: "",color=MaterialTheme.colorScheme.error)
                Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                    Text("Saved file: environment/world.environment.json",style=MaterialTheme.typography.bodySmall,modifier=Modifier.weight(1f))
                    OutlinedButton(onClick = {
                        val folder=projectDirectory
                        if(folder==null) errorMessage="Open or save a project first."
                        else runCatching { EnvironmentWorldStore.save(folder,world); errorMessage=null; onStatus("Saved " + world.assets.size + " environment assets.") }
                            .onFailure { errorMessage=it.message ?: "Save failed." }
                    },enabled=projectDirectory!=null) { Text("Save world") }
                    TextButton(onClick = {
                        val folder=projectDirectory ?: return@TextButton
                        runCatching {
                            val loaded=EnvironmentWorldStore.load(folder)
                            apply(loaded,"Loaded " + loaded.assets.size + " environment assets.")
                        }.onFailure { errorMessage=it.message ?: "Load failed." }
                    },enabled=projectDirectory!=null) { Text("Reload") }
                }
            }
        }
    }
}
