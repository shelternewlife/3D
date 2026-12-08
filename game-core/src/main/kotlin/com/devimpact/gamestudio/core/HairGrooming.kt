package com.devimpact.gamestudio.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Guide-based procedural hair grooming. Guides are editable spline-like control paths;
 * grooming operations modify guide directions/length before real tapered tube geometry
 * is generated for the hair-strands glTF primitive.
 */
data class HairGroomGuide(
    val rootX: Float,
    val rootY: Float,
    val rootZ: Float,
    val flowX: Float,
    val flowY: Float,
    val flowZ: Float,
    val length: Float,
    val curl: Float = 0f
) {
    init {
        require(listOf(rootX, rootY, rootZ, flowX, flowY, flowZ, length, curl).all { it.isFinite() })
        require(length in 0.005f..1.5f && curl in 0f..1f)
    }
}

data class HairGroomSettings(
    val density: Int = 220,
    val length: Float = 0.16f,
    val strandRadius: Float = 0.0028f,
    val curl: Float = 0.08f,
    val clump: Float = 0.18f,
    val flowX: Float = 0f,
    val flowY: Float = 0.12f,
    val flowZ: Float = 1f,
    val seed: Int = 31
) {
    init {
        require(density in 24..1800)
        require(length.isFinite() && length in 0.02f..1.2f)
        require(strandRadius.isFinite() && strandRadius in 0.0005f..0.012f)
        require(curl.isFinite() && curl in 0f..1f)
        require(clump.isFinite() && clump in 0f..1f)
        require(listOf(flowX, flowY, flowZ).all { it.isFinite() })
        require(sqrt(flowX * flowX + flowY * flowY + flowZ * flowZ) > 0.0001f)
    }
}

enum class HairGroomBrush { COMB, LIFT, FLATTEN, CURL, LENGTHEN, SHORTEN }

/** Immutable grooming operations; returned guides are the actual inputs to strand generation. */
object HairGrooming {
    fun createGuides(style: CharacterHairStyle, settings: HairGroomSettings = HairGroomSettings()): List<HairGroomGuide> {
        val goldenAngle = PI * (3.0 - sqrt(5.0))
        val flowLength = sqrt(settings.flowX * settings.flowX + settings.flowY * settings.flowY + settings.flowZ * settings.flowZ)
        val fx = settings.flowX / flowLength
        val fy = settings.flowY / flowLength
        val fz = settings.flowZ / flowLength
        return List(settings.density) { index ->
            val y = 1.0 - 2.0 * (index + 0.5) / settings.density
            val radial = sqrt((1.0 - y * y).coerceAtLeast(0.0))
            val angle = goldenAngle * index
            val x = cos(angle) * radial
            val z = sin(angle) * radial
            // Restrict the scalp to the upper hemisphere and upper temples; front is -Z.
            val sx = (x * 0.132).toFloat()
            val sy = (1.64 + 0.164 * y.coerceAtLeast(-0.15)).toFloat()
            val sz = (z * 0.124).toFloat()
            val sideFlow = (sx / 0.14f).coerceIn(-1f, 1f)
            val styleFlow = when (style) {
                CharacterHairStyle.SHORT -> 0.78f
                CharacterHairStyle.LONG -> 0.95f
                CharacterHairStyle.CURLY -> 0.35f
                CharacterHairStyle.PONYTAIL -> 1.0f
                CharacterHairStyle.BUZZ -> 0.2f
            }
            val styleLength = when (style) {
                CharacterHairStyle.SHORT -> 0.58f
                CharacterHairStyle.LONG -> 2.8f
                CharacterHairStyle.CURLY -> 0.82f
                CharacterHairStyle.PONYTAIL -> 2.2f
                CharacterHairStyle.BUZZ -> 0.22f
            }
            HairGroomGuide(
                sx, sy, sz,
                (fx * styleFlow + sideFlow * 0.12f),
                (fy + 0.35f * y.toFloat()).coerceIn(-0.4f, 1f),
                (fz * styleFlow + 0.55f),
                (settings.length * styleLength * (0.78f + 0.22f * ((index * 37 + settings.seed) % 19) / 18f)).coerceIn(0.02f, 1.2f),
                if (style == CharacterHairStyle.CURLY) maxOf(settings.curl, 0.55f) else settings.curl
            )
        }
    }

