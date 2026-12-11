package com.devimpact.gamestudio.core

import kotlin.math.floor
import kotlin.math.max

/**
 * Deterministic cleanup and retopology entry point for imported/procedural character meshes.
 *
 * This stage welds coincident seam vertices, removes faces made degenerate by welding,
 * removes duplicate polygons, compacts unused vertices, and then delegates anatomical
 * cuts, quad conversion, skeleton rebinding and final manifold validation to
 * HumanAnimationTopology. It never mutates or replaces the caller's source mesh.
 */
data class HumanTopologyRebuildSettings(
    val weldToleranceRelative: Float = 0.00002f,
    val minimumFaceAreaRelative: Float = 1e-10f,
    val topology: HumanTopologySettings = HumanTopologySettings()
) {
    init {
        require(weldToleranceRelative.isFinite() && weldToleranceRelative in 0f..0.002f)
        require(minimumFaceAreaRelative.isFinite() && minimumFaceAreaRelative in 0f..0.001f)
    }
}

data class HumanTopologyPreprocessReport(
    val inputVertexCount: Int,
    val weldedVertexCount: Int,
    val inputFaceCount: Int,
    val removedDegenerateFaceCount: Int,
    val removedDuplicateFaceCount: Int,
    val outputVertexCount: Int,
    val outputFaceCount: Int
)

data class ReliableHumanTopologyResult(
    val mesh: EditableMesh,
    val rig: AutoRigComponent,
    val report: HumanTopologyReport,
    val preprocessing: HumanTopologyPreprocessReport,
    val facialBlendShapes: FacialBlendShapeComponent? = null
)

/** Public, safe-to-call automatic character topology reconstruction pipeline. */
object HumanTopologyRebuilder {
    private data class Cell(val x: Int, val y: Int, val z: Int)

    fun rebuild(
        source: EditableMesh,
        sourceRig: AutoRigComponent? = null,
        settings: HumanTopologyRebuildSettings = HumanTopologyRebuildSettings(),
        sourceMorphTargets: FacialBlendShapeComponent? = null
    ): ReliableHumanTopologyResult {
        require(source.vertices.size <= settings.topology.maxVertices) {
            "Source mesh exceeds the configured topology vertex limit."
        }
        val prepared = preprocess(source, settings)
        // Let the topology builder preprocess internally while retaining the original
        // vertex domain as the source for UV/weight/morph interpolation.
        val built = HumanAnimationTopology.build(source, sourceRig, settings.topology, sourceMorphTargets)
        return ReliableHumanTopologyResult(
            mesh = built.mesh,
            rig = built.rig,
            report = built.report,
            preprocessing = prepared.second,
            facialBlendShapes = built.facialBlendShapes
        )
    }

