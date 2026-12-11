package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class VehicleTransportLogisticsSystemTest {
    private fun character(scene:GameObjectScene,name:String,x:Float=0f,z:Float=0f):GameObject {
        val c=scene.create(GameObjectType.CHARACTER,name)
        c.transform=ObjectTransform(Float3(x,0f,z))
        c.collider=ColliderComponent(ColliderShape.CAPSULE,radius=0.35f,height=1.8f)
        return c
    }

    @Test fun boardingAndExitingMovesRealCharacterWithVehicle() {
        val scene=GameObjectScene()
        val vehicle=VehicleSystem.create(scene,VehicleKind.MILITARY_TRANSPORT,position=Float3(0f,0f,0f))
        val soldier=character(scene,"Soldier",0f,2f)
        val system=VehicleTransportLogisticsSystem()
        system.board(scene,vehicle.rootId,soldier.id)
        val old=soldier.transform.position
        val moved=VehicleSystem.advance(scene,vehicle.rootId,VehicleInput(throttle=1f),0.25f)
        system.advance(scene,0.25f)
        assertTrue(soldier.transform.position.z>old.z)
        assertEquals(moved.speed,scene.find(vehicle.rootId)!!.vehicle!!.state.speed,0.001f)
        system.exit(scene,vehicle.rootId,soldier.id)
        assertTrue(system.passengers(vehicle.rootId).isEmpty())
    }

    @Test fun depotCargoTransferEnforcesStockAndWeightCapacity() {
        val scene=GameObjectScene()
        val vehicle=VehicleSystem.create(scene,VehicleKind.PICKUP,position=Float3(0f,0f,0f))
        val system=VehicleTransportLogisticsSystem()
        val depot=system.createDepot(scene,"north",Float3(0f,0f,0f),mapOf("medical-kit" to 12))
        val loaded=system.loadCargo(scene,vehicle.rootId,depot.id,"medical-kit",5,8f)
        assertEquals(5,loaded.quantity)
        assertEquals(7,system.depot("north")!!.stock["medical-kit"])
        system.unloadCargo(scene,vehicle.rootId,depot.id,"medical-kit",2)
        assertEquals(3,system.cargo(vehicle.rootId).first().quantity)
        assertEquals(9,system.depot("north")!!.stock["medical-kit"])
    }

    @Test fun deliveryOrderRequiresArrivalBeforeStockIsCredited() {
        val scene=GameObjectScene()
        val vehicle=VehicleSystem.create(scene,VehicleKind.MILITARY_TRUCK,position=Float3(0f,0f,0f))
        val system=VehicleTransportLogisticsSystem()
        val source=system.createDepot(scene,"source",Float3(0f,0f,0f),mapOf("ammo-crate" to 4))
        val destination=system.createDepot(scene,"destination",Float3(0f,0f,30f))
        val order=system.dispatchDelivery(scene,"supply-1",vehicle.rootId,source.id,destination.id,"ammo-crate",3,25f)
        assertEquals(VehicleDeliveryStatus.IN_TRANSIT,order.status)
        assertEquals(0,destination.stock["ammo-crate"]?:0)
        val root=scene.find(vehicle.rootId)!!
        root.transform=root.transform.copy(position=Float3(0f,0f,30f))
        system.advance(scene,0.1f)
        assertEquals(VehicleDeliveryStatus.ARRIVED,system.delivery(order.id)!!.status)
        system.completeDelivery(scene,order.id)
        assertEquals(3,system.depot(destination.id)!!.stock["ammo-crate"])
        assertEquals(VehicleDeliveryStatus.DELIVERED,system.delivery(order.id)!!.status)
    }
}
