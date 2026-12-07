package com.devimpact.gamestudio.core

import kotlin.math.*

/** Editable triangle mesh stored in the scene document; positions are object-local. */
@kotlinx.serialization.Serializable
data class EditableMesh(
    val vertices: List<Float3>,
    val indices: List<Int>
) {
    init {
        require(vertices.size in 4..100_000) { "Editable mesh must contain 4–100,000 vertices." }
        require(indices.size >= 6 && indices.size % 3 == 0) { "Mesh indices must describe triangles." }
        require(indices.all { it in vertices.indices }) { "Mesh contains an out-of-range vertex index." }
        require(vertices.all { listOf(it.x, it.y, it.z).all { value -> value.isFinite() } }) { "Mesh vertices must be finite." }
    }

    val triangleCount: Int get() = indices.size / 3
}

enum class SculptBrush { INFLATE, DEFLATE, SMOOTH, FLATTEN, PINCH }

/** CPU mesh editing operations. Every operation returns a new mesh and never mutates its input. */
object MeshSculpting {
    fun createFromPrimitive(type: GameObjectType, resolution: Int = 12): EditableMesh {
        val n = resolution.coerceIn(4, 32)
        return when (type) {
            GameObjectType.PLANE -> gridPlane(n)
            GameObjectType.SPHERE -> uvSphere(n, n * 2)
            GameObjectType.CAPSULE, GameObjectType.CHARACTER -> capsule(n, n * 2)
            GameObjectType.CYLINDER -> cylinder(n)
            else -> cube(n)
        }
    }

