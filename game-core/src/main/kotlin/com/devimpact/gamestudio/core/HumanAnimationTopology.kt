package com.devimpact.gamestudio.core

import kotlin.math.abs
import kotlin.math.sqrt

/** Controls anatomical edge-loop cuts and the final quad conversion. */
data class HumanTopologySettings(
    val jointLoopOffset: Float = 0.003f,
    val maxVertices: Int = 100_000,
    val maxInfluences: Int = 4
) {
    init {
        require(jointLoopOffset.isFinite() && jointLoopOffset in 0f..0.02f)
        require(maxVertices in 4..100_000)
        require(maxInfluences in 1..4)
    }
}

data class HumanTopologyLoop(val name: String, val vertexIndices: List<Int>, val edgeCount: Int)

data class HumanTopologyReport(
    val vertexCount: Int,
    val faceCount: Int,
    val quadFaceCount: Int,
    val triangleFaceCount: Int,
    val boundaryEdgeCount: Int,
    val nonManifoldEdgeCount: Int,
    val connectedComponentCount: Int,
    val degenerateFaceCount: Int,
    val weightedVertexCount: Int,
    val anatomicalLoops: List<HumanTopologyLoop>,
    val animationReady: Boolean
)

data class HumanTopologyBuildResult(val mesh: EditableMesh, val rig: AutoRigComponent, val report: HumanTopologyReport, val facialBlendShapes: FacialBlendShapeComponent? = null)

/**
 * Builds deformation-oriented quad topology from an existing character surface.
 * Joint planes are cut into the polygon surface before quad conversion. Cut vertices
 * are shared by canonical edge identity, and quad conversion shares edge points.
 */
object HumanAnimationTopology {
    private data class JointPlane(val name: String, val point: Float3, val normal: Float3)

    fun build(
        source: EditableMesh,
        sourceRig: AutoRigComponent? = null,
        settings: HumanTopologySettings = HumanTopologySettings(),
        sourceMorphTargets: FacialBlendShapeComponent? = null
    ): HumanTopologyBuildResult {
        // Normalize coincident seams and discard degenerate/duplicate polygons before
        // placing anatomical cuts. The caller's mesh remains immutable.
        val prepared = HumanTopologyRebuilder.preprocess(
            source,
            HumanTopologyRebuildSettings(topology = settings)
        ).first
        return buildPrepared(prepared, source, sourceRig, sourceMorphTargets, settings)
    }

    private fun buildPrepared(
        source: EditableMesh,
        attributeSource: EditableMesh,
        sourceRig: AutoRigComponent?,
        sourceMorphTargets: FacialBlendShapeComponent?,
        settings: HumanTopologySettings
    ): HumanTopologyBuildResult {
        require(source.vertices.size <= settings.maxVertices) { "Source mesh exceeds the configured topology vertex limit." }
        val rig = sourceRig ?: AutoRigging.generate(source)
        require(rig.bones.isNotEmpty()) { "A valid character skeleton is required for anatomical loop placement." }
        var polygons = QuadMesh.fromEditableMesh(source)
        val planes = jointPlanes(rig, source, settings)
        planes.forEach { plane ->
            val cut = QuadTopology.knifeCut(polygons, plane.point, plane.normal)
            require(cut.vertices.size <= settings.maxVertices) {
                "Anatomical cuts exceeded the " + settings.maxVertices + " vertex safety limit."
            }
            polygons = cut
        }
        val quads = convertAllFacesToQuads(polygons, settings.maxVertices)
        val geometricMesh = quads.toEditableMesh()
        val transferred = MeshAttributeTransfer.transfer(
            attributeSource, geometricMesh, sourceRig, sourceMorphTargets
        )
        val resultMesh = transferred.mesh
        val weights = transferred.rig?.vertexWeights
            ?: bindWeights(resultMesh, rig.bones, settings.maxInfluences)
        val reboundRig = rig.copy(vertexWeights = weights, bindVertexCount = resultMesh.vertices.size)
        val report = analyze(resultMesh, reboundRig, planes)
        require(report.boundaryEdgeCount == 0) {
            "Human retopology produced " + report.boundaryEdgeCount + " open boundary edges. Close the source mesh before binding it."
        }
        require(report.nonManifoldEdgeCount == 0) {
            "Human retopology produced " + report.nonManifoldEdgeCount + " non-manifold edges."
        }
        require(report.connectedComponentCount == 1) {
            "Human retopology requires one connected body surface; found " + report.connectedComponentCount + " separate components."
        }
        require(report.degenerateFaceCount == 0) {
            "Human retopology produced " + report.degenerateFaceCount + " degenerate faces."
        }
        require(report.quadFaceCount == report.faceCount && report.weightedVertexCount == report.vertexCount) {
            "The resulting mesh is not fully quad-based or its skin weights are incomplete."
        }
        require(report.anatomicalLoops.size >= 4) {
            "Only " + report.anatomicalLoops.size + " closed anatomical joint loops were found; adjust the source body mesh before binding."
        }
        return HumanTopologyBuildResult(resultMesh, reboundRig, report, transferred.facialBlendShapes)
    }

