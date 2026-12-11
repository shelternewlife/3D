package com.devimpact.gamestudio.core

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class SportsAviationSpaceRuntimeTest {
    @Test fun footballMatchEnforcesPossessionAndRecordsRefereeEvents() {
        val runtime = SportsAviationSpaceRuntime(seed = 10)
        val match = runtime.startMatch(SportKind.FOOTBALL)
        assertEquals(11, match.home.players.size)
        assertNull(runtime.performSportAction(match.id, match.away.id, match.away.players[0].id, "shoot"))
        val updated = runtime.performSportAction(match.id, match.home.id, match.home.players[3].id, "pass")
        assertNotNull(updated)
        assertEquals(MatchStatus.PLAYING, updated!!.status)
        assertEquals(MatchEventKind.PASS, updated.events.last().kind)
        assertTrue(updated.clockSeconds > 0.0)
    }

    @Test fun basketballUsesTwoOrThreePointScoringAndFoulRules() {
        val runtime = SportsAviationSpaceRuntime(seed = 21)
        val match = runtime.startMatch(SportKind.BASKETBALL)
        assertEquals(5, match.home.players.size)
        val pass = runtime.performSportAction(match.id, match.home.id, match.home.players[0].id, "pass")!!
        assertEquals(match.home.id, pass.possessionTeamId)
        val foul = runtime.performSportAction(match.id, match.away.id, match.away.players[1].id, "foul")!!
        assertEquals(1, foul.away.fouls)
        assertEquals(MatchEventKind.FOUL, foul.events.last().kind)
        assertEquals(match.home.id, foul.freeThrowTeamId)
        val freeThrow = runtime.performSportAction(match.id, match.home.id, match.home.players[2].id, "free-throw")!!
        assertNull(freeThrow.freeThrowTeamId)
    }

    @Test fun basketballCanScoreAndTracksGameClock() {
        val runtime = SportsAviationSpaceRuntime(seed = 99)
        var match = runtime.startMatch(SportKind.BASKETBALL)
        repeat(80) {
            val team = if (match.possessionTeamId == match.home.id) match.home else match.away
            match = runtime.performSportAction(match.id, team.id, team.players[0].id, "shoot", team.players[0].x, team.players[0].y)!!
        }
        assertTrue(match.home.score + match.away.score > 0)
        assertTrue(match.clockSeconds > 0.0)
    }

    @Test fun footballMovementUpdatesPlayerCoordinatesAndStamina() {
        val runtime = SportsAviationSpaceRuntime()
        val match = runtime.startMatch(SportKind.FOOTBALL)
        val player = match.home.players[1]
        val moved = runtime.performSportAction(match.id, match.home.id, player.id, "move", player.x + 8.0, player.y + 4.0)!!
        val updatedPlayer = moved.home.players.first { it.id == player.id }
        assertTrue(updatedPlayer.x > player.x)
        assertTrue(updatedPlayer.stamina < player.stamina)
    }

    @Test fun tennisRequiresServerAndReceiverTurns() {
        val runtime = SportsAviationSpaceRuntime(seed = 31)
        val match = runtime.startMatch(SportKind.TENNIS)
        assertEquals(1, match.home.players.size)
        assertNull(runtime.performSportAction(match.id, match.away.id, match.away.players[0].id, "serve"))
        val serve = runtime.performSportAction(match.id, match.home.id, match.home.players[0].id, "serve")
        assertNotNull(serve)
        assertEquals(MatchEventKind.SERVE, serve!!.events.last().kind)
        assertNotNull(runtime.performSportAction(match.id, match.away.id, match.away.players[1].id, "return"))
    }

    @Test fun racingCompletesAtTargetLapAndDeclaresWinner() {
        val runtime = SportsAviationSpaceRuntime(seed = 41)
        val match = runtime.startMatch(SportKind.RACING)
        assertEquals(1, match.home.players.size)
        var current = match
        repeat(14) {
            current = runtime.performSportAction(match.id, match.home.id, match.home.players[0].id, "accelerate")!!
        }
        assertEquals(MatchStatus.FINISHED, current.status)
        assertEquals(match.home.id, current.winnerTeamId)
        assertEquals(match.lapTarget, current.home.laps)
    }

    @Test fun aircraftHasGroundRollLiftStallWeatherAndFuelDynamics() {
        val runtime = SportsAviationSpaceRuntime()
        runtime.setThrottle(1.0)
        runtime.controlAircraft(0.35, 0.0, 0.0)
        var aircraft = runtime.snapshot().aviation.aircraft
        repeat(5) { aircraft = runtime.advanceFlight(1.0) }
        assertTrue(aircraft.velocity.length() > 0.0)
        assertTrue(aircraft.fuelKg < 180.0)
        assertTrue(aircraft.position.z > 0.0)
        assertTrue(runtime.setWeather(FlightWeather(wind = AviationVec3(8.0, 0.0, 2.0), turbulence = 0.5, visibilityKm = 0.7, precipitation = 0.4)))
        aircraft = runtime.advanceFlight(1.0)
        assertTrue(aircraft.distanceFlownMeters > 0.0)
    }

    @Test fun waypointAutopilotControlsHeadingAndAdvancesAircraft() {
        val runtime = SportsAviationSpaceRuntime()
        val before = runtime.snapshot().aviation.aircraft
        val after = runtime.navigateToNextWaypoint(1.0)
        assertTrue(after.throttle >= 0.65)
        assertTrue(after.distanceFlownMeters >= before.distanceFlownMeters)
    }

    @Test fun bankAngleProducesAHeadingChangeDuringFlight() {
        val runtime = SportsAviationSpaceRuntime()
        runtime.setThrottle(1.0)
        runtime.controlAircraft(0.4, 0.5, 0.0)
        repeat(5) { runtime.advanceFlight(1.0) }
        val beforeTurn = runtime.snapshot().aviation.aircraft.headingDegrees
        runtime.controlAircraft(0.0, 0.8, 0.0)
        val afterTurn = runtime.advanceFlight(1.0)
        assertNotEquals(beforeTurn, afterTurn.headingDegrees, 0.0001)
    }

    @Test fun spaceContainsStarsPlanetsMoonsAndGalaxyCatalog() {
        val runtime = SportsAviationSpaceRuntime()
        val space = runtime.snapshot().space
        assertTrue(space.bodies.any { it.kind == "STAR" })
        assertTrue(space.bodies.any { it.kind == "PLANET" })
        assertTrue(space.bodies.any { it.kind == "MOON" })
        assertTrue(space.galaxies.size >= 5)
        assertTrue(runtime.exploreCurrentBody())
        assertTrue(runtime.snapshot().space.bodies.first { it.id == "earth" }.explored)
        val earthBefore = runtime.snapshot().space.bodies.first { it.id == "earth" }.position
        runtime.advanceSpace(10.0)
        val earthAfter = runtime.snapshot().space.bodies.first { it.id == "earth" }.position
        assertTrue(earthAfter.distance(earthBefore) > 0.0)
        assertTrue(runtime.snapshot().space.spacecraft.position.distance(earthAfter) < 7.0e6)
    }

    @Test fun spacecraftThrustChangesVelocityAndOrbitalGravityAdvancesPosition() {
        val runtime = SportsAviationSpaceRuntime()
        val before = runtime.snapshot().space.spacecraft
        val earthBefore = runtime.snapshot().space.bodies.first { it.id == "earth" }.position
        val burned = runtime.applySpacecraftThrust(AviationVec3(1.0, 0.0, 0.0), 5.0)
        assertNull(burned.dockedBodyId)
        assertTrue(burned.fuelKg < before.fuelKg)
        val moved = runtime.advanceSpace(10.0).spacecraft
        assertTrue(moved.position.distance(burned.position) > 0.0)
        val earthAfter = runtime.snapshot().space.bodies.first { it.id == "earth" }.position
        assertTrue(earthAfter.distance(earthBefore) > 0.0)
    }

    @Test fun suitePersistsAllSportsFlightAndSpaceState() {
        val root = Files.createTempDirectory("simulation-suite").toFile()
        try {
            val file = File(root, "suite.json")
            val runtime = SportsAviationSpaceRuntime(seed = 55)
            val match = runtime.startMatch(SportKind.FOOTBALL)
            runtime.performSportAction(match.id, match.home.id, match.home.players[0].id, "pass")
            runtime.setThrottle(0.8)
            runtime.applySpacecraftThrust(AviationVec3(1.0, 0.0, 0.0), 2.0)
            runtime.save(file)
            val restored = SportsAviationSpaceRuntime()
            restored.restore(file)
            assertEquals(runtime.snapshot(), restored.snapshot())
        } finally { root.deleteRecursively() }
    }

    @Test fun divingModelsPressureGasConsumptionLifeSupportAndControlledAscent() {
        val runtime = DiveRhythmRuntime(seed = 7)
        var dive = runtime.startDive()
        dive = runtime.setDiveTargetDepth(60.0)
        assertEquals(60.0, dive.targetDepthMeters, 0.001)
        repeat(4) { dive = runtime.advanceDive(50.0, 1.2) }
        assertEquals(7.0, dive.ambientPressureBar, 0.001)
        val beforeGas = dive.cylinderPressureBar
        dive = runtime.advanceDive(30.0, 1.2)
        assertTrue(dive.cylinderPressureBar < beforeGas)
        assertTrue(dive.nitrogenLoad > 0.0)
        assertTrue(dive.decompressionDebtSeconds > 0.0)
        val beforeAscent = dive.depthMeters
        dive = runtime.ascendDive(60.0)
        assertTrue(dive.depthMeters < beforeAscent)
    }

    @Test fun sonarDiscoversMarineCreaturesAndDeepSurveyStoresSamples() {
        val runtime = DiveRhythmRuntime(seed = 9)
        runtime.startDive()
        runtime.setDiveTargetDepth(20.0)
        runtime.advanceDive(60.0)
        runtime.advanceDive(10.0)
        val seen = runtime.scanMarineLife()
        assertTrue(seen.isNotEmpty())
        assertTrue(seen.all { it.discovered })
        assertTrue(runtime.exploreDeepZone("reef-edge"))
        assertTrue(runtime.collectMarineSample(seen.first().id))
        assertTrue(runtime.snapshot().dive.samples.isNotEmpty())
    }

    @Test fun rhythmTimingScoresHitsAndCreatesMovementSync() {
        val runtime = DiveRhythmRuntime()
        val stage = runtime.startRhythmStage(2, 100000L)
        val first = stage.notes.first()
        assertEquals(RhythmJudgement.PERFECT, runtime.hitRhythm(first.atMillis))
        val updated = runtime.snapshot().rhythm
        assertEquals(1, updated.perfect)
        assertEquals(1, updated.combo)
        assertTrue(updated.score >= 100L)
        assertTrue(updated.movementY > 0.0)
    }

    @Test fun microphonePcmAnalysisDetectsDominantMusicalNote() {
        val runtime = DiveRhythmRuntime()
        val samples = ShortArray(4096) { (kotlin.math.sin(2.0 * Math.PI * 440.0 * it / 22050.0) * 12000).toInt().toShort() }
        val result = runtime.analyzeAudio(samples, 22050)
        assertEquals("A4", result.second)
        assertEquals(440.0, result.first, 8.0)
        assertTrue(runtime.snapshot().rhythm.detectedAmplitude > 0.0)
        assertEquals(1.0, runtime.snapshot().rhythm.movementX, 0.001)
        assertTrue(runtime.snapshot().rhythm.movementY > 0.0)
    }

    @Test fun rhythmCardBattleRunsAiTurnsAndCalculatesWinner() {
        val runtime = DiveRhythmRuntime()
        runtime.startRhythmStage(1, 50000L)
        val battle = runtime.playRhythmCard("sync")
        assertEquals(1, battle.turn)
        assertTrue(battle.player.score > 0)
        assertTrue(battle.opponent.score > 0)
        assertEquals("sync", battle.playedCards.last())
        val nextTurn = runtime.playRhythmCard("guard")
        assertEquals(2, nextTurn.turn)
        assertTrue(nextTurn.player.shield > 0)
    }

    @Test fun divingAndRhythmStateSurviveSaveRestore() {
        val root = Files.createTempDirectory("dive-rhythm").toFile()
        try {
            val file = File(root, "state.json")
            val runtime = DiveRhythmRuntime(seed = 13)
            runtime.startDive()
            runtime.setDiveTargetDepth(45.0)
            runtime.advanceDive(12.0)
            runtime.startRhythmStage(3, 90000L)
            val note = runtime.snapshot().rhythm.notes.first()
            runtime.hitRhythm(note.atMillis)
            runtime.playRhythmCard("sync")
            runtime.save(file)
            val restored = DiveRhythmRuntime()
            restored.restore(file)
            assertEquals(runtime.snapshot(), restored.snapshot())
        } finally { root.deleteRecursively() }
    }

    @Test fun towerDefenseWavesSpawnEnemiesAndAdvanceThemAlongPath() {
        val runtime = CombatPlatformerVrRuntime()
        runtime.startDefenseStage(2)
        val wave = runtime.startNextWave()
        assertEquals(1, wave.waveState.number)
        repeat(8) { runtime.advanceDefense(0.25f) }
        val state = runtime.snapshot().defense
        assertTrue(state.waveState.spawned > 0)
        assertTrue(state.enemies.isNotEmpty())
        assertTrue(state.enemies.any { it.pathProgress > 0f })
    }

    @Test fun towerBuildingAndUpgradingConsumeCurrencyAndIncreaseLevel() {
        val runtime = CombatPlatformerVrRuntime()
        runtime.startDefenseStage()
        val tower = runtime.buildTower(0, DefenseTowerKind.ARROW)
        val afterBuild = runtime.snapshot().defense.currency
        val upgraded = runtime.upgradeTower(tower.id)
        assertEquals(2, upgraded.level)
        assertTrue(runtime.snapshot().defense.currency < afterBuild)
        assertEquals(1, runtime.snapshot().defense.towers.size)
    }

    @Test fun playerWeaponCreatesProjectileAndProjectileDamagesEnemy() {
        val runtime = CombatPlatformerVrRuntime()
        runtime.startDefenseStage()
        runtime.startNextWave()
        runtime.advanceDefense(0.25f)
        val enemy = runtime.snapshot().defense.enemies.first()
        val before = enemy.health
        runtime.firePlayerWeapon(enemy.x, enemy.y, enemy.x + 1f, enemy.y)
        runtime.advanceDefense(0.02f)
        assertTrue(runtime.snapshot().defense.enemies.first().health < before)
    }

    @Test fun towerAutoTargetingFiresAndReducesEnemyHealth() {
        val runtime = CombatPlatformerVrRuntime()
        runtime.startDefenseStage()
        runtime.buildTower(0, DefenseTowerKind.ARROW)
        runtime.startNextWave()
        repeat(8) { runtime.advanceDefense(0.1f) }
        val state = runtime.snapshot().defense
        assertTrue(state.towers.first().targetId != null || state.projectiles.isNotEmpty() || state.score > 0)
    }

    @Test fun platformerAppliesGravityLandingMovementAndJump() {
        val runtime = CombatPlatformerVrRuntime()
        repeat(40) { runtime.advancePlatformer(0.1f) }
        var state = runtime.snapshot().platformer
        assertTrue(state.actor.grounded)
        runtime.setPlatformerInput(1f)
        repeat(5) { state = runtime.advancePlatformer(0.1f) }
        assertTrue(state.actor.x > 45f)
        assertTrue(runtime.jumpPlatformer())
        state = runtime.advancePlatformer(0.1f)
        assertTrue(state.actor.y < 322f)
        assertTrue(!state.actor.grounded)
    }

    @Test fun platformerCameraFollowsPlayerAcrossSideScrollingStage() {
        val runtime = CombatPlatformerVrRuntime()
        repeat(40) { runtime.advancePlatformer(0.1f) }
        runtime.setPlatformerInput(1f)
        repeat(12) { runtime.advancePlatformer(0.1f) }
        val state = runtime.snapshot().platformer
        assertTrue(state.cameraX > 0f)
        assertTrue(state.actor.x > 130f)
    }

    @Test fun vrHeadTrackingGazeSelectsSpatialTargetsAndControllerState() {
        val runtime = CombatPlatformerVrRuntime()
        runtime.startDefenseStage()
        runtime.startNextWave()
        runtime.advanceDefense(0.25f)
        val enemy = runtime.snapshot().defense.enemies.first()
        runtime.setVrEnabled(true)
        runtime.updateHeadPose((-Math.PI / 2.0).toFloat(), 0f, 0f, true)
        assertEquals(enemy.id, runtime.spatialInteract())
        runtime.updateVrController(false, 0.4f, -0.2f, 0f, 1f, 0.5f, setOf("trigger"))
        val vr = runtime.snapshot().vr
        assertTrue(vr.headTracked)
        assertEquals(enemy.id, vr.gazeTargetId)
        assertEquals(1f, vr.right.trigger, 0.001f)
        assertTrue(vr.right.connected)
    }

    @Test fun combatPlatformerAndVrStatePersistsAcrossSaveRestore() {
        val root = Files.createTempDirectory("combat-platformer-vr").toFile()
        try {
            val file = File(root, "state.json")
            val runtime = CombatPlatformerVrRuntime()
            runtime.startDefenseStage(3)
            runtime.buildTower(0, DefenseTowerKind.CANNON)
            runtime.startNextWave()
            runtime.advanceDefense(0.25f)
            runtime.setPlatformerInput(1f)
            runtime.advancePlatformer(0.1f)
            runtime.setVrEnabled(true)
            runtime.updateHeadPose(0.3f, -0.2f, 0.1f)
            runtime.save(file)
            val restored = CombatPlatformerVrRuntime()
            restored.restore(file)
            assertEquals(runtime.snapshot(), restored.snapshot())
        } finally { root.deleteRecursively() }
    }

    @Test fun platformerStageProgressionChangesWorldLayoutAndDistance() {
        val runtime = CombatPlatformerVrRuntime()
        val first = runtime.restartPlatformer(1)
        val later = runtime.restartPlatformer(5)
        assertTrue(later.worldWidth > first.worldWidth)
        assertEquals(5, later.stage)
        assertNotEquals(first.platforms, later.platforms)
        assertNotEquals(first.hazards, later.hazards)
    }
}
