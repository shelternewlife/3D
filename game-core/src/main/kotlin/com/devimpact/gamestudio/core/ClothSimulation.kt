package com.devimpact.gamestudio.core

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Persisted physical parameters for a garment's XPBD/PBD cloth solver. */
@kotlinx.serialization.Serializable
data class ClothSimulationSettings(
    val gravity: Float3 = Float3(0f, -9.81f, 0f),
    val wind: Float3 = Float3(0.8f, 0f, 0.25f),
    val damping: Float = 0.992f,
    val structuralStiffness: Float = 0.92f,
    val shearStiffness: Float = 0.78f,
    val bendStiffness: Float = 0.22f,
    val seamStiffness: Float = 0.96f,
    val thicknessStiffness: Float = 0.98f,
    val iterations: Int = 7,
    val collisionRadius: Float = 0.008f,
    val bodyCollision: Boolean = true,
    val selfCollision: Boolean = false,
    val floorCollision: Boolean = true,
    val fixedTimeStep: Float = 1f / 60f,
    val maximumSubsteps: Int = 4,
    val wrinkleIntensity: Float = 0.55f,
    val wrinkleFrequency: Float = 18f,
    val wrinkleStiffness: Float = 0.42f
) {
    init {
        require(listOf(gravity.x, gravity.y, gravity.z, wind.x, wind.y, wind.z).all { it.isFinite() })
        require(damping.isFinite() && damping in 0.8f..1f)
        require(structuralStiffness.isFinite() && structuralStiffness in 0f..1f)
        require(shearStiffness.isFinite() && shearStiffness in 0f..1f)
        require(bendStiffness.isFinite() && bendStiffness in 0f..1f)
        require(seamStiffness.isFinite() && seamStiffness in 0f..1f)
        require(thicknessStiffness.isFinite() && thicknessStiffness in 0f..1f)
        require(iterations in 1..24 && collisionRadius.isFinite() && collisionRadius in 0.001f..0.08f)
        require(fixedTimeStep.isFinite() && fixedTimeStep in 1f / 240f..1f / 30f)
        require(maximumSubsteps in 1..12)
        require(wrinkleIntensity.isFinite() && wrinkleIntensity in 0f..1f)
        require(wrinkleFrequency.isFinite() && wrinkleFrequency in 2f..80f)
        require(wrinkleStiffness.isFinite() && wrinkleStiffness in 0f..1f)
    }
}

@kotlinx.serialization.Serializable
data class ClothSimulationComponent(
    val enabled: Boolean = false,
    val settings: ClothSimulationSettings = ClothSimulationSettings()
)

internal data class ClothDistanceConstraint(
    val a: Int,
    val b: Int,
    var restLength: Float,
    val kind: Int
)

data class ClothSimulationState internal constructor(
    val topologyHash: Int,
    val positions: MutableList<Float3>,
    val previous: MutableList<Float3>,
    val pinnedVertices: Set<Int>,
    internal val constraints: List<ClothDistanceConstraint>,
    internal val neighbors: List<Set<Int>>,
    internal val triangles: List<Triple<Int, Int, Int>>,
    internal var accumulator: Float = 0f,
    internal val wrinkleOffsets: MutableList<Float> = MutableList(positions.size) { 0f },
    internal var elapsedSimulationTime: Float = 0f,
    internal val previousSkinningPose: MutableList<Float3> = positions.toMutableList()
)

data class ClothSimulationFrame(
    val mesh: EditableMesh,
    val state: ClothSimulationState,
    val simulatedSubsteps: Int,
    val maximumConstraintError: Float
)

/** Immutable triangle-surface collider built from the character's actual editable mesh. */
data class ClothBodyCollider internal constructor(internal val triangles: List<ClothBodyTriangle>, val topologyHash: Int) {
    init { require(triangles.isNotEmpty()) { "Character collision mesh has no triangles." } }
}

