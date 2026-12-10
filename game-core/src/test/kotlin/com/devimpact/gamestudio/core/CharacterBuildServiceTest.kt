package com.devimpact.gamestudio.core

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class CharacterBuildServiceTest {
    @Test fun definitionRoundTripsWithoutEditorState() {
        val original = CharacterDefinition(
            id = "character-test-001",
            name = "Test human",
            body = CharacterBodyDefinition(heightMeters = 1.92f, shoulderWidth = 1.12f),
            appearance = CharacterAppearanceDefinition(hairStyle = "LONG"),
            tags = setOf("test", "human")
        )

        val json = Json.encodeToString(original)
        val restored = Json.decodeFromString<CharacterDefinition>(json)

        assertEquals(original, restored)
    }

    @Test fun buildProducesRealIndexedGeometryAndReport() {
        val result = CharacterBuildService.build(
            CharacterDefinition(
                id = "build-test-001",
                name = "Build test",
                body = CharacterBodyDefinition(heightMeters = 1.9f),
                appearance = CharacterAppearanceDefinition(
                    clothing = "GREEN",
                    hairStyle = "CURLY",
                    outfitStyle = "JACKET"
                )
            )
        )

        assertTrue("Expected successful procedural build, got $result", result is CharacterBuildResult.Success)
        val success = result as CharacterBuildResult.Success
        assertTrue(success.asset.primitives.isNotEmpty())
        assertTrue(success.asset.vertexCount > 0)
        assertTrue(success.asset.triangleCount > 0)
        assertTrue(success.asset.primitives.all { primitive ->
            primitive.vertices.isNotEmpty() &&
                primitive.indices.isNotEmpty() &&
                primitive.indices.all { it in primitive.vertices.indices }
        })
        assertEquals(success.asset.vertexCount, success.report.vertexCount)
        assertEquals(success.asset.triangleCount, success.report.triangleCount)
        assertEquals("build-test-001", success.report.characterId)
    }

    @Test fun invalidDefinitionFailsBeforeGeometryGeneration() {
        val result = CharacterBuildService.build(
            CharacterDefinition(
                id = "",
                name = "Invalid",
                body = CharacterBodyDefinition(heightMeters = 3.4f),
                appearance = CharacterAppearanceDefinition(style = "UNSUPPORTED")
            )
        )

        assertTrue(result is CharacterBuildResult.Failure)
        val errors = (result as CharacterBuildResult.Failure).errors
        assertTrue(errors.any { it.contains("id") })
        assertTrue(errors.any { it.contains("height") })
        assertTrue(errors.any { it.contains("style") })
    }

    @Test fun militaryCategoryReportsUnimplementedEquipmentInsteadOfPretending() {
        val validation = CharacterBuildService.validate(
            CharacterDefinition(
                id = "military-test",
                name = "Military prototype",
                category = CharacterCategory.MILITARY
            )
        )

        assertTrue(validation.isValid)
        assertTrue(validation.warnings.any { it.contains("Military equipment") })
    }

    @Test fun morphWeightsAreValidatedAgainstRegisteredTargets() {
        val invalid = CharacterBuildService.validate(
            CharacterDefinition(
                id = "morph-test",
                name = "Morph test",
                morphWeights = mapOf("not-a-real-morph" to 0.5f, "jaw_width" to 1.5f)
            )
        )

        assertFalse(invalid.isValid)
        assertTrue(invalid.errors.any { it.contains("Unknown morph target") })
        assertTrue(invalid.errors.any { it.contains("jaw_width") })
    }
}
