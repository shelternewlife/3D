package com.devimpact.gamestudio.core

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class EditableMeshMorphTargetsTest {
    @Test
    fun morphTargetsDeformEditableVerticesAndPreserveTopologyAndAttributes() {
        val generated = MeshSculpting.createFromPrimitive(GameObjectType.SPHERE, 8)
        val base = generated.copy(
            uvSets = mapOf(0 to generated.vertices.map { it.x to it.z }),
            cornerUvSets = mapOf(0 to generated.indices.map { index ->
                val vertex = generated.vertices[index]
                vertex.x to vertex.z
            })
        )
        val changed = EditableMeshMorphTargets.apply(base, mapOf("head_width" to 1f, "jaw_width" to 0.65f))

        assertNotEquals(base.vertices, changed.vertices)
        assertEquals(base.indices, changed.indices)
        assertEquals(base.quadFaces, changed.quadFaces)
        assertEquals(base.creaseWeights, changed.creaseWeights)
        assertEquals(base.uvSets, changed.uvSets)
        assertEquals(base.cornerUvSets, changed.cornerUvSets)
        assertTrue(changed.vertices.all { it.x.isFinite() && it.y.isFinite() && it.z.isFinite() })
        assertTrue(MeshSculpting.vertexNormals(changed).all { it.x.isFinite() && it.y.isFinite() && it.z.isFinite() })
    }

    @Test
    fun sceneMorphWeightsAreReevaluatedFromBaseAndCanBeReset() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "Morph test")
        val base = MeshSculpting.createFromPrimitive(GameObjectType.SPHERE, 8)
        scene.setEditableMesh(character.id, base)

        scene.applyMorphTargets(character.id, mapOf("head_width" to 0.8f))
        val secondApplication = scene.applyMorphTargets(character.id, mapOf("head_width" to 0.3f))
        val expected = EditableMeshMorphTargets.apply(base, mapOf("head_width" to 0.3f))
        assertEquals(expected.vertices, secondApplication.vertices)
        assertEquals(mapOf("head_width" to 0.3f), scene.find(character.id)!!.morphWeights)

        val restored = scene.applyMorphTargets(character.id, emptyMap())
        assertEquals(base.vertices, restored.vertices)
        assertNull(scene.find(character.id)!!.morphBaseMesh)
        assertTrue(scene.find(character.id)!!.morphWeights.isEmpty())
    }

    @Test
    fun sculptStrokeChangesSceneGeometryAndBakesActiveMorphs() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "Sculpt test")
        val base = MeshSculpting.createFromPrimitive(GameObjectType.SPHERE, 8)
        scene.setEditableMesh(character.id, base)
        scene.applyMorphTargets(character.id, mapOf("head_width" to 0.5f))
        val beforeStroke = scene.find(character.id)!!.editableMesh!!

        val sculpted = scene.sculptMesh(
            character.id,
            center = Float3(0f, 0f, 1f),
            radius = 0.8f,
            strength = 0.12f,
            brush = MeshSculptBrush.INFLATE
        )

        assertNotEquals(beforeStroke.vertices, sculpted.vertices)
        assertSame(sculpted, scene.find(character.id)!!.editableMesh)
        assertNull(scene.find(character.id)!!.morphBaseMesh)
        assertTrue(scene.find(character.id)!!.morphWeights.isEmpty())
    }

    @Test
    fun unknownMorphIdsAndInvalidWeightsAreRejectedForEditableMeshes() {
        val mesh = MeshSculpting.createFromPrimitive(GameObjectType.SPHERE, 8)
        assertThrows(IllegalArgumentException::class.java) {
            EditableMeshMorphTargets.apply(mesh, mapOf("missing" to 0.5f))
        }
        assertThrows(IllegalArgumentException::class.java) {
            EditableMeshMorphTargets.apply(mesh, mapOf("head_width" to Float.NaN))
        }
    }
}
