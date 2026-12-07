package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class AutoRiggingTest {
    @Test fun createsBipedHierarchyAndNormalizedSkinWeights() {
        val mesh = MeshSculpting.createFromPrimitive(GameObjectType.CUBE)
        val rig = AutoRigging.generate(mesh)
        assertTrue(rig.bones.size >= 19)
        assertEquals(mesh.vertices.size, rig.vertexWeights.size)
        assertTrue(rig.bones.indices.all { rig.bones[it].parentIndex < it })
        assertTrue(rig.vertexWeights.all { kotlin.math.abs(it.sumOf { w -> w.weight.toDouble() } - 1.0) < 0.002 })
    }

    @Test fun rotatingABoneChangesSkinnedVertexPositions() {
        val mesh = MeshSculpting.createFromPrimitive(GameObjectType.CUBE)
        val rig = AutoRigging.generate(mesh)
        val arm = rig.bones.indexOfFirst { it.name == "UpperArm_L" }
        val posed = AutoRigging.setBoneRotation(rig, arm, Float3(0f, 0f, 35f))
        val deformed = AutoRigging.deform(mesh, posed)
        assertNotEquals(mesh.vertices, deformed.vertices)
        assertEquals(mesh.indices, deformed.indices)
    }

    @Test fun rigIsStoredAndCanBeRemovedWithoutChangingControlGeometry() {
        val scene = GameObjectScene()
        val obj = scene.create(GameObjectType.CUBE)
        val mesh = MeshSculpting.createFromPrimitive(GameObjectType.CUBE)
        scene.setEditableMesh(obj.id, mesh)
        scene.generateAutoRig(obj.id)
        assertNotNull(scene.find(obj.id)?.autoRig)
        assertEquals(mesh, scene.find(obj.id)?.editableMesh)
        scene.removeAutoRig(obj.id)
        assertNull(scene.find(obj.id)?.autoRig)
        assertEquals(mesh, scene.find(obj.id)?.editableMesh)
    }

    @Test fun topologyChangesRequireNewSkinWeights() {
        val mesh = MeshSculpting.createFromPrimitive(GameObjectType.CUBE)
        val rig = AutoRigging.generate(mesh)
        var failed = false
        try {
            AutoRigging.deform(mesh.copy(vertices = mesh.vertices.dropLast(1)), rig)
        } catch (_: IllegalArgumentException) {
            failed = true
        }
        assertTrue(failed)
    }
}
