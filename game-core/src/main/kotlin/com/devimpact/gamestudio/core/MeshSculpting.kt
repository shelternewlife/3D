package com.devimpact.gamestudio.core

import kotlin.math.*

/** Editable triangle mesh stored in the scene document; positions are object-local. */
@kotlinx.serialization.Serializable
data class EditableMesh(
    val vertices: List<Float3>,
    val indices: List<Int>,
    /** Authoritative polygon boundaries when available; indices remain the render triangulation. */
    val quadFaces: List<List<Int>> = emptyList(),
    /** Semi-sharp Catmull-Clark crease weights keyed by canonical undirected edge. */
    val creaseWeights: Map<Long, Float> = emptyMap(),
    /** Per-vertex UV channels (0..7), transferred when topology is rebuilt. */
    val uvSets: Map<Int, List<Pair<Float, Float>>> = emptyMap(),
    /** Per-triangle-corner UV channels preserve split UV seams that cannot share one vertex UV. */
    val cornerUvSets: Map<Int, List<Pair<Float, Float>>> = emptyMap()
) {
    init {
        require(vertices.size in 4..100_000) { "Editable mesh must contain 4–100,000 vertices." }
        require(indices.size >= 6 && indices.size % 3 == 0) { "Mesh indices must describe triangles." }
        require(indices.all { it in vertices.indices }) { "Mesh contains an out-of-range vertex index." }
        require(vertices.all { listOf(it.x, it.y, it.z).all { value -> value.isFinite() } }) { "Mesh vertices must be finite." }
        require(creaseWeights.values.all { it.isFinite() && it in 0f..10f }) { "Crease weights must be finite values from 0 to 10." }
        require(uvSets.keys.all { it in 0..7 } && uvSets.values.all { values ->
            values.size == vertices.size && values.all { (u, v) -> u.isFinite() && v.isFinite() }
        }) { "UV channels must contain one finite coordinate per vertex and use TEXCOORD_0..7." }
        require(cornerUvSets.keys.all { it in 0..7 } && cornerUvSets.values.all { values ->
            values.size == indices.size && values.all { (u, v) -> u.isFinite() && v.isFinite() }
        }) { "Corner UV channels must contain one finite coordinate per triangle index and use TEXCOORD_0..7." }
        require(quadFaces.all { face -> face.size >= 3 && face.distinct().size == face.size && face.all { it in vertices.indices } }) {
            "Editable mesh contains an invalid polygon boundary."
        }
    }

    val triangleCount: Int get() = indices.size / 3
}

enum class MeshSculptBrush { INFLATE, DEFLATE, SMOOTH, FLATTEN, PINCH, CLAY, CREASE }

/** CPU mesh editing operations. Every operation returns a new mesh and never mutates its input. */
object MeshSculpting {
    fun createFromPrimitive(type: GameObjectType, resolution: Int = 12): EditableMesh {
        val n = resolution.coerceIn(4, 32)
        val generated = when (type) {
            GameObjectType.PLANE -> gridPlane(n)
            GameObjectType.SPHERE -> uvSphere(n, n * 2)
            GameObjectType.CAPSULE, GameObjectType.CHARACTER -> capsule(n, n * 2)
            GameObjectType.CYLINDER -> cylinder(n)
            else -> cube(n)
        }
        // Establish polygon boundaries at creation time; render triangles are derived from these faces.
        return QuadMesh.fromEditableMesh(generated).toEditableMesh()
    }

