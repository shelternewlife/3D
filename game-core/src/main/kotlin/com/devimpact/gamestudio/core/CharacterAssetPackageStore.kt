package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

@Serializable
data class CharacterAssetFile(
    val path: String,
    val sizeBytes: Long,
    val sha256: String
)

@Serializable
enum class CharacterMaterialSlot { BASE_COLOR, NORMAL, METALLIC_ROUGHNESS, OCCLUSION, EMISSIVE }

@Serializable
data class CharacterMaterialAssetBinding(
    val slot: CharacterMaterialSlot,
    val assetPath: String,
    /** "*" applies to every generated material; otherwise this must match a generated material name. */
    val materialName: String = "*",
    val colorSpace: String = if (slot == CharacterMaterialSlot.BASE_COLOR || slot == CharacterMaterialSlot.EMISSIVE) "SRGB" else "LINEAR"
) {
    init { require(materialName.isNotBlank() && (colorSpace == "SRGB" || colorSpace == "LINEAR")) }
}

@Serializable
data class CharacterAssetManifest(
    val format: String = FORMAT_ID,
    val formatVersion: Int = FORMAT_VERSION,
    val definition: CharacterDefinition,
    val generator: String = CharacterBuildService.GENERATOR_ID,
    val assets: List<CharacterAssetFile> = emptyList(),
    /** Independent sculpt/topology result; when present this takes precedence over procedural reconstruction. */
    val editableMesh: EditableMesh? = null,
    /** Explicit mapping from embedded package files to real PBR material texture slots. */
    val materialBindings: List<CharacterMaterialAssetBinding> = emptyList(),
    val eyeMotion: EyeMotionControls = EyeMotionControls(),
    val lipGeometryControls: LipGeometryControls = LipGeometryControls(),
    /** Anatomical musculotendon definitions and editable surface attachment volumes. */
    val muscleAnatomy: List<AnatomicalMuscleDefinition> = emptyList(),
    val muscleAttachments: List<MuscleAttachment> = emptyList(),
    val muscleSettings: MuscleSimulationSettings = MuscleSimulationSettings()
) {
    companion object {
        const val FORMAT_ID = "gplatform.character-package"
        const val FORMAT_VERSION = 2
    }
}

data class LoadedCharacterPackage(
    val manifest: CharacterAssetManifest,
    /** The procedural mesh is rebuilt from the stored source definition on every load. */
    val model: GltfModel,
    /** Embedded asset bytes keyed by their package-relative path. */
    val assets: Map<String, ByteArray>,
    /** Exact saved sculpted topology, UVs, polygon boundaries and crease weights, if supplied. */
    val editableMesh: EditableMesh? = manifest.editableMesh,
    /** Validated slot-to-asset assignments restored from the manifest. */
    val materialBindings: Map<Pair<String, CharacterMaterialSlot>, Pair<String, ByteArray>> =
        manifest.materialBindings.associate { (it.materialName to it.slot) to (it.assetPath to assets.getValue(it.assetPath)) }
)

/**
 * Portable, filesystem-backed character packages.
 *
 * The package stores the editable CharacterDefinition plus real embedded asset bytes.
 * Loading validates hashes and rebuilds the actual mesh through CharacterBuildService;
 * it never trusts a cached preview or silently drops missing assets.
 */
