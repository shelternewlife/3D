package com.devimpact.gamestudio.core

import kotlin.math.*

/** Polygon topology is authoritative here; triangle indices are generated only for rendering. */
@kotlinx.serialization.Serializable
data class QuadMesh(val vertices: List<Float3>, val faces: List<List<Int>>, val creaseWeights: Map<Long, Float> = emptyMap()) {
    init {
        require(vertices.size in 4..100_000)
        require(faces.isNotEmpty() && faces.all { it.size >= 3 && it.distinct().size == it.size && it.all { v -> v in vertices.indices } })
        require(vertices.all { it.x.isFinite() && it.y.isFinite() && it.z.isFinite() })
        require(creaseWeights.values.all { it.isFinite() && it in 0f..10f })
    }
    fun toEditableMesh(): EditableMesh {
        val out=mutableListOf<Int>()
        faces.forEach { f -> for(i in 1 until f.lastIndex) out.addAll(listOf(f[0],f[i],f[i+1])) }
        return EditableMesh(vertices,out,faces,creaseWeights)
    }
    fun edgeUseCounts(): Map<Long,Int> {
        val out=linkedMapOf<Long,Int>()
        faces.forEach { f -> f.indices.forEach { i -> val k=edgeKey(f[i],f[(i+1)%f.size]); out[k]=(out[k]?:0)+1 } }
        return out
    }
    companion object {
        fun edgeKey(a:Int,b:Int):Long { val lo=min(a,b); val hi=max(a,b); return (lo.toLong() shl 32) or (hi.toLong() and 0xffffffffL) }
        fun edgeA(k:Long)= (k ushr 32).toInt()
        fun edgeB(k:Long)= k.toInt()
        /** Rebuilds a quad when two adjacent triangles are nearly coplanar; otherwise keeps the polygon. */
        fun fromEditableMesh(mesh:EditableMesh, coplanarDot:Float=0.995f):QuadMesh {
            require(coplanarDot in -1f..1f)
            if(mesh.quadFaces.isNotEmpty()) return QuadMesh(mesh.vertices,mesh.quadFaces,mesh.creaseWeights)
            val tris=mesh.indices.chunked(3); val uses=linkedMapOf<Long,MutableList<Int>>()
            tris.forEachIndexed { fi,t -> t.indices.forEach { i -> uses.getOrPut(edgeKey(t[i],t[(i+1)%3])){mutableListOf()}.add(fi) } }
            val done=mutableSetOf<Int>(); val faces=mutableListOf<List<Int>>()
            fun normal(t:List<Int>):Float3 { val a=mesh.vertices[t[0]];val b=mesh.vertices[t[1]];val c=mesh.vertices[t[2]];val ux=b.x-a.x;val uy=b.y-a.y;val uz=b.z-a.z;val vx=c.x-a.x;val vy=c.y-a.y;val vz=c.z-a.z;val x=uy*vz-uz*vy;val y=uz*vx-ux*vz;val z=ux*vy-uy*vx;val len=sqrt(x*x+y*y+z*z).coerceAtLeast(1e-8f);return Float3(x/len,y/len,z/len) }
            tris.indices.forEach { i ->
                if(i in done) return@forEach
                val t=tris[i]; val n=normal(t)
                val match=t.indices.asSequence().map { edgeKey(t[it],t[(it+1)%3]) }
                    .mapNotNull { k -> uses[k]?.firstOrNull { it!=i }?.let { k to it } }
                    .firstOrNull { (_,j) -> val m=normal(tris[j]); j !in done && n.x*m.x+n.y*m.y+n.z*m.z>=coplanarDot }
                if(match==null) { faces.add(t);done.add(i) }
                else { val (k,j)=match;val a=edgeA(k);val b=edgeB(k);faces.add(listOf(t.first{it!=a&&it!=b},a,tris[j].first{it!=a&&it!=b},b));done.add(i);done.add(j) }
            }
            return QuadMesh(mesh.vertices,faces,mesh.creaseWeights)
        }
    }
}

