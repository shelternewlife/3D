package com.devimpact.gamestudio.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Extra physical controls applied on top of the existing Verlet strand solver. */
data class HairAdvancedSettings(
    val wetness: Float = 0f,
    val friction: Float = 0.32f,
    val entanglement: Float = 0.12f,
    val collisionRadius: Float = 0.004f,
    val maxSurfaceTriangles: Int = 12000
) {
    init {
        require(wetness.isFinite() && wetness in 0f..1f)
        require(friction.isFinite() && friction in 0f..1f)
        require(entanglement.isFinite() && entanglement in 0f..1f)
        require(collisionRadius.isFinite() && collisionRadius in 0.0005f..0.05f)
        require(maxSurfaceTriangles in 1..100000)
    }
}

/** Triangle surface in the same character-local coordinate system as hair guides. */
data class HairCollisionTriangle(val a: Vec3, val b: Vec3, val c: Vec3)

data class HairAdvancedFrame(
    val simulation: HairSimulationState,
    val wetness: Float,
    val collidingStrandPairs: Int,
    val collidingSurfaceParticles: Int
)

/**
 * Segment-level PBD collision. Unlike guide-particle matching, this tests every nearby
 * pair of line segments at their closest points, then distributes corrections to endpoints.
 */
object HairAdvancedSimulation {
    private data class SegmentRef(val guideId: String, val segment: Int, val a: Vec3, val b: Vec3) {
        val midpoint = Vec3((a.x+b.x)*0.5f,(a.y+b.y)*0.5f,(a.z+b.z)*0.5f)
    }

