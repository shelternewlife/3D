package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable
@JvmInline
value class CharacterSchemaVersion(val value: Int) {
    init { require(value > 0) { "Character schema versions must be positive." } }
}

@Serializable
enum class CharacterSkeletonProfileType { GENERIC, HUMAN, HUMANOID, CUSTOM }

@Serializable
data class CharacterSkeletonProfileReference(
    val profileId: String,
    val profileVersion: Int = 1,
    val type: CharacterSkeletonProfileType,
    val displayName: String? = null,
    val assignmentSource: String = "EXPLICIT"
) {
    init {
        require(profileId.matches(Regex("[a-zA-Z0-9][a-zA-Z0-9._-]{2,127}"))) { "Invalid skeleton profile ID." }
        require(profileVersion > 0) { "Skeleton profile version must be positive." }
        require(displayName == null || displayName.length <= 100)
        require(assignmentSource in setOf("EXPLICIT", "IMPORTED", "GENERATED", "MIGRATED"))
    }
}

object CharacterSkeletonProfiles {
    val GENERIC = CharacterSkeletonProfileReference("gplatform.skeleton.generic", type = CharacterSkeletonProfileType.GENERIC, displayName = "Generic")
    val HUMAN = CharacterSkeletonProfileReference("gplatform.skeleton.human", type = CharacterSkeletonProfileType.HUMAN, displayName = "Human")
    val HUMANOID = CharacterSkeletonProfileReference("gplatform.skeleton.humanoid", type = CharacterSkeletonProfileType.HUMANOID, displayName = "Humanoid")
}

enum class CharacterSchemaCompatibilityStatus {
    CURRENT, MIGRATION_REQUIRED, MIGRATED, UNSUPPORTED_OLD_VERSION, UNSUPPORTED_FUTURE_VERSION, INVALID_SCHEMA, MIGRATION_FAILED
}

data class CharacterSchemaMigrationReport(
    val sourceVersion: Int,
    val targetVersion: Int,
    val status: CharacterSchemaCompatibilityStatus,
    val appliedMigrationIds: List<String>,
    val warnings: List<String> = emptyList()
)

data class CharacterSchemaMigrationResult(
    val definition: CharacterDefinition,
    val report: CharacterSchemaMigrationReport
)

sealed interface CharacterSchemaMigrationOutcome {
    data class Success(val result: CharacterSchemaMigrationResult) : CharacterSchemaMigrationOutcome
    data class Failure(val errors: List<String>, val report: CharacterSchemaMigrationReport) : CharacterSchemaMigrationOutcome
}

class CharacterSchemaMigrationException(message: String) : IllegalStateException(message)

class CharacterSchemaMigration(
    val id: String,
    val fromVersion: Int,
    val toVersion: Int,
    val transform: (CharacterDefinition) -> CharacterDefinition
) {
    init {
        require(id.isNotBlank() && id.length <= 128)
        require(fromVersion > 0 && toVersion > 0 && fromVersion != toVersion)
    }
}

/** Directed, deterministic migration graph. Reverse transitions exist only when explicitly registered. */
class CharacterSchemaMigrationRegistry(val currentVersion: Int) {
    private val migrations = linkedMapOf<String, CharacterSchemaMigration>()

    init { require(currentVersion > 0) }

    @Synchronized
    fun register(migration: CharacterSchemaMigration) {
        require(migrations.values.none { it.id == migration.id }) {
            "Duplicate character schema migration ID: ${migration.id}"
        }
        require(migrations.values.none {
            it.fromVersion == migration.fromVersion && it.toVersion == migration.toVersion
        }) {
            "Conflicting character schema migration ${migration.fromVersion}->${migration.toVersion}."
        }
        migrations[migration.id] = migration
        if (hasCycle()) {
            migrations.remove(migration.id)
            throw CharacterSchemaMigrationException("Registering ${migration.id} would introduce a migration cycle.")
        }
    }

    @Synchronized
    fun registeredMigrations(): List<CharacterSchemaMigration> =
        migrations.values.sortedWith(compareBy<CharacterSchemaMigration> { it.fromVersion }.thenBy { it.toVersion }.thenBy { it.id })

    @Synchronized
    fun resolvePath(sourceVersion: Int, targetVersion: Int = currentVersion): List<CharacterSchemaMigration> {
        if (sourceVersion <= 0 || targetVersion <= 0) {
            throw CharacterSchemaMigrationException("Schema versions must be positive.")
        }
        if (sourceVersion == targetVersion) return emptyList()
        val queue = ArrayDeque<Pair<Int, List<CharacterSchemaMigration>>>()
        val visited = mutableSetOf(sourceVersion)
        queue.add(sourceVersion to emptyList())
        while (queue.isNotEmpty()) {
            val (version, path) = queue.removeFirst()
            migrations.values
                .filter { it.fromVersion == version }
                .sortedWith(compareBy<CharacterSchemaMigration> { it.toVersion }.thenBy { it.id })
                .forEach { migration ->
                    if (migration.toVersion == targetVersion) return path + migration
                    if (visited.add(migration.toVersion)) queue.add(migration.toVersion to (path + migration))
                }
        }
        throw CharacterSchemaMigrationException("No registered migration path exists from schema $sourceVersion to $targetVersion.")
    }

