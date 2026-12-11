package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

/**
 * Versioned, UI-independent source of truth for a procedural character.
 *
 * This first schema deliberately stores stable enum keys as strings so that old
 * serialized projects can be migrated without depending on Kotlin enum ordinals.
 */
@Serializable
data class CharacterDefinition(
    val id: String,
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val name: String,
    val category: CharacterCategory = CharacterCategory.HUMAN,
    val body: CharacterBodyDefinition = CharacterBodyDefinition(),
    val appearance: CharacterAppearanceDefinition = CharacterAppearanceDefinition(),
    val morphWeights: Map<String, Float> = emptyMap(),
    val tags: Set<String> = emptySet(),
    /** Stable, persisted association with the character's skeleton profile. */
    val skeletonProfile: CharacterSkeletonProfileReference? = null,
    /** Persisted weighted facial deformation rig bound to the character's editable mesh. */
    val facialRig: FacialRigComponent? = null,
    /** Immutable bind surface used to reevaluate facial controls without cumulative deformation. */
    val facialBindMesh: EditableMesh? = null,
    /** Persisted facial morph targets and their active expression weights. */
    val facialBlendShapes: FacialBlendShapeComponent? = null,
    /** Anatomical skeletal facial rig bound to the same immutable head surface. */
    val anatomicalFacialRig: AnatomicalFacialRig? = null,
    val anatomicalFacialBindMesh: EditableMesh? = null,
    val anatomicalFacialPose: List<FacialJointPose> = emptyList(),
    val anatomicalFacialActionUnits: Map<String, Float> = emptyMap()
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 2
    }
}

@Serializable
enum class CharacterCategory { HUMAN, MILITARY, FANTASY, STYLIZED }

@Serializable
data class CharacterBodyDefinition(
    val heightMeters: Float = 1.8f,
    val headWidth: Float = 1f,
    val headHeight: Float = 1f,
    val headDepth: Float = 1f,
    val shoulderWidth: Float = 1f,
    val chestWidth: Float = 1f,
    val chestDepth: Float = 1f,
    val waistWidth: Float = 1f,
    val waistDepth: Float = 1f,
    val hipWidth: Float = 1f,
    val hipDepth: Float = 1f,
    val neckWidth: Float = 1f,
    val neckLength: Float = 1f,
    val shoulderDepth: Float = 1f,
    val upperArmLength: Float = 1f,
    val forearmLength: Float = 1f,
    val upperArmWidth: Float = 1f,
    val forearmWidth: Float = 1f,
    val upperLegLength: Float = 1f,
    val lowerLegLength: Float = 1f,
    val thighWidth: Float = 1f,
    val calfWidth: Float = 1f,
    val armLength: Float = 1f,
    val legLength: Float = 1f,
    val muscularity: Float = 0.35f,
    val bodyFat: Float = 0.25f
) {
    fun toLegacyProportions() = HumanBodyProportions(
        height = heightMeters,
        headWidth = headWidth,
        headHeight = headHeight,
        headDepth = headDepth,
        shoulderWidth = shoulderWidth,
        chestWidth = chestWidth,
        chestDepth = chestDepth,
        waistWidth = waistWidth,
        waistDepth = waistDepth,
        hipWidth = hipWidth,
        hipDepth = hipDepth,
        neckWidth = neckWidth,
        neckLength = neckLength,
        shoulderDepth = shoulderDepth,
        upperArmLength = upperArmLength,
        forearmLength = forearmLength,
        upperArmWidth = upperArmWidth,
        forearmWidth = forearmWidth,
        upperLegLength = upperLegLength,
        lowerLegLength = lowerLegLength,
        thighWidth = thighWidth,
        calfWidth = calfWidth,
        armLength = armLength,
        legLength = legLength,
        muscularity = muscularity,
        bodyFat = bodyFat
    )
}

@Serializable
data class CharacterAppearanceDefinition(
    val style: String = "REALISTIC",
    val clothing: String = "BLUE",
    val skinTone: String = "MEDIUM",
    val hairStyle: String = "SHORT",
    val hairColor: String = "BLACK",
    val outfitStyle: String = "CASUAL",
    val facialShape: String = "OVAL",
    val eyeShape: String = "ALMOND",
    val beardStyle: String = "NONE"
)

data class CharacterValidationResult(
    val errors: List<String>,
    val warnings: List<String>
) {
    val isValid: Boolean get() = errors.isEmpty()
}