internal data class ClothBodyTriangle(val a: Float3, val b: Float3, val c: Float3, val normal: Float3)

/**
 * Real vertex-mass cloth simulation over an EditableMesh.
 * Uses fixed-step Verlet integration, iterative PBD distance constraints (structural, shear and bend),
 * garment-body profile collision, optional spatial-hash self collision and floor contact.
 * The source mesh is never mutated; every frame returns a new geometry snapshot.
 */
object ClothSimulation {
    private const val EPSILON = 0.000001f

    fun createState(mesh: EditableMesh, settings: ClothSimulationSettings = ClothSimulationSettings(), pattern: GarmentPattern? = null): ClothSimulationState {
        require(mesh.vertices.isNotEmpty() && mesh.indices.size >= 3 && mesh.indices.size % 3 == 0)
        require(mesh.indices.all { it in mesh.vertices.indices })
        val edges = linkedMapOf<Long, Pair<Int, Int>>()
        val edgeOpposites = linkedMapOf<Long, MutableList<Int>>()
        val edgeKinds = linkedMapOf<Long, Int>()
        val neighborSets = mesh.vertices.indices.map { linkedSetOf<Int>() }
        mesh.indices.chunked(3).forEach { tri ->
            val pairs = listOf(Triple(tri[0], tri[1], tri[2]), Triple(tri[1], tri[2], tri[0]), Triple(tri[2], tri[0], tri[1]))
            val lengths = pairs.map { (a, b, _) -> distance(mesh.vertices[a], mesh.vertices[b]) }
            val longest = lengths.indices.maxByOrNull { lengths[it] } ?: 0
            pairs.forEachIndexed { pairIndex, (a, b, opposite) ->
                val low = min(a, b)
                val high = max(a, b)
                val key = (low.toLong() shl 32) or high.toLong()
                edges.putIfAbsent(key, low to high)
                if (pairIndex == longest) edgeKinds[key] = 1 else edgeKinds.putIfAbsent(key, 0)
                edgeOpposites.getOrPut(key) { mutableListOf() }.add(opposite)
                neighborSets[a].add(b)
                neighborSets[b].add(a)
            }
        }
        val constraints = mutableListOf<ClothDistanceConstraint>()
        edges.forEach { (key, edge) ->
            val (a, b) = edge
            val rest = distance(mesh.vertices[a], mesh.vertices[b])
            constraints += ClothDistanceConstraint(a, b, rest, edgeKinds[key] ?: 0)
        }
        // Opposite triangle vertices across a shared edge form a discrete bending constraint.
        edgeOpposites.values.filter { it.size == 2 }.forEach { opposite ->
            val a = opposite[0]
            val b = opposite[1]
            constraints += ClothDistanceConstraint(a, b, distance(mesh.vertices[a], mesh.vertices[b]), 2)
        }
        val neighbors = neighborSets.map { it.toMutableSet() }
        // GarmentModeling.solidify stores the inner shell as a matching second vertex block.
        // These constraints preserve the physical cloth thickness while both surfaces deform.
        if (pattern != null && mesh.vertices.size % 2 == 0) {
            val half = mesh.vertices.size / 2
            for (index in 0 until half) {
                val inner = index + half
                val rest = distance(mesh.vertices[index], mesh.vertices[inner])
                constraints += ClothDistanceConstraint(index, inner, rest, 4)
                neighbors[index].add(inner)
                neighbors[inner].add(index)
            }
        }
        // The top garment is assembled from torso and sleeve panels. Infer close panel seams
        // and add paired distance constraints so the sleeve panels remain mechanically attached.
        if (pattern?.kind == GarmentKind.TOP) {
            val componentIds = IntArray(mesh.vertices.size) { -1 }
            val components = mutableListOf<MutableList<Int>>()
            mesh.vertices.indices.forEach { seed ->
                if (componentIds[seed] >= 0) return@forEach
                val componentId = components.size
                val members = mutableListOf<Int>()
                val queue = java.util.ArrayDeque<Int>()
                queue.add(seed)
                componentIds[seed] = componentId
                while (queue.isNotEmpty()) {
                    val current = queue.removeFirst()
                    members += current
                    neighbors[current].forEach { next ->
                        if (componentIds[next] < 0) {
                            componentIds[next] = componentId
                            queue.add(next)
                        }
                    }
                }
                components += members
            }
            fun centroid(indices: List<Int>): Float3 {
                val total = indices.fold(Float3()) { sum, index ->
                    Float3(sum.x + mesh.vertices[index].x, sum.y + mesh.vertices[index].y, sum.z + mesh.vertices[index].z)
                }
                return Float3(total.x / indices.size, total.y / indices.size, total.z / indices.size)
            }
            val centers = components.map(::centroid)
            val layerSize = if (components.size % 2 == 0) components.size / 2 else components.size
            val layerOffsets = if (layerSize == components.size) listOf(0) else listOf(0, layerSize)
            layerOffsets.forEach layerLoop@{ layerOffset ->
                for (left in layerOffset until layerOffset + layerSize) for (right in left + 1 until layerOffset + layerSize) {
                if (distance(centers[left], centers[right]) < 0.035f) continue
                val candidates = mutableListOf<Triple<Float, Int, Int>>()
                components[left].forEach { a ->
                    components[right].forEach { b ->
                        val d = distance(mesh.vertices[a], mesh.vertices[b])
                        if (d <= 0.14f) candidates += Triple(d, a, b)
                    }
                }
                val usedA = mutableSetOf<Int>()
                val usedB = mutableSetOf<Int>()
                candidates.sortedBy { it.first }.forEach candidateLoop@{ (rest, a, b) ->
                    if (usedA.size >= 24) return@candidateLoop
                    if (a !in usedA && b !in usedB) {
                        usedA.add(a)
                        usedB.add(b)
                        constraints += ClothDistanceConstraint(a, b, rest, 3)
                        neighbors[a].add(b)
                        neighbors[b].add(a)
                    }
                }
                }
            }
        }
        val maxY = mesh.vertices.maxOf { it.y }
        val pinned = mesh.vertices.indices.filterTo(linkedSetOf()) { maxY - mesh.vertices[it].y <= 0.018f }
        require(pinned.isNotEmpty()) { "Cloth mesh has no stable attachment boundary." }
        return ClothSimulationState(
            topologyHash(mesh),
            mesh.vertices.toMutableList(),
            mesh.vertices.toMutableList(),
            pinned,
            constraints,
            neighbors.map { it.toSet() },
            mesh.indices.chunked(3).map { Triple(it[0], it[1], it[2]) }
        )
    }