    fun applyBrush(
        mesh: EditableMesh,
        center: Float3,
        radius: Float,
        strength: Float,
        brush: SculptBrush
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
                    SculptBrush.INFLATE, SculptBrush.DEFLATE -> {
                        val sign = if (brush == SculptBrush.INFLATE) 1f else -1f
                        val normal = normals[index]
                        Float3(point.x + normal.x * amount * sign, point.y + normal.y * amount * sign, point.z + normal.z * amount * sign)
                    }
                    SculptBrush.PINCH -> Float3(
                        point.x - dx / max(distance, 0.0001f) * amount,
                        point.y - dy / max(distance, 0.0001f) * amount,
                        point.z - dz / max(distance, 0.0001f) * amount
                    )
                    SculptBrush.FLATTEN -> Float3(point.x, point.y + (center.y - point.y) * amount, point.z)
                    SculptBrush.SMOOTH -> point
                }
            }
        }
        return if (brush == SculptBrush.SMOOTH) smooth(mesh, radius, strength.coerceAtMost(1f), center) else mesh.copy(vertices = updated)
    }

    fun smooth(mesh: EditableMesh, radius: Float = 100f, strength: Float = 0.5f, center: Float3? = null): EditableMesh {
        require(radius.isFinite() && radius > 0f && strength.isFinite() && strength in 0f..1f)
        val neighbors = Array(mesh.vertices.size) { linkedSetOf<Int>() }
        mesh.indices.chunked(3).forEach { tri ->
            val (a, b, c) = tri
            neighbors[a].add(b); neighbors[a].add(c)
            neighbors[b].add(a); neighbors[b].add(c)
            neighbors[c].add(a); neighbors[c].add(b)
        }
        val updated = mesh.vertices.mapIndexed { index, point ->
            val distance = center?.let { sqrt((point.x-it.x).pow(2) + (point.y-it.y).pow(2) + (point.z-it.z).pow(2)) } ?: 0f
            if (distance > radius || neighbors[index].isEmpty()) point else {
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
        return EditableMesh(vertices, indices)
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
        val vertices = mutableListOf<Float3>()
        for (r in 0..rings) {
            val phi = PI.toFloat() * r / rings
            for (s in 0..sectors) {
                val theta = 2f * PI.toFloat() * s / sectors
                vertices += Float3(-0.5f*sin(phi)*cos(theta), 0.5f*cos(phi), 0.5f*sin(phi)*sin(theta))
            }
        }
        val indices = mutableListOf<Int>()
        for (r in 0 until rings) for (s in 0 until sectors) {
            val a=r*(sectors+1)+s; val b=a+sectors+1
            if (r != 0) indices.addAll(listOf(a,b,a+1))
            if (r != rings-1) indices.addAll(listOf(a+1,b,b+1))
        }
        return EditableMesh(vertices, indices)
    }

    private fun capsule(hemisphereSteps: Int, sectors: Int): EditableMesh {
        val radius = 0.35f
        val halfCylinder = 0.5f
        val rings = mutableListOf<Pair<Float, Float>>()
        for (step in 0..hemisphereSteps) {
            val angle = (PI.toFloat() * 0.5f) * step / hemisphereSteps
            rings += (halfCylinder + radius * cos(angle)) to (radius * sin(angle))
        }
        for (step in 1..hemisphereSteps) {
            val amount = step.toFloat() / hemisphereSteps
            rings += (halfCylinder - 2f * halfCylinder * amount) to radius
        }
        for (step in 1..hemisphereSteps) {
            val angle = (PI.toFloat() * 0.5f) + (PI.toFloat() * 0.5f) * step / hemisphereSteps
            rings += (-halfCylinder + radius * cos(angle)) to (radius * sin(angle))
        }
        val vertices = mutableListOf<Float3>()
        rings.forEach { (y, ringRadius) ->
            for (sector in 0..sectors) {
                val angle = 2f * PI.toFloat() * sector / sectors
                vertices += Float3(ringRadius * cos(angle), y, ringRadius * sin(angle))
            }
        }
        val indices = mutableListOf<Int>()
        for (ring in 0 until rings.lastIndex) for (sector in 0 until sectors) {
            val a = ring * (sectors + 1) + sector
            val b = a + sectors + 1
            indices.addAll(listOf(a, b, a + 1, a + 1, b, b + 1))
        }
        return EditableMesh(vertices, indices)
    }

    private fun gridPlane(n: Int): EditableMesh {
        val vertices = (0..n).flatMap { z -> (0..n).map { x -> Float3(x.toFloat()/n-0.5f,0f,z.toFloat()/n-0.5f) } }
        val indices = mutableListOf<Int>()
        for (z in 0 until n) for (x in 0 until n) {
            val a=z*(n+1)+x; val b=a+n+1
            indices.addAll(listOf(a,b,a+1,a+1,b,b+1))
        }
        return EditableMesh(vertices, indices)
    }

    private fun cube(n: Int): EditableMesh {
        val vertices=mutableListOf<Float3>(); val indices=mutableListOf<Int>()
        val faces=listOf(
            Triple(Float3(0.5f,0f,0f),Float3(0f,0f,-1f),Float3(0f,1f,0f)),
            Triple(Float3(-0.5f,0f,0f),Float3(0f,0f,1f),Float3(0f,1f,0f)),
            Triple(Float3(0f,0.5f,0f),Float3(1f,0f,0f),Float3(0f,0f,-1f)),
            Triple(Float3(0f,-0.5f,0f),Float3(1f,0f,0f),Float3(0f,0f,1f)),
            Triple(Float3(0f,0f,0.5f),Float3(1f,0f,0f),Float3(0f,1f,0f)),
            Triple(Float3(0f,0f,-0.5f),Float3(-1f,0f,0f),Float3(0f,1f,0f))
        )
        faces.forEach { (origin,u,v) ->
            val base=vertices.size
            for (y in 0..n) for (x in 0..n) {
                val fx=x.toFloat()/n-0.5f; val fy=y.toFloat()/n-0.5f
                vertices += Float3(origin.x+u.x*fx+v.x*fy,origin.y+u.y*fx+v.y*fy,origin.z+u.z*fx+v.z*fy)
            }
            for (y in 0 until n) for (x in 0 until n) {
                val a=base+y*(n+1)+x; val b=a+n+1
                indices.addAll(listOf(a,a+1,b,a+1,b+1,b))
            }
        }
        return EditableMesh(vertices,indices)
    }

    private fun cylinder(n: Int): EditableMesh {
        val vertices=mutableListOf<Float3>(); val indices=mutableListOf<Int>()
        for (y in 0..1) for (i in 0..n) {
            val a=2f*PI.toFloat()*i/n
            vertices += Float3(0.5f*cos(a),y.toFloat()-0.5f,0.5f*sin(a))
        }
        for (i in 0 until n) {
            val a=i; val b=i+n+1
            indices.addAll(listOf(a,b,a+1,a+1,b,b+1))
        }
        val bottom=vertices.size; vertices += Float3(0f,-0.5f,0f)
        val top=vertices.size; vertices += Float3(0f,0.5f,0f)
        for(i in 0 until n) { indices.addAll(listOf(bottom,i,i+1)); indices.addAll(listOf(top,n+2+i,n+1+i)) }
        return EditableMesh(vertices,indices)
    }
}