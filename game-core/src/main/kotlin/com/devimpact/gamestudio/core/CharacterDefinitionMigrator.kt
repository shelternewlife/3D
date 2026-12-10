package com.devimpact.gamestudio.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull

/**
 * Converts pre-CharacterDefinition character documents into the current, versioned
 * definition. Legacy body controls are copied one-for-one; no geometry is generated
 * until the migrated definition is validated/built by CharacterBuildService.
 */
data class CharacterDefinitionMigrationResult(
    val definition: CharacterDefinition,
    val sourceSchemaVersion: Int,
    val warnings: List<String>,
    val migratedFields: Set<String>
)

sealed interface CharacterDefinitionMigrationOutcome {
    data class Success(val result: CharacterDefinitionMigrationResult) : CharacterDefinitionMigrationOutcome
    data class Failure(val errors: List<String>) : CharacterDefinitionMigrationOutcome
}

object CharacterDefinitionMigrator {
    private val json = Json { isLenient = true; ignoreUnknownKeys = true }

    fun migrateLegacyJson(source: String): CharacterDefinitionMigrationOutcome {
        val root = try {
            json.parseToJsonElement(source) as? JsonObject
                ?: return CharacterDefinitionMigrationOutcome.Failure(listOf("Legacy character document must be a JSON object."))
        } catch (failure: Exception) {
            return CharacterDefinitionMigrationOutcome.Failure(
                listOf("Legacy character JSON is invalid: ${failure.message ?: "parse error"}")
            )
        }

        return try {
            val sourceVersion = root.int("schemaVersion") ?: root.int("version") ?: 0
            require(sourceVersion in 0..CharacterDefinition.CURRENT_SCHEMA_VERSION) {
                "Legacy character schema version $sourceVersion is newer than the supported version."
            }
            val body = root.obj("body") ?: root.obj("bodyProportions") ?: root.obj("proportions") ?: root
            val appearance = root.obj("appearance") ?: root
            val migrated = linkedSetOf<String>()
            val warnings = mutableListOf<String>()

            fun bodyFloat(name: String, legacyName: String = name, default: Float = 1f): Float {
                val value = body.float(legacyName) ?: root.float(legacyName) ?: default
                if (body.containsKey(legacyName) || root.containsKey(legacyName)) migrated += "body.$name"
                return value
            }
            fun appearanceString(name: String, vararg aliases: String): String {
                val raw = (listOf(name) + aliases).firstNotNullOfOrNull { key ->
                    appearance.string(key) ?: root.string(key)
                } ?: return ""
                migrated += "appearance.$name"
                return raw.trim().uppercase().replace('-', '_').replace(' ', '_')
            }
            fun <T : Enum<T>> enumValue(raw: String, default: T, field: String): String {
                if (raw.isBlank()) return default.name
                val candidate = raw.uppercase().replace('-', '_').replace(' ', '_')
                val resolved = default.javaClass.enumConstants.firstOrNull { (it as Enum<*>).name == candidate }
                if (resolved == null) {
                    warnings += "Legacy $field value '$raw' is not supported; defaulted to ${default.name}."
                    return default.name
                }
                return resolved.name
            }

            val name = root.string("name")?.takeIf { it.isNotBlank() }
                ?: root.string("characterName")?.takeIf { it.isNotBlank() }
                ?: "Migrated Character"
            val id = root.string("id")?.takeIf { it.isNotBlank() }
                ?: "migrated-" + name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifBlank { "character" }
            if (root.string("id") == null) warnings += "Legacy document had no id; a stable id was generated from its name."
            val height = body.float("height") ?: body.float("heightMeters")
                ?: root.float("height") ?: root.float("heightMeters") ?: 1.8f
            migrated += "body.heightMeters"

            val bodyDefinition = CharacterBodyDefinition(
                heightMeters = height,
                headWidth = bodyFloat("headWidth"),
                headHeight = bodyFloat("headHeight"),
                headDepth = bodyFloat("headDepth"),
                shoulderWidth = bodyFloat("shoulderWidth"),
                chestWidth = bodyFloat("chestWidth"),
                chestDepth = bodyFloat("chestDepth"),
                waistWidth = bodyFloat("waistWidth"),
                waistDepth = bodyFloat("waistDepth"),
                hipWidth = bodyFloat("hipWidth"),
                hipDepth = bodyFloat("hipDepth"),
                neckWidth = bodyFloat("neckWidth"),
                neckLength = bodyFloat("neckLength"),
                shoulderDepth = bodyFloat("shoulderDepth"),
                upperArmLength = bodyFloat("upperArmLength"),
                forearmLength = bodyFloat("forearmLength"),
                upperArmWidth = bodyFloat("upperArmWidth"),
                forearmWidth = bodyFloat("forearmWidth"),
                upperLegLength = bodyFloat("upperLegLength"),
                lowerLegLength = bodyFloat("lowerLegLength"),
                thighWidth = bodyFloat("thighWidth"),
                calfWidth = bodyFloat("calfWidth"),
                armLength = bodyFloat("armLength"),
                legLength = bodyFloat("legLength"),
                muscularity = bodyFloat("muscularity", default = 0.35f),
                bodyFat = bodyFloat("bodyFat", default = 0.25f)
            )

            val style = enumValue<CharacterStyle>(appearanceString("style", "characterStyle"), CharacterStyle.REALISTIC, "style")
            val clothing = enumValue<CharacterClothing>(appearanceString("clothing", "clothingColor"), CharacterClothing.BLUE, "clothing")
            val skinTone = enumValue<CharacterSkinTone>(appearanceString("skinTone", "skin"), CharacterSkinTone.MEDIUM, "skin tone")
            val hairStyle = enumValue<CharacterHairStyle>(appearanceString("hairStyle", "hair"), CharacterHairStyle.SHORT, "hair style")
            val hairColor = enumValue<CharacterHairColor>(appearanceString("hairColor"), CharacterHairColor.BLACK, "hair color")
            val outfitStyle = enumValue<CharacterOutfitStyle>(appearanceString("outfitStyle", "outfit"), CharacterOutfitStyle.CASUAL, "outfit")
            val facialShape = enumValue<CharacterFacialShape>(appearanceString("facialShape"), CharacterFacialShape.OVAL, "facial shape")
            val eyeShape = enumValue<CharacterEyeShape>(appearanceString("eyeShape"), CharacterEyeShape.ALMOND, "eye shape")
            val beardStyle = enumValue<CharacterBeardStyle>(appearanceString("beardStyle"), CharacterBeardStyle.NONE, "beard style")

            val categoryRaw = root.string("category")?.uppercase()
            val category = categoryRaw?.let { raw ->
                CharacterCategory.values().firstOrNull { it.name == raw }
                    ?: run { warnings += "Legacy category '$raw' is unknown; defaulted to HUMAN."; CharacterCategory.HUMAN }
            } ?: CharacterCategory.HUMAN
            val morphs = root.obj("morphWeights")?.mapNotNull { (key, value) ->
                value.jsonFloatOrNull()?.let { key to it }
            }?.toMap().orEmpty()
            val tags = root.array("tags")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.toSet().orEmpty()

            val knownRoot = setOf(
                "id", "name", "characterName", "schemaVersion", "version", "category", "body", "bodyProportions",
                "proportions", "appearance", "style", "characterStyle", "clothing", "clothingColor", "skinTone",
                "skin", "hairStyle", "hair", "hairColor", "outfitStyle", "outfit", "facialShape", "eyeShape",
                "beardStyle", "morphWeights", "tags"
            ) + setOf(
                "height", "heightMeters", "headWidth", "headHeight", "headDepth", "neckWidth", "neckLength",
                "shoulderWidth", "shoulderDepth", "chestWidth", "chestDepth", "waistWidth", "waistDepth",
                "hipWidth", "hipDepth", "upperArmLength", "forearmLength", "upperArmWidth", "forearmWidth",
                "upperLegLength", "lowerLegLength", "thighWidth", "calfWidth", "armLength", "legLength",
                "muscularity", "bodyFat"
            )
            val unknown = root.keys - knownRoot
            if (unknown.isNotEmpty()) warnings += "Unmapped legacy fields were ignored: ${unknown.sorted().joinToString()}."

            val definition = CharacterDefinition(
                id = id,
                schemaVersion = CharacterDefinition.CURRENT_SCHEMA_VERSION,
                name = name,
                category = category,
                body = bodyDefinition,
                appearance = CharacterAppearanceDefinition(
                    style, clothing, skinTone, hairStyle, hairColor, outfitStyle, facialShape, eyeShape, beardStyle
                ),
                morphWeights = morphs,
                tags = tags
            )
            val validation = CharacterBuildService.validate(definition)
            require(validation.isValid) { validation.errors.joinToString("; ") }
            warnings += validation.warnings
            CharacterDefinitionMigrationOutcome.Success(
                CharacterDefinitionMigrationResult(definition, sourceVersion, warnings.distinct(), migrated)
            )
        } catch (failure: Exception) {
            CharacterDefinitionMigrationOutcome.Failure(
                listOf("Legacy character migration failed: ${failure.message ?: "invalid legacy values"}")
            )
        }
    }

