package com.devimpact.gamestudio.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MarineHydrologyGeologySystemTest {
 @Test fun tideAndWavesAffectWaterSurface(){
  val s=MarineHydrologyGeologySystem();s.registerCell(HydroCell("sea",Float3(),100f,0f,1f))
  s.setTide(1f,100f);s.registerWave("swell",0f,0f,0.5f,8f,1f);s.advance(10f)
  assertTrue(s.sample("sea").surfaceElevationMeters>0f)
 }
 @Test fun riverAndWaterfallAddDownstreamDischarge(){
  val s=MarineHydrologyGeologySystem();s.registerCell(HydroCell("up",Float3(0f,1f,0f),100f,1f,1f))
  s.registerCell(HydroCell("down",Float3(0f,0f,5f),100f,0f))
  val l=WaterLink("up","down",5f,2f);s.connect(l);s.registerRiver(l,0.5f);s.registerWaterfall(l,3f,0.2f)
  val before=s.sample("down").surfaceElevationMeters;s.advance(2f)
  assertTrue(s.sample("down").surfaceElevationMeters>before)
 }
 @Test fun geologyCataloguesPreserveRockMineralAndLayerData(){
  val s=MarineHydrologyGeologySystem();s.registerRock(RockDeposit("g",Float3(),4f,RockKind.GRANITE,6.5f,2700f,0.02f))
  s.registerMineral(MineralDeposit("q",Float3(),2f,MineralKind.QUARTZ,0.8f,1200f,RockKind.GRANITE))
  s.addLayer("c",GeologicalLayer("top",10f,8f,StratumKind.TOPSOIL,0.4f,1e-4f,1f))
  s.addLayer("c",GeologicalLayer("base",8f,0f,StratumKind.GRANITE,0.02f,1e-9f,7f))
  assertEquals(1,s.rocks().size);assertEquals(1,s.minerals().size);assertEquals(2,s.strata("c").size)
 }
 @Test fun cleanupRemovesRealPollutionAndWasteMass(){
  val s=MarineHydrologyGeologySystem();val h=PollutionFireDisasterSystem()
  h.addPollution("oil",PollutionKind.WATER,Float3(),5f,20f)
  h.addWasteDeposit(WasteDeposit("plastic",Float3(),2f,10f,WasteMaterial.PLASTIC))
  val r=s.cleanupEnvironment(h,Float3(),5f,5f,4f)
  assertEquals(5f,r.removedPollution);assertEquals(4f,r.removedWasteKg)
 }
}
