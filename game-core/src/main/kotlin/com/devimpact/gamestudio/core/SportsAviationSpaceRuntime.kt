package com.devimpact.gamestudio.core

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

@Serializable enum class SportKind { FOOTBALL, BASKETBALL, TENNIS, RACING }
@Serializable enum class MatchStatus { READY, PLAYING, FINISHED }
@Serializable enum class MatchEventKind { MOVE, PASS, SHOT, GOAL, REBOUND, FOUL, FREE_THROW, SERVE, RETURN, POINT, LAP, PENALTY }
@Serializable data class SportPlayer(val id: String, val name: String, val role: String, val skill: Double, val stamina: Double = 100.0, val x: Double = 0.0, val y: Double = 0.0, val speedMps: Double = 0.0, val raceDistanceMeters: Double = 0.0)
@Serializable data class SportTeam(val id: String, val name: String, val players: List<SportPlayer>, val score: Int = 0, val fouls: Int = 0, val laps: Int = 0)
@Serializable data class SportEvent(val minute: Int, val kind: MatchEventKind, val teamId: String, val playerId: String, val detail: String)
@Serializable data class SportMatch(
    val id: String, val sport: SportKind, val home: SportTeam, val away: SportTeam,
    val status: MatchStatus = MatchStatus.READY, val period: Int = 1, val clockSeconds: Double = 0.0,
    val possessionTeamId: String, val ballX: Double = 0.0, val ballY: Double = 0.0,
    val ballVx: Double = 0.0, val ballVy: Double = 0.0, val ballOwnerId: String? = null,
    val refereeName: String = "Referee", val events: List<SportEvent> = emptyList(),
    val serverTeamId: String? = null, val pointScoreHome: Int = 0, val pointScoreAway: Int = 0, val freeThrowTeamId: String? = null,
    val lapTarget: Int = 3, val winnerTeamId: String? = null
)
@Serializable data class SportsState(val matches: List<SportMatch> = emptyList(), val revision: Long = 0)

@Serializable data class AviationVec3(val x: Double, val y: Double, val z: Double) {
    operator fun plus(v: AviationVec3) = AviationVec3(x + v.x, y + v.y, z + v.z)
    operator fun minus(v: AviationVec3) = AviationVec3(x - v.x, y - v.y, z - v.z)
    operator fun times(s: Double) = AviationVec3(x * s, y * s, z * s)
    fun dot(v: AviationVec3) = x * v.x + y * v.y + z * v.z
    fun length() = sqrt(dot(this))
    fun normalized() = if (length() < 1e-9) AviationVec3(0.0, 0.0, 0.0) else this * (1.0 / length())
    fun distance(v: AviationVec3) = (this - v).length()
}
@Serializable data class FlightWeather(val wind: AviationVec3 = AviationVec3(0.0, 0.0, 0.0), val airDensity: Double = 1.225, val turbulence: Double = 0.0, val visibilityKm: Double = 10.0, val precipitation: Double = 0.0)
@Serializable data class AircraftState(
    val id: String = "trainer-01", val position: AviationVec3 = AviationVec3(0.0, 0.0, 0.0), val velocity: AviationVec3 = AviationVec3(0.0, 0.0, 0.0),
    val headingDegrees: Double = 0.0, val pitchDegrees: Double = 0.0, val rollDegrees: Double = 0.0,
    val throttle: Double = 0.0, val fuelKg: Double = 180.0, val massKg: Double = 900.0,
    val wingAreaM2: Double = 16.2, val liftCoefficient: Double = 0.0, val airborne: Boolean = false,
    val crashed: Boolean = false, val landed: Boolean = true, val waypointIndex: Int = 0, val distanceFlownMeters: Double = 0.0
)
@Serializable data class FlightWaypoint(val name: String, val position: AviationVec3)
@Serializable data class AviationState(val aircraft: AircraftState = AircraftState(), val weather: FlightWeather = FlightWeather(), val route: List<FlightWaypoint> = listOf(FlightWaypoint("North field", AviationVec3(0.0, 0.0, 0.0)), FlightWaypoint("Coastal beacon", AviationVec3(5000.0, 700.0, 8000.0)), FlightWaypoint("Mountain airport", AviationVec3(10000.0, 0.0, 16000.0))), val log: List<String> = emptyList(), val elapsedSeconds: Double = 0.0)