    fun applyBrush(
        mesh: EditableMesh,
        center: Float3,
        radius: Float,
        strength: Float,
        brush: MeshSculptBrush
    ): EditableMesh {
        require(radius.isFinite() && radius > 0f && radius <= 100f)
        require(strength.isFinite() && strength in 0f..2f)
        val normals = vertexNormals(mesh)
        val updated = mesh.vertices.mapIndexed { index, point ->
            val dx = point.x - center.x
            val dy = point.y - center.y
            val dz = point.z - center.z
            val distance = sqrt(dx * dx + dy * dy + dz * dz)
            if (distance >= radius) point else {
                val t = (1f - distance / radius).coerceIn(0f, 1f)
                val falloff = t * t * (3f - 2f * t)
                val amount = strength * falloff
                when (brush) {
                    MeshSculptBrush.INFLATE, MeshSculptBrush.DEFLATE -> {
                        val sign = if (brush == MeshSculptBrush.INFLATE) 1f else -1f
                        val normal = normals[index]
                        Float3(point.x + normal.x * amount * sign, point.y + normal.y * amount * sign, point.z + normal.z * amount * sign)
                    }
                    MeshSculptBrush.PINCH -> Float3(
                        point.x - dx / max(distance, 0.0001f) * amount,
                        point.y - dy / max(distance, 0.0001f) * amount,
                        point.z - dz / max(distance, 0.0001f) * amount
                    )
                    MeshSculptBrush.FLATTEN -> {
                        val normal = normals[index]
                        val signedDistance = dx * normal.x + dy * normal.y + dz * normal.z
                        Float3(
                            point.x - normal.x * signedDistance * amount,
                            point.y - normal.y * signedDistance * amount,
                            point.z - normal.z * signedDistance * amount
                        )
                    }
                    MeshSculptBrush.CLAY -> {
                        val normal = normals[index]
                        val push = amount * 0.72f
                        Float3(point.x + normal.x * push, point.y + normal.y * push, point.z + normal.z * push)
                    }
                    MeshSculptBrush.CREASE -> {
                        val inward = amount * 0.65f
                        Float3(
                            point.x - dx / max(distance, 0.0001f) * inward,
                            point.y - dy / max(distance, 0.0001f) * inward,
                            point.z - dz / max(distance, 0.0001f) * inward
                        )
                    }
                    MeshSculptBrush.SMOOTH -> point
                }
            }
        }
        return if (brush == MeshSculptBrush.SMOOTH) smooth(mesh, radius, strength.coerceAtMost(1f), center) else mesh.copy(vertices = updated)
    }

    fun smooth(mesh: EditableMesh, radius: Float = 100f, strength: Float = 0.5f, center: Float3? = null): EditableMesh {
        require(radius.isFinite() && radius > 0f && strength.isFinite() && strength in 0f..1f)
        val neighbors = Array(mesh.vertices.size) { linkedSetOf<Int>() }
        val edgeUse = hashMapOf<Long, Int>()
        fun edgeKey(a: Int, b: Int): Long {
            val low = min(a, b); val high = max(a, b)
            return (low.toLong() shl 32) or high.toLong()
        }
        mesh.indices.chunked(3).forEach { tri ->
            val (a, b, c) = tri
            neighbors[a].add(b); neighbors[a].add(c)
            neighbors[b].add(a); neighbors[b].add(c)
            neighbors[c].add(a); neighbors[c].add(b)
            listOf(a to b, b to c, c to a).forEach { (u, v) ->
                val key = edgeKey(u, v)
                edgeUse[key] = (edgeUse[key] ?: 0) + 1
            }
        }
        // Keep open borders and explicitly creased edges fixed: smoothing must not
        // pull silhouette boundaries inward or erase authored hard-surface creases.
        val protectedVertices = linkedSetOf<Int>()
        edgeUse.filterValues { it == 1 }.keys.forEach { key ->
            protectedVertices.add((key shr 32).toInt())
            protectedVertices.add(key.toInt())
        }
        mesh.creaseWeights.filterValues { it > 0f }.keys.forEach { key ->
            protectedVertices.add((key shr 32).toInt())
            protectedVertices.add(key.toInt())
        }
        val updated = mesh.vertices.mapIndexed { index, point ->
            val distance = center?.let { sqrt((point.x-it.x).pow(2) + (point.y-it.y).pow(2) + (point.z-it.z).pow(2)) } ?: 0f
            if (distance > radius || neighbors[index].isEmpty() || index in protectedVertices) point else {
                val adjacent = neighbors[index].map { mesh.vertices[it] }
                val average = Float3(
                    adjacent.map { it.x }.average().toFloat(),
                    adjacent.map { it.y }.average().toFloat(),
                    adjacent.map { it.z }.average().toFloat()
                )
                val falloff = if (center == null) 1f else (1f - distance / radius).coerceIn(0f, 1f)
                val amount = strength * falloff
                Float3(point.x + (average.x-point.x)*amount, point.y + (average.y-point.y)*amount, point.z + (average.z-point.z)*amount)
            }
        }
        // copy(vertices=...) intentionally retains quadFaces and creaseWeights.
        return mesh.copy(vertices = updated)
    }

