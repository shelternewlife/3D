package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.sqrt

@Serializable
data class CharacterBodyMeasurements(
    val bodyHeight: Float,
    val chestCircumference: Float,
    val waistCircumference: Float,
    val hipCircumference: Float,
    val shoulderWidth: Float,
    val chestLevel: Float,
    val waistLevel: Float,
    val hipLevel: Float
) {
    init {
        require(listOf(bodyHeight, chestCircumference, waistCircumference, hipCircumference, shoulderWidth).all { it.isFinite() && it > 0f })
        require(listOf(chestLevel, waistLevel, hipLevel).all { it.isFinite() })
    }
}

@Serializable
data class GarmentFitSettings(
    val circumferenceEase: Float = 0.06f,
    val chestHeightFraction: Float = 0.70f,
    val waistHeightFraction: Float = 0.54f,
    val hipHeightFraction: Float = 0.43f
) {
    init {
        require(circumferenceEase.isFinite() && circumferenceEase in 0f..0.25f)
        require(chestHeightFraction.isFinite() && chestHeightFraction in 0.55f..0.9f)
        require(waistHeightFraction.isFinite() && waistHeightFraction in 0.35f..0.75f)
        require(hipHeightFraction.isFinite() && hipHeightFraction in 0.2f..0.65f)
        require(chestHeightFraction > waistHeightFraction && waistHeightFraction > hipHeightFraction)
    }
}

@Serializable
data class GarmentFitReport(
    val characterId: String,
    val measurements: CharacterBodyMeasurements,
    val settings: GarmentFitSettings,
    val appliedShape: GarmentShape,
    val sourcePattern: GarmentPattern,
    val fittedPattern: GarmentPattern,
    val chestEase: Float,
    val waistEase: Float,
    val hipEase: Float
)

/** Measures real triangle-mesh cross sections and derives a fitted pattern from those measurements. */
object GarmentFitting {
    private data class Point2(val x: Float, val z: Float)

    fun measureCharacter(
        mesh: EditableMesh,
        characterTransform: ObjectTransform,
        settings: GarmentFitSettings = GarmentFitSettings()
    ): CharacterBodyMeasurements {
        require(mesh.vertices.size >= 3 && mesh.indices.size >= 3 && mesh.indices.size % 3 == 0 &&
            mesh.indices.all { it in mesh.vertices.indices }) {
            "Character needs a valid editable triangle mesh before measurements can be calculated."
        }
        require(mesh.vertices.all { it.x.isFinite() && it.y.isFinite() && it.z.isFinite() }) {
            "Character mesh contains non-finite vertex coordinates."
        }
        val scale = characterTransform.scale
        require(abs(scale.x) > 0.0001f && abs(scale.y) > 0.0001f && abs(scale.z) > 0.0001f) {
            "Character scale must be non-zero to measure body dimensions."
        }
        val ys = mesh.vertices.map { it.y * scale.y }
        val minY = ys.minOrNull()!!
        val maxY = ys.maxOrNull()!!
        val height = maxY - minY
        require(height > 0.05f) { "Character mesh has insufficient vertical extent for body measurements." }
        fun sample(fraction: Float): Pair<Float, List<Point2>> {
            val y = minY + height * fraction
            val points = sectionPoints(mesh, y / scale.y, scale.x, scale.z)
            val hull = convexHull(points)
            require(hull.size >= 3) {
                "Could not measure the character at " + (fraction * 100f).toInt() + "% body height. Adjust measurement levels or use a closed character mesh."
            }
            return y to hull
        }
        val chest = sample(settings.chestHeightFraction)
        val waist = sample(settings.waistHeightFraction)
        val hip = sample(settings.hipHeightFraction)
        val shoulder = sample((settings.chestHeightFraction + 0.12f).coerceAtMost(0.94f))
        return CharacterBodyMeasurements(
            bodyHeight = height,
            chestCircumference = perimeter(chest.second),
            waistCircumference = perimeter(waist.second),
            hipCircumference = perimeter(hip.second),
            shoulderWidth = shoulder.second.maxOf { it.x } - shoulder.second.minOf { it.x },
            chestLevel = chest.first,
            waistLevel = waist.first,
            hipLevel = hip.first
        )
    }

