package com.devimpact.gamestudio.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GarmentSkinningTest {
    @Test
    fun garmentGetsIndependentNormalizedWeightsAndPersistsItsCharacterBinding() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "Skin Driver")
        scene.generateAutoRig(character.id)
        val garment = scene.createGarment(GarmentPattern(kind = GarmentKind.TOP))
        val binding = scene.bindGarmentToCharacter(garment.id, character.id)

        assertEquals(character.id, binding.characterId)
        assertEquals(garment.editableMesh!!.vertices.size, binding.vertexWeights.size)
        assertTrue(binding.vertexWeights.all { weights ->
            weights.size in 1..4 && kotlin.math.abs(weights.sumOf { it.weight.toDouble() } - 1.0) < 0.002
        })
        val restored = GameObjectScene(scene.document()).find(garment.id)!!
        assertEquals(character.id, restored.garmentSkinning!!.characterId)
        assertEquals(binding.vertexWeights, restored.garmentSkinning!!.vertexWeights)
    }

    @Test
    fun independentGarmentSkinningFollowsCharacterBoneRotation() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "Animated Character")
        val rig = scene.generateAutoRig(character.id)
        val garment = scene.createGarment(GarmentPattern(kind = GarmentKind.TOP))
        val binding = scene.bindGarmentToCharacter(garment.id, character.id)
        val mesh = garment.editableMesh!!
        val boneIndex = rig.bones.indexOfFirst { it.name == "Spine" }
        val posedRig = AutoRigging.setBoneRotation(rig, boneIndex, Float3(0f, 0f, 24f))
        val posed = GarmentSkinning.deform(mesh, binding, posedRig, garment.transform, character.transform)

        assertTrue(posed.vertices.indices.any { index ->
            val before = mesh.vertices[index]
            val after = posed.vertices[index]
            kotlin.math.abs(before.x - after.x) + kotlin.math.abs(before.y - after.y) + kotlin.math.abs(before.z - after.z) > 0.00001f
        })
        val clothState = ClothSimulation.createState(mesh, pattern = garment.garment!!.pattern)
        ClothSimulation.applySkinningPose(clothState, posed)
        assertTrue(clothState.positions.indices.any { index -> clothState.positions[index] != mesh.vertices[index] })
    }


    @Test
    fun boundGarmentWeightsAreRebuiltWhenCharacterSkeletonTopologyChanges() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "Editable Rig")
        val initialRig = scene.generateAutoRig(character.id)
        val garment = scene.createGarment(GarmentPattern(kind = GarmentKind.TROUSERS))
        scene.bindGarmentToCharacter(garment.id, character.id)

        val updatedRig = scene.addBone(
            character.id, "GarmentAccessory", 0,
            Float3(0f, 0.2f, 0f), Float3(0f, 0.35f, 0f)
        )
        val refreshedBinding = garment.garmentSkinning!!

        assertEquals(initialRig.bones.size + 1, updatedRig.bones.size)
        assertEquals(updatedRig.bones.size, refreshedBinding.bindBones.size)
        assertTrue(refreshedBinding.vertexWeights.all { influences ->
            influences.all { it.boneIndex in updatedRig.bones.indices }
        })
    }

    @Test
    fun garmentSkinningRejectsChangedMeshGeometryUntilRebound() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "Topology Character")
        val rig = scene.generateAutoRig(character.id)
        val garment = scene.createGarment(GarmentPattern(kind = GarmentKind.SKIRT))
        val binding = scene.bindGarmentToCharacter(garment.id, character.id)
        val changed = garment.editableMesh!!.copy(vertices = garment.editableMesh!!.vertices.toMutableList().also {
            it[0] = Float3(it[0].x + 0.01f, it[0].y, it[0].z)
        })
        val failure = runCatching {
            GarmentSkinning.deform(changed, binding, rig, garment.transform, character.transform)
        }.exceptionOrNull()
        assertNotEquals(null, failure)
    }
}
