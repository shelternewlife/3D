package com.devimpact.gamestudio.core

import kotlin.math.*

/** Spatial partition used to query and stream renderable world chunks. */
data class RenderChunkKey3D(val x: Int, val y: Int, val z: Int)
data class RenderChunk3D<T>(val key: RenderChunkKey3D, val boundsCenter: Vec3, val items: List<T>)

class WorldPartition3D<T>(val chunkSize: Float = 64f) {
    private val chunks = LinkedHashMap<RenderChunkKey3D, MutableList<T>>()
    init { require(chunkSize.isFinite() && chunkSize >= 1f) }

    fun insert(position: Vec3, item: T) {
        require(listOf(position.x, position.y, position.z).all { it.isFinite() })
        val key = keyAt(position)
        chunks.getOrPut(key) { mutableListOf() }.add(item)
    }

    fun remove(position: Vec3, predicate: (T) -> Boolean): Int {
        val key = keyAt(position)
        val bucket = chunks[key] ?: return 0
        val before = bucket.size
        bucket.removeAll(predicate)
        if (bucket.isEmpty()) chunks.remove(key)
        return before - bucket.size
    }

    fun query(center: Vec3, radius: Float): List<RenderChunk3D<T>> {
        require(radius.isFinite() && radius >= 0f)
        val minX = floor((center.x-radius)/chunkSize).toInt()
        val maxX = floor((center.x+radius)/chunkSize).toInt()
        val minY = floor((center.y-radius)/chunkSize).toInt()
        val maxY = floor((center.y+radius)/chunkSize).toInt()
        val minZ = floor((center.z-radius)/chunkSize).toInt()
        val maxZ = floor((center.z+radius)/chunkSize).toInt()
        val r2 = radius*radius
        return buildList {
            for (z in minZ..maxZ) for (y in minY..maxY) for (x in minX..maxX) {
                val key = RenderChunkKey3D(x,y,z)
                val bucket = chunks[key] ?: continue
                val c = Vec3((x+.5f)*chunkSize,(y+.5f)*chunkSize,(z+.5f)*chunkSize)
                val halfDiagonal = chunkSize*0.866026f
                val dx=c.x-center.x; val dy=c.y-center.y; val dz=c.z-center.z
                if (dx*dx+dy*dy+dz*dz <= (radius+halfDiagonal)*(radius+halfDiagonal))
                    add(RenderChunk3D(key,c,bucket.toList()))
            }
        }
    }

    fun chunkCount() = chunks.size
    fun itemCount() = chunks.values.sumOf { it.size }
    fun clear() = chunks.clear()
    private fun keyAt(p: Vec3) = RenderChunkKey3D(floor(p.x/chunkSize).toInt(),floor(p.y/chunkSize).toInt(),floor(p.z/chunkSize).toInt())
}

enum class DetailTier3D { HIGH, MEDIUM, LOW, IMPOSTOR, CULLED }
data class DetailModelSet3D(val high: String,val medium: String,val low: String,val impostor: String? = null)
data class DetailDecision3D(val tier: DetailTier3D,val modelId: String?,val distance: Float,val densityAccepted: Boolean)

/** Distance-based mesh replacement with hysteresis to avoid LOD flicker at thresholds. */
class DistanceDetailSystem3D(
    val highDistance: Float = 24f,
    val mediumDistance: Float = 60f,
    val lowDistance: Float = 120f,
    val impostorDistance: Float = 220f,
    val hysteresis: Float = 3f
) {
    private val previous = HashMap<String, DetailTier3D>()
    init {
        require(highDistance > 0f && mediumDistance > highDistance && lowDistance > mediumDistance &&
            impostorDistance > lowDistance && hysteresis >= 0f)
    }

    fun select(id: String, position: Vec3, camera: Vec3, models: DetailModelSet3D): DetailDecision3D {
        require(id.isNotBlank())
        val dx=position.x-camera.x; val dy=position.y-camera.y; val dz=position.z-camera.z
        val distance=sqrt(dx*dx+dy*dy+dz*dz)
        val old=previous[id]
        val tier=when {
            old==DetailTier3D.HIGH && distance<=highDistance+hysteresis -> DetailTier3D.HIGH
            old==DetailTier3D.MEDIUM && distance in (highDistance-hysteresis)..(mediumDistance+hysteresis) -> DetailTier3D.MEDIUM
            old==DetailTier3D.LOW && distance in (mediumDistance-hysteresis)..(lowDistance+hysteresis) -> DetailTier3D.LOW
            old==DetailTier3D.IMPOSTOR && distance in (lowDistance-hysteresis)..(impostorDistance+hysteresis) -> DetailTier3D.IMPOSTOR
            distance<=highDistance -> DetailTier3D.HIGH
            distance<=mediumDistance -> DetailTier3D.MEDIUM
            distance<=lowDistance -> DetailTier3D.LOW
            distance<=impostorDistance && models.impostor!=null -> DetailTier3D.IMPOSTOR
            else -> DetailTier3D.CULLED
        }
        previous[id]=tier
        val model=when(tier) {
            DetailTier3D.HIGH -> models.high
            DetailTier3D.MEDIUM -> models.medium
            DetailTier3D.LOW -> models.low
            DetailTier3D.IMPOSTOR -> models.impostor ?: models.low
            DetailTier3D.CULLED -> null
        }
        return DetailDecision3D(tier,model,distance,true)
    }

    fun forget(id: String) { previous.remove(id) }
    fun clear() = previous.clear()
}

