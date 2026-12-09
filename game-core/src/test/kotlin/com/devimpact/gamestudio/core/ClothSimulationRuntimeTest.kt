package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class ClothSimulationRuntimeTest {
    @Test fun sceneAdvancesEnabledGarmentAndPublishesDeformedEditableMesh() {
        val scene = GameObjectScene()
        val garment = scene.createGarment(GarmentPattern(kind = GarmentKind.SKIRT))
        val bindMesh = garment.editableMesh!!
        val settings = ClothSimulationSettings(
            gravity = Float3(0f,-9.81f,0f), wind = Float3(),
            bodyCollision = false, floorCollision = false, damping = 1f
        )
        scene.setClothSimulation(garment.id, ClothSimulationComponent(enabled = true, settings = settings))
        val frames = scene.advanceClothSimulations(1f/60f)
        val frame = frames[garment.id] ?: error("Enabled garment was not advanced.")
        assertEquals(1, frame.simulatedSubsteps)
        assertTrue(frame.mesh.vertices.indices.any { frame.mesh.vertices[it] != bindMesh.vertices[it] })
        assertEquals(frame.mesh, scene.find(garment.id)!!.editableMesh)
    }

    @Test fun simulatedRenderGeometryDoesNotReplacePersistedSkinningBindMesh() {
        val scene = GameObjectScene()
        val garment = scene.createGarment(GarmentPattern(kind = GarmentKind.SKIRT))
        val bindMesh = garment.editableMesh!!
        scene.setClothSimulation(garment.id, ClothSimulationComponent(
            enabled = true,
            settings = ClothSimulationSettings(wind=Float3(),bodyCollision=false,floorCollision=false)
        ))
        scene.advanceClothSimulations(1f/60f)
        assertNotEquals(bindMesh, scene.find(garment.id)!!.editableMesh)
        assertEquals(bindMesh, scene.document().objects.single { it.id == garment.id }.editableMesh)
    }

    @Test fun disabledGarmentDoesNotAdvanceOrPublishAFrame() {
        val scene = GameObjectScene()
        val garment = scene.createGarment(GarmentPattern(kind = GarmentKind.TROUSERS))
        scene.setClothSimulation(garment.id, ClothSimulationComponent(enabled = false))
        assertTrue(scene.advanceClothSimulations(1f/30f).isEmpty())
    }

    @Test fun actualBodyColliderIsConvertedIntoGarmentLocalSpace() {
        val body = GarmentModeling.build(GarmentPattern(kind = GarmentKind.TOP)).mesh
        val collider = ClothSimulationRuntime.bodyColliderInGarmentSpace(
            body,
            ObjectTransform(position=Float3(2f,1f,-1f),rotationDegrees=Float3(0f,30f,0f)),
            ObjectTransform(position=Float3(1f,0.5f,-1f),rotationDegrees=Float3(0f,30f,0f))
        )
        assertTrue(collider.triangles.isNotEmpty())
        assertEquals(ClothSimulation.createBodyCollider(body).triangles.size, collider.triangles.size)
    }

    @Test fun runtimeRetainsClothVelocityAcrossSkinningPoseUpdates() {
        val garment = GarmentModeling.build(GarmentPattern(kind = GarmentKind.SKIRT))
        val runtime = ClothSimulationRuntime(garment.mesh,garment.pattern,garment.shape,
            ClothSimulationSettings(wind=Float3(),bodyCollision=false,floorCollision=false))
        val posed = garment.mesh.copy(vertices=garment.mesh.vertices.map { p ->
            Float3(p.x+0.12f,p.y+0.03f,p.z)
        })
        runtime.advance(1f/60f,posedGarment=posed)
        assertEquals(1f/60f,runtime.state.elapsedSimulationTime,0.0001f)
        assertEquals(posed.vertices.first().x, runtime.state.previousSkinningPose.first().x,0.0001f)
    }

    @Test fun rigAnimationFrameAutomaticallyAdvancesEnabledClothing() {
        val scene = GameObjectScene()
        val garment = scene.createGarment(GarmentPattern(kind = GarmentKind.SKIRT))
        val bindMesh = garment.editableMesh!!
        scene.setClothSimulation(garment.id, ClothSimulationComponent(
            enabled = true,
            settings = ClothSimulationSettings(
                gravity=Float3(0f,-9.81f,0f),wind=Float3(),
                bodyCollision=false,floorCollision=false
            )
        ))
        scene.advanceRigAnimations(1f/60f)
        val rendered = scene.find(garment.id)!!.editableMesh!!
        assertTrue(rendered.vertices.indices.any { rendered.vertices[it] != bindMesh.vertices[it] })
    }

    @Test fun disablingClothRestoresBindGeometryBeforeDiscardingRuntime() {
        val scene = GameObjectScene()
        val garment = scene.createGarment(GarmentPattern(kind = GarmentKind.SKIRT))
        val bindMesh = garment.editableMesh!!
        scene.setClothSimulation(garment.id, ClothSimulationComponent(
            enabled=true,
            settings=ClothSimulationSettings(wind=Float3(),bodyCollision=false,floorCollision=false)
        ))
        scene.advanceClothSimulations(1f/60f)
        scene.setClothSimulation(garment.id, ClothSimulationComponent(enabled=false))
        assertEquals(bindMesh,scene.find(garment.id)!!.editableMesh)
    }

}
