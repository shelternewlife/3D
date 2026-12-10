package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class TerrainAndParticleEffectsTest {
    @Test fun terrainGenerationSculptingAndMaterialPaintingChangeRealMeshData() {
        val terrain = Terrain3D(40f, 40f, 24, 24).generate(seed = 7L, amplitude = 4f)
        val before = terrain.buildMesh()
        terrain.sculpt(0f, 0f, 8f, 2f, TerrainSculptMode.RAISE_LOWER)
        val raised = terrain.buildMesh()
        assertNotEquals(before.positions.toList(), raised.positions.toList())
        terrain.paintMaterial(0f, 0f, 9f, TerrainMaterialLayer.ROCK, 0.9f)
        val weights = terrain.materialWeightsAt(12, 12)
        assertTrue(weights[TerrainMaterialLayer.ROCK.ordinal] > weights[TerrainMaterialLayer.GRASS.ordinal])
        assertEquals(1f, weights.sum(), 0.0001f)
        assertEquals(24 * 24 * 6, raised.indices.size)
    }

    @Test fun terrainHeightSamplingTracksEditedSurface() {
        val terrain = Terrain3D(20f, 20f, 20, 20)
        val initial = terrain.heightAt(0f, 0f)
        terrain.sculpt(0f, 0f, 4f, 3f, TerrainSculptMode.RAISE_LOWER)
        assertTrue(terrain.heightAt(0f, 0f) > initial)
    }

    @Test fun particlePresetsMoveExpireAndSupportContinuousEmitters() {
        val effects = ParticleEffectSystem3D(capacity = 2000, seed = 3L)
        assertEquals(80, effects.emit(ParticleEffectKind.EXPLOSION, Vec3(), 80))
        val initial = effects.snapshot()
        assertTrue(initial.any { it.color.x > 0.8f && it.velocity.y > 0f })
        val moved = effects.update(0.04f)
        assertTrue(moved.first().position != initial.first().position)
        effects.clear()
        effects.startEmitter(ContinuousParticleEmitter3D("rain", ParticleEffectKind.RAIN, Vec3(0f, 10f, 0f), 120f))
        assertTrue(effects.update(0.05f).isNotEmpty())
        repeat(30) { effects.update(0.05f) }
        assertTrue(effects.snapshot().all { it.ageSeconds < it.lifetimeSeconds })
    }
}
