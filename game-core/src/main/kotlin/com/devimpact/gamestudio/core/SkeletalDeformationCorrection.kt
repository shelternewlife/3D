package com.devimpact.gamestudio.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Thresholds for detecting and repairing pose-dependent skinning artifacts. */
data class DeformationCorrectionSettings(
    val minimumEdgeRatio: Float = 0.55f,
    val maximumEdgeRatio: Float = 1.70f,
    val collapsedFaceAreaRatio: Float = 0.12f,
    val smoothingStrength: Float = 0.30f,
    val iterations: Int = 4,
    val maximumInfluences: Int = 4
) {
    init {
        require(minimumEdgeRatio.isFinite() && minimumEdgeRatio in 0.05f..1f)
        require(maximumEdgeRatio.isFinite() && maximumEdgeRatio > 1f && maximumEdgeRatio <= 10f)
        require(collapsedFaceAreaRatio.isFinite() && collapsedFaceAreaRatio in 0.001f..0.5f)
        require(smoothingStrength.isFinite() && smoothingStrength in 0.05f..0.8f)
        require(iterations in 1..12)
        require(maximumInfluences in 1..4)
    }
}

data class DeformationQualityReport(
    val minimumEdgeRatio: Float,
    val maximumEdgeRatio: Float,
    val collapsedFaceCount: Int,
    val invertedFaceCount: Int,
    val severeVertexIndices: List<Int>,
    val severityScore: Float,
    val hasSevereDeformation: Boolean
)

data class DeformationCorrectionResult(
    val mesh: EditableMesh,
    val rig: AutoRigComponent,
    val before: DeformationQualityReport,
    val after: DeformationQualityReport,
    val correctionApplied: Boolean,
    val iterationsUsed: Int
)

/**
 * Detects pose-specific skinning failures and attempts a conservative, local
 * weight-field repair. Candidate repairs are accepted only when their measured
 * geometric severity is lower than the previous result.
 */
object SkeletalDeformationCorrection {
    private data class Edge(val a: Int, val b: Int)

    fun analyze(bindMesh: EditableMesh, posedMesh: EditableMesh, settings: DeformationCorrectionSettings = DeformationCorrectionSettings()): DeformationQualityReport {
        require(bindMesh.vertices.size == posedMesh.vertices.size) { "Bind and posed meshes must have identical vertex identity." }
        require(bindMesh.indices == posedMesh.indices) { "Bind and posed meshes must have identical topology." }
        val edges = collectEdges(bindMesh)
        val strain = FloatArray(bindMesh.vertices.size)
        val strainSamples = IntArray(bindMesh.vertices.size)
        var minRatio = Float.POSITIVE_INFINITY
        var maxRatio = 0f
        var edgePenalty = 0f
        edges.forEach { edge ->
            val before = distance(bindMesh.vertices[edge.a], bindMesh.vertices[edge.b])
            val after = distance(posedMesh.vertices[edge.a], posedMesh.vertices[edge.b])
            if (before > 1e-7f) {
                val ratio = after / before
                minRatio = min(minRatio, ratio)
                maxRatio = max(maxRatio, ratio)
                val penalty = when {
                    ratio < settings.minimumEdgeRatio -> settings.minimumEdgeRatio - ratio
                    ratio > settings.maximumEdgeRatio -> ratio - settings.maximumEdgeRatio
                    else -> 0f
                }
                edgePenalty += penalty
                strain[edge.a] += penalty
                strain[edge.b] += penalty
                strainSamples[edge.a]++
                strainSamples[edge.b]++
            }
        }
        if (!minRatio.isFinite()) minRatio = 1f
        val bindTriangles = bindMesh.indices.chunked(3)
        var collapsed = 0
        var inverted = 0
        var facePenalty = 0f
        bindTriangles.forEach { face ->
            if (face.size == 3) {
                val beforeNormal = cross(subtract(bindMesh.vertices[face[1]], bindMesh.vertices[face[0]]), subtract(bindMesh.vertices[face[2]], bindMesh.vertices[face[0]]))
                val afterNormal = cross(subtract(posedMesh.vertices[face[1]], posedMesh.vertices[face[0]]), subtract(posedMesh.vertices[face[2]], posedMesh.vertices[face[0]]))
                val beforeArea = length(beforeNormal)
                val afterArea = length(afterNormal)
                if (beforeArea > 1e-9f) {
                    val ratio = afterArea / beforeArea
                    if (ratio < settings.collapsedFaceAreaRatio) {
                        collapsed++
                        facePenalty += settings.collapsedFaceAreaRatio - ratio
                        face.forEach { strain[it] += settings.collapsedFaceAreaRatio - ratio; strainSamples[it]++ }
                    }
                    if (dot(beforeNormal, afterNormal) < 0f) {
                        inverted++
                        facePenalty += 1f
                        face.forEach { strain[it] += 1f; strainSamples[it]++ }
                    }
                }
            }
        }
        val hotspots = strain.indices.filter { i -> strainSamples[i] > 0 && strain[i] / strainSamples[i] > 0.08f }
        val score = (edgePenalty / edges.size.coerceAtLeast(1)) + facePenalty / bindTriangles.size.coerceAtLeast(1)
        val severe = minRatio < settings.minimumEdgeRatio || maxRatio > settings.maximumEdgeRatio ||
            collapsed > 0 || inverted > 0
        return DeformationQualityReport(minRatio, maxRatio, collapsed, inverted, hotspots, score, severe)
    }

