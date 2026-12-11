package com.devimpact.gamestudio.desktop

import com.devimpact.gamestudio.core.AutoRigComponent
import com.devimpact.gamestudio.core.CharacterBuildService
import com.devimpact.gamestudio.core.CharacterDefinition
import java.awt.image.BufferedImage
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest
import javax.imageio.ImageIO

internal data class CharacterSchemaDiagnostic(val path: String, val message: String, val severity: DiagnosticSeverity = DiagnosticSeverity.ERROR)

/** Delegates schema rules to the existing authoritative CharacterBuildService. */
internal object CharacterDefinitionSchemaValidator {
    fun validate(definition: CharacterDefinition): List<CharacterSchemaDiagnostic> {
        val result = CharacterBuildService.validate(definition)
        return buildList {
            result.errors.forEach { add(CharacterSchemaDiagnostic(pathFor(it), it)) }
            result.warnings.forEach { add(CharacterSchemaDiagnostic(pathFor(it), it, DiagnosticSeverity.WARNING)) }
        }
    }
    private fun pathFor(message: String): String = when {
        message.contains("schema version", true) -> "schemaVersion"
        message.contains("character id", true) -> "id"
        message.contains("character name", true) -> "name"
        message.contains("height", true) -> "body.heightMeters"
        message.contains("body region", true) -> "body"
        message.contains("morph", true) -> "morphWeights"
        message.contains("style", true) || message.contains("clothing", true) || message.contains("skin", true) ||
            message.contains("hair", true) || message.contains("facial", true) || message.contains("eye", true) ||
            message.contains("beard", true) -> "appearance"
        else -> "definition"
    }
}

internal enum class CharacterSkeletonProfile { GENERIC, HUMAN, HUMANOID }
internal data class SkeletonProfileDiagnostic(val code: String, val message: String, val boneName: String? = null)

/** Non-mutating profile checks over the actual persisted AutoRigComponent. */
internal object CharacterSkeletonProfileValidator {
    private val aliases = mapOf(
        "pelvis" to setOf("pelvis", "hips", "hip"), "spine" to setOf("spine", "spine1", "lowerspine"),
        "chest" to setOf("chest", "upperchest", "spine2"), "neck" to setOf("neck"), "head" to setOf("head"),
        "upperarm_l" to setOf("upperarml", "leftupperarm"), "forearm_l" to setOf("forearml", "lowerarml", "leftforearm", "leftlowerarm"),
        "hand_l" to setOf("handl", "lefthand"), "upperarm_r" to setOf("upperarmr", "rightupperarm"),
        "forearm_r" to setOf("forearmr", "lowerarmr", "rightforearm", "rightlowerarm"), "hand_r" to setOf("handr", "righthand"),
        "thigh_l" to setOf("thighl", "upperlegl", "leftthigh", "leftupperleg"),
        "shin_l" to setOf("shinl", "calfl", "lowerlegl", "leftlowerleg"), "foot_l" to setOf("footl", "leftfoot"),
        "thigh_r" to setOf("thighr", "upperlegr", "rightthigh", "rightupperleg"),
        "shin_r" to setOf("shinr", "calfr", "lowerlegr", "rightlowerleg"), "foot_r" to setOf("footr", "rightfoot")
    )
    fun validate(rig: AutoRigComponent, profile: CharacterSkeletonProfile): List<SkeletonProfileDiagnostic> {
        val out = mutableListOf<SkeletonProfileDiagnostic>()
        val names = rig.bones.map { it.name.lowercase().filter { char -> char.isLetterOrDigit() } }
        if (names.distinct().size != names.size) out += SkeletonProfileDiagnostic("DUPLICATE_BONE_NAME", "Bone names are not unique.")
        val roots = rig.bones.indices.filter { rig.bones[it].parentIndex == -1 }
        if (roots.size != 1) out += SkeletonProfileDiagnostic("ROOT_COUNT", "Expected one root; found " + roots.size + ".")
        rig.bones.forEachIndexed { index, bone ->
            if (bone.parentIndex !in -1 until index) out += SkeletonProfileDiagnostic("INVALID_PARENT", "Parent must precede child.", bone.name)
            val x = bone.tail.x - bone.head.x; val y = bone.tail.y - bone.head.y; val z = bone.tail.z - bone.head.z
            if (x*x + y*y + z*z <= 1.0e-10f) out += SkeletonProfileDiagnostic("ZERO_LENGTH_BONE", "Bone has zero length.", bone.name)
        }
        if (profile == CharacterSkeletonProfile.GENERIC) return out
        val required = if (profile == CharacterSkeletonProfile.HUMAN)
            listOf("pelvis","spine","chest","neck","head","upperarm_l","forearm_l","hand_l","upperarm_r","forearm_r","hand_r","thigh_l","shin_l","foot_l","thigh_r","shin_r","foot_r")
        else listOf("pelvis","spine","head","upperarm_l","forearm_l","upperarm_r","forearm_r","thigh_l","shin_l","thigh_r","shin_r")
        required.forEach { key ->
            val accepted = aliases.getValue(key)
            if (names.none { it in accepted }) out += SkeletonProfileDiagnostic(
                "REQUIRED_BONE_MISSING", "Profile " + profile.name + " requires " + key + " (aliases: " + accepted.sorted().joinToString() + ")."
            )
        }
        return out
    }
}

internal data class TextureDecodeResult(val success: Boolean, val width: Int = 0, val height: Int = 0, val message: String = "")