/** Stable deterministic thinning for distant foliage/props, with explicit per-chunk budgets. */
class InstanceDensityController3D(val seed: Long = 0xD3A517L) {
    fun accept(id: String, chunk: RenderChunkKey3D, tier: DetailTier3D, index: Int, budget: Int = Int.MAX_VALUE): Boolean {
        require(id.isNotBlank() && index >= 0 && budget >= 0)
        if (tier == DetailTier3D.CULLED || budget == 0 || index >= budget) return false
        val probability = when(tier) {
            DetailTier3D.HIGH -> 1f
            DetailTier3D.MEDIUM -> .72f
            DetailTier3D.LOW -> .34f
            DetailTier3D.IMPOSTOR -> .12f
            DetailTier3D.CULLED -> 0f
        }
        val hash = stableHash(id.hashCode().toLong() xor seed xor
            (chunk.x.toLong()*73856093L) xor (chunk.y.toLong()*19349663L) xor (chunk.z.toLong()*83492791L))
        return ((hash ushr 40).toInt() and 0xFFFFFF) / 16777215f < probability
    }

    private fun stableHash(value: Long): Long {
        var x=value
        x=(x xor (x ushr 30))*-4658895280553007687L
        x=(x xor (x ushr 27))*-7723592293110705685L
        return x xor (x ushr 31)
    }
}

data class HdrFrame3D(
    val width: Int,
    val height: Int,
    val color: FloatArray,
    val depth: FloatArray,
    /** Screen-space velocity in pixels per frame, two floats per pixel. */
    val velocity: FloatArray = FloatArray(width*height*2),
    /** Ambient occlusion input in [0,1], where zero is fully occluded. */
    val ambientOcclusion: FloatArray = FloatArray(width*height)
) {
    init {
        require(width>0 && height>0 && color.size==width*height*4 && depth.size==width*height)
        require(velocity.size==width*height*2 && ambientOcclusion.size==width*height)
    }
}

data class CinematicSettings3D(
    val motionBlur: Float = .35f,
    val focusDistance: Float = 18f,
    val depthOfField: Float = .35f,
    val bloom: Float = .22f,
    val exposure: Float = 1f,
    val contrast: Float = 1.04f,
    val saturation: Float = 1.04f,
    val warmth: Float = 0f,
    val vignette: Float = .18f,
    val lightScattering: Float = .12f,
    val glareThreshold: Float = 1.15f
) {
    init { require(listOf(motionBlur,depthOfField,bloom,vignette,lightScattering).all { it.isFinite() && it in 0f..1f })
        require(focusDistance.isFinite() && focusDistance>0f && exposure.isFinite() && exposure>=0f &&
            contrast.isFinite() && contrast>=0f && saturation.isFinite() && saturation>=0f &&
            warmth.isFinite() && glareThreshold.isFinite() && glareThreshold>=0f) }
}

/** CPU reference post pipeline: temporal motion blur, depth-aware DOF, bloom, grading, vignette and shafts. */
class CinematicPostProcess3D {
    private var previous: FloatArray? = null
    fun resetHistory() { previous=null }

