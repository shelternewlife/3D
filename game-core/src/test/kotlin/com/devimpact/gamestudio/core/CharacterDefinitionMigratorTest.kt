package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class CharacterDefinitionMigratorTest {
    @Test fun migratesLegacyNestedProportionsWithoutDroppingAnatomicalControls() {
        val outcome = CharacterDefinitionMigrator.migrateLegacyJson(
            """
            {
              "version": 0,
              "id": "old-human-7",
              "name": "Legacy Soldier",
              "category": "MILITARY",
              "bodyProportions": {
                "height": 1.91,
                "headWidth": 1.08,
                "neckLength": 1.12,
                "shoulderDepth": 1.14,
                "upperArmLength": 1.09,
                "forearmWidth": 0.91,
                "upperLegLength": 1.06,
                "lowerLegLength": 0.97,
                "thighWidth": 1.11,
                "calfWidth": 0.93,
                "armLength": 1.03,
                "legLength": 0.98,
                "muscularity": 0.72,
                "bodyFat": 0.18
              },
              "appearance": {
                "style": "REALISTIC",
                "clothing": "GREEN",
                "skinTone": "DARK",
                "hairStyle": "SHORT",
                "hairColor": "BLACK",
                "outfitStyle": "JACKET"
              },
              "morphWeights": {"jaw_width": 0.4},
              "tags": ["legacy", "military"]
            }
            """.trimIndent()
        )

        assertTrue("Migration failed: $outcome", outcome is CharacterDefinitionMigrationOutcome.Success)
        val migrated = (outcome as CharacterDefinitionMigrationOutcome.Success).result
        assertEquals(0, migrated.sourceSchemaVersion)
        assertEquals(CharacterDefinition.CURRENT_SCHEMA_VERSION, migrated.definition.schemaVersion)
        assertEquals("old-human-7", migrated.definition.id)
        assertEquals(CharacterCategory.MILITARY, migrated.definition.category)
        assertEquals(1.91f, migrated.definition.body.heightMeters, 0.0001f)
        assertEquals(1.12f, migrated.definition.body.neckLength, 0.0001f)
        assertEquals(1.14f, migrated.definition.body.shoulderDepth, 0.0001f)
        assertEquals(1.09f, migrated.definition.body.upperArmLength, 0.0001f)
        assertEquals(0.91f, migrated.definition.body.forearmWidth, 0.0001f)
        assertEquals(1.06f, migrated.definition.body.upperLegLength, 0.0001f)
        assertEquals(0.97f, migrated.definition.body.lowerLegLength, 0.0001f)
        assertEquals(1.11f, migrated.definition.body.thighWidth, 0.0001f)
        assertEquals(0.93f, migrated.definition.body.calfWidth, 0.0001f)
        assertEquals(0.72f, migrated.definition.body.muscularity, 0.0001f)
        assertEquals("GREEN", migrated.definition.appearance.clothing)
        assertEquals(0.4f, migrated.definition.morphWeights.getValue("jaw_width"), 0.0001f)
        assertTrue(migrated.definition.tags.containsAll(setOf("legacy", "military")))
        assertTrue(CharacterBuildService.build(migrated.definition) is CharacterBuildResult.Success)
    }

    @Test fun migratesOldFlatFieldLayoutAndDefaultsMissingFields() {
        val outcome = CharacterDefinitionMigrator.migrateLegacyJson(
            """{"name":"Old Flat","height":1.75,"shoulderWidth":1.2,"clothingColor":"RED","hair":"LONG"}"""
        )
        assertTrue(outcome is CharacterDefinitionMigrationOutcome.Success)
        val definition = (outcome as CharacterDefinitionMigrationOutcome.Success).result.definition
        assertEquals(1.75f, definition.body.heightMeters, 0.0001f)
        assertEquals(1.2f, definition.body.shoulderWidth, 0.0001f)
        assertEquals("RED", definition.appearance.clothing)
        assertEquals("LONG", definition.appearance.hairStyle)
        assertEquals("Migrated Character".takeIf { false } ?: "Old Flat", definition.name)
    }

    @Test fun rejectsFutureSchemaAndInvalidLegacyMeasurements() {
        val future = CharacterDefinitionMigrator.migrateLegacyJson("""{"schemaVersion":99,"name":"Future"}""")
        assertTrue(future is CharacterDefinitionMigrationOutcome.Failure)
        val invalid = CharacterDefinitionMigrator.migrateLegacyJson("""{"name":"Invalid","height":4.0}""")
        assertTrue(invalid is CharacterDefinitionMigrationOutcome.Failure)
    }

    @Test fun directLegacyModelAdapterPreservesEveryProportion() {
        val old = HumanBodyProportions(
            height = 1.88f, neckWidth = 1.08f, neckLength = 1.13f,
            shoulderDepth = 1.12f, upperArmLength = 1.09f, forearmLength = 0.94f,
            upperArmWidth = 1.07f, forearmWidth = 0.92f, upperLegLength = 1.05f,
            lowerLegLength = 0.96f, thighWidth = 1.1f, calfWidth = 0.9f,
            armLength = 1.02f, legLength = 0.98f
        )
        val migrated = CharacterDefinitionMigrator.fromLegacy("legacy", "Legacy", old)
        assertEquals(old, migrated.body.toLegacyProportions())
    }
}
