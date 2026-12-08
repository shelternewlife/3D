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
    fun asymmetricEyeMorphsOnlyAffectTheSelectedSide() {
        val base = ProceduralCharacterGenerator.create()
        val left = MorphTargets.buildTargets(base).first { it.id == "left_eye_width" }
        val skin = base.primitives.first { it.name == "skin" }
        val deltas = left.primitiveDeltas.getValue("skin")
        assertTrue(deltas.indices.any { skin.vertices[it].position.x < 0f && deltas[it].x != 0f })
        assertTrue(deltas.indices.filter { skin.vertices[it].position.x > 0f }.all { deltas[it] == Vec3() })
        assertTrue(left.primitiveDeltas.getValue("eye-white").any { it.x != 0f })
        assertTrue(left.primitiveDeltas.getValue("pupil").any { it.x != 0f })
    }

    @Test
    fun detailedFacialPromptControlsAreParsedInEnglishAndArabic() {
        val spec = PromptParser.parse(
            "eye width 0.65, left eye width 0.8, عرض العين اليمنى 0.45, nose tip projection 0.7, امتلاء الشفة العليا 0.55"
        )
        assertEquals(0.65f, spec.morphWeights["eye_width"])
        assertEquals(0.8f, spec.morphWeights["left_eye_width"])
        assertEquals(0.45f, spec.morphWeights["right_eye_width"])
        assertEquals(0.7f, spec.morphWeights["nose_tip_projection"])
        assertEquals(0.55f, spec.morphWeights["upper_lip_fullness"])
        assertEquals(0.6f, spec.morphWeights["mouth_corner_drop"])
    }

    @Test
    fun generatedFaceContainsNoseAndSeparateLipGeometry() {
        val model = ProceduralCharacterGenerator.create()
        val skin = model.primitives.first { it.name == "skin" }
        val lips = model.primitives.first { it.name == "lips" }
        assertTrue(skin.vertices.any { it.position.z < -0.17f && it.position.y > 1.55f })
        assertTrue(lips.vertices.size > 0)
        val noseChanged = MorphTargets.apply(model, mapOf("nose_tip_projection" to 1f))
        val lipsChanged = MorphTargets.apply(model, mapOf("upper_lip_fullness" to 1f))
        assertNotEquals(skin.vertices, noseChanged.primitives.first { it.name == "skin" }.vertices)
        assertNotEquals(lips.vertices, lipsChanged.primitives.first { it.name == "lips" }.vertices)
        assertTrue(MorphTargets.definitions.filter { it.category == "Face" }.size >= 35)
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
        val meshNames = ProceduralCharacterGenerator.create().primitives.map { it.name }.toSet()
        assertTrue(MorphTargets.definitions.all { target -> target.affectedMeshes.any { it in meshNames } })
    }
}