    fun analyze(mesh: EditableMesh, rig: AutoRigComponent? = null): HumanTopologyReport {
        val planes = rig?.let { jointPlanes(it, mesh, HumanTopologySettings()) }.orEmpty()
        return analyze(mesh, rig, planes)
    }

    private fun analyze(mesh: EditableMesh, rig: AutoRigComponent?, planes: List<JointPlane>): HumanTopologyReport {
        val topology = QuadMesh.fromEditableMesh(mesh)
        val edgeUses = topology.edgeUseCounts()
        val adjacency = Array(mesh.vertices.size) { mutableListOf<Int>() }
        topology.faces.forEach { face ->
            face.indices.forEach { i ->
                val a = face[i]
                val b = face[(i + 1) % face.size]
                adjacency[a].add(b)
                adjacency[b].add(a)
            }
        }
        val visited = BooleanArray(mesh.vertices.size)
        var components = 0
        mesh.vertices.indices.forEach { start ->
            if (visited[start]) return@forEach
            components++
            if (adjacency[start].isEmpty()) {
                visited[start] = true
                return@forEach
            }
            val queue = ArrayDeque<Int>()
            queue.add(start)
            visited[start] = true
            while (queue.isNotEmpty()) {
                adjacency[queue.removeFirst()].forEach { next ->
                    if (!visited[next]) {
                        visited[next] = true
                        queue.add(next)
                    }
                }
            }
        }
        val degenerate = topology.faces.count { face ->
            val origin = mesh.vertices[face[0]]
            var area2 = 0f
            for (i in 1 until face.lastIndex) {
                val a = subtract(mesh.vertices[face[i]], origin)
                val b = subtract(mesh.vertices[face[i + 1]], origin)
                area2 += length(cross(a, b))
            }
            !area2.isFinite() || area2 <= 1e-8f
        }
        val loops = planes.mapNotNull { plane -> findClosedLoop(topology, plane) }
        val quadCount = topology.faces.count { it.size == 4 }
        val triangleCount = topology.faces.count { it.size == 3 }
        val boundaries = edgeUses.values.count { it == 1 }
        val nonManifold = edgeUses.values.count { it > 2 }
        val weighted = rig?.vertexWeights?.count { weights ->
            weights.isNotEmpty() && abs(weights.sumOf { it.weight.toDouble() } - 1.0) < 0.002
        } ?: 0
        val ready = boundaries == 0 && nonManifold == 0 && components == 1 &&
            degenerate == 0 && quadCount == topology.faces.size &&
            loops.size >= 4 && rig != null && rig.bindVertexCount == mesh.vertices.size && weighted == mesh.vertices.size
        return HumanTopologyReport(
            vertexCount = mesh.vertices.size, faceCount = topology.faces.size,
            quadFaceCount = quadCount, triangleFaceCount = triangleCount,
            boundaryEdgeCount = boundaries, nonManifoldEdgeCount = nonManifold,
            connectedComponentCount = components, degenerateFaceCount = degenerate,
            weightedVertexCount = weighted, anatomicalLoops = loops, animationReady = ready
        )
    }