data class CharacterBuildReport(
    val characterId: String,
    val schemaVersion: Int,
    val generator: String,
    val primitiveCount: Int,
    val vertexCount: Int,
    val triangleCount: Int,
    val materialNames: List<String>,
    val warnings: List<String>
)

sealed interface CharacterBuildResult {
    data class Success(
        val asset: GltfModel,
        val report: CharacterBuildReport
    ) : CharacterBuildResult

    data class Failure(val errors: List<String>) : CharacterBuildResult
}

/**
 * Real procedural build entry point. It validates the persisted definition and
 * delegates mesh creation to the existing geometry generator; it does not claim
 * to provide cinematic shaders, 8K texture synthesis, retopology or rigging yet.
 */
object CharacterBuildService {
    const val GENERATOR_ID = "gplatform.procedural-character.v1"

    fun validate(definition: CharacterDefinition): CharacterValidationResult {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        if (definition.id.isBlank()) errors += "Character id must not be blank."
        if (definition.name.isBlank()) errors += "Character name must not be blank."
        if (definition.schemaVersion != CharacterDefinition.CURRENT_SCHEMA_VERSION) {
            errors += "Unsupported character schema version: ${definition.schemaVersion}."
        }

        val body = definition.body
        val multipliers = listOf(
            body.headWidth, body.headHeight, body.headDepth, body.shoulderWidth,
            body.chestWidth, body.chestDepth, body.waistWidth, body.waistDepth,
            body.hipWidth, body.hipDepth, body.neckWidth, body.neckLength, body.shoulderDepth,
            body.upperArmLength, body.forearmLength, body.upperArmWidth, body.forearmWidth,
            body.upperLegLength, body.lowerLegLength, body.thighWidth, body.calfWidth,
            body.armLength, body.legLength
        )
        if (!body.heightMeters.isFinite() || body.heightMeters !in 1.35f..2.25f) {
            errors += "Body height must be between 1.35m and 2.25m."
        }
        if (multipliers.any { !it.isFinite() || it !in 0.55f..1.6f }) {
            errors += "Body region multipliers must be finite and between 0.55 and 1.6."
        }
        if (!body.muscularity.isFinite() || body.muscularity !in 0f..1f) {
            errors += "Muscularity must be between 0 and 1."
        }
        if (!body.bodyFat.isFinite() || body.bodyFat !in 0f..1f) {
            errors += "Body fat must be between 0 and 1."
        }

        validateEnum<CharacterStyle>(definition.appearance.style, "style", errors)
        validateEnum<CharacterClothing>(definition.appearance.clothing, "clothing", errors)
        validateEnum<CharacterSkinTone>(definition.appearance.skinTone, "skinTone", errors)
        validateEnum<CharacterHairStyle>(definition.appearance.hairStyle, "hairStyle", errors)
        validateEnum<CharacterHairColor>(definition.appearance.hairColor, "hairColor", errors)
        validateEnum<CharacterOutfitStyle>(definition.appearance.outfitStyle, "outfitStyle", errors)
        validateEnum<CharacterFacialShape>(definition.appearance.facialShape, "facialShape", errors)
        validateEnum<CharacterEyeShape>(definition.appearance.eyeShape, "eyeShape", errors)
        validateEnum<CharacterBeardStyle>(definition.appearance.beardStyle, "beardStyle", errors)

        val knownMorphs = MorphTargets.definitions.map { it.id }.toSet()
        definition.morphWeights.forEach { (id, weight) ->
            if (id !in knownMorphs) errors += "Unknown morph target: $id."
            if (!weight.isFinite() || weight !in 0f..1f) {
                errors += "Morph weight '$id' must be finite and between 0 and 1."
            }
        }
        val facialBind = definition.facialBindMesh
        val anatomicalBind = definition.anatomicalFacialBindMesh
        val anatomicalRig = definition.anatomicalFacialRig
        val supportedActionUnits = setOf("AU1", "AU2", "AU4", "AU5", "AU6", "AU7", "AU9", "AU10", "AU12", "AU15", "AU17", "AU20", "AU23", "AU25", "AU26", "AU27")
        definition.anatomicalFacialActionUnits.forEach { (id, weight) ->
            if (id !in supportedActionUnits) errors += "Unsupported facial Action Unit: $id."
            if (!weight.isFinite() || weight !in 0f..1f) errors += "Facial Action Unit '$id' must be between 0 and 1."
        }
        if ((anatomicalRig != null) != (anatomicalBind != null)) {
            errors += "Anatomical facial rig and its immutable bind mesh must be stored together."
        }
        if (anatomicalBind != null) {
            if (anatomicalBind.vertices.size < 4 || anatomicalBind.indices.size < 3) {
                errors += "Anatomical facial bind mesh does not contain a valid editable surface."
            }
            if (anatomicalRig != null && anatomicalRig.weights.vertexCount != anatomicalBind.vertices.size) {
                errors += "Anatomical facial skin weights do not match the bind mesh vertex count."
            }
            if (anatomicalRig != null && definition.anatomicalFacialPose.size != anatomicalRig.joints.size) {
                errors += "Anatomical facial pose count does not match the skeleton joint count."
            }
            if (facialBind != null && (facialBind.indices != anatomicalBind.indices || facialBind.quadFaces != anatomicalBind.quadFaces)) {
                errors += "Facial and anatomical bind meshes must use identical topology."
            }
        } else if (definition.anatomicalFacialPose.isNotEmpty()) {
            errors += "Anatomical facial poses cannot exist without an anatomical facial rig."
        }
        if ((definition.facialRig != null || definition.facialBlendShapes != null) && facialBind == null) {
            errors += "Facial rig and blend shapes require their immutable facial bind mesh."
        }
        if (facialBind != null) {
            if (facialBind.vertices.size < 4 || facialBind.indices.size < 3) {
                errors += "Facial bind mesh does not contain a valid editable surface."
            }
            if (definition.facialRig?.bindVertexCount?.let { it != facialBind.vertices.size } == true) {
                errors += "Facial rig vertex count does not match its bind mesh."
            }
            if (definition.facialBlendShapes?.bindVertexCount?.let { it != facialBind.vertices.size } == true) {
                errors += "Facial blend-shape vertex count does not match its bind mesh."
            }
        }
        if (definition.category == CharacterCategory.MILITARY) {
            warnings += "Military equipment and clothing are not part of this procedural build slice yet."
        }
        if (definition.tags.any { it.isBlank() }) errors += "Character tags must not contain blank values."

        return CharacterValidationResult(errors.distinct(), warnings)
    }