@Serializable data class CelestialBody(
    val id: String, val name: String, val massKg: Double, val radiusMeters: Double,
    val position: AviationVec3, val velocity: AviationVec3, val parentId: String? = null,
    val kind: String, val explored: Boolean = false, val atmosphere: Boolean = false
)
@Serializable data class SpacecraftState(
    val id: String = "pioneer", val name: String = "Pioneer", val position: AviationVec3 = AviationVec3(0.0, 0.0, 0.0),
    val velocity: AviationVec3 = AviationVec3(0.0, 0.0, 0.0), val massKg: Double = 12000.0,
    val fuelKg: Double = 2500.0, val thrustNewtons: Double = 180000.0,
    val dockedBodyId: String? = "earth", val exploredBodies: Set<String> = emptySet(),
    val missionDistanceMeters: Double = 0.0
)
@Serializable data class GalaxyState(val id: String, val name: String, val center: AviationVec3, val radiusLightYears: Double, val starCount: Long, val morphology: String)
@Serializable data class SpaceState(val galaxyNames: List<String>, val bodies: List<CelestialBody>, val spacecraft: SpacecraftState = SpacecraftState(), val elapsedSeconds: Double = 0.0, val revision: Long = 0, val galaxies: List<GalaxyState> = emptyList())
@Serializable data class SimulationSuiteState(val sports: SportsState = SportsState(), val aviation: AviationState = AviationState(), val space: SpaceState = SpaceState(emptyList(), emptyList()))

class SportsAviationSpaceRuntime(seed: Long = 731L) {
    private val lock = ReentrantLock()
    private val json = Json { prettyPrint = true; ignoreUnknownKeys = true }
    private val random = kotlin.random.Random(seed)
    private var state = SimulationSuiteState(space = createSpaceState())
    fun snapshot(): SimulationSuiteState = lock.withLock { state }

    private fun team(id: String, name: String, prefix: String, sport: SportKind): SportTeam {
        val count = when (sport) { SportKind.FOOTBALL -> 11; SportKind.BASKETBALL -> 5; SportKind.TENNIS, SportKind.RACING -> 1 }
        val players = (1..count).map { n ->
            val role = when (sport) {
                SportKind.FOOTBALL -> when (n) { 1 -> "goalkeeper"; in 2..5 -> "defender"; in 6..9 -> "midfielder"; else -> "forward" }
                SportKind.BASKETBALL -> when (n) { 1 -> "point guard"; 2 -> "shooting guard"; 3 -> "small forward"; 4 -> "power forward"; else -> "center" }
                SportKind.TENNIS -> "singles player"
                SportKind.RACING -> "race driver"
            }
            SportPlayer("$prefix-$n", "$name Player $n", role, 62.0 + n * 3.0,
                x = if (id == "home") -20.0 else 20.0, y = (n - (count + 1) / 2.0) * 4.0)
        }
        return SportTeam(id, name, players)
    }

    fun startMatch(sport: SportKind, homeName: String = "DevImpact", awayName: String = "Rivals"): SportMatch = lock.withLock {
        val id = sport.name.lowercase() + "-" + (state.sports.matches.size + 1)
        val home = team("home", homeName, "h", sport); val away = team("away", awayName, "a", sport)
        val match = SportMatch(id, sport, home, away, possessionTeamId = home.id, ballOwnerId = home.players[3].id, serverTeamId = if (sport == SportKind.TENNIS) home.id else null)
        state = state.copy(sports = state.sports.copy(matches = state.sports.matches + match, revision = state.sports.revision + 1))
        match
    }