    fun createBodyCollider(mesh: EditableMesh): ClothBodyCollider {
        require(mesh.vertices.isNotEmpty() && mesh.indices.size >= 3 && mesh.indices.size % 3 == 0)
        require(mesh.indices.all { it in mesh.vertices.indices })
        val triangles = mesh.indices.chunked(3).mapNotNull { tri ->
            val a = mesh.vertices[tri[0]]; val b = mesh.vertices[tri[1]]; val c = mesh.vertices[tri[2]]
            val cross = cross(sub(b, a), sub(c, a))
            val magnitude = length(cross)
            if (magnitude <= EPSILON) null else ClothBodyTriangle(a, b, c, mul(cross, 1f / magnitude))
        }
        return ClothBodyCollider(triangles, topologyHash(mesh))
    }

    /**
     * Carries the cloth particles with the garment's changing skeletal pose.
     * The incremental pose delta is applied to both Verlet buffers, preserving cloth
     * velocity and folds while the character animates.
     */
    fun applySkinningPose(state: ClothSimulationState, posedGarment: EditableMesh) {
        require(posedGarment.vertices.size == state.positions.size) { "Skinned garment topology does not match the cloth simulation state." }
        state.constraints.forEach { constraint ->
            constraint.restLength = distance(posedGarment.vertices[constraint.a], posedGarment.vertices[constraint.b])
        }
        posedGarment.vertices.indices.forEach { index ->
            val current = posedGarment.vertices[index]
            val previousPose = state.previousSkinningPose[index]
            val delta = Float3(current.x - previousPose.x, current.y - previousPose.y, current.z - previousPose.z)
            state.positions[index] = Float3(
                state.positions[index].x + delta.x,
                state.positions[index].y + delta.y,
                state.positions[index].z + delta.z
            )
            state.previous[index] = Float3(
                state.previous[index].x + delta.x,
                state.previous[index].y + delta.y,
                state.previous[index].z + delta.z
            )
            state.previousSkinningPose[index] = current
        }
    }

