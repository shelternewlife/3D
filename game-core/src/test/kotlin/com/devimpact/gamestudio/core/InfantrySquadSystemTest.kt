package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class InfantrySquadSystemTest {
    private fun character(scene:GameObjectScene,name:String,x:Float=0f,z:Float=0f):GameObject {
        val c=scene.create(GameObjectType.CHARACTER,name)
        c.transform=ObjectTransform(Float3(x,0f,z))
        c.collider=ColliderComponent(ColliderShape.CAPSULE,radius=0.35f,height=1.8f)
        return c
    }
    @Test fun squadCreationAssignsRealCharactersToFactionAndPersists() {
        val scene=GameObjectScene();val a=character(scene,"Leader");val b=character(scene,"Rifleman")
        val teams=TeamSystem();teams.createTeam("blue","Blue")
        val system=InfantrySquadSystem()
        val squad=system.createSquad(scene,teams,"alpha","blue",listOf(InfantryMember(a.id,InfantryRole.LEADER),InfantryMember(b.id)))
        assertEquals("blue",teams.teamOf(a.id)!!.id)
        assertEquals(2,teams.members(scene,"blue").size)
        assertEquals(squad,InfantrySquadSystem(system.snapshot()).squad("alpha"))
    }
    @Test fun formationsMoveActualCharactersTowardOrderedDestination() {
        val scene=GameObjectScene();val a=character(scene,"A");val b=character(scene,"B",-2f,-2f);val c=character(scene,"C",2f,-2f)
        val teams=TeamSystem();teams.createTeam("blue","Blue")
        val system=InfantrySquadSystem()
        system.createSquad(scene,teams,"s","blue",listOf(InfantryMember(a.id,InfantryRole.LEADER),InfantryMember(b.id),InfantryMember(c.id)),InfantryFormation.WEDGE)
        system.move("s",Float3(0f,0f,10f),3f)
        repeat(20){system.advance(scene,teams,WeaponBattleState(),0.25f)}
        assertTrue(scene.find(a.id)!!.transform.position.z>0f)
        assertTrue(scene.find(b.id)!!.transform.position.z>-2f)
    }
    @Test fun attackOrderUsesDiplomacyAndWeaponAiToDamageHostileNotAllied() {
        val scene=GameObjectScene();val soldier=character(scene,"Soldier");val enemy=character(scene,"Enemy",0f,12f);val ally=character(scene,"Ally",3f,8f)
        val teams=TeamSystem();teams.createTeam("blue","Blue");teams.createTeam("red","Red")
        val system=InfantrySquadSystem()
        teams.setRelation("blue","red",TeamRelation.HOSTILE)
        system.createSquad(scene,teams,"s","blue",listOf(InfantryMember(soldier.id,weaponId="rifle-1")))
        teams.assign(scene,ally.id,"blue");teams.assign(scene,enemy.id,"red")
        var battle=WeaponSystem.registerHealth(WeaponBattleState(),enemy.id)
        battle=WeaponSystem.registerHealth(battle,ally.id)
        battle=WeaponSystem.equip(battle,"rifle-1",soldier.id,WeaponCatalog.find("rifle")!!)
        system.attack("s",100f)
        repeat(8){val result=system.advance(scene,teams,battle,0.25f);battle=result.battleState}
        assertTrue(battle.health.getValue(enemy.id).current<100f)
        assertEquals(100f,battle.health.getValue(ally.id).current,0.001f)
    }
    @Test fun retreatMovesSquadAndHoldStopsOrders() {
        val scene=GameObjectScene();val a=character(scene,"A")
        val teams=TeamSystem();teams.createTeam("blue","Blue")
        val system=InfantrySquadSystem();system.createSquad(scene,teams,"s","blue",listOf(InfantryMember(a.id)))
        system.retreat("s",Float3(0f,0f,-10f))
        system.advance(scene,teams,WeaponBattleState(),0.25f)
        assertTrue(a.transform.position.z<0f)
        system.hold("s")
        assertEquals(InfantryOrder.HOLD,system.squad("s")!!.order)
    }
    @Test fun disbandRemovesFactionMembership() {
        val scene=GameObjectScene();val a=character(scene,"A")
        val teams=TeamSystem();teams.createTeam("blue","Blue")
        val system=InfantrySquadSystem();system.createSquad(scene,teams,"s","blue",listOf(InfantryMember(a.id)))
        assertTrue(system.disband(scene,teams,"s"));assertNull(teams.teamOf(a.id))
    }
}