    private fun jointPlanes(rig: AutoRigComponent, mesh: EditableMesh, settings: HumanTopologySettings): List<JointPlane> {
        val height = (mesh.vertices.maxOf { it.y } - mesh.vertices.minOf { it.y }).coerceAtLeast(0.05f)
        val minY = mesh.vertices.minOf { it.y }
        val planes = mutableListOf<JointPlane>()

        fun bone(name: String): BonePose? = rig.bones.firstOrNull { it.name.equals(name, ignoreCase = true) }

        fun addBoneLoop(label: String, boneName: String, offset: Float = 0f) {
            val joint = bone(boneName) ?: return
            val direction = subtract(joint.tail, joint.head)
            if (length(direction) <= 1e-6f) return
            val point = Float3(
                joint.head.x + direction.x * offset,
                joint.head.y + direction.y * offset,
                joint.head.z + direction.z * offset
            )
            if (planes.none { it.name == label || length(subtract(it.point, point)) < height * 0.002f }) {
                planes.add(JointPlane(label, point, direction))
            }
        }

        // Torso support loops preserve deformation around the waist and chest.
        bone("Spine")?.let { spine ->
            planes.add(JointPlane("Spine", Float3(spine.head.x, minY + height * 0.55f, spine.head.z), subtract(spine.tail, spine.head)))
        }
        bone("Chest")?.let { chest ->
            planes.add(JointPlane("Chest", Float3(chest.head.x, minY + height * 0.72f, chest.head.z), subtract(chest.tail, chest.head)))
        }

        // The head has its own cross-sectional rings. These are real surface cuts,
        // not decorative facial guides; they establish support topology around the
        // jaw and eye-line region for later facial-feature modeling and deformation.
        bone("Head")?.let { head ->
            val headLength = (head.tail.y - head.head.y).coerceAtLeast(height * 0.04f)
            listOf(
                "Face_Jaw" to 0.28f,
                "Face_EyeLine" to 0.62f
            ).forEach { (label, fraction) ->
                val y = head.head.y + headLength * fraction
                val point = Float3(head.head.x, y, head.head.z)
                if (planes.none { it.name == label || length(subtract(it.point, point)) < height * 0.002f }) {
                    planes.add(JointPlane(label, point, Float3(0f, 1f, 0f)))
                }
            }
        }

        // Explicit anatomical labels make the shoulder, elbow, wrist, hip, knee,
        // and ankle loops independently discoverable in the topology report.
        listOf("L", "R").forEach { side ->
            addBoneLoop("Shoulder_$side", "UpperArm_$side", -settings.jointLoopOffset)
            addBoneLoop("Elbow_$side", "Forearm_$side", settings.jointLoopOffset)
            addBoneLoop("Wrist_$side", "Hand_$side", -settings.jointLoopOffset)
            addBoneLoop("Hip_$side", "Thigh_$side", -settings.jointLoopOffset)
            addBoneLoop("Knee_$side", "Shin_$side", settings.jointLoopOffset)
            addBoneLoop("Ankle_$side", "Foot_$side", -settings.jointLoopOffset)
        }
        addBoneLoop("Neck", "Neck", -settings.jointLoopOffset)
        return planes
    }

    /** Splits each polygon into quads while sharing every edge midpoint with its neighbor. */
    private fun convertAllFacesToQuads(mesh: QuadMesh, maxVertices: Int): QuadMesh {
        if (mesh.faces.all { it.size == 4 }) return mesh
        val vertices = mesh.vertices.toMutableList()
        val edgeMidpoints = hashMapOf<Long, Int>()
        fun midpoint(a: Int, b: Int): Int {
            val key = QuadMesh.edgeKey(a, b)
            return edgeMidpoints.getOrPut(key) {
                require(vertices.size < maxVertices) { "Quad conversion exceeded the " + maxVertices + " vertex safety limit." }
                val p = mesh.vertices[a]
                val q = mesh.vertices[b]
                vertices.add(Float3((p.x + q.x) * 0.5f, (p.y + q.y) * 0.5f, (p.z + q.z) * 0.5f))
                vertices.lastIndex
            }
        }
        val faces = mutableListOf<List<Int>>()
        mesh.faces.forEach { face ->
            require(vertices.size + 1 <= maxVertices) { "Quad conversion exceeded the " + maxVertices + " vertex safety limit." }
            val center = Float3(
                face.sumOf { mesh.vertices[it].x.toDouble() }.div(face.size).toFloat(),
                face.sumOf { mesh.vertices[it].y.toDouble() }.div(face.size).toFloat(),
                face.sumOf { mesh.vertices[it].z.toDouble() }.div(face.size).toFloat()
            )
            vertices.add(center)
            val centerIndex = vertices.lastIndex
            val mids = face.indices.map { i -> midpoint(face[i], face[(i + 1) % face.size]) }
            face.indices.forEach { i ->
                val previous = (i - 1 + face.size) % face.size
                faces.add(listOf(face[i], mids[i], centerIndex, mids[previous]))
            }
        }
        val creases = linkedMapOf<Long, Float>()
        mesh.creaseWeights.forEach { (edge, weight) ->
            val a = QuadMesh.edgeA(edge)
            val b = QuadMesh.edgeB(edge)
            val middle = edgeMidpoints[edge]
            if (middle != null) {
                creases[QuadMesh.edgeKey(a, middle)] = weight
                creases[QuadMesh.edgeKey(middle, b)] = weight
            }
        }
        return QuadMesh(vertices, faces, creases)
    }

