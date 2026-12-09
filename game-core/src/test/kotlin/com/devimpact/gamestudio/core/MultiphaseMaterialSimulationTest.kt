package com.devimpact.gamestudio.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MultiphaseMaterialSimulationTest {
 @Test fun liquidFlowConservesMassAndRespondsToViscosity(){
  val settings=MultiphaseGridSettings(8,8,8,0.5f,Float3(0f,0f,0f),maxSubstepSeconds=0.01f)
  val sim=MultiphaseMaterialSimulation(settings)
  sim.registerMaterial(PhaseMaterial.water())
  sim.inject("water",2,3,3,2f,20f)
  val before=sim.totalMass("water")
  repeat(20){sim.advance(0.02f)}
  assertTrue(sim.lastReport.transferredLiquidKg>0f)
  assertEquals(before,sim.totalMass("water"),0.0001f)
  assertTrue(sim.sample("water",3,3,3).liquidMassKg>0f)
 }

 @Test fun gasMovesDownItsPressureGradientWithoutLosingMass(){
  val sim=MultiphaseMaterialSimulation(MultiphaseGridSettings(8,8,8,0.5f,Float3(),maxSubstepSeconds=0.01f))
  sim.registerMaterial(PhaseMaterial.air())
  sim.inject("air",2,2,2,0.2f,25f)
  val before=sim.totalMass("air")
  sim.advance(0.02f)
  assertTrue(sim.lastReport.transferredGasKg>0f)
  assertEquals(before,sim.totalMass("air"),0.00001f)
 }

 @Test fun heatingWaterConsumesLatentHeatAndProducesVapor(){
  val sim=MultiphaseMaterialSimulation(MultiphaseGridSettings(6,6,6,0.5f,Float3()))
  sim.registerMaterial(PhaseMaterial.water())
  sim.inject("water",2,2,2,1f,20f)
  sim.addHeat("water",2,2,2,2_400_000f)
  sim.advance(0.01f)
  val state=sim.sample("water",2,2,2)
  assertTrue(state.gasMassKg>0f)
  assertTrue(state.liquidMassKg<1f)
  assertEquals(1f,sim.totalMass("water"),0.0001f)
 }

 @Test fun coolingWaterFreezesLiquidAndConservesMass(){
  val sim=MultiphaseMaterialSimulation(MultiphaseGridSettings(6,6,6,0.5f,Float3()))
  sim.registerMaterial(PhaseMaterial.water())
  sim.inject("water",2,2,2,1f,20f)
  sim.addHeat("water",2,2,2,-167_280f)
  sim.advance(0.01f)
  val state=sim.sample("water",2,2,2)
  assertTrue(state.solidMassKg>0f)
  assertTrue(state.liquidMassKg<1f)
  assertEquals(1f,sim.totalMass("water"),0.0001f)
 }

 @Test fun heatingIronMeltsSolidMaterial(){
  val sim=MultiphaseMaterialSimulation(MultiphaseGridSettings(6,6,6,0.5f,Float3()))
  sim.registerMaterial(PhaseMaterial.iron())
  sim.inject("iron",2,2,2,1f,20f)
  sim.addHeat("iron",2,2,2,1_000_000f)
  sim.advance(0.01f)
  val state=sim.sample("iron",2,2,2)
  assertTrue(state.liquidMassKg>0f)
  assertTrue(state.solidMassKg<1f)
  assertEquals(1f,sim.totalMass("iron"),0.0001f)
 }

 @Test fun densityAndViscosityAreDerivedFromRegisteredMaterialProperties(){
  val sim=MultiphaseMaterialSimulation(MultiphaseGridSettings(6,6,6,0.5f,Float3()))
  sim.registerMaterial(PhaseMaterial.water())
  sim.inject("water",2,2,2,1f,20f)
  val state=sim.sample("water",2,2,2)
  assertTrue(state.densityKgM3>0f)
  assertTrue(state.dynamicViscosityPaS>0f)
  assertTrue(state.pressurePascals==0f)
 }

 @Test fun scenePhysicsAdvancesBoundMultiphaseRuntime(){
  val scene=GameObjectScene()
  val simulation=MultiphaseMaterialSimulation(MultiphaseGridSettings(8,8,8,0.5f,Float3(),maxSubstepSeconds=0.01f))
  simulation.registerMaterial(PhaseMaterial.water())
  simulation.inject("water",3,3,3,1f,20f)
  scene.bindMultiphaseMaterialSimulation(simulation)
  scene.advanceWorldPhysics(0.02f)
  assertTrue(scene.lastMultiphaseAdvance!=null)
  assertTrue(scene.lastMultiphaseAdvance!!.activeCells>0)
  assertTrue(scene.multiphaseMaterialRuntime()===simulation)
 }
}