    private fun hasCycle(): Boolean {
        val graph = migrations.values.groupBy { it.fromVersion }.mapValues { (_, edges) -> edges.map { it.toVersion } }
        val visiting = mutableSetOf<Int>()
        val visited = mutableSetOf<Int>()
        fun visit(version: Int): Boolean {
            if (version in visiting) return true
            if (version in visited) return false
            visiting += version
            graph[version].orEmpty().forEach { if (visit(it)) return true }
            visiting -= version
            visited += version
            return false
        }
        return graph.keys.any(::visit)
    }
}

object CharacterSchemaMigrationService {
    val registry: CharacterSchemaMigrationRegistry = CharacterSchemaMigrationRegistry(CharacterDefinition.CURRENT_SCHEMA_VERSION).apply {
        register(
            CharacterSchemaMigration(
                id = "character-definition.v1-to-v2.skeleton-profile-association",
                fromVersion = 1,
                toVersion = 2
            ) { definition ->
                // v2 introduces an explicit persisted skeleton-profile association.
                // Legacy v1 data did not identify a profile, so preserve that fact as null
                // instead of guessing HUMAN/HUMANOID from incomplete source data.
                definition.copy(schemaVersion = 2)
            }
        )
    }

    fun migrate(definition: CharacterDefinition): CharacterSchemaMigrationOutcome {
        val sourceVersion = definition.schemaVersion
        fun failure(status: CharacterSchemaCompatibilityStatus, message: String) =
            CharacterSchemaMigrationOutcome.Failure(
                listOf(message),
                CharacterSchemaMigrationReport(sourceVersion, registry.currentVersion, status, emptyList())
            )
        if (sourceVersion <= 0) return failure(CharacterSchemaCompatibilityStatus.INVALID_SCHEMA, "Invalid character schema version: $sourceVersion.")
        if (definition.id.isBlank() || definition.name.isBlank()) {
            return failure(CharacterSchemaCompatibilityStatus.INVALID_SCHEMA, "Character identity is incomplete.")
        }
        val inputValidation = if (sourceVersion <= registry.currentVersion) {
            CharacterBuildService.validate(definition.copy(schemaVersion = registry.currentVersion))
        } else null
        if (inputValidation != null && !inputValidation.isValid) {
            return failure(CharacterSchemaCompatibilityStatus.INVALID_SCHEMA, inputValidation.errors.joinToString("; "))
        }
        if (sourceVersion == registry.currentVersion) {
            val validation = inputValidation ?: CharacterBuildService.validate(definition)
            return if (validation.isValid) CharacterSchemaMigrationOutcome.Success(
                CharacterSchemaMigrationResult(
                    definition,
                    CharacterSchemaMigrationReport(sourceVersion, registry.currentVersion, CharacterSchemaCompatibilityStatus.CURRENT, emptyList(), validation.warnings)
                )
            ) else failure(CharacterSchemaCompatibilityStatus.INVALID_SCHEMA, validation.errors.joinToString("; "))
        }
        val path = try { registry.resolvePath(sourceVersion) } catch (exception: CharacterSchemaMigrationException) {
            val status = if (sourceVersion > registry.currentVersion) CharacterSchemaCompatibilityStatus.UNSUPPORTED_FUTURE_VERSION
                else CharacterSchemaCompatibilityStatus.UNSUPPORTED_OLD_VERSION
            return failure(status, exception.message ?: "No migration path is available.")
        }
        var candidate = definition
        val applied = mutableListOf<String>()
        try {
            path.forEach { migration ->
                require(candidate.schemaVersion == migration.fromVersion) {
                    "Migration ${migration.id} expected schema ${migration.fromVersion}, got ${candidate.schemaVersion}."
                }
                val next = migration.transform(candidate)
                require(next.id == definition.id) { "Migration ${migration.id} changed the stable character ID." }
                require(next.schemaVersion == migration.toVersion) {
                    "Migration ${migration.id} did not produce target schema ${migration.toVersion}."
                }
                candidate = next
                applied += migration.id
            }
            require(candidate.schemaVersion == registry.currentVersion) { "Migration path did not reach the current schema." }
            val validation = CharacterBuildService.validate(candidate)
            require(validation.isValid) { validation.errors.joinToString("; ") }
            CharacterSchemaMigrationOutcome.Success(
                CharacterSchemaMigrationResult(
                    candidate,
                    CharacterSchemaMigrationReport(
                        sourceVersion, candidate.schemaVersion, CharacterSchemaCompatibilityStatus.MIGRATED,
                        applied.toList(),
                        validation.warnings + if (definition.skeletonProfile == null) listOf("No skeleton profile was assigned in the source schema; profile remains unassigned.") else emptyList()
                    )
                )
            )
        } catch (exception: Exception) {
            failure(CharacterSchemaCompatibilityStatus.MIGRATION_FAILED, exception.message ?: exception.javaClass.simpleName)
        }
    }
}