    fun performSportAction(matchId: String, teamId: String, playerId: String, action: String, targetX: Double = 0.0, targetY: Double = 0.0): SportMatch? = lock.withLock {
        require(targetX.isFinite() && targetY.isFinite())
        val match = state.sports.matches.firstOrNull { it.id == matchId && it.status != MatchStatus.FINISHED } ?: return null
        val attacking = if (match.home.id == teamId) match.home else if (match.away.id == teamId) match.away else return null
        val defending = if (attacking.id == match.home.id) match.away else match.home
        val player = attacking.players.firstOrNull { it.id == playerId } ?: return null
        when (match.sport) {
            SportKind.FOOTBALL -> if (action.lowercase() !in listOf("move", "tackle") && match.possessionTeamId != teamId) return null
            SportKind.BASKETBALL -> if (action.lowercase() !in listOf("move", "foul") && match.possessionTeamId != teamId) return null
            else -> Unit
        }
        if (match.sport == SportKind.FOOTBALL && action.lowercase() == "tackle" && match.possessionTeamId == teamId) return null
        if (match.sport == SportKind.BASKETBALL && action.lowercase() == "foul" && match.possessionTeamId == teamId) return null
        var home = match.home; var away = match.away
        var next = match.copy(status = MatchStatus.PLAYING, clockSeconds = match.clockSeconds + 8.0)
        fun event(kind: MatchEventKind, detail: String) { next = next.copy(events = (next.events + SportEvent((next.clockSeconds / 60.0).toInt(), kind, teamId, playerId, detail)).takeLast(100)) }
        when (match.sport) {
            SportKind.FOOTBALL -> when (action.lowercase()) {
                "move" -> {
                    val dx = (targetX - player.x).coerceIn(-10.0, 10.0)
                    val dy = (targetY - player.y).coerceIn(-10.0, 10.0)
                    val moved = player.copy(x = player.x + dx, y = player.y + dy, stamina = (player.stamina - hypot(dx, dy) * 0.15).coerceAtLeast(0.0))
                    val updatedTeam = attacking.copy(players = attacking.players.map { if (it.id == playerId) moved else it })
                    if (teamId == home.id) home = updatedTeam else away = updatedTeam
                    next = next.copy(home = home, away = away, ballX = if (match.ballOwnerId == playerId) moved.x else match.ballX, ballY = if (match.ballOwnerId == playerId) moved.y else match.ballY)
                    event(MatchEventKind.MOVE, "Player moved to (" + moved.x.toInt() + ", " + moved.y.toInt() + ")")
                }
                "pass" -> {
                    val receiver = attacking.players.filter { it.id != playerId }.minByOrNull { hypot(it.x - targetX, it.y - targetY) } ?: player
                    val success = random.nextDouble() < (0.55 + player.skill / 250.0).coerceAtMost(0.93)
                    if (success) next = next.copy(possessionTeamId = teamId, ballOwnerId = receiver.id, ballX = receiver.x, ballY = receiver.y)
                    else next = next.copy(possessionTeamId = defending.id, ballOwnerId = defending.players[2].id)
                    event(MatchEventKind.PASS, if (success) "Pass completed to " + receiver.name else "Pass intercepted")
                }
                "shoot" -> {
                    val distance = hypot(52.5 - abs(player.x), player.y)
                    val probability = (0.62 - distance / 100.0 + player.skill / 500.0).coerceIn(0.04, 0.72)
                    if (random.nextDouble() < probability) {
                        if (teamId == home.id) home = home.copy(score = home.score + 1) else away = away.copy(score = away.score + 1)
                        next = next.copy(home = home, away = away, ballOwnerId = null, possessionTeamId = defending.id)
                        event(MatchEventKind.GOAL, "GOAL! " + player.name + " scores")
                    } else { next = next.copy(possessionTeamId = defending.id, ballOwnerId = defending.players.last().id); event(MatchEventKind.SHOT, "Shot saved or missed") }
                }
                "tackle" -> {
                    val foul = random.nextDouble() > 0.78
                    if (foul) { if (teamId == home.id) home = home.copy(fouls = home.fouls + 1) else away = away.copy(fouls = away.fouls + 1); next = next.copy(home = home, away = away); event(MatchEventKind.FOUL, "Referee " + match.refereeName + ": foul called") }
                    else { next = next.copy(possessionTeamId = teamId, ballOwnerId = playerId); event(MatchEventKind.REBOUND, "Clean tackle; possession won") }
                }
                else -> return null
            }
            SportKind.BASKETBALL -> when (action.lowercase()) {
                "pass" -> { val receiver = attacking.players.firstOrNull { it.id != playerId } ?: player; next = next.copy(possessionTeamId = teamId, ballOwnerId = receiver.id); event(MatchEventKind.PASS, "Pass to " + receiver.name) }
                "shoot" -> {
                    val distance = hypot(targetX - player.x, targetY - player.y); val threePoint = distance > 6.75
                    val probability = (0.76 - distance * 0.035 + player.skill / 500.0).coerceIn(0.08, 0.82)
                    if (random.nextDouble() < probability) { val points = if (threePoint) 3 else 2; if (teamId == home.id) home = home.copy(score = home.score + points) else away = away.copy(score = away.score + points); next = next.copy(home = home, away = away, possessionTeamId = defending.id, ballOwnerId = null); event(MatchEventKind.GOAL, points.toString() + "-point basket") }
                    else { next = next.copy(possessionTeamId = defending.id, ballOwnerId = defending.players.last().id); event(MatchEventKind.REBOUND, "Missed shot; defensive rebound") }
                }
                "foul" -> {
                    if (teamId == home.id) home = home.copy(fouls = home.fouls + 1) else away = away.copy(fouls = away.fouls + 1)
                    next = next.copy(home = home, away = away, possessionTeamId = defending.id, ballOwnerId = defending.players.first().id, freeThrowTeamId = defending.id)
                    event(MatchEventKind.FOUL, "Referee calls contact; free throw awarded to " + defending.name)
                }
                "free-throw" -> {
                    if (match.freeThrowTeamId != teamId) return null
                    val made = random.nextDouble() < (0.68 + player.skill / 500.0).coerceAtMost(0.94)
                    if (made) {
                        if (teamId == home.id) home = home.copy(score = home.score + 1) else away = away.copy(score = away.score + 1)
                        event(MatchEventKind.FREE_THROW, "Free throw made: one point")
                    } else event(MatchEventKind.REBOUND, "Free throw missed")
                    next = next.copy(home = home, away = away, possessionTeamId = if (made) defending.id else teamId, freeThrowTeamId = null)
                }
                else -> return null
            }
            SportKind.TENNIS -> when (action.lowercase()) {
                "serve" -> { if (match.serverTeamId != teamId) return null; next = next.copy(ballX = 0.0, ballY = 0.0, ballVx = if (teamId == home.id) 22.0 else -22.0, ballVy = 8.0); event(MatchEventKind.SERVE, "Serve launched") }
                "return" -> {
                    if (match.serverTeamId == teamId) return null
                    val success = random.nextDouble() < (0.5 + player.skill / 220.0).coerceAtMost(0.9)
                    if (success) next = next.copy(serverTeamId = teamId, ballVx = -match.ballVx, ballVy = -match.ballVy * 0.7)
                    else {
                        var homePoints = match.pointScoreHome
                        var awayPoints = match.pointScoreAway
                        if (match.serverTeamId == home.id) homePoints++ else awayPoints++
                        if (homePoints >= 4 && homePoints - awayPoints >= 2) { home = home.copy(score = home.score + 1); homePoints = 0; awayPoints = 0 }
                        if (awayPoints >= 4 && awayPoints - homePoints >= 2) { away = away.copy(score = away.score + 1); homePoints = 0; awayPoints = 0 }
                        next = next.copy(home = home, away = away, pointScoreHome = homePoints, pointScoreAway = awayPoints)
                        event(MatchEventKind.POINT, "Return missed; point awarded under tennis scoring rules")
                    }
                    event(MatchEventKind.RETURN, if (success) "Return in play" else "Return out")
                }
                else -> return null
            }
            SportKind.RACING -> when (action.lowercase()) {
                "accelerate" -> {
                    val oldPlayer = attacking.players.first { it.id == playerId }
                    val speed = (oldPlayer.speedMps + 4.0).coerceAtMost(85.0)
                    val distance = oldPlayer.raceDistanceMeters + speed * 8.0
                    val laps = (distance / 1000.0).toInt()
                    val driver = oldPlayer.copy(speedMps = speed, raceDistanceMeters = distance)
                    val updatedTeam = attacking.copy(players = attacking.players.map { if (it.id == playerId) driver else it }, laps = max(attacking.laps, laps))
                    if (teamId == home.id) home = updatedTeam else away = updatedTeam
                    next = next.copy(home = home, away = away)
                    if (laps > oldPlayer.raceDistanceMeters / 1000.0) event(MatchEventKind.LAP, "Lap " + laps + " completed at " + speed.toInt() + " m/s")
                    if (laps >= match.lapTarget) next = next.copy(status = MatchStatus.FINISHED, winnerTeamId = teamId)
                }
                "brake" -> {
                    val driver = player.copy(speedMps = (player.speedMps - 12.0).coerceAtLeast(0.0))
                    val updatedTeam = attacking.copy(players = attacking.players.map { if (it.id == playerId) driver else it })
                    if (teamId == home.id) home = updatedTeam else away = updatedTeam
                    next = next.copy(home = home, away = away)
                    event(MatchEventKind.PENALTY, "Driver brakes for corner entry; speed " + driver.speedMps.toInt() + " m/s")
                }
                else -> return null
            }
        }
        val matchDuration = if (match.sport == SportKind.BASKETBALL) 40.0 * 60.0 else 90.0 * 60.0
        val period = when (match.sport) {
            SportKind.BASKETBALL -> ((next.clockSeconds / 600.0).toInt() + 1).coerceAtMost(4)
            SportKind.FOOTBALL -> ((next.clockSeconds / 2700.0).toInt() + 1).coerceAtMost(2)
            else -> next.period
        }
        next = next.copy(period = period)
        if (match.sport == SportKind.TENNIS && ((home.score >= 6 && home.score - away.score >= 2) || (away.score >= 6 && away.score - home.score >= 2))) {
            next = next.copy(status = MatchStatus.FINISHED, winnerTeamId = if (home.score > away.score) home.id else away.id)
        }
        if (match.sport != SportKind.TENNIS && match.sport != SportKind.RACING && next.clockSeconds >= matchDuration) next = next.copy(status = MatchStatus.FINISHED, winnerTeamId = when { home.score > away.score -> home.id; away.score > home.score -> away.id; else -> null })
        replaceMatch(next); next
    }

