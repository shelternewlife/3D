package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import java.util.PriorityQueue
import kotlin.math.*

@Serializable
data class VehicleNavigationComponent(
    val enabled: Boolean = false,
    val destinations: List<Float3> = emptyList(),
    val destinationIndex: Int = 0,
    val targetSpeed: Float = 8f,
    val waypointRadius: Float = 2.5f,
    val route: List<Float3> = emptyList(),
    val routeIndex: Int = 0,
    val status: String = "IDLE",
    val obstacleDetected: Boolean = false,
    val obstacleDistance: Float = 99999f,
    val stuckSeconds: Float = 0f,
    val replanCooldown: Float = 0f
) {
    init {
        require(destinations.size <= 128 && route.size <= 4096)
        require(destinationIndex in 0..destinations.size && routeIndex in 0..route.size)
        require(targetSpeed.isFinite() && targetSpeed in 0.5f..250f)
        require(waypointRadius.isFinite() && waypointRadius in 0.5f..30f)
        require(stuckSeconds.isFinite() && stuckSeconds >= 0f)
        require(replanCooldown.isFinite() && replanCooldown >= 0f)
    }
}

/**
 * Deterministic waypoint navigation and local obstacle-aware route planning.
 * Ground vehicles use an 8-connected A* grid; aircraft and watercraft follow
 * world-space waypoints with heading/speed control.
 */
object VehicleNavigationSystem {
    private data class Cell(val x: Int, val z: Int)
    private data class OpenNode(val cell: Cell, val score: Float)

    fun start(scene: GameObjectScene, rootId: String, destinations: List<Float3>, targetSpeed: Float = 8f, waypointRadius: Float = 2.5f) {
        require(destinations.isNotEmpty() && destinations.size <= 128) { "Autopilot requires between 1 and 128 destination points." }
        require(destinations.all { point -> listOf(point.x, point.y, point.z).all { it.isFinite() } })
        val root = scene.find(rootId) ?: error("Vehicle root not found.")
        val vehicle = root.vehicle ?: error("GameObject is not a vehicle.")
        require(vehicle.mobility != VehicleMobility.RAIL && vehicle.mobility != VehicleMobility.SPACE) {
            "Rail vehicles use RailwaySystem routes; space vehicles require orbital navigation."
        }
        val navigation = VehicleNavigationComponent(
            enabled = true,
            destinations = destinations,
            targetSpeed = targetSpeed.coerceIn(0.5f, 250f),
            waypointRadius = waypointRadius.coerceIn(0.5f, 30f),
            status = "PLANNING"
        )
        root.vehicle = vehicle.copy(navigation = navigation, input = VehicleInput())
    }

    fun stop(scene: GameObjectScene, rootId: String) {
        val root = scene.find(rootId) ?: error("Vehicle root not found.")
        val vehicle = root.vehicle ?: error("GameObject is not a vehicle.")
        val nav = vehicle.navigation ?: VehicleNavigationComponent()
        root.vehicle = vehicle.copy(
            navigation = nav.copy(enabled = false, status = "MANUAL", obstacleDetected = false),
            input = VehicleInput(brake = 1f)
        )
    }

    fun advance(scene: GameObjectScene, rootId: String, deltaSeconds: Float): VehicleInput {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..0.25f)
        val root = scene.find(rootId) ?: error("Vehicle root not found.")
        val vehicle = root.vehicle ?: error("GameObject is not a vehicle.")
        val nav = vehicle.navigation ?: return vehicle.input
        if (!nav.enabled || deltaSeconds == 0f) return VehicleInput(brake = if (nav.status == "ARRIVED" || nav.status == "BLOCKED") 1f else 0f)

        var destinationIndex = nav.destinationIndex.coerceAtMost(nav.destinations.size - 1)
        var route = nav.route
        var routeIndex = nav.routeIndex
        var status = nav.status
        var cooldown = (nav.replanCooldown - deltaSeconds).coerceAtLeast(0f)
        var stuck = nav.stuckSeconds
        val position = root.transform.position
        var target = route.getOrNull(routeIndex)

        if (target == null && status == "BLOCKED" && cooldown > 0f) {
            root.vehicle = vehicle.copy(
                navigation = nav.copy(replanCooldown = cooldown, stuckSeconds = stuck),
                input = VehicleInput(brake = 1f)
            )
            return VehicleInput(brake = 1f)
        }
        if (target == null || status == "PLANNING" || (stuck > 2.0f && cooldown <= 0f)) {
            val destination = nav.destinations[destinationIndex]
            route = if (vehicle.mobility in setOf(VehicleMobility.ROAD, VehicleMobility.BOARD, VehicleMobility.HOVER)) {
                planGroundRoute(scene, rootId, position, destination)
            } else listOf(destination)
            routeIndex = 0
            cooldown = 1.5f
            status = if (route.isEmpty()) "BLOCKED" else "FOLLOWING"
            stuck = 0f
            target = route.firstOrNull()
        }

