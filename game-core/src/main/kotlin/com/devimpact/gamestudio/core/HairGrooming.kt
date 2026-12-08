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
        require(selectedGuideIds.all { id -> guides.any { it.id == id } }) { "Selected hair strand does not exist." }\n        require(curves.map { it.id }.toSet().size == curves.size) { "Hair curve IDs must be unique." }\n        require(selectedCurveIds.all { id -> curves.any { it.id == id } }) { "Selected hair curve does not exist." }
    }
}

/** Editing operations work on persistent guide data, not on a disposable preview mesh. */
/** Immutable grooming operations; returned guides are the actual inputs to strand generation. */
object HairGrooming {


    fun createCurve(points: List<Vec3>, radius: Float = 0.0028f, resolution: Int = 16): HairCurve =
        HairCurve(controlPoints = points.map { HairCurvePoint.from(it) }, radius = radius, resolution = resolution)

    fun addCurve(component: HairGroomComponent, curve: HairCurve): HairGroomComponent {
        require(component.curves.none { it.id == curve.id }) { "Hair curve ID already exists." }
        return component.copy(curves = component.curves + curve, selectedCurveIds = setOf(curve.id))
    }

    fun selectCurves(component: HairGroomComponent, ids: Set<String>): HairGroomComponent {
        require(ids.all { id -> component.curves.any { it.id == id } }) { "Unknown hair curve ID." }
        return component.copy(selectedCurveIds = ids)
    }

    fun moveCurvePoint(component: HairGroomComponent, curveId: String, pointIndex: Int, position: Vec3): HairGroomComponent {
        require(listOf(position.x, position.y, position.z).all { it.isFinite() })
        return component.updateCurve(curveId) { curve ->
            require(pointIndex in curve.controlPoints.indices)
            curve.copy(controlPoints = curve.controlPoints.mapIndexed { index, point ->
                if (index == pointIndex) HairCurvePoint.from(position) else point
            })
        }
    }

    fun insertCurvePoint(component: HairGroomComponent, curveId: String, segmentIndex: Int, amount: Float = 0.5f): HairGroomComponent {
        require(amount.isFinite() && amount in 0.05f..0.95f)
        return component.updateCurve(curveId) { curve ->
            require(segmentIndex in 0 until curve.controlPoints.lastIndex)
            val a = curve.controlPoints[segmentIndex].toVec3()
            val b = curve.controlPoints[segmentIndex + 1].toVec3()
            val point = HairCurvePoint.from(Vec3(a.x + (b.x-a.x)*amount, a.y + (b.y-a.y)*amount, a.z + (b.z-a.z)*amount))
            curve.copy(controlPoints = curve.controlPoints.toMutableList().also { it.add(segmentIndex + 1, point) })
        }
    }

    fun deleteCurvePoint(component: HairGroomComponent, curveId: String, pointIndex: Int): HairGroomComponent =
        component.updateCurve(curveId) { curve ->
            require(curve.controlPoints.size > 2 && pointIndex in curve.controlPoints.indices)
            curve.copy(controlPoints = curve.controlPoints.filterIndexed { index, _ -> index != pointIndex })
        }

    fun reverseCurve(component: HairGroomComponent, curveId: String): HairGroomComponent =
        component.updateCurve(curveId) { it.copy(controlPoints = it.controlPoints.reversed()) }

    fun deleteCurves(component: HairGroomComponent, ids: Set<String>): HairGroomComponent {
        require(ids.all { id -> component.curves.any { it.id == id } })
        return component.copy(curves = component.curves.filterNot { it.id in ids }, selectedCurveIds = component.selectedCurveIds - ids)
    }

    fun evaluateCurve(curve: HairCurve, t: Float): Vec3 {
        require(t.isFinite())
        val points = curve.controlPoints.map { it.toVec3() }
        val scaled = t.coerceIn(0f, 1f) * (points.size - 1)
        val segment = kotlin.math.floor(scaled).toInt().coerceAtMost(points.size - 2)
        val u = scaled - segment
        val p0 = points[(segment - 1).coerceAtLeast(0)]
        val p1 = points[segment]
        val p2 = points[segment + 1]
        val p3 = points[(segment + 2).coerceAtMost(points.lastIndex)]
        fun sample(a: Float, b: Float, c: Float, d: Float): Float =
            0.5f * ((2f*b) + (-a+c)*u + (2f*a-5f*b+4f*c-d)*u*u + (-a+3f*b-3f*c+d)*u*u*u)
        return Vec3(sample(p0.x,p1.x,p2.x,p3.x), sample(p0.y,p1.y,p2.y,p3.y), sample(p0.z,p1.z,p2.z,p3.z))
    }

