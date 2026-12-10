package com.devimpact.gamestudio.core

import kotlin.math.sqrt

enum class TerrainBrushMode3D { RAISE, LOWER, SMOOTH, FLATTEN }

/** Non-destructive mesh authoring operations for editable height-field terrain and spline roads. */
object TerrainAuthoring3D {
    fun sculpt(
        mesh: EditableMesh,
        center: Float3,
        radius: Float,
        strength: Float,
        mode: TerrainBrushMode3D,
        targetHeight: Float = center.y
    ): EditableMesh {
        require(radius.isFinite() && radius > 0f && radius <= 100_000f)
        require(strength.isFinite() && strength in 0f..100f)
        require(targetHeight.isFinite())
        val neighbors = if (mode == TerrainBrushMode3D.SMOOTH) Array(mesh.vertices.size) { linkedSetOf<Int>() }.also { graph ->
            for (i in mesh.indices.indices step 3) {
                val a = mesh.indices[i]; val b = mesh.indices[i + 1]; val c = mesh.indices[i + 2]
                graph[a].add(b); graph[a].add(c)
                graph[b].add(a); graph[b].add(c)
                graph[c].add(a); graph[c].add(b)
            }
        } else null
        val next = mesh.vertices.mapIndexed { index, point ->
            val dx = point.x - center.x
            val dz = point.z - center.z
            val distance = sqrt(dx * dx + dz * dz)
            if (distance >= radius) point else {
                val t = (1f - distance / radius).coerceIn(0f, 1f)
                val falloff = t * t * (3f - 2f * t)
                when (mode) {
                    TerrainBrushMode3D.RAISE -> point.copy(y = point.y + strength * falloff)
                    TerrainBrushMode3D.LOWER -> point.copy(y = point.y - strength * falloff)
                    TerrainBrushMode3D.FLATTEN -> point.copy(y = point.y + (targetHeight - point.y) * (strength.coerceAtMost(1f) * falloff))
                    TerrainBrushMode3D.SMOOTH -> {
                        val adjacent = neighbors!![index]
                        if (adjacent.isEmpty()) point else {
                            val average = adjacent.sumOf { mesh.vertices[it].y.toDouble() }.toFloat() / adjacent.size
                            point.copy(y = point.y + (average - point.y) * (strength.coerceAtMost(1f) * falloff))
                        }
                    }
                }
            }
        }
        return mesh.copy(vertices = next)
    }

    /** Creates an editable, indexed height-field mesh matching a TerrainComponent footprint. */
    fun createHeightField(width: Float, depth: Float, resolution: Int): EditableMesh {
        require(width.isFinite() && width > 0f && depth.isFinite() && depth > 0f)
        require(resolution in 2..256)
        val stride = resolution + 1
        val vertices = ArrayList<Float3>(stride * stride)
        val uv = ArrayList<Pair<Float, Float>>(stride * stride)
        for (z in 0..resolution) for (x in 0..resolution) {
            vertices += Float3(-width * 0.5f + width * x / resolution, 0f, -depth * 0.5f + depth * z / resolution)
            uv += (x.toFloat() / resolution to z.toFloat() / resolution)
        }
        val indices = ArrayList<Int>(resolution * resolution * 6)
        val faces = ArrayList<List<Int>>(resolution * resolution)
        for (z in 0 until resolution) for (x in 0 until resolution) {
            val a = z * stride + x
            val b = a + 1
            val c = a + stride
            val d = c + 1
            indices += listOf(a, d, b, a, c, d)
            faces += listOf(a, b, d, c)
        }
        return EditableMesh(vertices, indices, quadFaces = faces, uvSets = mapOf(0 to uv))
    }
    /** Builds a triangulated ribbon road along world/local XZ points with continuous UVs. */
    fun buildRoad(points: List<Float3>, width: Float, uvRepeatPerUnit: Float = 0.2f): EditableMesh {
        require(points.size in 2..4096) { "A road needs between 2 and 4096 path points." }
        require(width.isFinite() && width in 0.5f..100f)
        require(uvRepeatPerUnit.isFinite() && uvRepeatPerUnit > 0f && uvRepeatPerUnit <= 100f)
        require(points.all { listOf(it.x, it.y, it.z).all(Float::isFinite) })
        val half = width * 0.5f
        val vertices = ArrayList<Float3>(points.size * 2)
        val uv = ArrayList<Pair<Float, Float>>(points.size * 2)
        var distanceAlong = 0f
        points.forEachIndexed { index, point ->
            val previous = points[(index - 1).coerceAtLeast(0)]
            val next = points[(index + 1).coerceAtMost(points.lastIndex)]
            val tx = next.x - previous.x
            val tz = next.z - previous.z
            val length = sqrt(tx * tx + tz * tz)
            require(length > 0.0001f) { "Road path contains duplicate adjacent points or a zero-length tangent." }
            val nx = -tz / length
            val nz = tx / length
            if (index > 0) {
                val prior = points[index - 1]
                val dx = point.x - prior.x
                val dz = point.z - prior.z
                distanceAlong += sqrt(dx * dx + dz * dz)
            }
            vertices += Float3(point.x + nx * half, point.y + 0.025f, point.z + nz * half)
            vertices += Float3(point.x - nx * half, point.y + 0.025f, point.z - nz * half)
            uv += (0f to distanceAlong * uvRepeatPerUnit)
            uv += (1f to distanceAlong * uvRepeatPerUnit)
        }
        val indices = ArrayList<Int>((points.size - 1) * 6)
        val faces = ArrayList<List<Int>>(points.size - 1)
        for (i in 0 until points.lastIndex) {
            val left = i * 2
            val right = left + 1
            val nextLeft = left + 2
            val nextRight = left + 3
            indices += listOf(left, right, nextRight, left, nextRight, nextLeft)
            faces += listOf(left, right, nextRight, nextLeft)
        }
        return EditableMesh(vertices, indices, quadFaces = faces, uvSets = mapOf(0 to uv))
    }
}