    private fun bindWeights(mesh: EditableMesh, bones: List<BonePose>, maxInfluences: Int): List<List<VertexBoneWeight>> {
        val height = (mesh.vertices.maxOf { it.y } - mesh.vertices.minOf { it.y }).coerceAtLeast(0.05f)
        return mesh.vertices.map { point ->
            val nearest = bones.indices.map { index ->
                index to segmentDistanceSquared(point, bones[index].head, bones[index].tail)
            }.sortedBy { it.second }.take(maxInfluences)
            val raw = nearest.map { it.first to (1f / (sqrt(it.second) + height * 0.035f)) }
            val total = raw.sumOf { it.second.toDouble() }.toFloat().coerceAtLeast(1e-8f)
            raw.map { (bone, value) -> VertexBoneWeight(bone, value / total) }
        }
    }

    private fun findClosedLoop(mesh: QuadMesh, plane: JointPlane): HumanTopologyLoop? {
        val height = (mesh.vertices.maxOf { it.y } - mesh.vertices.minOf { it.y }).coerceAtLeast(0.05f)
        val tolerance = height * 0.0008f
        val edges = mesh.edgeUseCounts().keys.filter { edge ->
            val a = mesh.vertices[QuadMesh.edgeA(edge)]
            val b = mesh.vertices[QuadMesh.edgeB(edge)]
            abs(dot(subtract(a, plane.point), plane.normal)) <= tolerance &&
                abs(dot(subtract(b, plane.point), plane.normal)) <= tolerance
        }
        if (edges.size < 6) return null
        val graph = linkedMapOf<Int, MutableList<Int>>()
        edges.forEach { edge ->
            val a = QuadMesh.edgeA(edge)
            val b = QuadMesh.edgeB(edge)
            graph.getOrPut(a) { mutableListOf() }.add(b)
            graph.getOrPut(b) { mutableListOf() }.add(a)
        }
        val components = mutableListOf<List<Int>>()
        val visited = mutableSetOf<Int>()
        graph.keys.forEach { start ->
            if (!visited.add(start)) return@forEach
            val queue = ArrayDeque<Int>()
            val component = mutableListOf<Int>()
            queue.add(start)
            while (queue.isNotEmpty()) {
                val current = queue.removeFirst()
                component.add(current)
                graph[current].orEmpty().forEach { next -> if (visited.add(next)) queue.add(next) }
            }
            components.add(component)
        }
        val closed = components.filter { component -> component.size >= 6 && component.all { graph[it]?.size == 2 } }
            .maxByOrNull { it.size } ?: return null
        return HumanTopologyLoop(plane.name, closed, closed.size)
    }

    private fun segmentDistanceSquared(point: Float3, start: Float3, end: Float3): Float {
        val direction = subtract(end, start)
        val denominator = dot(direction, direction).coerceAtLeast(1e-8f)
        val t = (dot(subtract(point, start), direction) / denominator).coerceIn(0f, 1f)
        val nearest = Float3(start.x + direction.x * t, start.y + direction.y * t, start.z + direction.z * t)
        val delta = subtract(point, nearest)
        return dot(delta, delta)
    }

    private fun subtract(a: Float3, b: Float3) = Float3(a.x - b.x, a.y - b.y, a.z - b.z)
    private fun dot(a: Float3, b: Float3) = a.x * b.x + a.y * b.y + a.z * b.z
    private fun cross(a: Float3, b: Float3) = Float3(a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x)
    private fun length(value: Float3) = sqrt(dot(value, value))
}
