package com.devimpact.gamestudio.core

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class CharacterSchemaMigrationTest {
    private fun definition(version: Int = 1) = CharacterDefinition(
        id = "migration-character",
        schemaVersion = version,
        name = "Migration Character"
    )

    @Test fun migratesV1ToV2AndPreservesStableCharacterData() {
        val original = definition()
        val result = CharacterSchemaMigrationService.migrate(original)
        assertTrue(result is CharacterSchemaMigrationOutcome.Success)
        val success = (result as CharacterSchemaMigrationOutcome.Success).result
        assertEquals(2, success.definition.schemaVersion)
        assertEquals(original.id, success.definition.id)
        assertEquals(original.body, success.definition.body)
        assertNull(success.definition.skeletonProfile)
        assertEquals(listOf("character-definition.v1-to-v2.skeleton-profile-association"), success.report.appliedMigrationIds)
        assertEquals(CharacterSchemaCompatibilityStatus.MIGRATED, success.report.status)
        assertEquals(1, original.schemaVersion)
    }

    @Test fun currentDefinitionsDoNotRunMigrations() {
        val result = CharacterSchemaMigrationService.migrate(definition(2))
        assertTrue(result is CharacterSchemaMigrationOutcome.Success)
        val success = (result as CharacterSchemaMigrationOutcome.Success).result
        assertEquals(CharacterSchemaCompatibilityStatus.CURRENT, success.report.status)
        assertTrue(success.report.appliedMigrationIds.isEmpty())
    }

    @Test fun rejectsFutureSchemaWithoutMutatingInput() {
        val original = definition(99)
        val result = CharacterSchemaMigrationService.migrate(original)
        assertTrue(result is CharacterSchemaMigrationOutcome.Failure)
        val failure = (result as CharacterSchemaMigrationOutcome.Failure)
        assertEquals(CharacterSchemaCompatibilityStatus.UNSUPPORTED_FUTURE_VERSION, failure.report.status)
        assertEquals(99, original.schemaVersion)
    }

    @Test fun registryRejectsDuplicateAndCyclicMigrations() {
        val registry = CharacterSchemaMigrationRegistry(3)
        val transform: (CharacterDefinition) -> CharacterDefinition = { it.copy(schemaVersion = 2) }
        registry.register(CharacterSchemaMigration("one-two", 1, 2, transform))
        try {
            registry.register(CharacterSchemaMigration("one-two-conflict", 1, 2, transform))
            fail("Expected duplicate transition rejection.")
        } catch (_: IllegalArgumentException) { }
        try {
            registry.register(CharacterSchemaMigration("two-one", 2, 1) { it.copy(schemaVersion = 1) })
            fail("Expected cycle rejection.")
        } catch (_: CharacterSchemaMigrationException) { }
        assertEquals(1, registry.registeredMigrations().size)
    }

    @Test fun resolvesDeterministicMultiStepMigrationPath() {
        val registry = CharacterSchemaMigrationRegistry(3)
        registry.register(CharacterSchemaMigration("v1-v2", 1, 2) { it.copy(schemaVersion = 2) })
        registry.register(CharacterSchemaMigration("v2-v3", 2, 3) { it.copy(schemaVersion = 3) })
        assertEquals(listOf("v1-v2", "v2-v3"), registry.resolvePath(1).map { it.id })
    }

    @Test fun registryReportsMissingMigrationPathsInsteadOfSkippingVersions() {
        val registry = CharacterSchemaMigrationRegistry(4)
        registry.register(CharacterSchemaMigration("v2-v3", 2, 3) { it.copy(schemaVersion = 3) })
        try {
            registry.resolvePath(1)
            fail("Expected missing migration path to be reported.")
        } catch (_: CharacterSchemaMigrationException) { }
    }

    @Test fun skeletonProfileReferenceSurvivesDefinitionSerialization() {
        val original = definition(2).copy(skeletonProfile = CharacterSkeletonProfiles.HUMAN)
        val restored = Json.decodeFromString<CharacterDefinition>(Json.encodeToString(original))
        assertEquals(original, restored)
        assertEquals("gplatform.skeleton.human", restored.skeletonProfile?.profileId)
    }

    @Test fun sceneDecodeMigratesLegacyDefinitionAndEncodeWritesCurrentSchema() {
        val legacy = definition(1)
        val document = GameObjectSceneDocument(characterDefinitions = mapOf("scene-character" to legacy))
        val raw = Json.encodeToString(document)
        val decoded = GameObjectSceneStore.decodeDocument(raw)
        assertEquals(2, decoded.characterDefinitions.getValue("scene-character").schemaVersion)
        assertEquals(1, document.characterDefinitions.getValue("scene-character").schemaVersion)
        val encoded = GameObjectSceneStore.encodeDocument(document)
        val restored = GameObjectSceneStore.decodeDocument(encoded)
        assertEquals(2, restored.characterDefinitions.getValue("scene-character").schemaVersion)
    }
}