    fun step(
        previous: HairSimulationState,
        guides: List<HairGroomGuide>,
        deltaSeconds: Float,
        base: HairDynamicsSettings = HairDynamicsSettings(),
        advanced: HairAdvancedSettings = HairAdvancedSettings(),
        collisionSurface: List<HairCollisionTriangle> = emptyList()
    ): HairAdvancedFrame {
        val wet = advanced.wetness
        val wetSettings = base.copy(
            gravity = base.gravity * (1f + wet * 0.65f),
            airDamping = (base.airDamping - wet * 0.025f).coerceIn(0f,1f),
            clumpStrength = (base.clumpStrength + wet * 0.08f).coerceAtMost(0.25f)
        )
        val stepped = HairDynamics.step(previous,guides,deltaSeconds,wetSettings)
        val positions = stepped.strands.mapValuesTo(LinkedHashMap()) { it.value.positions.toMutableList() }
        val previousPositions = stepped.strands.mapValuesTo(LinkedHashMap()) { it.value.previousPositions.toMutableList() }
        val surfaceTriangles = if(collisionSurface.size<=advanced.maxSurfaceTriangles) collisionSurface else List(advanced.maxSurfaceTriangles) { index -> collisionSurface[index*collisionSurface.size/advanced.maxSurfaceTriangles] }
        val cellSize = max(advanced.collisionRadius * 4f,0.04f)
        fun cell(p: Vec3) = Triple(floor(p.x/cellSize).toInt(),floor(p.y/cellSize).toInt(),floor(p.z/cellSize).toInt())
        var strandPairs = 0
        var surfaceHits = 0

        // Several positional passes resolve segment intersections without requiring equal segment indices.
        repeat(3) {
            val segments = ArrayList<SegmentRef>(guides.size * 6)
            guides.forEach { guide ->
                val points=positions[guide.id] ?: return@forEach
                for (i in 0 until points.lastIndex) segments.add(SegmentRef(guide.id,i,points[i],points[i+1]))
            }
            val buckets=HashMap<Triple<Int,Int,Int>,MutableList<Int>>()
            segments.forEachIndexed { index,segment ->
                val minX=floor(min(segment.a.x,segment.b.x)/cellSize).toInt(); val maxX=floor(max(segment.a.x,segment.b.x)/cellSize).toInt()
                val minY=floor(min(segment.a.y,segment.b.y)/cellSize).toInt(); val maxY=floor(max(segment.a.y,segment.b.y)/cellSize).toInt()
                val minZ=floor(min(segment.a.z,segment.b.z)/cellSize).toInt(); val maxZ=floor(max(segment.a.z,segment.b.z)/cellSize).toInt()
                for(cx in minX..maxX) for(cy in minY..maxY) for(cz in minZ..maxZ) buckets.getOrPut(Triple(cx,cy,cz)){mutableListOf()}.add(index)
            }
            val processed=HashSet<Long>()
            segments.forEachIndexed { index,segment ->
                val minX=floor(min(segment.a.x,segment.b.x)/cellSize).toInt(); val maxX=floor(max(segment.a.x,segment.b.x)/cellSize).toInt()
                val minY=floor(min(segment.a.y,segment.b.y)/cellSize).toInt(); val maxY=floor(max(segment.a.y,segment.b.y)/cellSize).toInt()
                val minZ=floor(min(segment.a.z,segment.b.z)/cellSize).toInt(); val maxZ=floor(max(segment.a.z,segment.b.z)/cellSize).toInt()
                val candidateSet=LinkedHashSet<Int>()
                for(cx in (minX-1)..(maxX+1)) for(cy in (minY-1)..(maxY+1)) for(cz in (minZ-1)..(maxZ+1)) candidateSet.addAll(buckets[Triple(cx,cy,cz)].orEmpty())
                candidateSet.forEach candidate@ { otherIndex ->
                    if(otherIndex<=index) return@candidate
                    val other=segments[otherIndex]
                    if(other.guideId==segment.guideId && abs(other.segment-segment.segment)<=1) return@candidate
                    val pairKey=(index.toLong() shl 32) or (otherIndex.toLong() and 0xffffffffL)
                    if(!processed.add(pairKey)) return@candidate
                    val closest=closestSegmentPoints(segment.a,segment.b,other.a,other.b)
                    var dx=closest.first.x-closest.second.x
                    var dy=closest.first.y-closest.second.y
                    var dz=closest.first.z-closest.second.z
                    var distance=sqrt(dx*dx+dy*dy+dz*dz)
                    if(distance<0.00001f) { dx=if(index%2==0) 0.00001f else -0.00001f; dy=0f; dz=0f; distance=0.00001f }
                    val target=advanced.collisionRadius*2f
                    if(distance < target) {
                        val amount=(target-distance)*0.5f/distance.coerceAtLeast(0.00001f)
                        val correction=Vec3(dx*amount,dy*amount,dz*amount)
                        val aPoints=positions[segment.guideId] ?: return@candidate
                        val bPoints=positions[other.guideId] ?: return@candidate
                        moveSegmentEndpoints(aPoints,segment.segment,correction,1f,closest.third)
                        moveSegmentEndpoints(bPoints,other.segment,correction,-1f,closest.fourth)
                        strandPairs++
                    } else if(advanced.entanglement>0f && distance < target*3f) {
                        val pull=(distance-target)*advanced.entanglement*0.035f/distance.coerceAtLeast(0.0001f)
                        val correction=Vec3(dx*pull,dy*pull,dz*pull)
                        val aPoints=positions[segment.guideId] ?: return@candidate
                        val bPoints=positions[other.guideId] ?: return@candidate
                        moveSegmentEndpoints(aPoints,segment.segment,correction,-1f,closest.third)
                        moveSegmentEndpoints(bPoints,other.segment,correction,1f,closest.fourth)
                    }
                }
            }

            // Continuous strand-vs-triangle surface contact, not a spherical-head proxy.
            if(surfaceTriangles.isNotEmpty()) {
                val surfaceCell=max(advanced.collisionRadius*8f,0.08f)
                fun surfaceCellOf(p:Vec3)=Triple(floor(p.x/surfaceCell).toInt(),floor(p.y/surfaceCell).toInt(),floor(p.z/surfaceCell).toInt())
                val triangleBuckets=HashMap<Triple<Int,Int,Int>,MutableList<HairCollisionTriangle>>()
                val largeTriangles=ArrayList<HairCollisionTriangle>()
                surfaceTriangles.forEach { tri ->
                    val minX=floor(min(tri.a.x,min(tri.b.x,tri.c.x))/surfaceCell).toInt(); val maxX=floor(max(tri.a.x,max(tri.b.x,tri.c.x))/surfaceCell).toInt()
                    val minY=floor(min(tri.a.y,min(tri.b.y,tri.c.y))/surfaceCell).toInt(); val maxY=floor(max(tri.a.y,max(tri.b.y,tri.c.y))/surfaceCell).toInt()
                    val minZ=floor(min(tri.a.z,min(tri.b.z,tri.c.z))/surfaceCell).toInt(); val maxZ=floor(max(tri.a.z,max(tri.b.z,tri.c.z))/surfaceCell).toInt()
                    if((maxX-minX+1)*(maxY-minY+1)*(maxZ-minZ+1)<=512) for(cx in minX..maxX) for(cy in minY..maxY) for(cz in minZ..maxZ) triangleBuckets.getOrPut(Triple(cx,cy,cz)){mutableListOf()}.add(tri)
                    else largeTriangles.add(tri)
                }
                guides.forEach { guide ->
                    val points=positions[guide.id] ?: return@forEach
                    for (particle in 1 until points.size) {
                        var bestPoint: Vec3?=null
                        var bestNormal: Vec3?=null
                        var bestDistance=Float.POSITIVE_INFINITY
                        val prior=previousPositions[guide.id]?.getOrNull(particle)
                        val cell=surfaceCellOf(points[particle])
                        val nearby=buildList {
                            addAll(largeTriangles)
                            for(cx in -1..1) for(cy in -1..1) for(cz in -1..1) addAll(triangleBuckets[Triple(cell.first+cx,cell.second+cy,cell.third+cz)].orEmpty())
                        }
                        nearby.distinct().forEach { triangle ->
                            val nearest=closestPointOnTriangle(points[particle],triangle)
                            val faceNormal=triangleNormal(triangle)
                            val rootReference=Vec3(guide.rootX,guide.rootY,guide.rootZ)
                            val rootSide=dot(sub(rootReference,nearest),faceNormal)
                            val referenceSide=if(abs(rootSide)>0.00001f) rootSide else dot(sub(points[particle],points[particle-1]),faceNormal)
                            val orientedNormal=if(referenceSide>=0f) faceNormal else mul(faceNormal,-1f)
                            val signedDistance=dot(sub(points[particle],nearest),orientedNormal)
                            val distance=abs(signedDistance)
                            if(distance<bestDistance) {
                                bestDistance=distance
                                bestPoint=nearest
                                bestNormal=orientedNormal
                            }
                        }
                        if(bestDistance<advanced.collisionRadius) {
                            val normal=bestNormal ?: continue
                            val surfacePoint=bestPoint ?: continue
                            points[particle]=Vec3(surfacePoint.x+normal.x*advanced.collisionRadius,surfacePoint.y+normal.y*advanced.collisionRadius,surfacePoint.z+normal.z*advanced.collisionRadius)
                            val old=prior
                            if(old!=null) {
                                val current=points[particle]
                                val vx=current.x-old.x; val vy=current.y-old.y; val vz=current.z-old.z
                                val normalVelocity=vx*normal.x+vy*normal.y+vz*normal.z
                                val tx=vx-normal.x*normalVelocity; val ty=vy-normal.y*normalVelocity; val tz=vz-normal.z*normalVelocity
                                val friction=(advanced.friction+wet*0.35f).coerceIn(0f,1f)
                                val newVelocity=Vec3(normal.x*max(0f,normalVelocity)+tx*(1f-friction),normal.y*max(0f,normalVelocity)+ty*(1f-friction),normal.z*max(0f,normalVelocity)+tz*(1f-friction))
                                previousPositions[guide.id]?.set(particle,Vec3(current.x-newVelocity.x,current.y-newVelocity.y,current.z-newVelocity.z))
                            }
                            surfaceHits++
                        }
                    }
                }
            }
        }
        val result=stepped.strands.mapValues { (id,strand) ->
            val points=(positions[id] ?: strand.positions).toMutableList()
            val root=guides.firstOrNull { it.id==id }
            if(root!=null && points.isNotEmpty()) points[0]=Vec3(root.rootX,root.rootY,root.rootZ)
            strand.copy(positions=points,previousPositions=previousPositions[id] ?: strand.previousPositions)
        }
        return HairAdvancedFrame(HairSimulationState(result,stepped.elapsedSeconds),wet,strandPairs,surfaceHits)
    }