    fun step(
        mesh: EditableMesh,
        state: ClothSimulationState,
        deltaSeconds: Float,
        pattern: GarmentPattern,
        settings: ClothSimulationSettings = ClothSimulationSettings(),
        groundLocalY: Float = Float.NEGATIVE_INFINITY,
        shape: GarmentShape = GarmentShape(),
        bodyCollider: ClothBodyCollider? = null
    ): ClothSimulationFrame {
        require(deltaSeconds.isFinite() && groundLocalY.isFiniteOrNegativeInfinity())
        require(state.topologyHash == topologyHash(mesh) && state.positions.size == mesh.vertices.size) {
            "Cloth state topology changed; recreate the simulation state from the new garment mesh."
        }
        val dt = deltaSeconds.coerceIn(0f, 0.1f)
        state.accumulator = (state.accumulator + dt).coerceAtMost(settings.fixedTimeStep * settings.maximumSubsteps)
        var steps = 0
        while (state.accumulator + EPSILON >= settings.fixedTimeStep && steps < settings.maximumSubsteps) {
            simulateSubstep(state, pattern, shape, settings, settings.fixedTimeStep, groundLocalY, bodyCollider)
            state.accumulator -= settings.fixedTimeStep
            steps++
        }
        val error = constraintError(state)
        return ClothSimulationFrame(mesh.copy(vertices = state.positions.toList()), state, steps, error)
    }

    private fun simulateSubstep(
        state: ClothSimulationState,
        pattern: GarmentPattern,
        shape: GarmentShape,
        settings: ClothSimulationSettings,
        dt: Float,
        groundY: Float,
        bodyCollider: ClothBodyCollider?
    ) {
        val dtSquared = dt * dt
        state.positions.indices.forEach { index ->
            if (index in state.pinnedVertices) {
                state.positions[index] = state.positions[index].copy()
                state.previous[index] = state.positions[index]
            } else {
                val current = state.positions[index]
                val old = state.previous[index]
                val velocity = mul(sub(current, old), settings.damping)
                val windVariation = 0.72f + ((index * 1103515245L + 12345L) and 1023L).toFloat() / 1706f
                val acceleration = add(settings.gravity, mul(settings.wind, windVariation))
                state.previous[index] = current
                state.positions[index] = add(add(current, velocity), mul(acceleration, dtSquared))
            }
        }
        repeat(settings.iterations) {
            solveDistanceConstraints(state, settings)
            if (settings.bodyCollision) {
                if (bodyCollider != null) solveBodyMeshCollision(state, bodyCollider, settings.collisionRadius)
                else solveBodyCollision(state, pattern, shape, settings.collisionRadius)
            }
            if (settings.selfCollision) solveSelfCollision(state, settings.collisionRadius * 2f)
            if (settings.floorCollision && groundY.isFinite()) solveFloorCollision(state, groundY + settings.collisionRadius)
            state.pinnedVertices.forEach { index ->
                state.positions[index] = state.previous[index]
            }
        }
        applyDynamicWrinkles(state, settings, dt)
        // Keep generated fold peaks outside the body and floor after wrinkle displacement.
        if (settings.bodyCollision) {
            if (bodyCollider != null) solveBodyMeshCollision(state, bodyCollider, settings.collisionRadius)
            else solveBodyCollision(state, pattern, shape, settings.collisionRadius)
        }
        if (settings.floorCollision && groundY.isFinite()) solveFloorCollision(state, groundY + settings.collisionRadius)
        // Collision impulses are converted into tangential velocity damping.
        state.positions.indices.forEach { index ->
            if (index !in state.pinnedVertices) {
                val current = state.positions[index]
                val old = state.previous[index]
                state.previous[index] = sub(current, mul(sub(current, old), 0.985f))
            }
        }
    }