    private fun replaceMatch(match: SportMatch) { state = state.copy(sports = state.sports.copy(matches = state.sports.matches.map { if (it.id == match.id) match else it }, revision = state.sports.revision + 1)) }

    fun navigateToNextWaypoint(deltaSeconds: Double = 1.0): AircraftState = lock.withLock {
        require(deltaSeconds in 0.01..5.0)
        val av = state.aviation
        val aircraft = av.aircraft
        val waypoint = av.route.getOrNull(aircraft.waypointIndex) ?: return aircraft
        val delta = waypoint.position - aircraft.position
        val desiredHeading = (Math.toDegrees(atan2(delta.x, delta.z)) + 360.0) % 360.0
        val headingError = ((desiredHeading - aircraft.headingDegrees + 540.0) % 360.0) - 180.0
        val yaw = (headingError / 18.0).coerceIn(-1.0, 1.0)
        val desiredPitch = Math.toDegrees(atan2(delta.y, hypot(delta.x, delta.z))).coerceIn(-15.0, 15.0)
        val pitchInput = ((desiredPitch - aircraft.pitchDegrees) / 12.0).coerceIn(-1.0, 1.0)
        val controlled = controlAircraft(pitchInput, 0.0, yaw, deltaSeconds)
        if (controlled.throttle < 0.65) setThrottle(0.75)
        advanceFlight(deltaSeconds)
    }

