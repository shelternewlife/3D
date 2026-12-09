package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class WaterEnergyFuelSystemTest {
    @Test fun waterCollectionPurificationAndDrinkingAffectSurvival() {
        val scene=GameObjectScene();val c=scene.create(GameObjectType.CHARACTER,"Player");val s=WaterEnergyFuelSystem()
        s.createWaterSource(scene,"well",WaterSourceKind.WELL,Float3(1f,0f,0f),20f,20f)
        s.collectWater(scene,c.id,"well",3f);s.addFuel(c.id,VehicleFuelKind.GASOLINE,2f)
        val clean=s.boilWater(c.id,VehicleFuelKind.GASOLINE,0.2f,2f)
        assertEquals(WaterQuality.POTABLE,clean.quality)
        val needs=SurvivalNeedsSystem.create(scene,c.id).copy(thirst=50f)
        val (remaining,update)=s.drink(c.id,needs,1f)
        assertEquals(2f,remaining.liters,0.001f);assertEquals(85f,update.state.thirst,0.001f)
    }
    @Test fun waterSourceDepletesAndRegenerates() {
        val scene=GameObjectScene();val c=scene.create(GameObjectType.CHARACTER,"Player");val s=WaterEnergyFuelSystem()
        s.createWaterSource(scene,"spring",WaterSourceKind.RIVER,c.transform.position,2f,5f,refillLitersPerSecond=0.5f)
        s.collectWater(scene,c.id,"spring",2f);assertEquals(0f,s.waterSources().single().liters,0.001f)
        s.advance(scene,4f);assertEquals(2f,s.waterSources().single().liters,0.001f)
    }
    @Test fun generatorPowersConnectedLampAndConsumesFuel() {
        val scene=GameObjectScene();val s=WaterEnergyFuelSystem()
        s.createEnergyDevice(scene,"gen",EnergyDeviceKind.GENERATOR,Float3(),generationWatts=1000f,fuelLiters=1f,fuelLitersPerHour=0.1f)
        val lamp=s.createEnergyDevice(scene,"lamp",EnergyDeviceKind.CONSUMER,Float3(1f,0f,0f),demandWatts=100f)
        s.connectEnergy("gen","lamp");val result=s.advance(scene,360f)
        assertTrue(result.energy.first{it.id=="lamp"}.powered)
        assertTrue(result.energy.first{it.id=="gen"}.fuelLiters<1f)
        assertTrue(scene.find(lamp.sceneObjectId)!!.light!!.enabled)
    }
    @Test fun batterySuppliesConsumerWhenConnected() {
        val scene=GameObjectScene();val s=WaterEnergyFuelSystem()
        s.createEnergyDevice(scene,"battery",EnergyDeviceKind.BATTERY,Float3(),batteryCapacityWh=500f,initialChargeWh=200f)
        s.createEnergyDevice(scene,"lamp",EnergyDeviceKind.CONSUMER,Float3(1f,0f,0f),demandWatts=100f)
        s.connectEnergy("battery","lamp");s.advance(scene,3600f)
        assertTrue(s.energyDevices().first{it.id=="lamp"}.powered)
        assertEquals(100f,s.energyDevices().first{it.id=="battery"}.chargeWh,0.01f)
    }
    @Test fun vehicleFuelIsConsumedAndRefuelingChecksDistanceAndFuelType() {
        val scene=GameObjectScene();val c=scene.create(GameObjectType.CHARACTER,"Driver")
        val vehicle=VehicleSystem.create(scene,VehicleKind.SEDAN);val s=WaterEnergyFuelSystem()
        s.addFuel(c.id,VehicleFuelKind.GASOLINE,20f);s.registerVehicle(vehicle.rootId,VehicleFuelKind.GASOLINE,40f,1f,10f)
        s.refuelVehicle(scene,c.id,vehicle.rootId,10f);val before=s.fuelState(vehicle.rootId)!!.remaining
        s.advanceVehicle(scene,vehicle.rootId,VehicleInput(throttle=1f),0.25f)
        assertTrue(s.fuelState(vehicle.rootId)!!.remaining<before)
        assertNotNull(runCatching{s.addFuel(c.id,VehicleFuelKind.DIESEL,1f)}.getOrNull())
    }
    @Test fun generatorCanBeRefueledFromNearbyCharacterFuelStock() {
        val scene=GameObjectScene();val c=scene.create(GameObjectType.CHARACTER,"Technician");val s=WaterEnergyFuelSystem()
        val generator=s.createEnergyDevice(scene,"gen",EnergyDeviceKind.GENERATOR,Float3(1f,0f,0f),
            generationWatts=500f,fuelKind=VehicleFuelKind.DIESEL)
        s.addFuel(c.id,VehicleFuelKind.DIESEL,4f)
        val updated=s.refuelGenerator(scene,c.id,"gen",2f)
        assertEquals(2f,updated.fuelLiters,0.001f)
        assertEquals(2f,s.fuelInventory(c.id).liters[VehicleFuelKind.DIESEL]!!,0.001f)
    }
    @Test fun snapshotRestoresAllUtilityStates() {
        val scene=GameObjectScene();val c=scene.create(GameObjectType.CHARACTER,"Player");val s=WaterEnergyFuelSystem()
        s.createWaterSource(scene,"well",WaterSourceKind.WELL,Float3(),5f,10f);s.collectWater(scene,c.id,"well",2f)
        s.addFuel(c.id,VehicleFuelKind.DIESEL,3f)
        assertEquals(s.snapshot(),WaterEnergyFuelSystem(s.snapshot()).snapshot())
    }
}
