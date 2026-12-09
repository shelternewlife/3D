package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class InfantryRoleSystemTest {
    private fun character(scene:GameObjectScene,id:String,x:Float=0f,z:Float=0f):GameObject {
        val c=scene.create(GameObjectType.CHARACTER,id)
        c.transform=ObjectTransform(Float3(x,0f,z))
        c.collider=ColliderComponent(ColliderShape.CAPSULE,radius=0.35f,height=1.8f)
        return c
    }
    @Test fun medicTreatsNearbyWoundedAllyAndReturnsPersistentHealthState() {
        val scene=GameObjectScene();val medic=character(scene,"medic");val patient=character(scene,"patient",1f,0f)
        val teams=TeamSystem();teams.createTeam("blue","Blue")
        teams.assign(scene,medic.id,"blue");teams.assign(scene,patient.id,"blue")
        val wounded=HealthInjuryDiseaseSystem.applyDamage(HealthInjuryDiseaseSystem.create(patient.id),20f,BodyRegion.TORSO).state
        val squad=InfantrySquad("s","blue",listOf(InfantryMember(medic.id,InfantryRole.MEDIC),InfantryMember(patient.id)))
        val result=InfantryRoleSystem().advance(scene,teams,squad,WeaponBattleState(),mapOf(patient.id to wounded),0.25f)
        assertTrue(result.healthStates.getValue(patient.id).health>wounded.health)
        assertTrue(result.events.any{it.startsWith("MEDIC_TREATED")})
    }
    @Test fun supportRoleReplenishesRealCombatArmor() {
        val scene=GameObjectScene();val support=character(scene,"support");val ally=character(scene,"ally")
        val teams=TeamSystem();teams.createTeam("blue","Blue")
        val battle=WeaponSystem.registerHealth(WeaponBattleState(),ally.id,armor=0f)
        val squad=InfantrySquad("s","blue",listOf(InfantryMember(support.id,InfantryRole.SUPPORT),InfantryMember(ally.id)))
        val result=InfantryRoleSystem().advance(scene,teams,squad,battle,emptyMap(),0.25f)
        assertTrue(result.battleState.health.getValue(ally.id).armor>0f)
    }
    @Test fun scoutMarksOnlyHostileRegisteredTargets() {
        val scene=GameObjectScene();val scout=character(scene,"scout");val enemy=character(scene,"enemy",0f,10f);val ally=character(scene,"ally",2f,8f)
        val teams=TeamSystem();teams.createTeam("blue","Blue");teams.createTeam("red","Red")
        teams.assign(scene,scout.id,"blue");teams.assign(scene,ally.id,"blue");teams.assign(scene,enemy.id,"red")
        teams.setRelation("blue","red",TeamRelation.HOSTILE)
        var battle=WeaponSystem.registerHealth(WeaponBattleState(),enemy.id)
        battle=WeaponSystem.registerHealth(battle,ally.id)
        val squad=InfantrySquad("s","blue",listOf(InfantryMember(scout.id,InfantryRole.SCOUT)))
        val system=InfantryRoleSystem()
        val result=system.advance(scene,teams,squad,battle,emptyMap(),0.25f)
        assertEquals(listOf(enemy.id),system.markedTargets(scout.id))
        assertEquals(1,result.detectedTargets.getValue(scout.id).size)
    }
    @Test fun leaderCommandBoostDoesNotCompoundAcrossFrames() {
        val scene=GameObjectScene();val leader=character(scene,"leader");val ally=character(scene,"ally")
        val teams=TeamSystem();teams.createTeam("blue","Blue")
        val squad=InfantrySquad("s","blue",listOf(InfantryMember(leader.id,InfantryRole.LEADER),InfantryMember(ally.id)))
        val system=InfantryRoleSystem()
        system.advance(scene,teams,squad,WeaponBattleState(),emptyMap(),0.25f)
        val once=ally.character!!.moveSpeed
        system.advance(scene,teams,squad,WeaponBattleState(),emptyMap(),0.25f)
        assertEquals(once,ally.character!!.moveSpeed,0.001f)
        assertTrue(once>3.5f)
    }
    @Test fun riflemanRoleAppliesDamageModifierToEquippedWeapon() {
        val scene=GameObjectScene();val soldier=character(scene,"soldier")
        val teams=TeamSystem();teams.createTeam("blue","Blue")
        val base=WeaponCatalog.find("rifle")!!
        val battle=WeaponSystem.equip(WeaponBattleState(),"rifle-1",soldier.id,base)
        val squad=InfantrySquad("s","blue",listOf(InfantryMember(soldier.id,InfantryRole.RIFLEMAN,"rifle-1")))
        val result=InfantryRoleSystem().advance(scene,teams,squad,battle,emptyMap(),0.25f)
        assertTrue(result.battleState.weapons.getValue("rifle-1").definition.damage>base.damage)
        val again=InfantryRoleSystem(result.snapshot).advance(scene,teams,squad,result.battleState,emptyMap(),0.25f)
        assertEquals(base.damage,again.battleState.weapons.getValue("rifle-1").definition.damage,0.001f)
    }
}
