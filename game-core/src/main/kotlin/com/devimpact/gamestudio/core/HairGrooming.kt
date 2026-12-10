package com.devimpact.gamestudio.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlinx.serialization.Serializable

/**
 * Guide-based procedural hair grooming. Guides are editable spline-like control paths;
 * grooming operations modify guide directions/length before real tapered tube geometry
 * is generated for the hair-strands glTF primitive.
 */
@Serializable
data class HairGroomGuide(
    val rootX: Float,
    val rootY: Float,
    val rootZ: Float,
    val flowX: Float,
    val flowY: Float,
    val flowZ: Float,
    val length: Float,
    val curl: Float = 0f,
    val id: String = java.util.UUID.randomUUID().toString()
) {
    init {
        require(id.isNotBlank())
        require(listOf(rootX, rootY, rootZ, flowX, flowY, flowZ, length, curl).all { it.isFinite() })
        require(length in 0.005f..1.5f && curl in 0f..1f)
    }
}

@Serializable
data class HairGroomSettings(
    val density: Int = 220,
    val length: Float = 0.16f,
    val strandRadius: Float = 0.0028f,
    val curl: Float = 0.08f,
    val clump: Float = 0.18f,
    val flowX: Float = 0f,
    val flowY: Float = 0.12f,
    val flowZ: Float = 1f,
    val colorR: Float = 0.075f,
    val colorG: Float = 0.032f,
    val colorB: Float = 0.018f,
    val roughness: Float = 0.42f,
    val seed: Int = 31
) {
    init {
        require(density in 24..1800)
        require(length.isFinite() && length in 0.02f..1.2f)
        require(strandRadius.isFinite() && strandRadius in 0.0005f..0.012f)
        require(curl.isFinite() && curl in 0f..1f)
        require(clump.isFinite() && clump in 0f..1f)
        require(listOf(flowX, flowY, flowZ).all { it.isFinite() })
        require(listOf(colorR,colorG,colorB).all { it.isFinite() && it in 0f..1f })
        require(roughness.isFinite() && roughness in 0.05f..1f)
        require(sqrt(flowX * flowX + flowY * flowY + flowZ * flowZ) > 0.0001f)
    }
}

@Serializable
enum class HairGroomBrush { COMB, LIFT, FLATTEN, CURL, LENGTHEN, SHORTEN }


@Serializable
data class HairGroomComponent(
    val settings: HairGroomSettings = HairGroomSettings(),
    val guides: List<HairGroomGuide> = emptyList(),
    val selectedGuideIds: Set<String> = emptySet(),
    val visible: Boolean = true
) {
    init {
        require(guides.map { it.id }.toSet().size == guides.size) { "Hair strand IDs must be unique." }
        require(selectedGuideIds.all { id -> guides.any { it.id == id } }) { "Selected hair strand does not exist." }
    }
}

/** Editing operations work on persistent guide data, not on a disposable preview mesh. */
/** Immutable grooming operations; returned guides are the actual inputs to strand generation. */
object HairGrooming {



    fun setDensity(component: HairGroomComponent, style: CharacterHairStyle, density: Int): HairGroomComponent {
        require(density in 24..1800)
        val updatedSettings = component.settings.copy(density = density)
        val regenerated = createGuides(style, updatedSettings)
        return component.copy(settings = updatedSettings, guides = regenerated, selectedGuideIds = emptySet())
    }

    fun setFlowDirection(component: HairGroomComponent, direction: Vec3): HairGroomComponent {
        require(listOf(direction.x, direction.y, direction.z).all { it.isFinite() })
        val magnitude = sqrt(direction.x*direction.x + direction.y*direction.y + direction.z*direction.z)
        require(magnitude > 0.0001f) { "Hair flow direction cannot be zero." }
        val x = direction.x/magnitude; val y = direction.y/magnitude; val z = direction.z/magnitude
        val settings = component.settings.copy(flowX=x, flowY=y, flowZ=z)
        return component.copy(settings=settings, guides=component.guides.map { it.copy(flowX=x, flowY=y, flowZ=z) })
    }

    fun combGuides(component: HairGroomComponent, center: Vec3, radius: Float, direction: Vec3, strength: Float): HairGroomComponent {
        require(radius.isFinite() && radius > 0f && strength.isFinite() && strength in 0f..1f)
        require(listOf(center.x,center.y,center.z,direction.x,direction.y,direction.z).all { it.isFinite() })
        val magnitude=sqrt(direction.x*direction.x+direction.y*direction.y+direction.z*direction.z)
        require(magnitude > 0.0001f)
        val dx=direction.x/magnitude; val dy=direction.y/magnitude; val dz=direction.z/magnitude
        val guides=component.guides.map { guide ->
            val ox=guide.rootX-center.x; val oy=guide.rootY-center.y; val oz=guide.rootZ-center.z
            val distance=sqrt(ox*ox+oy*oy+oz*oz)
            if(distance >= radius) guide else {
                val amount=(1f-distance/radius)*strength
                val x=guide.flowX*(1f-amount)+dx*amount
                val y=guide.flowY*(1f-amount)+dy*amount
                val z=guide.flowZ*(1f-amount)+dz*amount
                val n=sqrt(x*x+y*y+z*z).coerceAtLeast(0.0001f)
                guide.copy(flowX=x/n,flowY=y/n,flowZ=z/n)
            }
        }
        return component.copy(guides=guides)
    }