    fun applyBrush(
        guides: List<HairGroomGuide>,
        center: Vec3,
        radius: Float,
        strength: Float,
        brush: HairGroomBrush,
        direction: Vec3 = Vec3(0f, 0f, 1f)
    ): List<HairGroomGuide> {
        require(radius.isFinite() && radius > 0f && strength.isFinite() && strength in 0f..1f)
        return guides.map { guide ->
            val dx = guide.rootX - center.x
            val dy = guide.rootY - center.y
            val dz = guide.rootZ - center.z
            val distance = sqrt(dx * dx + dy * dy + dz * dz)
            if (distance >= radius) guide else {
                val falloff = (1f - distance / radius) * strength
                when (brush) {
                    HairGroomBrush.COMB -> guide.copy(
                        flowX = guide.flowX + direction.x * falloff,
                        flowY = guide.flowY + direction.y * falloff,
                        flowZ = guide.flowZ + direction.z * falloff
                    )
                    HairGroomBrush.LIFT -> guide.copy(flowY = guide.flowY + falloff)
                    HairGroomBrush.FLATTEN -> guide.copy(flowY = guide.flowY - falloff)
                    HairGroomBrush.CURL -> guide.copy(curl = (guide.curl + falloff).coerceIn(0f, 1f))
                    HairGroomBrush.LENGTHEN -> guide.copy(length = (guide.length * (1f + falloff)).coerceAtMost(1.2f))
                    HairGroomBrush.SHORTEN -> guide.copy(length = (guide.length * (1f - falloff * 0.8f)).coerceAtLeast(0.005f))
                }
            }
        }
    }

    fun generatePrimitive(
        guides: List<HairGroomGuide>,
        settings: HairGroomSettings = HairGroomSettings(),
        headScale: Float = 1f
    ): GltfPrimitive {
        require(headScale.isFinite() && headScale > 0f)
        val vertices = mutableListOf<GltfVertex>()
        val indices = mutableListOf<Int>()
        val sides = 4
        val sections = 6
        guides.forEachIndexed { guideIndex, guide ->
            val flowMagnitude = sqrt(guide.flowX * guide.flowX + guide.flowY * guide.flowY + guide.flowZ * guide.flowZ).coerceAtLeast(0.0001f)
            val fx = guide.flowX / flowMagnitude
            val fy = guide.flowY / flowMagnitude
            val fz = guide.flowZ / flowMagnitude
            val base = vertices.size
            for (section in 0..sections) {
                val t = section.toFloat() / sections
                val curlPhase = t * (PI * 2.0 * (1.0 + guide.curl * 2.5)).toFloat() + guideIndex * 0.37f
                val curlOffset = guide.curl * guide.length * t * 0.16f
                val px = (guide.rootX + fx * guide.length * t + cos(curlPhase) * curlOffset) * headScale
                val py = (guide.rootY + fy * guide.length * t + sin(curlPhase) * curlOffset) * headScale
                val pz = (guide.rootZ + fz * guide.length * t) * headScale
                val tangent = Vec3(fx, fy + guide.curl * cos(curlPhase) * 0.2f, fz)
                val tangentLength = sqrt(tangent.x * tangent.x + tangent.y * tangent.y + tangent.z * tangent.z).coerceAtLeast(0.0001f)
                val tx = tangent.x / tangentLength
                val ty = tangent.y / tangentLength
                val tz = tangent.z / tangentLength
                val refX = if (kotlin.math.abs(ty) > 0.92f) 1f else 0f
                val refY = if (kotlin.math.abs(ty) > 0.92f) 0f else 1f
                val rx = refY * tz
                val ry = -refX * tz + 0f
                val rz = refX * ty - refY * tx
                val rLength = sqrt(rx * rx + ry * ry + rz * rz).coerceAtLeast(0.0001f)
                val ux = rx / rLength
                val uy = ry / rLength
                val uz = rz / rLength
                val vx = ty * uz - tz * uy
                val vy = tz * ux - tx * uz
                val vz = tx * uy - ty * ux
                val taper = (1f - t * 0.88f)
                val radius = settings.strandRadius * taper * headScale
                for (side in 0 until sides) {
                    val angle = side * 2.0 * PI / sides
                    val ca = cos(angle).toFloat()
                    val sa = sin(angle).toFloat()
                    val nx = ux * ca + vx * sa
                    val ny = uy * ca + vy * sa
                    val nz = uz * ca + vz * sa
                    vertices += GltfVertex(
                        Vec3(px + nx * radius, py + ny * radius, pz + nz * radius),
                        Vec3(nx, ny, nz),
                        (side.toFloat() / sides) to t
                    )
                }
            }
            for (section in 0 until sections) for (side in 0 until sides) {
                val a = base + section * sides + side
                val b = base + section * sides + (side + 1) % sides
                val c = a + sides
                val d = base + (section + 1) * sides + (side + 1) % sides
                indices += listOf(a, c, b, b, c, d)
            }
        }
        return GltfPrimitive(
            name = "hair-strands",
            vertices = vertices,
            indices = indices.toIntArray(),
            material = GltfMaterial("hair-strands", Vec3(0.025f, 0.018f, 0.014f), roughness = 0.82f)
        )
    }
}
