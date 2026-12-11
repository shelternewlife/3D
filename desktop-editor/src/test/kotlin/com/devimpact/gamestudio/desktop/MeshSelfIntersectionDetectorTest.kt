package com.devimpact.gamestudio.desktop

import com.devimpact.gamestudio.core.Float3
import org.junit.Assert.*
import org.junit.Test

class MeshSelfIntersectionDetectorTest {
    private val triangleA = listOf(
        Float3(-1f, -1f, 0f), Float3(1f, -1f, 0f), Float3(0f, 1f, 0f)
    )

    @Test fun separatedTrianglesDoNotIntersect() {
        val vertices = triangleA + listOf(Float3(3f, 0f, 0f), Float3(4f, 0f, 0f), Float3(3f, 1f, 0f))
        val result = MeshSelfIntersectionDetector.detect(vertices, listOf(0, 1, 2, 3, 4, 5))
        assertEquals(MeshSelfIntersectionStatus.COMPLETE, result.status)
        assertTrue(result.findings.isEmpty())
    }

    @Test fun adjacentTrianglesSharingAnEdgeAreExcluded() {
        val vertices = listOf(Float3(0f, 0f, 0f), Float3(1f, 0f, 0f), Float3(0f, 1f, 0f), Float3(1f, 1f, 0f))
        val result = MeshSelfIntersectionDetector.detect(vertices, listOf(0, 1, 2, 1, 3, 2))
        assertTrue(result.findings.isEmpty())
    }

    @Test fun crossingTrianglesAreDetected() {
        val vertices = triangleA + listOf(Float3(0f, -0.5f, -1f), Float3(0f, 0.8f, 1f), Float3(0f, 0.8f, -1f))
        val result = MeshSelfIntersectionDetector.detect(vertices, listOf(0, 1, 2, 3, 4, 5))
        assertEquals(MeshSelfIntersectionStatus.COMPLETE, result.status)
        assertEquals(1, result.findings.size)
        assertEquals(MeshIntersectionKind.CROSSING, result.findings.single().kind)
        assertNotNull(result.findings.single().point)
    }

    @Test fun coplanarOverlapIsDetected() {
        val vertices = triangleA + listOf(Float3(-0.2f, -0.2f, 0f), Float3(0.6f, -0.2f, 0f), Float3(0.2f, 0.5f, 0f))
        val result = MeshSelfIntersectionDetector.detect(vertices, listOf(0, 1, 2, 3, 4, 5))
        assertEquals(MeshIntersectionKind.COPLANAR_OVERLAP, result.findings.single().kind)
    }

    @Test fun degenerateTrianglesAreCountedAndSkipped() {
        val vertices = listOf(Float3(0f, 0f, 0f), Float3(1f, 0f, 0f), Float3(2f, 0f, 0f))
        val result = MeshSelfIntersectionDetector.detect(vertices, listOf(0, 1, 2))
        assertEquals(MeshSelfIntersectionStatus.INCOMPLETE, result.status)
        assertEquals(1, result.degenerateTriangles)
        assertTrue(result.findings.isEmpty())
    }

    @Test fun invalidIndicesAreRejected() {
        val result = MeshSelfIntersectionDetector.detect(triangleA, listOf(0, 1, 8))
        assertEquals(MeshSelfIntersectionStatus.INVALID_INPUT, result.status)
    }

    @Test fun sweepBroadphaseAvoidsTestingDistantPairs() {
        val vertices = buildList {
            repeat(1_000) { i ->
                val x = i * 3f
                add(Float3(x, 0f, 0f)); add(Float3(x + 1f, 0f, 0f)); add(Float3(x, 1f, 0f))
            }
        }
        val indices = (0 until 1_000).flatMap { i -> listOf(i * 3, i * 3 + 1, i * 3 + 2) }
        val result = MeshSelfIntersectionDetector.detect(vertices, indices)
        assertEquals(MeshSelfIntersectionStatus.COMPLETE, result.status)
        assertEquals(0L, result.candidatePairs)
        assertTrue(result.broadphaseComparisons < 10_000L)
    }

    @Test fun cancellationProducesIncompleteStatus() {
        val result = MeshSelfIntersectionDetector.detect(triangleA, listOf(0, 1, 2), isCancelled = { true })
        assertEquals(MeshSelfIntersectionStatus.INCOMPLETE, result.status)
    }

    @Test fun triangleLimitProducesIncompleteStatus() {
        val vertices = triangleA + listOf(Float3(3f, 0f, 0f), Float3(4f, 0f, 0f), Float3(3f, 1f, 0f))
        val result = MeshSelfIntersectionDetector.detect(vertices, listOf(0, 1, 2, 3, 4, 5), maxTriangles = 1)
        assertEquals(MeshSelfIntersectionStatus.INCOMPLETE, result.status)
        assertEquals(1, result.trianglesAnalyzed)
    }
}
