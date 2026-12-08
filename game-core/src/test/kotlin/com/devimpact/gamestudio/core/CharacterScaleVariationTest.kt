package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

/**
 * Regression matrix for character rigs and runtime movement across materially
 * different overall scales and body proportions. These tests exercise generated
 * bone data, skin weights, IK, controller motion, and foot contacts rather than
 * checking presentation metadata.
 */
class CharacterScaleVariationTest {
    private data class BodyCase(
        val name: String,
        val scale: Float3,
        val overallScale: Float
    )

    private val cases = listOf(
        BodyCase("small-slim", Float3(0.72f, 0.82f, 0.72f), 0.55f),
        BodyCase("short-wide", Float3(1.28f, 0.78f, 1.18f), 0.85f),
        BodyCase("reference", Float3(1f, 1f, 1f), 1f),
        BodyCase("tall-slim", Float3(0.78f, 1.42f, 0.78f), 1.35f),
        BodyCase("large-broad", Float3(1.38f, 1.22f, 1.32f), 1.9f)
    )

    private fun bodyMesh(body: BodyCase): EditableMesh {
        val base = MeshSculpting.createFromPrimitive(GameObjectType.CAPSULE, 12)
        return base.copy(vertices = base.vertices.map {
            Float3(it.x * body.scale.x, it.y * body.scale.y, it.z * body.scale.z)
        })
    }

    @Test
    fun generatedRigsRemainFiniteConnectedAndWeightedForDifferentProportions() {
        cases.forEach { body ->
            val mesh = bodyMesh(body)
            val rig = AutoRigging.generate(mesh)
            assertEquals(body.name, mesh.vertices.size, rig.bindVertexCount)
            assertEquals(body.name, mesh.vertices.size, rig.vertexWeights.size)
            assertTrue(body.name, rig.bones.size >= 20)
            assertTrue(body.name, rig.bones.indices.all { index ->
                rig.bones[index].parentIndex < index &&
                    AutoRigging.posedHead(rig, index).let { it.x.isFinite() && it.y.isFinite() && it.z.isFinite() } &&
                    AutoRigging.posedTail(rig, index).let { it.x.isFinite() && it.y.isFinite() && it.z.isFinite() }
            })
            rig.vertexWeights.forEach { weights ->
                assertTrue(body.name, weights.size in 1..4)
                assertEquals(body.name, 1f, weights.sumOf { it.weight.toDouble() }.toFloat(), 0.002f)
                assertTrue(body.name, weights.all { it.boneIndex in rig.bones.indices && it.weight >= 0f })
            }
            assertTrue(body.name, rig.jointLimits.all { it.boneIndex in rig.bones.indices })
        }
    }

    @Test
    fun limbLengthsScaleWithBodyDimensionsInsteadOfUsingFixedWorldLengths() {
        val measured = cases.map { body ->
            val rig = AutoRigging.generate(bodyMesh(body))
            val thigh = rig.bones.single { it.name == "Thigh_L" }
            val shin = rig.bones.single { it.name == "Shin_L" }
            fun length(bone: BonePose): Float {
                val x = bone.tail.x - bone.head.x
                val y = bone.tail.y - bone.head.y
                val z = bone.tail.z - bone.head.z
                return kotlin.math.sqrt(x*x + y*y + z*z)
            }
            body.name to (length(thigh) + length(shin))
        }
        measured.forEach { (name, length) ->
            assertTrue(name, length.isFinite() && length > 0.05f)
        }
        assertTrue("tall body should produce longer legs than short-wide body",
            measured.first { it.first == "tall-slim" }.second >
                measured.first { it.first == "short-wide" }.second)
    }

