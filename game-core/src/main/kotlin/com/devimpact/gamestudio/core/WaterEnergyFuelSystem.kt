package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable enum class WaterQuality { POTABLE, UNTREATED, CONTAMINATED }
@Serializable enum class WaterSourceKind { WELL, RIVER, LAKE, RAIN_TANK }
@Serializable data class WaterSource(val id:String,val sceneObjectId:String,val kind:WaterSourceKind,val position:Float3,
    val liters:Float,val capacityLiters:Float,val refillLitersPerSecond:Float=0f,val quality:WaterQuality=WaterQuality.UNTREATED) {
    init { require(id.isNotBlank()&&sceneObjectId.isNotBlank()); require(listOf(liters,capacityLiters,refillLitersPerSecond).all{it.isFinite()}); require(capacityLiters>0f&&liters in 0f..capacityLiters&&refillLitersPerSecond>=0f) }
}
@Serializable data class WaterContainer(val characterId:String,val capacityLiters:Float=10f,val liters:Float=0f,val quality:WaterQuality=WaterQuality.POTABLE) {
    init { require(characterId.isNotBlank()&&capacityLiters.isFinite()&&capacityLiters>0f&&liters.isFinite()&&liters in 0f..capacityLiters) }
}
@Serializable enum class EnergyDeviceKind { GENERATOR, BATTERY, CONSUMER }
@Serializable data class EnergyDevice(val id:String,val sceneObjectId:String,val kind:EnergyDeviceKind,
    val connectedTo:List<String> = emptyList(),val active:Boolean=true,val generationWatts:Float=0f,val demandWatts:Float=0f,
    val batteryCapacityWh:Float=0f,val chargeWh:Float=0f,val fuelLiters:Float=0f,val fuelLitersPerHour:Float=0f,
    val fuelKind:VehicleFuelKind=VehicleFuelKind.GASOLINE,val powered:Boolean=false,val generatedWh:Float=0f,val consumedWh:Float=0f) {
    init {
        require(id.isNotBlank()&&sceneObjectId.isNotBlank()&&connectedTo.distinct().size==connectedTo.size&&connectedTo.none{it==id||it.isBlank()})
        require(listOf(generationWatts,demandWatts,batteryCapacityWh,chargeWh,fuelLiters,fuelLitersPerHour,generatedWh,consumedWh).all{it.isFinite()&&it>=0f})
        require(chargeWh<=batteryCapacityWh&&(kind==EnergyDeviceKind.BATTERY||batteryCapacityWh==0f))
        require((kind==EnergyDeviceKind.GENERATOR||generationWatts==0f)&&(kind==EnergyDeviceKind.CONSUMER||demandWatts==0f)&&(kind==EnergyDeviceKind.BATTERY||batteryCapacityWh==0f))
    }
}
@Serializable enum class VehicleFuelKind { GASOLINE, DIESEL, JET_FUEL }
@Serializable data class VehicleFuelState(val vehicleId:String,val kind:VehicleFuelKind,val capacity:Float,val remaining:Float,val consumptionLitersPerHour:Float) {
    init { require(vehicleId.isNotBlank()&&capacity.isFinite()&&capacity>0f&&remaining.isFinite()&&remaining in 0f..capacity&&consumptionLitersPerHour.isFinite()&&consumptionLitersPerHour>=0f) }
}
@Serializable data class UtilityFuelInventory(val characterId:String,val liters:Map<VehicleFuelKind,Float> = emptyMap()) {
    init { require(characterId.isNotBlank()&&liters.values.all{it.isFinite()&&it>=0f}) }
}
@Serializable data class WaterEnergyFuelSnapshot(val waterSources:List<WaterSource> = emptyList(),val waterContainers:List<WaterContainer> = emptyList(),
    val energyDevices:List<EnergyDevice> = emptyList(),val vehicleFuel:List<VehicleFuelState> = emptyList(),val fuelInventories:List<UtilityFuelInventory> = emptyList()) {
    init { require(waterSources.map{it.id}.distinct().size==waterSources.size&&waterContainers.map{it.characterId}.distinct().size==waterContainers.size&&energyDevices.map{it.id}.distinct().size==energyDevices.size&&vehicleFuel.map{it.vehicleId}.distinct().size==vehicleFuel.size&&fuelInventories.map{it.characterId}.distinct().size==fuelInventories.size) }
}
data class UtilityUpdate(val water:List<WaterSource>,val energy:List<EnergyDevice>,val events:List<String>)
data class FueledVehicleUpdate(val motion:VehicleMotionState,val fuel:VehicleFuelState)

