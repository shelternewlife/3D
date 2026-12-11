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
@Serializable internal enum class DiagnosticCategory { CHARACTER, STRUCTURE, GEOMETRY, TOPOLOGY, SKELETON, SKINNING, FACIAL_RIG, MORPH, MATERIALS, TEXTURES, ANIMATION, ASSET_DEPENDENCIES, DOCUMENT, RESOURCE_INTEGRITY }

internal data class DiagnosticValidatorDescriptor(
    val id: String,
    val category: DiagnosticCategory,
    val description: String,
    val requiredData: String,
    val expensive: Boolean = false
)

internal object CharacterValidationValidatorRegistry {
    val validators = listOf(
        DiagnosticValidatorDescriptor("character.ids", DiagnosticCategory.CHARACTER, "Object identity and character root integrity.", "GameObject IDs and root objects"),
        DiagnosticValidatorDescriptor("character.definition.schema", DiagnosticCategory.CHARACTER, "Authoritative source definition schema and references.", "GameObjectSceneDocument.characterDefinitions"),
        DiagnosticValidatorDescriptor("structure.parent", DiagnosticCategory.STRUCTURE, "Parent references and cycle detection.", "Scene object hierarchy"),
        DiagnosticValidatorDescriptor("structure.transform", DiagnosticCategory.STRUCTURE, "Finite transforms and positive scale.", "Object transforms"),
        DiagnosticValidatorDescriptor("mesh.geometry", DiagnosticCategory.GEOMETRY, "Vertex coordinates, triangle areas and UV integrity.", "EditableMesh"),
        DiagnosticValidatorDescriptor("mesh.topology", DiagnosticCategory.TOPOLOGY, "Triangle duplication and edge incidence.", "EditableMesh indices", true),
        DiagnosticValidatorDescriptor("mesh.self-intersection", DiagnosticCategory.GEOMETRY, "Triangle/triangle self-intersection using sweep-and-prune broadphase.", "EditableMesh triangle positions", true),
        DiagnosticValidatorDescriptor("skeleton.autorig", DiagnosticCategory.SKELETON, "Body AutoRig bone graph, roots, parents and lengths.", "AutoRigComponent"),
        DiagnosticValidatorDescriptor("skinning.weights", DiagnosticCategory.SKINNING, "Per-vertex bone influence validity and normalization.", "AutoRig vertex weights"),
        DiagnosticValidatorDescriptor("facial.rig", DiagnosticCategory.FACIAL_RIG, "Weighted facial rig bind correspondence.", "FacialRigComponent"),
        DiagnosticValidatorDescriptor("facial.skeleton", DiagnosticCategory.SKELETON, "Anatomical facial joints and inverse bind matrices.", "AnatomicalFacialRig"),
        DiagnosticValidatorDescriptor("morph.weights", DiagnosticCategory.MORPH, "Morph IDs, active weights and base topology.", "Morph state"),
        DiagnosticValidatorDescriptor("facial.blend-shapes", DiagnosticCategory.MORPH, "Facial blend-shape delta arrays and bind correspondence.", "FacialBlendShapeComponent"),
        DiagnosticValidatorDescriptor("materials.range", DiagnosticCategory.MATERIALS, "PBR values and material index ranges.", "CharacterMaterialSetComponent"),
        DiagnosticValidatorDescriptor("textures.signature", DiagnosticCategory.TEXTURES, "Embedded PNG/JPEG signatures.", "Embedded texture bytes"),
        DiagnosticValidatorDescriptor("textures.decode", DiagnosticCategory.TEXTURES, "Full embedded image decoding with resource limits.", "Embedded texture bytes", true),
        DiagnosticValidatorDescriptor("animation.bones", DiagnosticCategory.ANIMATION, "Rig animation track targets and clip timing.", "RigAnimationComponent"),
        DiagnosticValidatorDescriptor("dependencies.references", DiagnosticCategory.ASSET_DEPENDENCIES, "Accessory and weapon target and bone references.", "Attachment metadata"),
        DiagnosticValidatorDescriptor("document.format", DiagnosticCategory.DOCUMENT, "In-memory scene document format version.", "GameObjectSceneDocument")
    )
    private val byId = validators.associateBy { it.id }
    fun find(id: String): DiagnosticValidatorDescriptor? = byId[id]
}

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
    val categorySummaries: List<DiagnosticCategorySummary>
        get() = DiagnosticCategory.entries.map { category ->
            val categoryChecks = checks.filter { it.category == category }
            val categoryIssues = issues.filter { it.category == category }
            DiagnosticCategorySummary(
                category = category,
                checksExecuted = categoryChecks.size,
                issueCount = categoryIssues.size,
                checksNotVerified = categoryChecks.count { it.status == "NOT_VERIFIED" },
                status = when {
                    categoryChecks.any { it.status == "ISSUES" } ||
                        categoryIssues.any { it.severity in setOf(DiagnosticSeverity.CRITICAL, DiagnosticSeverity.ERROR, DiagnosticSeverity.WARNING) } -> "ISSUES"
                    categoryChecks.any { it.status == "NOT_VERIFIED" } ||
                        categoryIssues.any { it.severity == DiagnosticSeverity.NOT_VERIFIED } -> "NOT_VERIFIED"
                    categoryChecks.isEmpty() -> "NOT_RUN"
                    else -> "CHECKED"
                }
            )
        }
}

