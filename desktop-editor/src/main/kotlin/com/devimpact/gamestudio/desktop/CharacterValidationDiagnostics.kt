package com.devimpact.gamestudio.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.devimpact.gamestudio.core.*
import java.io.File
import java.text.DateFormat
import java.util.Date
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlin.math.abs

@Serializable internal enum class DiagnosticSeverity { CRITICAL, ERROR, WARNING, INFO, NOT_VERIFIED }
@Serializable internal enum class DiagnosticCategory { CHARACTER, STRUCTURE, GEOMETRY, TOPOLOGY, SKELETON, SKINNING, FACIAL_RIG, MORPH, MATERIALS, TEXTURES, ANIMATION, DOCUMENT }

@Serializable internal data class DiagnosticIssue(
    val id: String, val validatorId: String, val code: String, val title: String, val description: String,
    val severity: DiagnosticSeverity, val category: DiagnosticCategory, val objectId: String? = null,
    val objectName: String? = null, val evidence: String, val expected: String? = null,
    val actual: String? = null, val resolution: String? = null
)
@Serializable internal data class DiagnosticCheck(val id: String, val category: DiagnosticCategory, val status: String, val inspected: Int, val summary: String)
@Serializable internal data class DiagnosticReport(
    val documentId: String, val revision: Long, val characterName: String, val generatedAtMillis: Long,
    val checks: List<DiagnosticCheck>, val issues: List<DiagnosticIssue>, val notVerifiable: List<String>
) {
    val critical get() = issues.count { it.severity == DiagnosticSeverity.CRITICAL }
    val errors get() = issues.count { it.severity == DiagnosticSeverity.ERROR }
    val warnings get() = issues.count { it.severity == DiagnosticSeverity.WARNING }
    val notVerified get() = issues.count { it.severity == DiagnosticSeverity.NOT_VERIFIED }
}

/** Inspects only data actually represented by GameObjectSceneDocument. */
internal object CharacterValidationEngine {
    private val json = Json { prettyPrint = true; encodeDefaults = true }
    fun encode(report: DiagnosticReport) = json.encodeToString(report)

