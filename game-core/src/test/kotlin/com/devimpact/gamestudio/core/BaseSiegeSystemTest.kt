package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class BaseSiegeSystemTest {
    private data class Setup(
        val scene: GameObjectScene, val teams: TeamSystem, val base: DefenseBase,
        val attacker: GameObject, val config: BaseSiegeConfig, val state: BaseSiegeState
    )

    private fun setup(): Setup {
        val scene = GameObjectScene()
        val teams = TeamSystem()
        teams.createTeam("defenders", "Defenders")
        teams.createTeam("attackers", "Attackers")
        teams.setRelation("defenders", "attackers", TeamRelation.HOSTILE)
        val base = DefenseConstructionSystem.buildBase(scene, id = "siege-base")
        val attacker = scene.create(GameObjectType.CHARACTER, "attacker")
        teams.assign(scene, attacker.id, "attackers")
        val config = BaseSiegeConfig("siege-1", "attackers", "defenders", pressureRadius = 100f)
        val state = BaseSiegeSystem.begin(scene, teams, base, config)
        return Setup(scene, teams, base, attacker, config, state)
    }

    @Test fun hostileUnitsBuildSiegePressureAndChangePhase() {
        val s = setup()
        val update = BaseSiegeSystem.update(s.scene, s.teams, s.state,
            mapOf(s.attacker.id to Float3(0f, 0f, 20f)), 1f, s.config)
        assertEquals(4f, update.state.pressure, 0.001f)
        assertEquals(BaseSiegePhase.UNDER_SIEGE, update.state.phase)
        assertTrue(update.events.any { it.type == "SIEGE_PHASE_CHANGED" })
    }

    @Test fun crossingThroughOpenGateRegistersIntruder() {
        val s = setup()
        val gate = s.state.base.structures.first { it.kind == DefenseStructureKind.GATE }
        val opened = DefenseConstructionSystem.setGateOpen(s.scene, s.state.base, true)
        val state = s.state.copy(base = opened)
        val first = BaseSiegeSystem.update(s.scene, s.teams, state,
            mapOf(s.attacker.id to Float3(0f, 0f, 20f)), 0.1f, s.config)
        val second = BaseSiegeSystem.update(s.scene, s.teams, first.state,
            mapOf(s.attacker.id to Float3(0f, 0f, 10f)), 0.1f, s.config)
        assertTrue(second.state.breachedAttackerIds.contains(s.attacker.id))
        assertTrue(second.events.any { it.type == "INTRUDER_ENTERED_BASE" })
        assertFalse(gate.destroyed)
    }

    @Test fun intactClosedPerimeterBlocksEntryRegistration() {
        val s = setup()
        val first = BaseSiegeSystem.update(s.scene, s.teams, s.state,
            mapOf(s.attacker.id to Float3(0f, 0f, 20f)), 0.1f, s.config)
        val second = BaseSiegeSystem.update(s.scene, s.teams, first.state,
            mapOf(s.attacker.id to Float3(0f, 0f, 10f)), 0.1f, s.config)
        assertFalse(second.state.breachedAttackerIds.contains(s.attacker.id))
    }

    @Test fun destroyingGateCreatesPhysicalEntryOpening() {
        val s = setup()
        val gate = s.state.base.structures.first { it.kind == DefenseStructureKind.GATE }
        val damaged = BaseSiegeSystem.attackStructure(s.scene, s.teams, s.state, s.attacker.id, gate.id, gate.maxHealth)
        assertTrue(damaged.events.any { it.type == "DEFENSE_BREACHED" })
        val first = BaseSiegeSystem.update(s.scene, s.teams, damaged.state,
            mapOf(s.attacker.id to Float3(0f, 0f, 20f)), 0.1f, s.config)
        val second = BaseSiegeSystem.update(s.scene, s.teams, first.state,
            mapOf(s.attacker.id to Float3(0f, 0f, 10f)), 0.1f, s.config)
        assertTrue(second.state.breachedAttackerIds.contains(s.attacker.id))
    }

    @Test fun nonHostileObjectCannotDamageBase() {
        val s = setup()
        val neutral = s.scene.create(GameObjectType.CHARACTER, "neutral")
        val error = runCatching {
            BaseSiegeSystem.attackStructure(s.scene, s.teams, s.state, neutral.id,
                s.state.base.structures.first().id, 10f)
        }.exceptionOrNull()
        assertNotNull(error)
    }
}