    fun subdivide(mesh: EditableMesh): EditableMesh {
        require(mesh.vertices.size < 50_000) { "Subdivide is limited to meshes below 50,000 vertices." }
        val vertices = mesh.vertices.toMutableList()
        val midpointCache = hashMapOf<Long, Int>()
        fun midpoint(a: Int, b: Int): Int {
            val low = min(a, b); val high = max(a, b)
            val key = (low.toLong() shl 32) or high.toLong()
            return midpointCache.getOrPut(key) {
                val p = mesh.vertices[a]; val q = mesh.vertices[b]
                vertices.add(Float3((p.x+q.x)*0.5f, (p.y+q.y)*0.5f, (p.z+q.z)*0.5f))
                vertices.lastIndex
            }
        }
        val indices = ArrayList<Int>(mesh.indices.size * 4)
        mesh.indices.chunked(3).forEach { tri ->
            val a=tri[0]; val b=tri[1]; val c=tri[2]
            val ab=midpoint(a,b); val bc=midpoint(b,c); val ca=midpoint(c,a)
            indices.addAll(listOf(a,ab,ca, ab,b,bc, ca,bc,c, ab,bc,ca))
        }
        val subdivided = EditableMesh(vertices, indices)
        return if (mesh.uvSets.isEmpty()) subdivided else MeshAttributeTransfer.transfer(mesh, subdivided).mesh
    }

    /** Locally increases triangle density around the brush before applying a sculpt stroke. */
    fun applyDynamicBrush(mesh: EditableMesh, center: Float3, radius: Float, strength: Float, brush: MeshSculptBrush): EditableMesh {
        require(radius.isFinite() && radius > 0f && strength.isFinite() && strength in 0f..2f)
        val dense = subdivideNear(mesh, center, radius, maxVertices = 100_000)
        return applyBrush(dense, center, radius, strength, brush)
    }

    fun subdivideNear(mesh: EditableMesh, center: Float3, radius: Float, maxVertices: Int = 100_000): EditableMesh {
        require(radius.isFinite() && radius > 0f && maxVertices in mesh.vertices.size..100_000)
        fun edgeKey(a: Int,b: Int): Long {
            val lo=min(a,b); val hi=max(a,b)
            return (lo.toLong() shl 32) or hi.toLong()
        }
        val splitEdges=linkedSetOf<Long>()
        mesh.indices.chunked(3).forEach { tri ->
            val p=mesh.vertices[tri[0]]; val q=mesh.vertices[tri[1]]; val r=mesh.vertices[tri[2]]
            val cx=(p.x+q.x+r.x)/3f; val cy=(p.y+q.y+r.y)/3f; val cz=(p.z+q.z+r.z)/3f
            val distance=sqrt((cx-center.x).pow(2)+(cy-center.y).pow(2)+(cz-center.z).pow(2))
            val longest=maxOf(
                sqrt((p.x-q.x).pow(2)+(p.y-q.y).pow(2)+(p.z-q.z).pow(2)),
                sqrt((q.x-r.x).pow(2)+(q.y-r.y).pow(2)+(q.z-r.z).pow(2)),
                sqrt((r.x-p.x).pow(2)+(r.y-p.y).pow(2)+(r.z-p.z).pow(2))
            )
            if(distance<=radius+longest*.5f && longest>radius*.18f) {
                splitEdges.add(edgeKey(tri[0],tri[1]))
                splitEdges.add(edgeKey(tri[1],tri[2]))
                splitEdges.add(edgeKey(tri[2],tri[0]))
            }
        }
        if(splitEdges.isEmpty()) return mesh
        val vertices=mesh.vertices.toMutableList()
        val midpointCache=hashMapOf<Long,Int>()
        fun midpoint(a:Int,b:Int):Int {
            val key=edgeKey(a,b)
            return midpointCache.getOrPut(key) {
                require(vertices.size<maxVertices) { "Dynamic topology reached its vertex safety limit." }
                val p=mesh.vertices[a]; val q=mesh.vertices[b]
                vertices.add(Float3((p.x+q.x)*.5f,(p.y+q.y)*.5f,(p.z+q.z)*.5f))
                vertices.lastIndex
            }
        }
        val indices=mutableListOf<Int>()
        mesh.indices.chunked(3).forEach { tri ->
            val a=tri[0]; val b=tri[1]; val c=tri[2]
            val ab=if(edgeKey(a,b) in splitEdges) midpoint(a,b) else -1
            val bc=if(edgeKey(b,c) in splitEdges) midpoint(b,c) else -1
            val ca=if(edgeKey(c,a) in splitEdges) midpoint(c,a) else -1
            val count=listOf(ab,bc,ca).count { it>=0 }
            when(count) {
                0 -> indices.addAll(tri)
                1 -> when {
                    ab>=0 -> indices.addAll(listOf(a,ab,c, ab,b,c))
                    bc>=0 -> indices.addAll(listOf(b,bc,a, bc,c,a))
                    else -> indices.addAll(listOf(c,ca,b, ca,a,b))
                }
                2 -> when {
                    ab>=0 && bc>=0 -> indices.addAll(listOf(b,bc,ab, a,ab,c, ab,bc,c))
                    bc>=0 && ca>=0 -> indices.addAll(listOf(c,ca,bc, b,bc,a, bc,ca,a))
                    else -> indices.addAll(listOf(a,ab,ca, c,ca,b, ca,ab,b))
                }
                else -> indices.addAll(listOf(a,ab,ca, ab,b,bc, ca,bc,c, ab,bc,ca))
            }
        }
        val subdivided = EditableMesh(vertices,indices)
        return if (mesh.uvSets.isEmpty()) subdivided else MeshAttributeTransfer.transfer(mesh, subdivided).mesh
    }

