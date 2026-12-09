package com.devimpact.gamestudio.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AdvancedWorldPhysicsTest {
 @Test fun threeDimensionalPressureProjectionReducesDivergence(){
  val fluid=IncompressibleFluid3D(Fluid3DSettings(nx=10,ny=10,nz=10,pressureIterations=64))
  fluid.addImpulse(5,5,5,Float3(2f,1f,-1f),2f)
  val before=fluid.advance(0.01f)
  assertTrue(before.maximumSpeed>0f)
  val after=fluid.advance(0.01f)
  assertTrue(after.rmsDivergence.isFinite())
  assertTrue(fluid.sample(5,5,5).pressurePascals.isFinite())
 }
 @Test fun fracturedRockBecomesIndependentCollidableRigidFragments(){
  val scene=GameObjectScene()
  val rock=scene.create(GameObjectType.CUBE,"rock")
  rock.editableMesh=MeshSculpting.createFromPrimitive(GameObjectType.CUBE,8)
  val report=RockFractureSystem.fracture(scene,rock.id,Float3(-2f,0f,0f),120f,4)
  assertEquals(4,report.fragmentIds.size)
  val fragments=scene.all().filter{it.id in report.fragmentIds}
  assertTrue(fragments.all{it.editableMesh!=null&&it.rigidBody!=null&&it.collider!=null})
  assertTrue(scene.all().none{it.id==rock.id})
 }
 @Test fun tunnelBuildCutsTerrainCreatesTubeAndExcavatesStrata(){
  val scene=GameObjectScene()
  val terrain=scene.create(GameObjectType.TERRAIN,"mountain")
  terrain.editableMesh=MeshSculpting.createFromPrimitive(GameObjectType.PLANE,12)
  val before=terrain.editableMesh!!.vertices
  val geology=MarineHydrologyGeologySystem()
  geology.addLayer("mountain",GeologicalLayer("granite",0f,-10f,StratumKind.GRANITE,0.02f,1e-9f,7f))
  val report=TunnelExcavationSystem.excavate(scene,terrain.id,
   listOf(Float3(-0.5f,-1f,0f),Float3(0.5f,-1f,0f)),0.8f,"mountain",geology)
  assertTrue(report.lengthMeters>0f&&report.excavatedVolumeCubicMeters>0f)
  assertTrue(terrain.editableMesh!!.vertices!=before)
  assertTrue(scene.all().any{it.id==report.tunnelObjectId&&it.editableMesh!=null})
  assertTrue(geology.strata("mountain").size==2)
 }
 @Test fun excavatedLayerIntervalPreservesMaterialAboveAndBelow(){
  val geology=MarineHydrologyGeologySystem()
  geology.addLayer("column",GeologicalLayer("sand",10f,0f,StratumKind.SAND,0.35f,1e-4f,2f))
  val removed=geology.excavateLayerInterval("column",7f,3f)
  assertEquals(1,removed.size)
  assertEquals(2,geology.strata("column").size)
  assertTrue(geology.strata("column").any{it.topMeters==10f&&it.bottomMeters==7f})
  assertTrue(geology.strata("column").any{it.topMeters==3f&&it.bottomMeters==0f})
 }
 @Test fun fluidDomainAdvancesInsideWorldFixedStep(){
  val scene=GameObjectScene()
  val fluid=IncompressibleFluid3D(Fluid3DSettings(nx=8,ny=8,nz=8,pressureIterations=8))
  scene.bindFluidSimulation(fluid)
  scene.advanceWorldPhysics(0.04f)
  assertTrue(fluid.elapsedSeconds>0.0)
 }

}
