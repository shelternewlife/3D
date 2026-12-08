package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class HairSimulationRuntimeTest {
    private fun groom(): HairGroomComponent {
        val guide = HairGroomGuide(0f,1.78f,0f,0f,0f,1f,0.28f,id="guide-a")
        return HairGroomComponent(
            settings = HairGroomSettings(density=24,length=0.28f),
            guides = listOf(guide)
        )
    }

    @Test fun rootsStayPinnedAndGravityMovesTheFreeParticles() {
        val runtime = HairSimulationRuntime(groom(), dynamicsSettings = HairDynamicsSettings(
            wind=Vec3(), gravity=9.81f, airDamping=0.8f, solverIterations=8
        ))
        val before = runtime.state.strands.getValue("guide-a").positions
        repeat(20) { runtime.update(1f/60f) }
        val after = runtime.state.strands.getValue("guide-a").positions
        assertEquals(Vec3(0f,1.78f,0f), after.first())
        assertTrue(after.last().y < before.last().y)
    }

    @Test fun gravityDirectionAndHeadInertiaAreRuntimeInputs() {
        val runtime = HairSimulationRuntime(groom(), dynamicsSettings = HairDynamicsSettings(
            wind=Vec3(), gravityDirection=Vec3(1f,0f,0f)
        ))
        val frame = runtime.update(1f/60f, HairHeadKinematics(
            linearAcceleration=Vec3(12f,0f,0f),
            angularVelocity=Vec3(0f,2f,0f)
        ))
        assertTrue(frame.simulation.elapsedSeconds > 0f)
        assertTrue(frame.simulation.strands.getValue("guide-a").positions.all {
            it.x.isFinite() && it.y.isFinite() && it.z.isFinite()
        })
    }

    @Test fun runtimeBuildsRenderableGeometryAndPacksGpuUploadBuffers() {
        val runtime = HairSimulationRuntime(groom())
        runtime.update(1f/60f)
        val geometry = runtime.buildRenderGeometry(2f)
        assertEquals(HairRenderMode.FULL_STRANDS, geometry.mode)
        assertNotNull(geometry.primitive)
        assertTrue(geometry.primitive!!.vertices.isNotEmpty())
        val upload = runtime.gpuUploadFrame()
        assertEquals(listOf("guide-a"), upload.guideIds)
        assertEquals(7, upload.pointCounts.single())
        assertEquals(21, upload.positions.size)
        assertEquals(upload.positions.size, upload.previousPositions.size)
    }

    @Test fun bodySurfaceCollisionIsFedThroughRuntimeBackend() {
        val runtime = HairSimulationRuntime(groom(), dynamicsSettings = HairDynamicsSettings(wind=Vec3()))
        val surface = listOf(
            HairCollisionTriangle(Vec3(-1f,1.7f,0.01f),Vec3(1f,1.7f,0.01f),Vec3(0f,2.5f,0.01f))
        )
        val frame = runtime.update(1f/60f, collisionSurface=surface)
        assertTrue(frame.simulation.strands.containsKey("guide-a"))
    }

    @Test fun groomVisibilityAndEnableFlagPauseSimulation() {
        val runtime = HairSimulationRuntime(groom())
        runtime.update(1f/30f)
        val elapsed = runtime.state.elapsedSeconds
        runtime.updateGroom(runtime.groom.copy(visible=false))
        runtime.update(1f/30f)
        assertEquals(elapsed,runtime.state.elapsedSeconds,0f)
    }
}