object CharacterAssetPackageStore {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = false }
    private const val MAX_PACKAGE_BYTES = 256L * 1024L * 1024L
    private const val MAX_ASSET_BYTES = 64L * 1024L * 1024L
    private const val MAX_ASSET_COUNT = 512

    fun save(
        target: File,
        definition: CharacterDefinition,
        assets: Map<String, ByteArray> = emptyMap(),
        editableMesh: EditableMesh? = null,
        materialBindings: List<CharacterMaterialAssetBinding> = emptyList(),
        eyeMotion: EyeMotionControls = EyeMotionControls(),
        lipGeometryControls: LipGeometryControls = LipGeometryControls(),
        muscleAnatomy: List<AnatomicalMuscleDefinition> = emptyList(),
        muscleAttachments: List<MuscleAttachment> = emptyList(),
        muscleSettings: MuscleSimulationSettings = MuscleSimulationSettings()
    ): File {
        val canonicalDefinition = when (val migration = CharacterSchemaMigrationService.migrate(definition)) {
            is CharacterSchemaMigrationOutcome.Success -> migration.result.definition
            is CharacterSchemaMigrationOutcome.Failure -> throw IllegalArgumentException(
                "Character schema migration failed before package save: ${migration.errors.joinToString("; ")}"
            )
        }
        val validation = CharacterBuildService.validate(canonicalDefinition)
        require(validation.isValid) { validation.errors.joinToString("; ") }
        val buildCheck = CharacterBuildService.build(canonicalDefinition)
        require(buildCheck is CharacterBuildResult.Success) {
            (buildCheck as? CharacterBuildResult.Failure)?.errors?.joinToString("; ") ?: "Character mesh generation failed."
        }
        val availableMaterialNames = buildCheck.asset.primitives.map { it.material.name }.toSet()
        require(assets.size <= MAX_ASSET_COUNT) { "A character package may contain at most $MAX_ASSET_COUNT assets." }
        var totalBytes = 0L
        val normalizedAssets = assets.toSortedMap().map { (rawPath, bytes) ->
            val path = normalizeAssetPath(rawPath)
            require(bytes.size.toLong() <= MAX_ASSET_BYTES) { "Asset '$path' exceeds the 64 MiB per-file limit." }
            totalBytes += bytes.size
            require(totalBytes <= MAX_PACKAGE_BYTES) { "Character assets exceed the 256 MiB package limit." }
            path to bytes.copyOf()
        }
        require(normalizedAssets.map { it.first }.distinct().size == normalizedAssets.size) {
            "Asset paths must be unique after normalization."
        }

        val normalizedAssetPaths = normalizedAssets.map { it.first }.toSet()
        require(materialBindings.map { it.materialName to it.slot }.distinct().size == materialBindings.size) {
            "Each PBR material slot may be assigned only once."
        }
        val normalizedBindings = materialBindings.map { binding ->
            val path = normalizeAssetPath(binding.assetPath)
            require(path in normalizedAssetPaths) { "Material slot ${binding.slot} references an asset that is not embedded: $path." }
            require(binding.materialName == "*" || binding.materialName in availableMaterialNames) {
                "Material binding references an unknown generated material: ${binding.materialName}."
            }
            binding.copy(assetPath = path)
        }
        require(muscleAnatomy.map { it.id }.distinct().size == muscleAnatomy.size) { "Anatomical muscle ids must be unique." }
        require(muscleAttachments.map { it.id }.distinct().size == muscleAttachments.size) { "Muscle attachment ids must be unique." }
        require(muscleAnatomy.all { definition -> muscleAttachments.any { it.id == definition.id } }) {
            "Every anatomical muscle must have a matching editable surface attachment."
        }
        require(muscleAttachments.all { attachment -> muscleAnatomy.any { it.id == attachment.id } }) {
            "Every saved surface attachment must have an anatomical definition."
        }
        val manifest = CharacterAssetManifest(
            definition = canonicalDefinition,
            assets = normalizedAssets.map { (path, bytes) ->
                CharacterAssetFile(path, bytes.size.toLong(), sha256(bytes))
            },
            editableMesh = editableMesh,
            materialBindings = normalizedBindings,
            eyeMotion = eyeMotion,
            lipGeometryControls = lipGeometryControls,
            muscleAnatomy = muscleAnatomy,
            muscleAttachments = muscleAttachments,
            muscleSettings = muscleSettings
        )
        val canonical = target.canonicalFile
        canonical.parentFile?.mkdirs()
        val temporary = File(canonical.parentFile ?: File("."), canonical.name + ".tmp")
        try {
            ZipOutputStream(FileOutputStream(temporary)).use { zip ->
                zip.putNextEntry(ZipEntry(MANIFEST_PATH))
                zip.write(json.encodeToString(manifest).toByteArray(Charsets.UTF_8))
                zip.closeEntry()
                normalizedAssets.forEach { (path, bytes) ->
                    zip.putNextEntry(ZipEntry("assets/$path"))
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
            require(temporary.length() <= MAX_PACKAGE_BYTES) { "Compressed character package exceeds the 256 MiB limit." }
            try {
                java.nio.file.Files.move(
                    temporary.toPath(), canonical.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE
                )
            } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
                java.nio.file.Files.move(
                    temporary.toPath(), canonical.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING
                )
            }
        } finally {
            if (temporary.exists()) temporary.delete()
        }
        return canonical
    }

    fun load(source: File): LoadedCharacterPackage {
        require(source.isFile && source.canRead()) { "Character package does not exist or is not readable." }
        require(source.length() in 1..MAX_PACKAGE_BYTES) { "Character package is empty or exceeds the 256 MiB limit." }

        val entries = linkedMapOf<String, ByteArray>()
        var expandedBytes = 0L
        ZipInputStream(FileInputStream(source)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                require(!entry.isDirectory) { "Directory entries are not allowed in character packages." }
                val name = entry.name
                require(name == MANIFEST_PATH || name.startsWith("assets/")) {
                    "Unexpected package entry: $name"
                }
                require(name !in entries) { "Duplicate package entry: $name" }
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val count = zip.read(buffer)
                    if (count < 0) break
                    expandedBytes += count
                    require(expandedBytes <= MAX_PACKAGE_BYTES) { "Expanded character package exceeds the 256 MiB limit." }
                    output.write(buffer, 0, count)
                }
                entries[name] = output.toByteArray()
                zip.closeEntry()
                require(entries.size <= MAX_ASSET_COUNT + 1) { "Character package contains too many entries." }
            }
        }

        val manifestBytes = entries[MANIFEST_PATH] ?: error("Character package manifest is missing.")
        val decodedManifest = json.decodeFromString<CharacterAssetManifest>(manifestBytes.toString(Charsets.UTF_8))
        val canonicalDefinition = when (val migration = CharacterSchemaMigrationService.migrate(decodedManifest.definition)) {
            is CharacterSchemaMigrationOutcome.Success -> migration.result.definition
            is CharacterSchemaMigrationOutcome.Failure -> error(
                "Character package schema migration failed: ${migration.errors.joinToString("; ")}"
            )
        }
        val manifest = decodedManifest.copy(definition = canonicalDefinition)
        require(manifest.format == CharacterAssetManifest.FORMAT_ID) { "Unsupported character package format." }
        require(manifest.formatVersion in 1..CharacterAssetManifest.FORMAT_VERSION) {
            "Unsupported character package version: ${manifest.formatVersion}."
        }
        require(manifest.muscleAnatomy.map { it.id }.distinct().size == manifest.muscleAnatomy.size) {
            "Manifest contains duplicate anatomical muscle ids."
        }
        require(manifest.muscleAttachments.map { it.id }.distinct().size == manifest.muscleAttachments.size) {
            "Manifest contains duplicate muscle attachment ids."
        }
        require(manifest.muscleAnatomy.all { definition -> manifest.muscleAttachments.any { it.id == definition.id } } &&
            manifest.muscleAttachments.all { attachment -> manifest.muscleAnatomy.any { it.id == attachment.id } }) {
            "Manifest anatomical definitions and surface attachments do not match."
        }
        require(manifest.generator == CharacterBuildService.GENERATOR_ID) {
            "Unsupported character mesh generator: ${manifest.generator}."
        }
        require(manifest.assets.size <= MAX_ASSET_COUNT) { "Manifest declares too many assets." }

        val expectedEntries = manifest.assets.map { "assets/${normalizeAssetPath(it.path)}" }.toSet()
        require(manifest.materialBindings.map { it.materialName to it.slot }.distinct().size == manifest.materialBindings.size) {
            "Manifest assigns more than one asset to a PBR material slot."
        }
        manifest.materialBindings.forEach { binding ->
            require(normalizeAssetPath(binding.assetPath) in manifest.assets.map { normalizeAssetPath(it.path) }) {
                "Material slot ${binding.slot} references a missing embedded asset."
            }
        }
        require(expectedEntries.size == manifest.assets.size) { "Manifest contains duplicate asset paths." }
        require(entries.keys.filter { it != MANIFEST_PATH }.toSet() == expectedEntries) {
            "Package entries do not match the manifest; an asset is missing or unlisted."
        }

        val assets = linkedMapOf<String, ByteArray>()
        var assetTotal = 0L
        manifest.assets.forEach { metadata ->
            val path = normalizeAssetPath(metadata.path)
            val bytes = entries.getValue("assets/$path")
            require(metadata.sizeBytes == bytes.size.toLong()) { "Asset size mismatch: $path." }
            require(metadata.sha256 == sha256(bytes)) { "Asset checksum mismatch: $path." }
            assetTotal += bytes.size
            require(bytes.size.toLong() <= MAX_ASSET_BYTES && assetTotal <= MAX_PACKAGE_BYTES) {
                "Character package asset limits were exceeded."
            }
            assets[path] = bytes
        }

        val build = CharacterBuildService.build(manifest.definition)
        val model = when (build) {
            is CharacterBuildResult.Success -> build.asset
            is CharacterBuildResult.Failure -> error("Stored character definition is invalid: ${build.errors.joinToString("; ")}")
        }
        val posedModel = EyeballMotionSystem.apply(model, manifest.eyeMotion).first
        val texturedModel = resolveMaterialBindings(posedModel, assets, manifest.materialBindings)
        return LoadedCharacterPackage(manifest, texturedModel, assets, manifest.editableMesh)
    }


    /** Resolves package asset references into the actual GltfMaterial texture slots consumed by renderers. */
    fun resolveMaterialBindings(
        model: GltfModel,
        assets: Map<String, ByteArray>,
        bindings: List<CharacterMaterialAssetBinding>
    ): GltfModel {
        if (bindings.isEmpty()) return model
        val knownMaterials = model.primitives.map { it.material.name }.toSet()
        require(bindings.all { it.materialName == "*" || it.materialName in knownMaterials }) {
            "A material binding targets a material that is not present in the generated character."
        }
        val resolved = bindings.groupBy { it.materialName }
        val primitives = model.primitives.map { primitive ->
            val selected = (resolved["*"].orEmpty() + resolved[primitive.material.name].orEmpty())
                .associateBy { it.slot }
            val old = primitive.material
            val material = old.copy(
                baseColorImage = selected[CharacterMaterialSlot.BASE_COLOR]?.let { assets.getValue(it.assetPath) } ?: old.baseColorImage,
                metallicRoughnessImage = selected[CharacterMaterialSlot.METALLIC_ROUGHNESS]?.let { assets.getValue(it.assetPath) } ?: old.metallicRoughnessImage,
                normalImage = selected[CharacterMaterialSlot.NORMAL]?.let { assets.getValue(it.assetPath) } ?: old.normalImage,
                occlusionImage = selected[CharacterMaterialSlot.OCCLUSION]?.let { assets.getValue(it.assetPath) } ?: old.occlusionImage,
                emissiveImage = selected[CharacterMaterialSlot.EMISSIVE]?.let { assets.getValue(it.assetPath) } ?: old.emissiveImage
            )
            primitive.copy(material = material)
        }
        return model.copy(primitives = primitives)
    }

    private fun normalizeAssetPath(raw: String): String {
        require(raw.isNotBlank() && raw.length <= 240) { "Asset path must contain 1–240 characters." }
        val path = raw.replace('\\', '/')
        require(!path.startsWith('/') && !Regex("^[A-Za-z]:").containsMatchIn(path)) {
            "Asset paths must be package-relative."
        }
        val segments = path.split('/')
        require(segments.all { it.isNotBlank() && it != "." && it != ".." && it.none { c -> c.code < 32 } }) {
            "Asset path contains an unsafe path segment."
        }
        require(!path.equals(MANIFEST_PATH, ignoreCase = true) && !path.startsWith("assets/", ignoreCase = true)) {
            "Asset path must not include the package's reserved assets/ prefix or manifest name."
        }
        return segments.joinToString("/")
    }

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private const val MANIFEST_PATH = "character.json"
}
