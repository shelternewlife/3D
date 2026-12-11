package com.devimpact.gamestudio.core

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.serialization.Serializable

@Serializable
data class VehiclePassenger(val characterId:String,val seatIndex:Int,val localOffset:Float3)

@Serializable
data class VehicleCargoStack(val itemId:String,val quantity:Int,val unitWeightKg:Float) {
    init { require(itemId.isNotBlank() && quantity>0 && unitWeightKg.isFinite() && unitWeightKg>0f) }
    val totalWeightKg:Float get()=quantity*unitWeightKg
}

@Serializable
data class VehicleSupplyDepot(val id:String,val sceneObjectId:String,val position:Float3,
    val stock:Map<String,Int> = emptyMap()) {
    init { require(id.isNotBlank() && sceneObjectId.isNotBlank() && stock.keys.all{it.isNotBlank()} && stock.values.all{it>=0}) }
}

@Serializable
enum class VehicleDeliveryStatus { IN_TRANSIT, ARRIVED, DELIVERED, CANCELLED }

@Serializable
data class VehicleDeliveryOrder(val id:String,val vehicleId:String,val sourceDepotId:String,
    val destinationDepotId:String,val itemId:String,val quantity:Int,val unitWeightKg:Float,
    val status:VehicleDeliveryStatus=VehicleDeliveryStatus.IN_TRANSIT) {
    init { require(id.isNotBlank() && vehicleId.isNotBlank() && sourceDepotId.isNotBlank() &&
        destinationDepotId.isNotBlank() && itemId.isNotBlank() && quantity>0 &&
        unitWeightKg.isFinite() && unitWeightKg>0f && sourceDepotId!=destinationDepotId) }
}

@Serializable
data class VehicleTransportSnapshot(
    val passengers:Map<String,List<VehiclePassenger>> = emptyMap(),
    val cargo:Map<String,List<VehicleCargoStack>> = emptyMap(),
    val depots:List<VehicleSupplyDepot> = emptyList(),
    val deliveries:List<VehicleDeliveryOrder> = emptyList()
) {
    init {
        require(depots.map{it.id}.distinct().size==depots.size)
        require(deliveries.map{it.id}.distinct().size==deliveries.size)
        require(passengers.values.flatten().map{it.characterId}.distinct().size==passengers.values.flatten().size)
        require(cargo.values.flatten().groupBy{it.itemId}.values.all{it.size==1})
    }
}

data class VehicleTransportUpdate(val snapshot:VehicleTransportSnapshot,val events:List<String>)

/** Real passenger seating, weight-limited cargo, depot stock and vehicle-to-depot delivery accounting. */
class VehicleTransportLogisticsSystem(initial:VehicleTransportSnapshot=VehicleTransportSnapshot()) {
    private val passengers=linkedMapOf<String,MutableList<VehiclePassenger>>().apply {
        initial.passengers.forEach{(id,list)->put(id,list.toMutableList())}
    }
    private val cargo=linkedMapOf<String,MutableList<VehicleCargoStack>>().apply {
        initial.cargo.forEach{(id,list)->put(id,list.toMutableList())}
    }
    private val depots=linkedMapOf<String,VehicleSupplyDepot>().apply{initial.depots.forEach{put(it.id,it)}}
    private val deliveries=linkedMapOf<String,VehicleDeliveryOrder>().apply{initial.deliveries.forEach{put(it.id,it)}}

    fun passengers(vehicleId:String)=passengers[vehicleId]?.toList()?:emptyList()
    fun cargo(vehicleId:String)=cargo[vehicleId]?.toList()?:emptyList()
    fun depot(id:String)=depots[id]
    fun delivery(id:String)=deliveries[id]

    fun createDepot(scene:GameObjectScene,id:String,position:Float3,initialStock:Map<String,Int> = emptyMap()):VehicleSupplyDepot {
        require(id.isNotBlank() && id !in depots && initialStock.keys.all{it.isNotBlank()} && initialStock.values.all{it>=0})
        val obj=scene.create(GameObjectType.CUBE,"Supply depot: $id")
        obj.transform=ObjectTransform(position=position,scale=Float3(2.4f,1.2f,2.4f))
        obj.material=MaterialComponent(Float3(0.34f,0.38f,0.28f),0.25f,0.5f)
        obj.collider=ColliderComponent(ColliderShape.BOX)
        return VehicleSupplyDepot(id,obj.id,position,initialStock.toMap()).also{depots[id]=it}
    }