/** Real polygon-level operations: edge flow, face dissolve/inset, loop bridge, knife and isotropic remesh. */
object QuadTopology {
    private fun key(a:Int,b:Int)=QuadMesh.edgeKey(a,b)
    private fun sub(a:Float3,b:Float3)=Float3(a.x-b.x,a.y-b.y,a.z-b.z)
    private fun dot(a:Float3,b:Float3)=a.x*b.x+a.y*b.y+a.z*b.z
    private fun cross(a:Float3,b:Float3)=Float3(a.y*b.z-a.z*b.y,a.z*b.x-a.x*b.z,a.x*b.y-a.y*b.x)
    private fun norm(a:Float3):Float3 { val n=sqrt(dot(a,a)).coerceAtLeast(1e-8f);return Float3(a.x/n,a.y/n,a.z/n) }
    private fun dist(a:Float3,b:Float3)=sqrt(dot(sub(a,b),sub(a,b)))
    private fun lerp(a:Float3,b:Float3,t:Float)=Float3(a.x+(b.x-a.x)*t,a.y+(b.y-a.y)*t,a.z+(b.z-a.z)*t)

    /** Selects a continuous quad edge loop by crossing each face through its opposite edge. */
    fun selectEdgeLoop(mesh:QuadMesh,a:Int,b:Int):List<Pair<Int,Int>> {
        require(a in mesh.vertices.indices && b in mesh.vertices.indices && a!=b)
        val seed=key(a,b);val uses=mesh.edgeUseCounts()
        require((uses[seed]?:0)>0) { "Selected edge does not exist." }
        val edgeFaces=linkedMapOf<Long,MutableList<Int>>()
        mesh.faces.forEachIndexed { fi,f -> f.indices.forEach { i -> edgeFaces.getOrPut(key(f[i],f[(i+1)%f.size])){mutableListOf()}.add(fi) } }
        val found=linkedSetOf<Long>();val queue=ArrayDeque<Long>();queue.add(seed)
        while(queue.isNotEmpty()) {
            val e=queue.removeFirst();if(!found.add(e)) continue
            edgeFaces[e].orEmpty().forEach { fi ->
                val f=mesh.faces[fi]
                if(f.size==4) {
                    val i=f.indices.first { key(f[it],f[(it+1)%4])==e }
                    val opposite=key(f[(i+2)%4],f[(i+3)%4])
                    if((uses[opposite]?:0)==2 && opposite !in found) queue.add(opposite)
                }
            }
        }
        return found.map { QuadMesh.edgeA(it) to QuadMesh.edgeB(it) }
    }

    /**
     * Inserts a continuous cut through a quad edge loop. Each traversed quad is split into
     * two quads; shared cut vertices are created once and reused by neighboring faces.
     */
    fun cutEdgeLoop(mesh: QuadMesh, edgeA: Int, edgeB: Int, factor: Float = 0.5f): QuadMesh {
        require(factor.isFinite() && factor in 0.05f..0.95f)
        val loop = selectEdgeLoop(mesh, edgeA, edgeB)
        val cutEdges = loop.map { key(it.first, it.second) }.toSet()
        val vertices = mesh.vertices.toMutableList()
        val cutVertices = hashMapOf<Long, Int>()
        fun pointOnEdge(a: Int, b: Int): Int {
            val k = key(a, b)
            return cutVertices.getOrPut(k) {
                val t = if (a <= b) factor else 1f - factor
                vertices.add(lerp(mesh.vertices[a], mesh.vertices[b], t))
                vertices.lastIndex
            }
        }
        val output = mutableListOf<List<Int>>()
        mesh.faces.forEach { face ->
            if (face.size == 4) {
                val crossed = face.indices.firstOrNull { i -> key(face[i], face[(i + 1) % 4]) in cutEdges }
                if (crossed != null) {
                    val i = crossed
                    val a = face[i]; val b = face[(i + 1) % 4]
                    val c = face[(i + 2) % 4]; val d = face[(i + 3) % 4]
                    val onSelected = pointOnEdge(a, b)
                    val onOpposite = pointOnEdge(c, d)
                    output.add(listOf(a, onSelected, onOpposite, d))
                    output.add(listOf(onSelected, b, c, onOpposite))
                    return@forEach
                }
            }
            output.add(face)
        }
        require(output.size > mesh.faces.size) { "The selected edge loop did not cross any quad faces." }
        return QuadMesh(vertices, output)
    }

