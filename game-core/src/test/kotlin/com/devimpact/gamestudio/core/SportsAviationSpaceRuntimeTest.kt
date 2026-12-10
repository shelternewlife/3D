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
        assertTrue(runtime.setWeather(FlightWeather(wind = Vec3(8.0, 0.0, 2.0), turbulence = 0.5, visibilityKm = 0.7, precipitation = 0.4)))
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
        val burned = runtime.applySpacecraftThrust(Vec3(1.0, 0.0, 0.0), 5.0)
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
            runtime.applySpacecraftThrust(Vec3(1.0, 0.0, 0.0), 2.0)
            runtime.save(file)
            val restored = SportsAviationSpaceRuntime()
            restored.restore(file)
            assertEquals(runtime.snapshot(), restored.snapshot())
        } finally { root.deleteRecursively() }
    }
}
