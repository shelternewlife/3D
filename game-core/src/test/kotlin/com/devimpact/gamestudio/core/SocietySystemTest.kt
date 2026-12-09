package com.devimpact.gamestudio.core
import org.junit.Assert.*
import org.junit.Test
class SocietySystemTest {
 @Test fun communityCultureClassAndCivilizationProgress() {
  val scene=GameObjectScene();val founder=scene.create(GameObjectType.CHARACTER,"Founder");val citizen=scene.create(GameObjectType.CHARACTER,"Citizen")
  val society=SocietySystem();val culture=CommunityCulture("Common",setOf("cooperation"),listOf(CulturalTradition("harvest","Harvest Day","Annual harvest gathering")))
  society.createCommunity(scene,"c","Community",founder.id,culture)
  val member=society.addMember(scene,"c",citizen.id,72f,"CRAFTSMAN",Lifestyle.ARTISAN,1L)
  assertEquals(SocialClass.UPPER_MIDDLE,member.members.last().socialClass)
  society.practiceTradition("c","harvest",setOf(founder.id,citizen.id))
  val developed=society.setDevelopmentMetrics("c",80f,90f,75f)
  assertTrue(developed.civilizationScore>0f);assertTrue(developed.culture.heritageScore>0f)
 }
 @Test fun evidenceCourtVerdictAndCustodySentenceExecute() {
  val scene=GameObjectScene();val accused=scene.create(GameObjectType.CHARACTER,"Accused");val reporter=scene.create(GameObjectType.CHARACTER,"Reporter");val judge=scene.create(GameObjectType.CHARACTER,"Judge");val courtBuilding=scene.create(GameObjectType.CUBE,"Court")
  val society=SocietySystem();val community=society.createCommunity(scene,"c","Town",accused.id,CommunityCulture("Common",emptySet(),emptyList()))
  society.addMember(scene,"c",reporter.id,20f,"WORKER",Lifestyle.URBAN,0L)
  society.addMember(scene,"c",judge.id,80f,"JUDGE",Lifestyle.GOVERNANCE,0L)
  society.defineLaw(CommunityLaw("theft","Theft","Unlawful taking of property.",CrimeSeverity.MODERATE,50f,2,0f))
  society.fileCrime(scene,"r","c","theft",accused.id,null,reporter.id,1L,listOf(CrimeEvidence("e","Witness statement",0.9f,reporter.id)))
  society.registerCourt(scene,"court","c",courtBuilding.id,setOf(judge.id),10)
  society.openCourtCase("case","r","court")
  val verdict=society.hearCase(scene,"case",judge.id,2L,"Evidence corroborates the report.",Verdict.GUILTY)
  assertEquals(Verdict.GUILTY,verdict.snapshot.cases.single().verdict)
  assertTrue(verdict.snapshot.sentences.any{it.type==SentenceType.CUSTODY})
  assertTrue(society.advance(3L,172800f).snapshot.sentences.first{it.type==SentenceType.CUSTODY}.served)
 }
 @Test fun weakEvidenceCannotProduceGuiltyVerdict() {
  val scene=GameObjectScene();val a=scene.create(GameObjectType.CHARACTER,"A");val b=scene.create(GameObjectType.CHARACTER,"B");val j=scene.create(GameObjectType.CHARACTER,"J");val building=scene.create(GameObjectType.CUBE,"Court")
  val society=SocietySystem();society.createCommunity(scene,"c","C",a.id,CommunityCulture("L",emptySet(),emptyList()));society.addMember(scene,"c",b.id,10f,"X",Lifestyle.URBAN,0L);society.addMember(scene,"c",j.id,80f,"J",Lifestyle.GOVERNANCE,0L)
  society.defineLaw(CommunityLaw("l","Law","Rule",CrimeSeverity.MINOR,0f,0,1f));society.fileCrime(scene,"r","c","l",a.id,null,b.id,0L,listOf(CrimeEvidence("e","Weak",0.1f,b.id)))
  society.registerCourt(scene,"court","c",building.id,setOf(j.id),5);society.openCourtCase("case","r","court")
  assertNotNull(runCatching{society.hearCase(scene,"case",j.id,1L,"Insufficient",Verdict.GUILTY)}.exceptionOrNull())
 }
 @Test fun courtroomBuildsVisibleArchitectureAndFineIsCollectedFromWallet() {
  val scene=GameObjectScene();val accused=scene.create(GameObjectType.CHARACTER,"Accused");val reporter=scene.create(GameObjectType.CHARACTER,"Reporter");val judge=scene.create(GameObjectType.CHARACTER,"Judge")
  val society=SocietySystem();society.createCommunity(scene,"c","Town",accused.id,CommunityCulture("Common",emptySet(),emptyList()))
  society.addMember(scene,"c",reporter.id,20f,"WORKER",Lifestyle.URBAN,0L);society.addMember(scene,"c",judge.id,80f,"JUDGE",Lifestyle.GOVERNANCE,0L)
  val courtroom=society.createCourtroom(scene,"court","c","Town Court",Float3(10f,0f,10f),setOf(judge.id),8)
  assertTrue(scene.children(courtroom.courtObjectId).size>=35)
  assertTrue(scene.children(courtroom.courtObjectId).any{it.name.contains("Jury platform")})
  assertTrue(scene.children(courtroom.courtObjectId).any{it.name.contains("Courtroom roof")})
  society.defineLaw(CommunityLaw("fine","Fine","Pay the assessed fine.",CrimeSeverity.MINOR,75f,0,0f))
  society.fileCrime(scene,"r","c","fine",accused.id,null,reporter.id,0L,listOf(CrimeEvidence("e","Verified record",0.95f,reporter.id)))
  society.openCourtCase("case","r","court")
  society.hearCase(scene,"case",judge.id,1L,"Verified evidence.",Verdict.GUILTY)
  val economy=EconomyMarketSystem();economy.openWallet(accused.id,500L);economy.openWallet("town-treasury",0L)
  val paid=society.advance(1L,0.1f,economy,mapOf("c" to "town-treasury"))
  assertEquals(425L,economy.wallet(accused.id).balanceMinor)
  assertEquals(75L,economy.wallet("town-treasury").balanceMinor)
  assertTrue(paid.snapshot.sentences.single().served)
 }

}