    private fun moveSegmentEndpoints(points: MutableList<Vec3>, index: Int, correction: Vec3, sign: Float, t: Float) {
        val a=points[index]; val b=points[index+1]
        val wa=(1f-t).coerceIn(0f,1f); val wb=t.coerceIn(0f,1f)
        points[index]=Vec3(a.x+correction.x*sign*wa,a.y+correction.y*sign*wa,a.z+correction.z*sign*wa)
        points[index+1]=Vec3(b.x+correction.x*sign*wb,b.y+correction.y*sign*wb,b.z+correction.z*sign*wb)
    }

    private fun closestSegmentPoints(p1:Vec3,q1:Vec3,p2:Vec3,q2:Vec3): Pair4 {
        val d1=sub(q1,p1); val d2=sub(q2,p2); val r=sub(p1,p2)
        val a=dot(d1,d1); val e=dot(d2,d2); val f=dot(d2,r)
        var s=0f; var t=0f
        if(a<=1e-8f && e<=1e-8f) return Pair4(p1,p2,0f,0f)
        if(a<=1e-8f) t=(f/e).coerceIn(0f,1f) else {
            val c=dot(d1,r)
            if(e<=1e-8f) s=(-c/a).coerceIn(0f,1f) else {
                val b=dot(d1,d2); val denom=a*e-b*b
                if(abs(denom)>1e-8f) s=((b*f-c*e)/denom).coerceIn(0f,1f)
                t=(b*s+f)/e
                if(t<0f){t=0f;s=(-c/a).coerceIn(0f,1f)} else if(t>1f){t=1f;s=((b-c)/a).coerceIn(0f,1f)}
            }
        }
        return Pair4(add(p1,mul(d1,s)),add(p2,mul(d2,t)),s,t)
    }
    private data class Pair4(val first:Vec3,val second:Vec3,val third:Float,val fourth:Float)

