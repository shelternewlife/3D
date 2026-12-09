package com.devimpact.gamestudio.core

import kotlin.math.*

/** Evaluates glTF node transforms and skin palettes using column-major matrices. */
data class GltfPose(
    val worldMatrices: List<FloatArray>,
    val skinMatricesByNode: Map<Int, List<FloatArray>>,
    val morphWeightsByNode: Map<Int, FloatArray> = emptyMap()
) {
    fun skinMatrices(nodeIndex: Int): List<FloatArray> = skinMatricesByNode[nodeIndex].orEmpty()
    fun morphWeights(nodeIndex: Int): FloatArray = morphWeightsByNode[nodeIndex]?.copyOf() ?: FloatArray(0)
}

object GltfSkinning {
    fun evaluate(
        model: GltfModel,
        timeSeconds: Float,
        primaryAnimation: Int = 0,
        secondaryAnimation: Int = -1,
        blendWeight: Float = 0f
    ): GltfPose {
        require(timeSeconds.isFinite()) { "Animation time must be finite." }
        require(blendWeight.isFinite()) { "Animation blend weight must be finite." }
        if (model.animations.isNotEmpty()) {
            require(primaryAnimation in model.animations.indices) { "Primary animation index is out of range." }
            require(secondaryAnimation == -1 || secondaryAnimation in model.animations.indices) { "Secondary animation index is out of range." }
        }
        val primary = model.animations.getOrNull(primaryAnimation)
        val secondary = model.animations.getOrNull(secondaryAnimation)
        val weight = if (secondary == null) 0f else blendWeight.coerceIn(0f, 1f)
        val morphWeights = mutableMapOf<Int, FloatArray>()
        val locals = model.nodes.mapIndexed { index, node ->
            val a = primary?.channels?.filter { it.nodeIndex == index }.orEmpty()
            val b = secondary?.channels?.filter { it.nodeIndex == index }.orEmpty()
            val sampled = mutableMapOf<String, FloatArray>()
            val weightA = a.firstOrNull { it.path == "weights" }?.let { sampleLooped(it, timeSeconds, primary?.durationSeconds ?: 0f) }
            val weightB = b.firstOrNull { it.path == "weights" }?.let { sampleLooped(it, timeSeconds, secondary?.durationSeconds ?: 0f) }
            val targetCount = node.meshIndex?.let { meshIndex -> model.primitives.firstOrNull { it.meshIndex == meshIndex }?.morphTargets?.size ?: 0 } ?: 0
            if (targetCount > 0) {
                val baseWeights = node.weights ?: model.meshDefaultWeights.getOrNull(node.meshIndex ?: -1) ?: FloatArray(targetCount)
                val base = if (baseWeights.size == targetCount) baseWeights else FloatArray(targetCount)
                morphWeights[index] = blendValues("weights", weightA ?: base, weightB ?: base, weight)
            }
            (a.map { it.path } + b.map { it.path }).filter { it != "weights" }.distinct().forEach { path ->
                val av = a.firstOrNull { it.path == path }?.let { sampleLooped(it, timeSeconds, primary?.durationSeconds ?: 0f) }
                val bv = b.firstOrNull { it.path == path }?.let { sampleLooped(it, timeSeconds, secondary?.durationSeconds ?: 0f) }
                val base = when (path) {
                    "translation" -> floatArrayOf(node.translation.x, node.translation.y, node.translation.z)
                    "scale" -> floatArrayOf(node.scale.x, node.scale.y, node.scale.z)
                    "rotation" -> node.rotation
                    else -> FloatArray(0)
                }
                sampled[path] = blendValues(path, av ?: base, bv ?: base, weight)
            }
            if (node.matrix != null && sampled.isEmpty()) node.matrix.copyOf()
            else compose(
                sampled["translation"] ?: floatArrayOf(node.translation.x, node.translation.y, node.translation.z),
                sampled["rotation"] ?: node.rotation,
                sampled["scale"] ?: floatArrayOf(node.scale.x, node.scale.y, node.scale.z)
            )
        }
        val world = MutableList(model.nodes.size) { identity() }
        val visited = BooleanArray(model.nodes.size)
        fun visit(index: Int, parent: FloatArray) {
            require(!visited[index]) { "glTF node hierarchy contains a cycle or duplicate parent path at node $index." }
            visited[index] = true
            world[index] = multiply(parent, locals[index])
            model.nodes[index].children.forEach { visit(it, world[index]) }
        }
        val identity = identity()
        model.sceneRoots.forEach { visit(it, identity) }
        // Include joint hierarchies outside the active scene, starting only at true hierarchy roots.
        val hasParent = BooleanArray(model.nodes.size)
        model.nodes.forEach { node -> node.children.forEach { hasParent[it] = true } }
        model.nodes.indices.filter { !visited[it] && !hasParent[it] }.forEach { visit(it, identity) }
        require(visited.all { it }) { "glTF node hierarchy contains a cycle or an unreachable node." }
        val palettes = mutableMapOf<Int, List<FloatArray>>()
        model.nodes.forEachIndexed { nodeIndex, node ->
            val skin = node.skinIndex?.let { model.skins.getOrNull(it) } ?: return@forEachIndexed
            val inverseMesh = inverse(world[nodeIndex])
            palettes[nodeIndex] = skin.joints.mapIndexed { jointIndex, jointNode ->
                multiply(multiply(inverseMesh, world[jointNode]), skin.inverseBindMatrices[jointIndex])
            }
        }
        return GltfPose(world, palettes, morphWeights)
    }