    private fun solveDistanceConstraints(state: ClothSimulationState, settings: ClothSimulationSettings) {
        state.constraints.forEach { constraint ->
            val a = state.positions[constraint.a]
            val b = state.positions[constraint.b]
            val delta = sub(b, a)
            val length = length(delta)
            if (length <= EPSILON) return@forEach
            val stiffness = when (constraint.kind) { 1 -> settings.shearStiffness; 2 -> settings.bendStiffness; 3 -> settings.seamStiffness; 4 -> settings.thicknessStiffness; else -> settings.structuralStiffness }
            val correction = mul(delta, ((length - constraint.restLength) / length) * stiffness)
            val aPinned = constraint.a in state.pinnedVertices
            val bPinned = constraint.b in state.pinnedVertices
            when {
                aPinned && bPinned -> Unit
                aPinned -> state.positions[constraint.b] = sub(b, correction)
                bPinned -> state.positions[constraint.a] = add(a, correction)
                else -> {
                    state.positions[constraint.a] = add(a, mul(correction, 0.5f))
                    state.positions[constraint.b] = sub(b, mul(correction, 0.5f))
                }
            }
        }
    }

    /** Approximate the character's torso/hip envelope from the exact garment pattern dimensions. */
    private fun solveBodyCollision(state: ClothSimulationState, pattern: GarmentPattern, shape: GarmentShape, radius: Float) {
        state.positions.indices.forEach { index ->
            if (index in state.pinnedVertices) return@forEach
            val point = state.positions[index]
            val normalizedHeight = (point.y / (pattern.length * shape.lengthScale).coerceAtLeast(0.05f)).coerceIn(0f, 1f)
            if (pattern.kind == GarmentKind.TROUSERS) {
                val hip = (pattern.hip + pattern.ease * 2f) * (1f + shape.hipFullness)
                val waist = (pattern.waist + pattern.ease * 2f) * (1f - shape.waistTaper)
                val legRadius = if (normalizedHeight < 0.12f) waist * 0.17f else lerp(waist * 0.17f, hip * 0.25f, (normalizedHeight - 0.12f) / 0.88f)
                val centerX = if (point.x < 0f) -hip * 0.19f else hip * 0.19f
                val dx = point.x - centerX
                val rx = max(0.035f, legRadius)
                val rz = max(0.035f, legRadius * 0.9f)
                val radial = sqrt((dx / rx) * (dx / rx) + (point.z / rz) * (point.z / rz))
                if (radial < 1f && radial > EPSILON) {
                    val target = 1f + radius / min(rx, rz)
                    state.positions[index] = Float3(centerX + dx * target / radial, point.y, point.z * target / radial)
                } else if (radial <= EPSILON) {
                    state.positions[index] = Float3(centerX + rx + radius, point.y, 0f)
                }
                return@forEach
            }
            val (circumference, depthFactor) = when (pattern.kind) {
                GarmentKind.TOP -> {
                    val waist = (pattern.waist + pattern.ease * 2f) * (1f - shape.waistTaper)
                    val chest = (pattern.chest + pattern.ease * 2f) * (1f + shape.chestFullness)
                    val hip = (pattern.hip + pattern.ease * 2f) * (1f + shape.hipFullness)
                    val c = when {
                        normalizedHeight < 0.2f -> lerp(hip, waist, normalizedHeight / 0.2f)
                        normalizedHeight < 0.62f -> lerp(waist, chest, (normalizedHeight - 0.2f) / 0.42f)
                        else -> lerp(chest, pattern.shoulder * 0.86f, (normalizedHeight - 0.62f) / 0.38f)
                    }
                    c to 0.31f
                }
                GarmentKind.SKIRT -> {
                    val waist = (pattern.waist + pattern.ease * 2f) * (1f - shape.waistTaper)
                    val hip = (pattern.hip + pattern.ease * 2f) * (1f + shape.hipFullness)
                    val hem = hip * (1f + shape.hemFlare)
                    lerp(hem, waist, normalizedHeight) to 0.31f
                }
                GarmentKind.TROUSERS -> error("Trousers collision is solved per leg.")
            }
            val rx = max(0.035f, circumference * 0.5f)
            val rz = max(0.035f, circumference * depthFactor)
            val nx = point.x / rx
            val nz = point.z / rz
            val radial = sqrt(nx * nx + nz * nz)
            if (radial < 1f && radial > EPSILON) {
                val target = 1f + radius / min(rx, rz)
                state.positions[index] = Float3(point.x * target / radial, point.y, point.z * target / radial)
            } else if (radial <= EPSILON) {
                state.positions[index] = Float3(rx + radius, point.y, 0f)
            }
        }
    }