    /** Extrudes one selected triangle face along its geometric normal, adding a closed triangular prism. */
    fun extrudeFace(mesh: EditableMesh, triangleIndex: Int, distance: Float): EditableMesh {
        require(triangleIndex in 0 until mesh.triangleCount)
        require(distance.isFinite() && distance > 0f && distance <= 100f)
        val offset=triangleIndex*3
        val a=mesh.indices[offset]; val b=mesh.indices[offset+1]; val c=mesh.indices[offset+2]
        val pa=mesh.vertices[a]; val pb=mesh.vertices[b]; val pc=mesh.vertices[c]
        val u=Float3(pb.x-pa.x,pb.y-pa.y,pb.z-pa.z)
        val v=Float3(pc.x-pa.x,pc.y-pa.y,pc.z-pa.z)
        val n=Float3(u.y*v.z-u.z*v.y,u.z*v.x-u.x*v.z,u.x*v.y-u.y*v.x)
        val length=sqrt(n.x*n.x+n.y*n.y+n.z*n.z).coerceAtLeast(.000001f)
        val dx=n.x/length*distance; val dy=n.y/length*distance; val dz=n.z/length*distance
        val vertices=mesh.vertices.toMutableList()
        val na=vertices.size; vertices.add(Float3(mesh.vertices[a].x+dx,mesh.vertices[a].y+dy,mesh.vertices[a].z+dz))
        val nb=vertices.size; vertices.add(Float3(mesh.vertices[b].x+dx,mesh.vertices[b].y+dy,mesh.vertices[b].z+dz))
        val nc=vertices.size; vertices.add(Float3(mesh.vertices[c].x+dx,mesh.vertices[c].y+dy,mesh.vertices[c].z+dz))
        val indices=mesh.indices.toMutableList()
        indices.addAll(listOf(na,nb,nc, a,na,nb, a,nb,b, b,nb,nc, b,nc,c, c,nc,na, c,na,a))
        return EditableMesh(vertices,indices)
    }