    fun build(definition: CharacterDefinition): CharacterBuildResult {
        val validation = validate(definition)
        if (!validation.isValid) return CharacterBuildResult.Failure(validation.errors)

        return try {
            val appearance = definition.appearance
            val asset = ProceduralCharacterGenerator.create(
                style = enumValueOf<CharacterStyle>(appearance.style),
                clothing = enumValueOf<CharacterClothing>(appearance.clothing),
                skinTone = enumValueOf<CharacterSkinTone>(appearance.skinTone),
                hairStyle = enumValueOf<CharacterHairStyle>(appearance.hairStyle),
                hairColor = enumValueOf<CharacterHairColor>(appearance.hairColor),
                outfitStyle = enumValueOf<CharacterOutfitStyle>(appearance.outfitStyle),
                bodyProportions = definition.body.toLegacyProportions(),
                morphWeights = definition.morphWeights,
                facialShape = enumValueOf<CharacterFacialShape>(appearance.facialShape),
                eyeShape = enumValueOf<CharacterEyeShape>(appearance.eyeShape),
                beardStyle = enumValueOf<CharacterBeardStyle>(appearance.beardStyle)
            )
            CharacterBuildResult.Success(
                asset = asset,
                report = CharacterBuildReport(
                    characterId = definition.id,
                    schemaVersion = definition.schemaVersion,
                    generator = GENERATOR_ID,
                    primitiveCount = asset.primitives.size,
                    vertexCount = asset.vertexCount,
                    triangleCount = asset.triangleCount,
                    materialNames = asset.primitives.map { it.material.name }.distinct(),
                    warnings = validation.warnings + asset.warnings
                )
            )
        } catch (failure: IllegalArgumentException) {
            CharacterBuildResult.Failure(listOf(failure.message ?: "Character build validation failed."))
        } catch (failure: IllegalStateException) {
            CharacterBuildResult.Failure(listOf(failure.message ?: "Character build failed."))
        }
    }

    private inline fun <reified T : Enum<T>> validateEnum(
        value: String,
        field: String,
        errors: MutableList<String>
    ) {
        if (enumValues<T>().none { it.name == value }) {
            errors += "Unsupported $field value: $value."
        }
    }
}
