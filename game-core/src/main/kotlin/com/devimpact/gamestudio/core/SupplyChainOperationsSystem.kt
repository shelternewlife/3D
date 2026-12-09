package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.sqrt

@Serializable
data class SupplyChainShipment(
    val id:String,val sourceCompanyId:String,val destinationCompanyId:String,
    val sourceDepotId:String,val destinationDepotId:String,val vehicleId:String,
    val itemId:String,val quantity:Int,val unitWeightKg:Float,val deliveryOrderId:String,
    val received:Boolean=false
) {
    init {
        require(id.isNotBlank() && sourceCompanyId.isNotBlank() && destinationCompanyId.isNotBlank())
        require(sourceDepotId.isNotBlank() && destinationDepotId.isNotBlank() && vehicleId.isNotBlank())
        require(itemId.isNotBlank() && quantity>0 && unitWeightKg.isFinite() && unitWeightKg>0f && deliveryOrderId.isNotBlank())
    }
}

@Serializable
data class SupplyChainSnapshot(val shipments:List<SupplyChainShipment> = emptyList(),val nextShipmentId:Long = 1L) {
    init { require(shipments.map{it.id}.distinct().size==shipments.size && nextShipmentId>0L) }
}

data class SupplyChainDispatchResult(val shipment:SupplyChainShipment,val delivery:VehicleDeliveryOrder,val sourceInventory:BusinessInventory)

/** Timed factory production, company inventories, physical depots, vehicle cargo and autonomous deliveries. */
class SupplyChainOperationsSystem(initial:SupplyChainSnapshot=SupplyChainSnapshot()) {
    private val shipments=linkedMapOf<String,SupplyChainShipment>().apply{initial.shipments.forEach{put(it.id,it)}}
    private var nextShipmentId=initial.nextShipmentId

    fun shipments():List<SupplyChainShipment> = shipments.values.toList()
    fun shipment(id:String):SupplyChainShipment? = shipments[id]
    fun snapshot()=SupplyChainSnapshot(shipments.values.toList(),nextShipmentId)

    fun startFactoryProduction(scene:GameObjectScene,businesses:BusinessOperationsSystem,companyId:String,
        factoryId:String,employeeId:String,recipeId:String,quantity:Int=1,interactionRadius:Float=5f):BusinessOperationResult =
        businesses.startProduction(scene,companyId,factoryId,employeeId,recipeId,quantity,interactionRadius)

    fun advanceFactoryProduction(scene:GameObjectScene,businesses:BusinessOperationsSystem,deltaSeconds:Float):List<FactoryOrder> =
        businesses.advance(scene,deltaSeconds)

    /** Moves finished/stocked goods into a depot and launches a vehicle on its real navigation route. */
    fun dispatchCompanyGoods(scene:GameObjectScene,businesses:BusinessOperationsSystem,transport:VehicleTransportLogisticsSystem,
        shipmentId:String,sourceCompanyId:String,destinationCompanyId:String,sourceDepotId:String,destinationDepotId:String,
        vehicleId:String,itemId:String,quantity:Int,unitWeightKg:Float,targetSpeed:Float=9f):SupplyChainDispatchResult {
        require(shipmentId.isNotBlank() && shipmentId !in shipments)
        require(sourceCompanyId!=destinationCompanyId && quantity>0 && unitWeightKg.isFinite() && unitWeightKg>0f)
        require(businesses.company(sourceCompanyId)?.active==true && businesses.company(destinationCompanyId)?.active==true)
        val sourceDepot=transport.depot(sourceDepotId)?:error("Source depot does not exist.")
        require(transport.depot(destinationDepotId)!=null){"Destination depot does not exist."}
        val vehicle=scene.find(vehicleId)?:error("Delivery vehicle does not exist.")
        require(vehicle.active && vehicle.vehicle!=null)
        val dx=vehicle.transform.position.x-sourceDepot.position.x
        val dy=vehicle.transform.position.y-sourceDepot.position.y
        val dz=vehicle.transform.position.z-sourceDepot.position.z
        require(sqrt(dx*dx+dy*dy+dz*dz)<=6f){"Delivery vehicle must be parked at the source depot."}
        require((businesses.inventory(sourceCompanyId).items[itemId]?:0)>=quantity){"Producer inventory is insufficient."}
        Math.addExact(sourceDepot.stock[itemId]?:0,quantity)
        val id="shipment-$nextShipmentId"
        val deliveryId="delivery-$id"
        businesses.removeCompanyStock(sourceCompanyId,itemId,quantity)
        var staged=false
        val delivery=try {
            transport.receiveDepotStock(sourceDepotId,itemId,quantity)
            staged=true
            transport.dispatchAutonomousDelivery(scene,deliveryId,vehicleId,sourceDepotId,destinationDepotId,itemId,quantity,unitWeightKg,targetSpeed)
        } catch(error:Throwable) {
            if(staged)transport.withdrawDepotStock(sourceDepotId,itemId,quantity)
            businesses.addCompanyStock(sourceCompanyId,itemId,quantity)
            throw error
        }
        val shipment=SupplyChainShipment(id,sourceCompanyId,destinationCompanyId,sourceDepotId,destinationDepotId,
            vehicleId,itemId,quantity,unitWeightKg,deliveryId)
        shipments[id]=shipment
        nextShipmentId=Math.addExact(nextShipmentId,1L)
        return SupplyChainDispatchResult(shipment,delivery,businesses.inventory(sourceCompanyId))
    }

    fun advanceTransport(scene:GameObjectScene,transport:VehicleTransportLogisticsSystem,deltaSeconds:Float,
        fuelSystem:WaterEnergyFuelSystem?=null):VehicleTransportUpdate =
        transport.advanceAutonomous(scene,deltaSeconds,fuelSystem)

    /** Credits destination-company stock exactly once, and only after physical vehicle delivery. */
    fun receiveDeliveredGoods(businesses:BusinessOperationsSystem,transport:VehicleTransportLogisticsSystem,shipmentId:String):BusinessInventory {
        val shipment=shipments[shipmentId]?:error("Supply shipment does not exist.")
        if(shipment.received)return businesses.inventory(shipment.destinationCompanyId)
        require(businesses.company(shipment.destinationCompanyId)?.active==true)
        val delivery=transport.delivery(shipment.deliveryOrderId)?:error("Vehicle delivery record is missing.")
        require(delivery.status==VehicleDeliveryStatus.DELIVERED){"Goods cannot be received before the vehicle completes delivery."}
        val current=businesses.inventory(shipment.destinationCompanyId).items[shipment.itemId]?:0
        Math.addExact(current,shipment.quantity)
        require((transport.depot(shipment.destinationDepotId)?.stock?.get(shipment.itemId)?:0)>=shipment.quantity)
        transport.withdrawDepotStock(shipment.destinationDepotId,shipment.itemId,shipment.quantity)
        val inventory=businesses.addCompanyStock(shipment.destinationCompanyId,shipment.itemId,shipment.quantity)
        shipments[shipmentId]=shipment.copy(received=true)
        return inventory
    }
}
