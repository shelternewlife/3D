package com.devimpact.gamestudio.core

import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

@kotlinx.serialization.Serializable
data class FoodNutritionProfile(
    val itemId: String,
    val caloriesKcal: Float,
    val hydration: Float = 0f,
    val proteinGrams: Float = 0f,
    val carbohydrateGrams: Float = 0f,
    val fatGrams: Float = 0f,
    val freshness: Float = 1f
) {
    init {
        require(itemId.isNotBlank())
        require(listOf(caloriesKcal, hydration, proteinGrams, carbohydrateGrams, fatGrams, freshness).all { it.isFinite() })
        require(caloriesKcal > 0f && hydration >= 0f && proteinGrams >= 0f && carbohydrateGrams >= 0f && fatGrams >= 0f)
        require(freshness in 0f..1f)
    }
    val satiation: Float get() = (caloriesKcal / 7.5f + proteinGrams * 0.12f + carbohydrateGrams * 0.035f + fatGrams * 0.08f).coerceIn(1f, 100f)
}

@kotlinx.serialization.Serializable
enum class DrinkingWaterQuality { POTABLE, FILTERED, UNTREATED, CONTAMINATED }

@kotlinx.serialization.Serializable
data class WaterQualityProfile(
    val quality: DrinkingWaterQuality,
    val hydrationPerUnit: Float = 45f,
    val contamination: Float = 0f
) {
    init {
        require(hydrationPerUnit.isFinite() && hydrationPerUnit > 0f)
        require(contamination.isFinite() && contamination in 0f..100f)
    }
}

data class CharacterNavigationPlan(val waypoints: List<Float3>, val cost: Float, val reached: Boolean)

/** Grid A* for on-foot characters. It respects environment navigation regions, static colliders and scene obstacles. */
object CharacterNavigationSystem {
    private data class Cell(val x: Int, val z: Int)
    private data class Node(val cell: Cell, val score: Float)

    fun plan(scene: GameObjectScene, start: Float3, goal: Float3, step: Float = 2f, maxVisited: Int = 18000): CharacterNavigationPlan {
        require(step.isFinite() && step in 0.5f..8f && maxVisited in 100..100000)
        fun cell(p: Float3) = Cell((p.x / step).roundToInt(), (p.z / step).roundToInt())
        fun point(c: Cell) = Float3(c.x * step, start.y, c.z * step)
        val from = cell(start); val to = cell(goal)
        if (from == to) return CharacterNavigationPlan(listOf(goal), 0f, true)
        val assets = scene.environmentPhysicsAssets()
        val regions = assets.flatMap { it.navigation }
        val obstacles = scene.all().filter { obj ->
            obj.active && obj.type != GameObjectType.CHARACTER &&
                obj.collider?.let { it.enabled && !it.isTrigger } == true &&
                obj.rigidBody?.isKinematic != false
        }
        fun walkable(c: Cell): Boolean {
            if (c == from) return true
            val p = point(c)
            if (regions.isNotEmpty() && regions.none { region ->
                    region.walkable && abs(p.x - region.center.x) <= region.halfExtents.x &&
                        abs(p.z - region.center.z) <= region.halfExtents.z &&
                        abs(p.y - region.center.y) <= region.halfExtents.y + 3f
                }) return false
            if (scene.environmentCollisionAt(p, Float3(0.38f, 0.9f, 0.38f))) return false
            return obstacles.none { obj ->
                val col = obj.collider!!
                val hx = if (col.shape == ColliderShape.SPHERE) col.radius * obj.transform.scale.x else 0.5f * obj.transform.scale.x
                val hz = if (col.shape == ColliderShape.SPHERE) col.radius * obj.transform.scale.z else 0.5f * obj.transform.scale.z
                abs(p.x - obj.transform.position.x) < hx + 0.42f &&
                    abs(p.z - obj.transform.position.z) < hz + 0.42f &&
                    abs(p.y - obj.transform.position.y) < col.height * 0.5f + 1f
            }
        }
        val margin = 28
        val minX = minOf(from.x, to.x) - margin; val maxX = maxOf(from.x, to.x) + margin
        val minZ = minOf(from.z, to.z) - margin; val maxZ = maxOf(from.z, to.z) + margin
        if ((maxX - minX).toLong() * (maxZ - minZ).toLong() > 50000L || !walkable(to)) {
            return CharacterNavigationPlan(emptyList(), Float.POSITIVE_INFINITY, false)
        }
        fun heuristic(c: Cell): Float {
            val dx = abs(c.x - to.x).toFloat(); val dz = abs(c.z - to.z).toFloat()
            return maxOf(dx, dz) + 0.41421356f * minOf(dx, dz)
        }
        val open = PriorityQueue<Node>(compareBy { it.score })
        val costs = hashMapOf(from to 0f)
        val came = hashMapOf<Cell, Cell>()
        val directions = listOf(Cell(1,0),Cell(-1,0),Cell(0,1),Cell(0,-1),Cell(1,1),Cell(1,-1),Cell(-1,1),Cell(-1,-1))
        open += Node(from, heuristic(from))
        var visited = 0
        while (open.isNotEmpty() && visited++ < maxVisited) {
            val current = open.remove().cell
            if (current == to) {
                val path = mutableListOf(current)
                var cursor = current
                while (cursor != from) { cursor = came[cursor] ?: return CharacterNavigationPlan(emptyList(), Float.POSITIVE_INFINITY, false); path += cursor }
                path.reverse()
                val simplified = path.drop(1).map(::point).toMutableList()
                if (simplified.isNotEmpty()) simplified[simplified.lastIndex] = goal
                return CharacterNavigationPlan(simplified, costs[to] ?: 0f, true)
            }
            val base = costs[current] ?: continue
            for (d in directions) {
                val next = Cell(current.x + d.x, current.z + d.z)
                if (next.x !in minX..maxX || next.z !in minZ..maxZ || !walkable(next)) continue
                val diagonal = d.x != 0 && d.z != 0
                if (diagonal && (!walkable(Cell(current.x + d.x, current.z)) || !walkable(Cell(current.x, current.z + d.z)))) continue
                val regionCost = regions.filter { it.walkable && abs(point(next).x-it.center.x)<=it.halfExtents.x && abs(point(next).z-it.center.z)<=it.halfExtents.z }
                    .minOfOrNull { it.traversalCost } ?: 1f
                val nextCost = base + (if (diagonal) 1.41421356f else 1f) * regionCost
                if (nextCost < (costs[next] ?: Float.POSITIVE_INFINITY)) {
                    costs[next] = nextCost; came[next] = current; open += Node(next, nextCost + heuristic(next))
                }
            }
        }
        return CharacterNavigationPlan(emptyList(), Float.POSITIVE_INFINITY, false)
    }
}
