package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.devimpact.gamestudio.core.*
import java.io.File
import java.util.UUID

private data class WeaponDraft(
    val id: String, val displayName: String, val weaponClass: WeaponClass,
    val damage: String, val maximumRange: String, val shotsPerSecond: String,
    val magazineCapacity: String, val reserveCapacity: String, val reloadSeconds: String,
    val fireMode: WeaponFireMode, val burstSize: String, val damageType: WeaponDamageType,
    val projectileSpeed: String, val projectileLifetime: String, val projectileRadius: String,
    val spreadDegrees: String, val pelletCount: String, val splashRadius: String,
    val armorPiercing: String, val recoil: String
) {
    fun toDefinition() = WeaponDefinition(
        id = id.trim(), displayName = displayName.trim(), weaponClass = weaponClass,
        damage = damage.toFloat(), maximumRange = maximumRange.toFloat(),
        shotsPerSecond = shotsPerSecond.toFloat(), magazineCapacity = magazineCapacity.toInt(),
        reserveCapacity = reserveCapacity.toInt(), reloadSeconds = reloadSeconds.toFloat(),
        fireMode = fireMode, burstSize = burstSize.toInt(), damageType = damageType,
        projectileSpeed = projectileSpeed.toFloat(), projectileLifetime = projectileLifetime.toFloat(),
        projectileRadius = projectileRadius.toFloat(), spreadDegrees = spreadDegrees.toFloat(),
        pelletCount = pelletCount.toInt(), splashRadius = splashRadius.toFloat(),
        armorPiercing = armorPiercing.toFloat(), recoil = recoil.toFloat()
    )

    companion object {
        fun from(value: WeaponDefinition) = WeaponDraft(
            value.id, value.displayName, value.weaponClass, value.damage.toString(),
            value.maximumRange.toString(), value.shotsPerSecond.toString(),
            value.magazineCapacity.toString(), value.reserveCapacity.toString(),
            value.reloadSeconds.toString(), value.fireMode, value.burstSize.toString(),
            value.damageType, value.projectileSpeed.toString(), value.projectileLifetime.toString(),
            value.projectileRadius.toString(), value.spreadDegrees.toString(),
            value.pelletCount.toString(), value.splashRadius.toString(),
            value.armorPiercing.toString(), value.recoil.toString()
        )

        fun fresh() = from(WeaponDefinition(
            id = "custom-" + UUID.randomUUID().toString().take(8),
            displayName = "New weapon",
            weaponClass = WeaponClass.RIFLE,
            damage = 25f, maximumRange = 120f, shotsPerSecond = 5f,
            magazineCapacity = 30, reserveCapacity = 120, reloadSeconds = 2f
        ))
    }
}

@Composable
private fun WeaponNumberField(
    label: String, value: String, onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier, integer: Boolean = false
) {
    OutlinedTextField(
        value = value, onValueChange = onValueChange, label = { Text(label) },
        modifier = modifier, singleLine = true,
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
            keyboardType = if (integer) androidx.compose.ui.text.input.KeyboardType.Number
            else androidx.compose.ui.text.input.KeyboardType.Decimal
        )
    )
}

@Composable
private fun <T : Enum<T>> WeaponEnumPicker(
    label: String, value: T, values: List<T>, onChange: (T) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }) { Text("$label: ${value.name}") }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            values.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option.name.replace('_', ' ')) },
                    onClick = { onChange(option); expanded = false }
                )
            }
        }
    }
}

