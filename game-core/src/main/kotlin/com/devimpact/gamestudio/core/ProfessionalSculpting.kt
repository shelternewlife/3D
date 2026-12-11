package com.devimpact.gamestudio.core

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

enum class ProfessionalSculptBrush {
    DRAW, DRAW_SHARP, DEFLATE, CLAY, CLAY_STRIPS, CLAY_THUMB, INFLATE, BLOB, LAYER,
    FLATTEN, FILL, SCRAPE, SMOOTH, PINCH, CREASE, CREASE_POLISH, GRAB,
    ELASTIC_DEFORM, SNAKE_HOOK, NUDGE, SLIDE_RELAX,
    MUSCLE_DEFINITION, MUSCLE_RELAX, FAT_VOLUME, BONE_STRUCTURE, ANATOMICAL_PLANE,
    FACIAL_VOLUME, LIP_DEFINITION, NOSE_DEFINITION, EYE_SOCKET_DEFINITION,
    JAW_DEFINITION, EAR_DEFINITION
}

enum class SculptFalloff { CONSTANT, LINEAR, SMOOTH, SMOOTHSTEP, SPHERICAL, ROOT, SHARP }

data class ProfessionalSculptSettings(
    val radius: Float = 0.42f,
    val strength: Float = 0.28f,
    val hardness: Float = 0.15f,
    val spacing: Float = 0.18f,
    val falloff: SculptFalloff = SculptFalloff.SMOOTH,
    val symmetryX: Boolean = false,
    val symmetryCenterX: Float = 0f,
    val frontFaceOnly: Boolean = false,
    val pressureAffectsRadius: Boolean = false,
    val pressureAffectsStrength: Boolean = false,
    val smoothIterations: Int = 1
) {
    init {
        require(radius.isFinite() && radius in 0.005f..20f)
        require(strength.isFinite() && strength in 0f..2f)
        require(hardness.isFinite() && hardness in 0f..1f)
        require(spacing.isFinite() && spacing in 0.02f..1f)
        require(symmetryCenterX.isFinite())
        require(smoothIterations in 1..8)
    }
}

data class SculptStrokePoint(
    val position: Float3,
    val normal: Float3,
    val dragDelta: Float3 = Float3(),
    /** Null means the input device did not report pressure; the documented fallback is 1. */
    val pressure: Float? = null
)

data class SculptStrokeResult(
    val mesh: EditableMesh,
    val modifiedVertexIndices: Set<Int>,
    val sampleCount: Int,
    val maximumDisplacement: Float
)

data class SculptTopologyDiagnostics(
    val vertexCount: Int,
    val edgeCount: Int,
    val faceCount: Int,
    val triangleCount: Int,
    val connectedComponents: Int,
    val boundaryEdges: Int,
    val nonManifoldEdges: Int,
    val degenerateTriangles: Int,
    val isolatedVertices: Int
) {
    val isManifold: Boolean get() = nonManifoldEdges == 0 && degenerateTriangles == 0
}

object ProfessionalSculpting {
    private data class Cell(val x: Int, val y: Int, val z: Int)

    private class VertexSpatialIndex(vertices: List<Float3>, private val cellSize: Float) {
        private val cells = HashMap<Cell, MutableList<Int>>()
        init {
            vertices.forEachIndexed { index, point ->
                cells.getOrPut(cell(point)) { ArrayList() }.add(index)
            }
        }
        private fun cell(p: Float3) = Cell(
            floor(p.x / cellSize).toInt(),
            floor(p.y / cellSize).toInt(),
            floor(p.z / cellSize).toInt()
        )
        fun query(center: Float3): List<Int> {
            val c = cell(center)
            val result = ArrayList<Int>()
            for (x in -1..1) for (y in -1..1) for (z in -1..1) {
                cells[Cell(c.x + x, c.y + y, c.z + z)]?.let(result::addAll)
            }
            return result
        }
    }