/** Water collection and purification, connected electrical generation/storage/loads, and fuel-consuming vehicles. */
class WaterEnergyFuelSystem(initial:WaterEnergyFuelSnapshot=WaterEnergyFuelSnapshot()) {
    private val waterSources=linkedMapOf<String,WaterSource>().apply{initial.waterSources.forEach{put(it.id,it)}}
    private val waterContainers=linkedMapOf<String,WaterContainer>().apply{initial.waterContainers.forEach{put(it.characterId,it)}}
    private val energyDevices=linkedMapOf<String,EnergyDevice>().apply{initial.energyDevices.forEach{put(it.id,it)}}
    private val vehicleFuel=linkedMapOf<String,VehicleFuelState>().apply{initial.vehicleFuel.forEach{put(it.vehicleId,it)}}
    private val fuelInventories=linkedMapOf<String,UtilityFuelInventory>().apply{initial.fuelInventories.forEach{put(it.characterId,it)}}
    fun waterContainer(id:String)=waterContainers[id]?:WaterContainer(id)
    fun waterSources()=waterSources.values.toList()
    fun energyDevices()=energyDevices.values.toList()
    fun fuelState(id:String)=vehicleFuel[id]
    fun fuelInventory(id:String)=fuelInventories[id]?:UtilityFuelInventory(id)

