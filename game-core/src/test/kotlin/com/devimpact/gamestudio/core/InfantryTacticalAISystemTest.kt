package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class InfantryTacticalAISystemTest {
    private fun character(scene: GameObjectScene, name: String, z: Float = 0f): GameObject {
        val value = scene.create(GameObjectType.CHARACTER, name)
        value.transform = ObjectTransform(Float3(0f, 0f, z))
        value.collider = ColliderComponent(ColliderShape.CAPSULE, radius = 0.35f, height = 1.8f)
        return value
    }

    @Test fun detectsHostileAndChoosesEngagementOrder() {
        val scene = GameObjectScene()
        val blue = character(scene, "Blue")
        val red = character(scene, "Red", 12f)
        val teams = TeamSystem()
        teams.createTeam("blue", "Blue")
        teams.createTeam("red", "Red")
        teams.setRelation("blue", "red", TeamRelation.HOSTILE)
        val squads = InfantrySquadSystem()
        squads.createSquad(scene, teams, "alpha", "blue", listOf(InfantryMember(blue.id)))
        teams.assign(scene, red.id, "red")
        val battle = WeaponSystem.registerHealth(WeaponBattleState(), red.id)
        val ai = InfantryTacticalAISystem(squads = squads)
        ai.configure("alpha", InfantryTacticalAIConfig(engagementRange = 30f))
        val result = ai.advance(scene, teams, battle, 0.1f)
        assertEquals(InfantryOrder.ATTACK, squads.squad("alpha")!!.order)
        assertEquals(InfantryTacticalAIState.ENGAGING, ai.record("alpha")!!.state)
        assertTrue(result.events.any { it.startsWith("TACTICAL_AI_CONTACT:alpha:") })
    }

    @Test fun advancesTowardContactOutsideWeaponEngagementRange() {
        val scene = GameObjectScene()
        val blue = character(scene, "Blue")
        val red = character(scene, "Red", 90f)
        val teams = TeamSystem()
        teams.createTeam("blue", "Blue")
        teams.createTeam("red", "Red")
        teams.setRelation("blue", "red", TeamRelation.HOSTILE)
        val squads = InfantrySquadSystem()
        squads.createSquad(scene, teams, "alpha", "blue", listOf(InfantryMember(blue.id)))
        teams.assign(scene, red.id, "red")
        val battle = WeaponSystem.registerHealth(WeaponBattleState(), red.id)
        val ai = InfantryTacticalAISystem(squads = squads)
        ai.configure("alpha", InfantryTacticalAIConfig(detectionRange = 150f, engagementRange = 35f))
        ai.advance(scene, teams, battle, 0.25f)
        assertEquals(InfantryOrder.MOVE, squads.squad("alpha")!!.order)
        assertEquals(InfantryTacticalAIState.ADVANCING, ai.record("alpha")!!.state)
        assertTrue(blue.transform.position.z > 0f)
    }

    @Test fun snapshotRestoresDecisionStateAndConfiguration() {
        val scene = GameObjectScene()
        val soldier = character(scene, "Soldier")
        val teams = TeamSystem()
        teams.createTeam("blue", "Blue")
        val squads = InfantrySquadSystem()
        squads.createSquad(scene, teams, "alpha", "blue", listOf(InfantryMember(soldier.id)))
        val ai = InfantryTacticalAISystem(squads = squads)
        ai.configure("alpha", InfantryTacticalAIConfig(fallbackPosition = Float3(2f, 0f, -8f)))
        val snapshot = ai.snapshot()
        assertEquals(snapshot, InfantryTacticalAISystem(snapshot, squads).snapshot())
    }
}
