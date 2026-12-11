package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class SupplyChainOperationsSystemTest {
    @Test fun factoryOutputMovesThroughDepotVehicleAndReceivingCompanyExactlyOnce() {
        val scene=GameObjectScene()
        val economy=EconomyMarketSystem()
        val businesses=BusinessOperationsSystem()
        val transport=VehicleTransportLogisticsSystem()
        val supply=SupplyChainOperationsSystem()

        val hqA=scene.create(GameObjectType.CUBE,"Producer HQ")
        val hqB=scene.create(GameObjectType.CUBE,"Receiver HQ")
        businesses.registerCompany(scene,economy,"producer","Producer",hqA.id,20_000L)
        businesses.registerCompany(scene,economy,"receiver","Receiver",hqB.id,10_000L)

        val worker=scene.create(GameObjectType.CHARACTER,"Factory Worker").also{it.character=CharacterComponent()}
        val factoryObject=scene.create(GameObjectType.CUBE,"Factory")
        businesses.hire(scene,"producer",worker.id,"Operator",100L)
        businesses.registerFactory(scene,"factory","producer","Parts Factory",factoryObject.id)
        businesses.defineRecipe(FactoryRecipe("machine-part","Machine part",mapOf("ore" to 2),mapOf("machine-part" to 3),5f))
        businesses.addCompanyStock("producer","ore",2)

        val production=supply.startFactoryProduction(scene,businesses,"producer","factory",worker.id,"machine-part")
        assertNotNull(production.order)
        assertEquals(0,businesses.inventory("producer").items["ore"]?:0)
        supply.advanceFactoryProduction(scene,businesses,5f)
        assertEquals(3,businesses.inventory("producer").items["machine-part"])

        val source=supplyDepot(transport,scene,"factory-depot",Float3(0f,0f,0f))
        val destination=supplyDepot(transport,scene,"receiver-depot",Float3(0f,0f,40f))
        val truck=VehicleSystem.create(scene,VehicleKind.BOX_TRUCK,position=Float3(0f,0f,0f))
        val dispatched=supply.dispatchCompanyGoods(
            scene,businesses,transport,"shipment-001","producer","receiver",source.id,destination.id,
            truck.rootId,"machine-part",2,15f
        )
        assertEquals(1,businesses.inventory("producer").items["machine-part"])
        assertEquals(2,transport.cargo(truck.rootId).single().quantity)
        assertTrue(scene.find(truck.rootId)!!.vehicle!!.navigation!!.enabled)
        assertEquals(VehicleDeliveryStatus.IN_TRANSIT,dispatched.delivery.status)
        assertEquals(0,destination.stock["machine-part"]?:0)

        scene.find(truck.rootId)!!.transform=scene.find(truck.rootId)!!.transform.copy(position=destination.position)
        supply.advanceTransport(scene,transport,0.1f)
        assertEquals(VehicleDeliveryStatus.DELIVERED,transport.delivery(dispatched.shipment.deliveryOrderId)!!.status)
        assertEquals(2,destination.stock["machine-part"])

        val received=supply.receiveDeliveredGoods(businesses,transport,dispatched.shipment.id)
        assertEquals(2,received.items["machine-part"])
        assertTrue(supply.shipment(dispatched.shipment.id)!!.received)
        assertEquals(received,supply.receiveDeliveredGoods(businesses,transport,dispatched.shipment.id))
        assertEquals(0,transport.depot(destination.id)!!.stock["machine-part"]?:0)
    }

    @Test fun failedDispatchRestoresProducerStockAndDoesNotCreateShipment() {
        val scene=GameObjectScene()
        val economy=EconomyMarketSystem()
        val businesses=BusinessOperationsSystem()
        val transport=VehicleTransportLogisticsSystem()
        val supply=SupplyChainOperationsSystem()
        val hqA=scene.create(GameObjectType.CUBE,"A")
        val hqB=scene.create(GameObjectType.CUBE,"B")
        businesses.registerCompany(scene,economy,"a","A",hqA.id,1000L)
        businesses.registerCompany(scene,economy,"b","B",hqB.id,1000L)
        businesses.addCompanyStock("a","steel",4)
        val source=supplyDepot(transport,scene,"source",Float3(0f,0f,0f))
        val destination=supplyDepot(transport,scene,"destination",Float3(0f,0f,30f))
        val truck=VehicleSystem.create(scene,VehicleKind.PICKUP,position=Float3(100f,0f,100f))
        assertNotNull(runCatching {
            supply.dispatchCompanyGoods(scene,businesses,transport,"bad","a","b",source.id,destination.id,truck.rootId,"steel",2,10f)
        }.exceptionOrNull())
        assertEquals(4,businesses.inventory("a").items["steel"])
        assertTrue(supply.shipments().isEmpty())
        assertEquals(0,transport.depot(source.id)!!.stock["steel"]?:0)
    }

    private fun supplyDepot(system:VehicleTransportLogisticsSystem,scene:GameObjectScene,id:String,position:Float3):VehicleSupplyDepot =
        system.createDepot(scene,id,position)
}