    /** Applies glTF morph deltas in mesh space, then linear-blend skinning. */
    fun deformOnCpu(vertices: List<GltfVertex>, targets: List<GltfMorphTarget>, weights: FloatArray, palette: List<FloatArray> = emptyList()): List<GltfVertex> {
        require(weights.size <= targets.size) { "Morph weight count exceeds the primitive target count." }
        val morphed = if (targets.isEmpty() || weights.all { it == 0f }) vertices else vertices.mapIndexed { vertexIndex, vertex ->
            var px = vertex.position.x; var py = vertex.position.y; var pz = vertex.position.z
            var nx = vertex.normal.x; var ny = vertex.normal.y; var nz = vertex.normal.z
            targets.forEachIndexed { targetIndex, target ->
                val weight = weights.getOrElse(targetIndex) { 0f }
                if (weight != 0f) {
                    val offset = vertexIndex * 3
                    px += target.positionDeltas[offset] * weight
                    py += target.positionDeltas[offset + 1] * weight
                    pz += target.positionDeltas[offset + 2] * weight
                    nx += target.normalDeltas[offset] * weight
                    ny += target.normalDeltas[offset + 1] * weight
                    nz += target.normalDeltas[offset + 2] * weight
                }
            }
            val length = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(0.000001f)
            vertex.copy(position = Vec3(px, py, pz), normal = Vec3(nx / length, ny / length, nz / length))
        }
        return if (palette.isEmpty()) morphed else skinOnCpu(morphed, palette)
    }

    /** CPU reference/fallback path; applies the same four-influence linear blend skinning as the GPU shader. */
    fun skinOnCpu(vertices: List<GltfVertex>, palette: List<FloatArray>): List<GltfVertex> {
        if (palette.isEmpty()) return vertices
        val inversePalettes = palette.map { inverse(it) }
        return vertices.map { vertex ->
            val p = floatArrayOf(vertex.position.x, vertex.position.y, vertex.position.z, 1f)
            val n = floatArrayOf(vertex.normal.x, vertex.normal.y, vertex.normal.z, 0f)
            val outP = FloatArray(4)
            val outN = FloatArray(4)
            var total = 0f
            for (influence in 0..3) {
                val weight = vertex.weights[influence]
                val joint = vertex.joints[influence]
                if (weight <= 0f || joint !in palette.indices) continue
                val tp = transform(palette[joint], p)
                val tn = transformNormal(inversePalettes[joint], n)
                for (axis in 0..3) {
                    outP[axis] += tp[axis] * weight
                    outN[axis] += tn[axis] * weight
                }
                total += weight
            }
            if (total <= 0.000001f) return@map vertex
            val invLength = 1f / sqrt((outN[0] * outN[0] + outN[1] * outN[1] + outN[2] * outN[2]).coerceAtLeast(0.000001f))
            vertex.copy(
                position = Vec3(outP[0] / total, outP[1] / total, outP[2] / total),
                normal = Vec3(outN[0] * invLength, outN[1] * invLength, outN[2] * invLength)
            )
        }
    }

