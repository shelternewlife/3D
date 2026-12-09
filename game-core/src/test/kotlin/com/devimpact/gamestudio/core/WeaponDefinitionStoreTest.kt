package com.devimpact.gamestudio.core

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WeaponDefinitionStoreTest {
    @Test fun missingProjectFileLoadsBuiltInCatalog() {
        val root = Files.createTempDirectory("weapon-catalog").toFile()
        try {
            val loaded = WeaponDefinitionStore.load(root.resolve("assets/weapons/weapons.json"))
            assertTrue(loaded.size >= 10)
            assertEquals(WeaponCatalog.find("rifle"), loaded.first { it.id == "rifle" })
        } finally {
            root.deleteRecursively()
        }
    }

    @Test fun saveAndLoadPersistsCustomDefinitionsAndCatalogOverrides() {
        val root = Files.createTempDirectory("weapon-store").toFile()
        try {
            val file = root.resolve("assets/weapons/weapons.json")
            val editedRifle = WeaponCatalog.find("rifle")!!.copy(damage = 31f)
            val custom = WeaponDefinition(
                id = "custom-plasma", displayName = "Plasma Arc",
                weaponClass = WeaponClass.ENERGY, damage = 40f, maximumRange = 150f,
                shotsPerSecond = 4f, magazineCapacity = 18, reserveCapacity = 90,
                reloadSeconds = 1.7f, damageType = WeaponDamageType.ENERGY,
                projectileSpeed = 70f, projectileLifetime = 2f
            )
            WeaponDefinitionStore.save(file, listOf(editedRifle, custom))
            val loaded = WeaponDefinitionStore.load(file)
            assertEquals(31f, loaded.first { it.id == "rifle" }.damage)
            assertEquals(custom, loaded.first { it.id == custom.id })
            assertTrue(file.isFile && file.length() > 0L)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun duplicateIdsAreRejectedBeforeWriting() {
        val root = Files.createTempDirectory("weapon-duplicate").toFile()
        try {
            val definition = WeaponCatalog.find("rifle")!!
            WeaponDefinitionStore.save(root.resolve("weapons.json"), listOf(definition, definition))
        } finally {
            root.deleteRecursively()
        }
    }
}