    /** Direct adapter for projects that still hold the old in-memory model. */
    fun fromLegacy(
        id: String,
        name: String,
        proportions: HumanBodyProportions,
        style: CharacterStyle = CharacterStyle.REALISTIC,
        clothing: CharacterClothing = CharacterClothing.BLUE,
        skinTone: CharacterSkinTone = CharacterSkinTone.MEDIUM,
        hairStyle: CharacterHairStyle = CharacterHairStyle.SHORT,
        hairColor: CharacterHairColor = CharacterHairColor.BLACK,
        outfitStyle: CharacterOutfitStyle = CharacterOutfitStyle.CASUAL,
        category: CharacterCategory = CharacterCategory.HUMAN,
        morphWeights: Map<String, Float> = emptyMap(),
        tags: Set<String> = emptySet()
    ): CharacterDefinition = CharacterDefinition(
        id = id,
        name = name,
        category = category,
        body = CharacterBodyDefinition(
            heightMeters = proportions.height,
            headWidth = proportions.headWidth, headHeight = proportions.headHeight, headDepth = proportions.headDepth,
            shoulderWidth = proportions.shoulderWidth, shoulderDepth = proportions.shoulderDepth,
            chestWidth = proportions.chestWidth, chestDepth = proportions.chestDepth,
            waistWidth = proportions.waistWidth, waistDepth = proportions.waistDepth,
            hipWidth = proportions.hipWidth, hipDepth = proportions.hipDepth,
            neckWidth = proportions.neckWidth, neckLength = proportions.neckLength,
            upperArmLength = proportions.upperArmLength, forearmLength = proportions.forearmLength,
            upperArmWidth = proportions.upperArmWidth, forearmWidth = proportions.forearmWidth,
            upperLegLength = proportions.upperLegLength, lowerLegLength = proportions.lowerLegLength,
            thighWidth = proportions.thighWidth, calfWidth = proportions.calfWidth,
            armLength = proportions.armLength, legLength = proportions.legLength,
            muscularity = proportions.muscularity, bodyFat = proportions.bodyFat
        ),
        appearance = CharacterAppearanceDefinition(
            style.name, clothing.name, skinTone.name, hairStyle.name, hairColor.name, outfitStyle.name
        ),
        morphWeights = morphWeights,
        tags = tags
    )

    private fun JsonObject.obj(key: String) = this[key] as? JsonObject
    private fun JsonObject.array(key: String) = this[key] as? JsonArray
    private fun JsonObject.string(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.float(key: String) = (this[key] as? JsonPrimitive)?.floatOrNull
    private fun JsonObject.int(key: String) = (this[key] as? JsonPrimitive)?.intOrNull
    private fun JsonElement.jsonFloatOrNull() = (this as? JsonPrimitive)?.floatOrNull
}