    private fun sampleLooped(channel: GltfAnimationChannel, time: Float, duration: Float): FloatArray {
        val t = if (duration > 0f) ((time % duration) + duration) % duration else time
        return channel.sample(t)
    }

    private fun blendValues(path: String, a: FloatArray, b: FloatArray, weight: Float): FloatArray =
        if (path == "rotation") blendQuaternion(a, b, weight)
        else FloatArray(a.size) { i -> a[i] * (1f - weight) + b[i] * weight }

    private fun blendQuaternion(a: FloatArray, b: FloatArray, weight: Float): FloatArray {
        var dot = 0f
        for (i in 0..3) dot += a[i] * b[i]
        val sign = if (dot < 0f) -1f else 1f
        val q = FloatArray(4) { i -> a[i] * (1f - weight) + b[i] * sign * weight }
        val length = sqrt(q.sumOf { (it * it).toDouble() }).toFloat().coerceAtLeast(0.000001f)
        return FloatArray(4) { q[it] / length }
    }

    private fun compose(t: FloatArray, q: FloatArray, s: FloatArray): FloatArray {
        val x=q[0]; val y=q[1]; val z=q[2]; val w=q[3]
        val out = identity()
        out[0]=(1f-2f*(y*y+z*z))*s[0]; out[1]=(2f*(x*y+z*w))*s[0]; out[2]=(2f*(x*z-y*w))*s[0]
        out[4]=(2f*(x*y-z*w))*s[1]; out[5]=(1f-2f*(x*x+z*z))*s[1]; out[6]=(2f*(y*z+x*w))*s[1]
        out[8]=(2f*(x*z+y*w))*s[2]; out[9]=(2f*(y*z-x*w))*s[2]; out[10]=(1f-2f*(x*x+y*y))*s[2]
        out[12]=t[0]; out[13]=t[1]; out[14]=t[2]
        return out
    }

    fun identity() = FloatArray(16).also { it[0]=1f; it[5]=1f; it[10]=1f; it[15]=1f }

    fun multiply(a: FloatArray, b: FloatArray): FloatArray {
        val out=FloatArray(16)
        for (column in 0..3) for (row in 0..3) {
            var value=0f
            for (k in 0..3) value += a[k*4+row] * b[column*4+k]
            out[column*4+row]=value
        }
        return out
    }

    private fun transform(m: FloatArray, v: FloatArray) = FloatArray(4) { row ->
        m[row]*v[0] + m[4+row]*v[1] + m[8+row]*v[2] + m[12+row]*v[3]
    }

    private fun transformNormal(inverseMatrix: FloatArray, normal: FloatArray) = floatArrayOf(
        inverseMatrix[0]*normal[0] + inverseMatrix[1]*normal[1] + inverseMatrix[2]*normal[2],
        inverseMatrix[4]*normal[0] + inverseMatrix[5]*normal[1] + inverseMatrix[6]*normal[2],
        inverseMatrix[8]*normal[0] + inverseMatrix[9]*normal[1] + inverseMatrix[10]*normal[2],
        0f
    )

    /** General 4x4 inverse with a guarded pivot for non-singular glTF transforms. */
    fun inverse(matrix: FloatArray): FloatArray {
        val a=Array(4) { row -> DoubleArray(8) { col ->
            when {
                col < 4 -> matrix[col*4+row].toDouble()
                col-4 == row -> 1.0
                else -> 0.0
            }
        } }
        for (pivot in 0..3) {
            var best=pivot
            for (row in pivot+1..3) if (abs(a[row][pivot]) > abs(a[best][pivot])) best=row
            require(abs(a[best][pivot]) > 1e-12) { "Cannot invert a singular glTF node transform." }
            val swap=a[pivot]; a[pivot]=a[best]; a[best]=swap
            val divisor=a[pivot][pivot]
            for (col in 0..7) a[pivot][col] /= divisor
            for (row in 0..3) if (row != pivot) {
                val factor=a[row][pivot]
                for (col in 0..7) a[row][col] -= factor*a[pivot][col]
            }
        }
        return FloatArray(16) { index -> a[index%4][4+index/4].toFloat() }
    }
}