    fun generateCurvePrimitive(curves: List<HairCurve>, headScale: Float = 1f): GltfPrimitive {
        require(headScale.isFinite() && headScale > 0f)
        val vertices = mutableListOf<GltfVertex>()
        val indices = mutableListOf<Int>()
        val sides = 6
        curves.forEach { curve ->
            val base = vertices.size
            val sections = curve.resolution
            for (section in 0..sections) {
                val t = section.toFloat() / sections
                val center = evaluateCurve(curve, t)
                val before = evaluateCurve(curve, (t - 0.002f).coerceAtLeast(0f))
                val after = evaluateCurve(curve, (t + 0.002f).coerceAtMost(1f))
                val tangent = Vec3(after.x-before.x, after.y-before.y, after.z-before.z)
                val length = sqrt(tangent.x*tangent.x+tangent.y*tangent.y+tangent.z*tangent.z).coerceAtLeast(0.00001f)
                val tx=tangent.x/length; val ty=tangent.y/length; val tz=tangent.z/length
                val ref = if (kotlin.math.abs(ty) > 0.92f) Vec3(1f,0f,0f) else Vec3(0f,1f,0f)
                var ux=ty*ref.z-tz*ref.y; var uy=tz*ref.x-tx*ref.z; var uz=tx*ref.y-ty*ref.x
                val ul=sqrt(ux*ux+uy*uy+uz*uz).coerceAtLeast(0.00001f); ux/=ul; uy/=ul; uz/=ul
                val vx=ty*uz-tz*uy; val vy=tz*ux-tx*uz; val vz=tx*uy-ty*ux
                val radius=curve.radius*(1f-0.9f*t)*headScale
                for(side in 0 until sides) {
                    val angle=side*2.0*PI/sides
                    val nx=ux*cos(angle).toFloat()+vx*sin(angle).toFloat()
                    val ny=uy*cos(angle).toFloat()+vy*sin(angle).toFloat()
                    val nz=uz*cos(angle).toFloat()+vz*sin(angle).toFloat()
                    vertices += GltfVertex(Vec3(center.x*headScale+nx*radius,center.y*headScale+ny*radius,center.z*headScale+nz*radius),Vec3(nx,ny,nz),(side.toFloat()/sides) to t)
                }
            }
            for(section in 0 until sections) for(side in 0 until sides) {
                val a=base+section*sides+side; val b=base+section*sides+(side+1)%sides
                val d=base+(section+1)*sides+(side+1)%sides; val e=base+(section+1)*sides+side
                indices += listOf(a,e,b,b,e,d)
            }
        }
        return GltfPrimitive("hair-curves",vertices,indices.toIntArray(),GltfMaterial("hair-curves",Vec3(0.025f,0.018f,0.014f),roughness=0.82f))
    }

    fun rebuildCurves(component: HairGroomComponent, headScale: Float = 1f): GltfPrimitive =
        generateCurvePrimitive(component.curves, headScale)

    private fun HairGroomComponent.updateCurve(id: String, update: (HairCurve) -> HairCurve): HairGroomComponent {
        require(curves.any { it.id == id }) { "Hair curve does not exist: $id" }
        return copy(curves = curves.map { if (it.id == id) update(it) else it })
    }


    /** Rebuild the guide distribution at an exact density. Existing guide edits are intentionally regenerated. */
    fun setDensity(component: HairGroomComponent, style: CharacterHairStyle, density: Int): HairGroomComponent {
        require(density in 24..1800)
        val updatedSettings = component.settings.copy(density = density)
        val regenerated = createGuides(style, updatedSettings)
        return component.copy(settings = updatedSettings, guides = regenerated, selectedGuideIds = emptySet())
    }

    /** Set a normalized global flow vector and apply it to every existing guide. */
    fun setFlowDirection(component: HairGroomComponent, direction: Vec3): HairGroomComponent {
        require(listOf(direction.x, direction.y, direction.z).all { it.isFinite() })
        val magnitude = sqrt(direction.x*direction.x + direction.y*direction.y + direction.z*direction.z)
        require(magnitude > 0.0001f) { "Hair flow direction cannot be zero." }
        val x = direction.x / magnitude
        val y = direction.y / magnitude
        val z = direction.z / magnitude
        val updatedSettings = component.settings.copy(flowX = x, flowY = y, flowZ = z)
        return component.copy(settings = updatedSettings, guides = component.guides.map {
            it.copy(flowX = x, flowY = y, flowZ = z)
        })
    }

    /** Directional combing changes only guides inside the brush radius with a smooth radial falloff. */
    fun combGuides(component: HairGroomComponent, center: Vec3, radius: Float, direction: Vec3, strength: Float): HairGroomComponent {
        require(radius.isFinite() && radius > 0f && strength.isFinite() && strength in 0f..1f)
        require(listOf(center.x, center.y, center.z, direction.x, direction.y, direction.z).all { it.isFinite() })
        val magnitude = sqrt(direction.x*direction.x + direction.y*direction.y + direction.z*direction.z)
        require(magnitude > 0.0001f)
        val dx = direction.x/magnitude; val dy = direction.y/magnitude; val dz = direction.z/magnitude
        val updated = component.guides.map { guide ->
            val ox=guide.rootX-center.x; val oy=guide.rootY-center.y; val oz=guide.rootZ-center.z
            val distance=sqrt(ox*ox+oy*oy+oz*oz)
            if(distance >= radius) guide else {
                val falloff=(1f-distance/radius)*strength
                val nx=guide.flowX*(1f-falloff)+dx*falloff
                val ny=guide.flowY*(1f-falloff)+dy*falloff
                val nz=guide.flowZ*(1f-falloff)+dz*falloff
                val n=sqrt(nx*nx+ny*ny+nz*nz).coerceAtLeast(0.0001f)
                guide.copy(flowX=nx/n,flowY=ny/n,flowZ=nz/n)
            }
        }
        return component.copy(guides = updated)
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
