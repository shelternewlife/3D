package com.devimpact.gamestudio.core

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class MorphTargetsTest {
    @Test
    fun blendShapeChangesExportedVertexPositionsAndRecalculatesNormals() {
        val base = ProceduralCharacterGenerator.create()
        val changed = ProceduralCharacterGenerator.create(
            morphWeights = mapOf(
                "jaw_width" to 0.85f,
                "cheek_fullness" to 0.7f,
                "chest_volume" to 0.65f,
                "belly_fullness" to 0.5f,
                "upper_arm_volume" to 0.8f
            )
        )
        assertNotEquals(
            base.primitives.first { it.name == "skin" }.vertices,
            changed.primitives.first { it.name == "skin" }.vertices
        )
        assertTrue(changed.primitives.all { primitive ->
            primitive.vertices.all { vertex ->
                val p = vertex.position
                val n = vertex.normal
                p.x.isFinite() && p.y.isFinite() && p.z.isFinite() &&
                    n.x.isFinite() && n.y.isFinite() && n.z.isFinite()
            } && primitive.indices.all { it in primitive.vertices.indices }
        })
    }

    @Test
    fun targetsContainOneReusableDeltaPerVertexOnAffectedPrimitives() {
        val base = ProceduralCharacterGenerator.create()
        val targets = MorphTargets.buildTargets(base)
        assertEquals(MorphTargets.definitions.size, targets.size)
        val jaw = targets.first { it.id == "jaw_width" }
        val skin = base.primitives.first { it.name == "skin" }
        assertEquals(skin.vertices.size, jaw.primitiveDeltas.getValue("skin").size)
        assertTrue(jaw.primitiveDeltas.getValue("skin").any { delta ->
            delta.x != 0f || delta.y != 0f || delta.z != 0f
        })
    }

    @Test
    fun zeroWeightsPreserveOriginalModelAndUnknownTargetsAreRejected() {
        val base = ProceduralCharacterGenerator.create()
        assertSame(base, MorphTargets.apply(base, emptyMap()))
        assertThrows(IllegalArgumentException::class.java) {
            MorphTargets.validate(mapOf("not_a_real_target" to 0.5f))
        }
        assertThrows(IllegalArgumentException::class.java) {
            MorphTargets.validate(mapOf("jaw_width" to 1.5f))
        }
    }

    @Test
    fun multipleWeightsBlendTogetherAndArePersistedInGameSpec() {
        val spec = PromptParser.parse("jaw width 0.7, cheek fullness 0.4, chest volume 0.8")
        assertEquals(0.7f, spec.morphWeights["jaw_width"])
        assertEquals(0.4f, spec.morphWeights["cheek_fullness"])
        assertEquals(0.8f, spec.morphWeights["chest_volume"])
        assertTrue(spec.toJson().contains("\"morphWeights\""))
        assertTrue(spec.toJson().contains("\"jaw_width\": 0.7"))
        assertEquals(emptyMap<String, Float>(), PromptParser.parse("ordinary runner").morphWeights)
    }

    @Test
    fun libraryExposesFaceAndBodyTargetsAsRealMeshDefinitions() {
        assertTrue(MorphTargets.definitions.size >= 25)
        assertTrue(MorphTargets.definitions.any { it.id == "nose_width" })
        assertTrue(MorphTargets.definitions.any { it.id == "hip_width" })
        assertTrue(MorphTargets.definitions.all { it.affectedMeshes.isNotEmpty() })
    }
}