        if (target == null) {
            root.vehicle = vehicle.copy(navigation = nav.copy(
                enabled = false, status = status, route = route, routeIndex = routeIndex,
                destinationIndex = destinationIndex, replanCooldown = cooldown, stuckSeconds = stuck
            ), input = VehicleInput(brake = 1f))
            return VehicleInput(brake = 1f)
        }

        var distance = distanceXZ(position, target)
        while (distance <= min(nav.waypointRadius, 0.8f) && routeIndex < route.lastIndex) {
            routeIndex++
            target = route[routeIndex]
            distance = distanceXZ(position, target)
        }
        if (distance <= nav.waypointRadius && routeIndex >= route.lastIndex) {
            if (destinationIndex < nav.destinations.lastIndex) {
                destinationIndex++
                route = emptyList()
                routeIndex = 0
                status = "PLANNING"
                target = nav.destinations[destinationIndex]
            } else {
                root.vehicle = vehicle.copy(
                    navigation = nav.copy(enabled = false, destinationIndex = nav.destinations.size,
                        route = route, routeIndex = route.size, status = "ARRIVED",
                        obstacleDetected = false, stuckSeconds = 0f, replanCooldown = cooldown),
                    input = VehicleInput(brake = 1f)
                )
                return VehicleInput(brake = 1f)
            }
        }

        val dx = target.x - position.x
        val dz = target.z - position.z
        val desiredHeading = Math.toDegrees(atan2(dx.toDouble(), dz.toDouble())).toFloat()
        val headingError = wrapDegrees(desiredHeading - vehicle.state.headingDegrees)
        val steering = (headingError / 38f).coerceIn(-1f, 1f)
        val currentSpeed = abs(vehicle.state.speed)
        val speedTarget = min(nav.targetSpeed, sqrt((distance.coerceAtLeast(0.5f) * 2.8f * vehicle.braking).coerceAtLeast(0f)))
        val throttle = ((speedTarget - currentSpeed) / max(2f, vehicle.acceleration * 1.5f)).coerceIn(0f, 1f)
        val obstacleDistance = detectObstacle(scene, rootId, position, vehicle.state.headingDegrees, vehicle)
        val obstacle = obstacleDistance < max(3f, currentSpeed * 0.9f)
        var command = VehicleInput(throttle = throttle, steering = steering)
        if (obstacle && vehicle.mobility in setOf(VehicleMobility.ROAD, VehicleMobility.BOARD, VehicleMobility.HOVER)) {
            // Replan around static scene geometry instead of blindly steering into it.
            val alternate = planGroundRoute(scene, rootId, position, nav.destinations[destinationIndex])
            if (alternate.isNotEmpty() && alternate != route) {
                route = alternate
                routeIndex = 0
                target = route.first()
                status = "REROUTING"
                cooldown = 1.5f
                val ndx = target.x - position.x
                val ndz = target.z - position.z
                val nextHeading = Math.toDegrees(atan2(ndx.toDouble(), ndz.toDouble())).toFloat()
                command = VehicleInput(
                    throttle = if (obstacleDistance < 2.5f) 0f else throttle * 0.45f,
                    steering = (wrapDegrees(nextHeading - vehicle.state.headingDegrees) / 38f).coerceIn(-1f, 1f),
                    brake = if (obstacleDistance < 2.5f) 1f else 0f
                )
            } else {
                command = VehicleInput(brake = 1f)
                status = "BLOCKED"
                cooldown = 1.5f
            }
        } else if (obstacle) {
            // Aircraft and watercraft do not use the ground A* grid; fail safe by braking until clear.
            command = VehicleInput(brake = 1f)
            status = "BLOCKED"
            cooldown = 1.5f
        } else if (status == "REROUTING" || status == "BLOCKED") status = "FOLLOWING"