    /** Removes an interior edge and joins its adjacent faces into one polygon. */
    fun dissolveEdge(mesh:QuadMesh,a:Int,b:Int):QuadMesh {
        val k=key(a,b)
        val adjacent=mesh.faces.indices.filter { fi -> mesh.faces[fi].indices.any { i -> key(mesh.faces[fi][i],mesh.faces[fi][(i+1)%mesh.faces[fi].size])==k } }
        require(adjacent.size==2) { "Dissolve requires an interior edge shared by two faces." }
        val boundary=linkedMapOf<Long,Pair<Int,Int>>()
        adjacent.forEach { fi -> val f=mesh.faces[fi];f.indices.forEach { i -> val x=f[i];val y=f[(i+1)%f.size];if(key(x,y)!=k) boundary[key(x,y)]=x to y } }
        val next=boundary.values.groupBy({it.first},{it.second})
        require(next.values.all { it.size==1 }) { "Adjacent faces do not form a simple boundary." }
        val start=boundary.values.first().first;val loop=mutableListOf(start);var current=start
        repeat(boundary.size) {
            val target=next[current]?.singleOrNull() ?: throw IllegalArgumentException("Could not reconstruct face boundary.")
            if(target!=start) { loop.add(target);current=target }
        }
        require(loop.size>=3 && loop.distinct().size==loop.size) { "Dissolve would create invalid topology." }
        return QuadMesh(mesh.vertices,mesh.faces.filterIndexed { i,_->i !in adjacent }+listOf(loop))
    }

    /** Creates an inset face and a quad ring around its perimeter. */
    fun insetFace(mesh:QuadMesh,faceIndex:Int,amount:Float):QuadMesh {
        require(faceIndex in mesh.faces.indices && amount.isFinite() && amount in 0.01f..0.49f)
        val f=mesh.faces[faceIndex]
        val center=Float3(f.map{mesh.vertices[it].x}.average().toFloat(),f.map{mesh.vertices[it].y}.average().toFloat(),f.map{mesh.vertices[it].z}.average().toFloat())
        val vertices=mesh.vertices.toMutableList()
        val inner=f.map { v -> vertices.add(lerp(mesh.vertices[v],center,amount));vertices.lastIndex }
        val faces=mesh.faces.filterIndexed{i,_->i!=faceIndex}.toMutableList()
        f.indices.forEach { i -> val j=(i+1)%f.size;faces.add(listOf(f[i],f[j],inner[j],inner[i])) }
        faces.add(inner)
        return QuadMesh(vertices,faces)
    }

    /** Connects two ordered, equal-sized boundary loops with a continuous quad strip. */
    fun bridgeLoops(mesh:QuadMesh,first:List<Int>,second:List<Int>):QuadMesh {
        require(first.size>=3 && first.size==second.size && first.distinct().size==first.size && second.distinct().size==second.size)
        require((first+second).all{it in mesh.vertices.indices} && first.toSet().intersect(second.toSet()).isEmpty())
        val boundary=mesh.edgeUseCounts().filterValues{it==1}.keys
        fun valid(loop:List<Int>)=loop.indices.all{key(loop[it],loop[(it+1)%loop.size]) in boundary}
        require(valid(first)&&valid(second)) { "Bridge paths must both be boundary loops." }
        val n=first.size
        val direct=(0 until n).sumOf{dist(mesh.vertices[first[it]],mesh.vertices[second[it]]).toDouble()}
        val reversed=(0 until n).sumOf{dist(mesh.vertices[first[it]],mesh.vertices[second[(n-it)%n]]).toDouble()}
        val aligned=if(direct<=reversed) second else listOf(second[0])+second.drop(1).reversed()
        val faces=mesh.faces.toMutableList()
        for(i in 0 until n){val j=(i+1)%n;faces.add(listOf(first[i],first[j],aligned[j],aligned[i]))}
        return QuadMesh(mesh.vertices,faces)
    }