    fun receiveDepotStock(depotId:String,itemId:String,quantity:Int):VehicleSupplyDepot {
        require(itemId.isNotBlank() && quantity>0)
        val depot=depots[depotId]?:error("Supply depot does not exist.")
        val current=depot.stock[itemId]?:0
        return depot.copy(stock=depot.stock+(itemId to Math.addExact(current,quantity))).also{depots[depotId]=it}
    }

    fun withdrawDepotStock(depotId:String,itemId:String,quantity:Int):VehicleSupplyDepot {
        require(itemId.isNotBlank() && quantity>0)
        val depot=depots[depotId]?:error("Supply depot does not exist.")
        val current=depot.stock[itemId]?:0
        require(current>=quantity){"Supply depot stock is insufficient."}
        val remaining=current-quantity
        val next=depot.copy(stock=if(remaining==0)depot.stock-itemId else depot.stock+(itemId to remaining))
        depots[depotId]=next
        return next
    }

    fun dispatchAutonomousDelivery(scene:GameObjectScene,orderId:String,vehicleId:String,sourceDepotId:String,
        destinationDepotId:String,itemId:String,quantity:Int,unitWeightKg:Float,targetSpeed:Float=9f):VehicleDeliveryOrder {
        require(sourceDepotId!=destinationDepotId && depots.containsKey(sourceDepotId) && depots.containsKey(destinationDepotId))
        val vehicle=scene.find(vehicleId)?:error("Vehicle does not exist.")
        require(vehicle.active && vehicle.vehicle!=null)
        require(deliveries.values.none{it.vehicleId==vehicleId && it.status==VehicleDeliveryStatus.IN_TRANSIT}) {
            "Vehicle already has an active delivery."
        }
        val source=depots.getValue(sourceDepotId)
        val destination=depots.getValue(destinationDepotId)
        require(scene.find(source.sceneObjectId)?.active==true && scene.find(destination.sceneObjectId)?.active==true)
        require(distance(vehicle.transform.position,source.position)<=6f){"Vehicle must be at the source depot."}
        val dx=destination.position.x-source.position.x
        val dz=destination.position.z-source.position.z
        val length=kotlin.math.sqrt(dx*dx+dz*dz).coerceAtLeast(0.001f)
        val approach=Float3(destination.position.x+dx/length*9f,destination.position.y,destination.position.z+dz/length*9f)
        VehicleNavigationSystem.start(scene,vehicleId,listOf(approach),targetSpeed,waypointRadius=2.5f)
        return try {
            dispatchDelivery(scene,orderId,vehicleId,sourceDepotId,destinationDepotId,itemId,quantity,unitWeightKg)
        } catch(error:Throwable) {
            VehicleNavigationSystem.stop(scene,vehicleId)
            throw error
        }
    }