    private fun closestPointOnTriangle(p:Vec3,t:HairCollisionTriangle):Vec3 {
        val ab=sub(t.b,t.a); val ac=sub(t.c,t.a); val ap=sub(p,t.a)
        val d1=dot(ab,ap); val d2=dot(ac,ap)
        if(d1<=0f && d2<=0f)return t.a
        val bp=sub(p,t.b); val d3=dot(ab,bp); val d4=dot(ac,bp)
        if(d3>=0f && d4<=d3)return t.b
        val vc=d1*d4-d3*d2
        if(vc<=0f && d1>=0f && d3<=0f)return add(t.a,mul(ab,d1/(d1-d3)))
        val cp=sub(p,t.c); val d5=dot(ab,cp); val d6=dot(ac,cp)
        if(d6>=0f && d5<=d6)return t.c
        val vb=d5*d2-d1*d6
        if(vb<=0f && d2>=0f && d6<=0f)return add(t.a,mul(ac,d2/(d2-d6)))
        val va=d3*d6-d5*d4
        if(va<=0f && d4-d3>=0f && d5-d6>=0f)return add(t.b,mul(sub(t.c,t.b),(d4-d3)/((d4-d3)+(d5-d6))))
        val denom=1f/(va+vb+vc).coerceAtLeast(1e-12f)
        return add(t.a,add(mul(ab,vb*denom),mul(ac,vc*denom)))
    }
    private fun triangleNormal(t:HairCollisionTriangle)=normalize(cross(sub(t.b,t.a),sub(t.c,t.a)),Vec3(0f,1f,0f))
    private fun normalize(v:Vec3,fallback:Vec3):Vec3 { val n=sqrt(dot(v,v)); return if(n<1e-8f) fallback else mul(v,1f/n) }
    private fun dot(a:Vec3,b:Vec3)=a.x*b.x+a.y*b.y+a.z*b.z
    private fun cross(a:Vec3,b:Vec3)=Vec3(a.y*b.z-a.z*b.y,a.z*b.x-a.x*b.z,a.x*b.y-a.y*b.x)
    private fun sub(a:Vec3,b:Vec3)=Vec3(a.x-b.x,a.y-b.y,a.z-b.z)
    private fun add(a:Vec3,b:Vec3)=Vec3(a.x+b.x,a.y+b.y,a.z+b.z)
    private fun mul(a:Vec3,s:Float)=Vec3(a.x*s,a.y*s,a.z*s)
}

/** Selects deterministic strand subsets and switches to ribbon cards at distant LODs. */
enum class HairRenderMode { FULL_STRANDS, REDUCED_STRANDS, HAIR_CARDS, HIDDEN }
data class HairLodSettings(val fullDistance:Float=4f,val reducedDistance:Float=9f,val cardsDistance:Float=18f,val hiddenDistance:Float=35f,val reducedRatio:Float=0.35f,val cardRatio:Float=0.12f) {
    init { require(fullDistance>0f && reducedDistance>fullDistance && cardsDistance>reducedDistance && hiddenDistance>cardsDistance); require(reducedRatio in 0.05f..1f && cardRatio in 0.01f..0.5f) }
}
data class HairLodResult(val mode:HairRenderMode,val primitive:GltfPrimitive?,val sourceGuideCount:Int,val renderedGuideCount:Int)