    /**
     * Exposed independently so importers can inspect the cleaned surface before
     * deciding whether to commit a rebuild to a scene.
     */
    fun preprocess(
        source: EditableMesh,
        settings: HumanTopologyRebuildSettings = HumanTopologyRebuildSettings()
    ): Pair<EditableMesh, HumanTopologyPreprocessReport> {
        val boundsMin = Float3(
            source.vertices.minOf { it.x }, source.vertices.minOf { it.y }, source.vertices.minOf { it.z }
        )
        val boundsMax = Float3(
            source.vertices.maxOf { it.x }, source.vertices.maxOf { it.y }, source.vertices.maxOf { it.z }
        )
        val diagonal = distance(boundsMin, boundsMax).coerceAtLeast(1e-4f)
        val tolerance = max(diagonal * settings.weldToleranceRelative, 1e-7f)
        val toleranceSquared = tolerance * tolerance

        val welded = mutableListOf<Float3>()
        val remap = IntArray(source.vertices.size)
        val buckets = HashMap<Cell, MutableList<Int>>()
        source.vertices.forEachIndexed { oldIndex, point ->
            val cell = cell(point, tolerance)
            var match = -1
            for (dx in -1..1) for (dy in -1..1) for (dz in -1..1) {
                val candidates = buckets[Cell(cell.x + dx, cell.y + dy, cell.z + dz)].orEmpty()
                for (candidate in candidates) {
                    if (distanceSquared(welded[candidate], point) <= toleranceSquared &&
                        (match < 0 || candidate < match)
                    ) match = candidate
                }
            }
            if (match >= 0) {
                remap[oldIndex] = match
            } else {
                val newIndex = welded.size
                welded += point
                remap[oldIndex] = newIndex
                buckets.getOrPut(cell) { mutableListOf() }.add(newIndex)
            }
        }

        // Read authoritative polygons when present; otherwise retain raw triangles so
        // repeated-index/zero-area triangles can be removed instead of throwing early.
        val sourcePolygons = if (source.quadFaces.isNotEmpty()) source.quadFaces else source.indices.chunked(3)
        val seen = HashSet<String>()
        val faces = mutableListOf<List<Int>>()
        var degenerate = 0
        var duplicate = 0
        val areaThreshold = diagonal * diagonal * settings.minimumFaceAreaRelative
        sourcePolygons.forEach { original ->
            val mapped = original.map { remap[it] }
            val clean = mapped.fold(mutableListOf<Int>()) { acc, vertex ->
                if (acc.lastOrNull() != vertex) acc.add(vertex)
                acc
            }.let { if (it.size > 1 && it.first() == it.last()) it.dropLast(1) else it }.distinct()
            if (clean.size < 3 || polygonArea(clean, welded) <= areaThreshold) {
                degenerate++
            } else {
                val signature = clean.sorted().joinToString(",")
                if (!seen.add(signature)) duplicate++ else faces += clean
            }
        }
        require(faces.isNotEmpty()) { "Automatic topology cleanup removed every source face." }

        val used = faces.flatten().toSortedSet()
        require(used.size in 4..settings.topology.maxVertices) {
            "Cleaned source surface is outside the supported vertex range."
        }
        val compact = mutableListOf<Float3>()
        val compactMap = IntArray(welded.size) { -1 }
        used.forEach { old ->
            compactMap[old] = compact.size
            compact += welded[old]
        }
        val compactFaces = faces.map { face -> face.map { compactMap[it] } }
        val cleaned = QuadMesh(compact, compactFaces).toEditableMesh()
        val report = HumanTopologyPreprocessReport(
            inputVertexCount = source.vertices.size,
            weldedVertexCount = source.vertices.size - welded.size,
            inputFaceCount = sourcePolygons.size,
            removedDegenerateFaceCount = degenerate,
            removedDuplicateFaceCount = duplicate,
            outputVertexCount = cleaned.vertices.size,
            outputFaceCount = compactFaces.size
        )
        return cleaned to report
    }

    private fun cell(point: Float3, size: Float) = Cell(
        floor(point.x / size).toInt(),
        floor(point.y / size).toInt(),
        floor(point.z / size).toInt()
    )

    private fun polygonArea(face: List<Int>, vertices: List<Float3>): Float {
        val origin = vertices[face[0]]
        var twiceArea = 0f
        for (i in 1 until face.lastIndex) {
            val a = subtract(vertices[face[i]], origin)
            val b = subtract(vertices[face[i + 1]], origin)
            val c = cross(a, b)
            twiceArea += kotlin.math.sqrt(c.x * c.x + c.y * c.y + c.z * c.z)
        }
        return twiceArea * 0.5f
    }

    private fun distanceSquared(a: Float3, b: Float3): Float {
        val x = a.x - b.x
        val y = a.y - b.y
        val z = a.z - b.z
        return x * x + y * y + z * z
    }

    private fun distance(a: Float3, b: Float3) = kotlin.math.sqrt(distanceSquared(a, b))
    private fun subtract(a: Float3, b: Float3) = Float3(a.x - b.x, a.y - b.y, a.z - b.z)
    private fun cross(a: Float3, b: Float3) = Float3(
        a.y * b.z - a.z * b.y,
        a.z * b.x - a.x * b.z,
        a.x * b.y - a.y * b.x
    )
}