    fun setWeather(weather: FlightWeather): Boolean = lock.withLock {
        if (!weather.airDensity.isFinite() || weather.airDensity !in 0.2..1.5 ||
            !weather.turbulence.isFinite() || weather.turbulence !in 0.0..1.0 ||
            !weather.visibilityKm.isFinite() || weather.visibilityKm < 0.0 ||
            !weather.precipitation.isFinite() || weather.precipitation !in 0.0..1.0 ||
            !listOf(weather.wind.x, weather.wind.y, weather.wind.z).all { it.isFinite() }) return false
        state = state.copy(aviation = state.aviation.copy(weather = weather)); true
    }
    fun setThrottle(value: Double): AircraftState = lock.withLock {
        require(value.isFinite())
        val updated = state.aviation.aircraft.copy(throttle = value.coerceIn(0.0, 1.0))
        state = state.copy(aviation = state.aviation.copy(aircraft = updated)); updated
    }
    fun controlAircraft(pitchInput: Double, rollInput: Double, yawInput: Double, deltaSeconds: Double = 1.0): AircraftState = lock.withLock {
        require(deltaSeconds in 0.01..5.0)
        require(listOf(pitchInput, rollInput, yawInput).all { it.isFinite() })
        val a = state.aviation.aircraft
        if (a.crashed) return a
        val updated = a.copy(pitchDegrees = (a.pitchDegrees + pitchInput.coerceIn(-1.0,1.0)*12.0*deltaSeconds).coerceIn(-30.0,30.0),
            rollDegrees = (a.rollDegrees + rollInput.coerceIn(-1.0,1.0)*28.0*deltaSeconds).coerceIn(-65.0,65.0),
            headingDegrees = (a.headingDegrees + yawInput.coerceIn(-1.0,1.0)*18.0*deltaSeconds + 360.0) % 360.0)
        state = state.copy(aviation = state.aviation.copy(aircraft = updated)); updated
    }
    fun advanceFlight(deltaSeconds: Double): AircraftState = lock.withLock {
        require(deltaSeconds in 0.01..5.0)
        val av = state.aviation; val a = av.aircraft
        if (a.crashed || a.fuelKg <= 0.0) return a
        val heading = Math.toRadians(a.headingDegrees); val pitch = Math.toRadians(a.pitchDegrees)
        val speed = a.velocity.length()
        val forward = AviationVec3(sin(heading)*cos(pitch), sin(pitch), cos(heading)*cos(pitch))
        val relativeSpeed = (a.velocity - av.weather.wind).length()
        val airDensityAtAltitude = av.weather.airDensity * exp(-max(0.0, a.position.y) / 8500.0)
        val q = 0.5 * airDensityAtAltitude * relativeSpeed * relativeSpeed
        val stalled = a.airborne && relativeSpeed < 32.0
        val effectiveLiftCoefficient = if (stalled) min(a.liftCoefficient, 0.12) else a.liftCoefficient
        val lift = q * a.wingAreaM2 * effectiveLiftCoefficient.coerceIn(-0.2,1.6)
        val drag = q * a.wingAreaM2 * (0.025 + 0.045*effectiveLiftCoefficient*effectiveLiftCoefficient)
        val thrust = 18000.0*a.throttle; val gravity = 9.80665*a.massKg
        val liftVertical = lift*cos(Math.toRadians(a.rollDegrees))
        val turbulenceForce = sin(av.elapsedSeconds * 7.1) * av.weather.turbulence * 1.8
        val weatherDrag = 1.0 + av.weather.precipitation * 0.22
        val acceleration = forward*((thrust-drag*weatherDrag)/a.massKg) + AviationVec3(0.0,(liftVertical-gravity)/a.massKg + turbulenceForce,0.0) + av.weather.wind*0.0003
        val turnRate = if (relativeSpeed > 1.0) Math.toDegrees(9.80665 * tan(Math.toRadians(a.rollDegrees)) / relativeSpeed) else 0.0
        val velocityRaw = a.velocity + acceleration*deltaSeconds
        val velocity = if (!a.airborne && a.position.y <= 0.0) velocityRaw.copy(y = max(0.0, velocityRaw.y)) else velocityRaw
        val position = a.position + velocity*deltaSeconds
        val airborne = a.airborne || (position.y > 2.0 && velocity.y > 0.0)
        val stallWarning = airborne && relativeSpeed < 32.0
        val crashed = position.y < 0.0 && airborne && relativeSpeed > 22.0
        val landed = a.airborne && position.y <= 0.0 && relativeSpeed <= 22.0
        val fuel = (a.fuelKg-a.throttle*0.35*deltaSeconds).coerceAtLeast(0.0)
        val updated = a.copy(position=position.copy(y=max(0.0,position.y)),velocity=if (landed) AviationVec3(0.0,0.0,0.0) else velocity, headingDegrees=(a.headingDegrees + turnRate*deltaSeconds + 360.0) % 360.0,
            airborne=airborne&&!landed,landed=landed,crashed=crashed,fuelKg=fuel,
            liftCoefficient=(0.25+a.pitchDegrees/35.0).coerceIn(-0.2,1.6),distanceFlownMeters=a.distanceFlownMeters+speed*deltaSeconds)
        val reached = av.route.getOrNull(a.waypointIndex)?.position?.distance(updated.position)?.let { it < 500.0 } == true
        val routeIndex = if (reached) a.waypointIndex+1 else a.waypointIndex
        val log = when { crashed -> "Aircraft impact: landing speed exceeded safe limit."; stallWarning -> "STALL WARNING: airspeed below 32 m/s."; landed -> "Aircraft landed."; av.weather.visibilityKm < 1.0 -> "LOW VISIBILITY: instrument navigation required."; reached -> "Waypoint reached: " + av.route[a.waypointIndex].name + "."; else -> null }
        state = state.copy(aviation=av.copy(aircraft=updated.copy(waypointIndex=routeIndex),elapsedSeconds=av.elapsedSeconds+deltaSeconds,log=if(log==null) av.log else (av.log+log).takeLast(50)))
        updated.copy(waypointIndex=routeIndex)
    }
    fun resetAircraft(): AircraftState = lock.withLock { val reset=AircraftState(); state=state.copy(aviation=state.aviation.copy(aircraft=reset)); reset }

