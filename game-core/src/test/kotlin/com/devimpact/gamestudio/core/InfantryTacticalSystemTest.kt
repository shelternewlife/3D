package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class InfantryTacticalSystemTest {
    private fun character(scene: GameObjectScene, name: String, z: Float = 0f): GameObject {
        val value = scene.create(GameObjectType.CHARACTER, name)
        value.transform = ObjectTransform(Float3(0f, 0f, z))
        value.collider = ColliderComponent(ColliderShape.CAPSULE, radius = 0.35f, height = 1.8f)
        return value
    }
    private fun setup(): Triple<GameObjectScene, TeamSystem, InfantrySquadSystem> {
        val scene = GameObjectScene(); val teams = TeamSystem()
        teams.createTeam("blue", "Blue"); teams.createTeam("red", "Red")
        teams.setRelation("blue", "red", TeamRelation.HOSTILE)
        return Triple(scene, teams, InfantrySquadSystem())
    }
    @Test fun assaultMovesSquadAndCapturesClearObjective() {
        val (scene, teams, squads) = setup(); val soldier = character(scene, "Assaulter")
        squads.createSquad(scene, teams, "alpha", "blue", listOf(InfantryMember(soldier.id)))
        val tactics = InfantryTacticalSystem(squads = squads)
        tactics.createSite("depot", Float3(0f, 0f, 4f), radius = 5f, captureSeconds = 0.5f)
        tactics.issueAssault("take-depot", "alpha", "depot")
        var battle = WeaponSystem.registerHealth(WeaponBattleState(), soldier.id)
        repeat(24) { battle = tactics.advance(scene, teams, battle, 0.25f).battleState }
        assertEquals("blue", tactics.site("depot")!!.ownerTeamId)
        assertEquals(InfantryTacticalPhase.SECURED, tactics.operation("take-depot")!!.phase)
        assertTrue(soldier.transform.position.z > 0f)
    }
    @Test fun defenseOccupiesSiteAndHoldsSquad() {
        val (scene, teams, squads) = setup(); val soldier = character(scene, "Defender")
        squads.createSquad(scene, teams, "guard", "blue", listOf(InfantryMember(soldier.id)))
        val tactics = InfantryTacticalSystem(squads = squads)
        tactics.createSite("gate", Float3(0f, 0f, 3f), radius = 4f, ownerTeamId = "blue")
        tactics.issueDefense("guard-gate", "guard", "gate")
        repeat(20) { tactics.advance(scene, teams, WeaponBattleState(), 0.25f) }
        assertEquals(InfantryTacticalPhase.HOLDING, tactics.operation("guard-gate")!!.phase)
        assertEquals(InfantryOrder.HOLD, squads.squad("guard")!!.order)
    }
    @Test fun retreatMovesSquadToSafePositionAndCompletes() {
        val (scene, teams, squads) = setup(); val soldier = character(scene, "Retreater", 5f)
        squads.createSquad(scene, teams, "withdraw", "blue", listOf(InfantryMember(soldier.id)))
        val tactics = InfantryTacticalSystem(squads = squads)
        tactics.createSite("hill", Float3(0f, 0f, 5f))
        tactics.issueRetreat(scene, "fall-back", "withdraw", "hill", Float3(0f, 0f, -3f))
        repeat(30) { tactics.advance(scene, teams, WeaponBattleState(), 0.25f) }
        assertEquals(InfantryTacticalPhase.WITHDRAWN, tactics.operation("fall-back")!!.phase)
        assertTrue(soldier.transform.position.z < 0f)
    }
    @Test fun tacticalSnapshotRestoresSitesAndOperations() {
        val (scene, teams, squads) = setup(); val soldier = character(scene, "Saved")
        squads.createSquad(scene, teams, "saved-squad", "blue", listOf(InfantryMember(soldier.id)))
        val tactics = InfantryTacticalSystem(squads = squads)
        tactics.createSite("radio", Float3(1f, 0f, 2f))
        tactics.issueDefense("radio-defense", "saved-squad", "radio")
        assertEquals(tactics.snapshot(), InfantryTacticalSystem(tactics.snapshot(), squads).snapshot())
    }
}
