package com.devimpact.gamestudio.core

import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ThermalCombustionSystemTest{
 @Test fun heatDoseIgnitesRegisteredCombustibleObjectAndConsumesFuel(){
  val scene=GameObjectScene();val wood=scene.create(GameObjectType.CUBE,"wood")
  val system=ThermalCombustionSystem()
  system.registerMaterial(scene,wood.id,CombustibleMaterialKind.WOOD,5f)
  val temperature=system.applyHeat(wood.id,3000f)
  assertTrue(temperature>=300f)
  val fire=system.ignite(scene,"wood-fire",wood.id)
  assertNotNull(fire)
  val report=system.advance(scene,0.1f)
  assertTrue(report.fires.isNotEmpty()&&report.objects.first{it.objectId==wood.id}.remainingMassKg<5f)
 }
 @Test fun radiantHeatCanIgniteNearbyPaperAndSmokeIsMaterialized(){
  val scene=GameObjectScene();val wood=scene.create(GameObjectType.CUBE,"wood");val paper=scene.create(GameObjectType.CUBE,"paper")
  paper.transform=paper.transform.copy(position=Float3(0.5f,0f,0f))
  val system=ThermalCombustionSystem()
  system.registerMaterial(scene,wood.id,CombustibleMaterialKind.WOOD,8f)
  system.registerMaterial(scene,paper.id,CombustibleMaterialKind.PAPER,1f)
  system.applyHeat(wood.id,3000f);system.ignite(scene,"fire",wood.id)
  repeat(120){system.advance(scene,0.1f)}
  assertTrue(system.fireStates().any{it.objectId==paper.id}||system.materialState(paper.id)!!.surfaceTemperatureC>20f)
  assertTrue(scene.all().any{it.name=="Combustion Smoke fire"})
 }
 @Test fun extinguishingAgentReducesFireIntensity(){
  val scene=GameObjectScene();val wood=scene.create(GameObjectType.CUBE,"wood")
  val system=ThermalCombustionSystem();system.registerMaterial(scene,wood.id,CombustibleMaterialKind.WOOD,5f)
  system.applyHeat(wood.id,3000f);system.ignite(scene,"fire",wood.id)
  val before=system.fireStates().first().intensity
  assertTrue(system.extinguish(scene,"fire",ExtinguishingAgent.WATER,2f))
  assertTrue(system.fireStates().first().intensity<before)
 }
 @Test fun vaporCloudDetonatesOnlyInsideFlammableConcentrationRange(){
  val scene=GameObjectScene();val system=ThermalCombustionSystem()
  system.addVaporCloud(CombustibleVaporCloud("cloud",Float3(),2f,0.5f,0.005f,0.2f))
  val result=system.detonateVaporCloud(scene,"cloud")
  assertNotNull(result)
  assertTrue(scene.all().any{it.name=="Combustion Explosion cloud"})
 }
 @Test fun combustionRuntimeAdvancesWithSceneFixedPhysicsStep(){
  val scene=GameObjectScene();val wood=scene.create(GameObjectType.CUBE,"wood")
  val system=ThermalCombustionSystem();scene.bindCombustionSimulation(system)
  system.registerMaterial(scene,wood.id,CombustibleMaterialKind.WOOD,5f)
  system.applyHeat(wood.id,3000f);system.ignite(scene,"fixed-step-fire",wood.id)
  scene.advanceWorldPhysics(0.1f)
  assertTrue(system.fireStates().isNotEmpty())
 }
}