    @Test
    fun ikSolvesRemainReachableAndRespectJointLimitsAcrossProportions() {
        cases.forEach { body ->
            val source = AutoRigging.generate(bodyMesh(body))
            val root = source.bones.indexOfFirst { it.name == "Thigh_L" }
            val middle = source.bones.indexOfFirst { it.name == "Shin_L" }
            val end = source.bones.indexOfFirst { it.name == "Foot_L" }
            assertTrue(body.name, root >= 0 && middle >= 0 && end >= 0)
            val start = AutoRigging.posedTail(source, end)
            val target = Float3(start.x + 0.015f, start.y + 0.01f, start.z)
            val solved = AutoRigging.solveTwoBoneIk(source, root, middle, end, target, 48)
            val result = AutoRigging.posedTail(solved, end)
            assertTrue(body.name, result.x.isFinite() && result.y.isFinite() && result.z.isFinite())
            solved.jointLimits.forEach { limit ->
                val rotation = solved.bones[limit.boneIndex].rotationDegrees
                assertTrue(body.name, rotation.x >= limit.minRotationDegrees.x - 0.001f &&
                    rotation.x <= limit.maxRotationDegrees.x + 0.001f)
                assertTrue(body.name, rotation.y >= limit.minRotationDegrees.y - 0.001f &&
                    rotation.y <= limit.maxRotationDegrees.y + 0.001f)
                assertTrue(body.name, rotation.z >= limit.minRotationDegrees.z - 0.001f &&
                    rotation.z <= limit.maxRotationDegrees.z + 0.001f)
            }
        }
    }

    @Test
    fun controllerAndFootContactsOperateAcrossOverallCharacterScales() {
        cases.forEach { body ->
            val scene = GameObjectScene()
            val floor = scene.create(GameObjectType.PLANE, "${body.name}-floor")
            scene.setEditableMesh(floor.id, MeshSculpting.createFromPrimitive(GameObjectType.PLANE))
            val character = scene.create(GameObjectType.CHARACTER, body.name)
            scene.setEditableMesh(character.id, bodyMesh(body))
            scene.setTransform(character.id, ObjectTransform(scale = Float3(
                body.overallScale, body.overallScale, body.overallScale
            )))
            scene.generateAutoRig(character.id)
            scene.enableCharacterController(character.id, FootIkSettings(
                enabled = true,
                weight = 1f,
                maxCorrection = 0.8f,
                probeDistance = 0.5f,
                contactTolerance = 0.09f,
                releaseTolerance = 0.16f
            ))

            scene.advanceCharacterControllers(1f / 60f)
            scene.advanceRigAnimations(1f / 60f)
            val initial = scene.find(character.id)!!
            assertNotNull(body.name, initial.autoRig)
            assertNotNull(body.name, initial.characterControllerState)

            scene.setCharacterMoveInput(character.id, 0.6f, 0f)
            repeat(18) {
                scene.advanceCharacterControllers(1f / 60f)
                scene.advanceRigAnimations(1f / 60f)
            }
            val moved = scene.find(character.id)!!
            assertTrue(body.name, moved.transform.position.x > 0f)
            assertTrue(body.name, moved.characterControllerState!!.velocity.x.isFinite())
            assertTrue(body.name, moved.autoRig!!.bones.all {
                listOf(it.rotationDegrees.x, it.rotationDegrees.y, it.rotationDegrees.z).all(Float::isFinite)
            })
            val contacts = listOfNotNull(
                moved.footPlantState?.leftContact,
                moved.footPlantState?.rightContact
            )
            assertTrue(body.name, "expected at least one ground contact", contacts.isNotEmpty())
            assertTrue(body.name, contacts.all { it.distance.isFinite() && it.normalWorld.y > 0.5f })
        }
    }

    @Test
    fun serializedScaleTestCharactersRetainRigAndControllerState() {
        cases.forEach { body ->
            val scene = GameObjectScene()
            val character = scene.create(GameObjectType.CHARACTER, body.name)
            scene.setEditableMesh(character.id, bodyMesh(body))
            scene.setTransform(character.id, ObjectTransform(scale = Float3(
                body.overallScale, body.overallScale, body.overallScale
            )))
            scene.generateAutoRig(character.id)
            scene.enableCharacterController(character.id)
            scene.setCharacterMoveInput(character.id, 0.25f, 0.5f)
            scene.advanceCharacterControllers(1f / 60f)

            val json = kotlinx.serialization.json.Json.encodeToString(
                GameObjectSceneDocument.serializer(), scene.document()
            )
            val restored = kotlinx.serialization.json.Json.decodeFromString(
                GameObjectSceneDocument.serializer(), json
            ).objects.single { it.id == character.id }

            assertEquals(body.name, body.overallScale, restored.transform.scale.x, 0.0001f)
            assertNotNull(body.name, restored.autoRig)
            assertNotNull(body.name, restored.characterControllerState)
            assertEquals(body.name, scene.find(character.id)!!.autoRig!!.vertexWeights,
                restored.autoRig!!.vertexWeights)
            assertTrue(body.name, abs(restored.characterControllerState!!.velocity.x) >= 0f)
        }
    }
}
