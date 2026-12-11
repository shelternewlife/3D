package com.devimpact.gamestudio.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AdvancedEffectsAndVoxelTerrainTest {
    @Test fun billboardsProduceCameraFacingQuadGeometry() {
        val system = ParticleEffectSystem3D(seed = 4L)
        system.emit(ParticleEffectKind.SMOKE, Vec3(1f, 2f, 3f), 2)
        val batch = ParticleBillboardBuilder3D.build(system.snapshot(), Vec3(1f,0f,0f), Vec3(0f,1f,0f))
        assertEquals(24, batch.positions.size)
        assertEquals(12, batch.indices.size)
        assertTrue(batch.colors.all { it.isFinite() })
    }

    @Test fun lightningIsConnectedRibbonGeometryWithBranches() {
        val mesh = LightningArcSystem3D(9L).generate(Vec3(), Vec3(0f,8f,0f), segments=12, branches=3)
        assertTrue(mesh.positions.size > 12 * 6 * 3)
        assertEquals(mesh.positions.size / 3, mesh.colors.size / 4)
        assertEquals(mesh.positions.size / 3, mesh.indices.size)
    }

    @Test fun voxelCavesAndTunnelRemoveInteriorAndExposeSurfaces() {
        val terrain = VoxelTerrain3D(16, 12, 16, 1f, Vec3(-8f,0f,-8f)).fill()
        val before = terrain.buildSurfaceMesh()
        terrain.carveTunnel(Vec3(-7f,5f,0f), Vec3(7f,5f,0f), 1.4f)
        val after = terrain.buildSurfaceMesh()
        assertTrue(terrain.voxelAt(8,5,8) == 0)
        assertTrue(after.indices.size > 0)
        assertTrue(after.indices.size > before.indices.size)
    }
}
