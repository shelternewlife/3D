package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class BattleObjectiveSystemTest {
    private fun character(scene: GameObjectScene, name: String, z: Float = 0f): GameObject {
        val value = scene.create(GameObjectType.CHARACTER, name)
        value.transform = ObjectTransform(Float3(0f, 0f, z))
        value.collider = ColliderComponent(ColliderShape.CAPSULE, radius = 0.35f, height = 1.8f)
        return value
    }

    private fun setup(config: BattleMatchConfig = BattleMatchConfig()): Triple<GameObjectScene, TeamSystem, BattleObjectiveSystem> {
        val scene = GameObjectScene()
        val teams = TeamSystem()
        teams.createTeam("blue", "Blue")
        teams.createTeam("red", "Red")
        teams.setRelation("blue", "red", TeamRelation.HOSTILE)
        val battle = BattleObjectiveSystem(BattleMatchSnapshot(config = config))
        battle.addObjective("alpha", "Alpha", BattleObjectiveKind.CONTROL_POINT, Float3(), radius = 8f)
        battle.start(teams)
        return Triple(scene, teams, battle)
    }

    @Test fun uncontestedPresenceCapturesObjectiveAndScoresFractionalTicks() {
        val (scene, teams, battle) = setup(BattleMatchConfig(captureSeconds = 0.5f, pointsPerObjectiveSecond = 1f))
        val blue = character(scene, "BlueSoldier")
        teams.assign(scene, blue.id, "blue")
        repeat(4) { battle.advance(scene, teams, WeaponBattleState(), 0.25f) }
        assertEquals("blue", battle.objective("alpha")!!.ownerTeamId)
        assertEquals(1, battle.score("blue"))
        assertTrue(battle.snapshot().objectives.single().lastPresence["blue"] == 1)
    }

    @Test fun hostilePresenceContestsAndPausesCapture() {
        val (scene, teams, battle) = setup(BattleMatchConfig(captureSeconds = 0.5f))
        val blue = character(scene, "Blue")
        val red = character(scene, "Red")
        teams.assign(scene, blue.id, "blue")
        teams.assign(scene, red.id, "red")
        val result = battle.advance(scene, teams, WeaponBattleState(), 0.25f)
        assertTrue(battle.objective("alpha")!!.contested)
        assertTrue(result.events.any { it == "OBJECTIVE_CONTESTED:alpha" })
        assertNull(battle.objective("alpha")!!.ownerTeamId)
    }

    @Test fun capturedObjectiveCanBeNeutralizedThenCapturedByOpponent() {
        val (scene, teams, battle) = setup(BattleMatchConfig(captureSeconds = 0.5f, neutralizeSeconds = 0.5f))
        val blue = character(scene, "Blue")
        teams.assign(scene, blue.id, "blue")
        repeat(2) { battle.advance(scene, teams, WeaponBattleState(), 0.25f) }
        assertEquals("blue", battle.objective("alpha")!!.ownerTeamId)
        blue.transform = blue.transform.copy(position = Float3(100f, 0f, 100f))
        val red = character(scene, "Red")
        teams.assign(scene, red.id, "red")
        repeat(2) { battle.advance(scene, teams, WeaponBattleState(), 0.25f) }
        assertNull(battle.objective("alpha")!!.ownerTeamId)
        repeat(2) { battle.advance(scene, teams, WeaponBattleState(), 0.25f) }
        assertEquals("red", battle.objective("alpha")!!.ownerTeamId)
    }

    @Test fun reachingScoreLimitFinishesBattleAndDeclaresWinner() {
        val (scene, teams, battle) = setup(BattleMatchConfig(scoreToWin = 1, captureSeconds = 0.5f, pointsPerObjectiveSecond = 8f))
        val blue = character(scene, "Blue")
        teams.assign(scene, blue.id, "blue")
        repeat(3) { battle.advance(scene, teams, WeaponBattleState(), 0.25f) }
        assertEquals(BattleMatchPhase.FINISHED, battle.phase())
        assertEquals("blue", battle.winner())
    }

    @Test fun snapshotRestoresObjectivesScoresAndMatchClock() {
        val (scene, teams, battle) = setup()
        val blue = character(scene, "Blue")
        teams.assign(scene, blue.id, "blue")
        battle.advance(scene, teams, WeaponBattleState(), 0.25f)
        val restored = BattleObjectiveSystem(battle.snapshot())
        assertEquals(battle.snapshot(), restored.snapshot())
    }
}
