package com.devimpact.gamestudio.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorldRenderingPipelineTest {
    @Test fun spatialPartitionQueriesOnlyNearbyChunks() {
        val grid=WorldPartition3D<String>(10f)
        grid.insert(Vec3(1f,0f,1f),"near")
        grid.insert(Vec3(101f,0f,1f),"far")
        assertEquals(2,grid.chunkCount())
        assertEquals(listOf("near"),grid.query(Vec3(0f,0f,0f),12f).flatMap { it.items })
    }

    @Test fun distanceLodSwitchesActualModelIdentifiersAndCulls() {
        val lod=DistanceDetailSystem3D(10f,20f,30f,40f,1f)
        val models=DetailModelSet3D("hero","mid","low","card")
        assertEquals("hero",lod.select("tree",Vec3(2f,0f,0f),Vec3(),models).modelId)
        assertEquals("mid",lod.select("tree",Vec3(15f,0f,0f),Vec3(),models).modelId)
        assertEquals("low",lod.select("tree",Vec3(25f,0f,0f),Vec3(),models).modelId)
        assertEquals("card",lod.select("tree",Vec3(35f,0f,0f),Vec3(),models).modelId)
        assertNull(lod.select("tree",Vec3(60f,0f,0f),Vec3(),models).modelId)
    }

    @Test fun densityIsStableAndRejectsCulledInstances() {
        val density=InstanceDensityController3D(5L)
        val key=RenderChunkKey3D(1,0,2)
        assertEquals(density.accept("oak",key,DetailTier3D.LOW,3),density.accept("oak",key,DetailTier3D.LOW,3))
        assertTrue(!density.accept("oak",key,DetailTier3D.CULLED,0))
        assertTrue(!density.accept("oak",key,DetailTier3D.HIGH,4,4))
    }

    @Test fun postProcessProducesBoundedColorAndTemporalHistory() {
        val pipeline=CinematicPostProcess3D()
        val frame=HdrFrame3D(3,3,FloatArray(36){if(it%4==3)1f else .8f},FloatArray(9){18f},
            FloatArray(18){2f},FloatArray(9){1f})
        val settings=CinematicSettings3D(motionBlur=.5f,bloom=.4f,depthOfField=.2f,lightScattering=.2f)
        val first=pipeline.process(frame,settings)
        val second=pipeline.process(frame,settings)
        assertEquals(36,first.color.size)
        assertTrue(first.color.all { it in 0f..1f })
        assertTrue(second.color.all { it in 0f..1f })
    }

    @Test fun irradianceFieldStoresAndSamplesBouncedLight() {
        val field=IrradianceField3D(10f,.5f)
        field.bake(Vec3(),Vec3(2f,1f,.5f),Vec3(.5f,1f,1f))
        assertEquals(1,field.probeCount())
        val sample=field.sample(Vec3())
        assertTrue(sample.x>0f && sample.y>0f && sample.z>0f)
        field.clear()
        assertEquals(0,field.probeCount())
    }
}
