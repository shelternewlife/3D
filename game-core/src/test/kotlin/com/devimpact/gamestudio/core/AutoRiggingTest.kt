package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.pow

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

    @Test fun generatedElbowAndKneeJointLimitsClampRotations() {
        val rig = AutoRigging.generate(MeshSculpting.createFromPrimitive(GameObjectType.CUBE))
        val elbow = rig.bones.indexOfFirst { it.name == "Forearm_L" }
        val knee = rig.bones.indexOfFirst { it.name == "Shin_R" }
        assertTrue(AutoRigging.jointLimit(rig,elbow) != null)
        assertTrue(AutoRigging.jointLimit(rig,knee) != null)
        val elbowPose = AutoRigging.setBoneRotation(rig,elbow,Float3(90f,40f,90f)).bones[elbow].rotationDegrees
        assertEquals(12f,elbowPose.x,0.0001f)
        assertEquals(12f,elbowPose.y,0.0001f)
        assertEquals(8f,elbowPose.z,0.0001f)
        val kneePose = AutoRigging.setBoneRotation(rig,knee,Float3(-90f,-40f,-180f)).bones[knee].rotationDegrees
        assertEquals(-10f,kneePose.x,0.0001f)
        assertEquals(-10f,kneePose.y,0.0001f)
        assertEquals(-155f,kneePose.z,0.0001f)
    }

    @Test fun multiJointChainIkSolvesAChainLongerThanTwoSegments() {
        val rig = AutoRigging.generate(MeshSculpting.createFromPrimitive(GameObjectType.CUBE))
        val names = listOf("Root","Pelvis","Spine","Chest","Neck","Head")
        val indices = names.map { name -> rig.bones.indexOfFirst { it.name == name } }
        val initial = AutoRigging.posedTail(rig,indices.last())
        val target = Float3(initial.x+0.025f,initial.y-0.01f,initial.z+0.015f)
        val before = kotlin.math.sqrt((initial.x-target.x).pow(2)+(initial.y-target.y).pow(2)+(initial.z-target.z).pow(2))
        val solved = AutoRigging.solveChainIk(rig,indices,target)
        val actual = AutoRigging.posedTail(solved,indices.last())
        val after = kotlin.math.sqrt((actual.x-target.x).pow(2)+(actual.y-target.y).pow(2)+(actual.z-target.z).pow(2))
        assertTrue("A multi-joint chain should reduce its full 3D target error",after < before)
    }

    @Test fun twoTargetIkUpdatesBothIndependentLimbs() {
        val rig = AutoRigging.generate(MeshSculpting.createFromPrimitive(GameObjectType.CUBE))
        val left = listOf("UpperArm_L","Forearm_L","Hand_L")
        val right = listOf("UpperArm_R","Forearm_R","Hand_R")
        val leftIndex = rig.bones.indexOfFirst { it.name == "Hand_L" }
        val rightIndex = rig.bones.indexOfFirst { it.name == "Hand_R" }
        val leftStart = AutoRigging.posedTail(rig,leftIndex)
        val rightStart = AutoRigging.posedTail(rig,rightIndex)
        val leftGoal = Float3(leftStart.x+0.015f,leftStart.y-0.01f,leftStart.z+0.01f)
        val rightGoal = Float3(rightStart.x-0.015f,rightStart.y-0.01f,rightStart.z-0.01f)
        val solved = AutoRigging.solveMultiTargetIk(rig,listOf(
            IkChainTarget(left,leftGoal,Float3(leftStart.x,leftStart.y,leftStart.z+0.2f)),
            IkChainTarget(right,rightGoal,Float3(rightStart.x,rightStart.y,rightStart.z-0.2f))
        ),passes=3)
        val leftEnd = AutoRigging.posedTail(solved,leftIndex)
        val rightEnd = AutoRigging.posedTail(solved,rightIndex)
        assertTrue("Left hand target must be processed",leftEnd != leftStart)
        assertTrue("Right hand target must be processed",rightEnd != rightStart)
    }


    @Test fun weightPaintingAddsRemovesAndKeepsWeightsNormalized() {
        val mesh = MeshSculpting.createFromPrimitive(GameObjectType.SPHERE, 12)
        val rig = AutoRigging.generate(mesh)
        val bone = rig.bones.indexOfFirst { it.name == "Head" }
        val center = mesh.vertices.first()
        val painted = AutoRigging.paintWeights(rig, mesh, bone, center, 10f, 1f, AutoRigging.WeightPaintMode.ADD)
        assertTrue(painted.vertexWeights.all { it.size <= 4 && kotlin.math.abs(it.sumOf { w -> w.weight.toDouble() }-1.0) < 0.002 })
        assertTrue(painted.vertexWeights.indices.any { index ->
            (painted.vertexWeights[index].firstOrNull { it.boneIndex == bone }?.weight ?: 0f) >
                (rig.vertexWeights[index].firstOrNull { it.boneIndex == bone }?.weight ?: 0f)
        })
        val removed = AutoRigging.paintWeights(painted, mesh, bone, center, 10f, 1f, AutoRigging.WeightPaintMode.REMOVE)
        assertTrue(removed.vertexWeights.all { kotlin.math.abs(it.sumOf { w -> w.weight.toDouble() }-1.0) < 0.002 })
    }

    @Test fun smoothingWeightsUsesMeshAdjacencyAndLockedBonesStayUnchanged() {
        val mesh = MeshSculpting.createFromPrimitive(GameObjectType.SPHERE, 8)
        val rig = AutoRigging.generate(mesh)
        val locked = rig.bones.indexOfFirst { it.name == "Root" }
        val target = rig.bones.indexOfFirst { it.name == "Head" }
        val center = mesh.vertices.first()
        val smoothed = AutoRigging.paintWeights(rig, mesh, target, center, 10f, 0.8f, AutoRigging.WeightPaintMode.SMOOTH, setOf(locked))
        rig.vertexWeights.indices.forEach { index ->
            val before = rig.vertexWeights[index].firstOrNull { it.boneIndex == locked }?.weight ?: 0f
            val after = smoothed.vertexWeights[index].firstOrNull { it.boneIndex == locked }?.weight ?: 0f
            assertEquals(before, after, 0.0001f)
            assertTrue(smoothed.vertexWeights[index].size <= 4)
        }
    }

    @Test fun rigBonesCanBeRenamedAndTheirEndpointsEdited() {
        val rig = AutoRigging.generate(MeshSculpting.createFromPrimitive(GameObjectType.CUBE))
        val head = rig.bones.indexOfFirst { it.name == "Head" }
        val renamed = AutoRigging.renameBone(rig, head, "Head_Main")
        assertEquals("Head_Main", renamed.bones[head].name)
        val edited = AutoRigging.setBoneEndpoints(renamed, head, Float3(0f,0.8f,0f), Float3(0f,1.1f,0f))
        assertEquals(0.8f, edited.bones[head].head.y, 0.0001f)
        assertEquals(1.1f, edited.bones[head].tail.y, 0.0001f)
    }


    @Test fun scenePersistsWeightPaintingAndBoneEdits() {
        val scene = GameObjectScene()
        val obj = scene.create(GameObjectType.CUBE)
        val mesh = MeshSculpting.createFromPrimitive(GameObjectType.SPHERE, 8)
        scene.setEditableMesh(obj.id, mesh)
        val rig = scene.generateAutoRig(obj.id)
        val head = rig.bones.indexOfFirst { it.name == "Head" }
        val painted = scene.paintAutoRigWeights(
            obj.id, head, mesh.vertices.first(), 10f, 1f, AutoRigging.WeightPaintMode.ADD
        )
        assertEquals(painted, scene.find(obj.id)?.autoRig)
        val renamed = scene.renameAutoRigBone(obj.id, head, "Head_Control")
        assertEquals("Head_Control", renamed.bones[head].name)
        val posed = scene.setAutoRigBoneRotation(obj.id, head, Float3(10f, 0f, 0f))
        assertEquals(10f, posed.bones[head].rotationDegrees.x, 0.0001f)
        assertEquals(posed, scene.find(obj.id)?.autoRig)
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