    fun applyStroke(
        mesh: EditableMesh,
        points: List<SculptStrokePoint>,
        brush: ProfessionalSculptBrush,
        settings: ProfessionalSculptSettings,
        mask: Map<Int, Float> = emptyMap()
    ): SculptStrokeResult {
        require(points.isNotEmpty()) { "A sculpt stroke requires at least one valid surface sample." }
        require(mask.keys.all { it in mesh.vertices.indices } && mask.values.all { it.isFinite() && it in 0f..1f }) {
            "Sculpt mask contains invalid vertex indices or weights."
        }
        val normals = MeshSculpting.vertexNormals(mesh)
        val adjacency = if (brush in setOf(ProfessionalSculptBrush.SMOOTH, ProfessionalSculptBrush.MUSCLE_RELAX, ProfessionalSculptBrush.SLIDE_RELAX)) {
            buildAdjacency(mesh)
        } else emptyArray()
        val index = VertexSpatialIndex(mesh.vertices, settings.radius)
        val output = mesh.vertices.toMutableList()
        val modified = linkedSetOf<Int>()
        val base = mesh.vertices
        points.forEach { sample ->
            val pressure = (sample.pressure ?: 1f).coerceIn(0f, 1f)
            val radius = settings.radius * if (settings.pressureAffectsRadius) pressure.coerceAtLeast(0.05f) else 1f
            val strength = settings.strength * if (settings.pressureAffectsStrength) pressure else 1f
            val centers = if (settings.symmetryX) {
                listOf(sample.position, sample.position.copy(x = 2f * settings.symmetryCenterX - sample.position.x))
            } else listOf(sample.position)
            val candidates = centers.flatMap(index::query).toSet()
            candidates.forEach { vertexIndex ->
                val original = base[vertexIndex]
                val current = output[vertexIndex]
                var weight = 0f
                var selectedCenter = sample.position
                centers.forEach { center ->
                    val d = distance(original, center)
                    if (d < radius) {
                        val candidate = falloff(1f - d / radius, settings.hardness, settings.falloff)
                        if (candidate > weight) {
                            weight = candidate
                            selectedCenter = center
                        }
                    }
                }
                if (weight <= 0f) return@forEach
                val editable = (1f - (mask[vertexIndex] ?: 0f)).coerceIn(0f, 1f)
                if (editable <= 0f) return@forEach
                val normal = normals[vertexIndex]
                if (settings.frontFaceOnly && dot(normal, sample.normal) <= 0f) return@forEach
                val amount = strength * weight * editable
                val next = when (brush) {
                    ProfessionalSculptBrush.DRAW, ProfessionalSculptBrush.BONE_STRUCTURE ->
                        add(current, scale(normal, amount))
                    ProfessionalSculptBrush.DEFLATE -> subtract(current, scale(normal, amount))
                    ProfessionalSculptBrush.DRAW_SHARP, ProfessionalSculptBrush.CREASE ->
                        subtract(current, scale(normal, amount * 0.8f))
                    ProfessionalSculptBrush.INFLATE, ProfessionalSculptBrush.FAT_VOLUME,
                    ProfessionalSculptBrush.FACIAL_VOLUME, ProfessionalSculptBrush.LIP_DEFINITION,
                    ProfessionalSculptBrush.NOSE_DEFINITION, ProfessionalSculptBrush.EYE_SOCKET_DEFINITION,
                    ProfessionalSculptBrush.JAW_DEFINITION, ProfessionalSculptBrush.EAR_DEFINITION ->
                        add(current, scale(normal, amount))
                    ProfessionalSculptBrush.CLAY, ProfessionalSculptBrush.CLAY_STRIPS,
                    ProfessionalSculptBrush.CLAY_THUMB, ProfessionalSculptBrush.MUSCLE_DEFINITION ->
                        add(current, scale(normal, amount * if (brush == ProfessionalSculptBrush.CLAY_STRIPS) 0.82f else 0.68f))
                    ProfessionalSculptBrush.BLOB ->
                        add(current, scale(normal, amount * (1f + (1f - weight) * 0.5f)))
                    ProfessionalSculptBrush.LAYER ->
                        add(current, scale(normal, min(amount, settings.strength * 0.35f)))
                    ProfessionalSculptBrush.FLATTEN, ProfessionalSculptBrush.ANATOMICAL_PLANE,
                    ProfessionalSculptBrush.SCRAPE, ProfessionalSculptBrush.FILL -> {
                        val planeNormal = normalize(sample.normal)
                        val signed = dot(subtract(current, sample.position), planeNormal)
                        val correction = when (brush) {
                            ProfessionalSculptBrush.FILL -> min(signed, 0f)
                            ProfessionalSculptBrush.SCRAPE -> max(signed, 0f)
                            else -> signed
                        }
                        subtract(current, scale(planeNormal, correction * amount.coerceIn(0f, 1f)))
                    }
                    ProfessionalSculptBrush.SMOOTH, ProfessionalSculptBrush.MUSCLE_RELAX,
                    ProfessionalSculptBrush.SLIDE_RELAX -> {
                        val neighbors = adjacency[vertexIndex]
                        if (neighbors.isEmpty()) current else {
                            val average = scale(neighbors.map { output[it] }.reduce { a, b -> add(a, b) }, 1f / neighbors.size.toFloat())
                            val tangent = subtract(average, current)
                            if (brush == ProfessionalSculptBrush.SLIDE_RELAX) {
                                val alongNormal = scale(normal, dot(tangent, normal))
                                add(current, scale(subtract(tangent, alongNormal), amount))
                            } else add(current, scale(tangent, amount / settings.smoothIterations.toFloat()))
                        }
                    }
                    ProfessionalSculptBrush.PINCH -> add(current, scale(subtract(selectedCenter, current), amount))
                    ProfessionalSculptBrush.CREASE_POLISH -> add(current, scale(subtract(selectedCenter, current), amount * 0.22f))
                    ProfessionalSculptBrush.GRAB, ProfessionalSculptBrush.NUDGE ->
                        add(current, scale(sample.dragDelta, weight * editable))
                    ProfessionalSculptBrush.ELASTIC_DEFORM ->
                        add(current, scale(sample.dragDelta, weight * weight * editable))
                    ProfessionalSculptBrush.SNAKE_HOOK ->
                        add(add(current, scale(sample.dragDelta, weight * editable)), scale(normal, amount * 0.2f))
                }
                if (next != current) {
                    output[vertexIndex] = next
                    modified.add(vertexIndex)
                }
            }
        }
        val maximum = modified.maxOfOrNull { distance(base[it], output[it]) } ?: 0f
        val result = if (modified.isEmpty()) mesh else mesh.copy(vertices = output)
        return SculptStrokeResult(result, modified, points.size, maximum)
    }