    /**
     * Vertex-vs-triangle collision against the real character surface.
     * A nearest-surface query handles contact; odd/even +X ray crossings detect vertices
     * that have penetrated deeply enough to lie inside the closed character mesh.
     */

    /** Compression-driven, time-varying fold displacement along actual mesh normals. */
    private fun applyDynamicWrinkles(state: ClothSimulationState, settings: ClothSimulationSettings, dt: Float) {
        state.elapsedSimulationTime += dt
        val normals = vertexNormals(state)
        val compression = FloatArray(state.positions.size)
        val weights = FloatArray(state.positions.size)
        state.constraints.forEach { constraint ->
            if (constraint.kind != 0 && constraint.kind != 1) return@forEach
            val rest = constraint.restLength.coerceAtLeast(EPSILON)
            val strain = ((rest - distance(state.positions[constraint.a], state.positions[constraint.b])) / rest).coerceIn(0f, 0.45f)
            if (strain > 0f) {
                compression[constraint.a] += strain; compression[constraint.b] += strain
                weights[constraint.a] += 1f; weights[constraint.b] += 1f
            }
        }
        for (index in state.positions.indices) {
            val old = state.wrinkleOffsets[index]
            val next = if (index in state.pinnedVertices || settings.wrinkleIntensity <= EPSILON) {
                old * (1f - settings.wrinkleStiffness.coerceIn(0f, 1f))
            } else {
                val localCompression = if (weights[index] > 0f) compression[index] / weights[index] else 0f
                val amplitude = min(0.012f, localCompression * settings.wrinkleIntensity * 0.035f)
                val point = state.positions[index]
                val spatial = (point.x * 0.73f + point.y * 0.19f + point.z * 0.61f) * settings.wrinkleFrequency
                val phase = spatial + state.elapsedSimulationTime * (2.2f + settings.wrinkleFrequency * 0.12f)
                val target = amplitude * kotlin.math.sin(phase)
                old + (target - old) * (settings.wrinkleStiffness * 0.35f).coerceIn(0f, 0.85f)
            }
            val delta = next - old
            if (abs(delta) > EPSILON) {
                val correction = mul(normals[index], delta)
                state.positions[index] = add(state.positions[index], correction)
                state.previous[index] = add(state.previous[index], correction)
            }
            state.wrinkleOffsets[index] = next
        }
    }