    fun process(frame: HdrFrame3D, settings: CinematicSettings3D = CinematicSettings3D()): HdrFrame3D {
        val count=frame.width*frame.height
        val output=frame.color.copyOf()
        val history=previous
        for(y in 0 until frame.height) for(x in 0 until frame.width) {
            val i=y*frame.width+x; val c=i*4
            val vx=frame.velocity[i*2]*settings.motionBlur
            val vy=frame.velocity[i*2+1]*settings.motionBlur
            if(history!=null && settings.motionBlur>0f) {
                val px=(x-vx*.5f).roundToInt().coerceIn(0,frame.width-1)
                val py=(y-vy*.5f).roundToInt().coerceIn(0,frame.height-1)
                val p=(py*frame.width+px)*4
                for(k in 0..2) output[c+k]=output[c+k]*(1f-settings.motionBlur*.42f)+history[p+k]*settings.motionBlur*.42f
            }
            val coc=(abs(frame.depth[i]-settings.focusDistance)/settings.focusDistance).coerceIn(0f,1f)*settings.depthOfField
            if(coc>.015f) {
                var sum=FloatArray(3); var samples=0
                for(oy in -1..1) for(ox in -1..1) {
                    val nx=(x+ox).coerceIn(0,frame.width-1); val ny=(y+oy).coerceIn(0,frame.height-1)
                    val ni=(ny*frame.width+nx)*4
                    for(k in 0..2) sum[k]+=frame.color[ni+k]
                    samples++
                }
                for(k in 0..2) output[c+k]=output[c+k]*(1f-coc*.55f)+(sum[k]/samples)*coc*.55f
            }
            val ao=frame.ambientOcclusion[i].coerceIn(0f,1f)
            for(k in 0..2) output[c+k]*=.72f+.28f*ao
        }
        val bright=output.copyOf()
        if(settings.bloom>0f) {
            for(y in 1 until frame.height-1) for(x in 1 until frame.width-1) {
                val i=(y*frame.width+x)*4
                for(k in 0..2) {
                    var glow=0f
                    for(oy in -1..1) for(ox in -1..1) {
                        val p=((y+oy)*frame.width+x+ox)*4
                        val lum=bright[p]*.2126f+bright[p+1]*.7152f+bright[p+2]*.0722f
                        if(lum>settings.glareThreshold) glow+=bright[p+k]*(lum-settings.glareThreshold)
                    }
                    output[i+k]+=glow*(settings.bloom/9f)
                }
            }
        }
        val centerX=(frame.width-1)*.5f; val centerY=(frame.height-1)*.5f
        val maxRadius=sqrt(centerX*centerX+centerY*centerY).coerceAtLeast(1f)
        for(y in 0 until frame.height) for(x in 0 until frame.width) {
            val i=(y*frame.width+x)*4
            val nx=(x-centerX)/maxRadius; val ny=(y-centerY)/maxRadius
            val radial=(nx*nx+ny*ny).coerceIn(0f,1f)
            val shaft=(1f-sqrt(radial)).coerceIn(0f,1f)*settings.lightScattering
            val vignette=1f-settings.vignette*radial
            var r=output[i]*settings.exposure+shaft*.18f
            var g=output[i+1]*settings.exposure+shaft*.2f
            var b=output[i+2]*settings.exposure+shaft*.24f
            val luma=r*.2126f+g*.7152f+b*.0722f
            r=(luma+(r-luma)*settings.saturation+settings.warmth)*settings.contrast
            g=(luma+(g-luma)*settings.saturation)*settings.contrast
            b=(luma+(b-luma)*settings.saturation-settings.warmth)*settings.contrast
            output[i]=toneMap(r*vignette)
            output[i+1]=toneMap(g*vignette)
            output[i+2]=toneMap(b*vignette)
            output[i+3]=frame.color[i+3]
        }
        previous=frame.color.copyOf()
        return HdrFrame3D(frame.width,frame.height,output,frame.depth.copyOf(),frame.velocity.copyOf(),frame.ambientOcclusion.copyOf())
    }

    private fun toneMap(v: Float)= (v.coerceAtLeast(0f)/(1f+v.coerceAtLeast(0f))).coerceIn(0f,1f)
}

/** Irradiance probes accumulate direct and bounced radiance; sample() interpolates nearby probes. */
data class IrradianceProbe3D(val position: Vec3,val radiance: Vec3)
class IrradianceField3D(val cellSize: Float=12f,val bounceStrength: Float=.35f) {
    private val probes=LinkedHashMap<RenderChunkKey3D,IrradianceProbe3D>()
    init { require(cellSize>0f && cellSize.isFinite() && bounceStrength in 0f..1f) }

    fun bake(position: Vec3, directRadiance: Vec3, albedo: Vec3, occlusion: Float=1f) {
        require(occlusion.isFinite() && occlusion in 0f..1f)
        val key=RenderChunkKey3D(floor(position.x/cellSize).toInt(),floor(position.y/cellSize).toInt(),floor(position.z/cellSize).toInt())
        val bounced=Vec3(directRadiance.x*albedo.x,directRadiance.y*albedo.y,directRadiance.z*albedo.z)*(bounceStrength*occlusion)
        val old=probes[key]?.radiance ?: Vec3()
        probes[key]=IrradianceProbe3D(position,old*.35f+bounced*.65f)
    }

    fun sample(position: Vec3,radius: Float=cellSize*1.75f): Vec3 {
        require(radius>0f && radius.isFinite())
        var sum=Vec3(); var weight=0f
        probes.values.forEach { probe ->
            val dx=probe.position.x-position.x; val dy=probe.position.y-position.y; val dz=probe.position.z-position.z
            val d2=dx*dx+dy*dy+dz*dz
            if(d2<radius*radius) {
                val w=1f/(1f+d2/(cellSize*cellSize))
                sum+=probe.radiance*w; weight+=w
            }
        }
        return if(weight>0f) sum*(1f/weight) else Vec3()
    }

    fun clear()=probes.clear()
    fun probeCount()=probes.size
}
