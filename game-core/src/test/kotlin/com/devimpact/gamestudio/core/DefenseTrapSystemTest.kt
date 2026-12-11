package com.devimpact.gamestudio.core
import org.junit.Assert.*
import org.junit.Test
class DefenseTrapSystemTest {
 private data class F(val scene:GameObjectScene,val teams:TeamSystem,val enemy:GameObject,val trap:DefenseTrapState,val battle:WeaponBattleState)
 private fun fixture(kind:DefenseTrapKind=DefenseTrapKind.PROXIMITY_MINE):F {
  val scene=GameObjectScene();val teams=TeamSystem();teams.createTeam("guards","Guards");teams.createTeam("raiders","Raiders");teams.setRelation("guards","raiders",TeamRelation.HOSTILE)
  val enemy=scene.create(GameObjectType.CHARACTER,"intruder");enemy.transform=ObjectTransform(position=Float3(1f,0f,0f));teams.assign(scene,enemy.id,"raiders")
  val battle=WeaponSystem.registerHealth(WeaponBattleState(),enemy.id,100f)
  val trap=DefenseTrapSystem.install(scene,teams,DefenseTrapConfig("mine","guards",kind,Float3(),triggerRadius=3f,damage=40f,blastRadius=0f,tripwireEnd=if(kind==DefenseTrapKind.TRIPWIRE)Float3(0f,0f,4f) else null))
  return F(scene,teams,enemy,trap,battle)
 }
 @Test fun proximityMineAppliesDamageToHostile() {
  val f=fixture();val result=DefenseTrapSystem.update(f.scene,f.teams,listOf(f.trap),mapOf(f.enemy.id to Float3(5f,0f,0f)),f.battle,0.1f)
  assertEquals(DefenseTrapStatus.TRIGGERED,result.traps.single().status);assertEquals(60f,result.battle.health.getValue(f.enemy.id).current,0.001f);assertEquals(1,result.events.size)
 }
 @Test fun neutralTargetDoesNotTrigger() {
  val f=fixture();f.teams.setRelation("guards","raiders",TeamRelation.NEUTRAL)
  val result=DefenseTrapSystem.update(f.scene,f.teams,listOf(f.trap),emptyMap(),f.battle,0.1f)
  assertTrue(result.events.isEmpty());assertEquals(DefenseTrapStatus.ARMED,result.traps.single().status)
 }
 @Test fun tripwireDetectsCrossingMovement() {
  val f=fixture(DefenseTrapKind.TRIPWIRE);f.enemy.transform=ObjectTransform(position=Float3(2f,0f,2f))
  val result=DefenseTrapSystem.update(f.scene,f.teams,listOf(f.trap),mapOf(f.enemy.id to Float3(-2f,0f,2f)),f.battle,0.1f)
  assertEquals(DefenseTrapStatus.TRIGGERED,result.traps.single().status)
 }
 @Test fun disabledTrapCannotTrigger() {
  val f=fixture();val off=DefenseTrapSystem.setEnabled(f.scene,f.trap,false)
  val result=DefenseTrapSystem.update(f.scene,f.teams,listOf(off),emptyMap(),f.battle,0.1f)
  assertTrue(result.events.isEmpty())
 }
}
class DefenseIntrusionSystemTest {
 @Test fun hostileCrossingPerimeterRaisesAlarm() {
  val scene=GameObjectScene();val teams=TeamSystem();teams.createTeam("guards","Guards");teams.createTeam("enemy","Enemy");teams.setRelation("guards","enemy",TeamRelation.HOSTILE)
  val s=DefenseIntrusionSystem.install(scene,teams,DefenseIntrusionConfig("base","guards",listOf(Float3(-5f,0f,-5f),Float3(5f,0f,-5f),Float3(5f,0f,5f),Float3(-5f,0f,5f))))
  val enemy=scene.create(GameObjectType.CHARACTER,"enemy");enemy.transform=ObjectTransform(position=Float3(0f,0f,0f));teams.assign(scene,enemy.id,"enemy")
  val result=DefenseIntrusionSystem.update(scene,teams,s,mapOf(enemy.id to Float3(0f,0f,8f)),0.2f)
  assertEquals("PERIMETER_BREACH",result.events.single().type);assertTrue(scene.find(s.alarmObjectId)!!.light!!.enabled)
 }
}