    fun fit(
        garment: GarmentPattern,
        measurements: CharacterBodyMeasurements,
        settings: GarmentFitSettings = GarmentFitSettings(),
        garmentTransform: ObjectTransform = ObjectTransform(),
        shape: GarmentShape = GarmentShape()
    ): GarmentFitReport {
        val garmentScale = sqrt(abs(garmentTransform.scale.x * garmentTransform.scale.z)).coerceAtLeast(0.0001f)
        val verticalScale = abs(garmentTransform.scale.y).coerceAtLeast(0.0001f)
        val chestTarget = (measurements.chestCircumference + settings.circumferenceEase) / garmentScale
        val waistTarget = (measurements.waistCircumference + settings.circumferenceEase) / garmentScale
        val hipTarget = (measurements.hipCircumference + settings.circumferenceEase) / garmentScale
        val targetLengthWorld = measurements.bodyHeight * when (garment.kind) {
            GarmentKind.TOP -> 0.34f
            GarmentKind.SKIRT -> 0.36f
            GarmentKind.TROUSERS -> 0.50f
        }
        val fitted = garment.copy(
            chest = (chestTarget / (1f + shape.chestFullness) - garment.ease * 2f).coerceIn(0.45f, 2.2f),
            waist = (waistTarget / (1f - shape.waistTaper) - garment.ease * 2f).coerceIn(0.4f, 2f),
            hip = (hipTarget / (1f + shape.hipFullness) - garment.ease * 2f).coerceIn(0.45f, 2.2f),
            shoulder = (measurements.shoulderWidth / garmentScale).coerceIn(0.2f, 0.8f),
            length = (targetLengthWorld / (verticalScale * shape.lengthScale)).coerceIn(0.25f, 1.5f)
        )
        return GarmentFitReport(
            characterId = "",
            measurements = measurements,
            settings = settings,
            appliedShape = shape,
            sourcePattern = garment,
            fittedPattern = fitted,
            chestEase = (fitted.chest + garment.ease * 2f) * (1f + shape.chestFullness) * garmentScale - measurements.chestCircumference,
            waistEase = (fitted.waist + garment.ease * 2f) * (1f - shape.waistTaper) * garmentScale - measurements.waistCircumference,
            hipEase = (fitted.hip + garment.ease * 2f) * (1f + shape.hipFullness) * garmentScale - measurements.hipCircumference
        )
    }

    private fun sectionPoints(mesh: EditableMesh, planeY: Float, scaleX: Float, scaleZ: Float): List<Point2> {
        val result = mutableListOf<Point2>()
        fun addPoint(x: Float, z: Float) {
            if (result.none { (it.x - x * scaleX) * (it.x - x * scaleX) + (it.z - z * scaleZ) * (it.z - z * scaleZ) < 1e-8f }) {
                result += Point2(x * scaleX, z * scaleZ)
            }
        }
        mesh.indices.chunked(3).forEach { tri ->
            val a = mesh.vertices[tri[0]]
            val b = mesh.vertices[tri[1]]
            val c = mesh.vertices[tri[2]]
            val vertices = listOf(a, b, c)
            for (edge in 0..2) {
                val start = vertices[edge]
                val end = vertices[(edge + 1) % 3]
                val da = start.y - planeY
                val db = end.y - planeY
                if (abs(da) < 1e-6f) addPoint(start.x, start.z)
                if ((da < 0f && db > 0f) || (da > 0f && db < 0f)) {
                    val t = da / (da - db)
                    addPoint(start.x + (end.x - start.x) * t, start.z + (end.z - start.z) * t)
                }
            }
        }
        return result
    }

    private fun convexHull(points: List<Point2>): List<Point2> {
        val sorted = points.distinctBy { (it.x * 100000f).toInt() to (it.z * 100000f).toInt() }
            .sortedWith(compareBy<Point2> { it.x }.thenBy { it.z })
        if (sorted.size <= 2) return sorted
        fun cross(o: Point2, a: Point2, b: Point2) =
            (a.x - o.x) * (b.z - o.z) - (a.z - o.z) * (b.x - o.x)
        val lower = mutableListOf<Point2>()
        sorted.forEach { point ->
            while (lower.size >= 2 && cross(lower[lower.size - 2], lower.last(), point) <= 0f) lower.removeAt(lower.lastIndex)
            lower += point
        }
        val upper = mutableListOf<Point2>()
        sorted.asReversed().forEach { point ->
            while (upper.size >= 2 && cross(upper[upper.size - 2], upper.last(), point) <= 0f) upper.removeAt(upper.lastIndex)
            upper += point
        }
        lower.removeAt(lower.lastIndex)
        upper.removeAt(upper.lastIndex)
        return lower + upper
    }

    private fun perimeter(points: List<Point2>): Float =
        points.indices.sumOf { index ->
            val a = points[index]
            val b = points[(index + 1) % points.size]
            sqrt((b.x - a.x) * (b.x - a.x) + (b.z - a.z) * (b.z - a.z)).toDouble()
        }.toFloat()
}