    private fun createSpaceState(): SpaceState {
        val sunMass=1.98847e30; val earthOrbit=149597870700.0
        val bodies=mutableListOf<CelestialBody>()
        bodies += CelestialBody("sun","Sol",sunMass,696340000.0,AviationVec3(0.0,0.0,0.0),AviationVec3(0.0,0.0,0.0),kind="STAR")
        val earthSpeed=sqrt(6.67430e-11*sunMass/earthOrbit)
        bodies += CelestialBody("earth","Earth",5.9722e24,6371000.0,AviationVec3(earthOrbit,0.0,0.0),AviationVec3(0.0,0.0,earthSpeed),"sun","PLANET",atmosphere=true)
        bodies += CelestialBody("moon","Moon",7.342e22,1737400.0,AviationVec3(earthOrbit+384400000.0,0.0,0.0),AviationVec3(0.0,0.0,earthSpeed+1022.0),"earth","MOON")
        val planets=listOf(Triple("mercury","Mercury",5.5e10),Triple("venus","Venus",1.08e11),Triple("mars","Mars",2.28e11),Triple("jupiter","Jupiter",7.78e11),Triple("saturn","Saturn",1.43e12),Triple("uranus","Uranus",2.87e12),Triple("neptune","Neptune",4.5e12))
        planets.forEachIndexed { i,p ->
            val mass=when(p.first){"jupiter"->1.898e27;"saturn"->5.683e26;"neptune"->1.024e26;else->4.8e24+i*1e23}
            val radius=when(p.first){"jupiter"->69911000.0;"saturn"->58232000.0;"neptune"->24622000.0;else->3.0e6+i*2.0e5}
            bodies += CelestialBody(p.first,p.second,mass,radius,AviationVec3(p.third,0.0,0.0),AviationVec3(0.0,0.0,sqrt(6.67430e-11*sunMass/p.third)),"sun","PLANET",atmosphere=true)
        }
        val nearbyStars = listOf(
            CelestialBody("proxima-centauri","Proxima Centauri",2.446e29,107000.0,AviationVec3(4.0e16,0.0,0.0),AviationVec3(0.0,0.0,0.0),kind="STAR"),
            CelestialBody("sirius","Sirius",4.0e30,1.19e9,AviationVec3(8.1e16,1.0e15,0.0),AviationVec3(0.0,0.0,0.0),kind="STAR"),
            CelestialBody("vega","Vega",4.1e30,2.36e9,AviationVec3(-2.4e17,0.0,0.0),AviationVec3(0.0,0.0,0.0),kind="STAR")
        )
        bodies += nearbyStars
        val galaxies = listOf(
            GalaxyState("milky-way","Milky Way",AviationVec3(0.0,0.0,0.0),52000.0,100_000_000_000L,"Barred spiral"),
            GalaxyState("andromeda","Andromeda",AviationVec3(2.4e22,0.0,0.0),110000.0,1_000_000_000_000L,"Spiral"),
            GalaxyState("triangulum","Triangulum",AviationVec3(2.7e22,1.0e21,0.0),30000.0,40_000_000_000L,"Spiral"),
            GalaxyState("whirlpool","Whirlpool",AviationVec3(2.0e23,2.0e22,0.0),38000.0,100_000_000_000L,"Grand-design spiral"),
            GalaxyState("sombrero","Sombrero",AviationVec3(-5.0e23,1.0e23,0.0),25000.0,800_000_000_000L,"Lenticular")
        )
        val craft = SpacecraftState(position=AviationVec3(earthOrbit+6372000.0,0.0,0.0),velocity=AviationVec3(0.0,0.0,earthSpeed+7700.0),dockedBodyId="earth")
        return SpaceState(galaxies.map { it.name },bodies,craft,galaxies=galaxies)
    }
    fun applySpacecraftThrust(direction: AviationVec3, deltaSeconds: Double): SpacecraftState = lock.withLock {
        require(deltaSeconds in 0.01..3600.0)
        val craft=state.space.spacecraft
        if(craft.fuelKg<=0.0) return craft
        require(listOf(direction.x, direction.y, direction.z).all { it.isFinite() })
        val dir=direction.normalized(); if(dir.length()==0.0) return craft
        val velocity=craft.velocity+dir*(craft.thrustNewtons/craft.massKg*deltaSeconds)
        val fuel=(craft.fuelKg-craft.thrustNewtons*deltaSeconds/(300.0*9.80665)).coerceAtLeast(0.0)
        val updated=craft.copy(velocity=velocity,fuelKg=fuel,dockedBodyId=null)
        state=state.copy(space=state.space.copy(spacecraft=updated,revision=state.space.revision+1)); updated
    }
    fun advanceSpace(deltaSeconds: Double): SpaceState = lock.withLock {
        require(deltaSeconds in 0.01..3600.0)
        val sp = state.space
        val craft = sp.spacecraft
        val mu = 6.67430e-11
        val oldBodies = sp.bodies.associateBy { it.id }
        val movedBodies = sp.bodies.map { body ->
            val parent = body.parentId?.let { oldBodies[it] }
            if (parent == null || body.kind == "STAR") body else {
                val relative = body.position - parent.position
                val distance = relative.length().coerceAtLeast(parent.radiusMeters + body.radiusMeters + 1.0)
                val acceleration = relative.normalized() * (-mu * parent.massKg / (distance * distance))
                val nextVelocity = body.velocity + acceleration * deltaSeconds
                body.copy(position = body.position + nextVelocity * deltaSeconds, velocity = nextVelocity)
            }
        }
        val updatedCraft = if (craft.dockedBodyId != null) {
            val oldParent = oldBodies[craft.dockedBodyId]
            val newParent = movedBodies.firstOrNull { it.id == craft.dockedBodyId }
            if (oldParent != null && newParent != null) {
                val offset = craft.position - oldParent.position
                craft.copy(position = newParent.position + offset, velocity = newParent.velocity)
            } else craft
        } else {
            val gravity = movedBodies.fold(AviationVec3(0.0, 0.0, 0.0)) { total, body ->
                val delta = body.position - craft.position
                val distance = delta.length().coerceAtLeast(body.radiusMeters + 1000.0)
                total + delta.normalized() * (mu * body.massKg / (distance * distance))
            }
            val velocity = craft.velocity + gravity * deltaSeconds
            val position = craft.position + velocity * deltaSeconds
            craft.copy(position = position, velocity = velocity, missionDistanceMeters = craft.missionDistanceMeters + velocity.length() * deltaSeconds)
        }
        state = state.copy(space = sp.copy(bodies = movedBodies, spacecraft = updatedCraft, elapsedSeconds = sp.elapsedSeconds + deltaSeconds, revision = sp.revision + 1))
        state.space
    }
    fun dockSpacecraft(bodyId: String): Boolean = lock.withLock {
        val body=state.space.bodies.firstOrNull{it.id==bodyId}?:return false; val craft=state.space.spacecraft
        if(craft.position.distance(body.position)>body.radiusMeters*3.0 || craft.velocity.distance(body.velocity)>2500.0) return false
        state=state.copy(space=state.space.copy(spacecraft=craft.copy(dockedBodyId=bodyId,position=body.position+AviationVec3(0.0,body.radiusMeters+1000.0,0.0),velocity=body.velocity),revision=state.space.revision+1)); true
    }
    fun exploreCurrentBody(): Boolean = lock.withLock {
        val craft=state.space.spacecraft; val id=craft.dockedBodyId?:return false
        if(state.space.bodies.none{it.id==id}) return false
        state=state.copy(space=state.space.copy(bodies=state.space.bodies.map{if(it.id==id)it.copy(explored=true)else it},spacecraft=craft.copy(exploredBodies=craft.exploredBodies+id),revision=state.space.revision+1)); true
    }
    fun setSpacecraftPosition(position: AviationVec3,velocity: AviationVec3=AviationVec3(0.0,0.0,0.0))=lock.withLock {
        require(listOf(position.x, position.y, position.z, velocity.x, velocity.y, velocity.z).all { it.isFinite() })
        state=state.copy(space=state.space.copy(spacecraft=state.space.spacecraft.copy(position=position,velocity=velocity,dockedBodyId=null),revision=state.space.revision+1))
    }
    fun save(file: File)=lock.withLock {
        file.parentFile?.mkdirs(); val temp=File(file.parentFile,"."+file.name+".tmp"); temp.writeText(json.encodeToString(state))
        runCatching{Files.move(temp.toPath(),file.toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE)}.getOrElse{Files.move(temp.toPath(),file.toPath(),StandardCopyOption.REPLACE_EXISTING)}
    }
    fun restore(file: File)=lock.withLock {
        require(file.isFile&&file.length() in 1..(20L*1024L*1024L))
        val restored=json.decodeFromString<SimulationSuiteState>(file.readText())
        require(restored.space.bodies.map{it.id}.distinct().size==restored.space.bodies.size); state=restored
    }
}
