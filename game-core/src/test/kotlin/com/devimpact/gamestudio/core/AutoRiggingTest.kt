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

    @Test fun bonesCanBeAddedTranslatedReparentedAndRemoved() {
        val mesh = MeshSculpting.createFromPrimitive(GameObjectType.CUBE)
        val rig = AutoRigging.generate(mesh)
        val parent = 3
        val added = AutoRigging.addBone(rig, "Accessory", parent, Float3(0f, 0.2f, 0f), Float3(0f, 0.4f, 0f))
        val index = added.bones.lastIndex
        assertEquals(parent, added.bones[index].parentIndex)

        val moved = AutoRigging.translateBone(added, index, Float3(0.1f, 0f, 0f))
        assertEquals(0.1f, moved.bones[index].head.x, 0.0001f)

        val reparented = AutoRigging.reparentBone(moved, index, 1)
        assertEquals(1, reparented.bones[index].parentIndex)

        val removed = AutoRigging.removeBone(reparented, index)
        assertEquals(rig.bones.size, removed.bones.size)
        assertTrue(removed.vertexWeights.all { influences ->
            kotlin.math.abs(influences.sumOf { it.weight.toDouble() } - 1.0) < 0.002
        })
    }

    @Test fun movingParentBoneMovesItsDescendantsTogether() {
        val rig = AutoRigging.generate(MeshSculpting.createFromPrimitive(GameObjectType.CUBE))
        val parent = 3
        val child = AutoRigging.addBone(rig, "Child", parent, Float3(0f,0f,0f), Float3(0f,0.2f,0f))
        val grandchild = AutoRigging.addBone(child, "Grandchild", child.bones.lastIndex, Float3(0f,0.2f,0f), Float3(0f,0.3f,0f))
        val before = grandchild.bones.last()
        val moved = AutoRigging.translateBone(grandchild, parent, Float3(0.25f,0f,0f))
        assertEquals(before.head.x + 0.25f, moved.bones.last().head.x, 0.0001f)
        assertEquals(before.tail.x + 0.25f, moved.bones.last().tail.x, 0.0001f)
    }

    @Test fun reparentingRejectsDescendantCycles() {
        val rig = AutoRigging.generate(MeshSculpting.createFromPrimitive(GameObjectType.CUBE))
        var failed = false
        try {
            AutoRigging.reparentBone(rig, 2, 5)
        } catch (_: IllegalArgumentException) {
            failed = true
        }
        assertTrue(failed)
    }

    @Test fun twoBoneIkMovesTheHandTowardItsRequestedTarget() {
        val mesh = MeshSculpting.createFromPrimitive(GameObjectType.CUBE)
        val rig = AutoRigging.generate(mesh)
        val root = rig.bones.indexOfFirst { it.name == "UpperArm_L" }
        val middle = rig.bones.indexOfFirst { it.name == "Forearm_L" }
        val hand = rig.bones.indexOfFirst { it.name == "Hand_L" }
        val initial = AutoRigging.posedTail(rig, hand)
        val target = Float3(initial.x + 0.035f, initial.y - 0.025f, initial.z)
        val beforeError = kotlin.math.hypot(initial.x - target.x, initial.y - target.y)
        val solved = AutoRigging.solveTwoBoneIk(rig, root, middle, hand, target)
        val finalHand = AutoRigging.posedTail(solved, hand)
        val afterError = kotlin.math.hypot(finalHand.x - target.x, finalHand.y - target.y)
        assertTrue("IK must reduce end-effector error", afterError < beforeError)
        assertNotEquals(rig.bones[root].rotationDegrees, solved.bones[root].rotationDegrees)
    }

    @Test fun threeDimensionalIkMovesTheEndEffectorAlongZWithPoleControl() {
        val mesh = MeshSculpting.createFromPrimitive(GameObjectType.CUBE)
        val rig = AutoRigging.generate(mesh)
        val root = rig.bones.indexOfFirst { it.name == "UpperArm_L" }
        val middle = rig.bones.indexOfFirst { it.name == "Forearm_L" }
        val hand = rig.bones.indexOfFirst { it.name == "Hand_L" }
        val initial = AutoRigging.posedTail(rig, hand)
        val target = Float3(initial.x + 0.02f, initial.y - 0.01f, initial.z + 0.035f)
        val pole = Float3(initial.x - 0.2f, initial.y + 0.1f, initial.z + 0.3f)
        val before = kotlin.math.sqrt(
            (initial.x-target.x)*(initial.x-target.x) +
                (initial.y-target.y)*(initial.y-target.y) +
                (initial.z-target.z)*(initial.z-target.z)
        )
        val solved = AutoRigging.solveTwoBoneIk(rig, root, middle, hand, target, poleTarget = pole)
        val finalHand = AutoRigging.posedTail(solved, hand)
        val after = kotlin.math.sqrt(
            (finalHand.x-target.x)*(finalHand.x-target.x) +
                (finalHand.y-target.y)*(finalHand.y-target.y) +
                (finalHand.z-target.z)*(finalHand.z-target.z)
        )
        assertTrue("3D IK must reduce full XYZ end-effector error", after < before)
        assertTrue("The end effector must leave its original Z plane", kotlin.math.abs(finalHand.z-initial.z) > 0.0001f)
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