    fun paintMask(
        mesh: EditableMesh,
        center: Float3,
        radius: Float,
        strength: Float,
        existing: Map<Int, Float>,
        erase: Boolean = false
    ): Map<Int, Float> {
        require(radius.isFinite() && radius > 0f && strength.isFinite() && strength in 0f..1f)
        val index = VertexSpatialIndex(mesh.vertices, radius)
        val updated = existing.toMutableMap()
        index.query(center).forEach { vertex ->
            val amount = (1f - distance(mesh.vertices[vertex], center) / radius).coerceIn(0f, 1f) * strength
            val previous = updated[vertex] ?: 0f
            val next = if (erase) (previous - amount).coerceAtLeast(0f) else max(previous, amount)
            if (next <= 0.0001f) updated.remove(vertex) else updated[vertex] = next
        }
        return updated
    }

    fun invertMask(mask: Map<Int, Float>, vertexCount: Int): Map<Int, Float> {
        require(vertexCount >= 0 && mask.keys.all { it in 0 until vertexCount })
        return (0 until vertexCount).mapNotNull { index ->
            val value = 1f - (mask[index] ?: 0f)
            if (value > 0.0001f) index to value else null
        }.toMap()
    }

    fun smoothMask(mesh: EditableMesh, mask: Map<Int, Float>, iterations: Int = 1): Map<Int, Float> {
        require(iterations in 1..8 && mask.keys.all { it in mesh.vertices.indices })
        val adjacency = buildAdjacency(mesh)
        var current = (0 until mesh.vertices.size).map { mask[it] ?: 0f }
        repeat(iterations) {
            current = current.mapIndexed { index, value ->
                val neighbors = adjacency[index]
                if (neighbors.isEmpty()) value else (value + neighbors.sumOf { current[it].toDouble() }.toFloat()) / (neighbors.size + 1)
            }
        }
        return current.mapIndexedNotNull { index, value -> if (value > 0.0001f) index to value else null }.toMap()
    }

