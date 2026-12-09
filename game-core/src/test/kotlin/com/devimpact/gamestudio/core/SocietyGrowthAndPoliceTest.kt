package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class SocietyGrowthAndPoliceTest {
 @Test fun policeUsesPatrolVehicleDispatchAndPhysicalForensicEvidence() {
  val scene=GameObjectScene()
  val officer=scene.create(GameObjectType.CHARACTER,"Patrol Officer")
  val suspect=scene.create(GameObjectType.CHARACTER,"Suspect")
  val witness=scene.create(GameObjectType.CHARACTER,"Witness")
  val judge=scene.create(GameObjectType.CHARACTER,"Judge")
  val society=SocietySystem()
  society.createCommunity(scene,"town","Town",suspect.id,CommunityCulture("Common",emptySet(),emptyList()))
  society.addMember(scene,"town",witness.id,25f,"WORKER",Lifestyle.URBAN,0L)
  society.addMember(scene,"town",judge.id,80f,"JUDGE",Lifestyle.GOVERNANCE,0L)
  society.defineLaw(CommunityLaw("assault","Assault","Physical assault.",CrimeSeverity.SERIOUS,100L.toFloat(),1,0f))
  society.fileCrime(scene,"report","town","assault",suspect.id,null,witness.id,0L,listOf(CrimeEvidence("statement","Witness statement",0.7f,witness.id)))
  val courtBuilding=scene.create(GameObjectType.CUBE,"Town Court")
  society.registerCourt(scene,"court","town",courtBuilding.id,setOf(judge.id),8)
  society.openCourtCase("case","report","court")

  val movement=PopulationMovementSystem(scene)
  val police=PoliceSystem(scene,movement)
  police.registerOfficer(officer.id);police.registerOfficer(investigator.id)
  val holding=police.createHoldingFacility("holding","Town Detention",Float3(80f,0f,80f))
  assertTrue(scene.children(holding.rootObjectId).size>=35)
  assertEquals(4,holding.cellSlots.size)
  assertTrue(scene.find(holding.entranceGateObjectId!!)!!.collider!!.enabled)
  police.issueArrestWarrant(society,"warrant","case",judge.id,"Judicially authorized arrest",1L)
  val custody=police.executeArrest("warrant",officer.id,holding.id)
  assertEquals(PoliceCustodyStatus.MOVING_TO_CELL,custody.status)
  assertFalse(scene.find(holding.entranceGateObjectId!!)!!.collider!!.enabled)
  assertFalse(scene.find(holding.cellDoorIds.first())!!.collider!!.enabled)
  val evidence=scene.create(GameObjectType.CUBE,"Recovered physical evidence")
  evidence.transform=ObjectTransform(Float3(0f,0f,0f))
  evidence.collider=ColliderComponent(shape=ColliderShape.BOX)
  police.registerEvidenceTarget(society,"bag-1","report",evidence.id,"Recovered physical trace",0.92f,witness.id)
  police.advance(society)
  assertTrue(society.crimeReport("report")!!.evidence.any{it.id=="forensic:bag-1"})
  assertEquals(PoliceInvestigationStatus.SEARCHING,police.snapshot().investigations.single().status)

  val patrol=police.createPatrolVehicle("Town Police SUV",Float3(0f,0f,-8f),officer.id,listOf(Float3(0f,0f,-8f),Float3(0f,0f,8f)))
  assertEquals(VehicleKind.POLICE_SUV,scene.find(patrol.vehicleId)!!.vehicle!!.kind)
  police.advance(society)
  assertEquals(PoliceResponseStatus.EN_ROUTE,police.snapshot().patrolVehicles.single().status)
  assertTrue(scene.find(patrol.vehicleId)!!.vehicle!!.sirenEnabled)
  assertEquals(PoliceInvestigationStatus.COMPLETED,police.snapshot().investigations.single().status)
 }

 @Test fun automaticCivilizationGrowthBuildsFundedDistrictsAndRoads() {
  val scene=GameObjectScene()
  val economy=EconomyMarketSystem()
  val movement=PopulationMovementSystem(scene)
  val housing=HousingSystem()
  val citySystem=CitySettlementSystem(scene,housing,movement)
  val city=citySystem.createSettlement(economy,"growing-town","Growing Town",SettlementKind.TOWN,100_000L)
  val founder=scene.create(GameObjectType.CHARACTER,"Founder")
  val society=SocietySystem()
  society.createCommunity(scene,"community","Growing Town",founder.id,CommunityCulture("Common",emptySet(),emptyList()))
  val police=PoliceSystem(scene,movement)
  val runtime=SocietySimulationRuntime(scene,society,economy,movement,police,citySystem)
  runtime.bindCommunityToSettlement("community",city.id)

  repeat(15){runtime.advance(2f)}
  val residential=citySystem.settlement(city.id)!!.districts.first{it.zone==CityZoneKind.RESIDENTIAL}
  val home=housing.createHome(scene,founder.id,"Founder Home",residential.center)
  economy.openWallet(founder.id,2_000L)
  citySystem.registerResident(city.id,founder.id,home.id)
  repeat(150){runtime.advance(2f)}

  val grown=citySystem.settlement(city.id)!!
  assertEquals(5,grown.districts.size)
  assertEquals(5,grown.roads.size)
  assertTrue(grown.roads.all{scene.find(it.sceneObjectId)?.collider?.enabled==true})
  assertTrue(grown.facilities.any{it.service==CityServiceKind.SECURITY})
  assertTrue(grown.facilities.all{scene.children(it.sceneObjectId).size>=20})
  assertTrue(economy.wallet(city.treasuryOwnerId).balanceMinor<100_000L)
  assertTrue(society.community("community")!!.civilizationScore>=0f)
 }

 @Test fun civicConstructionCreatesCollidableBuildingWithServiceCapacity() {
  val scene=GameObjectScene()
  val system=CitySettlementSystem(scene,HousingSystem(),PopulationMovementSystem(scene))
  val economy=EconomyMarketSystem()
  val city=system.createSettlement(economy,"c","Civic Town",SettlementKind.TOWN,0L)
  val district=system.ensureDistrict(city.id,"civic","Civic District",CityZoneKind.CIVIC,Float3())
  val facility=system.constructPublicFacility(city.id,"clinic","civic","Community Clinic",CityServiceKind.HEALTH,Float3(),80,120f)
  assertEquals(80,facility.capacity)
  assertTrue(scene.children(facility.sceneObjectId).size>=20)
  assertTrue(scene.children(facility.sceneObjectId).any{it.collider?.enabled==true})
  assertEquals(1,system.report(city.id).facilityCount)
 }
 @Test fun criminalEconomyExecutesTheftFraudSmugglingGangAndPursuit() {
  val scene=GameObjectScene();val economy=EconomyMarketSystem();val society=SocietySystem()
  val movement=PopulationMovementSystem(scene);val police=PoliceSystem(scene,movement)
  val actor=scene.create(GameObjectType.CHARACTER,"Criminal");val victim=scene.create(GameObjectType.CHARACTER,"Victim")
  val fraudVictim=scene.create(GameObjectType.CHARACTER,"Fraud Victim")
  val officer=scene.create(GameObjectType.CHARACTER,"Officer");val investigator=scene.create(GameObjectType.CHARACTER,"Investigator");val witness=scene.create(GameObjectType.CHARACTER,"Witness")
  society.createCommunity(scene,"crime-town","Crime Town",actor.id,CommunityCulture("Common",emptySet(),emptyList()))
  society.addMember(scene,"crime-town",victim.id,30f,"RESIDENT",Lifestyle.URBAN,0L)
  society.addMember(scene,"crime-town",fraudVictim.id,30f,"RESIDENT",Lifestyle.URBAN,0L)
  society.addMember(scene,"crime-town",officer.id,30f,"POLICE",Lifestyle.GOVERNANCE,0L)
  society.addMember(scene,"crime-town",investigator.id,30f,"FORENSICS",Lifestyle.GOVERNANCE,0L)
  society.addMember(scene,"crime-town",witness.id,30f,"RESIDENT",Lifestyle.URBAN,0L)
  economy.openWallet(actor.id,1000L);economy.openWallet(victim.id,5000L);economy.openWallet(fraudVictim.id,1000L)
  economy.defineGood(EconomyGood("electronics","Electronics",100L))
  val origin=Float3(0f,0f,0f);actor.transform=ObjectTransform(Float3(1f,0f,0f));victim.transform=ObjectTransform(Float3(1.5f,0f,0f))
  police.registerOfficer(officer.id)
  val crimes=CriminalActivitySystem(scene,economy,society,police,movement)
  val gang=crimes.createGang("gang-1","crime-town","Canal Crew",actor.id,setOf(actor.id),origin)
  crimes.registerBlackMarket("market-1","crime-town","Hidden Exchange",origin,setOf("electronics"),20,10000L,gang.id)
  val theft=crimes.beginTheft("theft-1","crime-town",actor.id,victim.id,200L,gang.id,0.1f,1f)
  crimes.advance(0.2f)
  assertEquals(CriminalActivityStatus.DETECTED,crimes.activity(theft.id)!!.status)
  assertEquals(1200L,economy.wallet(actor.id).balanceMinor);assertEquals(4800L,economy.wallet(victim.id).balanceMinor)
  assertEquals(CriminalPursuitStatus.ACTIVE,crimes.snapshot().pursuits.single().status)
  police.advance(society)
  assertTrue(society.crimeReport(theft.reportId!!)!!.evidence.any{it.id.startsWith("forensic:")})
  crimes.recruit(gang.id,witness.id)
  val fraud=crimes.beginFraud("fraud-1","crime-town",actor.id,fraudVictim.id,100L,gang.id,0.1f,0f)
  crimes.advance(0.2f)
  assertEquals(CriminalActivityStatus.COMPLETED,crimes.activity(fraud.id)!!.status)
  assertEquals(1300L,economy.wallet(actor.id).balanceMinor)
  assertEquals(900L,economy.wallet(fraudVictim.id).balanceMinor)
  val purchase=crimes.beginBlackMarketPurchase("purchase-1","crime-town",actor.id,"market-1","electronics",2,gang.id,0.1f,0f)
  crimes.advance(0.2f);assertEquals(2,economy.inventory(actor.id).quantities["electronics"])
  val smuggling=crimes.beginSmuggling("smuggle-1","crime-town",actor.id,"market-1","electronics",1,gang.id,0.1f,0f)
  crimes.advance(0.2f);assertEquals(CriminalActivityStatus.COMPLETED,crimes.activity(smuggling.id)!!.status)
  assertEquals(1,economy.inventory(actor.id).quantities["electronics"]);assertTrue(crimes.gang(gang.id)!!.influence>0f)
 }

}
