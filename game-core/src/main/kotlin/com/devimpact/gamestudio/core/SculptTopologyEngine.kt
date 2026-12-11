package com.devimpact.gamestudio.core

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

data class SculptVector3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(v: SculptVector3) = SculptVector3(x+v.x,y+v.y,z+v.z)
    operator fun minus(v: SculptVector3) = SculptVector3(x-v.x,y-v.y,z-v.z)
    operator fun times(s: Float) = SculptVector3(x*s,y*s,z*s)
    operator fun div(s: Float) = SculptVector3(x/s,y/s,z/s)
    fun dot(v: SculptVector3)=x*v.x+y*v.y+z*v.z
    fun cross(v: SculptVector3)=SculptVector3(y*v.z-z*v.y,z*v.x-x*v.z,x*v.y-y*v.x)
    fun lengthSquared()=dot(this)
    fun length()=sqrt(lengthSquared())
    fun normalized()=length().takeIf { it>1e-8f }?.let { this/it } ?: ZERO
    companion object { val ZERO=SculptVector3(0f,0f,0f) }
}

/** Persistent polygon control cage; face indices refer to a shared vertex array. */
data class SculptMesh(val vertices: List<SculptVector3>, val faces: List<List<Int>>, val revision: Long=0L) {
    init {
        require(vertices.isNotEmpty()) { "A sculpt mesh must contain vertices." }
        require(faces.isNotEmpty()) { "A sculpt mesh must contain faces." }
        require(vertices.all { it.x.isFinite() && it.y.isFinite() && it.z.isFinite() }) { "Mesh positions must be finite." }
        faces.forEachIndexed { faceIndex, face ->
            require(face.size>=3) { "Face $faceIndex has fewer than three corners." }
            require(face.distinct().size==face.size) { "Face $faceIndex repeats a vertex." }
            require(face.all { it in vertices.indices }) { "Face $faceIndex references a missing vertex." }
        }
    }
    val vertexCount get()=vertices.size
    val faceCount get()=faces.size
    val edgeCount get()=edgeUseCounts().size
    val triangleCount get()=faces.sumOf { it.size-2 }
    internal fun edgeUseCounts(): Map<Long,Int> {
        val counts=linkedMapOf<Long,Int>()
        faces.forEach { f -> f.indices.forEach { i ->
            val key=edgeKey(f[i],f[(i+1)%f.size])
            counts[key]=(counts[key] ?: 0)+1
        } }
        return counts
    }
    companion object {
        internal fun edgeKey(a:Int,b:Int):Long {
            val lo=min(a,b); val hi=max(a,b)
            return (lo.toLong() shl 32) or (hi.toLong() and 0xffffffffL)
        }
    }
}

enum class SculptBrush { DRAW, INFLATE, SMOOTH, FLATTEN, GRAB, PINCH }
data class SculptBrushSettings(
    val radius:Float,val strength:Float,val brush:SculptBrush=SculptBrush.DRAW,
    val planeNormal:SculptVector3=SculptVector3(0f,1f,0f),val symmetryX:Boolean=false
) {
    init {
        require(radius.isFinite() && radius>0f) { "Brush radius must be positive and finite." }
        require(strength.isFinite() && strength in -1f..1f) { "Brush strength must be between -1 and 1." }
        require(planeNormal.lengthSquared()>1e-8f) { "Flatten plane normal must not be zero." }
    }
}
data class TopologyValidation(val isValid:Boolean,val boundaryEdgeCount:Int,val nonManifoldEdgeCount:Int,val degenerateFaceIndices:List<Int>,val errors:List<String>)

