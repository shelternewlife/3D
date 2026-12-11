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
    fun bindBasedLipControlsMoveIndependentRegionsWithoutChangingTopology() {
        val bind = ProceduralCharacterGenerator.create().primitives.single { it.name == "lips" }
        val (upperMoved, upperReport) = FacialLipGeometry.deform(
            bind, LipGeometryControls(upperRaise = 0.8f, cupidBow = 0.4f)
        )
        val (lowerMoved, lowerReport) = FacialLipGeometry.deform(
            bind, LipGeometryControls(lowerRaise = 0.8f, lowerThickness = 0.5f)
        )

        assertTrue(upperReport.topologyPreserved && upperReport.validation.isValid)
        assertTrue(lowerReport.topologyPreserved && lowerReport.validation.isValid)
        assertTrue(upperReport.affectedVertexCount > 0)
        assertTrue(lowerReport.affectedVertexCount > 0)
        assertTrue(upperReport.contactConstraintSatisfied)
        assertTrue(lowerReport.contactConstraintSatisfied)
        assertTrue(upperReport.testedContactSamples > 0)
        assertTrue(lowerReport.minimumGap >= 0f)
        assertNotEquals(
            upperMoved.vertices.map { it.position },
            lowerMoved.vertices.map { it.position }
        )
        assertEquals(bind.indices.toList(), upperMoved.indices.toList())
        assertEquals(bind.quadFeatureLoops, upperMoved.quadFeatureLoops)
        assertEquals(bind.quadFaces, lowerMoved.quadFaces)
    }

    @Test
    fun extremeLipCompressionCannotInvertTheUpperAndLowerInnerMargins() {
        val bind = ProceduralCharacterGenerator.create().primitives.single { it.name == "lips" }
        val (posed, report) = FacialLipGeometry.deform(
            bind,
            LipGeometryControls(
                upperThickness = 1f,
                lowerThickness = -1f,
                compression = 1f,
                pucker = 1f,
                protrusion = 1f
            )
        )
        assertTrue(report.contactConstraintSatisfied)
        assertTrue(report.correctedContactSamples > 0)
        assertTrue(report.minimumGap >= 0f)
        assertTrue(FacialLipGeometry.validate(posed).isValid)
    }

    @Test
    fun facialVisemeMorphsDeformTheStructuredLipPrimitive() {
        val bind = ProceduralCharacterGenerator.create()
        val before = bind.primitives.single { it.name == "lips" }
        val posed = FacialPerformanceEngine.apply(
            bind,
            FacialPerformanceFrame(viseme = FacialViseme.OH, visemeWeight = 1f)
        )
        val after = posed.primitives.single { it.name == "lips" }

        assertTrue(before.vertices.indices.any {
            before.vertices[it].position != after.vertices[it].position
        }, "Viseme did not deform the generated lip surface.")
        assertEquals(before.indices.toList(), after.indices.toList())
        assertEquals(before.quadFaces, after.quadFaces)
        assertEquals(before.quadFeatureLoops, after.quadFeatureLoops)
    }

    @Test
    fun lipControlEvaluationAlwaysStartsFromBindGeometry() {
        val bind = ProceduralCharacterGenerator.create().primitives.single { it.name == "lips" }
        val controls = LipGeometryControls(pucker = 0.75f, protrusion = 0.5f, stretch = 0.25f)
        val first = FacialLipGeometry.deform(bind, controls).first
        val second = FacialLipGeometry.deform(bind, controls).first
        val reset = FacialLipGeometry.deform(bind, LipGeometryControls()).first

        assertEquals(first.vertices.map { it.position }, second.vertices.map { it.position })
        assertEquals(bind.vertices.map { it.position }, reset.vertices.map { it.position })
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