    /** Cuts a continuous plane through an interior edge and splits every intersected triangle. */
    fun loopCut(mesh: EditableMesh, vertexA: Int, vertexB: Int): EditableMesh {
        require(vertexA in mesh.vertices.indices && vertexB in mesh.vertices.indices && vertexA != vertexB)
        val adjacent=mesh.indices.chunked(3).filter { it.contains(vertexA) && it.contains(vertexB) }
        require(adjacent.size==2) { "Loop Cut requires an interior edge shared by two triangles." }
        val p=mesh.vertices[vertexA]; val q=mesh.vertices[vertexB]
        val edgeDirection=normalizeVector(Float3(q.x-p.x,q.y-p.y,q.z-p.z))
        val planePoint=Float3((p.x+q.x)*.5f,(p.y+q.y)*.5f,(p.z+q.z)*.5f)
        // The selected edge sets the cut direction; the cut plane crosses its midpoint
        // and spans the rest of the mesh perpendicular to that edge.
        val planeNormal=edgeDirection
        val signed=mesh.vertices.map { v ->
            (v.x-planePoint.x)*planeNormal.x+(v.y-planePoint.y)*planeNormal.y+(v.z-planePoint.z)*planeNormal.z
        }
        val vertices=mesh.vertices.toMutableList()
        val intersectionCache=hashMapOf<Long,Int>()
        fun edgeKey(a:Int,b:Int):Long {
            val lo=min(a,b); val hi=max(a,b)
            return (lo.toLong() shl 32) or hi.toLong()
        }
        fun intersection(a:Int,b:Int):Int {
            val key=edgeKey(a,b)
            return intersectionCache.getOrPut(key) {
                val da=signed[a]; val db=signed[b]
                val t=(da/(da-db)).coerceIn(0f,1f)
                val va=mesh.vertices[a]; val vb=mesh.vertices[b]
                vertices.add(Float3(va.x+(vb.x-va.x)*t,va.y+(vb.y-va.y)*t,va.z+(vb.z-va.z)*t))
                vertices.lastIndex
            }
        }
        fun clip(tri:List<Int>,positive:Boolean):List<Int> {
            val polygon=mutableListOf<Int>()
            tri.indices.forEach { i ->
                val current=tri[i]; val next=tri[(i+1)%3]
                val dc=signed[current]; val dn=signed[next]
                val currentInside=if(positive) dc>=-0.00001f else dc<=0.00001f
                if(currentInside) polygon.add(current)
                if((dc>0.00001f && dn< -0.00001f)||(dc< -0.00001f && dn>0.00001f)) {
                    polygon.add(intersection(current,next))
                }
            }
            return polygon.distinct()
        }
        val indices=mutableListOf<Int>()
        fun appendPolygon(polygon:List<Int>) {
            if(polygon.size<3) return
            for(i in 1 until polygon.lastIndex) {
                val a=polygon[0]; val b=polygon[i]; val c=polygon[i+1]
                if(a!=b && b!=c && c!=a) indices.addAll(listOf(a,b,c))
            }
        }
        mesh.indices.chunked(3).forEach { tri ->
            val values=tri.map { signed[it] }
            val hasPositive=values.any { it>0.00001f }
            val hasNegative=values.any { it< -0.00001f }
            if(hasPositive && hasNegative) {
                appendPolygon(clip(tri,true))
                appendPolygon(clip(tri,false))
            } else indices.addAll(tri)
        }
        if(indices.size<=mesh.indices.size) {
            val midpoint=vertices.size
            vertices.add(Float3((p.x+q.x)*.5f,(p.y+q.y)*.5f,(p.z+q.z)*.5f))
            val split=mutableListOf<Int>()
            mesh.indices.chunked(3).forEach { tri ->
                val a=tri[0]; val b=tri[1]; val c=tri[2]
                when {
                    (a==vertexA && b==vertexB)||(a==vertexB && b==vertexA) -> split.addAll(listOf(a,midpoint,c,midpoint,b,c))
                    (b==vertexA && c==vertexB)||(b==vertexB && c==vertexA) -> split.addAll(listOf(b,midpoint,a,midpoint,c,a))
                    (c==vertexA && a==vertexB)||(c==vertexB && a==vertexA) -> split.addAll(listOf(c,midpoint,b,midpoint,a,b))
                    else -> split.addAll(tri)
                }
            }
            return EditableMesh(vertices,split)
        }
        return EditableMesh(vertices,indices)
    }

    private fun normalizeVector(value:Float3):Float3 {
        val length=sqrt(value.x*value.x+value.y*value.y+value.z*value.z)
        require(length>0.000001f) { "Cannot determine a stable loop-cut direction from this edge." }
        return Float3(value.x/length,value.y/length,value.z/length)
    }