    private fun vertexNormals(state: ClothSimulationState): List<Float3> {
        val normals = MutableList(state.positions.size) { Float3() }
        state.triangles.forEach { (a, b, c) ->
            val face = cross(sub(state.positions[b], state.positions[a]), sub(state.positions[c], state.positions[a]))
            normals[a] = add(normals[a], face)
            normals[b] = add(normals[b], face)
            normals[c] = add(normals[c], face)
        }
        return normals.map { normal ->
            val magnitude = length(normal)
            if (magnitude > EPSILON) mul(normal, 1f / magnitude) else Float3(0f, 1f, 0f)
        }
    }

    private fun solveBodyMeshCollision(state: ClothSimulationState, collider: ClothBodyCollider, radius: Float) {
        val triangles = collider.triangles
        state.positions.indices.forEach particleLoop@{ index ->
            if (index in state.pinnedVertices) return@particleLoop
            val point = state.positions[index]
            var nearest = Float3()
            var nearestNormal = Float3(0f, 1f, 0f)
            var nearestDistanceSquared = Float.POSITIVE_INFINITY
            triangles.forEach { triangle ->
                val candidate = closestPointOnTriangle(point, triangle.a, triangle.b, triangle.c)
                val delta = sub(point, candidate)
                val distanceSquared = dot(delta, delta)
                if (distanceSquared < nearestDistanceSquared) {
                    nearestDistanceSquared = distanceSquared
                    nearest = candidate
                    nearestNormal = triangle.normal
                }
            }
            val inside = isInsideClosedMesh(point, triangles)
            val distance = sqrt(nearestDistanceSquared.coerceAtLeast(0f))
            if (inside || distance < radius) {
                val delta = sub(point, nearest)
                val direction = if (distance > EPSILON) {
                    mul(delta, (if (inside) -1f else 1f) / distance)
                } else {
                    val normalProbe = add(point, mul(nearestNormal, radius * 2f))
                    if (isInsideClosedMesh(normalProbe, triangles)) mul(nearestNormal, -1f) else nearestNormal
                }
                state.positions[index] = add(nearest, mul(direction, radius))
            }
        }
    }

    private fun isInsideClosedMesh(point: Float3, triangles: List<ClothBodyTriangle>): Boolean {
        val origin = Float3(point.x + 0.000013f, point.y + 0.000017f, point.z + 0.000019f)
        var crossings = 0
        triangles.forEach { tri ->
            val edge1 = sub(tri.b, tri.a)
            val edge2 = sub(tri.c, tri.a)
            val direction = Float3(1f, 0.00000031f, 0.00000017f)
            val h = cross(direction, edge2)
            val determinant = dot(edge1, h)
            if (abs(determinant) <= EPSILON) return@forEach
            val inverse = 1f / determinant
            val s = sub(origin, tri.a)
            val u = inverse * dot(s, h)
            if (u < 0f || u > 1f) return@forEach
            val q = cross(s, edge1)
            val v = inverse * dot(direction, q)
            if (v < 0f || u + v > 1f) return@forEach
            val t = inverse * dot(edge2, q)
            if (t > EPSILON) crossings++
        }
        return crossings % 2 == 1
    }

    private fun closestPointOnTriangle(p: Float3, a: Float3, b: Float3, c: Float3): Float3 {
        val ab = sub(b, a); val ac = sub(c, a); val ap = sub(p, a)
        val d1 = dot(ab, ap); val d2 = dot(ac, ap)
        if (d1 <= 0f && d2 <= 0f) return a
        val bp = sub(p, b); val d3 = dot(ab, bp); val d4 = dot(ac, bp)
        if (d3 >= 0f && d4 <= d3) return b
        val vc = d1 * d4 - d3 * d2
        if (vc <= 0f && d1 >= 0f && d3 <= 0f) return add(a, mul(ab, d1 / (d1 - d3)))
        val cp = sub(p, c); val d5 = dot(ab, cp); val d6 = dot(ac, cp)
        if (d6 >= 0f && d5 <= d6) return c
        val vb = d5 * d2 - d1 * d6
        if (vb <= 0f && d2 >= 0f && d6 <= 0f) return add(a, mul(ac, d2 / (d2 - d6)))
        val va = d3 * d6 - d5 * d4
        if (va <= 0f && d4 - d3 >= 0f && d5 - d6 >= 0f) {
            val edge = sub(c, b)
            return add(b, mul(edge, (d4 - d3) / ((d4 - d3) + (d5 - d6))))
        }
        val denominator = 1f / (va + vb + vc)
        return add(add(a, mul(ab, vb * denominator)), mul(ac, vc * denominator))
    }