    /** Splits every polygon crossed by a world-space plane, welding intersections on shared edges. */
    fun knifeCut(mesh:QuadMesh,planePoint:Float3,planeNormal:Float3):QuadMesh {
        val n=norm(planeNormal);require(dot(n,n)>0.99f) { "Knife plane normal must be non-zero." }
        val signed=mesh.vertices.map{dot(sub(it,planePoint),n)};val vertices=mesh.vertices.toMutableList();val cache=hashMapOf<Long,Int>()
        fun hit(a:Int,b:Int):Int { val k=key(a,b);return cache.getOrPut(k){val da=signed[a];val db=signed[b];require(abs(da-db)>1e-8f);vertices.add(lerp(mesh.vertices[a],mesh.vertices[b],(da/(da-db)).coerceIn(0f,1f)));vertices.lastIndex} }
        fun clip(f:List<Int>,positive:Boolean):List<Int>{
            val out=mutableListOf<Int>()
            f.indices.forEach{i->val a=f[i];val b=f[(i+1)%f.size];val da=signed[a];val db=signed[b]
                if(if(positive) da>=-1e-6f else da<=1e-6f) out.add(a)
                if((da>1e-6f&&db< -1e-6f)||(da< -1e-6f&&db>1e-6f))out.add(hit(a,b))
            };return out.distinct()
        }
        val faces=mutableListOf<List<Int>>()
        mesh.faces.forEach{f->val d=f.map{signed[it]};if(d.any{it>1e-6f}&&d.any{it< -1e-6f}){val p=clip(f,true);val q=clip(f,false);if(p.size>=3)faces.add(p);if(q.size>=3)faces.add(q)}else faces.add(f)}
        return QuadMesh(vertices,faces)
    }

