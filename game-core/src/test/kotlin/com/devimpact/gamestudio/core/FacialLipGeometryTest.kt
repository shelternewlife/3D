package com.devimpact.gamestudio.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class FacialLipGeometryTest {
    @Test
    fun proceduralCharacterUsesStructuredUpperAndLowerLipSurface() {
        val model = ProceduralCharacterGenerator.create()
        val lips = model.primitives.single { it.name == "lips" }
        val report = FacialLipGeometry.validate(lips)

        assertTrue(report.isValid, "Invalid lip topology: $report")
        assertTrue(report.vertexCount > 100)
        assertTrue(report.triangleCount > 100)
        assertTrue(report.quadCount > 100)
        assertEquals(
            setOf(
                "oral-opening-boundary",
                "outer-lip-boundary",
                "upper-vermilion-border",
                "lower-vermilion-border",
                "upper-lip-support",
                "lower-lip-support"
            ),
            lips.quadFeatureLoops.keys
        )
    }

    @Test
    fun innerAndOuterLipBoundariesAreClosedEdgesInTheIndexedSurface() {
        val lips = ProceduralCharacterGenerator.create().primitives.single { it.name == "lips" }
        val edgeCounts = linkedMapOf<Pair<Int, Int>, Int>()
        lips.indices.toList().chunked(3).forEach { triangle ->
            assertEquals(3, triangle.size)
            triangle.indices.forEach { index ->
                val a = triangle[index]
                val b = triangle[(index + 1) % 3]
                val edge = if (a < b) a to b else b to a
                edgeCounts[edge] = (edgeCounts[edge] ?: 0) + 1
            }
        }
        listOf("oral-opening-boundary", "outer-lip-boundary").forEach { name ->
            val loop = lips.quadFeatureLoops.getValue(name)
            assertTrue(loop.size >= 3)
            assertEquals(loop.size, loop.distinct().size, "$name contains duplicate vertices")
            loop.indices.forEach { index ->
                val a = loop[index]
                val b = loop[(index + 1) % loop.size]
                val edge = if (a < b) a to b else b to a
                assertEquals(1, edgeCounts[edge], "$name edge is not a boundary edge")
            }
        }
    }

    @Test
    fun lipRebuildIsDeterministicAndDoesNotRetainOldSphereVertices() {
        val source = ProceduralCharacterGenerator.create().primitives.single { it.name == "lips" }
        val (first, firstReport) = FacialLipGeometry.rebuild(source)
        val (second, secondReport) = FacialLipGeometry.rebuild(source)

        assertTrue(firstReport.isValid)
        assertEquals(firstReport, secondReport)
        assertEquals(first.indices.toList(), second.indices.toList())
        assertEquals(first.quadFeatureLoops, second.quadFeatureLoops)
        assertEquals(first.vertices.map { it.position }, second.vertices.map { it.position })
        assertNotEquals(source.vertices.size, first.vertices.size)
        assertFalse(first.quadFaces.any { face -> face.any { it !in first.vertices.indices } })
    }
}