    private fun dot(a: Float3, b: Float3) = a.x * b.x + a.y * b.y + a.z * b.z
    private fun cross(a: Float3, b: Float3) = Float3(
        a.y * b.z - a.z * b.y,
        a.z * b.x - a.x * b.z,
        a.x * b.y - a.y * b.x
    )

    /** Spatial hash avoids quadratic all-pairs cloth particle collision. */
    private fun solveSelfCollision(state: ClothSimulationState, diameter: Float) {
        val cellSize = diameter.coerceAtLeast(0.002f)
        val cells = hashMapOf<Long, MutableList<Int>>()
        fun cell(p: Float3) = Triple(floor(p.x / cellSize).toInt(), floor(p.y / cellSize).toInt(), floor(p.z / cellSize).toInt())
        fun key(x: Int, y: Int, z: Int): Long =
            (x.toLong() * 73856093L) xor (y.toLong() * 19349663L) xor (z.toLong() * 83492791L)
        state.positions.indices.forEach particleLoop@{ index ->
            val p = state.positions[index]
            val (cx, cy, cz) = cell(p)
            for (x in cx - 1..cx + 1) for (y in cy - 1..cy + 1) for (z in cz - 1..cz + 1) {
                cells[key(x, y, z)]?.forEach neighborLoop@{ other ->
                    if (other >= index || other in state.neighbors[index]) return@neighborLoop
                    val delta = sub(p, state.positions[other])
                    val d = length(delta)
                    if (d > EPSILON && d < diameter) {
                        val correction = mul(delta, (diameter - d) / d * 0.5f)
                        if (index !in state.pinnedVertices) state.positions[index] = add(state.positions[index], correction)
                        if (other !in state.pinnedVertices) state.positions[other] = sub(state.positions[other], correction)
                    }
                }
            }
            cells.getOrPut(key(cx, cy, cz)) { mutableListOf() }.add(index)
        }
    }

    private fun solveFloorCollision(state: ClothSimulationState, groundY: Float) {
        state.positions.indices.forEach { index ->
            if (index !in state.pinnedVertices && state.positions[index].y < groundY) {
                state.positions[index] = state.positions[index].copy(y = groundY)
            }
        }
    }

    private fun constraintError(state: ClothSimulationState): Float =
        state.constraints.maxOfOrNull { abs(distance(state.positions[it.a], state.positions[it.b]) - it.restLength) } ?: 0f

    private fun topologyHash(mesh: EditableMesh): Int = 31 * mesh.vertices.hashCode() + mesh.indices.hashCode()

    private fun distance(a: Float3, b: Float3) = length(sub(a, b))
    private fun length(v: Float3) = sqrt(v.x * v.x + v.y * v.y + v.z * v.z)
    private fun add(a: Float3, b: Float3) = Float3(a.x + b.x, a.y + b.y, a.z + b.z)
    private fun sub(a: Float3, b: Float3) = Float3(a.x - b.x, a.y - b.y, a.z - b.z)
    private fun mul(a: Float3, scalar: Float) = Float3(a.x * scalar, a.y * scalar, a.z * scalar)
    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
    private fun Float.isFiniteOrNegativeInfinity() = isFinite() || this == Float.NEGATIVE_INFINITY
}
