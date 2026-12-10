package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.io.File
import javax.swing.JFileChooser
import javax.swing.JOptionPane
import javax.swing.filechooser.FileNameExtensionFilter
import com.devimpact.gamestudio.core.*

@Composable
fun CharacterCreatorDialog(
    initial: HumanBodyProportions,
    initialEditableMesh: EditableMesh? = null,
    onDismiss: () -> Unit,
    onApply: (CharacterDefinition, CharacterBuildReport, EditableMesh?, AutoRigComponent?, MandibleAuthoringState?, GltfModel, GltfModel) -> Unit
) {
    var name by remember { mutableStateOf("New Character") }
    var style by remember { mutableStateOf(CharacterStyle.REALISTIC) }
    var clothing by remember { mutableStateOf(CharacterClothing.BLUE) }
    var skin by remember { mutableStateOf(CharacterSkinTone.MEDIUM) }
    var hair by remember { mutableStateOf(CharacterHairStyle.SHORT) }
    var hairColor by remember { mutableStateOf(CharacterHairColor.BLACK) }
    var outfit by remember { mutableStateOf(CharacterOutfitStyle.CASUAL) }
    var height by remember { mutableStateOf(initial.height) }
    var shoulder by remember { mutableStateOf(initial.shoulderWidth) }
    var chest by remember { mutableStateOf(initial.chestWidth) }
    var waist by remember { mutableStateOf(initial.waistWidth) }
    var hips by remember { mutableStateOf(initial.hipWidth) }
    var muscle by remember { mutableStateOf(initial.muscularity) }
    var fat by remember { mutableStateOf(initial.bodyFat) }
    var buildResult by remember { mutableStateOf<CharacterBuildResult?>(null) }
    var eyeBindModel by remember { mutableStateOf<GltfModel?>(null) }
    var eyeMotionControls by remember { mutableStateOf(EyeMotionControls()) }
    var eyeMotionReport by remember { mutableStateOf<EyeMotionReport?>(null) }
    var lipBindPrimitive by remember { mutableStateOf<GltfPrimitive?>(null) }
    var lipGeometryControls by remember { mutableStateOf(LipGeometryControls()) }
    var lipGeometryReport by remember { mutableStateOf<LipGeometryDeformationReport?>(null) }
    var baseDefinition by remember { mutableStateOf<CharacterDefinition?>(null) }
    var editableMesh by remember { mutableStateOf(initialEditableMesh) }
    var materialSlot by remember { mutableStateOf(CharacterMaterialSlot.BASE_COLOR) }
    var materialTarget by remember { mutableStateOf("*") }
    var textureAssets by remember { mutableStateOf<Map<String, ByteArray>>(emptyMap()) }
    var materialBindings by remember { mutableStateOf<List<CharacterMaterialAssetBinding>>(emptyList()) }
    var anatomicalControls by remember { mutableStateOf(CharacterMeshControl.values().associateWith { 0f }) }
    var anatomicalRig by remember { mutableStateOf<AutoRigComponent?>(null) }
    var topologyReport by remember { mutableStateOf<HumanTopologyReport?>(null) }
    var preTopologyMesh by remember { mutableStateOf<EditableMesh?>(null) }
    var muscleBindMesh by remember { mutableStateOf<EditableMesh?>(null) }
    var muscleActivations by remember { mutableStateOf(CharacterMuscleGroup.values().associateWith { 0f }) }
    var muscleReport by remember { mutableStateOf<MuscleSimulationReport?>(null) }
    var facialBindMesh by remember { mutableStateOf<EditableMesh?>(null) }
    var facialRig by remember { mutableStateOf<FacialRigComponent?>(null) }
    var facialExpressions by remember { mutableStateOf<FacialBlendShapeComponent?>(null) }
    var skeletalFacialRig by remember { mutableStateOf<AnatomicalFacialRig?>(null) }
    var skeletalFacialBindMesh by remember { mutableStateOf<EditableMesh?>(null) }
    var skeletalFacialPoses by remember { mutableStateOf<List<FacialJointPose>>(emptyList()) }
    var skeletalFacialActionUnits by remember { mutableStateOf<Map<String, Float>>(emptyMap()) }
    var mandibleRig by remember { mutableStateOf<MandibleRig?>(null) }
    var mandibleBindMesh by remember { mutableStateOf<EditableMesh?>(null) }
    var mandibleControls by remember { mutableStateOf(MandibleControls()) }
    var mandibleMuscleActivations by remember { mutableStateOf<Map<String, Float>>(emptyMap()) }
    var mandibleMuscleDriven by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    fun definition() = CharacterDefinition(
        id = baseDefinition?.id ?: ("character-" + name.trim().lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifBlank { "new" }),
        name = name.trim(),
        body = CharacterBodyDefinition(
            heightMeters = height,
            headWidth = baseDefinition?.body?.headWidth ?: initial.headWidth,
            headHeight = baseDefinition?.body?.headHeight ?: initial.headHeight,
            headDepth = baseDefinition?.body?.headDepth ?: initial.headDepth,
            shoulderWidth = shoulder, chestWidth = chest, chestDepth = baseDefinition?.body?.chestDepth ?: initial.chestDepth,
            waistWidth = waist, waistDepth = baseDefinition?.body?.waistDepth ?: initial.waistDepth,
            hipWidth = hips, hipDepth = baseDefinition?.body?.hipDepth ?: initial.hipDepth,
            neckWidth = baseDefinition?.body?.neckWidth ?: initial.neckWidth,
            neckLength = baseDefinition?.body?.neckLength ?: initial.neckLength,
            shoulderDepth = baseDefinition?.body?.shoulderDepth ?: initial.shoulderDepth,
            upperArmLength = baseDefinition?.body?.upperArmLength ?: initial.upperArmLength,
            forearmLength = baseDefinition?.body?.forearmLength ?: initial.forearmLength,
            upperArmWidth = baseDefinition?.body?.upperArmWidth ?: initial.upperArmWidth,
            forearmWidth = baseDefinition?.body?.forearmWidth ?: initial.forearmWidth,
            upperLegLength = baseDefinition?.body?.upperLegLength ?: initial.upperLegLength,
            lowerLegLength = baseDefinition?.body?.lowerLegLength ?: initial.lowerLegLength,
            thighWidth = baseDefinition?.body?.thighWidth ?: initial.thighWidth,
            calfWidth = baseDefinition?.body?.calfWidth ?: initial.calfWidth,
            armLength = baseDefinition?.body?.armLength ?: initial.armLength,
            legLength = baseDefinition?.body?.legLength ?: initial.legLength,
            muscularity = muscle, bodyFat = fat
        ),
        category = baseDefinition?.category ?: CharacterCategory.HUMAN,
        appearance = CharacterAppearanceDefinition(
            style = style.name, clothing = clothing.name, skinTone = skin.name,
            hairStyle = hair.name, hairColor = hairColor.name, outfitStyle = outfit.name,
            facialShape = baseDefinition?.appearance?.facialShape ?: "OVAL",
            eyeShape = baseDefinition?.appearance?.eyeShape ?: "ALMOND",
            beardStyle = baseDefinition?.appearance?.beardStyle ?: "NONE"
        ),
        morphWeights = baseDefinition?.morphWeights.orEmpty(),
        tags = baseDefinition?.tags.orEmpty(),
        facialRig = facialRig,
        facialBindMesh = facialBindMesh,
        facialBlendShapes = facialExpressions,
        anatomicalFacialRig = skeletalFacialRig,
        anatomicalFacialBindMesh = skeletalFacialBindMesh,
        anatomicalFacialPose = skeletalFacialPoses,
        anatomicalFacialActionUnits = skeletalFacialActionUnits
    )

    fun updateSkeletalActionUnit(id: String, value: Float) {
        runCatching {
            val rig = skeletalFacialRig ?: kotlin.error("Generate the skeletal facial rig first.")
            val bind = skeletalFacialBindMesh ?: kotlin.error("Skeletal facial bind mesh is missing.")
            val next = skeletalFacialActionUnits + (id to value)
            val weights = next.filter { it.value > 0f }.map { FacialActionUnitWeight(it.key, it.value) }
            val neutral = List(rig.joints.size) { FacialJointPose() }
            val poses = AnatomicalFacialRigging.applyActionUnits(rig, neutral, weights)
            skeletalFacialActionUnits = next
            skeletalFacialPoses = poses
            editableMesh = AnatomicalFacialRigging.deform(bind, rig, poses)
            error = null
        }.onFailure { error = "FACS skeletal evaluation failed: ${it.message}" }
    }

    fun updateSkeletalJointTranslation(jointId: String, axis: Int, value: Float) {
        runCatching {
            val rig = skeletalFacialRig ?: kotlin.error("Generate the skeletal facial rig first.")
            val bind = skeletalFacialBindMesh ?: kotlin.error("Skeletal facial bind mesh is missing.")
            val index = rig.joints.indexOfFirst { it.id == jointId }
            require(index >= 0) { "Unknown facial joint: $jointId" }
            val poses = skeletalFacialPoses.toMutableList()
            val current = poses.getOrElse(index) { FacialJointPose() }
            val t = current.translation
            val updatedTranslation = when (axis) {
                0 -> Float3(value, t.y, t.z)
                1 -> Float3(t.x, value, t.z)
                2 -> Float3(t.x, t.y, value)
                else -> kotlin.error("Joint translation axis must be 0, 1 or 2.")
            }
            poses[index] = current.copy(translation = updatedTranslation)
            skeletalFacialPoses = poses
            editableMesh = AnatomicalFacialRigging.deform(bind, rig, poses)
            error = null
        }.onFailure { error = "Skeletal joint update failed: ${it.message}" }
    }

    fun applyLipPose(model: GltfModel, controls: LipGeometryControls): Pair<GltfModel, LipGeometryDeformationReport> {
        val bind = lipBindPrimitive ?: error("Build the character to bind its lip geometry.")
        val (posedLip, report) = FacialLipGeometry.deform(bind, controls)
        val updated = model.copy(primitives = model.primitives.map { if (it.name == "lips") posedLip else it })
        return updated to report
    }

    fun applyLipControls(next: LipGeometryControls) {
        val current = buildResult as? CharacterBuildResult.Success
            ?: error("Build the character before editing lip geometry.")
        val (posedModel, report) = applyLipPose(current.asset, next)
        lipGeometryControls = next
        lipGeometryReport = report
        buildResult = current.copy(asset = posedModel)
        error = null
    }

    fun applyEyeMotion(next: EyeMotionControls) {
        val current = buildResult as? CharacterBuildResult.Success
            ?: error("Build the character before adjusting eye motion.")
        val bind = eyeBindModel ?: error("The generated eye geometry has not been bound.")
        val (eyePosedModel, report) = EyeballMotionSystem.apply(bind, next)
        val (posedModel, lipReport) = applyLipPose(eyePosedModel, lipGeometryControls)
        eyeMotionControls = next
        eyeMotionReport = report
        lipGeometryReport = lipReport
        buildResult = current.copy(asset = posedModel)
        editableMesh = GltfMuscleSimulation.extractSkinMesh(posedModel)
        error = null
    }

    @Composable
    fun <T : Enum<T>> Choice(label: String, value: T, values: Array<T>, onSelect: (T) -> Unit) {
        var expanded by remember { mutableStateOf(false) }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label)
            OutlinedButton(onClick = { expanded = true }, modifier = Modifier.fillMaxWidth()) {
                Text(value.name.replace('_', ' '))
            }
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                values.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(option.name.replace('_', ' ')) },
                        onClick = { onSelect(option); expanded = false; buildResult = null }
                    )
                }
            }
        }
    }

    @Composable
    fun Measure(
        label: String,
        value: Float,
        range: ClosedFloatingPointRange<Float>,
        invalidateBuild: Boolean = true,
        onValue: (Float) -> Unit
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(0.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(label)
                Text("%.2f".format(value))
            }
            Slider(value = value, onValueChange = {
                onValue(it)
                if (invalidateBuild) buildResult = null
            }, valueRange = range)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Character Creator") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 650.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Text("Builds a real procedural character mesh through CharacterBuildService. Applying updates the editor's parsed character specification and rebuilds its 3D preview.")
                OutlinedTextField(
                    value = name, onValueChange = { name = it; buildResult = null },
                    label = { Text("Character name") }, singleLine = true, modifier = Modifier.fillMaxWidth()
                )
                Choice("Geometry style", style, CharacterStyle.values()) { style = it }
                Choice("Clothing color", clothing, CharacterClothing.values()) { clothing = it }
                Choice("Skin tone", skin, CharacterSkinTone.values()) { skin = it }
                Choice("Hair style", hair, CharacterHairStyle.values()) { hair = it }
                Choice("Hair color", hairColor, CharacterHairColor.values()) { hairColor = it }
                Choice("Outfit", outfit, CharacterOutfitStyle.values()) { outfit = it }
                Text("Body geometry", style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                Measure("Height (m)", height, 1.35f..2.25f) { height = it }
                Measure("Shoulder width", shoulder, 0.55f..1.6f) { shoulder = it }
                Measure("Chest width", chest, 0.55f..1.6f) { chest = it }
                Measure("Waist width", waist, 0.55f..1.6f) { waist = it }
                Measure("Hip width", hips, 0.55f..1.6f) { hips = it }
                Measure("Muscularity", muscle, 0f..1f) { muscle = it }
                Measure("Body fat", fat, 0f..1f) { fat = it }
                Text("Editable sculpt mesh", style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                Text(
                    editableMesh?.let { "Attached scene mesh: ${it.vertices.size} vertices • ${it.triangleCount} triangles" }
                        ?: "No sculpted scene mesh is attached. The package will retain the procedural character definition.",
                    style = MaterialTheme.typography.bodySmall
                )
                Text("Anatomical body & face deformation", style = MaterialTheme.typography.titleMedium)
                Text(
                    editableMesh?.let { "Live editable mesh: ${it.vertices.size} vertices • ${it.triangleCount} triangles. Controls deform this mesh while retaining its topology." }
                        ?: "Attach/select a character with an EditableMesh in the scene to enable geometric deformation.",
                    style = MaterialTheme.typography.bodySmall
                )
                val faceControls = listOf(
                    CharacterMeshControl.JAW_WIDTH, CharacterMeshControl.CHEEK_FULLNESS,
                    CharacterMeshControl.CHEEKBONE_PROMINENCE, CharacterMeshControl.CHIN_PROJECTION,
                    CharacterMeshControl.CHIN_WIDTH, CharacterMeshControl.NOSE_WIDTH,
                    CharacterMeshControl.NOSE_PROJECTION, CharacterMeshControl.LIP_FULLNESS,
                    CharacterMeshControl.EYE_SPACING, CharacterMeshControl.FOREHEAD_HEIGHT,
                    CharacterMeshControl.HEAD_WIDTH
                )
                val bodyControls = listOf(
                    CharacterMeshControl.CHEST_WIDTH, CharacterMeshControl.CHEST_DEPTH,
                    CharacterMeshControl.WAIST_WIDTH, CharacterMeshControl.BELLY_FULLNESS,
                    CharacterMeshControl.HIP_WIDTH, CharacterMeshControl.SHOULDER_WIDTH,
                    CharacterMeshControl.UPPER_ARM_VOLUME, CharacterMeshControl.THIGH_VOLUME,
                    CharacterMeshControl.CALF_VOLUME
                )
                Text("Face", style = MaterialTheme.typography.titleSmall)
                faceControls.forEach { control ->
                    Measure(control.name.replace('_', ' '), anatomicalControls.getValue(control), -1f..1f) {
                        anatomicalControls = anatomicalControls + (control to it)
                    }
                }
                Text("Body", style = MaterialTheme.typography.titleSmall)
                bodyControls.forEach { control ->
                    Measure(control.name.replace('_', ' '), anatomicalControls.getValue(control), -1f..1f) {
                        anatomicalControls = anatomicalControls + (control to it)
                    }
                }
                OutlinedButton(
                    enabled = editableMesh != null,
                    onClick = {
                        runCatching {
                            val sourceMesh = editableMesh ?: error("Attach an editable character mesh first.")
                            val result = HumanAnimationTopology.build(sourceMesh, AutoRigging.generate(sourceMesh))
                            preTopologyMesh = sourceMesh
                            editableMesh = result.mesh
                            anatomicalRig = result.rig
                            topologyReport = result.report
                            anatomicalControls = anatomicalControls.mapValues { 0f }
                            error = null
                        }.onFailure { error = "Anatomical retopology failed: ${it.message}" }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Build anatomical quad topology") }
                topologyReport?.let { report ->
                    Text(
                        "Topology: ${report.quadFaceCount} quads • ${report.anatomicalLoops.size} detected loops • ${report.boundaryEdgeCount} boundaries • ${report.nonManifoldEdgeCount} non-manifold edges • animation ready: ${report.animationReady}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "Detected loops are cross-sectional support cuts; they are not eyelid, lip or nostril feature loops.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                OutlinedButton(
                    enabled = preTopologyMesh != null,
                    onClick = {
                        editableMesh = preTopologyMesh
                        preTopologyMesh = null
                        anatomicalRig = null
                        topologyReport = null
                        error = null
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Restore mesh before topology rebuild") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { anatomicalControls = anatomicalControls.mapValues { 0f } }) {
                        Text("Reset deformation")
                    }
                    OutlinedButton(
                        enabled = editableMesh != null && anatomicalControls.values.any { it != 0f },
                        onClick = {
                            runCatching {
                                editableMesh = CharacterMeshDeformation.apply(editableMesh!!, anatomicalControls)
                                anatomicalRig = null
                                topologyReport = null
                                preTopologyMesh = null
                                anatomicalControls = anatomicalControls.mapValues { 0f }
                                error = null
                            }.onFailure { error = it.message ?: "Anatomical deformation failed." }
                        }
                    ) { Text("Bake into editable mesh") }
                }
                Text("Anatomical skeletal facial rig", style = MaterialTheme.typography.titleMedium)
                Text(
                    skeletalFacialRig?.let { "Live skeletal rig: ${it.joints.size} joints, ${it.weights.vertexCount} bound vertices, ${it.constraints.size} joint constraint profiles." }
                        ?: "Generate a joint hierarchy and normalized per-vertex skin weights on the current head mesh. Joint poses are constrained and evaluated from the immutable bind surface.",
                    style = MaterialTheme.typography.bodySmall
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        enabled = editableMesh != null,
                        onClick = {
                            runCatching {
                                val bind = editableMesh ?: kotlin.error("Build or select the head mesh first.")
                                val generated = AnatomicalFacialRigging.generate(bind)
                                skeletalFacialRig = generated
                                skeletalFacialBindMesh = bind
                                skeletalFacialPoses = List(generated.joints.size) { FacialJointPose() }
                                skeletalFacialActionUnits = emptyMap()
                                editableMesh = AnatomicalFacialRigging.deform(bind, generated, skeletalFacialPoses)
                                error = null
                            }.onFailure { error = "Anatomical skeletal rig generation failed: ${it.message}" }
                        }
                    ) { Text("Generate skeletal facial rig") }
                    OutlinedButton(
                        enabled = skeletalFacialRig != null && skeletalFacialBindMesh != null,
                        onClick = {
                            runCatching {
                                val rig = skeletalFacialRig ?: kotlin.error("Generate the skeletal facial rig first.")
                                val bind = skeletalFacialBindMesh ?: kotlin.error("Skeletal facial bind mesh is missing.")
                                skeletalFacialPoses = List(rig.joints.size) { FacialJointPose() }
                                skeletalFacialActionUnits = emptyMap()
                                editableMesh = AnatomicalFacialRigging.deform(bind, rig, skeletalFacialPoses)
                                error = null
                            }.onFailure { error = "Skeletal facial reset failed: ${it.message}" }
                        }
                    ) { Text("Reset skeletal pose") }
                }
                skeletalFacialRig?.let { rig ->
                    val jawIndex = rig.joints.indexOfFirst { it.id == "jaw" }
                    listOf(
                        Triple("Left brow inner lift", "left_brow_inner", -0.025f..0.035f),
                        Triple("Left brow outer lift", "left_brow_outer", -0.025f..0.035f),
                        Triple("Right brow inner lift", "right_brow_inner", -0.025f..0.035f),
                        Triple("Right brow outer lift", "right_brow_outer", -0.025f..0.035f),
                        Triple("Left upper eyelid", "left_upper_lid", -0.025f..0.025f),
                        Triple("Right upper eyelid", "right_upper_lid", -0.025f..0.025f),
                        Triple("Left cheek lift", "left_cheek", -0.035f..0.035f),
                        Triple("Right cheek lift", "right_cheek", -0.035f..0.035f),
                        Triple("Upper lip center", "upper_lip_center", -0.035f..0.035f),
                        Triple("Lower lip center", "lower_lip_center", -0.035f..0.035f)
                    ).forEach { (label, jointId, range) ->
                        val jointIndex = rig.joints.indexOfFirst { it.id == jointId }
                        if (jointIndex >= 0) {
                            val value = skeletalFacialPoses.getOrNull(jointIndex)?.translation?.y ?: 0f
                            Measure(label, value, range, invalidateBuild = false) { next ->
                                updateSkeletalJointTranslation(jointId, 1, next)
                            }
                        }
                    }
                    Text("FACS Action Units — skeletal drivers", style = MaterialTheme.typography.titleSmall)
                    listOf(
                        "AU1" to "Inner brow raiser",
                        "AU2" to "Outer brow raiser",
                        "AU4" to "Brow lowerer",
                        "AU5" to "Upper lid raiser",
                        "AU6" to "Cheek raiser",
                        "AU7" to "Lid tightener",
                        "AU9" to "Nose wrinkler",
                        "AU10" to "Upper lip raiser",
                        "AU12" to "Lip corner puller",
                        "AU15" to "Lip corner depressor",
                        "AU17" to "Chin raiser",
                        "AU20" to "Lip stretcher",
                        "AU23" to "Lip tightener",
                        "AU25" to "Lips part",
                        "AU26" to "Jaw drop",
                        "AU27" to "Mouth stretch"
                    ).forEach { (id, label) ->
                        Measure("$id — $label", skeletalFacialActionUnits[id] ?: 0f, 0f..1f, invalidateBuild = false) { value ->
                            updateSkeletalActionUnit(id, value)
                        }
                    }
                    if (jawIndex >= 0) {
                        val jawPose = skeletalFacialPoses.getOrNull(jawIndex) ?: FacialJointPose()
                        val q = jawPose.rotation
                        val jawAngle = kotlin.math.atan2(2f * (q[3] * q[0] + q[1] * q[2]), 1f - 2f * (q[0] * q[0] + q[1] * q[1]))
                        Measure("Mandible joint rotation (radians)", jawAngle, -0.15f..0.62f, invalidateBuild = false) { angle ->
                            runCatching {
                                val bind = skeletalFacialBindMesh ?: kotlin.error("Skeletal facial bind mesh is missing.")
                                val poses = skeletalFacialPoses.toMutableList()
                                poses[jawIndex] = jawPose.copy(rotation = listOf(kotlin.math.sin(angle * 0.5f), 0f, 0f, kotlin.math.cos(angle * 0.5f)))
                                skeletalFacialPoses = poses
                                editableMesh = AnatomicalFacialRigging.deform(bind, rig, poses)
                                error = null
                            }.onFailure { error = "Jaw joint evaluation failed: ${it.message}" }
                        }
                    }
                }
                Text("Articulated facial rig", style = MaterialTheme.typography.titleMedium)
                Text(
                    facialRig?.let { "Bound facial rig: ${it.bindVertexCount} weighted vertices. Changes are evaluated from the original bind mesh to avoid cumulative drift." }
                        ?: "Generate facial weights from the selected character mesh before editing the jaw, eyelids, lips or gaze.",
                    style = MaterialTheme.typography.bodySmall
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        enabled = editableMesh != null,
                        onClick = {
                            runCatching {
                                val source = editableMesh ?: kotlin.error("Select a character mesh first.")
                                facialRig = FacialRigging.generate(source)
                                facialExpressions = FacialBlendShapes.generate(source)
                                facialBindMesh = source
                                anatomicalRig = null
                                topologyReport = null
                                error = null
                            }.onFailure { error = "Facial rig generation failed: ${it.message}" }
                        }
                    ) { Text("Generate facial rig") }
                    OutlinedButton(
                        enabled = facialRig != null && facialBindMesh != null,
                        onClick = {
                            val bind = facialBindMesh
                            val rig = facialRig
                            if (bind != null && rig != null) {
                                facialRig = FacialRigging.reset(rig)
                                editableMesh = facialExpressions?.let { FacialBlendShapes.deform(bind, it.copy(weights = emptyMap())) } ?: bind
                                facialExpressions = facialExpressions?.let { it.copy(weights = emptyMap()) }
                                error = null
                            }
                        }
                    ) { Text("Reset facial pose") }
                }
                @Composable fun FacialControl(label: String, id: String, value: Float, range: ClosedFloatingPointRange<Float> = 0f..1f) {
                    Measure(label, value, range, invalidateBuild = false) { next ->
                        runCatching {
                            val rig = facialRig ?: kotlin.error("Generate the facial rig first.")
                            val bind = facialBindMesh ?: kotlin.error("Facial bind mesh is missing.")
                            val updated = FacialRigging.setControl(rig, id, next)
                            val rigPose = FacialRigging.deform(bind, updated)
                            editableMesh = facialExpressions?.let { FacialBlendShapes.deform(rigPose, it) } ?: rigPose
                            facialRig = updated
                            mandibleRig = null
                            mandibleBindMesh = null
                            anatomicalRig = null
                            topologyReport = null
                            error = null
                        }.onFailure { error = "Facial deformation failed: ${it.message}" }
                    }
                }
                if (facialRig != null) {
                    Text("Composite facial expressions", style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("happy", "joy", "sad").forEach { expression ->
                            OutlinedButton(onClick = {
                                runCatching {
                                    val bind = facialBindMesh ?: kotlin.error("Facial bind mesh is missing.")
                                    val current = facialExpressions ?: FacialBlendShapes.generate(bind)
                                    val weights = FacialExpressionSystem.weights(expression)
                                    val updated = current.copy(weights = weights.filterKeys { it in current.targetDeltas })
                                    val rigPose = FacialRigging.deform(bind, facialRig!!)
                                    editableMesh = FacialBlendShapes.deform(rigPose, updated)
                                    facialExpressions = updated
                                    mandibleRig = null
                                    mandibleBindMesh = null
                                    error = null
                                }.onFailure { error = "Expression application failed: ${it.message}" }
                            }) { Text(expression.replaceFirstChar { it.uppercase() }) }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("anger", "fear", "disgust").forEach { expression ->
                            OutlinedButton(onClick = {
                                runCatching {
                                    val bind = facialBindMesh ?: kotlin.error("Facial bind mesh is missing.")
                                    val current = facialExpressions ?: FacialBlendShapes.generate(bind)
                                    val weights = FacialExpressionSystem.weights(expression)
                                    val updated = current.copy(weights = weights.filterKeys { it in current.targetDeltas })
                                    val rigPose = FacialRigging.deform(bind, facialRig!!)
                                    editableMesh = FacialBlendShapes.deform(rigPose, updated)
                                    facialExpressions = updated
                                    error = null
                                }.onFailure { error = "Expression application failed: ${it.message}" }
                            }) { Text(expression.replaceFirstChar { it.uppercase() }) }
                        }
                    }
                    Text("Jaw articulation", style = MaterialTheme.typography.titleSmall)
                    FacialControl("Jaw hinge opening", "jaw_open", facialRig!!.jawOpen)
                    Text("Independent eyelid controls", style = MaterialTheme.typography.titleSmall)
                    FacialControl("Left upper eyelid", "upper_lid_left", facialRig!!.upperLidLeft)
                    FacialControl("Left lower eyelid", "lower_lid_left", facialRig!!.lowerLidLeft)
                    FacialControl("Right upper eyelid", "upper_lid_right", facialRig!!.upperLidRight)
                    FacialControl("Right lower eyelid", "lower_lid_right", facialRig!!.lowerLidRight)
                    FacialControl("Left blink", "blink_left", facialRig!!.blinkLeft)
                    FacialControl("Right blink", "blink_right", facialRig!!.blinkRight)
                    Text("Lip articulation", style = MaterialTheme.typography.titleSmall)
                    FacialControl("Upper lip raise", "upper_lip_raise", facialRig!!.upperLipRaise)
                    FacialControl("Lower lip drop", "lower_lip_drop", facialRig!!.lowerLipDrop)
                    FacialControl("Lip pucker", "lip_pucker", facialRig!!.lipPucker)
                    FacialControl("Left smile", "smile_left", facialRig!!.smileLeft)
                    FacialControl("Right smile", "smile_right", facialRig!!.smileRight)
                    Text("Structured lip geometry", style = MaterialTheme.typography.titleSmall)
                    Text("These controls deform the generated upper/lower lip surface from its bind geometry; they do not deform only the surrounding skin mesh.", style = MaterialTheme.typography.bodySmall)
                    Measure("Upper lip raise", lipGeometryControls.upperRaise, -1f..1f, invalidateBuild = false) { runCatching { applyLipControls(lipGeometryControls.copy(upperRaise = it)) }.onFailure { error = it.message } }
                    Measure("Upper lip lowering", lipGeometryControls.upperLowering, -1f..1f, invalidateBuild = false) { runCatching { applyLipControls(lipGeometryControls.copy(upperLowering = it)) }.onFailure { error = it.message } }
                    Measure("Lower lip raise", lipGeometryControls.lowerRaise, -1f..1f, invalidateBuild = false) { runCatching { applyLipControls(lipGeometryControls.copy(lowerRaise = it)) }.onFailure { error = it.message } }
                    Measure("Lower lip lowering", lipGeometryControls.lowerLowering, -1f..1f, invalidateBuild = false) { runCatching { applyLipControls(lipGeometryControls.copy(lowerLowering = it)) }.onFailure { error = it.message } }
                    Measure("Upper lip thickness", lipGeometryControls.upperThickness, -1f..1f, invalidateBuild = false) { runCatching { applyLipControls(lipGeometryControls.copy(upperThickness = it)) }.onFailure { error = it.message } }
                    Measure("Lower lip thickness", lipGeometryControls.lowerThickness, -1f..1f, invalidateBuild = false) { runCatching { applyLipControls(lipGeometryControls.copy(lowerThickness = it)) }.onFailure { error = it.message } }
                    Measure("Lip protrusion", lipGeometryControls.protrusion, -1f..1f, invalidateBuild = false) { runCatching { applyLipControls(lipGeometryControls.copy(protrusion = it)) }.onFailure { error = it.message } }
                    Measure("Lip width", lipGeometryControls.width, -1f..1f, invalidateBuild = false) { runCatching { applyLipControls(lipGeometryControls.copy(width = it)) }.onFailure { error = it.message } }
                    Measure("Cupid's bow", lipGeometryControls.cupidBow, -1f..1f, invalidateBuild = false) { runCatching { applyLipControls(lipGeometryControls.copy(cupidBow = it)) }.onFailure { error = it.message } }
                    Measure("Left mouth corner", lipGeometryControls.leftCorner, -1f..1f, invalidateBuild = false) { runCatching { applyLipControls(lipGeometryControls.copy(leftCorner = it)) }.onFailure { error = it.message } }
                    Measure("Right mouth corner", lipGeometryControls.rightCorner, -1f..1f, invalidateBuild = false) { runCatching { applyLipControls(lipGeometryControls.copy(rightCorner = it)) }.onFailure { error = it.message } }
                    Measure("Lip pucker", lipGeometryControls.pucker, 0f..1f, invalidateBuild = false) { runCatching { applyLipControls(lipGeometryControls.copy(pucker = it)) }.onFailure { error = it.message } }
                    Measure("Lip stretch", lipGeometryControls.stretch, -1f..1f, invalidateBuild = false) { runCatching { applyLipControls(lipGeometryControls.copy(stretch = it)) }.onFailure { error = it.message } }
                    Measure("Lip compression", lipGeometryControls.compression, 0f..1f, invalidateBuild = false) { runCatching { applyLipControls(lipGeometryControls.copy(compression = it)) }.onFailure { error = it.message } }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { runCatching { applyLipControls(LipGeometryControls()) }.onFailure { error = it.message } }) { Text("Reset lip geometry") }
                        OutlinedButton(onClick = { runCatching { applyLipControls(lipGeometryControls.copy(symmetry = !lipGeometryControls.symmetry)) }.onFailure { error = it.message } }) { Text(if (lipGeometryControls.symmetry) "Disable symmetry" else "Enable symmetry") }
                    }
                    lipGeometryReport?.let { report ->
                        Text("Lip mesh: ${report.affectedVertexCount} vertices changed • max displacement ${"%.5f".format(report.maximumDisplacement)} • topology preserved: ${report.topologyPreserved} • valid: ${report.validation.isValid}", style = MaterialTheme.typography.bodySmall)
                    }
                    Text("Eye direction approximation", style = MaterialTheme.typography.titleSmall)
                    FacialControl("Left eye horizontal gaze", "eye_look_x_left", (facialRig!!.eyeLookXLeft + 1f) * 0.5f)
                    FacialControl("Left eye vertical gaze", "eye_look_y_left", (facialRig!!.eyeLookYLeft + 1f) * 0.5f)
                    FacialControl("Right eye horizontal gaze", "eye_look_x_right", (facialRig!!.eyeLookXRight + 1f) * 0.5f)
                    FacialControl("Right eye vertical gaze", "eye_look_y_right", (facialRig!!.eyeLookYRight + 1f) * 0.5f)
                    FacialControl("Left brow raise", "brow_raise_left", facialRig!!.browRaiseLeft)
                    FacialControl("Right brow raise", "brow_raise_right", facialRig!!.browRaiseRight)
                }
                Text("Mandible biomechanics", style = MaterialTheme.typography.titleMedium)
                Text(
                    mandibleRig?.let { "Bilateral condylar rig bound to ${it.bindVertexCount} vertices; five muscle groups available. This is a real-time kinematic/force approximation, not a medical FEM model." }
                        ?: "Generate bilateral TMJ landmarks and bind the lower-face region before editing jaw motion.",
                    style = MaterialTheme.typography.bodySmall
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        enabled = editableMesh != null,
                        onClick = {
                            runCatching {
                                val bind = editableMesh ?: kotlin.error("Build or select a character mesh first.")
                                mandibleRig = MandibleBiomechanics.generate(bind)
                                mandibleBindMesh = bind
                                mandibleControls = MandibleControls()
                                mandibleMuscleActivations = MandibleBiomechanics.neutralActivations(mandibleRig!!)
                                mandibleMuscleDriven = false
                                error = null
                            }.onFailure { error = "Mandible rig generation failed: ${it.message}" }
                        }
                    ) { Text("Generate mandible / TMJ rig") }
                    OutlinedButton(
                        enabled = mandibleRig != null && mandibleBindMesh != null,
                        onClick = {
                            mandibleRig = null
                            mandibleBindMesh = null
                            mandibleControls = MandibleControls()
                            mandibleMuscleActivations = emptyMap()
                            mandibleMuscleDriven = false
                            error = null
                        }
                    ) { Text("Remove mandible rig") }
                }
                if (mandibleRig != null && mandibleBindMesh != null) {
                    val rig = mandibleRig!!
                    val bind = mandibleBindMesh!!
                    Text("Bilateral TMJ landmarks", style = MaterialTheme.typography.titleSmall)
                    Text("Left condyle: ${rig.leftCondylarCenter}; Right condyle: ${rig.rightCondylarCenter}", style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { mandibleMuscleDriven = !mandibleMuscleDriven }) {
                        Text(if (mandibleMuscleDriven) "Muscle-driven mode: ON" else "Kinematic mode: ON")
                    }
                    Measure("Jaw opening", mandibleControls.opening, 0f..1f, invalidateBuild = false) { value ->
                        mandibleControls = mandibleControls.copy(opening = value)
                        runCatching {
                            editableMesh = MandibleBiomechanics.simulate(bind,rig,mandibleControls,mandibleMuscleActivations,mandibleMuscleDriven).mesh
                        }.onFailure { error = "Jaw opening failed: ${it.message}" }
                    }
                    Measure("Jaw protrusion / retrusion", (mandibleControls.protrusion+1f)*0.5f, 0f..1f, invalidateBuild = false) { value ->
                        mandibleControls = mandibleControls.copy(protrusion = value*2f-1f)
                        runCatching {
                            editableMesh = MandibleBiomechanics.simulate(bind,rig,mandibleControls,mandibleMuscleActivations,mandibleMuscleDriven).mesh
                        }.onFailure { error = "Jaw translation failed: ${it.message}" }
                    }
                    Measure("Left / right excursion", (mandibleControls.lateralExcursion+1f)*0.5f, 0f..1f, invalidateBuild = false) { value ->
                        mandibleControls = mandibleControls.copy(lateralExcursion = value*2f-1f)
                        runCatching {
                            editableMesh = MandibleBiomechanics.simulate(bind,rig,mandibleControls,mandibleMuscleActivations,mandibleMuscleDriven).mesh
                        }.onFailure { error = "Lateral jaw movement failed: ${it.message}" }
                    }
                    Text("Muscle activation", style = MaterialTheme.typography.titleSmall)
                    rig.muscles.forEach { muscle ->
                        val activation = mandibleMuscleActivations[muscle.id] ?: 0f
                        Measure(muscle.id.replace('_',' ').replaceFirstChar { it.uppercase() },activation,0f..1f,invalidateBuild=false) { value ->
                            mandibleMuscleActivations = mandibleMuscleActivations + (muscle.id to value)
                            runCatching {
                                editableMesh = MandibleBiomechanics.simulate(bind,rig,mandibleControls,mandibleMuscleActivations,mandibleMuscleDriven).mesh
                            }.onFailure { error = "Muscle evaluation failed: ${it.message}" }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            mandibleControls = MandibleControls()
                            mandibleMuscleActivations = MandibleBiomechanics.neutralActivations(rig)
                            mandibleMuscleDriven = false
                            editableMesh = bind
                            error = null
                        }) { Text("Reset jaw pose") }
                        Text("Weighted lower-face vertices: ${rig.jawRegionWeights.count { it > 0.01f }}", style = MaterialTheme.typography.bodySmall)
                    }
                }
                Text("PBR texture assignment", style = androidx.compose.material3.MaterialTheme.typography.titleMedium)
                Choice("Texture slot", materialSlot, CharacterMaterialSlot.values()) { materialSlot = it }
                OutlinedTextField(
                    value = materialTarget,
                    onValueChange = { materialTarget = it },
                    label = { Text("Target material name (* = all materials)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(onClick = {
                    val file = chooseCharacterTextureFile() ?: return@OutlinedButton
                    runCatching {
                        require(file.isFile && file.canRead()) { "Texture file is not readable." }
                        val targetName = materialTarget.trim().ifBlank { "*" }
                        val safeTarget = targetName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                        val safeFileName = file.name.replace(Regex("[^A-Za-z0-9._-]"), "_")
                        val assetPath = "textures/${safeTarget}_${materialSlot.name}_$safeFileName"
                        textureAssets = textureAssets + (assetPath to file.readBytes())
                        materialBindings = materialBindings.filterNot { it.slot == materialSlot && it.materialName == targetName } +
                            CharacterMaterialAssetBinding(materialSlot, assetPath, targetName)
                        error = null
                    }.onFailure { error = it.message }
                }) { Text("Choose texture for selected slot") }
                if (materialBindings.isNotEmpty()) {
                    materialBindings.forEach { binding ->
                        Text("${binding.materialName} • ${binding.slot} ← ${binding.assetPath}", style = MaterialTheme.typography.bodySmall)
                    }
                }
                buildResult?.let { result ->
                    when (result) {
                        is CharacterBuildResult.Success -> {
                            Text("Build successful: ${result.report.vertexCount} vertices · ${result.report.triangleCount} triangles · ${result.report.primitiveCount} primitives")
                            Text("Materials: ${result.report.materialNames.joinToString()}")
                            result.report.warnings.forEach { Text("Warning: $it") }
                        }
                        is CharacterBuildResult.Failure -> result.errors.forEach { Text(it) }
                    }
                }
                Text("Independent eyeball and eyelid motion", style = MaterialTheme.typography.titleMedium)
                Text(
                    "Each eye is now separate geometry. Gaze rotates the eyeball, iris and pupil around the eye centre; blink and vertical gaze deform the nearby skin surface as an eyelid response.",
                    style = MaterialTheme.typography.bodySmall
                )
                Measure("Left eye yaw", eyeMotionControls.yawLeftDegrees, -35f..35f, invalidateBuild = false) {
                    runCatching { applyEyeMotion(eyeMotionControls.copy(yawLeftDegrees = it)) }
                        .onFailure { error = "Left eye motion failed: ${it.message}" }
                }
                Measure("Left eye pitch", eyeMotionControls.pitchLeftDegrees, -25f..25f, invalidateBuild = false) {
                    runCatching { applyEyeMotion(eyeMotionControls.copy(pitchLeftDegrees = it)) }
                        .onFailure { error = "Left eye motion failed: ${it.message}" }
                }
                Measure("Left blink", eyeMotionControls.blinkLeft, 0f..1f, invalidateBuild = false) {
                    runCatching { applyEyeMotion(eyeMotionControls.copy(blinkLeft = it)) }
                        .onFailure { error = "Left blink failed: ${it.message}" }
                }
                Measure("Right eye yaw", eyeMotionControls.yawRightDegrees, -35f..35f, invalidateBuild = false) {
                    runCatching { applyEyeMotion(eyeMotionControls.copy(yawRightDegrees = it)) }
                        .onFailure { error = "Right eye motion failed: ${it.message}" }
                }
                Measure("Right eye pitch", eyeMotionControls.pitchRightDegrees, -25f..25f, invalidateBuild = false) {
                    runCatching { applyEyeMotion(eyeMotionControls.copy(pitchRightDegrees = it)) }
                        .onFailure { error = "Right eye motion failed: ${it.message}" }
                }
                Measure("Right blink", eyeMotionControls.blinkRight, 0f..1f, invalidateBuild = false) {
                    runCatching { applyEyeMotion(eyeMotionControls.copy(blinkRight = it)) }
                        .onFailure { error = "Right blink failed: ${it.message}" }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        enabled = buildResult is CharacterBuildResult.Success && eyeBindModel != null,
                        onClick = {
                            runCatching { applyEyeMotion(EyeMotionControls()) }
                                .onFailure { error = "Eye pose reset failed: ${it.message}" }
                        }
                    ) { Text("Reset eye pose") }
                }
                eyeMotionReport?.let { report ->
                    Text(
                        "Eye deformation: left ${report.movedLeftVertices} vertices · right ${report.movedRightVertices} vertices · eyelid surface ${report.movedEyelidVertices} vertices.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "Eye contact: tested ${report.testedLidVertices} lid vertices · initial penetrations ${report.penetratingLidVertices} · corrected ${report.correctedLidVertices} · max penetration ${"%.5f".format(report.maximumPenetration)} · remaining clearance ${"%.5f".format(report.minimumSurfaceClearance)} · satisfied: ${report.contactConstraintSatisfied}",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Text("Generated glTF muscle simulation", style = MaterialTheme.typography.titleMedium)
                Text(
                    muscleBindMesh?.let { "Bound to generated glTF skin primitive: ${it.vertices.size} vertices / ${it.triangleCount} triangles." }
                        ?: "Build the character mesh, then bind its generated glTF skin primitive to enable muscle editing.",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedButton(
                    enabled = buildResult is CharacterBuildResult.Success,
                    onClick = {
                        runCatching {
                            val built = buildResult as? CharacterBuildResult.Success
                                ?: error("Build the character before binding its glTF skin mesh.")
                            muscleBindMesh = GltfMuscleSimulation.extractSkinMesh(built.asset)
                            muscleActivations = CharacterMuscleGroup.values().associateWith { 0f }
                            muscleReport = null
                            error = null
                        }.onFailure { error = "Could not bind generated glTF skin: ${it.message}" }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Bind generated glTF skin mesh") }
                CharacterMuscleGroup.values().forEach { group ->
                    Measure(
                        group.name.replace('_', ' '),
                        muscleActivations.getValue(group),
                        0f..1f,
                        invalidateBuild = false
                    ) { value -> muscleActivations = muscleActivations + (group to value) }
                }
                OutlinedButton(
                    enabled = muscleBindMesh != null && muscleActivations.values.any { it > 0f } &&
                        buildResult is CharacterBuildResult.Success,
                    onClick = {
                        runCatching {
                            val built = buildResult as? CharacterBuildResult.Success
                                ?: error("Build the character before running muscle simulation.")
                            val bind = muscleBindMesh ?: error("Bind the generated glTF skin mesh first.")
                            val neutralEyeModel = eyeBindModel ?: built.asset
                            val simulated = GltfMuscleSimulation.simulate(
                                model = neutralEyeModel,
                                bindMesh = bind,
                                activations = muscleActivations
                            )
                            eyeBindModel = simulated.model
                            val (posedModel, eyeReport) = EyeballMotionSystem.apply(simulated.model, eyeMotionControls)
                            eyeMotionReport = eyeReport
                            buildResult = built.copy(asset = posedModel)
                            editableMesh = GltfMuscleSimulation.extractSkinMesh(posedModel)
                            muscleReport = simulated.report
                            anatomicalRig = null
                            topologyReport = null
                            preTopologyMesh = null
                            error = null
                        }.onFailure { error = "Muscle simulation failed: ${it.message}" }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Simulate muscles on generated glTF skin") }
                muscleReport?.let { report ->
                    Text(
                        "Muscle solve: ${report.activeMuscleCount}/${report.muscleCount} active • ${report.affectedVertexCount} vertices changed • max displacement ${"%.4f".format(report.maximumDisplacement)} • topology preserved: ${report.topologyPreserved}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "The glTF skin primitive and the Desktop scene EditableMesh now contain the simulated geometry. Other material primitives are retained unchanged.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                error?.let { Text(it) }
            }
        },
        confirmButton = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    val migrated = chooseLegacyCharacterDefinitionToLoad() ?: return@OutlinedButton
                    baseDefinition = migrated.definition
                    val d = migrated.definition
                    skeletalFacialRig = d.anatomicalFacialRig
                    skeletalFacialBindMesh = d.anatomicalFacialBindMesh
                    skeletalFacialPoses = d.anatomicalFacialPose
                    skeletalFacialActionUnits = d.anatomicalFacialActionUnits
                    name = d.name
                    style = enumValueOf(d.appearance.style)
                    clothing = enumValueOf(d.appearance.clothing)
                    skin = enumValueOf(d.appearance.skinTone)
                    hair = enumValueOf(d.appearance.hairStyle)
                    hairColor = enumValueOf(d.appearance.hairColor)
                    outfit = enumValueOf(d.appearance.outfitStyle)
                    height = d.body.heightMeters
                    shoulder = d.body.shoulderWidth
                    chest = d.body.chestWidth
                    waist = d.body.waistWidth
                    hips = d.body.hipWidth
                    muscle = d.body.muscularity
                    fat = d.body.bodyFat
                    editableMesh = null
                    textureAssets = emptyMap()
                    materialBindings = emptyList()
                    buildResult = CharacterBuildService.build(d)
                    error = migrated.warnings.takeIf { it.isNotEmpty() }?.joinToString("\n")
                }) { Text("Import Legacy JSON") }
                OutlinedButton(onClick = {
                    val loaded = chooseCharacterPackageToLoad() ?: return@OutlinedButton
                    val d = loaded.manifest.definition
                    baseDefinition = d
                    facialRig = d.facialRig
                    facialBindMesh = d.facialBindMesh
                    facialExpressions = d.facialBlendShapes
                    skeletalFacialRig = d.anatomicalFacialRig
                    skeletalFacialBindMesh = d.anatomicalFacialBindMesh
                    skeletalFacialPoses = d.anatomicalFacialPose
                    name = d.name
                    style = enumValueOf(d.appearance.style)
                    clothing = enumValueOf(d.appearance.clothing)
                    skin = enumValueOf(d.appearance.skinTone)
                    hair = enumValueOf(d.appearance.hairStyle)
                    hairColor = enumValueOf(d.appearance.hairColor)
                    outfit = enumValueOf(d.appearance.outfitStyle)
                    height = d.body.heightMeters
                    shoulder = d.body.shoulderWidth
                    chest = d.body.chestWidth
                    waist = d.body.waistWidth
                    hips = d.body.hipWidth
                    muscle = d.body.muscularity
                    fat = d.body.bodyFat
                    val rebuilt = CharacterBuildService.build(d)
                    if (rebuilt is CharacterBuildResult.Success) {
                        eyeBindModel = rebuilt.asset
                        lipBindPrimitive = rebuilt.asset.primitives.singleOrNull { it.name == "lips" }
                        lipGeometryControls = loaded.manifest.lipGeometryControls
                        eyeMotionControls = loaded.manifest.eyeMotion
                        val (eyePosedModel, report) = EyeballMotionSystem.apply(rebuilt.asset, eyeMotionControls)
                        val (posedModel, lipReport) = applyLipPose(eyePosedModel, lipGeometryControls)
                        eyeMotionReport = report
                        lipGeometryReport = lipReport
                        buildResult = rebuilt.copy(asset = posedModel)
                        editableMesh = loaded.editableMesh ?: GltfMuscleSimulation.extractSkinMesh(posedModel)
                        muscleBindMesh = GltfMuscleSimulation.extractSkinMesh(rebuilt.asset)
                    } else {
                        buildResult = rebuilt
                        eyeBindModel = null
                        eyeMotionReport = null
                        editableMesh = loaded.editableMesh
                    }
                    textureAssets = loaded.assets.filterKeys { it.startsWith("textures/") }
                    materialBindings = loaded.manifest.materialBindings
                    loaded.manifest.materialBindings.firstOrNull()?.let { binding ->
                        materialSlot = binding.slot
                        materialTarget = binding.materialName
                    } ?: run {
                        materialSlot = CharacterMaterialSlot.BASE_COLOR
                        materialTarget = "*"
                    }
                    error = null
                }) { Text("Load Character") }
                OutlinedButton(onClick = {
                    val candidate = runCatching { definition() }.getOrElse {
                        error = it.message ?: "Invalid character settings"
                        return@OutlinedButton
                    }
                    val result = CharacterBuildService.build(candidate)
                    if (result is CharacterBuildResult.Failure) {
                        error = result.errors.joinToString("; ")
                    } else {
                        val saved = runCatching {
                            chooseCharacterPackageToSave(candidate, editableMesh, textureAssets, materialBindings, eyeMotionControls, lipGeometryControls)
                        }
                        saved.onSuccess {
                            if (it != null) {
                                baseDefinition = candidate
                                error = null
                            }
                        }.onFailure { error = it.message ?: "Could not save character package." }
                    }
                }) { Text("Save Character") }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    error = null
                    val candidate = runCatching { definition() }.getOrElse {
                        error = it.message ?: "Invalid character settings"
                        return@OutlinedButton
                    }
                    buildResult = CharacterBuildService.build(candidate)
                    if (buildResult is CharacterBuildResult.Failure) {
                        muscleBindMesh = null
                        muscleReport = null
                        error = (buildResult as CharacterBuildResult.Failure).errors.joinToString("; ")
                    } else {
                        eyeBindModel = (buildResult as CharacterBuildResult.Success).asset
                        lipBindPrimitive = eyeBindModel?.primitives?.singleOrNull { it.name == "lips" }
                        lipGeometryControls = LipGeometryControls()
                        lipGeometryReport = null
                        eyeMotionControls = EyeMotionControls()
                        eyeMotionReport = null
                        muscleBindMesh = runCatching {
                            GltfMuscleSimulation.extractSkinMesh(eyeBindModel ?: (buildResult as CharacterBuildResult.Success).asset)
                        }.getOrElse {
                            error = "Generated character has no editable skin primitive: ${it.message}"
                            null
                        }
                        // Use the generated skin primitive as the actual face/body editing mesh.
                        editableMesh = muscleBindMesh
                        facialBindMesh = null
                        facialRig = null
                        facialExpressions = null
                        skeletalFacialRig = null
                        skeletalFacialBindMesh = null
                        skeletalFacialPoses = emptyList()
                        skeletalFacialActionUnits = emptyMap()
                        mandibleRig = null
                        mandibleBindMesh = null
                        mandibleControls = MandibleControls()
                        mandibleMuscleActivations = emptyMap()
                        mandibleMuscleDriven = false
                        muscleActivations = CharacterMuscleGroup.values().associateWith { 0f }
                        muscleReport = null
                    }
                }) { Text("Build mesh") }
                Button(
                    enabled = buildResult is CharacterBuildResult.Success && name.isNotBlank(),
                    onClick = {
                        val candidate = definition()
                        val result = buildResult as? CharacterBuildResult.Success ?: return@Button
                        onApply(
                            candidate, result.report, editableMesh, anatomicalRig,
                            mandibleRig?.let { rig ->
                                MandibleAuthoringState(
                                    rig, mandibleBindMesh ?: editableMesh ?: error("Mandible bind mesh is missing."),
                                    mandibleControls, mandibleMuscleActivations, mandibleMuscleDriven
                                )
                            },
                            result.asset,
                            CharacterAssetPackageStore.resolveMaterialBindings(result.asset, textureAssets, materialBindings)
                        )
                    }
                ) { Text("Apply to 3D preview") }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}


private fun chooseCharacterPackageToSave(
    definition: CharacterDefinition,
    editableMesh: EditableMesh?,
    textureAssets: Map<String, ByteArray>,
    materialBindings: List<CharacterMaterialAssetBinding>,
    eyeMotion: EyeMotionControls,
    lipGeometryControls: LipGeometryControls
): File? {
    val chooser = JFileChooser().apply {
        dialogTitle = "Save GPlatform character package"
        selectedFile = File(definition.id + ".gcharacter")
        fileFilter = FileNameExtensionFilter("GPlatform character (*.gcharacter)", "gcharacter")
    }
    if (chooser.showSaveDialog(null) != JFileChooser.APPROVE_OPTION) return null
    val selected = chooser.selectedFile
    val target = if (selected.name.endsWith(".gcharacter", true)) selected
        else File(selected.parentFile, selected.name + ".gcharacter")
    val assetChooser = JFileChooser().apply {
        dialogTitle = "Optional: embed texture, audio and other character assets"
        isMultiSelectionEnabled = true
    }
    val selectedAssets = if (assetChooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION)
        assetChooser.selectedFiles.toList() else emptyList()
    val attachments = selectedAssets.mapIndexed { index, file ->
        require(file.isFile && file.canRead()) { "Asset is not readable: ${file.name}" }
        val safeName = file.name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        "attachments/${index}_$safeName" to file.readBytes()
    }.toMap()
    val embedded = attachments + textureAssets
    return CharacterAssetPackageStore.save(target, definition, embedded, editableMesh, materialBindings, eyeMotion, lipGeometryControls)
}

private fun chooseCharacterPackageToLoad(): LoadedCharacterPackage? {
    val chooser = JFileChooser().apply {
        dialogTitle = "Load GPlatform character package"
        fileFilter = FileNameExtensionFilter("GPlatform character (*.gcharacter)", "gcharacter")
    }
    if (chooser.showOpenDialog(null) != JFileChooser.APPROVE_OPTION) return null
    return try {
        CharacterAssetPackageStore.load(chooser.selectedFile).also { loaded ->
            JOptionPane.showMessageDialog(
                null,
                "Reloaded ${loaded.manifest.definition.name}: ${loaded.model.vertexCount} vertices, ${loaded.assets.size} embedded assets.",
                "Character loaded",
                JOptionPane.INFORMATION_MESSAGE
            )
        }
    } catch (failure: Exception) {
        JOptionPane.showMessageDialog(null, failure.message ?: "Could not load character package.",
            "Character load failed", JOptionPane.ERROR_MESSAGE)
        null
    }
}

private fun chooseCharacterTextureFile(): File? {
    val chooser = JFileChooser().apply {
        dialogTitle = "Choose a texture image for the selected PBR slot"
        fileFilter = FileNameExtensionFilter("Supported texture images", "png", "jpg", "jpeg", "ktx2")
    }
    return if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) chooser.selectedFile else null
}


private fun chooseLegacyCharacterDefinitionToLoad(): CharacterDefinitionMigrationResult? {
    val chooser = JFileChooser().apply {
        dialogTitle = "Import an older GPlatform character definition"
        fileFilter = FileNameExtensionFilter("Legacy character JSON (*.json)", "json")
    }
    if (chooser.showOpenDialog(null) != JFileChooser.APPROVE_OPTION) return null
    return try {
        when (val outcome = CharacterDefinitionMigrator.migrateLegacyJson(chooser.selectedFile.readText(Charsets.UTF_8))) {
            is CharacterDefinitionMigrationOutcome.Success -> {
                val migrated = outcome.result
                JOptionPane.showMessageDialog(
                    null,
                    "Migrated ${migrated.definition.name} to CharacterDefinition v${migrated.definition.schemaVersion}.\n" +
                        "Preserved ${migrated.migratedFields.size} mapped fields." +
                        migrated.warnings.takeIf { it.isNotEmpty() }?.joinToString("\n", prefix = "\nWarnings:\n").orEmpty(),
                    "Legacy character migrated",
                    if (migrated.warnings.isEmpty()) JOptionPane.INFORMATION_MESSAGE else JOptionPane.WARNING_MESSAGE
                )
                migrated
            }
            is CharacterDefinitionMigrationOutcome.Failure -> {
                JOptionPane.showMessageDialog(null, outcome.errors.joinToString("\n"), "Legacy migration failed", JOptionPane.ERROR_MESSAGE)
                null
            }
        }
    } catch (failure: Exception) {
        JOptionPane.showMessageDialog(null, failure.message ?: "Could not read legacy character file.",
            "Legacy migration failed", JOptionPane.ERROR_MESSAGE)
        null
    }
}