object HairLodSystem {
    fun build(guides:List<HairGroomGuide>,settings:HairGroomSettings,distance:Float,paths:Map<String,List<Vec3>> = emptyMap(),lod:HairLodSettings=HairLodSettings()):HairLodResult {
        require(distance.isFinite() && distance>=0f)
        val mode=when { distance>=lod.hiddenDistance->HairRenderMode.HIDDEN; distance>=lod.cardsDistance->HairRenderMode.HAIR_CARDS; distance>=lod.reducedDistance->HairRenderMode.REDUCED_STRANDS; else->HairRenderMode.FULL_STRANDS }
        if(mode==HairRenderMode.HIDDEN || guides.isEmpty())return HairLodResult(HairRenderMode.HIDDEN,null,guides.size,0)
        val ratio=when(mode){HairRenderMode.REDUCED_STRANDS->lod.reducedRatio;HairRenderMode.HAIR_CARDS->lod.cardRatio;else->1f}
        val selected=guides.filterIndexed { index,guide -> stableHash(guide.id,index)%10000 < (ratio*10000).toInt() }.ifEmpty { listOf(guides.first()) }
        val primitive=if(mode==HairRenderMode.HAIR_CARDS) HairCardBuilder.build(selected,settings,paths) else HairGrooming.generatePrimitive(selected,settings,dynamicPaths=paths)
        return HairLodResult(mode,primitive,guides.size,selected.size)
    }
    private fun stableHash(id:String,index:Int):Int { var h=0x811c9dc5.toInt(); id.forEach { h=(h xor it.code)*0x01000193 }; return (h xor index).ushr(1) }
}

/** Two-sided ribbon-card geometry generated from the live guide paths for distant LODs. */
object HairCardBuilder {
    fun build(guides:List<HairGroomGuide>,settings:HairGroomSettings,paths:Map<String,List<Vec3>> = emptyMap()):GltfPrimitive {
        val vertices=ArrayList<GltfVertex>(); val indices=ArrayList<Int>()
        guides.forEach { guide ->
            val path=paths[guide.id] ?: (0..8).map { i ->
                val t=i/8f
                Vec3(guide.rootX+guide.flowX*guide.length*t,guide.rootY+guide.flowY*guide.length*t,guide.rootZ+guide.flowZ*guide.length*t)
            }
            if(path.size<2)return@forEach
            val base=vertices.size
            path.forEachIndexed { i,p ->
                val tangent=if(i==path.lastIndex) subVec(p,path[i-1]) else subVec(path[i+1],p)
                val side=normalizeVec(crossVec(tangent,Vec3(0f,0f,1f)),Vec3(1f,0f,0f))
                val taper=(1f-i.toFloat()/path.lastIndex).coerceAtLeast(0.04f)
                val width=settings.strandRadius*8f*taper
                val normal=normalizeVec(crossVec(side,tangent),Vec3(0f,0f,1f))
                val uv=i.toFloat()/path.lastIndex
                vertices.add(GltfVertex(Vec3(p.x-side.x*width,p.y-side.y*width,p.z-side.z*width),normal,0f to uv))
                vertices.add(GltfVertex(Vec3(p.x+side.x*width,p.y+side.y*width,p.z+side.z*width),normal,1f to uv))
            }
            for(i in 0 until path.lastIndex) {
                val a=base+i*2; val b=a+1; val c=a+2; val d=a+3
                indices.addAll(listOf(a,b,c,b,d,c,c,b,a,c,d,b))
            }
        }
        return GltfPrimitive("hair-cards",vertices,indices.toIntArray(),GltfMaterial("hair-card-material",Vec3(settings.colorR,settings.colorG,settings.colorB),metallic=0f,roughness=settings.roughness,doubleSided=true),0)
    }
    private fun subVec(a:Vec3,b:Vec3)=Vec3(a.x-b.x,a.y-b.y,a.z-b.z)
    private fun crossVec(a:Vec3,b:Vec3)=Vec3(a.y*b.z-a.z*b.y,a.z*b.x-a.x*b.z,a.x*b.y-a.y*b.x)
    private fun dotVec(a:Vec3,b:Vec3)=a.x*b.x+a.y*b.y+a.z*b.z
    private fun normalizeVec(v:Vec3,f:Vec3):Vec3 { val n=sqrt(dotVec(v,v));return if(n<1e-8f)f else Vec3(v.x/n,v.y/n,v.z/n) }
}

