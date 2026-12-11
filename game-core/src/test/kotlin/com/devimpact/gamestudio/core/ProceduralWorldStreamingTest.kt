package com.devimpact.gamestudio.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ProceduralWorldStreamingTest {
 @Test fun regionGenerationIsDeterministicAndCreatesWorldContent() {
  val g=ProceduralWorldGenerator3D(1234L,64f,16,8)
  val a=g.generate(WorldRegionKey3D(1,-2)); val b=g.generate(WorldRegionKey3D(1,-2))
  assertEquals(a.generatedSeed,b.generatedSeed)
  assertTrue(a.terrain.buildMesh().positions.contentEquals(b.terrain.buildMesh().positions))
  assertTrue(a.map.any { it.biome==WorldBiome3D.HIGHLANDS || it.biome==WorldBiome3D.SNOW })
  assertTrue(a.vegetation.isNotEmpty()); assertTrue(a.buildings.isNotEmpty())
  assertTrue(a.caveVolume.buildSurfaceMesh().indices.isNotEmpty()); assertTrue(a.buildingMesh.indices.isNotEmpty())
 }
 @Test fun streamingLoadsNearbyAndUnloadsDistantRegions() {
  val s=WorldRegionStreaming3D(ProceduralWorldGenerator3D(77L,64f,8,8),9,64L*1024L*1024L)
  s.update(Vec3(0f,0f,0f),1,1)
  assertEquals(9,s.loadedCount()); val before=s.totalGenerated
  s.update(Vec3(640f,0f,640f),1,1)
  assertEquals(9,s.loadedCount()); assertTrue(s.totalGenerated>before); assertTrue(s.totalUnloaded>=9)
 }
 @Test fun proximityAndUnloadReleaseResidentMemory() {
  val s=WorldRegionStreaming3D(ProceduralWorldGenerator3D(91L,64f,8,8),9,64L*1024L*1024L)
  s.update(Vec3(),1,1,20f)
  assertTrue(s.activeVegetation(Vec3(),100f).all { it.position.x in -100f..100f && it.position.z in -100f..100f })
  assertTrue(s.residentMemoryBytes>0L); s.unloadAll()
  assertEquals(0,s.loadedCount()); assertEquals(0L,s.residentMemoryBytes)
 }
}
