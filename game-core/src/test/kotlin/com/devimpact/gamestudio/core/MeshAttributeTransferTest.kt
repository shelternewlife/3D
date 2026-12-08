package com.devimpact.gamestudio.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MeshAttributeTransferTest {
    @Test
    fun topologyRebuildPreservesUvChannelsSkinWeightsAndEveryMorphTarget() {
        val base = MeshSculpting.createFromPrimitive(GameObjectType.SPHERE, 8)
        val uv0 = base.vertices.map { p -> (p.x + 1f) * 0.5f to (p.y + 1f) * 0.5f }
        val uv1 = base.vertices.map { p -> p.z to p.x }
        val source = base.copy(
            uvSets = mapOf(0 to uv0, 1 to uv1),
            cornerUvSets = mapOf(0 to base.indices.indices.map { it.toFloat() to (it * 2f).toFloat() })
        )
        val rig = AutoRigging.generate(source)
        val morphs = FacialBlendShapes.generate(source)

        val result = HumanAnimationTopology.build(source, rig, sourceMorphTargets = morphs)

        assertEquals(setOf(0, 1), result.mesh.uvSets.keys)
        assertEquals(result.mesh.vertices.size, result.mesh.uvSets[0]!!.size)
        assertEquals(result.mesh.vertices.size, result.mesh.uvSets[1]!!.size)
        assertTrue(result.mesh.uvSets.values.flatten().all { it.first.isFinite() && it.second.isFinite() })
        assertEquals(result.mesh.indices.size, result.mesh.cornerUvSets[0]!!.size)
        assertTrue(result.mesh.cornerUvSets[0]!!.all { it.first.isFinite() && it.second.isFinite() })
        assertTrue(result.mesh.cornerUvSets[0]!!.distinct().size > 1)
        assertEquals(result.mesh.vertices.size, result.rig.bindVertexCount)
        assertEquals(result.mesh.vertices.size, result.rig.vertexWeights.size)
        assertTrue(result.rig.vertexWeights.all { weights ->
            weights.isNotEmpty() && weights.size <= 4 &&
                kotlin.math.abs(weights.sumOf { it.weight.toDouble() } - 1.0) < 0.002
        })
        val transferredMorphs = result.facialBlendShapes!!
        assertEquals(result.mesh.vertices.size, transferredMorphs.bindVertexCount)
        assertEquals(morphs.targetDeltas.keys, transferredMorphs.targetDeltas.keys)
        assertTrue(transferredMorphs.targetDeltas.values.all { deltas ->
            deltas.size == result.mesh.vertices.size &&
                deltas.all { it.x.isFinite() && it.y.isFinite() && it.z.isFinite() }
        })
        assertTrue(transferredMorphs.targetDeltas["jaw_open"]!!.any { delta ->
            kotlin.math.abs(delta.y) + kotlin.math.abs(delta.z) > 1e-8f
        })
    }

    @Test
    fun attributeTransferRejectsDestinationVerticesOutsideSourceSurfaceTolerance() {
        val source = MeshSculpting.createFromPrimitive(GameObjectType.SPHERE, 8)
        val destination = source.copy(vertices = source.vertices.mapIndexed { index, p ->
            if (index == 0) p.copy(x = p.x + 100f) else p
        })
        val failure = runCatching { MeshAttributeTransfer.transfer(source, destination) }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
    }

    @Test
    fun sceneTopologyRebuildKeepsMorphTargetsAndUvChannels() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "Attribute Character")
        val base = MeshSculpting.createFromPrimitive(GameObjectType.SPHERE, 8)
        character.editableMesh = base.copy(uvSets = mapOf(0 to base.vertices.map { it.x to it.y }))
        character.autoRig = AutoRigging.generate(character.editableMesh!!)
        character.facialBlendShapes = FacialBlendShapes.generate(character.editableMesh!!)

        scene.buildHumanAnimationTopology(character.id)
        val restored = GameObjectScene(scene.document()).find(character.id)!!

        assertTrue(restored.editableMesh!!.uvSets.containsKey(0))
        assertEquals(restored.editableMesh!!.vertices.size, restored.facialBlendShapes!!.bindVertexCount)
        assertEquals(restored.editableMesh!!.vertices.size, restored.autoRig!!.bindVertexCount)
    }

    @Test
    fun directSceneMeshEditTransfersUvSkinAndMorphDataToNewVertexIndices() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "Edited Attribute Character")
        val base = MeshSculpting.createFromPrimitive(GameObjectType.SPHERE, 8)
        val source = base.copy(
            uvSets = mapOf(0 to base.vertices.map { it.x to it.y }),
            cornerUvSets = mapOf(0 to base.indices.indices.map { it.toFloat() to it.toFloat() })
        )
        character.editableMesh = source
        character.autoRig = AutoRigging.generate(source)
        character.facialBlendShapes = FacialBlendShapes.generate(source)

        val edited = MeshSculpting.subdivide(source)
        scene.setEditableMesh(character.id, edited)
        val restored = scene.find(character.id)!!

        assertEquals(edited.vertices.size, restored.editableMesh!!.uvSets[0]!!.size)
        assertEquals(edited.indices.size, restored.editableMesh!!.cornerUvSets[0]!!.size)
        assertEquals(edited.vertices.size, restored.autoRig!!.bindVertexCount)
        assertEquals(edited.vertices.size, restored.facialBlendShapes!!.bindVertexCount)
    }

    @Test
    fun subdivisionInterpolatesUvCoordinatesForNewVertices() {
        val base = MeshSculpting.createFromPrimitive(GameObjectType.SPHERE, 8)
        val source = base.copy(uvSets = mapOf(0 to base.vertices.map { it.x to it.y }))
        val subdivided = MeshSculpting.subdivide(source)

        assertEquals(subdivided.vertices.size, subdivided.uvSets[0]!!.size)
        assertTrue(subdivided.uvSets[0]!!.all { it.first.isFinite() && it.second.isFinite() })
    }
}