/** Writes a valid binary glTF 2.0 file containing the current simulated hair pose. */
object HairGlbExporter {
    private const val GLB_MAGIC=0x46546C67
    private const val JSON_CHUNK=0x4E4F534A
    private const val BIN_CHUNK=0x004E4942

    fun export(primitive:GltfPrimitive,simulation:HairSimulationState?=null,previousPosePrimitive:GltfPrimitive?=null):ByteArray {
        require(primitive.vertices.isNotEmpty() && primitive.indices.isNotEmpty() && primitive.indices.size%3==0)
        require(primitive.indices.all { it in primitive.vertices.indices })
        val vertexCount=primitive.vertices.size
        val hasAnimation=previousPosePrimitive!=null && previousPosePrimitive.vertices.size==vertexCount && previousPosePrimitive.indices.contentEquals(primitive.indices)
        val positions=ByteBuffer.allocate(vertexCount*12).order(ByteOrder.LITTLE_ENDIAN)
        val normals=ByteBuffer.allocate(vertexCount*12).order(ByteOrder.LITTLE_ENDIAN)
        val uv=ByteBuffer.allocate(vertexCount*8).order(ByteOrder.LITTLE_ENDIAN)
        primitive.vertices.forEach { v ->
            positions.putFloat(v.position.x).putFloat(v.position.y).putFloat(v.position.z)
            normals.putFloat(v.normal.x).putFloat(v.normal.y).putFloat(v.normal.z)
            uv.putFloat(v.uv.first).putFloat(v.uv.second)
        }
        val indexBuffer=ByteBuffer.allocate(primitive.indices.size*4).order(ByteOrder.LITTLE_ENDIAN)
        primitive.indices.forEach(indexBuffer::putInt)
        val morph=if(hasAnimation) ByteBuffer.allocate(vertexCount*12).order(ByteOrder.LITTLE_ENDIAN).also { buffer ->
            primitive.vertices.indices.forEach { index ->
                val current=primitive.vertices[index].position
                val previous=previousPosePrimitive!!.vertices[index].position
                buffer.putFloat(previous.x-current.x).putFloat(previous.y-current.y).putFloat(previous.z-current.z)
            }
        } else null
        val timeBuffer=if(hasAnimation) ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putFloat(0f).putFloat(1f/30f) else null
        val weightBuffer=if(hasAnimation) ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putFloat(1f).putFloat(0f) else null
        val bin=ByteBuffer.allocate(positions.capacity()+normals.capacity()+uv.capacity()+indexBuffer.capacity()+(morph?.capacity()?:0)+(timeBuffer?.capacity()?:0)+(weightBuffer?.capacity()?:0)).order(ByteOrder.LITTLE_ENDIAN)
        val posOffset=bin.position();bin.put(positions.array())
        val normalOffset=bin.position();bin.put(normals.array())
        val uvOffset=bin.position();bin.put(uv.array())
        val indexOffset=bin.position();bin.put(indexBuffer.array())
        val morphOffset=if(morph!=null)bin.position().also{bin.put(morph.array())} else -1
        val timeOffset=if(timeBuffer!=null)bin.position().also{bin.put(timeBuffer.array())} else -1
        val weightOffset=if(weightBuffer!=null)bin.position().also{bin.put(weightBuffer.array())} else -1
        val minX=primitive.vertices.minOf{it.position.x};val minY=primitive.vertices.minOf{it.position.y};val minZ=primitive.vertices.minOf{it.position.z}
        val maxX=primitive.vertices.maxOf{it.position.x};val maxY=primitive.vertices.maxOf{it.position.y};val maxZ=primitive.vertices.maxOf{it.position.z}
        val simulationMeta=simulation?.let { ",\"simulation\":{\"elapsedSeconds\":${it.elapsedSeconds},\"strandCount\":${it.strands.size},\"particleCount\":${it.strands.values.sumOf{strand->strand.positions.size}}}" } ?: ""
        val targetJson=if(hasAnimation) ",\"targets\":[{\"POSITION\":4}]" else ""
        val meshWeights=if(hasAnimation) ",\"weights\":[1]" else ""
        val nodeWeights=if(hasAnimation) ",\"weights\":[1]" else ""
        val animationJson=if(hasAnimation) ",\"animations\":[{\"name\":\"Hair simulation step\",\"samplers\":[{\"input\":5,\"output\":6,\"interpolation\":\"LINEAR\"}],\"channels\":[{\"sampler\":0,\"target\":{\"node\":0,\"path\":\"weights\"}}]}]" else ""
        val morphViews=if(hasAnimation) ",{\"buffer\":0,\"byteOffset\":$morphOffset,\"byteLength\":${morph!!.capacity()},\"target\":34962},{\"buffer\":0,\"byteOffset\":$timeOffset,\"byteLength\":8},{\"buffer\":0,\"byteOffset\":$weightOffset,\"byteLength\":8}" else ""
        val morphAccessors=if(hasAnimation) ",{\"bufferView\":4,\"componentType\":5126,\"count\":$vertexCount,\"type\":\"VEC3\"},{\"bufferView\":5,\"componentType\":5126,\"count\":2,\"type\":\"SCALAR\",\"min\":[0],\"max\":[0.03333334]},{\"bufferView\":6,\"componentType\":5126,\"count\":2,\"type\":\"SCALAR\"}" else ""
        val json="""{"asset":{"version":"2.0","generator":"DevImpact Hair Systems"},"scene":0,"scenes":[{"nodes":[0]}],"nodes":[{"name":"DevImpact Hair","mesh":0$nodeWeights,"extras":{"source":"HairGrooming","pose":"current simulated frame","simulationAnimation":$hasAnimation$simulationMeta}}],"meshes":[{"name":"${escape(primitive.name)}"$meshWeights,"primitives":[{"attributes":{"POSITION":0,"NORMAL":1,"TEXCOORD_0":2},"indices":3,"material":0,"mode":4$targetJson}]}],"materials":[{"name":"${escape(primitive.material.name)}","doubleSided":${primitive.material.doubleSided},"pbrMetallicRoughness":{"baseColorFactor":[${primitive.material.baseColor.x},${primitive.material.baseColor.y},${primitive.material.baseColor.z},1],"metallicFactor":${primitive.material.metallic.coerceIn(0f,1f)},"roughnessFactor":${primitive.material.roughness.coerceIn(0f,1f)}}}],"buffers":[{"byteLength":${bin.capacity()}}],"bufferViews":[{"buffer":0,"byteOffset":$posOffset,"byteLength":${positions.capacity()},"target":34962},{"buffer":0,"byteOffset":$normalOffset,"byteLength":${normals.capacity()},"target":34962},{"buffer":0,"byteOffset":$uvOffset,"byteLength":${uv.capacity()},"target":34962},{"buffer":0,"byteOffset":$indexOffset,"byteLength":${indexBuffer.capacity()},"target":34963}$morphViews],"accessors":[{"bufferView":0,"componentType":5126,"count":$vertexCount,"type":"VEC3","min":[$minX,$minY,$minZ],"max":[$maxX,$maxY,$maxZ]},{"bufferView":1,"componentType":5126,"count":$vertexCount,"type":"VEC3"},{"bufferView":2,"componentType":5126,"count":$vertexCount,"type":"VEC2"},{"bufferView":3,"componentType":5125,"count":${primitive.indices.size},"type":"SCALAR"}$morphAccessors]}$animationJson"""
        val jsonBytes=json.toByteArray(Charsets.UTF_8)
        val jsonPadded=ByteArray((jsonBytes.size+3) and -4){0x20}.also{jsonBytes.copyInto(it)}
        val binBytes=bin.array()
        val binPadded=ByteArray((binBytes.size+3) and -4).also{binBytes.copyInto(it)}
        val total=12+8+jsonPadded.size+8+binPadded.size
        return ByteBuffer.allocate(total).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(GLB_MAGIC).putInt(2).putInt(total)
            .putInt(jsonPadded.size).putInt(JSON_CHUNK).put(jsonPadded)
            .putInt(binPadded.size).putInt(BIN_CHUNK).put(binPadded).array()
    }
    private fun escape(value:String)=value.replace("\\","\\\\").replace("\"","\\\"")
}
