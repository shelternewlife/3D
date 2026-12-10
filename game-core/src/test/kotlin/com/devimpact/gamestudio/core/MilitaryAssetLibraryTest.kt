package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class MilitaryAssetLibraryTest {
    @Test fun catalogHasUniqueIdsAndRealModelDefinitions() {
        val catalog=MilitaryAssetLibrary.catalog()
        assertTrue(catalog.size>=10)
        assertEquals(catalog.size,catalog.map{it.id}.distinct().size)
        assertTrue(catalog.all{it.dimensionsMeters.x>0f && it.dimensionsMeters.y>0f && it.dimensionsMeters.z>0f})
    }
    @Test fun searchFiltersByTextCategoryAndTags() {
        assertEquals("helmet_combat",MilitaryAssetLibrary.search("combat helmet").single().id)
        assertEquals(2,MilitaryAssetLibrary.search(category=MilitaryAssetCategory.OPTICS).size)
        assertEquals("radio_handset",MilitaryAssetLibrary.search(tags=setOf("communications")).single().id)
    }
    @Test fun everyEquipmentAssetBuildsValidatedTriangleGeometry() {
        MilitaryAssetLibrary.catalog().filter{it.category!=MilitaryAssetCategory.SOLDIER}.forEach{asset->
            val report=MilitaryAssetLibrary.validate(asset.id)
            assertTrue(asset.id+": "+report.errors.joinToString(),report.valid)
            assertTrue(report.vertexCount>=8); assertTrue(report.triangleCount>=4); assertTrue(report.materialCount>=1)
        }
    }
    @Test fun soldierUsesHumanoidGeometryGenerator() {
        val model=MilitaryAssetLibrary.buildModel("soldier_rifleman")
        assertTrue(model.primitives.isNotEmpty()); assertTrue(model.vertexCount>100); assertTrue(model.triangleCount>100)
        assertTrue(MilitaryAssetLibrary.validate("soldier_rifleman",model).valid)
    }
    @Test fun equipmentLoadoutResolvesToConcreteModels() {
        val loadout = InfantryEquipmentLoadout(
            "soldier-1",
            listOf(
                InfantryEquipmentItem(InfantryEquipmentKind.HELMET),
                InfantryEquipmentItem(InfantryEquipmentKind.BODY_ARMOR),
                InfantryEquipmentItem(InfantryEquipmentKind.RADIO)
            ),
            emptyList()
        )
        val models = MilitaryAssetLibrary.buildLoadoutModels(loadout)
        assertEquals(3, models.size)
        assertTrue(models.values.all { it.primitives.isNotEmpty() && it.triangleCount > 0 })
    }

    @Test fun unknownAssetFailsRatherThanReturningPlaceholder() {
        try { MilitaryAssetLibrary.buildModel("missing_asset"); fail("Unknown ids must fail explicitly.") }
        catch(_:IllegalStateException) { }
    }
}