    /** Merges a selected vertex group at its centroid and removes degenerate triangles. */
    fun mergeVertices(mesh: EditableMesh, selected: Set<Int>): EditableMesh {
        require(selected.size >= 2 && selected.all { it in mesh.vertices.indices })
        val center=Float3(
            selected.map { mesh.vertices[it].x }.average().toFloat(),
            selected.map { mesh.vertices[it].y }.average().toFloat(),
            selected.map { mesh.vertices[it].z }.average().toFloat()
        )
        val first=selected.minOrNull()!!
        val remap=IntArray(mesh.vertices.size) { it }
        selected.forEach { remap[it]=first }
        val vertices=mesh.vertices.toMutableList()
        vertices[first]=center
        val indices=mutableListOf<Int>()
        mesh.indices.chunked(3).forEach { tri ->
            val a=remap[tri[0]]; val b=remap[tri[1]]; val c=remap[tri[2]]
            if(a!=b && b!=c && c!=a) indices.addAll(listOf(a,b,c))
        }
        val used=indices.toSet()
        val compact=mutableListOf<Float3>()
        val compactMap=IntArray(vertices.size) { -1 }
        vertices.indices.filter { it in used && it !in selected || it==first && first in used }.forEach { old ->
            compactMap[old]=compact.size; compact.add(vertices[old])
        }
        val compactIndices=indices.map { compactMap[it] }
        require(compact.size >= 4 && compactIndices.size >= 6) { "Merge would leave too little mesh geometry." }
        return EditableMesh(compact,compactIndices)
    }

    /** Bevels an interior edge by offsetting its two endpoints into both adjacent faces and bridging the strip. */
    fun bevelEdge(mesh: EditableMesh, vertexA: Int, vertexB: Int, amount: Float): EditableMesh {
        require(amount.isFinite() && amount in 0.01f..0.49f)
        require(vertexA in mesh.vertices.indices && vertexB in mesh.vertices.indices && vertexA != vertexB)
        val adjacent=mesh.indices.chunked(3).filter { it.contains(vertexA) && it.contains(vertexB) }
        require(adjacent.size == 2) { "Bevel requires an interior edge shared by exactly two triangles." }
        val vertices=mesh.vertices.toMutableList()
        val replacement=mutableMapOf<String,List<Int>>()
        val sidePairs=mutableListOf<Pair<Int,Int>>()
        adjacent.forEach { tri ->
            val forward=(tri[0]==vertexA && tri[1]==vertexB) ||
                (tri[1]==vertexA && tri[2]==vertexB) ||
                (tri[2]==vertexA && tri[0]==vertexB)
            val startOld=if(forward) vertexA else vertexB
            val endOld=if(forward) vertexB else vertexA
            val opposite=tri.first { it!=vertexA && it!=vertexB }
            val start=mesh.vertices[startOld]; val end=mesh.vertices[endOld]; val c=mesh.vertices[opposite]
            val startNew=vertices.size
            vertices.add(Float3(start.x+(c.x-start.x)*amount,start.y+(c.y-start.y)*amount,start.z+(c.z-start.z)*amount))
            val endNew=vertices.size
            vertices.add(Float3(end.x+(c.x-end.x)*amount,end.y+(c.y-end.y)*amount,end.z+(c.z-end.z)*amount))
            sidePairs.add(startNew to endNew)
            replacement[tri.joinToString(",")]=listOf(
                startNew,endNew,opposite,
                startOld,startNew,endNew,
                startOld,endNew,endOld
            )
        }
        val indices=mutableListOf<Int>()
        mesh.indices.chunked(3).forEach { tri ->
            val repl=replacement[tri.joinToString(",")]
            if(repl==null) indices.addAll(tri) else indices.addAll(repl)
        }
        val (a1,b1)=sidePairs[0]; val (a2,b2)=sidePairs[1]
        indices.addAll(listOf(a1,b1,b2,a1,b2,a2))
        return EditableMesh(vertices,indices)
    }

    fun vertexNormals(mesh: EditableMesh): List<Float3> {
        val sums = Array(mesh.vertices.size) { FloatArray(3) }
        mesh.indices.chunked(3).forEach { tri ->
            val a=mesh.vertices[tri[0]]; val b=mesh.vertices[tri[1]]; val c=mesh.vertices[tri[2]]
            val ux=b.x-a.x; val uy=b.y-a.y; val uz=b.z-a.z
            val vx=c.x-a.x; val vy=c.y-a.y; val vz=c.z-a.z
            val nx=uy*vz-uz*vy; val ny=uz*vx-ux*vz; val nz=ux*vy-uy*vx
            tri.forEach { i -> sums[i][0]+=nx; sums[i][1]+=ny; sums[i][2]+=nz }
        }
        return sums.map { n ->
            val length=sqrt(n[0]*n[0]+n[1]*n[1]+n[2]*n[2]).coerceAtLeast(0.000001f)
            Float3(n[0]/length,n[1]/length,n[2]/length)
        }
    }