    fun validate(document: GameObjectSceneDocument, documentId: String, revision: Long): DiagnosticReport {
        val issues = mutableListOf<DiagnosticIssue>()
        val checks = mutableListOf<DiagnosticCheck>()
        val unsupported = mutableListOf<String>()
        fun add(id: String, code: String, title: String, detail: String, severity: DiagnosticSeverity,
                 category: DiagnosticCategory, obj: GameObject? = null, evidence: String,
                 expected: String? = null, actual: String? = null, fix: String? = null) {
            issues += DiagnosticIssue(id + ":" + code + ":" + (obj?.id ?: "") + ":" + issues.size,
                id, code, title, detail, severity, category, obj?.id, obj?.name, evidence, expected, actual, fix)
        }
        fun check(id: String, category: DiagnosticCategory, count: Int, summary: String) {
            checks += DiagnosticCheck(id, category, if (issues.none { it.validatorId == id }) "PASS" else "ISSUES", count, summary)
        }
        val objects = document.objects
        val byId = objects.associateBy { it.id }
        objects.groupBy { it.id }.filterValues { it.size > 1 }.forEach { (id, rows) ->
            add("character.ids","DUPLICATE_OBJECT_ID","Duplicate object ID","More than one object uses this ID.",
                DiagnosticSeverity.CRITICAL,DiagnosticCategory.CHARACTER,rows.first(),"id=" + id + "; count=" + rows.size,
                "Unique IDs",rows.size.toString(),"Assign unique IDs before saving.")
        }
        objects.forEach { obj ->
            if (obj.name.isBlank()) add("character.name","EMPTY_NAME","Empty object name","Object name is blank.",
                DiagnosticSeverity.WARNING,DiagnosticCategory.CHARACTER,obj,"name is blank",fix="Assign a descriptive name.")
            if (obj.parentId != null && !byId.containsKey(obj.parentId)) add("structure.parent","MISSING_PARENT",
                "Missing parent","Parent reference does not resolve in this document.",DiagnosticSeverity.ERROR,
                DiagnosticCategory.STRUCTURE,obj,"parentId=" + obj.parentId,"Existing object ID",obj.parentId,
                "Repair or restore the missing parent.")
            val t=obj.transform
            val values=listOf(t.position.x,t.position.y,t.position.z,t.rotationDegrees.x,t.rotationDegrees.y,t.rotationDegrees.z,t.scale.x,t.scale.y,t.scale.z)
            if (values.any { !it.isFinite() } || listOf(t.scale.x,t.scale.y,t.scale.z).any { it<=0f })
                add("structure.transform","INVALID_TRANSFORM","Invalid transform","Transform contains non-finite values or non-positive scale.",
                    DiagnosticSeverity.ERROR,DiagnosticCategory.STRUCTURE,obj,"transform=" + t,
                    "Finite values and positive scale",values.toString(),"Correct the transform.")
            val seen=mutableSetOf<String>(); var cursor:GameObject?=obj
            while(cursor!=null) {
                if(!seen.add(cursor.id)) {
                    add("structure.cycle","PARENT_CYCLE","Parent cycle","Parent chain revisits an object.",
                        DiagnosticSeverity.CRITICAL,DiagnosticCategory.STRUCTURE,obj,"cycle=" + seen.joinToString(" -> "),
                        fix="Break the cyclic parent relationship.")
                    break
                }
                cursor=cursor.parentId?.let { byId[it] }
            }
        }
        check("character.ids",DiagnosticCategory.CHARACTER,objects.size,"Object identifiers and names inspected.")
        check("structure.parent",DiagnosticCategory.STRUCTURE,objects.size,"Parent references and cycles inspected.")
        check("structure.transform",DiagnosticCategory.STRUCTURE,objects.size,"Object transforms inspected.")

        var meshCount=0
        objects.filter { it.type==GameObjectType.CHARACTER || it.editableMesh!=null }.forEach { obj ->
            val mesh=obj.editableMesh
            if(mesh==null) {
                add("mesh.presence","MESH_UNAVAILABLE","Editable mesh unavailable","No editable mesh payload is attached to this character.",
                    DiagnosticSeverity.NOT_VERIFIED,DiagnosticCategory.GEOMETRY,obj,"editableMesh=null",fix="Generate or import character geometry.")
                return@forEach
            }
            meshCount++
            val invalid=mesh.vertices.withIndex().filter { !it.value.x.isFinite() || !it.value.y.isFinite() || !it.value.z.isFinite() }
            if(invalid.isNotEmpty()) add("mesh.geometry","NON_FINITE_VERTEX","Non-finite vertices","Vertex coordinates contain NaN or Infinity.",
                DiagnosticSeverity.ERROR,DiagnosticCategory.GEOMETRY,obj,"indices=" + invalid.take(24).map { it.index },
                "Finite XYZ","invalid count=" + invalid.size,"Correct invalid vertex coordinates.")
            val badIndices=mesh.indices.withIndex().filter { it.value !in mesh.vertices.indices }
            if(badIndices.isNotEmpty()) add("mesh.indices","INVALID_INDEX","Out-of-range mesh index","Triangle index references a missing vertex.",
                DiagnosticSeverity.CRITICAL,DiagnosticCategory.TOPOLOGY,obj,"index positions=" + badIndices.take(24).map { it.index },
                "0.." + mesh.vertices.lastIndex,"invalid count=" + badIndices.size,"Repair index buffer before export.")
            val edges=HashMap<Long,Int>(); val faces=HashSet<String>(); var degenerate=0; var duplicate=0
            mesh.indices.chunked(3).filter { it.size==3 }.forEach { tri ->
                if(tri.all { it in mesh.vertices.indices }) {
                    val a=mesh.vertices[tri[0]]; val b=mesh.vertices[tri[1]]; val c=mesh.vertices[tri[2]]
                    val ux=b.x-a.x; val uy=b.y-a.y; val uz=b.z-a.z
                    val vx=c.x-a.x; val vy=c.y-a.y; val vz=c.z-a.z
                    val nx=uy*vz-uz*vy; val ny=uz*vx-ux*vz; val nz=ux*vy-uy*vx
                    if(nx*nx+ny*ny+nz*nz<=1e-16f) degenerate++
                    if(!faces.add(tri.sorted().joinToString(":"))) duplicate++
                }
                for(i in 0..2) {
                    val lo=minOf(tri[i],tri[(i+1)%3]); val hi=maxOf(tri[i],tri[(i+1)%3])
                    val key=(lo.toLong() shl 32) or (hi.toLong() and 0xffffffffL)
                    edges[key]=(edges[key] ?: 0)+1
                }
            }
            if(degenerate>0) add("mesh.geometry","DEGENERATE_TRIANGLES","Degenerate triangles","Triangles have near-zero geometric area.",
                DiagnosticSeverity.WARNING,DiagnosticCategory.GEOMETRY,obj,"count=" + degenerate,
                "Area > 1e-8","count=" + degenerate,"Inspect collapsed faces.")
            if(duplicate>0) add("mesh.topology","DUPLICATE_TRIANGLES","Duplicate triangles","Identical triangle index sets occur more than once.",
                DiagnosticSeverity.WARNING,DiagnosticCategory.TOPOLOGY,obj,"count=" + duplicate,fix="Review and remove unintended duplicate faces.")
            val boundary=edges.count { it.value==1 }; val nonManifold=edges.count { it.value>2 }
            if(boundary>0) add("mesh.topology","BOUNDARY_EDGES","Open boundaries","Edges used by one triangle form open boundaries; this can be intentional.",
                DiagnosticSeverity.INFO,DiagnosticCategory.TOPOLOGY,obj,"boundary edges=" + boundary,fix="Review whether open boundaries are expected.")
            if(nonManifold>0) add("mesh.topology","NON_MANIFOLD_EDGES","Non-manifold edges","Edges are shared by more than two triangles.",
                DiagnosticSeverity.ERROR,DiagnosticCategory.TOPOLOGY,obj,"edge count=" + nonManifold,
                "At most 2 incident triangles",nonManifold.toString(),"Repair non-manifold topology.")
            mesh.uvSets.forEach { (channel,uv) -> if(uv.size!=mesh.vertices.size || uv.any { !it.first.isFinite() || !it.second.isFinite() })
                add("mesh.uv","INVALID_UV_CHANNEL","Invalid UV channel","UV count or coordinates are invalid.",
                    DiagnosticSeverity.ERROR,DiagnosticCategory.GEOMETRY,obj,"channel=" + channel) }
            mesh.cornerUvSets.forEach { (channel,uv) -> if(uv.size!=mesh.indices.size || uv.any { !it.first.isFinite() || !it.second.isFinite() })
                add("mesh.uv","INVALID_CORNER_UV","Invalid corner UV channel","Corner UV data does not match triangle index data.",
                    DiagnosticSeverity.ERROR,DiagnosticCategory.GEOMETRY,obj,"channel=" + channel) }
            check("mesh.geometry",DiagnosticCategory.GEOMETRY,mesh.vertices.size,"Mesh vertices and triangle areas inspected.")
            check("mesh.topology",DiagnosticCategory.TOPOLOGY,mesh.indices.size/3,"Triangle duplicates and edge incidence inspected.")
        }
        if(meshCount==0) add("mesh.presence","NO_EDITABLE_MESH","No editable character mesh","No editable character mesh exists in this document.",
            DiagnosticSeverity.NOT_VERIFIED,DiagnosticCategory.GEOMETRY,evidence="character mesh count=0",
            fix="Create or import a character mesh.")

        objects.forEach { obj ->
            obj.autoRig?.let { rig ->
                val duplicates=rig.bones.groupBy { it.name.lowercase() }.filterValues { it.size>1 }.keys
                if(duplicates.isNotEmpty()) add("skeleton.autorig","DUPLICATE_BONE_NAMES","Duplicate bone names","AutoRig bone names must be unique.",
                    DiagnosticSeverity.ERROR,DiagnosticCategory.SKELETON,obj,"names=" + duplicates)
                val roots=rig.bones.indices.filter { rig.bones[it].parentIndex == -1 }
                if(roots.size!=1 || rig.bones.firstOrNull()?.parentIndex != -1)
                    add("skeleton.autorig","INVALID_ROOT","Invalid rig root","Biped AutoRig expects one root at index zero.",
                        DiagnosticSeverity.ERROR,DiagnosticCategory.SKELETON,obj,"root indices=" + roots,"one root at 0",roots.toString())
                rig.bones.forEachIndexed { index,bone ->
                    if(bone.parentIndex !in -1 until index) add("skeleton.autorig","INVALID_BONE_PARENT","Invalid bone parent",
                        "Bone parent must be -1 or an earlier bone index.",DiagnosticSeverity.ERROR,DiagnosticCategory.SKELETON,obj,
                        "bone=" + bone.name + "; parent=" + bone.parentIndex)
                    val x=bone.tail.x-bone.head.x; val y=bone.tail.y-bone.head.y; val z=bone.tail.z-bone.head.z
                    if(x*x+y*y+z*z<=1e-10f) add("skeleton.autorig","ZERO_LENGTH_BONE","Zero-length bone",
                        "Bone head and tail positions are coincident.",DiagnosticSeverity.ERROR,DiagnosticCategory.SKELETON,obj,"bone=" + bone.name)
                }
                if(rig.bindVertexCount!=obj.editableMesh?.vertices?.size) add("skinning.bind","BIND_VERTEX_MISMATCH",
                    "Skin bind vertex mismatch","Rig was bound to a different vertex count.",DiagnosticSeverity.CRITICAL,
                    DiagnosticCategory.SKINNING,obj,"rig=" + rig.bindVertexCount + "; mesh=" + (obj.editableMesh?.vertices?.size ?: -1))
                rig.vertexWeights.forEachIndexed { vertex,row ->
                    if(row.isEmpty() || row.any { it.boneIndex !in rig.bones.indices || !it.weight.isFinite() || it.weight<0f } ||
                        abs(row.sumOf { it.weight.toDouble() }-1.0)>0.002)
                        add("skinning.weights","INVALID_WEIGHTS","Invalid skin weights","Influences must reference valid bones and sum to one.",
                            DiagnosticSeverity.ERROR,DiagnosticCategory.SKINNING,obj,"vertex=" + vertex + "; influences=" + row,
                            "valid indices; sum=1.0",row.toString(),"Regenerate or normalize weights with explicit approval.")
                }
                check("skeleton.autorig",DiagnosticCategory.SKELETON,rig.bones.size,"AutoRig bones, roots, parents and lengths inspected.")
                check("skinning.weights",DiagnosticCategory.SKINNING,rig.vertexWeights.size,"Per-vertex bone influences inspected.")
            }
            obj.facialRig?.let { rig ->
                if(rig.bindVertexCount!=rig.weights.size || rig.bindVertexCount!=(obj.facialBindMesh?.vertices?.size ?: -1))
                    add("facial.rig","FACIAL_BIND_MISMATCH","Facial bind mismatch","Facial weights and bind mesh vertex counts differ.",
                        DiagnosticSeverity.ERROR,DiagnosticCategory.FACIAL_RIG,obj,"declared=" + rig.bindVertexCount +
                        "; weights=" + rig.weights.size + "; mesh=" + (obj.facialBindMesh?.vertices?.size ?: -1))
                check("facial.rig",DiagnosticCategory.FACIAL_RIG,rig.weights.size,"Facial vertex weights and bind correspondence inspected.")
            }
            obj.anatomicalFacialRig?.let { rig ->
                val ids=rig.joints.map { it.id }
                if(ids.distinct().size!=ids.size || rig.joints.indices.any { rig.joints[it].parentIndex !in -1 until it })
                    add("facial.skeleton","INVALID_FACIAL_HIERARCHY","Invalid facial joint hierarchy","Joint IDs or parent-before-child ordering are invalid.",
                        DiagnosticSeverity.ERROR,DiagnosticCategory.SKELETON,obj,"joint count=" + ids.size)
                if(rig.inverseBindMatrices.size!=rig.joints.size || rig.inverseBindMatrices.any { it.size!=16 || it.any { v -> !v.isFinite() } })
                    add("facial.bind","INVALID_INVERSE_BIND","Invalid inverse bind matrices","Each facial joint requires one finite 4x4 matrix.",
                        DiagnosticSeverity.ERROR,DiagnosticCategory.SKELETON,obj,"joints=" + rig.joints.size + "; matrices=" + rig.inverseBindMatrices.size)
                if(rig.weights.vertexCount!=(obj.anatomicalFacialBindMesh?.vertices?.size ?: -1))
                    add("facial.skinning","FACIAL_SKIN_MISMATCH","Facial skin vertex mismatch","Facial weights do not match bind mesh.",
                        DiagnosticSeverity.ERROR,DiagnosticCategory.SKINNING,obj,"weights=" + rig.weights.vertexCount)
                check("facial.skeleton",DiagnosticCategory.SKELETON,rig.joints.size,"Anatomical facial joints, parent graph and bind matrices inspected.")
            }
            if(obj.autoRig==null && obj.facialRig==null && obj.anatomicalFacialRig==null)
                add("rig.presence","NO_RIG_DATA","No rig data","No body AutoRig or facial rig payload is present.",
                    DiagnosticSeverity.NOT_VERIFIED,DiagnosticCategory.SKELETON,obj,"autoRig/facialRig/anatomicalFacialRig are null")
            val knownTargets=MorphTargets.definitions.map { it.id }.toSet()
            val invalidMorph=obj.morphWeights.filter { it.key !in knownTargets || !it.value.isFinite() || it.value !in 0f..1f }
            if(invalidMorph.isNotEmpty()) add("morph.weights","INVALID_MORPH_WEIGHT","Invalid morph weights","Morph IDs must be known and weights finite in 0..1.",
                DiagnosticSeverity.ERROR,DiagnosticCategory.MORPH,obj,"invalid=" + invalidMorph)
            if(obj.morphBaseMesh!=null && obj.editableMesh!=null && obj.morphBaseMesh!!.vertices.size!=obj.editableMesh!!.vertices.size)
                add("morph.topology","MORPH_BASE_MISMATCH","Morph base topology mismatch","Morph base and current mesh vertex counts differ.",
                    DiagnosticSeverity.ERROR,DiagnosticCategory.MORPH,obj,"base=" + obj.morphBaseMesh!!.vertices.size +
                    "; current=" + obj.editableMesh!!.vertices.size)
            check("morph.weights",DiagnosticCategory.MORPH,obj.morphWeights.size,"Active morph IDs, values and base topology inspected.")

            obj.characterMaterialSet?.let { set ->
                set.layers.forEach { layer ->
                    val end=layer.indexStart+layer.indexCount
                    if(obj.editableMesh!=null && end>obj.editableMesh!!.indices.size)
                        add("materials.range","MATERIAL_RANGE_INVALID","Material range exceeds mesh","Material layer indexes exceed mesh index buffer.",
                            DiagnosticSeverity.ERROR,DiagnosticCategory.MATERIALS,obj,"material=" + layer.materialName + "; end=" + end)
                    val numeric=listOf(layer.color.x,layer.color.y,layer.color.z,layer.alpha,layer.metallic,layer.roughness,
                        layer.emissive.x,layer.emissive.y,layer.emissive.z,layer.normalScale,layer.occlusionStrength)
                    if(numeric.any { !it.isFinite() }) add("materials.values","NON_FINITE_MATERIAL","Non-finite material parameter",
                        "Material values contain NaN or Infinity.",DiagnosticSeverity.ERROR,DiagnosticCategory.MATERIALS,obj,
                        "material=" + layer.materialName)
                    listOf("baseColor" to layer.baseColorImage,"metallicRoughness" to layer.metallicRoughnessImage,
                        "normal" to layer.normalImage,"occlusion" to layer.occlusionImage,"emissive" to layer.emissiveImage)
                        .filter { it.second!=null }.forEach { (slot,bytes) ->
                            val data=bytes!!
                            val png=data.size>=8 && data.take(8).map { it.toInt() and 255 }==listOf(137,80,78,71,13,10,26,10)
                            val jpg=data.size>=3 && (data[0].toInt() and 255)==255 && (data[1].toInt() and 255)==216 && (data[2].toInt() and 255)==255
                            if(data.isEmpty() || (!png && !jpg)) add("textures.signature","INVALID_TEXTURE_SIGNATURE",
                                "Invalid embedded texture payload","Texture is empty or does not have a PNG/JPEG file signature.",
                                DiagnosticSeverity.WARNING,DiagnosticCategory.TEXTURES,obj,"material=" + layer.materialName +
                                "; slot=" + slot + "; bytes=" + data.size,"PNG/JPEG signature","unrecognized",
                                "Re-import the image; this signature check is not a full image decode.")
                        }
                }
                check("materials.range",DiagnosticCategory.MATERIALS,set.layers.size,"PBR parameters and material index ranges inspected.")
                check("textures.signature",DiagnosticCategory.TEXTURES,set.layers.size,"Embedded image byte signatures inspected; image decoding is not claimed.")
            }
            obj.rigAnimation?.let { animation ->
                val names=obj.autoRig?.bones?.map { it.name }.orEmpty()
                animation.clips.forEach { clip -> clip.tracks.forEach { track ->
                    if(names.isEmpty()) add("animation.bones","RIG_UNAVAILABLE","Animation rig unavailable","Cannot resolve animation bone target without AutoRig.",
                        DiagnosticSeverity.NOT_VERIFIED,DiagnosticCategory.ANIMATION,obj,"clip=" + clip.name + "; track=" + track.boneName)
                    else if(names.none { it.equals(track.boneName,true) }) add("animation.bones","MISSING_ANIMATION_BONE",
                        "Missing animation bone","Track targets a bone absent from AutoRig.",DiagnosticSeverity.ERROR,
                        DiagnosticCategory.ANIMATION,obj,"clip=" + clip.name + "; bone=" + track.boneName)
                    if(track.keyframes.any { it.timeSeconds>clip.durationSeconds }) add("animation.time","KEYFRAME_OUTSIDE_CLIP",
                        "Keyframe outside clip","Keyframe time exceeds clip duration.",DiagnosticSeverity.ERROR,
                        DiagnosticCategory.ANIMATION,obj,"clip=" + clip.name)
                } }
                check("animation.bones",DiagnosticCategory.ANIMATION,animation.clips.size,"Rig animation tracks resolved against AutoRig.")
            }
            if(obj.autoRig==null && obj.anatomicalFacialRig==null) unsupported += obj.name + ": no general body skeleton graph is available in the document model."
        }
        val root=objects.firstOrNull { it.type==GameObjectType.CHARACTER && it.parentId==null }
        checks += DiagnosticCheck("document.format",DiagnosticCategory.DOCUMENT,
            if(document.formatVersion==1) "PASS" else "NOT_VERIFIED",1,
            "In-memory scene format inspected; package checksum and ZIP integrity are verified by document store when opened.")
        unsupported += "External asset path resolution, general body skeleton profiles, GPU skinning parity, and full image decoding are not represented by the current Character Creator document model."
        return DiagnosticReport(documentId,revision,root?.name ?: "No character root",System.currentTimeMillis(),
            checks,issues,unsupported.distinct())
    }
}