    fun diagnose(mesh: EditableMesh): SculptTopologyDiagnostics {
        val edgeUse = HashMap<Long, Int>()
        val adjacency = Array(mesh.vertices.size) { linkedSetOf<Int>() }
        val used = BooleanArray(mesh.vertices.size)
        var degenerate = 0
        mesh.indices.chunked(3).forEach { tri ->
            val (a, b, c) = tri
            used[a] = true; used[b] = true; used[c] = true
            val areaNormal = cross(subtract(mesh.vertices[b], mesh.vertices[a]), subtract(mesh.vertices[c], mesh.vertices[a]))
            if (a == b || b == c || c == a || dot(areaNormal, areaNormal) < 1e-12f) degenerate++
            listOf(a to b, b to c, c to a).forEach { (u, v) ->
                val key = edgeKey(u, v)
                edgeUse[key] = (edgeUse[key] ?: 0) + 1
                adjacency[u].add(v); adjacency[v].add(u)
            }
        }
        val visited = BooleanArray(mesh.vertices.size)
        var components = 0
        for (root in mesh.vertices.indices) {
            if (visited[root] || !used[root]) continue
            components++
            val queue = ArrayDeque<Int>()
            queue.add(root); visited[root] = true
            while (queue.isNotEmpty()) adjacency[queue.removeFirst()].forEach { next ->
                if (!visited[next]) { visited[next] = true; queue.add(next) }
            }
        }
        return SculptTopologyDiagnostics(
            mesh.vertices.size, edgeUse.size, mesh.triangleCount, mesh.triangleCount,
            components, edgeUse.values.count { it == 1 }, edgeUse.values.count { it > 2 },
            degenerate, used.count { !it }
        )
    }

    /** Vertex-cluster simplification: changes real connectivity and compacts unused vertices. */
    fun decimate(mesh: EditableMesh, targetTriangleCount: Int, preserveBoundary: Boolean = true): EditableMesh {
        require(targetTriangleCount in 1..mesh.triangleCount) { "Target triangle count must be within the current mesh range." }
        if (targetTriangleCount == mesh.triangleCount) return mesh
        val edgeUse = HashMap<Long, Int>()
        mesh.indices.chunked(3).forEach { tri ->
            listOf(tri[0] to tri[1], tri[1] to tri[2], tri[2] to tri[0]).forEach { (a, b) ->
                val key = edgeKey(a, b); edgeUse[key] = (edgeUse[key] ?: 0) + 1
            }
        }
        val boundary = if (preserveBoundary) edgeUse.filterValues { it == 1 }.keys.flatMap {
            listOf((it shr 32).toInt(), it.toInt())
        }.toSet() else emptySet()
        val minX = mesh.vertices.minOf { it.x }; val maxX = mesh.vertices.maxOf { it.x }
        val minY = mesh.vertices.minOf { it.y }; val maxY = mesh.vertices.maxOf { it.y }
        val minZ = mesh.vertices.minOf { it.z }; val maxZ = mesh.vertices.maxOf { it.z }
        val extent = max(maxX - minX, max(maxY - minY, maxZ - minZ)).coerceAtLeast(0.0001f)
        var cellSize = extent / sqrt(targetTriangleCount.toFloat()).coerceAtLeast(1f) * 0.35f
        var best: EditableMesh? = null
        for (attempt in 0 until 18) {
            val clusters = LinkedHashMap<Any, MutableList<Int>>()
            mesh.vertices.forEachIndexed { index, p ->
                val key: Any = if (index in boundary) {
                    if (preserveBoundary) "boundary:$index" else Cell(floor(p.x/cellSize).toInt(),floor(p.y/cellSize).toInt(),floor(p.z/cellSize).toInt())
                } else Cell(floor(p.x/cellSize).toInt(),floor(p.y/cellSize).toInt(),floor(p.z/cellSize).toInt())
                clusters.getOrPut(key) { ArrayList() }.add(index)
            }
            val compactVertices = ArrayList<Float3>(clusters.size)
            val remap = IntArray(mesh.vertices.size)
            clusters.values.forEach { members ->
                val average = scale(members.map { mesh.vertices[it] }.reduce { a, b -> add(a, b) }, 1f / members.size.toFloat())
                val newIndex = compactVertices.size
                compactVertices.add(average)
                members.forEach { remap[it] = newIndex }
            }
            val triangles = LinkedHashMap<String, List<Int>>()
            mesh.indices.chunked(3).forEach { tri ->
                val mapped = tri.map { remap[it] }
                if (mapped.distinct().size == 3) {
                    val key = mapped.sorted().joinToString(":")
                    triangles.putIfAbsent(key, mapped)
                }
            }
            if (triangles.size >= 2 && compactVertices.size >= 4) {
                val candidate = EditableMesh(compactVertices, triangles.values.flatten())
                best = candidate
                if (candidate.triangleCount <= targetTriangleCount) break
            }
            cellSize *= 1.28f
        }
        val result = best ?: error("Decimation could not produce a valid mesh at the requested target.")
        require(result.triangleCount < mesh.triangleCount) { "Decimation did not reduce the actual triangle count." }
        return if (mesh.uvSets.isNotEmpty() || mesh.cornerUvSets.isNotEmpty()) {
            MeshAttributeTransfer.transfer(mesh, result).mesh
        } else result
    }