    private fun uvSphere(rings: Int, sectors: Int): EditableMesh {
        val vertices=mutableListOf<Float3>()
        val shared=hashMapOf<Triple<Int,Int,Int>,Int>()
        fun vertex(point:Float3):Int {
            val key=Triple((point.x*1_000_000f).roundToInt(),(point.y*1_000_000f).roundToInt(),(point.z*1_000_000f).roundToInt())
            return shared.getOrPut(key) { vertices.add(point); vertices.lastIndex }
        }
        val grid=Array(rings+1){IntArray(sectors+1)}
        for(r in 0..rings) {
            val phi=PI.toFloat()*r/rings
            for(s in 0..sectors) {
                val theta=2f*PI.toFloat()*s/sectors
                grid[r][s]=vertex(Float3(-0.5f*sin(phi)*cos(theta),0.5f*cos(phi),0.5f*sin(phi)*sin(theta)))
            }
        }
        val faces=mutableListOf<List<Int>>()
        for(r in 0 until rings) for(s in 0 until sectors) {
            val a=grid[r][s];val b=grid[r+1][s]
            val nextA=grid[r][s+1];val nextB=grid[r+1][s+1]
            val face=listOf(a,b,nextB,nextA).distinct()
            if(face.size>=3) faces.add(face)
        }
        val indices=mutableListOf<Int>()
        faces.forEach{f->for(i in 1 until f.lastIndex)indices.addAll(listOf(f[0],f[i],f[i+1]))}
        return EditableMesh(vertices,indices,faces)
    }

    private fun capsule(hemisphereSteps: Int, sectors: Int): EditableMesh {
        val radius=.35f
        val halfCylinder=.5f
        val rings=mutableListOf<Pair<Float,Float>>()
        for(step in 0..hemisphereSteps) {
            val angle=PI.toFloat()*.5f*step/hemisphereSteps
            rings+=(halfCylinder+radius*cos(angle)) to (radius*sin(angle))
        }
        for(step in 1..hemisphereSteps) {
            val amount=step.toFloat()/hemisphereSteps
            rings+=(halfCylinder-2f*halfCylinder*amount) to radius
        }
        for(step in 1..hemisphereSteps) {
            val angle=PI.toFloat()*.5f+PI.toFloat()*.5f*step/hemisphereSteps
            rings+=(-halfCylinder+radius*cos(angle)) to (radius*sin(angle))
        }
        val vertices=mutableListOf<Float3>()
        val shared=hashMapOf<Triple<Int,Int,Int>,Int>()
        fun vertex(point:Float3):Int {
            val key=Triple((point.x*1_000_000f).roundToInt(),(point.y*1_000_000f).roundToInt(),(point.z*1_000_000f).roundToInt())
            return shared.getOrPut(key) { vertices.add(point); vertices.lastIndex }
        }
        val grid=Array(rings.size){IntArray(sectors+1)}
        rings.forEachIndexed{ring,pair->
            val(y,ringRadius)=pair
            for(sector in 0..sectors){
                val angle=2f*PI.toFloat()*sector/sectors
                grid[ring][sector]=vertex(Float3(ringRadius*cos(angle),y,ringRadius*sin(angle)))
            }
        }
        val faces=mutableListOf<List<Int>>()
        for(ring in 0 until rings.lastIndex)for(sector in 0 until sectors){
            val a=grid[ring][sector];val b=grid[ring+1][sector]
            val nextA=grid[ring][sector+1];val nextB=grid[ring+1][sector+1]
            val face=listOf(a,b,nextB,nextA).distinct()
            if(face.size>=3)faces.add(face)
        }
        val indices=mutableListOf<Int>()
        faces.forEach{f->for(i in 1 until f.lastIndex)indices.addAll(listOf(f[0],f[i],f[i+1]))}
        return EditableMesh(vertices,indices,faces)
    }

    private fun gridPlane(n: Int): EditableMesh {
        val vertices = (0..n).flatMap { z -> (0..n).map { x -> Float3(x.toFloat()/n-0.5f,0f,z.toFloat()/n-0.5f) } }
        val indices = mutableListOf<Int>()
        val quads = mutableListOf<List<Int>>()
        for (z in 0 until n) for (x in 0 until n) {
            val a=z*(n+1)+x; val b=a+n+1
            val aRight=a+1; val bRight=b+1
            indices.addAll(listOf(a,b,aRight,aRight,b,bRight))
            quads.add(listOf(a,aRight,bRight,b))
        }
        return EditableMesh(vertices, indices, quads)
    }