    fun advanceAutonomous(scene:GameObjectScene,deltaSeconds:Float,fuelSystem:WaterEnergyFuelSystem?=null):VehicleTransportUpdate {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..0.25f)
        val previouslyDelivered=deliveries.values.filter{it.status==VehicleDeliveryStatus.DELIVERED}.map{it.id}.toSet()
        val activeVehicles=deliveries.values.filter{it.status==VehicleDeliveryStatus.IN_TRANSIT}.map{it.vehicleId}.distinct()
        activeVehicles.forEach { vehicleId ->
            val vehicle=scene.find(vehicleId)?:return@forEach
            val destinationId=deliveries.values.firstOrNull{it.vehicleId==vehicleId && it.status==VehicleDeliveryStatus.IN_TRANSIT}?.destinationDepotId
            val destination=if(destinationId==null)null else depots[destinationId]
            val alreadyAtDepot=destination!=null && distance(vehicle.transform.position,destination.position)<=10f
            if(!alreadyAtDepot && vehicle.active && vehicle.vehicle!=null && vehicle.vehicle!!.navigation?.enabled==true) {
                val input=VehicleNavigationSystem.advance(scene,vehicleId,deltaSeconds)
                if(fuelSystem!=null && fuelSystem.fuelState(vehicleId)!=null) {
                    fuelSystem.advanceVehicle(scene,vehicleId,input,deltaSeconds)
                } else {
                    VehicleSystem.advance(scene,vehicleId,input,deltaSeconds)
                }
            }
        }
        val update=advance(scene,deltaSeconds)
        deliveries.values.filter{it.status==VehicleDeliveryStatus.ARRIVED}.toList().forEach{completeDelivery(scene,it.id)}
        val completed=deliveries.values.filter{it.status==VehicleDeliveryStatus.DELIVERED && it.id !in previouslyDelivered}
        return VehicleTransportUpdate(snapshot(),update.events+completed.map{"DELIVERY_COMPLETED:"+it.id})
    }

    fun board(scene:GameObjectScene,vehicleId:String,characterId:String,radius:Float=5f):VehiclePassenger {
        require(radius.isFinite() && radius>0f)
        val vehicle=scene.find(vehicleId)?:error("Vehicle does not exist.")
        val character=scene.find(characterId)?:error("Character does not exist.")
        require(vehicle.active && vehicle.vehicle!=null && character.active && character.type==GameObjectType.CHARACTER)
        require(distance(vehicle.transform.position,character.transform.position)<=radius){"Move closer to board the vehicle."}
        require(passengers.values.flatten().none{it.characterId==characterId}){"Character is already inside a vehicle."}
        val occupants=passengers.getOrPut(vehicleId){mutableListOf()}
        val capacity=seatCapacity(vehicle.vehicle!!.kind)
        require(occupants.size<capacity){"Vehicle has no free passenger seats."}
        val seat=occupants.size
        val local=seatOffset(seat,capacity)
        val passenger=VehiclePassenger(characterId,seat,local)
        occupants+=passenger
        character.transform=character.transform.copy(position=worldPosition(vehicle.transform.position,vehicle.vehicle!!.state.headingDegrees,local))
        return passenger
    }

    fun exit(scene:GameObjectScene,vehicleId:String,characterId:String,clearance:Float=2.5f):Float3 {
        require(clearance.isFinite() && clearance>=1f)
        val vehicle=scene.find(vehicleId)?:error("Vehicle does not exist.")
        val character=scene.find(characterId)?:error("Character does not exist.")
        val occupants=passengers[vehicleId]?:error("Vehicle has no passengers.")
        val passenger=occupants.firstOrNull{it.characterId==characterId}?:error("Character is not aboard this vehicle.")
        val heading=vehicle.vehicle?.state?.headingDegrees?:0f
        val side=if(passenger.seatIndex%2==0)-1f else 1f
        val local=Float3(side*clearance,0f,-2f)
        val target=worldPosition(vehicle.transform.position,heading,local)
        require(!scene.environmentCollisionAt(target,Float3(0.35f,0.9f,0.35f))){"No safe space to exit the vehicle."}
        val blocked=scene.all().any{obj->
            obj.id!=vehicleId && obj.id!=characterId && obj.parentId!=vehicleId && obj.active &&
                obj.collider?.let{it.enabled&&!it.isTrigger}==true &&
                distanceXZ(target,obj.transform.position)<clearance*0.45f
        }
        require(!blocked){"The exit area is blocked."}
        character.transform=character.transform.copy(position=target)
        occupants.remove(passenger)
        if(occupants.isEmpty())passengers.remove(vehicleId)
        return target
    }

    fun loadCargo(scene:GameObjectScene,vehicleId:String,depotId:String,itemId:String,quantity:Int,
        unitWeightKg:Float,radius:Float=6f):VehicleCargoStack {
        require(quantity>0 && unitWeightKg.isFinite() && unitWeightKg>0f && radius.isFinite() && radius>0f && itemId.isNotBlank())
        val vehicle=scene.find(vehicleId)?:error("Vehicle does not exist.")
        val depot=depots[depotId]?:error("Supply depot does not exist.")
        val depotObject=scene.find(depot.sceneObjectId)?:error("Supply depot object is missing.")
        require(vehicle.active && vehicle.vehicle!=null && depotObject.active)
        require(distance(vehicle.transform.position,depot.position)<=radius){"Vehicle must be at the supply depot."}
        val available=depot.stock[itemId]?:0
        require(available>=quantity){"Depot does not have enough stock."}
        val stacks=cargo.getOrPut(vehicleId){mutableListOf()}
        val existing=stacks.firstOrNull{it.itemId==itemId}
        require(existing==null || kotlin.math.abs(existing.unitWeightKg-unitWeightKg)<0.0001f){"Cargo item weight does not match existing stack."}
        val currentWeight=stacks.sumOf{it.totalWeightKg.toDouble()}.toFloat()
        require(currentWeight+quantity*unitWeightKg<=cargoCapacityKg(vehicle.vehicle!!.kind)){"Vehicle cargo weight capacity exceeded."}
        if(existing==null)stacks+=VehicleCargoStack(itemId,quantity,unitWeightKg)
        else {stacks[stacks.indexOf(existing)]=existing.copy(quantity=existing.quantity+quantity)}
        depots[depotId]=depot.copy(stock=depot.stock+(itemId to (available-quantity)))
        return stacks.first{it.itemId==itemId}
    }

    fun unloadCargo(scene:GameObjectScene,vehicleId:String,depotId:String,itemId:String,quantity:Int,
        radius:Float=6f):VehicleCargoStack? {
        require(quantity>0 && radius.isFinite() && radius>0f && itemId.isNotBlank())
        val vehicle=scene.find(vehicleId)?:error("Vehicle does not exist.")
        val depot=depots[depotId]?:error("Supply depot does not exist.")
        val depotObject=scene.find(depot.sceneObjectId)?:error("Supply depot object is missing.")
        require(vehicle.active && vehicle.vehicle!=null && depotObject.active)
        require(distance(vehicle.transform.position,depot.position)<=radius){"Vehicle must be at the receiving depot."}
        val stacks=cargo[vehicleId]?:error("Vehicle cargo is empty.")
        val stack=stacks.firstOrNull{it.itemId==itemId}?:error("Cargo item not found.")
        require(stack.quantity>=quantity){"Not enough cargo to unload."}
        val remaining=stack.quantity-quantity
        if(remaining==0)stacks.remove(stack) else stacks[stacks.indexOf(stack)]=stack.copy(quantity=remaining)
        if(stacks.isEmpty())cargo.remove(vehicleId)
        val received=depot.stock[itemId]?:0
        depots[depotId]=depot.copy(stock=depot.stock+(itemId to (received+quantity)))
        return stacks.firstOrNull{it.itemId==itemId}
    }

    fun dispatchDelivery(scene:GameObjectScene,orderId:String,vehicleId:String,sourceDepotId:String,
        destinationDepotId:String,itemId:String,quantity:Int,unitWeightKg:Float):VehicleDeliveryOrder {
        require(orderId.isNotBlank() && orderId !in deliveries)
        require(sourceDepotId!=destinationDepotId && depots.containsKey(destinationDepotId))
        loadCargo(scene,vehicleId,sourceDepotId,itemId,quantity,unitWeightKg)
        return VehicleDeliveryOrder(orderId,vehicleId,sourceDepotId,destinationDepotId,itemId,quantity,unitWeightKg)
            .also{deliveries[orderId]=it}
    }

    fun completeDelivery(scene:GameObjectScene,orderId:String):VehicleDeliveryOrder {
        val order=deliveries[orderId]?:error("Delivery order does not exist.")
        require(order.status==VehicleDeliveryStatus.ARRIVED){"Vehicle has not reached the destination depot."}
        unloadCargo(scene,order.vehicleId,order.destinationDepotId,order.itemId,order.quantity,radius=10f)
        return order.copy(status=VehicleDeliveryStatus.DELIVERED).also{deliveries[orderId]=it}
    }

    fun cancelDelivery(orderId:String):VehicleDeliveryOrder {
        val order=deliveries[orderId]?:error("Delivery order does not exist.")
        require(order.status!=VehicleDeliveryStatus.DELIVERED)
        return order.copy(status=VehicleDeliveryStatus.CANCELLED).also{deliveries[orderId]=it}
    }

    /** Call after vehicle physics each frame; carries passengers and detects arrival at destination depots. */
    fun advance(scene:GameObjectScene,deltaSeconds:Float):VehicleTransportUpdate {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..0.25f)
        val events=mutableListOf<String>()
        passengers.toMap().forEach{(vehicleId,list)->
            val vehicle=scene.find(vehicleId)
            if(vehicle==null || !vehicle.active || vehicle.vehicle==null) {
                list.forEach{events+="PASSENGER_VEHICLE_UNAVAILABLE:${it.characterId}"}
                passengers.remove(vehicleId)
            } else list.forEach{passenger->
                scene.find(passenger.characterId)?.let{character->
                    if(character.active)character.transform=character.transform.copy(position=
                        worldPosition(vehicle.transform.position,vehicle.vehicle!!.state.headingDegrees,passenger.localOffset))
                }
            }
        }
        deliveries.values.filter{it.status==VehicleDeliveryStatus.IN_TRANSIT}.toList().forEach{order->
            val vehicle=scene.find(order.vehicleId)
            val destination=depots[order.destinationDepotId]
            if(vehicle!=null && vehicle.active && destination!=null &&
                distance(vehicle.transform.position,destination.position)<=10f) {
                deliveries[order.id]=order.copy(status=VehicleDeliveryStatus.ARRIVED)
                events+="DELIVERY_ARRIVED:${order.id}"
            }
        }
        return VehicleTransportUpdate(snapshot(),events)
    }

    fun snapshot()=VehicleTransportSnapshot(
        passengers.mapValues{it.value.toList()},cargo.mapValues{it.value.toList()},
        depots.values.toList(),deliveries.values.toList()
    )

    companion object {
        fun seatCapacity(kind:VehicleKind):Int=when(kind) {
            VehicleKind.MILITARY_TRANSPORT,VehicleKind.BUS,VehicleKind.COACH,VehicleKind.PASSENGER_TRAIN,VehicleKind.METRO->24
            VehicleKind.APC,VehicleKind.SCHOOL_BUS,VehicleKind.FERRY->12
            VehicleKind.MILITARY_JEEP,VehicleKind.SUV,VehicleKind.VAN,VehicleKind.MINIVAN,VehicleKind.AMBULANCE->6
            VehicleKind.PICKUP,VehicleKind.MILITARY_TRUCK,VehicleKind.BOX_TRUCK->3
            VehicleKind.MOTORCYCLE,VehicleKind.SPORT_BIKE,VehicleKind.CRUISER_BIKE->2
            else->4
        }
        fun cargoCapacityKg(kind:VehicleKind):Float=when(kind) {
            VehicleKind.SEMI_TRUCK,VehicleKind.FREIGHT_TRAIN,VehicleKind.CARGO_SHIP->24000f
            VehicleKind.MILITARY_TRUCK,VehicleKind.MILITARY_TRANSPORT,VehicleKind.APC->9000f
            VehicleKind.BOX_TRUCK,VehicleKind.DUMP_TRUCK,VehicleKind.CEMENT_MIXER->6500f
            VehicleKind.PICKUP->1200f
            VehicleKind.DELIVERY_VAN,VehicleKind.VAN,VehicleKind.MINIVAN->1600f
            VehicleKind.CARGO_PLANE->30000f
            VehicleKind.FERRY->8000f
            else->350f
        }
        private fun worldPosition(origin:Float3,headingDegrees:Float,local:Float3):Float3 {
            val a=Math.toRadians(headingDegrees.toDouble())
            return Float3(origin.x+local.x*cos(a).toFloat()+local.z*sin(a).toFloat(),
                origin.y+local.y,origin.z-local.x*sin(a).toFloat()+local.z*cos(a).toFloat())
        }
        private fun seatOffset(index:Int,capacity:Int):Float3 {
            val row=index/2
            val side=if(index%2==0)-0.42f else 0.42f
            return Float3(side,0.35f,-0.35f-row*0.72f)
        }
        private fun distance(a:Float3,b:Float3):Float {
            val x=a.x-b.x;val y=a.y-b.y;val z=a.z-b.z
            return sqrt(x*x+y*y+z*z)
        }
        private fun distanceXZ(a:Float3,b:Float3):Float {
            val x=a.x-b.x;val z=a.z-b.z
            return sqrt(x*x+z*z)
        }
    }
}