    fun selectGuides(component: HairGroomComponent, ids: Set<String>): HairGroomComponent {
        require(ids.all { id -> component.guides.any { it.id == id } }) { "Unknown hair strand ID." }
        return component.copy(selectedGuideIds = ids)
    }

    fun moveGuideRoot(component: HairGroomComponent, id: String, delta: Vec3): HairGroomComponent {
        require(listOf(delta.x, delta.y, delta.z).all { it.isFinite() })
        return component.replaceGuide(id) { it.copy(rootX = it.rootX + delta.x, rootY = it.rootY + delta.y, rootZ = it.rootZ + delta.z) }
    }

    fun setGuideDirection(component: HairGroomComponent, id: String, direction: Vec3): HairGroomComponent {
        require(listOf(direction.x, direction.y, direction.z).all { it.isFinite() })
        require(sqrt(direction.x * direction.x + direction.y * direction.y + direction.z * direction.z) > 0.0001f)
        return component.replaceGuide(id) { it.copy(flowX = direction.x, flowY = direction.y, flowZ = direction.z) }
    }

    fun setGuideLength(component: HairGroomComponent, id: String, length: Float): HairGroomComponent {
        require(length.isFinite() && length in 0.005f..1.5f)
        return component.replaceGuide(id) { it.copy(length = length) }
    }

    fun setGuideCurl(component: HairGroomComponent, id: String, curl: Float): HairGroomComponent {
        require(curl.isFinite() && curl in 0f..1f)
        return component.replaceGuide(id) { it.copy(curl = curl) }
    }

    fun deleteGuides(component: HairGroomComponent, ids: Set<String>): HairGroomComponent {
        require(ids.all { id -> component.guides.any { it.id == id } }) { "Unknown hair strand ID." }
        return component.copy(guides = component.guides.filterNot { it.id in ids }, selectedGuideIds = component.selectedGuideIds - ids)
    }

    fun duplicateGuides(component: HairGroomComponent, ids: Set<String>, offset: Vec3 = Vec3(0.003f, 0f, 0f)): HairGroomComponent {
        require(ids.all { id -> component.guides.any { it.id == id } }) { "Unknown hair strand ID." }
        require(listOf(offset.x, offset.y, offset.z).all { it.isFinite() })
        val copies = component.guides.filter { it.id in ids }.map {
            it.copy(rootX = it.rootX + offset.x, rootY = it.rootY + offset.y, rootZ = it.rootZ + offset.z, id = java.util.UUID.randomUUID().toString())
        }
        return component.copy(guides = component.guides + copies, selectedGuideIds = copies.map { it.id }.toSet())
    }

    fun cutGuides(component: HairGroomComponent, ids: Set<String>, fraction: Float): HairGroomComponent {
        require(fraction.isFinite() && fraction in 0.05f..0.95f)
        require(ids.all { id -> component.guides.any { it.id == id } }) { "Unknown hair strand ID." }
        return component.copy(guides = component.guides.map { if (it.id in ids) it.copy(length = (it.length * fraction).coerceAtLeast(0.005f)) else it })
    }

    fun rebuild(component: HairGroomComponent, headScale: Float = 1f): GltfPrimitive =
        generatePrimitive(component.guides, component.settings, headScale)

    private fun HairGroomComponent.replaceGuide(id: String, transform: (HairGroomGuide) -> HairGroomGuide): HairGroomComponent {
        require(guides.any { it.id == id }) { "Hair strand does not exist: $id" }
        return copy(guides = guides.map { if (it.id == id) transform(it) else it })
    }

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
        headScale: Float = 1f,
        dynamicPaths: Map<String, List<Vec3>> = emptyMap()
    ): GltfPrimitive {
        require(headScale.isFinite() && headScale > 0f)
        val vertices = mutableListOf<GltfVertex>()
        val indices = mutableListOf<Int>()
        val sides = 6
        val sections = 8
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
                val path = dynamicPaths[guide.id]
                val pathPosition = if (path != null && path.size >= 2) {
                    val pathIndex = (t * (path.size - 1)).toInt().coerceIn(0, path.size - 2)
                    val localT = t * (path.size - 1) - pathIndex
                    val a = path[pathIndex]; val b = path[pathIndex + 1]
                    Vec3(a.x + (b.x-a.x)*localT, a.y + (b.y-a.y)*localT, a.z + (b.z-a.z)*localT)
                } else Vec3(guide.rootX + fx*guide.length*t + cos(curlPhase)*curlOffset, guide.rootY + fy*guide.length*t + sin(curlPhase)*curlOffset, guide.rootZ + fz*guide.length*t)
                val pathTangent = if (path != null && path.size >= 2) {
                    val pathIndex = (t * (path.size - 1)).toInt().coerceIn(0, path.size - 2)
                    val a=path[pathIndex]; val b=path[pathIndex+1]
                    Vec3(b.x-a.x,b.y-a.y,b.z-a.z)
                } else Vec3(fx,fy+guide.curl*cos(curlPhase)*0.2f,fz)
                val px = pathPosition.x * headScale
                val py = pathPosition.y * headScale
                val pz = pathPosition.z * headScale
                val tangent = pathTangent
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
                val taper = (1f - t * 0.96f)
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
            material = GltfMaterial("hair-strands", Vec3(settings.colorR,settings.colorG,settings.colorB), metallic = 0f, roughness = settings.roughness),
            meshIndex = 0
        )
    }
}