@Composable
internal fun CharacterValidationDiagnosticsPanel(
    document: GameObjectSceneDocument, documentId: String, revision: Long, onSelectObject: (String)->Unit
) {
    val scope= rememberCoroutineScope()
    var report by remember { mutableStateOf<DiagnosticReport?>(null) }
    var running by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("Run validation to inspect the active document.") }
    var severity by remember { mutableStateOf<DiagnosticSeverity?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    val current=report?.takeIf { it.documentId==documentId && it.revision==revision }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(10.dp),verticalArrangement=Arrangement.spacedBy(7.dp)) {
        Text("CHARACTER VALIDATION & DIAGNOSTICS",style=MaterialTheme.typography.titleMedium)
        Text("Document: " + documentId + " • Revision: " + revision,style=MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement=Arrangement.spacedBy(5.dp)) {
            Button(enabled=!running,onClick={
                running=true; message="Inspecting active character data…"
                val snapshot=document; val id=documentId; val rev=revision
                job=scope.launch {
                    try {
                        report=withContext(Dispatchers.Default) { CharacterValidationEngine.validate(snapshot,id,rev) }
                        message="Completed " + (report?.checks?.size ?: 0) + " registered checks."
                    } catch(e:CancellationException) { message="Validation cancelled."; throw e }
                    catch(e:Throwable) { message="Validation failed: " + (e.message ?: e.javaClass.simpleName) }
                    finally { running=false; job=null }
                }
            }) { Text(if(running) "Validating…" else "Validate All") }
            OutlinedButton(enabled=running,onClick={job?.cancel()}) { Text("Cancel") }
            OutlinedButton(enabled=current!=null,onClick={
                val chooser=JFileChooser().apply { dialogTitle="Export Diagnostic Report"; selectedFile=File("character-diagnostics.json"); fileFilter=FileNameExtensionFilter("JSON report","json") }
                if(chooser.showSaveDialog(null)==JFileChooser.APPROVE_OPTION) runCatching {
                    var target=chooser.selectedFile
                    if(!target.name.endsWith(".json",true)) target=File(target.parentFile,target.name + ".json")
                    target.writeText(CharacterValidationEngine.encode(current!!),Charsets.UTF_8)
                    message="Exported " + target.name
                }.onFailure { message="Export failed: " + it.message }
            }) { Text("Export JSON") }
        }
        Text(message,style=MaterialTheme.typography.bodySmall)
        if(report!=null && current==null) Text("Results are stale; rerun validation for this document revision.",color=MaterialTheme.colorScheme.error)
        current?.let { result ->
            Card {
                Column(Modifier.fillMaxWidth().padding(9.dp),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                    Text(result.characterName,style=MaterialTheme.typography.titleSmall)
                    Text(DateFormat.getDateTimeInstance().format(Date(result.generatedAtMillis)))
                    Text("Checks: " + result.checks.size + " • Critical: " + result.critical + " • Errors: " + result.errors +
                        " • Warnings: " + result.warnings + " • Not verified: " + result.notVerified)
                }
            }
            Text("CHECKS",style=MaterialTheme.typography.titleSmall)
            result.checks.forEach { Text(it.status + " • " + it.id + " • " + it.inspected + " — " + it.summary,style=MaterialTheme.typography.bodySmall) }
            Text("ISSUES",style=MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement=Arrangement.spacedBy(3.dp)) {
                listOf(null,DiagnosticSeverity.CRITICAL,DiagnosticSeverity.ERROR,DiagnosticSeverity.WARNING,DiagnosticSeverity.NOT_VERIFIED).forEach {
                    OutlinedButton(onClick={severity=it}) { Text(it?.name ?: "ALL") }
                }
            }
            val visible=result.issues.filter { severity==null || it.severity==severity }
            if(visible.isEmpty()) Text("No issues in this filter.")
            visible.forEach { item ->
                Card(colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surfaceVariant)) {
                    Column(Modifier.fillMaxWidth().padding(8.dp),verticalArrangement=Arrangement.spacedBy(3.dp)) {
                        Text(item.severity.name + " • " + item.code,style=MaterialTheme.typography.labelMedium)
                        Text(item.title,style=MaterialTheme.typography.titleSmall)
                        Text(item.description,style=MaterialTheme.typography.bodySmall)
                        Text("Evidence: " + item.evidence,style=MaterialTheme.typography.bodySmall)
                        item.expected?.let { Text("Expected: " + it,style=MaterialTheme.typography.bodySmall) }
                        item.actual?.let { Text("Actual: " + it,style=MaterialTheme.typography.bodySmall) }
                        item.resolution?.let { Text("Suggested: " + it,style=MaterialTheme.typography.bodySmall) }
                        item.objectId?.let { id -> OutlinedButton(onClick={onSelectObject(id)}) { Text("Select " + (item.objectName ?: id)) } }
                    }
                }
            }
            if(result.notVerifiable.isNotEmpty()) {
                Text("NOT VERIFIABLE",style=MaterialTheme.typography.titleSmall)
                result.notVerifiable.forEach { Text("• " + it,style=MaterialTheme.typography.bodySmall) }
            }
        }
    }
}
