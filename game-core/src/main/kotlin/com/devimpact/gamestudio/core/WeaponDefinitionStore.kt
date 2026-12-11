package com.devimpact.gamestudio.core

import java.io.File
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Project-scoped persistence for authored weapon definitions.
 * Saved entries override catalog presets by id and may add project-specific weapons.
 */
object WeaponDefinitionStore {
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = false }

    fun load(file: File): List<WeaponDefinition> {
        if (!file.exists()) return WeaponCatalog.all()
        require(file.isFile && file.canRead()) { "Weapon definition file is not readable." }
        require(file.length() <= 5L * 1024L * 1024L) { "Weapon definition file exceeds the 5 MB safety limit." }
        val saved = json.decodeFromString<List<WeaponDefinition>>(file.readText(Charsets.UTF_8))
        validate(saved)
        val merged = WeaponCatalog.all().associateBy { it.id }.toMutableMap()
        saved.forEach { merged[it.id] = it }
        return merged.values.sortedBy { it.id }
    }

    fun save(file: File, definitions: List<WeaponDefinition>) {
        validate(definitions)
        require(definitions.size <= 500) { "A project can contain at most 500 weapon definitions." }
        val parent = file.absoluteFile.parentFile ?: error("Weapon definition path has no parent directory.")
        require(parent.isDirectory || parent.mkdirs()) { "Could not create the weapon definitions folder." }
        val temporary = File(parent, file.name + ".tmp")
        try {
            temporary.writeText(json.encodeToString(definitions.sortedBy { it.id }), Charsets.UTF_8)
            require(temporary.length() <= 5L * 1024L * 1024L) { "Serialized weapon definitions exceed the 5 MB safety limit." }
            if (!temporary.renameTo(file)) {
                temporary.copyTo(file, overwrite = true)
                require(file.isFile && file.length() == temporary.length()) { "Weapon definitions could not be verified after writing." }
                temporary.delete()
            }
        } catch (failure: Exception) {
            temporary.delete()
            throw failure
        }
    }

    private fun validate(definitions: List<WeaponDefinition>) {
        require(definitions.size <= 500) { "A project can contain at most 500 weapon definitions." }
        require(definitions.map { it.id }.distinct().size == definitions.size) {
            "Weapon ids must be unique. Resolve duplicate ids before saving."
        }
    }
}
