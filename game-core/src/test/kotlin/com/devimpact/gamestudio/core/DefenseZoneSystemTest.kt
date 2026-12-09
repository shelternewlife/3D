package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class DefenseZoneSystemTest {
    private data class Setup(val scene: GameObjectScene, val teams: TeamSystem, val state: DefenseZoneState)
    private fun setup(): Setup {
        val scene = GameObjectScene()
        val teams = TeamSystem()
        teams.createTeam("defenders", "Defenders")
        teams.createTeam("attackers", "Attackers")
        val base = DefenseConstructionSystem.buildBase(scene, id = "zone-base")
        return Setup(scene, teams, DefenseZoneSystem.create(scene, teams, base, "defenders"))
    }
    private fun zone(id: String, center: Float3, capacity: Int = 4) =
        DefenseZoneConfig(id, id, center, Float3(10f, 5f, 10f), capacity, 0, DefenseZoneRole.PERIMETER)

    @Test fun assignmentEnforcesTeamAndCapacity() {
        val s = setup()
        val state = DefenseZoneSystem.addZone(s.scene, s.state, zone("west", Float3(-10f, 0f, 0f), 1))
        val first = s.scene.create(GameObjectType.CHARACTER, "guard")
        val second = s.scene.create(GameObjectType.CHARACTER, "guard-2")
        s.teams.assign(s.scene, first.id, "defenders")
        s.teams.assign(s.scene, second.id, "defenders")
        val assigned = DefenseZoneSystem.assignUnit(s.scene, s.teams, state, first.id, "west")
        assertEquals("west", assigned.state.assignments[first.id])
        assertNotNull(runCatching { DefenseZoneSystem.assignUnit(s.scene, s.teams, assigned.state, second.id, "west") }.exceptionOrNull())
        val enemy = s.scene.create(GameObjectType.CHARACTER, "enemy")
        s.teams.assign(s.scene, enemy.id, "attackers")
        assertNotNull(runCatching { DefenseZoneSystem.assignUnit(s.scene, s.teams, state, enemy.id, "west") }.exceptionOrNull())
    }

    @Test fun autoDistributionChoosesNearestZoneAndRespectsCapacity() {
        val s = setup()
        var state = DefenseZoneSystem.addZone(s.scene, s.state, zone("west", Float3(-10f, 0f, 0f), 1))
        state = DefenseZoneSystem.addZone(s.scene, state, zone("east", Float3(10f, 0f, 0f), 2))
        val west = s.scene.create(GameObjectType.CHARACTER, "west-guard")
        west.transform = ObjectTransform(position = Float3(-9f, 0f, 0f))
        val east = s.scene.create(GameObjectType.CHARACTER, "east-guard")
        east.transform = ObjectTransform(position = Float3(9f, 0f, 0f))
        listOf(west, east).forEach { s.teams.assign(s.scene, it.id, "defenders") }
        val result = DefenseZoneSystem.autoDistribute(s.scene, s.teams, state)
        assertEquals("west", result.state.assignments[west.id])
        assertEquals("east", result.state.assignments[east.id])
        assertEquals(2, result.events.size)
    }

    @Test fun updateTracksPhysicalEntryAndExit() {
        val s = setup()
        var state = DefenseZoneSystem.addZone(s.scene, s.state, zone("gate", Float3(0f, 0f, 10f)))
        val guard = s.scene.create(GameObjectType.CHARACTER, "gate-guard")
        guard.transform = ObjectTransform(position = Float3(0f, 0f, 0f))
        s.teams.assign(s.scene, guard.id, "defenders")
        state = DefenseZoneSystem.assignUnit(s.scene, s.teams, state, guard.id, "gate").state
        val outside = DefenseZoneSystem.update(s.scene, s.teams, state)
        assertEquals(0, DefenseZoneSystem.occupancy(outside.state, "gate"))
        guard.transform = ObjectTransform(position = Float3(0f, 0f, 10f))
        val entered = DefenseZoneSystem.update(s.scene, s.teams, outside.state)
        assertEquals(1, DefenseZoneSystem.occupancy(entered.state, "gate"))
        assertTrue(entered.events.any { it.type == "UNIT_ENTERED_ZONE" })
        guard.transform = ObjectTransform(position = Float3(30f, 0f, 10f))
        val left = DefenseZoneSystem.update(s.scene, s.teams, entered.state)
        assertEquals(0, DefenseZoneSystem.occupancy(left.state, "gate"))
        assertTrue(left.events.any { it.type == "UNIT_LEFT_ZONE" })
    }

    @Test fun releaseAndOutOfBoundsValidationWork() {
        val s = setup()
        val state = DefenseZoneSystem.addZone(s.scene, s.state, zone("reserve", Float3(0f, 0f, 0f)))
        val guard = s.scene.create(GameObjectType.CHARACTER, "guard")
        s.teams.assign(s.scene, guard.id, "defenders")
        val assigned = DefenseZoneSystem.assignUnit(s.scene, s.teams, state, guard.id, "reserve")
        val released = DefenseZoneSystem.releaseUnit(assigned.state, guard.id)
        assertFalse(released.state.assignments.containsKey(guard.id))
        assertNotNull(runCatching { DefenseZoneSystem.addZone(s.scene, s.state, zone("outside", Float3(100f, 0f, 0f))) }.exceptionOrNull())
    }
}
