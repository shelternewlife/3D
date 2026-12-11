package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class CitySettlementSystemTest {
    @Test fun settlementCreatesSceneDistrictRoadAndServiceFacility() {
        val scene=GameObjectScene()
        val housing=HousingSystem()
        val movement=PopulationMovementSystem(scene)
        val economy=EconomyMarketSystem()
        val system=CitySettlementSystem(scene,housing,movement)
        val city=system.createSettlement(economy,"north-town","North Town",SettlementKind.TOWN,25_000L)
        val district=system.addDistrict(city.id,"civic","Civic Quarter",CityZoneKind.CIVIC,Float3(10f,0f,10f),40f,35f)
        val road=system.buildRoad(city.id,"main-road",Float3(-20f,0f,0f),Float3(20f,0f,0f),6f)
        val clinic=scene.create(GameObjectType.CUBE,"Clinic",city.rootObjectId)
        clinic.transform=ObjectTransform(Float3(10f,0f,10f))
        val facility=system.registerFacility(city.id,"clinic","civic","Community Clinic",CityServiceKind.HEALTH,clinic.id,80,120f)
        assertNotNull(scene.find(city.rootObjectId))
        assertTrue(scene.find(district.sceneObjectId)!!.collider!!.isTrigger)
        assertTrue(scene.find(road.sceneObjectId)!!.collider!!.enabled)
        assertEquals(80,facility.capacity)
        assertEquals(1,system.report(city.id).districtCount)
        assertEquals(1,system.report(city.id).roadCount)
        assertEquals(1,system.report(city.id).facilityCount)
        assertEquals(city.treasuryOwnerId,economy.wallet(city.treasuryOwnerId).ownerId)
    }

    @Test fun residentsAreLinkedToHousingMovementAndMunicipalTaxLedger() {
        val scene=GameObjectScene()
        val housing=HousingSystem()
        val movement=PopulationMovementSystem(scene)
        val economy=EconomyMarketSystem()
        val system=CitySettlementSystem(scene,housing,movement)
        val city=system.createSettlement(economy,"village","River Village",SettlementKind.VILLAGE,0L,taxBasisPoints=1000)
        system.addDistrict(city.id,"residential","Residential Quarter",CityZoneKind.RESIDENTIAL,Float3(),60f,60f)
        val resident=scene.create(GameObjectType.CHARACTER,"Resident")
        val home=housing.createHome(scene,resident.id,"Resident Home")
        economy.openWallet(resident.id,2_000L)
        system.registerResident(city.id,resident.id,home.id)
        assertEquals(1,system.report(city.id).population)
        assertTrue(movement.agents().any{it.objectId==resident.id})
        assertEquals(200L,system.collectResidentTaxes(economy,city.id,2_000L))
        assertEquals(200L,economy.wallet(city.treasuryOwnerId).balanceMinor)
        assertEquals(1_800L,economy.wallet(resident.id).balanceMinor)
        assertTrue(system.unregisterResident(city.id,resident.id))
        assertFalse(movement.agents().any{it.objectId==resident.id})
        assertEquals(0,system.report(city.id).population)
    }

    @Test fun snapshotRetainsDistrictsRoadsAndMunicipalPolicies() {
        val scene=GameObjectScene()
        val system=CitySettlementSystem(scene,HousingSystem(),PopulationMovementSystem(scene))
        val city=system.createSettlement(EconomyMarketSystem(),"base","Frontier Base",SettlementKind.MILITARY_BASE,500L,taxBasisPoints=750)
        system.addDistrict(city.id,"barracks","Barracks",CityZoneKind.MILITARY,Float3(),24f,24f)
        system.buildRoad(city.id,"supply-road",Float3(-10f,0f,0f),Float3(10f,0f,0f))
        val restored=CitySettlementSystem(scene,HousingSystem(),PopulationMovementSystem(scene),system.snapshot())
        assertEquals(750,restored.settlement(city.id)!!.taxBasisPoints)
        assertEquals(1,restored.settlement(city.id)!!.districts.size)
        assertEquals(1,restored.settlement(city.id)!!.roads.size)
    }
}
