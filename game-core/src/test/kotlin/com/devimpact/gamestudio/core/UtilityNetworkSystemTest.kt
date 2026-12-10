package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class UtilityNetworkSystemTest {
    @Test fun waterFlowsThroughOpenPipeAndValveStopsSupply() {
        val scene=GameObjectScene()
        val system=UtilityNetworkSystem()
        system.createNode(scene,"well",UtilityNetworkKind.WATER,UtilityNodeRole.SOURCE,Float3(),capacity=100f,productionPerSecond=4f)
        val tap=system.createNode(scene,"tap",UtilityNetworkKind.WATER,UtilityNodeRole.CONSUMER,Float3(4f,0f,0f),demandPerSecond=2f)
        system.connect(scene,"water-main","well","tap",3f)
        val flowing=system.advance(scene,2f)
        assertEquals(4f,system.node("tap")!!.deliveredLastStep,0.001f)
        assertTrue(flowing.events.none{it.contains("UTILITY_SHORTAGE")})
        system.setValve(scene,"water-main",false)
        val stopped=system.advance(scene,2f)
        assertEquals(0f,system.node("tap")!!.deliveredLastStep,0.001f)
        assertTrue(stopped.events.any{it=="UTILITY_SHORTAGE:WATER:tap"})
        assertTrue(scene.find(tap.sceneObjectId)!!.active)
    }

    @Test fun electricityNetworkPowersRealLightAndGasNetworkDeliversFuel() {
        val scene=GameObjectScene()
        val system=UtilityNetworkSystem()
        val generator=system.createNode(scene,"generator",UtilityNetworkKind.ELECTRICITY,UtilityNodeRole.SOURCE,
            Float3(),capacity=10f,productionPerSecond=1f)
        val lamp=system.createNode(scene,"street-lamp",UtilityNetworkKind.ELECTRICITY,UtilityNodeRole.CONSUMER,
            Float3(3f,0f,0f),demandPerSecond=0.25f)
        system.connect(scene,"power-cable","generator","street-lamp",1f)
        system.advance(scene,2f)
        assertTrue(system.node("street-lamp")!!.powered)
        assertTrue(scene.find(lamp.sceneObjectId)!!.light!!.enabled)

        system.createNode(scene,"gas-tank",UtilityNetworkKind.GAS,UtilityNodeRole.SOURCE,
            Float3(0f,0f,3f),capacity=20f,initialStored=10f)
        val stove=system.createNode(scene,"stove",UtilityNetworkKind.GAS,UtilityNodeRole.CONSUMER,
            Float3(3f,0f,3f),demandPerSecond=0.5f)
        system.connect(scene,"gas-line","gas-tank","stove",1f)
        system.advance(scene,2f)
        assertEquals(1f,system.node("stove")!!.deliveredLastStep,0.001f)
        assertTrue(system.node("stove")!!.powered)
        assertEquals(9f,system.node("gas-tank")!!.stored,0.001f)
        assertEquals(1f,system.node("generator")!!.stored,0.001f)
    }

    @Test fun damagedPipeLeaksConsumesSourceAndCanBeRepaired() {
        val scene=GameObjectScene()
        val system=UtilityNetworkSystem()
        system.createNode(scene,"reservoir",UtilityNetworkKind.WATER,UtilityNodeRole.SOURCE,
            Float3(),capacity=100f,initialStored=50f)
        system.createNode(scene,"house-tap",UtilityNetworkKind.WATER,UtilityNodeRole.CONSUMER,
            Float3(2f,0f,0f),demandPerSecond=1f)
        system.connect(scene,"street-pipe","reservoir","house-tap",2f)
        system.damagePipe(scene,"street-pipe",0.5f)
        val result=system.advance(scene,2f)
        assertTrue(result.leakedByNetwork[UtilityNetworkKind.WATER]!!>0f)
        assertTrue(system.node("reservoir")!!.stored<50f)
        assertTrue(system.pipe("street-pipe")!!.leakRate>0f)
        system.repairPipe(scene,"street-pipe",1f)
        assertEquals(0f,system.pipe("street-pipe")!!.leakRate,0.001f)
        assertEquals(1f,system.pipe("street-pipe")!!.integrity,0.001f)
    }

    @Test fun snapshotRestoresNetworkTopologyAndValveState() {
        val scene=GameObjectScene()
        val system=UtilityNetworkSystem()
        system.createNode(scene,"tank",UtilityNetworkKind.WATER,UtilityNodeRole.SOURCE,Float3(),capacity=30f,initialStored=12f)
        system.createNode(scene,"sink",UtilityNetworkKind.WATER,UtilityNodeRole.CONSUMER,Float3(2f,0f,0f),demandPerSecond=1f)
        system.connect(scene,"pipe","tank","sink",2f)
        system.setValve(scene,"pipe",false)
        val restored=UtilityNetworkSystem(system.snapshot())
        assertEquals(12f,restored.node("tank")!!.stored,0.001f)
        assertFalse(restored.pipe("pipe")!!.open)
        assertEquals(UtilityNetworkKind.WATER,restored.pipe("pipe")!!.network)
    }
    @Test fun wastewaterAndTelecommunicationsUseIndependentNetworksAndTrackConsumption() {
        val scene=GameObjectScene()
        val system=UtilityNetworkSystem()
        system.createNode(scene,"building-waste",UtilityNetworkKind.SEWER,UtilityNodeRole.SOURCE,Float3(),
            capacity=100f,initialStored=20f,productionPerSecond=0.5f)
        val plant=system.createWastewaterTreatment(scene,"treatment-plant",Float3(4f,0f,0f),0.4f)
        system.connect(scene,"sewer-main","building-waste","treatment-plant",1f)
        system.createTelecomExchange(scene,"fiber-exchange",Float3(0f,0f,4f),2f)
        val router=system.createNode(scene,"router",UtilityNetworkKind.TELECOMMUNICATIONS,UtilityNodeRole.CONSUMER,
            Float3(4f,0f,4f),demandPerSecond=1f)
        system.connect(scene,"fiber-link","fiber-exchange","router",2f)
        system.advance(scene,2f)
        assertEquals(0.8f,system.node(plant.id)!!.deliveredLastStep,0.001f)
        assertEquals(2f,system.node(router.id)!!.deliveredLastStep,0.001f)
        assertEquals(0.8f,system.node(plant.id)!!.cumulativeDelivered,0.001f)
        assertTrue(system.node(router.id)!!.powered)
    }

    @Test fun powerOutageTurnsOffStreetLightingAndCanBeRestoredFromSnapshot() {
        val scene=GameObjectScene()
        val system=UtilityNetworkSystem()
        system.createPowerStation(scene,"city-power-plant",Float3(),1f)
        val lamp=system.createStreetLight(scene,"avenue-light",Float3(3f,0f,0f),0.2f)
        system.connect(scene,"avenue-cable","city-power-plant","avenue-light",1f)
        system.advance(scene,2f)
        assertTrue(scene.find(lamp.sceneObjectId)!!.light!!.enabled)
        system.setNetworkOutage(scene,UtilityNetworkKind.ELECTRICITY,true)
        val outage=system.advance(scene,2f)
        assertFalse(system.node("avenue-light")!!.powered)
        assertFalse(scene.find(lamp.sceneObjectId)!!.light!!.enabled)
        assertTrue(outage.events.contains("NETWORK_OUTAGE:ELECTRICITY"))
        val restored=UtilityNetworkSystem(system.snapshot())
        assertTrue(restored.activeOutages().contains(UtilityNetworkKind.ELECTRICITY))
        restored.setNetworkOutage(scene,UtilityNetworkKind.ELECTRICITY,false)
        restored.advance(scene,2f)
        assertTrue(restored.node("avenue-light")!!.powered)
    }

    @Test fun sceneWorldTickAdvancesUtilityNetworksAndPersistsTheirSnapshot() {
        val scene=GameObjectScene()
        val network=scene.utilityNetworkSystem()
        network.createPowerStation(scene,"integrated-station",Float3(),1f,type=UtilityPowerPlantType.NATURAL_GAS)
        val lamp=network.createStreetLight(scene,"integrated-lamp",Float3(3f,0f,0f),0.2f)
        network.connect(scene,"integrated-cable","integrated-station","integrated-lamp",1f)
        scene.advanceWorldPhysics(1f)
        assertTrue(network.node(lamp.id)!!.powered)
        assertTrue(scene.find(lamp.sceneObjectId)!!.light!!.enabled)
        assertEquals(UtilityPowerPlantType.NATURAL_GAS,scene.document().utilityNetworks.powerStations.single().type)
        val restored=GameObjectScene(scene.document())
        assertEquals(UtilityPowerPlantType.NATURAL_GAS,restored.utilityNetworkSystem().powerStations().single().type)
    }

    @Test fun wastewaterPlantConvertsSewageIntoMeasuredTreatedWater() {
        val scene=GameObjectScene()
        val system=scene.utilityNetworkSystem()
        val sewage=system.createNode(scene,"sewage-source",UtilityNetworkKind.SEWER,UtilityNodeRole.SOURCE,
            Float3(),capacity=100f,initialStored=10f)
        val (intake,clean)=system.createWastewaterPlant(scene,"city-treatment",Float3(4f,0f,0f),1f,0.95f)
        system.connect(scene,"sewer-intake-line",sewage.id,intake.id,2f)
        system.advance(scene,2f)
        assertEquals(1.9f,system.node(clean.id)!!.stored,0.001f)
        assertEquals(1.9f,system.wastewaterPlant("city-treatment")!!.cumulativeTreated,0.001f)
        assertEquals(95f,system.wastewaterPlant("city-treatment")!!.treatedWaterQuality,0.001f)
    }

    @Test fun electricalLoadCalculatesVoltageDropAndBrownout() {
        val scene=GameObjectScene()
        val system=UtilityNetworkSystem()
        system.createNode(scene,"grid-source",UtilityNetworkKind.ELECTRICITY,UtilityNodeRole.SOURCE,Float3(),
            capacity=5000f,productionPerSecond=2000f,voltageV=230f)
        val factory=system.createNode(scene,"heavy-factory",UtilityNetworkKind.ELECTRICITY,UtilityNodeRole.CONSUMER,
            Float3(10f,0f,0f),demandPerSecond=1000f,voltageV=230f)
        system.connect(scene,"long-resistive-line","grid-source","heavy-factory",2000f,resistanceOhms=0.1f)
        system.advance(scene,1f)
        assertTrue(system.node(factory.id)!!.currentA>4000f)
        assertTrue(system.electricalVoltage(factory.id)<230f*0.9f)
        assertFalse(system.node(factory.id)!!.powered)
    }

    @Test fun waterPressureUsesElevationAndPipeFriction() {
        val scene=GameObjectScene()
        val system=UtilityNetworkSystem()
        system.createNode(scene,"low-reservoir",UtilityNetworkKind.WATER,UtilityNodeRole.SOURCE,
            Float3(),capacity=100f,initialStored=20f,pressureKpa=100f)
        val highTap=system.createNode(scene,"high-tap",UtilityNetworkKind.WATER,UtilityNodeRole.CONSUMER,
            Float3(10f,8f,0f),demandPerSecond=1f)
        system.connect(scene,"rising-main","low-reservoir","high-tap",2f,diameterMeters=0.05f)
        system.advance(scene,1f)
        assertTrue(system.hydraulicPressureKpa(highTap.id)<50f)
        assertFalse(system.node(highTap.id)!!.powered)
    }

    @Test fun telecomLinksReportLatencyAndPacketLoss() {
        val scene=GameObjectScene()
        val system=UtilityNetworkSystem()
        system.createTelecomExchange(scene,"metro-exchange",Float3(),2f)
        val router=system.createNode(scene,"fiber-router",UtilityNetworkKind.TELECOMMUNICATIONS,
            UtilityNodeRole.CONSUMER,Float3(10f,0f,0f),demandPerSecond=1f)
        system.connect(scene,"fiber-trunk","metro-exchange","fiber-router",2f,latencyMs=14f,packetLossRate=0.05f)
        system.advance(scene,1f)
        val (latency,loss)=system.telecomQuality(router.id)
        assertTrue(latency>=14f)
        assertEquals(0.05f,loss,0.001f)
        assertTrue(system.node(router.id)!!.powered)
    }

    @Test fun renewableAndFuelPowerStationsRespondToOperatingConditions() {
        val scene=GameObjectScene()
        val system=UtilityNetworkSystem()
        system.createPowerStation(scene,"solar-array",Float3(),10f,type=UtilityPowerPlantType.SOLAR)
        system.createPowerStation(scene,"wind-farm",Float3(0f,0f,3f),10f,type=UtilityPowerPlantType.WIND)
        system.createPowerStation(scene,"gas-turbine",Float3(0f,0f,6f),10f,type=UtilityPowerPlantType.NATURAL_GAS,fuelStored=0.1f)
        system.setPowerStationConditions("solar-array",solarIrradiance=0.25f)
        system.setPowerStationConditions("wind-farm",windSpeed=6f)
        system.advance(scene,1f)
        assertEquals(2.25f,system.powerStation("solar-array")!!.generatedTotal,0.001f)
        assertEquals(4.5f,system.powerStation("wind-farm")!!.generatedTotal,0.001f)
        assertEquals(0f,system.powerStation("gas-turbine")!!.fuelStored,0.001f)
        assertEquals(5f,system.powerStation("gas-turbine")!!.generatedTotal,0.001f)
        system.advance(scene,1f)
        assertEquals(0f,system.powerStation("gas-turbine")!!.fuelStored,0.001f)
        assertEquals(5f,system.powerStation("gas-turbine")!!.generatedTotal,0.001f)
    }

}