@Serializable internal data class DiagnosticCategorySummary(
    val category: DiagnosticCategory,
    val checksExecuted: Int,
    val issueCount: Int,
    val checksNotVerified: Int,
    val status: String
)

/** Inspects only data actually represented by GameObjectSceneDocument. */
internal object CharacterValidationEngine {
    private val json = Json { prettyPrint = true; encodeDefaults = true }
    fun encode(report: DiagnosticReport) = json.encodeToString(report)

    fun encodeHtml(report: DiagnosticReport): String {
        fun escape(value: String): String = value.replace("&", "&amp;").replace("<", "&lt;")
            .replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;")
        return buildString {
            append("<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">")
            append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
            append("<title>Character Validation Report</title>")
            append("<style>body{font:14px system-ui;margin:2rem;background:#111827;color:#e5e7eb}section,article{background:#1f2937;padding:1rem;margin:1rem 0;border-radius:8px}table{width:100%;border-collapse:collapse}td,th{text-align:left;padding:.5rem;border-bottom:1px solid #374151}code{color:#93c5fd}.critical{color:#f87171}.error{color:#fb923c}.warning{color:#facc15}</style></head><body>")
            append("<h1>Character Validation &amp; Diagnostics</h1>")
            append("<section><strong>Character:</strong> ").append(escape(report.characterName))
            append("<br><strong>Document:</strong> ").append(escape(report.documentId))
            append("<br><strong>Revision:</strong> ").append(report.revision)
            append("<br><strong>Generated:</strong> ").append(report.generatedAtMillis)
            append("<br><strong>Critical:</strong> ").append(report.critical)
            append(" &nbsp; <strong>Errors:</strong> ").append(report.errors)
            append(" &nbsp; <strong>Warnings:</strong> ").append(report.warnings)
            append(" &nbsp; <strong>Not verified:</strong> ").append(report.notVerified).append("</section>")
            append("<h2>Checks</h2><table><tr><th>Status</th><th>Validator</th><th>Inspected</th><th>Summary</th></tr>")
            report.checks.forEach { check ->
                append("<tr><td>").append(escape(check.status)).append("</td><td><code>")
                    .append(escape(check.id)).append("</code></td><td>").append(check.inspected)
                    .append("</td><td>").append(escape(check.summary)).append("</td></tr>")
            }
            append("</table><h2>Issues</h2>")
            report.issues.forEach { item ->
                append("<article><h3 class=\"").append(item.severity.name.lowercase()).append("\">")
                    .append(escape(item.severity.name)).append(" — ").append(escape(item.title)).append("</h3>")
                append("<p><code>").append(escape(item.code)).append("</code> • ").append(escape(item.category.name)).append("</p>")
                append("<p>").append(escape(item.description)).append("</p>")
                append("<p><strong>Evidence:</strong> ").append(escape(item.evidence)).append("</p>")
                item.expected?.let { append("<p><strong>Expected:</strong> ").append(escape(it)).append("</p>") }
                item.actual?.let { append("<p><strong>Actual:</strong> ").append(escape(it)).append("</p>") }
                item.resolution?.let { append("<p><strong>Suggested:</strong> ").append(escape(it)).append("</p>") }
                append("</article>")
            }
            if (report.notVerifiable.isNotEmpty()) {
                append("<h2>Not verified</h2><ul>")
                report.notVerifiable.forEach { append("<li>").append(escape(it)).append("</li>") }
                append("</ul>")
            }
            append("<footer>Automatic repair actions are not included in this report version.</footer></body></html>")
        }
    }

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
            require(CharacterValidationValidatorRegistry.find(id) != null) { "Unregistered diagnostic validator: $id" }
            // Several detailed findings intentionally use more specific issue IDs than the
            // stable validator IDs. Associate those IDs explicitly; category-wide matching
            // incorrectly made an unrelated validator fail whenever a sibling check found
            // an issue in the same category (for example, an empty name failing ID checks).
            val relatedIssueIds = when (id) {
                "character.ids" -> setOf("character.name", "character.root")
                "structure.parent" -> setOf("structure.cycle")
                "mesh.geometry" -> setOf("mesh.presence", "mesh.uv")
                "mesh.topology" -> setOf("mesh.indices")
                "skinning.weights" -> setOf("skinning.bind")
                "facial.skeleton" -> setOf("facial.bind", "facial.skinning")
                "morph.weights" -> setOf("morph.topology")
                "materials.range" -> setOf("materials.values")
                "animation.bones" -> setOf("animation.time")
                else -> emptySet()
            }
            val related = issues.filter { it.validatorId == id || it.validatorId in relatedIssueIds }
            val status = when {
                related.any { it.severity in setOf(DiagnosticSeverity.CRITICAL, DiagnosticSeverity.ERROR, DiagnosticSeverity.WARNING) } -> "ISSUES"
                related.any { it.severity == DiagnosticSeverity.NOT_VERIFIED } -> "NOT_VERIFIED"
                else -> "PASS"
            }
            checks += DiagnosticCheck(id, category, status, count, summary)
        }
        val objects = document.objects
        val byId = objects.associateBy { it.id }
        if (document.characterDefinitions.isEmpty()) {
            add("character.definition.schema","DEFINITION_NOT_PRESERVED","Source CharacterDefinition unavailable",
                "The scene document contains no authoritative source CharacterDefinition for schema validation.",
                DiagnosticSeverity.NOT_VERIFIED,DiagnosticCategory.CHARACTER,
                objects.firstOrNull { it.type == GameObjectType.CHARACTER && it.parentId == null },
                "characterDefinitions is empty","Persisted source definition","unavailable",
                "Import or associate the original CharacterDefinition; do not reconstruct it from the generated mesh.")
            unsupported += "No authoritative CharacterDefinition is stored in this document."
        } else {
            document.characterDefinitions.forEach { (objectId, definition) ->
                val owner = byId[objectId]
                if (owner == null) add("character.definition.schema","DEFINITION_OWNER_MISSING",
                    "Definition owner is missing","A preserved CharacterDefinition points to an object absent from the scene.",
                    DiagnosticSeverity.ERROR,DiagnosticCategory.CHARACTER,evidence="objectId=" + objectId)
                CharacterDefinitionSchemaValidator.validate(definition).forEach { problem ->
                    add("character.definition.schema","DEFINITION_SCHEMA_INVALID",
                        "Character definition schema violation","The authoritative CharacterDefinition violates the core schema rules.",
                        problem.severity,DiagnosticCategory.CHARACTER,owner,
                        "path=" + problem.path + "; " + problem.message,"Valid CharacterDefinition schema",
                        problem.message,"Correct the source definition at " + problem.path + ".")
                }
            }
        }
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
        val characterRoots = objects.filter { it.type == GameObjectType.CHARACTER && it.parentId == null }
        if (objects.isNotEmpty() && characterRoots.isEmpty()) add("character.root","MISSING_CHARACTER_ROOT",
            "Character root missing","No top-level CHARACTER object exists in the active document.",
            DiagnosticSeverity.ERROR,DiagnosticCategory.CHARACTER,evidence="top-level character roots=0",
            expected="At least one top-level CHARACTER object",actual="0",fix="Create or restore a character root.")
        check("character.ids",DiagnosticCategory.CHARACTER,objects.size,"Object identifiers, names and character roots inspected.")
        check("character.definition.schema",DiagnosticCategory.CHARACTER,document.characterDefinitions.size,"Preserved source CharacterDefinitions validated against the core schema.")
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
            val selfIntersectionInputValid = invalid.isEmpty() && badIndices.isEmpty() && mesh.indices.size % 3 == 0
            if (!selfIntersectionInputValid) {
                add("mesh.self-intersection","SELF_INTERSECTION_INPUT_INVALID","Self-intersection analysis unavailable",
                    "Self-intersection detection requires finite vertices and a complete, valid triangle index buffer.",
                    DiagnosticSeverity.NOT_VERIFIED,DiagnosticCategory.GEOMETRY,obj,
                    "invalid vertices=" + invalid.size + "; invalid indices=" + badIndices.size +
                        "; index remainder=" + (mesh.indices.size % 3),
                    "Finite vertices and valid triangle triples","input validation failed",
                    "Repair the mesh input before running triangle intersection analysis.")
            } else {
                val intersectionResult = MeshSelfIntersectionDetector.detect(
                    mesh.vertices,
                    mesh.indices,
                    isCancelled = { Thread.currentThread().isInterrupted }
                )
                intersectionResult.findings.forEach { finding ->
                    add("mesh.self-intersection","TRIANGLE_SELF_INTERSECTION","Mesh triangles intersect",
                        "Two non-adjacent triangles intersect in the mesh surface.",
                        DiagnosticSeverity.ERROR,DiagnosticCategory.GEOMETRY,obj,
                        "triangleA=" + finding.triangleA + "; triangleB=" + finding.triangleB +
                            "; kind=" + finding.kind + "; point=" + finding.point,
                        "No non-adjacent triangle intersections","intersection detected",
                        "Inspect the reported triangles and repair the source topology.")
                }
                if (intersectionResult.status != MeshSelfIntersectionStatus.COMPLETE) {
                    add("mesh.self-intersection","SELF_INTERSECTION_INCOMPLETE","Self-intersection analysis incomplete",
                        intersectionResult.message,DiagnosticSeverity.NOT_VERIFIED,DiagnosticCategory.GEOMETRY,obj,
                        "triangles analyzed=" + intersectionResult.trianglesAnalyzed +
                            "; broadphase comparisons=" + intersectionResult.broadphaseComparisons +
                            "; candidate pairs=" + intersectionResult.candidatePairs,
                        "Complete triangle-pair analysis","INCOMPLETE",
                        "Reduce mesh complexity or increase the configured analysis limits; do not treat this result as PASS.")
                }
            }
            check("mesh.geometry",DiagnosticCategory.GEOMETRY,mesh.vertices.size,"Mesh vertices and triangle areas inspected.")
            check("mesh.topology",DiagnosticCategory.TOPOLOGY,mesh.indices.size/3,"Triangle duplicates and edge incidence inspected.")
            check("mesh.self-intersection",DiagnosticCategory.GEOMETRY,mesh.indices.size/3,"Non-adjacent triangle pairs tested for geometric intersection.")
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
            obj.facialBlendShapes?.let { shapes ->
                if (shapes.bindVertexCount != (obj.facialBindMesh?.vertices?.size ?: -1))
                    add("facial.blend-shapes","FACIAL_BLEND_BIND_MISMATCH","Facial blend-shape bind mismatch",
                        "Facial blend-shape deltas are not bound to the current facial bind mesh.",
                        DiagnosticSeverity.ERROR,DiagnosticCategory.MORPH,obj,
                        "declared=" + shapes.bindVertexCount + "; bindMesh=" + (obj.facialBindMesh?.vertices?.size ?: -1))
                shapes.targetDeltas.forEach { (target,deltas) ->
                    if (deltas.size != shapes.bindVertexCount || deltas.any { !it.x.isFinite() || !it.y.isFinite() || !it.z.isFinite() })
                        add("facial.blend-shapes","INVALID_FACIAL_BLEND_DELTAS","Invalid facial blend-shape deltas",
                            "A facial expression target has a wrong delta count or non-finite vertex offsets.",
                            DiagnosticSeverity.ERROR,DiagnosticCategory.MORPH,obj,"target=" + target + "; deltaCount=" + deltas.size)
                }
                shapes.weights.forEach { (target,value) ->
                    if (target !in shapes.targetDeltas || !value.isFinite() || value !in 0f..1f)
                        add("facial.blend-shapes","INVALID_FACIAL_BLEND_WEIGHT","Invalid facial blend-shape weight",
                            "Facial expression weights must reference an existing target and remain in 0..1.",
                            DiagnosticSeverity.ERROR,DiagnosticCategory.MORPH,obj,"target=" + target + "; value=" + value)
                }
                check("facial.blend-shapes",DiagnosticCategory.MORPH,shapes.targetDeltas.size,
                    "Facial blend-shape targets, delta arrays and active weights inspected.")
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
                                "; slot=" + slot + "; bytes=" + data.size,"PNG/JPEG signature","unrecognized","Re-import the image.")
                            else {
                                val decoded = TexturePayloadDecoder.decode(data)
                                if (!decoded.success) add("textures.decode","TEXTURE_DECODE_FAILED",
                                    "Texture decoding failed","Recognized image signature but full pixel decoding failed.",
                                    DiagnosticSeverity.ERROR,DiagnosticCategory.TEXTURES,obj,
                                    "material=" + layer.materialName + "; slot=" + slot + "; reason=" + decoded.message,
                                    "Fully decodable PNG/JPEG",decoded.message,"Re-export or re-import the source image.")
                            }
                        }
                }
                check("materials.range",DiagnosticCategory.MATERIALS,set.layers.size,"PBR parameters and material index ranges inspected.")
                check("textures.signature",DiagnosticCategory.TEXTURES,set.layers.size,"Embedded image signatures inspected.")
                check("textures.decode",DiagnosticCategory.TEXTURES,set.layers.size,"Embedded image payloads fully decoded with bounded dimensions.")
            }
            obj.accessory?.characterId?.let { targetId ->
                val target = byId[targetId]
                if (target == null) add("dependencies.references","MISSING_ACCESSORY_TARGET","Accessory target missing",
                    "Accessory metadata references a character object that is not present in the document.",
                    DiagnosticSeverity.ERROR,DiagnosticCategory.ASSET_DEPENDENCIES,obj,"characterId=" + targetId)
                else if (target.autoRig != null && target.autoRig!!.bones.none { it.name.equals(obj.accessory!!.boneName,true) })
                    add("dependencies.references","MISSING_ACCESSORY_BONE","Accessory bone target missing",
                        "Accessory anchor bone does not exist on the referenced character rig.",
                        DiagnosticSeverity.ERROR,DiagnosticCategory.ASSET_DEPENDENCIES,obj,
                        "characterId=" + targetId + "; boneName=" + obj.accessory!!.boneName)
            }
            obj.weaponAttachment?.characterId?.let { targetId ->
                val target = byId[targetId]
                if (target == null) add("dependencies.references","MISSING_WEAPON_TARGET","Weapon target missing",
                    "Weapon attachment references a character object that is not present in the document.",
                    DiagnosticSeverity.ERROR,DiagnosticCategory.ASSET_DEPENDENCIES,obj,"characterId=" + targetId)
                else if (target.autoRig != null && target.autoRig!!.bones.none { it.name.equals(obj.weaponAttachment!!.boneName,true) })
                    add("dependencies.references","MISSING_WEAPON_BONE","Weapon attachment bone missing",
                        "Weapon anchor bone does not exist on the referenced character rig.",
                        DiagnosticSeverity.ERROR,DiagnosticCategory.ASSET_DEPENDENCIES,obj,
                        "characterId=" + targetId + "; boneName=" + obj.weaponAttachment!!.boneName)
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
        check("dependencies.references",DiagnosticCategory.ASSET_DEPENDENCIES,objects.size,
            "Accessory and weapon target character/bone references inspected.")
        val root=objects.firstOrNull { it.type==GameObjectType.CHARACTER && it.parentId==null }
        checks += DiagnosticCheck("document.format",DiagnosticCategory.DOCUMENT,
            if(document.formatVersion==1) "PASS" else "NOT_VERIFIED",1,
            "In-memory scene format inspected; package checksum and ZIP integrity are verified by document store when opened.")
        unsupported += "CharacterDefinition source schema is not retained in GameObjectSceneDocument and therefore cannot be revalidated after import."
        unsupported += "External asset path resolution and external texture-file existence are not represented by the current Character Creator scene model."
        unsupported += "Generic/Human/Humanoid body skeleton profiles are not represented; only persisted AutoRig and anatomical facial joint data are checked."
        unsupported += "GPU skinning parity and full image decoding are not verified; texture checks are limited to embedded PNG/JPEG signatures."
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
    var search by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<DiagnosticCategory?>(null) }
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
            OutlinedButton(enabled=current!=null,onClick={
                val chooser=JFileChooser().apply { dialogTitle="Export HTML Diagnostic Report"; selectedFile=File("character-diagnostics.html"); fileFilter=FileNameExtensionFilter("HTML report","html") }
                if(chooser.showSaveDialog(null)==JFileChooser.APPROVE_OPTION) runCatching {
                    var target=chooser.selectedFile
                    if(!target.name.endsWith(".html",true)) target=File(target.parentFile,target.name + ".html")
                    target.writeText(CharacterValidationEngine.encodeHtml(current!!),Charsets.UTF_8)
                    message="Exported " + target.name
                }.onFailure { message="HTML export failed: " + it.message }
            }) { Text("Export HTML") }
        }
        Text(message,style=MaterialTheme.typography.bodySmall)
        if(running) LinearProgressIndicator(Modifier.fillMaxWidth())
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
            Text("VALIDATOR REGISTRY: " + CharacterValidationValidatorRegistry.validators.size +
                " registered • " + result.checks.size + " executed",style=MaterialTheme.typography.labelMedium)
            Text("CATEGORY OVERVIEW",style=MaterialTheme.typography.titleSmall)
            result.categorySummaries.filter { it.checksExecuted > 0 || it.issueCount > 0 }.forEach {
                Text(it.status + " • " + it.category.name + " • checks=" + it.checksExecuted + " • issues=" + it.issueCount,
                    style=MaterialTheme.typography.bodySmall)
            }
            Text("CHECKS",style=MaterialTheme.typography.titleSmall)
            result.checks.forEach { Text(it.status + " • " + it.id + " • " + it.inspected + " — " + it.summary,style=MaterialTheme.typography.bodySmall) }
            Text("ISSUES",style=MaterialTheme.typography.titleSmall)\n            Text("Automatic repair actions are not implemented yet. Suggested resolutions are advisory; no scene data is changed by this panel.",style=MaterialTheme.typography.bodySmall,color=MaterialTheme.colorScheme.error)
            OutlinedTextField(value=search,onValueChange={search=it},modifier=Modifier.fillMaxWidth(),
                singleLine=true,label={Text("Search diagnostics")})
            Row(horizontalArrangement=Arrangement.spacedBy(3.dp)) {
                OutlinedButton(onClick={category=null}) { Text("ALL CATEGORIES") }
                DiagnosticCategory.entries.forEach { value ->
                    if (result.issues.any { it.category == value }) OutlinedButton(onClick={category=value}) { Text(value.name) }
                }
            }
            Row(horizontalArrangement=Arrangement.spacedBy(3.dp)) {
                listOf(null,DiagnosticSeverity.CRITICAL,DiagnosticSeverity.ERROR,DiagnosticSeverity.WARNING,DiagnosticSeverity.NOT_VERIFIED).forEach {
                    OutlinedButton(onClick={severity=it}) { Text(it?.name ?: "ALL") }
                }
            }
            val visible=result.issues.filter { (severity==null || it.severity==severity) &&
                (category==null || it.category==category) &&
                (search.isBlank() || listOf(it.title,it.description,it.code,it.objectName.orEmpty(),it.evidence).any { value -> value.contains(search,true) }) }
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
