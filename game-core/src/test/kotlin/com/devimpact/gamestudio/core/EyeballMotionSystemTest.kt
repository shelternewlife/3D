package com.devimpact.gamestudio.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class EyeballMotionSystemTest {
    @Test
    fun generatedCharacterContainsIndependentEyePrimitives() {
        val model = ProceduralCharacterGenerator.create()
        val names = model.primitives.map { it.name }.toSet()
        listOf(
            "eye-white-left", "iris-left", "pupil-left",
            "eye-white-right", "iris-right", "pupil-right"
        ).forEach { assertTrue(it in names, "Missing independent eye primitive: $it") }
        assertEquals(6, model.primitives.count { it.name in setOf(
            "eye-white-left", "iris-left", "pupil-left",
            "eye-white-right", "iris-right", "pupil-right"
        ) })
    }

    @Test
    fun gazeRotatesOneEyeballAroundItsOwnCenterWithoutMovingTheOther() {
        val model = ProceduralCharacterGenerator.create()
        val leftBefore = model.primitives.first { it.name == "eye-white-left" }
        val rightBefore = model.primitives.first { it.name == "eye-white-right" }
        val leftCenterBefore = center(leftBefore)
        val rightPositionsBefore = rightBefore.vertices.map { it.position }

        val (moved, report) = EyeballMotionSystem.apply(
            model,
            EyeMotionControls(yawLeftDegrees = 18f, pitchLeftDegrees = -8f)
        )
        val leftAfter = moved.primitives.first { it.name == "eye-white-left" }
        val rightAfter = moved.primitives.first { it.name == "eye-white-right" }

        assertTrue(report.movedLeftVertices > 0)
        assertEquals(0, report.movedRightVertices)
        assertEquals(rightPositionsBefore, rightAfter.vertices.map { it.position })
        assertNotEquals(leftBefore.vertices.map { it.position }, leftAfter.vertices.map { it.position })
        val leftCenterAfter = center(leftAfter)
        assertTrue(distance(leftCenterBefore, leftCenterAfter) < 0.00001f)
    }

    @Test
    fun blinkProducesLocalizedSkinSurfaceMovementAndPreservesTopology() {
        val model = ProceduralCharacterGenerator.create()
        val skinBefore = model.primitives.first { it.name == "skin" }
        val (moved, report) = EyeballMotionSystem.apply(
            model,
            EyeMotionControls(blinkLeft = 1f, blinkRight = 0.35f)
        )
        val skinAfter = moved.primitives.first { it.name == "skin" }

        assertTrue(report.movedEyelidVertices > 0)
        assertEquals(skinBefore.vertices.size, skinAfter.vertices.size)
        assertTrue(skinAfter.indices.contentEquals(skinBefore.indices))
        assertTrue(skinAfter.vertices.indices.any {
            skinAfter.vertices[it].position != skinBefore.vertices[it].position
        })
    }

    @Test
    fun generatedUpperAndLowerLidsRemainOutsideTheEyeballDuringFullBlink() {
        val model = ProceduralCharacterGenerator.create()
        val lids = model.primitives.filter { it.name.startsWith("eyelid-") }
        assertEquals(4, lids.size)
        lids.forEach { assertTrue(it.indices.isNotEmpty() && it.vertices.size >= 40) }

        val (closed, report) = EyeballMotionSystem.apply(
            model,
            EyeMotionControls(blinkLeft = 1f, blinkRight = 1f)
        )
        assertEquals(4, closed.primitives.count { it.name.startsWith("eyelid-") })
        assertTrue(report.eyelidPrimitiveCount > 0)
        assertTrue(report.minimumLidClearance >= 1.014f, "Lid penetrated the eyeball: ${report.minimumLidClearance}")
        assertTrue(report.testedLidVertices > 0)
        assertTrue(report.correctedLidVertices > 0)
        assertTrue(report.contactConstraintSatisfied)
        assertEquals(0, report.invalidEyeTriangles)
        assertTrue(report.minimumSurfaceClearance >= 0.00079f)
        assertTrue(closed.primitives.filter { it.name.startsWith("eyelid-") }.all { primitive ->
            primitive.indices.all { it in primitive.vertices.indices }
        })
    }

    @Test
    fun independentLidGeometryRespondsToOneSidedBlink() {
        val model = ProceduralCharacterGenerator.create()
        val leftBefore = model.primitives.filter { it.name.endsWith("-left") && it.name.startsWith("eyelid-") }
        val rightBefore = model.primitives.filter { it.name.endsWith("-right") && it.name.startsWith("eyelid-") }
        val (moved, _) = EyeballMotionSystem.apply(model, EyeMotionControls(blinkLeft = 1f))
        val leftAfter = moved.primitives.filter { it.name.endsWith("-left") && it.name.startsWith("eyelid-") }
        val rightAfter = moved.primitives.filter { it.name.endsWith("-right") && it.name.startsWith("eyelid-") }
        assertTrue(leftBefore.zip(leftAfter).any { (a, b) ->
            a.vertices.map { it.position } != b.vertices.map { it.position }
        })
        assertEquals(
            rightBefore.flatMap { it.vertices }.map { it.position },
            rightAfter.flatMap { it.vertices }.map { it.position }
        )
    }

    @Test
    fun eyelidContactUsesRotatedEyeSurfaceDuringAsymmetricGazeAndBlink() {
        val model = ProceduralCharacterGenerator.create()
        val (posed, report) = EyeballMotionSystem.apply(
            model,
            EyeMotionControls(
                yawLeftDegrees = 22f,
                pitchLeftDegrees = -14f,
                yawRightDegrees = -17f,
                pitchRightDegrees = 11f,
                blinkLeft = 0.72f,
                blinkRight = 0.28f
            )
        )
        assertTrue(posed.primitives.filter { it.name.startsWith("eyelid-") }.isNotEmpty())
        assertTrue(report.testedLidVertices > 0)
        assertTrue(report.contactConstraintSatisfied)
        assertEquals(0, report.invalidEyeTriangles)
        assertTrue(report.minimumSurfaceClearance >= 0.00079f)
    }

    @Test
    fun invalidEyeMotionControlsAreRejected() {
        kotlin.test.assertFailsWith<IllegalArgumentException> {
            EyeMotionControls(yawLeftDegrees = Float.NaN)
        }
        kotlin.test.assertFailsWith<IllegalArgumentException> {
            EyeMotionControls(blinkRight = 1.1f)
        }
    }

    private fun center(primitive: GltfPrimitive): Vec3 {
        val points = primitive.vertices.map { it.position }
        return Vec3(
            (points.minOf { it.x } + points.maxOf { it.x }) * 0.5f,
            (points.minOf { it.y } + points.maxOf { it.y }) * 0.5f,
            (points.minOf { it.z } + points.maxOf { it.z }) * 0.5f
        )
    }

    private fun distance(a: Vec3, b: Vec3): Float {
        val x = a.x - b.x
        val y = a.y - b.y
        val z = a.z - b.z
        return kotlin.math.sqrt(x * x + y * y + z * z)
    }
}