    /** Split long edges and collapse short interior edges over bounded relaxation passes. */
    fun remesh(mesh:QuadMesh,targetLength:Float,iterations:Int=2):QuadMesh {
        require(targetLength.isFinite()&&targetLength>1e-4f&&iterations in 1..8)
        var current=mesh
        repeat(iterations){current=splitLong(current,targetLength*4f/3f);current=collapseShort(current,targetLength*0.55f)}
        return current
    }
    private fun splitLong(mesh:QuadMesh,limit:Float):QuadMesh {
        val edgeFaces=linkedMapOf<Long,MutableList<Int>>()
        mesh.faces.forEachIndexed { fi,face ->
            face.indices.forEach { i -> edgeFaces.getOrPut(key(face[i],face[(i+1)%face.size])){mutableListOf()}.add(fi) }
        }
        val splitFaces=linkedSetOf<Int>()
        val queue=ArrayDeque<Int>()
        mesh.faces.forEachIndexed { fi,face ->
            if(face.indices.any { i -> dist(mesh.vertices[face[i]],mesh.vertices[face[(i+1)%face.size]])>limit }) {
                splitFaces.add(fi);queue.add(fi)
            }
        }
        // A face split propagates across shared edges so no adjacent face is left with a T-junction.
        while(queue.isNotEmpty()) {
            val fi=queue.removeFirst()
            val face=mesh.faces[fi]
            face.indices.forEach { i ->
                val edge=key(face[i],face[(i+1)%face.size])
                edgeFaces[edge].orEmpty().forEach { neighbor ->
                    if(splitFaces.add(neighbor)) queue.add(neighbor)
                }
            }
        }
        if(splitFaces.isEmpty()) return mesh
        val vertices=mesh.vertices.toMutableList()
        val mids=hashMapOf<Long,Int>()
        fun mid(a:Int,b:Int)=mids.getOrPut(key(a,b)){
            vertices.add(lerp(mesh.vertices[a],mesh.vertices[b],0.5f));vertices.lastIndex
        }
        val output=mutableListOf<List<Int>>()
        mesh.faces.forEachIndexed { fi,face ->
            if(fi !in splitFaces) { output.add(face);return@forEachIndexed }
            require(vertices.size+face.size+1<=100_000) { "Remesh reached the 100,000 vertex safety limit." }
            val edgeMids=face.indices.map { i -> mid(face[i],face[(i+1)%face.size]) }
            val centerPoint=Float3(
                face.map{mesh.vertices[it].x}.average().toFloat(),
                face.map{mesh.vertices[it].y}.average().toFloat(),
                face.map{mesh.vertices[it].z}.average().toFloat()
            )
            vertices.add(centerPoint)
            val center=vertices.lastIndex
            face.indices.forEach { i ->
                val previous=(i-1+face.size)%face.size
                output.add(listOf(face[i],edgeMids[i],center,edgeMids[previous]))
            }
        }
        return QuadMesh(vertices,output)
    }
    private fun collapseShort(mesh:QuadMesh,limit:Float):QuadMesh {
        val uses=mesh.edgeUseCounts()
        val remap=IntArray(mesh.vertices.size){it}
        val vertices=mesh.vertices.toMutableList()
        uses.keys.sorted().forEach { edge ->
            val a=remap[QuadMesh.edgeA(edge)]
            val b=remap[QuadMesh.edgeB(edge)]
            if(a==b || (uses[edge]?:0)!=2 || dist(vertices[a],vertices[b])>=limit) return@forEach
            val adjacent=mesh.faces.filter { face -> face.indices.any { i -> key(face[i],face[(i+1)%face.size])==edge } }
            fun faceNormal(face:List<Int>):Float3 {
                val p=mesh.vertices[face[0]];val q=mesh.vertices[face[1]];val r=mesh.vertices[face[2]]
                return norm(cross(sub(q,p),sub(r,p)))
            }
            // Preserve creases and silhouette features: collapse only nearly coplanar interior edges.
            if(adjacent.size!=2) return@forEach
            val n0=faceNormal(adjacent[0]);val n1=faceNormal(adjacent[1])
            if(dot(n0,n1)<0.72f) return@forEach
            // Do not collapse a short edge if any incident polygon would become degenerate.
            val safe=mesh.faces.all { face ->
                val mapped=face.map { remap[it] }
                if(a !in mapped && b !in mapped) true
                else mapped.map { v -> if(v==b) a else v }.distinct().size>=3
            }
            if(!safe) return@forEach
            vertices[a]=lerp(vertices[a],vertices[b],0.5f)
            remap.indices.filter { remap[it]==b }.forEach { remap[it]=a }
        }
        val faces=mesh.faces.mapNotNull { face ->
            val clean=face.map { remap[it] }.fold(mutableListOf<Int>()) { acc,v -> if(acc.lastOrNull()!=v) acc.add(v);acc }
                .let { if(it.size>1 && it.first()==it.last()) it.dropLast(1) else it }.distinct()
            clean.takeIf { it.size>=3 }
        }.distinct()
        val used=faces.flatten().toSet()
        require(used.size>=4 && faces.isNotEmpty()) { "Remesh would collapse the mesh below its minimum topology." }
        val compact=mutableListOf<Float3>()
        val map=IntArray(vertices.size){-1}
        used.sorted().forEach { old -> map[old]=compact.size;compact.add(vertices[old]) }
        return QuadMesh(compact,faces.map { face -> face.map { map[it] } })
    }
}
