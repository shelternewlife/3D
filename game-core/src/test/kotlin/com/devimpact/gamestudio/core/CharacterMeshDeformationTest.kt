package com.devimpact.gamestudio.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith

class CharacterMeshDeformationTest {
    @Test
    fun facialAndBodyControlsMoveVerticesWithoutChangingTopology() {
        val base = MeshSculpting.createFromPrimitive(GameObjectType.SPHERE, 10)
        val face = base.quadFaces.first()
        val a = minOf(face[0], face[1])
        val b = maxOf(face[0], face[1])
        val edge = (a.toLong() shl 32) or b.toLong()
        val source = base.copy(
            creaseWeights = mapOf(edge to 2.5f),
            uvSets = mapOf(0 to base.vertices.map { it.x to it.z })
        )

        val shaped = CharacterMeshDeformation.apply(
            source,
            mapOf(
                CharacterMeshControl.JAW_WIDTH to .8f,
                CharacterMeshControl.CHEST_WIDTH to .5f,
                CharacterMeshControl.NOSE_PROJECTION to .7f
            )
        )

        assertNotEquals(source.vertices, shaped.vertices)
        assertEquals(source.indices, shaped.indices)
        assertEquals(source.quadFaces, shaped.quadFaces)
        assertEquals(source.creaseWeights, shaped.creaseWeights)
        assertEquals(source.uvSets, shaped.uvSets)
        assertEquals(source.cornerUvSets, shaped.cornerUvSets)
        assertEquals(source.vertices.size, shaped.vertices.size)
        assertTrue(shaped.vertices.all { it.x.isFinite() && it.y.isFinite() && it.z.isFinite() })
    }

    @Test
    fun zeroControlsReturnTheOriginalMeshAndInvalidWeightsAreRejected() {
        val mesh = MeshSculpting.createFromPrimitive(GameObjectType.SPHERE, 8)
        assertEquals(mesh, CharacterMeshDeformation.apply(mesh, emptyMap()))
        assertEquals(mesh, CharacterMeshDeformation.apply(mesh, CharacterMeshControl.JAW_WIDTH, 0f))
        assertFailsWith<IllegalArgumentException> {
            CharacterMeshDeformation.apply(mesh, CharacterMeshControl.JAW_WIDTH, 1.5f)
        }
        assertEquals(CharacterMeshControl.values().toSet(), CharacterMeshDeformation.supportedControls())
        val detailedFace = CharacterMeshDeformation.apply(mesh, mapOf(
            CharacterMeshControl.FACE_LENGTH to .35f,
            CharacterMeshControl.NOSE_BRIDGE_HEIGHT to .4f,
            CharacterMeshControl.NOSTRIL_WIDTH to .3f,
            CharacterMeshControl.EYE_SIZE to .45f,
            CharacterMeshControl.EYE_HEIGHT to .25f
        ))
        assertNotEquals(mesh.vertices, detailedFace.vertices)
        assertEquals(mesh.indices, detailedFace.indices)
        assertEquals(mesh.quadFaces, detailedFace.quadFaces)
    }

    @Test
    fun unilateralFacialDeformationLeavesTheOppositeMeshHalfUntouched() {
        val mesh = MeshSculpting.createFromPrimitive(GameObjectType.SPHERE, 12)
        val left = CharacterMeshDeformation.apply(mesh, mapOf(CharacterMeshControl.NOSE_WIDTH to .8f), "left")
        assertNotEquals(mesh.vertices, left.vertices)
        mesh.vertices.indices.filter { mesh.vertices[it].x > 0f }.forEach { index ->
            assertEquals(mesh.vertices[index], left.vertices[index])
        }
        assertEquals(mesh.indices, left.indices)
    }

    @Test
    fun sceneApiPersistsAnatomicalDeformationOnCharacterObjects() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER)
        val base = MeshSculpting.createFromPrimitive(GameObjectType.CHARACTER, 10)
        scene.setEditableMesh(character.id, base)

        val deformed = scene.deformCharacterMesh(
            character.id,
            mapOf(CharacterMeshControl.CHEST_WIDTH to .7f, CharacterMeshControl.JAW_WIDTH to .4f)
        )

        assertNotEquals(base.vertices, deformed.vertices)
        assertEquals(deformed, scene.find(character.id)?.editableMesh)
        assertEquals(deformed, GameObjectScene(scene.document()).find(character.id)?.editableMesh)
        assertEquals(base.indices, deformed.indices)
    }

    @Test
    fun deformationCanBeAppliedSequentiallyToAnEditableSculpt() {
        val mesh = MeshSculpting.createFromPrimitive(GameObjectType.SPHERE, 12)
        val jaw = CharacterMeshDeformation.apply(mesh, CharacterMeshControl.JAW_WIDTH, .65f)
        val cheeks = CharacterMeshDeformation.apply(jaw, CharacterMeshControl.CHEEK_FULLNESS, .4f)
        assertNotEquals(mesh.vertices, cheeks.vertices)
        assertEquals(mesh.indices, cheeks.indices)
        assertEquals(mesh.quadFaces, cheeks.quadFaces)
    }
}