/** Immutable, undo-friendly sculpt and polygon topology operations on actual mesh data. */
object SculptTopologyEngine {
    fun validate(mesh:SculptMesh,requireClosed:Boolean=false):TopologyValidation {
        val counts=mesh.edgeUseCounts()
        val boundary=counts.values.count { it==1 }
        val nonManifold=counts.values.count { it>2 }
        val degenerate=mesh.faces.indices.filter { faceNormal(mesh,it).lengthSquared()<1e-12f }
        val errors=buildList {
            if(nonManifold>0) add("$nonManifold edge(s) are shared by more than two faces.")
            if(degenerate.isNotEmpty()) add("${degenerate.size} face(s) have zero area.")
            if(requireClosed && boundary>0) add("Mesh has $boundary boundary edge(s); a closed surface is required.")
        }
        return TopologyValidation(errors.isEmpty(),boundary,nonManifold,degenerate,errors)
    }
    fun faceNormal(mesh:SculptMesh,faceIndex:Int):SculptVector3 {
        val f=mesh.faces[faceIndex]; var n=SculptVector3.ZERO
        f.indices.forEach { i ->
            val a=mesh.vertices[f[i]]; val b=mesh.vertices[f[(i+1)%f.size]]
            n+=SculptVector3((a.y-b.y)*(a.z+b.z),(a.z-b.z)*(a.x+b.x),(a.x-b.x)*(a.y+b.y))
        }
        return n.normalized()
    }
    fun vertexNormals(mesh:SculptMesh):List<SculptVector3> {
        val sums=MutableList(mesh.vertexCount) { SculptVector3.ZERO }
        mesh.faces.forEachIndexed { fi,f -> val n=faceNormal(mesh,fi); f.forEach { sums[it]=sums[it]+n } }
        return sums.map { it.normalized() }
    }
    fun sculpt(mesh:SculptMesh,center:SculptVector3,settings:SculptBrushSettings):SculptMesh {
        val normals=vertexNormals(mesh); val adjacency=vertexAdjacency(mesh)
        val mirrored=SculptVector3(-center.x,center.y,center.z); val plane=settings.planeNormal.normalized()
        val edited=mesh.vertices.mapIndexed { index,p ->
            fun falloff(origin:SculptVector3):Float {
                val d=(p-origin).length(); if(d>=settings.radius) return 0f
                val t=d/settings.radius
                return exp((-4.5f*t*t).toDouble()).toFloat()*(1f-t*t)
            }
            val w=max(falloff(center),if(settings.symmetryX) falloff(mirrored) else 0f)
            if(w<=0f) return@mapIndexed p
            when(settings.brush) {
                SculptBrush.DRAW,SculptBrush.INFLATE -> p+normals[index]*(settings.strength*w)
                SculptBrush.GRAB -> p+SculptVector3(0f,settings.strength*w,0f)
                SculptBrush.SMOOTH -> {
                    val ns=adjacency[index]
                    if(ns.isEmpty()) p else {
                        val avg=ns.map { mesh.vertices[it] }.reduce { a,b -> a+b }/ns.size.toFloat()
                        p+(avg-p)*(kotlin.math.abs(settings.strength)*w)
                    }
                }
                SculptBrush.FLATTEN -> p-plane*((p-center).dot(plane)*settings.strength.coerceIn(0f,1f)*w)
                SculptBrush.PINCH -> p+(center-p)*(settings.strength.coerceIn(0f,1f)*w)
            }
        }
        return mesh.copy(vertices=edited,revision=mesh.revision+1)
    }
    /** Shared-edge polygon subdivision: one midpoint per edge and one center per face. */
    fun subdivide(mesh:SculptMesh):SculptMesh {
        val vertices=mesh.vertices.toMutableList(); val edges=mutableMapOf<Long,Int>()
        val centers=mesh.faces.map { f ->
            vertices.add(f.map { mesh.vertices[it] }.reduce { a,b -> a+b }/f.size.toFloat()); vertices.lastIndex
        }
        fun midpoint(a:Int,b:Int):Int {
            val key=SculptMesh.edgeKey(a,b)
            return edges.getOrPut(key) { vertices.add((mesh.vertices[a]+mesh.vertices[b])*0.5f); vertices.lastIndex }
        }
        val faces=mutableListOf<List<Int>>()
        mesh.faces.forEachIndexed { fi,f -> f.indices.forEach { i ->
            val c=f[i]; val n=f[(i+1)%f.size]; val p=f[(i-1+f.size)%f.size]
            faces.add(listOf(c,midpoint(c,n),centers[fi],midpoint(p,c)))
        } }
        return SculptMesh(vertices,faces,mesh.revision+1)
    }
    /** Extrudes selected faces and creates side-wall quads along the selected-region border. */
    fun extrudeFaces(mesh:SculptMesh,selectedFaces:Set<Int>,distance:Float):SculptMesh {
        require(selectedFaces.isNotEmpty()) { "Select at least one face to extrude." }
        require(selectedFaces.all { it in mesh.faces.indices }) { "Selection contains an invalid face index." }
        require(distance.isFinite() && distance!=0f) { "Extrusion distance must be finite and non-zero." }
        val selected=selectedFaces.sorted(); val selectedVertices=selected.flatMap { mesh.faces[it] }.toSet()
        val normal=selected.map { faceNormal(mesh,it) }.reduce { a,b -> a+b }.normalized()
        require(normal.lengthSquared()>1e-8f) { "Cannot extrude a degenerate face region." }
        val vertices=mesh.vertices.toMutableList()
        val duplicates=selectedVertices.associateWith { old -> vertices.add(mesh.vertices[old]+normal*distance); vertices.lastIndex }
        val faces=mesh.faces.filterIndexed { i,_ -> i !in selectedFaces }.toMutableList()
        selected.forEach { i -> faces.add(mesh.faces[i].map { duplicates.getValue(it) }) }
        val border=mutableMapOf<Long,Pair<Pair<Int,Int>,Int>>()
        selected.forEach { fi -> val f=mesh.faces[fi]; f.indices.forEach { i ->
            val a=f[i]; val b=f[(i+1)%f.size]; val key=SculptMesh.edgeKey(a,b); val old=border[key]
            border[key]=(a to b) to ((old?.second ?: 0)+1)
        } }
        border.values.filter { it.second==1 }.forEach { (edge,_) ->
            val (a,b)=edge; faces.add(listOf(a,b,duplicates.getValue(b),duplicates.getValue(a)))
        }
        return SculptMesh(vertices,faces,mesh.revision+1)
    }
    /** Insets selected polygons by creating an inner loop and a quad ring. */
    fun insetFaces(mesh:SculptMesh,selectedFaces:Set<Int>,amount:Float):SculptMesh {
        require(selectedFaces.isNotEmpty()) { "Select at least one face to inset." }
        require(selectedFaces.all { it in mesh.faces.indices }) { "Selection contains an invalid face index." }
        require(amount.isFinite() && amount in 0f..0.49f) { "Inset amount must be between 0 and 0.49." }
        val vertices=mesh.vertices.toMutableList(); val faces=mutableListOf<List<Int>>()
        mesh.faces.forEachIndexed { index,f ->
            if(index !in selectedFaces) faces.add(f) else {
                val center=f.map { mesh.vertices[it] }.reduce { a,b -> a+b }/f.size.toFloat()
                val inner=f.map { old -> vertices.add(center+(mesh.vertices[old]-center)*(1f-amount)); vertices.lastIndex }
                f.indices.forEach { i -> val n=(i+1)%f.size; faces.add(listOf(f[i],f[n],inner[n],inner[i])) }
                faces.add(inner)
            }
        }
        return SculptMesh(vertices,faces,mesh.revision+1)
    }
    fun triangulate(mesh:SculptMesh):Pair<List<SculptVector3>,List<Int>> {
        val indices=mutableListOf<Int>()
        mesh.faces.forEach { f -> for(i in 1 until f.size-1) { indices.add(f[0]); indices.add(f[i]); indices.add(f[i+1]) } }
        return mesh.vertices to indices
    }
    private fun vertexAdjacency(mesh:SculptMesh):List<Set<Int>> {
        val neighbours=List(mesh.vertexCount) { linkedSetOf<Int>() }
        mesh.faces.forEach { f -> f.indices.forEach { i ->
            val a=f[i]; val b=f[(i+1)%f.size]; neighbours[a].add(b); neighbours[b].add(a)
        } }
        return neighbours
    }
}