/** Project-backed CRUD editor for the exact WeaponDefinition model consumed by WeaponSystem. */
@Composable
internal fun WeaponEditorDialog(
    projectDirectory: File,
    scene: GameObjectSceneDocument,
    selectedSceneObjectId: String?,
    onSceneChange: (GameObjectSceneDocument) -> Unit,
    onSelectObject: (String) -> Unit,
    onStatus: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val definitionsFile = remember(projectDirectory) {
        File(projectDirectory, "assets/weapons/weapons.json")
    }
    val initialLoad = remember(definitionsFile) { runCatching { WeaponDefinitionStore.load(definitionsFile) } }
    var definitions by remember(definitionsFile) { mutableStateOf(initialLoad.getOrElse { WeaponCatalog.all() }) }
    var selectedId by remember(definitionsFile) { mutableStateOf(definitions.firstOrNull()?.id) }
    var draft by remember(definitionsFile) {
        mutableStateOf(definitions.firstOrNull()?.let(WeaponDraft::from) ?: WeaponDraft.fresh())
    }
    var isNew by remember(definitionsFile) { mutableStateOf(false) }
    var error by remember { mutableStateOf(initialLoad.exceptionOrNull()?.message) }
    var savedMessage by remember { mutableStateOf<String?>(null) }
    val selected = definitions.firstOrNull { it.id == selectedId }
    val isCatalogWeapon = selected?.let { WeaponCatalog.find(it.id) != null } == true
    val calculatedDps = runCatching {
        val value = draft.toDefinition()
        value.damage * value.shotsPerSecond * value.pelletCount
    }.getOrNull()

    fun choose(definition: WeaponDefinition) {
        selectedId = definition.id
        draft = WeaponDraft.from(definition)
        isNew = false
        error = null
        savedMessage = null
    }

    fun persist(next: List<WeaponDefinition>) {
        WeaponDefinitionStore.save(definitionsFile, next)
        definitions = WeaponDefinitionStore.load(definitionsFile)
        onStatus("Saved ${definitions.size} weapon definitions to assets/weapons/weapons.json.")
        savedMessage = "Saved to project: assets/weapons/weapons.json"
        error = null
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.94f),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surface
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Weapon Workshop", style = MaterialTheme.typography.titleLarge)
                        Text("Author and validate gameplay weapon definitions used by WeaponSystem.", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = onDismiss) { Text("Close") }
                }
                HorizontalDivider()
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Column(Modifier.weight(0.34f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Weapon library • ${definitions.size}", style = MaterialTheme.typography.titleMedium)
                        Button(onClick = {
                            draft = WeaponDraft.fresh()
                            selectedId = draft.id
                            isNew = true
                            error = null
                            savedMessage = null
                        }, modifier = Modifier.fillMaxWidth()) { Text("Create weapon") }
                        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            items(definitions, key = { it.id }) { item ->
                                OutlinedButton(
                                    onClick = { choose(item) },
                                    modifier = Modifier.fillMaxWidth(),
                                    colors = if (item.id == selectedId) ButtonDefaults.outlinedButtonColors(
                                        containerColor = MaterialTheme.colorScheme.secondaryContainer
                                    ) else ButtonDefaults.outlinedButtonColors()
                                ) {
                                    Column(Modifier.fillMaxWidth()) {
                                        Text(item.displayName, maxLines = 1)
                                        Text("${item.weaponClass.name} • ${item.id}", style = MaterialTheme.typography.labelSmall, maxLines = 1)
                                    }
                                }
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                val current = selected
                                if (current != null && WeaponCatalog.find(current.id) == null) {
                                    val next = definitions.filterNot { it.id == current.id }
                                    runCatching { persist(next); selectedId = next.firstOrNull()?.id; next.firstOrNull()?.let(::choose) }
                                        .onFailure { error = it.message ?: "Could not delete this weapon." }
                                }
                            },
                            enabled = selected != null && !isCatalogWeapon,
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Delete custom weapon") }
                    }
                    Column(
                        Modifier.weight(0.66f).fillMaxHeight().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(if (isNew) "New weapon definition" else "Edit weapon definition", style = MaterialTheme.typography.titleMedium)
                        OutlinedTextField(
                            value = draft.id, onValueChange = { draft = draft.copy(id = it) },
                            label = { Text("Unique weapon ID") }, modifier = Modifier.fillMaxWidth(),
                            singleLine = true, readOnly = !isNew
                        )
                        OutlinedTextField(
                            value = draft.displayName, onValueChange = { draft = draft.copy(displayName = it) },
                            label = { Text("Display name") }, modifier = Modifier.fillMaxWidth(), singleLine = true
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            WeaponEnumPicker("Class", draft.weaponClass, WeaponClass.entries.toList()) { draft = draft.copy(weaponClass = it) }
                            WeaponEnumPicker("Fire mode", draft.fireMode, WeaponFireMode.entries.toList()) { draft = draft.copy(fireMode = it) }
                            WeaponEnumPicker("Damage type", draft.damageType, WeaponDamageType.entries.toList()) { draft = draft.copy(damageType = it) }
                        }
                        Text("Combat balance", style = MaterialTheme.typography.titleSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            WeaponNumberField("Damage", draft.damage, { draft = draft.copy(damage = it) }, Modifier.weight(1f))
                            WeaponNumberField("Range", draft.maximumRange, { draft = draft.copy(maximumRange = it) }, Modifier.weight(1f))
                            WeaponNumberField("Shots / second", draft.shotsPerSecond, { draft = draft.copy(shotsPerSecond = it) }, Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            WeaponNumberField("Magazine", draft.magazineCapacity, { draft = draft.copy(magazineCapacity = it) }, Modifier.weight(1f), true)
                            WeaponNumberField("Reserve", draft.reserveCapacity, { draft = draft.copy(reserveCapacity = it) }, Modifier.weight(1f), true)
                            WeaponNumberField("Reload seconds", draft.reloadSeconds, { draft = draft.copy(reloadSeconds = it) }, Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            WeaponNumberField("Burst size", draft.burstSize, { draft = draft.copy(burstSize = it) }, Modifier.weight(1f), true)
                            WeaponNumberField("Pellet count", draft.pelletCount, { draft = draft.copy(pelletCount = it) }, Modifier.weight(1f), true)
                            WeaponNumberField("Spread degrees", draft.spreadDegrees, { draft = draft.copy(spreadDegrees = it) }, Modifier.weight(1f))
                        }
                        Text("Projectile and impact", style = MaterialTheme.typography.titleSmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            WeaponNumberField("Projectile speed (0 = hitscan)", draft.projectileSpeed, { draft = draft.copy(projectileSpeed = it) }, Modifier.weight(1f))
                            WeaponNumberField("Lifetime seconds", draft.projectileLifetime, { draft = draft.copy(projectileLifetime = it) }, Modifier.weight(1f))
                            WeaponNumberField("Projectile radius", draft.projectileRadius, { draft = draft.copy(projectileRadius = it) }, Modifier.weight(1f))
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            WeaponNumberField("Splash radius", draft.splashRadius, { draft = draft.copy(splashRadius = it) }, Modifier.weight(1f))
                            WeaponNumberField("Armor piercing (0–1)", draft.armorPiercing, { draft = draft.copy(armorPiercing = it) }, Modifier.weight(1f))
                            WeaponNumberField("Recoil", draft.recoil, { draft = draft.copy(recoil = it) }, Modifier.weight(1f))
                        }
                        Text(
                            calculatedDps?.let { "Calculated nominal damage rate: ${"%.2f".format(it)} / second" }
                                ?: "Enter valid numeric values to calculate damage rate.",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            "Validation is enforced by WeaponDefinition: finite values, ammo limits, projectile speed/lifetime pairing, ranges and enum selections.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (error != null) Text(error!!, color = MaterialTheme.colorScheme.error)
                        if (savedMessage != null) Text(savedMessage!!, color = MaterialTheme.colorScheme.primary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                runCatching {
                                    val value = draft.toDefinition()
                                    require(definitions.none { it.id == value.id && (isNew || it.id != selectedId) }) {
                                        "Another weapon already uses this ID."
                                    }
                                    val next = if (isNew) definitions + value
                                        else definitions.map { if (it.id == selectedId) value else it }
                                    persist(next)
                                    choose(value)
                                }.onFailure { error = it.message ?: "Weapon validation or save failed." }
                            }) { Text(if (isNew) "Create and save" else "Save changes") }
                            OutlinedButton(onClick = {
                                val value = selected
                                if (value != null) {
                                    draft = WeaponDraft.from(value)
                                    isNew = false
                                    error = null
                                }
                            }, enabled = selected != null && !isNew) { Text("Discard edits") }
                        }

                        HorizontalDivider()
                        Text("3D model and character grip",style=MaterialTheme.typography.titleMedium)
                        Text("Generate a real editable mesh and attach it to a character hand bone.",style=MaterialTheme.typography.bodySmall)
                        val rigged=scene.objects.filter{it.active&&it.type==GameObjectType.CHARACTER&&it.autoRig!=null}
                        val currentWeapon=scene.objects.firstOrNull{it.id==selectedSceneObjectId&&it.weaponAttachment!=null}
                        var characterId by remember(scene.objects,selectedSceneObjectId){mutableStateOf(scene.objects.firstOrNull{it.id==selectedSceneObjectId&&it.type==GameObjectType.CHARACTER&&it.autoRig!=null}?.id?:currentWeapon?.weaponAttachment?.characterId?:rigged.firstOrNull()?.id)}
                        var hand by remember{mutableStateOf("Hand_R")}
                        var handMenu by remember{mutableStateOf(false)}
                        var ox by remember(currentWeapon?.id){mutableStateOf(currentWeapon?.weaponAttachment?.offset?.x?.toString()?:"0.018")}
                        var oy by remember(currentWeapon?.id){mutableStateOf(currentWeapon?.weaponAttachment?.offset?.y?.toString()?:"0.012")}
                        var oz by remember(currentWeapon?.id){mutableStateOf(currentWeapon?.weaponAttachment?.offset?.z?.toString()?:"0.025")}
                        var rx by remember(currentWeapon?.id){mutableStateOf(currentWeapon?.weaponAttachment?.rotationDegrees?.x?.toString()?:"0")}
                        var ry by remember(currentWeapon?.id){mutableStateOf(currentWeapon?.weaponAttachment?.rotationDegrees?.y?.toString()?:"0")}
                        var rz by remember(currentWeapon?.id){mutableStateOf(currentWeapon?.weaponAttachment?.rotationDegrees?.z?.toString()?:"0")}
                        var menu by remember{mutableStateOf(false)}
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(8.dp)){
                            Box{OutlinedButton(onClick={menu=true},enabled=rigged.isNotEmpty()){Text(rigged.firstOrNull{it.id==characterId}?.name?:"Select rigged character")}
                                DropdownMenu(expanded=menu,onDismissRequest={menu=false}){rigged.forEach{c->DropdownMenuItem(text={Text(c.name)},onClick={characterId=c.id;menu=false})}}}
                            Box{OutlinedButton(onClick={handMenu=true}){Text(hand)};DropdownMenu(expanded=handMenu,onDismissRequest={handMenu=false}){listOf("Hand_R","Hand_L").forEach{value->DropdownMenuItem(text={Text(value)},onClick={hand=value;handMenu=false})}}}
                        }
                        if(rigged.isEmpty())Text("No rigged character. Generate a skeleton first.",color=MaterialTheme.colorScheme.error)
                        else{
                            Text("Selected weapon mesh: ${currentWeapon?.name?:"none"}",style=MaterialTheme.typography.bodySmall)
                            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){WeaponNumberField("Grip X",ox,{ox=it},Modifier.weight(1f));WeaponNumberField("Grip Y",oy,{oy=it},Modifier.weight(1f));WeaponNumberField("Grip Z",oz,{oz=it},Modifier.weight(1f))}
                            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){WeaponNumberField("Rotate X",rx,{rx=it},Modifier.weight(1f));WeaponNumberField("Rotate Y",ry,{ry=it},Modifier.weight(1f));WeaponNumberField("Rotate Z",rz,{rz=it},Modifier.weight(1f))}
                            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                Button(onClick={runCatching{
                                    require(!isNew){"Save the weapon definition before generating its model."}
                                    val definition=selected ?: throw IllegalStateException("Select a weapon definition.")
                                    val graph=GameObjectScene(scene);val target=characterId?:throw IllegalStateException("Select a rigged character.")
                                    val created=graph.createWeapon(target,definition,hand)
                                    graph.setWeaponAttachment(created.id,Float3(ox.toFloat(),oy.toFloat(),oz.toFloat()),Float3(rx.toFloat(),ry.toFloat(),rz.toFloat()),hand)
                                    onSceneChange(graph.document());onSelectObject(created.id);onStatus("Generated editable 3D model for ${definition.displayName} and equipped it to $hand.");error=null
                                }.onFailure{error=it.message?:"Could not create weapon model."}},enabled=selected!=null&&!isNew&&rigged.isNotEmpty()){Text("Create 3D model and equip")}
                                OutlinedButton(onClick={runCatching{
                                    val w=currentWeapon?:throw IllegalStateException("Select a weapon scene object in Hierarchy.")
                                    val graph=GameObjectScene(scene);graph.setWeaponAttachment(w.id,Float3(ox.toFloat(),oy.toFloat(),oz.toFloat()),Float3(rx.toFloat(),ry.toFloat(),rz.toFloat()),hand);graph.attachWeapon(w.id,characterId?:throw IllegalStateException("Select a character."),hand)
                                    onSceneChange(graph.document());onSelectObject(w.id);onStatus("Weapon attached to $hand.");error=null
                                }.onFailure{error=it.message?:"Could not attach weapon."}},enabled=currentWeapon!=null&&rigged.isNotEmpty()){Text("Attach selected weapon")}
                                OutlinedButton(onClick={runCatching{
                                    val w=currentWeapon?:throw IllegalStateException("Select a weapon scene object in Hierarchy.");val graph=GameObjectScene(scene);graph.detachWeapon(w.id)
                                    onSceneChange(graph.document());onSelectObject(w.id);onStatus("Weapon detached; editable mesh retained.");error=null
                                }.onFailure{error=it.message?:"Could not detach weapon."}},enabled=currentWeapon?.weaponAttachment?.characterId!=null){Text("Detach selected weapon")}
                                OutlinedButton(onClick={runCatching{
                                    val w=currentWeapon?:throw IllegalStateException("Select an equipped weapon in Hierarchy.")
                                    val attachment=w.weaponAttachment?:throw IllegalStateException("The selected object is not a modeled weapon.")
                                    val target=attachment.characterId?:throw IllegalStateException("Equip the weapon before previewing its reload.")
                                    val definition=definitions.firstOrNull{it.id==attachment.definitionId}?:throw IllegalStateException("The weapon definition is not in this project library.")
                                    val graph=GameObjectScene(scene)
                                    graph.playWeaponReloadAnimation(target,"editor-preview-${w.id}",definition.reloadSeconds)
                                    onSceneChange(graph.document());onSelectObject(w.id);onStatus("Played the timed reload animation for ${definition.displayName}; the support hand and finger joints are driven by the character rig.");error=null
                                }.onFailure{error=it.message?:"Could not preview weapon reload."}},enabled=currentWeapon?.weaponAttachment?.characterId!=null&&rigged.isNotEmpty()){Text("Preview reload animation")}
                            }
                        }
                    }
                }
            }
        }
    }
}
