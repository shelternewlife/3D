package com.devimpact.gamestudio.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClothSimulationTest {
    @Test
    fun fixedStepVerletMovesUnpinnedParticlesAndKeepsAttachmentBoundaryFixed() {
        val garment = GarmentModeling.build(GarmentPattern(kind = GarmentKind.SKIRT))
        val settings = ClothSimulationSettings(
            gravity = Float3(0f, -9.81f, 0f),
            wind = Float3(),
            damping = 1f,
            bodyCollision = false,
            floorCollision = false,
            iterations = 10
        )
        val state = ClothSimulation.createState(garment.mesh, settings)
        val pinnedBefore = state.pinnedVertices.associateWith { state.positions[it] }
        val freeIndex = state.positions.indices.filter { it !in state.pinnedVertices }.minBy { state.positions[it].y }
        val before = state.positions[freeIndex]
        val frame = ClothSimulation.step(garment.mesh, state, 1f / 60f, garment.pattern, settings)
        assertEquals(1, frame.simulatedSubsteps)
        assertTrue(frame.mesh.vertices[freeIndex].y < before.y)
        pinnedBefore.forEach { (index, point) -> assertEquals(point, frame.mesh.vertices[index]) }
        assertTrue(frame.maximumConstraintError.isFinite())
    }

    @Test
    fun fixedTimeStepAccumulatesPartialFrameTimeDeterministically() {
        val garment = GarmentModeling.build(GarmentPattern(kind = GarmentKind.SKIRT))
        val settings = ClothSimulationSettings(gravity = Float3(), wind = Float3(), bodyCollision = false, floorCollision = false)
        val state = ClothSimulation.createState(garment.mesh, settings)
        val first = ClothSimulation.step(garment.mesh, state, 1f / 120f, garment.pattern, settings)
        assertEquals(0, first.simulatedSubsteps)
        val second = ClothSimulation.step(garment.mesh, state, 1f / 120f, garment.pattern, settings)
        assertEquals(1, second.simulatedSubsteps)
    }

    @Test
    fun bodyCollisionPushesInnerClothParticlesOutsideThePatternBodyEnvelope() {
        val garment = GarmentModeling.build(GarmentPattern(kind = GarmentKind.TOP))
        val settings = ClothSimulationSettings(
            gravity = Float3(),
            wind = Float3(),
            bodyCollision = true,
            floorCollision = false,
            collisionRadius = 0.02f,
            iterations = 8
        )
        val state = ClothSimulation.createState(garment.mesh, settings)
        val frame = ClothSimulation.step(garment.mesh, state, 1f / 60f, garment.pattern, settings)
        assertTrue(frame.mesh.vertices.indices.any { frame.mesh.vertices[it] != garment.mesh.vertices[it] })
        assertTrue(frame.mesh.vertices.all { it.x.isFinite() && it.y.isFinite() && it.z.isFinite() })
    }

    @Test
    fun shirtSleevePanelsReceiveRealStitchConstraintsAndShellKeepsThickness() {
        val top = GarmentModeling.build(GarmentPattern(kind = GarmentKind.TOP))
        val state = ClothSimulation.createState(top.mesh, pattern = top.pattern)
        assertTrue(state.constraints.any { it.kind == 3 })
        assertTrue(state.constraints.any { it.kind == 4 })
        val skirt = GarmentModeling.build(GarmentPattern(kind = GarmentKind.SKIRT))
        val skirtState = ClothSimulation.createState(skirt.mesh, pattern = skirt.pattern)
        assertTrue(skirtState.constraints.none { it.kind == 3 })
        assertTrue(skirtState.constraints.any { it.kind == 4 })
    }

    @Test
    fun clothSettingsPersistWithGarmentSceneDocument() {
        val scene = GameObjectScene()
        val garment = scene.createGarment(GarmentPattern(kind = GarmentKind.TROUSERS))
        val settings = ClothSimulationSettings(wind = Float3(2f, 0f, 1f), bendStiffness = 0.4f, iterations = 12, selfCollision = true)
        scene.setClothSimulation(garment.id, ClothSimulationComponent(enabled = true, settings = settings))
        val restored = GameObjectScene(scene.document()).find(garment.id)!!
        assertEquals(true, restored.clothSimulation!!.enabled)
        assertEquals(settings, restored.clothSimulation!!.settings)
    }


    @Test
    fun actualCharacterTriangleColliderCanDriveClothContactResolution() {
        val garment = GarmentModeling.build(GarmentPattern(kind = GarmentKind.TOP))
        val collider = ClothSimulation.createBodyCollider(garment.mesh)
        assertTrue(collider.triangles.isNotEmpty())
        val settings = ClothSimulationSettings(
            gravity = Float3(),
            wind = Float3(),
            bodyCollision = true,
            floorCollision = false,
            collisionRadius = 0.012f,
            iterations = 3
        )
        val state = ClothSimulation.createState(garment.mesh, settings, garment.pattern)
        val frame = ClothSimulation.step(
            garment.mesh, state, 1f / 60f, garment.pattern, settings,
            shape = garment.shape, bodyCollider = collider
        )
        assertTrue(frame.mesh.vertices.all { it.x.isFinite() && it.y.isFinite() && it.z.isFinite() })
    }


    @Test
    fun compressionProducesTimeVaryingDynamicWrinkleOffsets() {
        val garment = GarmentModeling.build(GarmentPattern(kind = GarmentKind.SKIRT))
        val settings = ClothSimulationSettings(
            gravity = Float3(), wind = Float3(), bodyCollision = false, floorCollision = false,
            structuralStiffness = 0f, shearStiffness = 0f, bendStiffness = 0f,
            wrinkleIntensity = 1f, wrinkleFrequency = 28f, wrinkleStiffness = 1f, iterations = 1
        )
        val state = ClothSimulation.createState(garment.mesh, settings, garment.pattern)
        val compressed = state.constraints.first { constraint ->
            constraint.kind == 0 && constraint.a !in state.pinnedVertices && constraint.b !in state.pinnedVertices
        }
        val a = state.positions[compressed.a]
        val b = state.positions[compressed.b]
        state.positions[compressed.b] = Float3(
            a.x + (b.x - a.x) * 0.45f,
            a.y + (b.y - a.y) * 0.45f,
            a.z + (b.z - a.z) * 0.45f
        )
        state.previous[compressed.b] = state.positions[compressed.b]
        repeat(4) {
            ClothSimulation.step(garment.mesh, state, 1f / 60f, garment.pattern, settings)
        }
        assertTrue(state.wrinkleOffsets.any { kotlin.math.abs(it) > 0.000001f })
        assertTrue(state.elapsedSimulationTime >= 4f / 60f)
    }

    @Test
    fun changingGarmentGeometryInvalidatesTheExistingClothState() {
        val garment = GarmentModeling.build(GarmentPattern(kind = GarmentKind.SKIRT))
        val state = ClothSimulation.createState(garment.mesh)
        val reshaped = GarmentModeling.reshape(garment.pattern, GarmentShape(hemFlare = 0.4f)).mesh
        val failure = runCatching {
            ClothSimulation.step(reshaped, state, 1f / 60f, garment.pattern)
        }.exceptionOrNull()
        assertNotEquals(null, failure)
    }
}