/** Performs a real ImageIO decode; checks dimensions before allocating decoded pixels. */
internal object TexturePayloadDecoder {
    private const val MAX_BYTES = 64 * 1024 * 1024
    private const val MAX_PIXELS = 64L * 1024L * 1024L
    fun decode(bytes: ByteArray): TextureDecodeResult {
        if (bytes.isEmpty()) return TextureDecodeResult(false, message = "empty payload")
        if (bytes.size > MAX_BYTES) return TextureDecodeResult(false, message = "payload exceeds byte limit")
        val stream = ImageIO.createImageInputStream(ByteArrayInputStream(bytes))
            ?: return TextureDecodeResult(false, message = "image stream could not be created")
        stream.use { input ->
            val readers = ImageIO.getImageReaders(input)
            if (!readers.hasNext()) return TextureDecodeResult(false, message = "no installed decoder recognizes this image")
            val reader = readers.next()
            try {
                reader.setInput(input, false, false)
                val width = reader.getWidth(0); val height = reader.getHeight(0)
                if (width <= 0 || height <= 0) return TextureDecodeResult(false, message = "non-positive dimensions")
                if (width.toLong() * height.toLong() > MAX_PIXELS) return TextureDecodeResult(false, width, height, "pixel limit exceeded")
                val image: BufferedImage = reader.read(0) ?: return TextureDecodeResult(false, width, height, "decoder returned no raster")
                if (image.width != width || image.height != height) return TextureDecodeResult(false, width, height, "raster metadata mismatch")
                return TextureDecodeResult(true, width, height, "decoded")
            } catch (failure: Exception) {
                return TextureDecodeResult(false, message = failure.message ?: failure.javaClass.simpleName)
            } finally { reader.dispose() }
        }
    }
}

internal enum class ExternalAssetState { RESOLVED, MISSING, INVALID, BLOCKED, AMBIGUOUS, UNSUPPORTED }
internal data class ExternalAssetResolution(val state: ExternalAssetState, val file: File? = null, val message: String)

/** Resolves local references only beneath canonical, explicitly authorized roots. */
internal class ExternalAssetResolver(
    private val projectRoot: File, private val additionalRoots: List<File> = emptyList(), private val allowAbsolutePaths: Boolean = false
) {
    fun resolve(reference: String, documentDirectory: File): ExternalAssetResolution {
        if (reference.isBlank()) return ExternalAssetResolution(ExternalAssetState.INVALID, message = "empty reference")
        if (reference.contains("://") || reference.startsWith("data:", true))
            return ExternalAssetResolution(ExternalAssetState.UNSUPPORTED, message = "unsupported URI scheme")
        return try {
            val raw = File(reference)
            if (raw.isAbsolute && !allowAbsolutePaths) return ExternalAssetResolution(ExternalAssetState.BLOCKED, message = "absolute paths disabled")
            val roots = (listOf(documentDirectory, projectRoot) + additionalRoots).map { it.canonicalFile }
            val candidates = if (raw.isAbsolute) listOf(raw.canonicalFile) else roots.map { File(it, reference).canonicalFile }
            if (candidates.any { candidate -> !raw.isAbsolute && roots.none { candidate.toPath().startsWith(it.toPath()) } })
                return ExternalAssetResolution(ExternalAssetState.BLOCKED, message = "path escapes authorized roots")
            val found = candidates.filter { it.isFile }.distinctBy { it.canonicalPath }
            when (found.size) {
                0 -> ExternalAssetResolution(ExternalAssetState.MISSING, message = "asset not found")
                1 -> ExternalAssetResolution(ExternalAssetState.RESOLVED, found.single(), "resolved")
                else -> ExternalAssetResolution(ExternalAssetState.AMBIGUOUS, message = "reference resolves to multiple files")
            }
        } catch (failure: Exception) {
            ExternalAssetResolution(ExternalAssetState.INVALID, message = failure.message ?: failure.javaClass.simpleName)
        }
    }
}

internal enum class CharacterValidationPreset {
    QUICK_CHECK, STANDARD_CHECK, FULL_CHARACTER_AUDIT, HUMAN_SKELETON_AUDIT, HUMANOID_COMPATIBILITY,
    MESH_TOPOLOGY_AUDIT, SKINNING_AND_BIND_POSE_AUDIT, FACIAL_RIG_AUDIT, MATERIAL_AND_TEXTURE_AUDIT,
    EXTERNAL_ASSET_AUDIT, DOCUMENT_INTEGRITY_AUDIT, CUSTOM
}

/** Thread-safe bounded cache. Fingerprints must include validator inputs and dependencies. */
internal class IncrementalValidationCache<V>(private val capacity: Int = 256) {
    private data class Key(val resourceId: String, val validatorId: String, val version: Int, val fingerprint: String)
    private val entries = object : LinkedHashMap<Key, V>(16, .75f, true) {}
    init { require(capacity > 0) }
    @Synchronized fun get(resourceId: String, validatorId: String, version: Int, fingerprint: String): V? =
        entries[Key(resourceId, validatorId, version, fingerprint)]
    @Synchronized fun put(resourceId: String, validatorId: String, version: Int, fingerprint: String, value: V) {
        entries[Key(resourceId, validatorId, version, fingerprint)] = value
        while (entries.size > capacity) entries.remove(entries.keys.first())
    }
    @Synchronized fun invalidateResource(resourceId: String) { entries.keys.removeAll { it.resourceId == resourceId } }
    @Synchronized fun clear() = entries.clear()
    companion object {
        fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
    }
}