    private fun cube(n: Int): EditableMesh {
        val vertices=mutableListOf<Float3>()
        val indices=mutableListOf<Int>()
        val quadFaces=mutableListOf<List<Int>>()
        val shared=hashMapOf<Triple<Int,Int,Int>,Int>()
        fun vertex(point:Float3):Int {
            val key=Triple((point.x*n).roundToInt(),(point.y*n).roundToInt(),(point.z*n).roundToInt())
            return shared.getOrPut(key) {
                vertices.add(point)
                vertices.lastIndex
            }
        }
        val faces=listOf(
            Triple(Float3(0.5f,0f,0f),Float3(0f,0f,-1f),Float3(0f,1f,0f)),
            Triple(Float3(-0.5f,0f,0f),Float3(0f,0f,1f),Float3(0f,1f,0f)),
            Triple(Float3(0f,0.5f,0f),Float3(1f,0f,0f),Float3(0f,0f,-1f)),
            Triple(Float3(0f,-0.5f,0f),Float3(1f,0f,0f),Float3(0f,0f,1f)),
            Triple(Float3(0f,0f,0.5f),Float3(1f,0f,0f),Float3(0f,1f,0f)),
            Triple(Float3(0f,0f,-0.5f),Float3(-1f,0f,0f),Float3(0f,1f,0f))
        )
        faces.forEach { (origin,u,v) ->
            val faceIndices=ArrayList<Int>((n+1)*(n+1))
            for(y in 0..n) for(x in 0..n) {
                val fx=x.toFloat()/n-0.5f; val fy=y.toFloat()/n-0.5f
                faceIndices.add(vertex(Float3(origin.x+u.x*fx+v.x*fy,origin.y+u.y*fx+v.y*fy,origin.z+u.z*fx+v.z*fy)))
            }
            for(y in 0 until n) for(x in 0 until n) {
                val a=faceIndices[y*(n+1)+x]
                val b=faceIndices[(y+1)*(n+1)+x]
                val aRight=faceIndices[y*(n+1)+x+1]
                val bRight=faceIndices[(y+1)*(n+1)+x+1]
                indices.addAll(listOf(a,aRight,b,aRight,bRight,b))
                quadFaces.add(listOf(a,aRight,bRight,b))
            }
        }
        return EditableMesh(vertices,indices,quadFaces)
    }

    private fun cylinder(n: Int): EditableMesh {
        val vertices=mutableListOf<Float3>()
        val indices=mutableListOf<Int>()
        val polygonFaces=mutableListOf<List<Int>>()
        val rings=Array(2){IntArray(n+1)}
        val shared=hashMapOf<Triple<Int,Int,Int>,Int>()
        fun vertex(point:Float3):Int {
            val key=Triple((point.x*1_000_000f).roundToInt(),(point.y*1_000_000f).roundToInt(),(point.z*1_000_000f).roundToInt())
            return shared.getOrPut(key){vertices.add(point);vertices.lastIndex}
        }
        for(y in 0..1)for(i in 0..n){
            val angle=2f*PI.toFloat()*i/n
            rings[y][i]=vertex(Float3(.5f*cos(angle),y.toFloat()-.5f,.5f*sin(angle)))
        }
        for(i in 0 until n){
            val a=rings[0][i];val b=rings[1][i]
            val nextA=rings[0][i+1];val nextB=rings[1][i+1]
            polygonFaces.add(listOf(a,b,nextB,nextA))
            indices.addAll(listOf(a,b,nextA,nextA,b,nextB))
        }
        polygonFaces.add((0 until n).map{rings[0][it]})
        polygonFaces.add((0 until n).reversed().map{rings[1][it]})
        val bottom=vertices.size;vertices.add(Float3(0f,-.5f,0f))
        val top=vertices.size;vertices.add(Float3(0f,.5f,0f))
        for(i in 0 until n){
            indices.addAll(listOf(bottom,rings[0][i],rings[0][i+1]))
            indices.addAll(listOf(top,rings[1][i+1],rings[1][i]))
        }
        return EditableMesh(vertices,indices,polygonFaces)
    }
}