    fun createWaterSource(scene:GameObjectScene,id:String,kind:WaterSourceKind,position:Float3,liters:Float,capacityLiters:Float,
        quality:WaterQuality=WaterQuality.UNTREATED,refillLitersPerSecond:Float=0f):WaterSource {
        require(id.isNotBlank()&&id !in waterSources)
        val obj=scene.create(if(kind==WaterSourceKind.WELL)GameObjectType.CYLINDER else GameObjectType.CUBE,"Water: $kind")
        obj.transform=ObjectTransform(position=position,scale=if(kind==WaterSourceKind.WELL)Float3(1f,0.6f,1f)else Float3(1.2f,0.6f,1.2f))
        obj.material=MaterialComponent(if(kind==WaterSourceKind.WELL)Float3(0.35f,0.3f,0.22f)else Float3(0.08f,0.35f,0.72f))
        obj.collider=ColliderComponent(ColliderShape.BOX,isTrigger=true)
        return WaterSource(id,obj.id,kind,position,liters,capacityLiters,refillLitersPerSecond,quality).also{waterSources[id]=it}
    }
    fun collectWater(scene:GameObjectScene,characterId:String,sourceId:String,requestedLiters:Float,radius:Float=3f):WaterContainer {
        require(requestedLiters.isFinite()&&requestedLiters>0f&&radius.isFinite()&&radius>0f)
        val c=scene.find(characterId)?:error("Character does not exist.")
        val src=waterSources[sourceId]?:error("Water source does not exist.")
        val obj=scene.find(src.sceneObjectId)?:error("Water source object is missing.")
        require(c.active&&c.type==GameObjectType.CHARACTER&&obj.active)
        require(distanceSquared(c.transform.position,obj.transform.position)<=radius*radius){"Move closer to the water source."}
        require(src.liters>0f){"Water source is empty."}
        val old=waterContainer(characterId)
        val amount=minOf(requestedLiters,src.liters,old.capacityLiters-old.liters)
        require(amount>0.0001f){"Water container is full."}
        val quality=if(old.liters<=0f)src.quality else if(old.quality==src.quality)old.quality else WaterQuality.CONTAMINATED
        val next=old.copy(liters=old.liters+amount,quality=quality)
        waterContainers[characterId]=next;waterSources[sourceId]=src.copy(liters=src.liters-amount)
        return next
    }
    fun boilWater(characterId:String,fuelKind:VehicleFuelKind,fuelLiters:Float,litersToBoil:Float):WaterContainer {
        require(fuelLiters.isFinite()&&fuelLiters>0f&&litersToBoil.isFinite()&&litersToBoil>0f)
        val w=waterContainer(characterId)
        require(w.liters>=litersToBoil&&w.quality!=WaterQuality.POTABLE){"Insufficient untreated water."}
        consumeFuel(characterId,fuelKind,fuelLiters)
        return w.copy(quality=WaterQuality.POTABLE).also{waterContainers[characterId]=it}
    }
    fun drink(characterId:String,needs:SurvivalNeedsState,liters:Float,hydrationPerLiter:Float=35f):Pair<WaterContainer,SurvivalNeedsUpdate> {
        require(liters.isFinite()&&liters>0f&&hydrationPerLiter.isFinite()&&hydrationPerLiter>0f)
        val w=waterContainer(characterId)
        require(w.quality==WaterQuality.POTABLE){"Water must be purified before drinking."}
        require(w.liters>=liters&&needs.characterId==characterId)
        val update=SurvivalNeedsSystem.drink(needs,liters*hydrationPerLiter)
        val next=w.copy(liters=w.liters-liters);waterContainers[characterId]=next
        return next to update
    }
    fun createEnergyDevice(scene:GameObjectScene,id:String,kind:EnergyDeviceKind,position:Float3,generationWatts:Float=0f,
        demandWatts:Float=0f,batteryCapacityWh:Float=0f,initialChargeWh:Float=0f,fuelLiters:Float=0f,fuelLitersPerHour:Float=0f,fuelKind:VehicleFuelKind=VehicleFuelKind.GASOLINE):EnergyDevice {
        require(id.isNotBlank()&&id !in energyDevices)
        val obj=scene.create(GameObjectType.CUBE,"Power: $id");obj.transform=ObjectTransform(position=position,scale=Float3(0.7f,0.8f,0.7f))
        obj.material=MaterialComponent(when(kind){EnergyDeviceKind.GENERATOR->Float3(0.28f,0.3f,0.32f);EnergyDeviceKind.BATTERY->Float3(0.12f,0.42f,0.2f);EnergyDeviceKind.CONSUMER->Float3(0.75f,0.65f,0.18f)})
        obj.collider=ColliderComponent(ColliderShape.BOX)
        if(kind==EnergyDeviceKind.CONSUMER)obj.light=LightComponent(kind="POINT",intensity=0f,enabled=false)
        return EnergyDevice(id,obj.id,kind,generationWatts=generationWatts,demandWatts=demandWatts,batteryCapacityWh=batteryCapacityWh,
            chargeWh=initialChargeWh,fuelLiters=fuelLiters,fuelLitersPerHour=fuelLitersPerHour,fuelKind=fuelKind).also{energyDevices[id]=it}
    }
    /** Connect a generator/battery to a consumer, or a generator to a battery for charging. */
    fun connectEnergy(sourceId:String,targetId:String) {
        require(sourceId!=targetId)
        val source=energyDevices[sourceId]?:error("Power source does not exist.")
        val target=energyDevices[targetId]?:error("Power target does not exist.")
        require(source.kind!=EnergyDeviceKind.CONSUMER)
        require((target.kind==EnergyDeviceKind.CONSUMER)||(source.kind==EnergyDeviceKind.GENERATOR&&target.kind==EnergyDeviceKind.BATTERY))
        energyDevices[targetId]=target.copy(connectedTo=(target.connectedTo+sourceId).distinct())
    }
    fun addFuel(characterId:String,kind:VehicleFuelKind,liters:Float,maxLiters:Float=200f):UtilityFuelInventory {
        require(liters.isFinite()&&liters>0f&&maxLiters.isFinite()&&maxLiters>0f)
        val old=fuelInventory(characterId);val amount=(old.liters[kind]?:0f)+liters
        require(amount<=maxLiters){"Portable fuel capacity exceeded."}
        return old.copy(liters=old.liters+(kind to amount)).also{fuelInventories[characterId]=it}
    }
    fun registerVehicle(vehicleId:String,kind:VehicleFuelKind,capacity:Float,initialLiters:Float,consumptionLitersPerHour:Float):VehicleFuelState {
        require(vehicleId !in vehicleFuel)
        return VehicleFuelState(vehicleId,kind,capacity,initialLiters,consumptionLitersPerHour).also{vehicleFuel[vehicleId]=it}
    }
    fun refuelVehicle(scene:GameObjectScene,characterId:String,vehicleId:String,liters:Float,radius:Float=4f):VehicleFuelState {
        require(liters.isFinite()&&liters>0f&&radius.isFinite()&&radius>0f)
        val c=scene.find(characterId)?:error("Character does not exist.");val v=scene.find(vehicleId)?:error("Vehicle does not exist.")
        val f=vehicleFuel[vehicleId]?:error("Vehicle has no registered fuel tank.")
        require(c.type==GameObjectType.CHARACTER&&v.vehicle!=null&&c.active&&v.active)
        require(distanceSquared(c.transform.position,v.transform.position)<=radius*radius){"Move closer to the vehicle."}
        val amount=minOf(liters,fuelInventory(characterId).liters[f.kind]?:0f,f.capacity-f.remaining)
        require(amount>0.0001f){"No compatible fuel or tank is full."}
        consumeFuel(characterId,f.kind,amount)
        return f.copy(remaining=f.remaining+amount).also{vehicleFuel[vehicleId]=it}
    }
    fun refuelGenerator(scene:GameObjectScene,characterId:String,deviceId:String,liters:Float,radius:Float=3f):EnergyDevice {
        require(liters.isFinite()&&liters>0f&&radius.isFinite()&&radius>0f)
        val character=scene.find(characterId)?:error("Character does not exist.")
        val device=energyDevices[deviceId]?:error("Generator does not exist.")
        val obj=scene.find(device.sceneObjectId)?:error("Generator scene object is missing.")
        require(device.kind==EnergyDeviceKind.GENERATOR&&character.type==GameObjectType.CHARACTER&&character.active&&obj.active)
        require(distanceSquared(character.transform.position,obj.transform.position)<=radius*radius){"Move closer to the generator."}
        val available=fuelInventory(characterId).liters[device.fuelKind]?:0f
        val amount=minOf(liters,available)
        require(amount>0.0001f){"No compatible generator fuel."}
        consumeFuel(characterId,device.fuelKind,amount)
        return device.copy(fuelLiters=device.fuelLiters+amount).also{energyDevices[deviceId]=it}
    }
    fun advanceVehicle(scene:GameObjectScene,vehicleId:String,input:VehicleInput,deltaSeconds:Float):FueledVehicleUpdate {
        require(deltaSeconds.isFinite()&&deltaSeconds in 0f..0.25f)
        val f=vehicleFuel[vehicleId]?:error("Vehicle has no registered fuel tank.")
        val root=scene.find(vehicleId)?:error("Vehicle does not exist.")
        require(root.vehicle!=null){"Object is not a vehicle."}
        val demand=f.consumptionLitersPerHour*(0.12f+kotlin.math.abs(input.throttle))*deltaSeconds/3600f
        val ratio=if(demand<=0f)1f else (f.remaining/demand).coerceIn(0f,1f)
        val effective=if(f.remaining<=0f)input.copy(throttle=0f,brake=1f)else input.copy(throttle=input.throttle*ratio)
        val motion=VehicleSystem.advance(scene,vehicleId,effective,deltaSeconds)
        val used=minOf(f.remaining,demand*ratio)
        val next=f.copy(remaining=(f.remaining-used).coerceAtLeast(0f));vehicleFuel[vehicleId]=next
        return FueledVehicleUpdate(motion,next)
    }
    fun advance(scene:GameObjectScene,deltaSeconds:Float):UtilityUpdate {
        require(deltaSeconds.isFinite()&&deltaSeconds in 0f..3600f)
        val events=mutableListOf<String>()
        waterSources.values.toList().forEach{src->if(src.refillLitersPerSecond>0f&&src.liters<src.capacityLiters)waterSources[src.id]=src.copy(liters=(src.liters+src.refillLitersPerSecond*deltaSeconds).coerceAtMost(src.capacityLiters))}
        val generated=mutableMapOf<String,Float>()
        energyDevices.values.toList().forEach{d->
            if(d.kind!=EnergyDeviceKind.GENERATOR||!d.active)return@forEach
            val need=d.fuelLitersPerHour*deltaSeconds/3600f
            val ratio=if(need<=0f)1f else(d.fuelLiters/need).coerceIn(0f,1f)
            val energy=d.generationWatts*deltaSeconds/3600f*ratio
            energyDevices[d.id]=d.copy(fuelLiters=d.fuelLiters-minOf(d.fuelLiters,need),generatedWh=energy)
            generated[d.id]=energy
            if(ratio<1f)events+="GENERATOR_FUEL_EMPTY:${d.id}"
        }
        energyDevices.values.filter{it.kind==EnergyDeviceKind.CONSUMER}.forEach{consumer->
            var remaining=if(consumer.active)consumer.demandWatts*deltaSeconds/3600f else 0f
            for(sourceId in consumer.connectedTo){
                val src=energyDevices[sourceId]?:continue
                if(src.kind==EnergyDeviceKind.GENERATOR){val used=minOf(generated[sourceId]?:0f,remaining);generated[sourceId]=(generated[sourceId]?:0f)-used;remaining-=used}
                else if(src.kind==EnergyDeviceKind.BATTERY){val b=energyDevices[sourceId]?:continue;val used=minOf(b.chargeWh,remaining);energyDevices[sourceId]=b.copy(chargeWh=b.chargeWh-used,consumedWh=used);remaining-=used}
                if(remaining<=0.0001f)break
            }
            val powered=consumer.active&&remaining<=0.0001f
            energyDevices[consumer.id]=consumer.copy(powered=powered,consumedWh=(consumer.demandWatts*deltaSeconds/3600f-remaining).coerceAtLeast(0f))
            scene.find(consumer.sceneObjectId)?.let{it.light=it.light?.copy(enabled=powered,intensity=if(powered)4f else 0f)}
            if(consumer.active&&!powered)events+="POWER_LOSS:${consumer.id}"
        }
        energyDevices.values.filter{it.kind==EnergyDeviceKind.BATTERY}.forEach{b->
            var charge=b.chargeWh
            for(generatorId in b.connectedTo){val available=generated[generatorId]?:0f;val stored=minOf(available,b.batteryCapacityWh-charge);charge+=stored;generated[generatorId]=available-stored}
            energyDevices[b.id]=b.copy(chargeWh=charge.coerceAtMost(b.batteryCapacityWh))
        }
        return UtilityUpdate(waterSources.values.toList(),energyDevices.values.toList(),events)
    }
    fun snapshot()=WaterEnergyFuelSnapshot(waterSources.values.toList(),waterContainers.values.toList(),energyDevices.values.toList(),vehicleFuel.values.toList(),fuelInventories.values.toList())
    private fun consumeFuel(id:String,kind:VehicleFuelKind,liters:Float){
        val old=fuelInventory(id);val available=old.liters[kind]?:0f;require(available+0.0001f>=liters){"Not enough compatible fuel."}
        val left=(available-liters).coerceAtLeast(0f)
        fuelInventories[id]=old.copy(liters=if(left<=0.0001f)old.liters-kind else old.liters+(kind to left))
    }
    private fun distanceSquared(a:Float3,b:Float3):Float{val x=a.x-b.x;val y=a.y-b.y;val z=a.z-b.z;return x*x+y*y+z*z}
}