    private fun buildAdjacency(mesh: EditableMesh): Array<Set<Int>> {
        val neighbours = Array(mesh.vertices.size) { linkedSetOf<Int>() }
        mesh.indices.chunked(3).forEach { tri ->
            val (a, b, c) = tri
            neighbours[a].add(b); neighbours[a].add(c)
            neighbours[b].add(a); neighbours[b].add(c)
            neighbours[c].add(a); neighbours[c].add(b)
        }
        return Array(neighbours.size) { neighbours[it] }
    }

    private fun falloff(distanceWeight: Float, hardness: Float, profile: SculptFalloff): Float {
        val t = distanceWeight.coerceIn(0f, 1f)
        val shaped = if (hardness > 0f && t >= hardness) 1f else {
            val local = if (hardness > 0f) (t / hardness).coerceIn(0f,1f) else t
            when (profile) {
                SculptFalloff.CONSTANT -> 1f
                SculptFalloff.LINEAR -> local
                SculptFalloff.SMOOTH -> local * local * (3f - 2f * local)
                SculptFalloff.SMOOTHSTEP -> local * local * local * (local * (local * 6f - 15f) + 10f)
                SculptFalloff.SPHERICAL -> sqrt((1f - (1f - local).pow(2)).coerceAtLeast(0f))
                SculptFalloff.ROOT -> sqrt(local)
                SculptFalloff.SHARP -> local * local
            }
        }
        return shaped
    }

    private fun add(a: Float3, b: Float3) = Float3(a.x+b.x,a.y+b.y,a.z+b.z)
    private fun subtract(a: Float3, b: Float3) = Float3(a.x-b.x,a.y-b.y,a.z-b.z)
    private fun scale(a: Float3, amount: Float) = Float3(a.x*amount,a.y*amount,a.z*amount)
    private fun dot(a: Float3, b: Float3) = a.x*b.x+a.y*b.y+a.z*b.z
    private fun normalize(value: Float3): Float3 {
        val length = sqrt(dot(value,value)).coerceAtLeast(0.000001f)
        return scale(value,1f/length)
    }
    private fun distance(a: Float3, b: Float3): Float = subtract(a,b).let { sqrt(it.x*it.x + it.y*it.y + it.z*it.z) }
    private fun cross(a: Float3, b: Float3) = Float3(a.y*b.z-a.z*b.y,a.z*b.x-a.x*b.z,a.x*b.y-a.y*b.x)
    private fun edgeKey(a: Int, b: Int): Long {
        val low = min(a, b); val high = max(a, b)
        return (low.toLong() shl 32) or (high.toLong() and 0xffffffffL)
    }
}