        val progress = distanceXZ(position, nav.destinations[destinationIndex])
        stuck = if (currentSpeed < 0.25f && progress > nav.waypointRadius * 2f && throttle > 0.2f) stuck + deltaSeconds else 0f
        root.vehicle = vehicle.copy(
            navigation = nav.copy(
                destinationIndex = destinationIndex, route = route, routeIndex = routeIndex,
                status = status, obstacleDetected = obstacle,
                obstacleDistance = obstacleDistance, stuckSeconds = stuck, replanCooldown = cooldown
            ),
            input = command
        )
        return command
    }

    private fun planGroundRoute(scene: GameObjectScene, rootId: String, start: Float3, goal: Float3): List<Float3> {
        val vehicle = scene.find(rootId)?.vehicle ?: return emptyList()
        val spec = VehicleCatalog.spec(vehicle.kind)
        val cellSize = 2.5f
        fun cell(p: Float3) = Cell(kotlin.math.round(p.x / cellSize).toInt(), kotlin.math.round(p.z / cellSize).toInt())
        val startCell = cell(start)
        val goalCell = cell(goal)
        if (startCell == goalCell) return listOf(goal)
        val margin = 18
        val minX = min(startCell.x, goalCell.x) - margin
        val maxX = max(startCell.x, goalCell.x) + margin
        val minZ = min(startCell.z, goalCell.z) - margin
        val maxZ = max(startCell.z, goalCell.z) + margin
        if ((maxX - minX).toLong() * (maxZ - minZ).toLong() > 18000L) return emptyList()
        val half = Float3(spec.width * 0.48f, spec.height * 0.45f, spec.length * 0.48f)
        val obstacles = scene.all().filter { obj ->
            obj.id != rootId && obj.parentId != rootId && obj.vehiclePart == null &&
                obj.active && obj.collider?.let { it.enabled && !it.isTrigger } == true &&
                obj.rigidBody?.isKinematic != false
        }
        fun blocked(c: Cell): Boolean {
            if (c == startCell) return false
            val x = c.x * cellSize
            val z = c.z * cellSize
            if (scene.environmentCollisionAt(Float3(x, start.y, z), half)) return true
            return obstacles.any { obj ->
                val collider = obj.collider!!
                val hx = if (collider.shape == ColliderShape.SPHERE) collider.radius * obj.transform.scale.x else 0.5f * obj.transform.scale.x
                val hz = if (collider.shape == ColliderShape.SPHERE) collider.radius * obj.transform.scale.z else 0.5f * obj.transform.scale.z
                abs(x - obj.transform.position.x) < half.x + hx &&
                    abs(z - obj.transform.position.z) < half.z + hz &&
                    abs(start.y - obj.transform.position.y) < half.y + collider.height * 0.5f
            }
        }
        if (blocked(goalCell)) return emptyList()
        val open = PriorityQueue<OpenNode>(compareBy { it.score })
        val cameFrom = hashMapOf<Cell, Cell>()
        val cost = hashMapOf(startCell to 0f)
        fun heuristic(a: Cell): Float {
            val dx = abs(a.x - goalCell.x).toFloat()
            val dz = abs(a.z - goalCell.z).toFloat()
            return max(dx, dz) + 0.41421356f * min(dx, dz)
        }
        open += OpenNode(startCell, heuristic(startCell))
        val directions = listOf(
            Cell(1,0), Cell(-1,0), Cell(0,1), Cell(0,-1),
            Cell(1,1), Cell(1,-1), Cell(-1,1), Cell(-1,-1)
        )
        var visited = 0
        while (open.isNotEmpty() && visited++ < 12000) {
            val current = open.remove().cell
            if (current == goalCell) {
                val cells = mutableListOf(current)
                var cursor = current
                while (cursor != startCell) {
                    cursor = cameFrom[cursor] ?: return emptyList()
                    cells += cursor
                }
                cells.reverse()
                return cells.drop(1).map { Float3(it.x * cellSize, goal.y, it.z * cellSize) } + goal
            }
            val baseCost = cost[current] ?: continue
            for (direction in directions) {
                val next = Cell(current.x + direction.x, current.z + direction.z)
                if (next.x !in minX..maxX || next.z !in minZ..maxZ || blocked(next)) continue
                val diagonal = direction.x != 0 && direction.z != 0
                if (diagonal && (blocked(Cell(current.x + direction.x, current.z)) || blocked(Cell(current.x, current.z + direction.z)))) continue
                val nextCost = baseCost + if (diagonal) 1.41421356f else 1f
                if (nextCost < (cost[next] ?: Float.POSITIVE_INFINITY)) {
                    cost[next] = nextCost
                    cameFrom[next] = current
                    open += OpenNode(next, nextCost + heuristic(next))
                }
            }
        }
        return emptyList()
    }

    private fun detectObstacle(scene: GameObjectScene, rootId: String, position: Float3, heading: Float, vehicle: VehicleComponent): Float {
        val spec = VehicleCatalog.spec(vehicle.kind)
        val angle = Math.toRadians(heading.toDouble())
        val forwardX = sin(angle).toFloat()
        val forwardZ = cos(angle).toFloat()
        val maxDistance = max(8f, abs(vehicle.state.speed) * 1.8f + 3f)
        val obstacles = scene.all().filter { obj ->
            obj.id != rootId && obj.parentId != rootId && obj.vehiclePart == null &&
                obj.active && obj.collider?.let { it.enabled && !it.isTrigger } == true &&
                obj.rigidBody?.isKinematic != false
        }
        return obstacles.mapNotNull { obj ->
            val dx = obj.transform.position.x - position.x
            val dz = obj.transform.position.z - position.z
            val forward = dx * forwardX + dz * forwardZ
            val lateral = abs(dx * forwardZ - dz * forwardX)
            val collider = obj.collider!!
            val radius = if (collider.shape == ColliderShape.SPHERE) collider.radius else max(collider.radius, 0.5f)
            val clearance = forward - radius - spec.length * 0.5f
            if (forward > 0f && forward < maxDistance && lateral < radius + spec.width * 0.65f &&
                abs(obj.transform.position.y - position.y) < spec.height + collider.height) clearance.coerceAtLeast(0f) else null
        }.minOrNull() ?: 99999f
    }

    private fun distanceXZ(a: Float3, b: Float3) = hypot(a.x - b.x, a.z - b.z)
    private fun wrapDegrees(value: Float): Float = ((value + 540f) % 360f) - 180f
}
