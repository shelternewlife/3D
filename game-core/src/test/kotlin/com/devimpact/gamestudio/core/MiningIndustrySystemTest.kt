package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class MiningIndustrySystemTest {
    @Test fun finiteMineDepositAndOreProcessingUseWarehouseStock() {
        val scene=GameObjectScene()
        val system=scene.miningIndustrySystem()
        system.registerStandardIndustry()
        system.createWarehouse(scene,"ore-yard","Ore Yard",Float3(20f,0f,0f),10000f)
        val mine=system.createMine(scene,"iron-pit","Iron Pit",Float3(0f,0f,0f),12f,
            listOf(MineralDeposit("iron_ore",ExtractableKind.METAL_ORE,100.0,0.9f,1f)))
        val extraction=system.extractToWarehouse(mine.id,"ore-yard","iron_ore",10,excavationWorkHours=20f)
        assertTrue(extraction.first.units>0.0)
        assertEquals(10,system.stock("ore-yard","iron_ore"))
        assertEquals(7,system.processOre("ore-yard","iron_ore","iron_ingot",10))
        assertEquals(0,system.stock("ore-yard","iron_ore"))
        assertEquals(7,system.stock("ore-yard","iron_ingot"))
    }

    @Test fun factoryLineConsumesInputsAndProducesGoods() {
        val scene=GameObjectScene()
        val system=scene.miningIndustrySystem()
        system.registerStandardIndustry()
        system.createWarehouse(scene,"plant-stock","Plant Stock",Float3(),10000f)
        system.createFactory(scene,"steelworks","Steelworks",Float3(10f,0f,0f),"plant-stock")
        system.receive("plant-stock","iron_ore",6)
        val line=system.addProductionLine(scene,"smelter-1","steelworks","smelt_iron",Float3(12f,0f,0f))
        repeat(18) { system.advance(1f) }
        assertEquals(2,system.stock("plant-stock","iron_ingot"))
        assertEquals(3,system.stock("plant-stock","iron_ore"))
        assertEquals(0f,system.snapshot().lines.first{it.id==line.id}.elapsedSeconds,0.01f)
    }

    @Test fun freightMovesOnlyWhenVehicleReachesDestination() {
        val scene=GameObjectScene()
        val system=scene.miningIndustrySystem()
        system.registerStandardIndustry()
        system.createWarehouse(scene,"source","Source",Float3(),10000f)
        system.createWarehouse(scene,"target","Target",Float3(0f,0f,30f),10000f)
        system.receive("source","iron_ingot",5)
        val truck=VehicleSystem.create(scene,VehicleKind.BOX_TRUCK,position=Float3())
        val shipment=system.dispatchShipment(scene,"shipment-1",truck.rootId,"source","target",mapOf("iron_ingot" to 3))
        assertEquals(0,system.stock("target","iron_ingot"))
        scene.find(truck.rootId)!!.transform=scene.find(truck.rootId)!!.transform.copy(position=Float3(0f,0f,30f))
        system.advanceShipments(scene)
        assertEquals(FreightStatus.DELIVERED,system.shipment(shipment.id)!!.status)
        assertEquals(3,system.stock("target","iron_ingot"))
        assertEquals(2,system.stock("source","iron_ingot"))
    }

    @Test fun sceneDocumentPersistsIndustrialState() {
        val scene=GameObjectScene()
        val system=scene.miningIndustrySystem()
        system.registerStandardIndustry()
        system.createWarehouse(scene,"persistent","Persistent",Float3(),500f)
        val restored=GameObjectScene(scene.document())
        assertNotNull(restored.miningIndustrySystem().warehouse("persistent"))
        assertTrue(restored.miningIndustrySystem().material("iron_ore")!=null)
    }
}
