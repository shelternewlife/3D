package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class MilitaryModelLibraryTest {
    @Test fun catalogContainsSoldiersEquipmentAndWeaponsWithUniqueIds() {
        val entries = MilitaryModelLibrary.all()
        assertTrue(entries.any { it.category == MilitaryModelCategory.SOLDIER })
        assertTrue(entries.any { it.category == MilitaryModelCategory.EQUIPMENT })
        assertTrue(entries.any { it.category == MilitaryModelCategory.WEAPON })
        assertEquals(entries.size, entries.map { it.id }.distinct().size)
        assertTrue(MilitaryModelLibrary.search("helmet", MilitaryModelCategory.EQUIPMENT).isNotEmpty())
    }

    @Test fun soldierBuildProducesRealGltfPrimitives() {
        val model = MilitaryModelLibrary.buildSoldier("soldier-infantry")
        assertTrue(model.primitives.isNotEmpty())
        assertTrue(model.primitives.any { it.vertices.isNotEmpty() && it.indices.isNotEmpty() })
    }

    @Test fun everyEquipmentEntryProducesIndexedEditableGeometry() {
        val entries = MilitaryModelLibrary.all().filter { it.category == MilitaryModelCategory.EQUIPMENT }
        entries.forEach { asset ->
            val (mesh, material) = MilitaryModelLibrary.buildEquipment(asset.id)
            assertTrue(asset.id, mesh.vertices.isNotEmpty())
            assertTrue(asset.id, mesh.indices.isNotEmpty())
            assertTrue(asset.id, mesh.indices.all { it in mesh.vertices.indices })
            assertTrue(asset.id, material.roughness in 0f..1f)
        }
    }

    @Test fun everyWeaponEntryUsesWeaponModelingGeometry() {
        val entries = MilitaryModelLibrary.all().filter { it.category == MilitaryModelCategory.WEAPON }
        entries.forEach { asset ->
            val (mesh, _) = MilitaryModelLibrary.buildWeapon(asset.id)
            assertTrue(asset.id, mesh.vertices.isNotEmpty())
            assertTrue(asset.id, mesh.indices.isNotEmpty())
            assertTrue(asset.id, mesh.indices.all { it in mesh.vertices.indices })
        }
    }

    @Test fun buildersRejectWrongCategoryAndUnknownIds() {
        assertThrows(IllegalArgumentException::class.java) {
            MilitaryModelLibrary.buildWeapon("soldier-infantry")
        }
        assertThrows(IllegalStateException::class.java) {
            MilitaryModelLibrary.buildSoldier("unknown")
        }
    }
}