    fun deformWithCorrection(
        bindMesh: EditableMesh,
        bindRig: AutoRigComponent,
        posedRig: AutoRigComponent,
        settings: DeformationCorrectionSettings = DeformationCorrectionSettings()
    ): DeformationCorrectionResult {
        require(bindMesh.vertices.size == bindRig.bindVertexCount && bindMesh.vertices.size == posedRig.bindVertexCount) {
            "The bind mesh and both rigs must share the same bound vertex count."
        }
        require(bindRig.bones.size == posedRig.bones.size) { "Bind and posed rigs must contain the same bone hierarchy." }
        require(bindRig.vertexWeights.size == bindMesh.vertices.size && posedRig.vertexWeights.size == bindMesh.vertices.size)
        val initialMesh = AutoRigging.deform(bindMesh, posedRig)
        val before = analyze(bindMesh, initialMesh, settings)
        var bestRig = posedRig
        var bestMesh = initialMesh
        var bestReport = before
        var used = 0
        if (before.hasSevereDeformation) {
            val adjacency = neighborhood(bindMesh)
            for (iteration in 0 until settings.iterations) {
                val hot = bestReport.severeVertexIndices.toSet()
                if (hot.isEmpty()) break
                val nextWeights = bestRig.vertexWeights.mapIndexed { index, current ->
                    if (index !in hot) current else {
                        val neighbors = adjacency[index].map { bestRig.vertexWeights[it] }
                        if (neighbors.isEmpty()) current else blendWeights(current, neighbors, settings)
                    }
                }
                val candidateRig = bestRig.copy(vertexWeights = nextWeights)
                val candidateMesh = AutoRigging.deform(bindMesh, candidateRig)
                val candidateReport = analyze(bindMesh, candidateMesh, settings)
                used++
                if (candidateReport.severityScore + 1e-7f < bestReport.severityScore ||
                    (candidateReport.severityScore <= bestReport.severityScore + 1e-7f &&
                        candidateReport.severeVertexIndices.size < bestReport.severeVertexIndices.size)) {
                    bestRig = candidateRig
                    bestMesh = candidateMesh
                    bestReport = candidateReport
                } else {
                    break
                }
                if (!bestReport.hasSevereDeformation) break
            }
        }
        return DeformationCorrectionResult(bestMesh, bestRig, before, bestReport, bestRig !== posedRig, used)
    }

    private fun blendWeights(
        current: List<VertexBoneWeight>,
        neighbors: List<List<VertexBoneWeight>>,
        settings: DeformationCorrectionSettings
    ): List<VertexBoneWeight> {
        val totals = linkedMapOf<Int, Float>()
        current.forEach { totals[it.boneIndex] = (totals[it.boneIndex] ?: 0f) + it.weight * (1f - settings.smoothingStrength) }
        val neighborScale = settings.smoothingStrength / neighbors.size
        neighbors.forEach { influences ->
            influences.forEach { influence ->
                totals[influence.boneIndex] = (totals[influence.boneIndex] ?: 0f) + influence.weight * neighborScale
            }
        }
        val selected = totals.entries.sortedByDescending { it.value }.take(settings.maximumInfluences)
        val sum = selected.sumOf { it.value.toDouble() }.toFloat().coerceAtLeast(1e-8f)
        return selected.map { VertexBoneWeight(it.key, it.value / sum) }
    }

    private fun neighborhood(mesh: EditableMesh): Array<Set<Int>> {
        val mutableResult = Array(mesh.vertices.size) { linkedSetOf<Int>() }
        mesh.indices.chunked(3).filter { it.size == 3 }.forEach { face ->
            for (i in face.indices) {
                val a = face[i]
                val b = face[(i + 1) % face.size]
                mutableResult[a].add(b)
                mutableResult[b].add(a)
            }
        }
        mesh.quadFaces.forEach { face ->
            for (i in face.indices) {
                val a = face[i]
                val b = face[(i + 1) % face.size]
                mutableResult[a].add(b)
                mutableResult[b].add(a)
            }
        }
        return Array<Set<Int>>(mutableResult.size) { mutableResult[it] }
    }

    private fun collectEdges(mesh: EditableMesh): Set<Edge> {
        val result = linkedSetOf<Edge>()
        fun addFace(face: List<Int>) {
            if (face.size < 2) return
            for (i in face.indices) {
                val a = face[i]
                val b = face[(i + 1) % face.size]
                result.add(if (a < b) Edge(a, b) else Edge(b, a))
            }
        }
        mesh.indices.chunked(3).filter { it.size == 3 }.forEach(::addFace)
        mesh.quadFaces.forEach(::addFace)
        return result
    }

    private fun distance(a: Float3, b: Float3) = length(subtract(a, b))
    private fun subtract(a: Float3, b: Float3) = Float3(a.x - b.x, a.y - b.y, a.z - b.z)
    private fun dot(a: Float3, b: Float3) = a.x * b.x + a.y * b.y + a.z * b.z
    private fun cross(a: Float3, b: Float3) = Float3(a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x)
    private fun length(v: Float3) = sqrt(dot(v, v))
}
