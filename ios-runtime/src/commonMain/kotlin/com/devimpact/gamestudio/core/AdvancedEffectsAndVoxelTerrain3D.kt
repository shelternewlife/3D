package com.devimpact.gamestudio.core

import kotlin.math.*

/** Camera-facing quad data for soft particle sprites. Vertices are world-space and UV-mapped. */
data class ParticleBillboardBatch3D(
    val positions: FloatArray,
    val uvs: FloatArray,
    val colors: FloatArray,
    val indices: IntArray
)

/** Builds real camera-facing quads instead of volumetric cubes. */
object ParticleBillboardBuilder3D {
    fun build(particles: List<ParticleEffect3D>, cameraRight: Vec3, cameraUp: Vec3): ParticleBillboardBatch3D {
        val right = normalized(cameraRight)
        val up = normalized(cameraUp)
        val positions = FloatArray(particles.size * 12)
        val uvs = FloatArray(particles.size * 8)
        val colors = FloatArray(particles.size * 16)
        val indices = IntArray(particles.size * 6)
        particles.forEachIndexed { i, p ->
            val angle = p.rotationRadians
            val c = cos(angle); val s = sin(angle)
            val r = right * c + up * s
            val u = up * c - right * s
            val half = p.size * (if (p.kind == ParticleEffectKind.SMOKE || p.kind == ParticleEffectKind.DUST) 0.7f + p.normalizedAge * 0.9f else 1f)
            val rx = r * half
            val uy = u * half
            val corners = arrayOf(p.position - rx - uy, p.position + rx - uy, p.position + rx + uy, p.position - rx + uy)
            corners.forEachIndexed { j, v ->
                val o = i * 12 + j * 3
                positions[o] = v.x; positions[o + 1] = v.y; positions[o + 2] = v.z
                val uv = when (j) { 0 -> floatArrayOf(0f, 0f); 1 -> floatArrayOf(1f, 0f); 2 -> floatArrayOf(1f, 1f); else -> floatArrayOf(0f, 1f) }
                uvs[i * 8 + j * 2] = uv[0]; uvs[i * 8 + j * 2 + 1] = uv[1]
                val co = i * 16 + j * 4
                colors[co] = p.color.x; colors[co + 1] = p.color.y; colors[co + 2] = p.color.z; colors[co + 3] = p.alpha
            }
            val b = i * 4; val k = i * 6
            indices[k] = b; indices[k + 1] = b + 1; indices[k + 2] = b + 2
            indices[k + 3] = b; indices[k + 4] = b + 2; indices[k + 5] = b + 3
        }
        return ParticleBillboardBatch3D(positions, uvs, colors, indices)
    }

    private fun normalized(v: Vec3): Vec3 {
        val length = sqrt(v.x * v.x + v.y * v.y + v.z * v.z).coerceAtLeast(0.000001f)
        return Vec3(v.x / length, v.y / length, v.z / length)
    }
}

/** One electrically connected bolt, represented by a triangulated ribbon with optional branches. */
data class LightningMesh3D(val positions: FloatArray, val colors: FloatArray, val indices: IntArray)

/** Deterministic lightning geometry generator; call regenerate to animate flicker. */
class LightningArcSystem3D(seed: Long = 0x51A7L) {
    private var state = seed
    fun generate(start: Vec3, end: Vec3, segments: Int = 18, amplitude: Float = 0.7f,
                 width: Float = 0.045f, branches: Int = 2, flicker: Float = 1f): LightningMesh3D {
        require(segments in 2..256 && branches in 0..16)
        require(amplitude.isFinite() && amplitude >= 0f && width.isFinite() && width > 0f && flicker.isFinite())
        val axis = end - start
        val length = sqrt(axis.x * axis.x + axis.y * axis.y + axis.z * axis.z).coerceAtLeast(0.0001f)
        val direction = Vec3(axis.x / length, axis.y / length, axis.z / length)
        val reference = if (abs(direction.y) < 0.9f) Vec3(0f, 1f, 0f) else Vec3(1f, 0f, 0f)
        val side = normalized(cross(direction, reference))
        val other = normalized(cross(direction, side))
        val points = ArrayList<Vec3>()
        for (i in 0..segments) {
            val t = i.toFloat() / segments
            val envelope = sin(t * Math.PI).toFloat()
            points += start + axis * t + side * (signed() * amplitude * envelope * flicker) +
                other * (signed() * amplitude * 0.55f * envelope * flicker)
        }
        val allSegments = mutableListOf<Pair<Vec3, Vec3>>()
        for (i in 0 until points.lastIndex) allSegments += points[i] to points[i + 1]
        repeat(branches) {
            val originIndex = 1 + (unit() * (segments - 1)).toInt()
            val origin = points[originIndex]
            val target = origin + side * (signed() * amplitude * 2.5f) + other * (signed() * amplitude * 2f) +
                direction * (length * (0.08f + unit() * 0.2f))
            val middle = origin + (target - origin) * 0.55f + side * (signed() * amplitude * 0.45f)
            allSegments += origin to middle
            allSegments += middle to target
        }
        val positions = FloatArray(allSegments.size * 6 * 3)
        val colors = FloatArray(allSegments.size * 6 * 4)
        val indices = IntArray(allSegments.size * 6)
        allSegments.forEachIndexed { i, segment ->
            val tangent = normalized(segment.second - segment.first)
            val ribbonSide = normalized(cross(tangent, reference)) * width
            val a0 = segment.first - ribbonSide; val a1 = segment.first + ribbonSide
            val b0 = segment.second - ribbonSide; val b1 = segment.second + ribbonSide
            val vertices = arrayOf(a0, a1, b1, a0, b1, b0)
            vertices.forEachIndexed { j, v ->
                val o = (i * 6 + j) * 3
                positions[o] = v.x; positions[o + 1] = v.y; positions[o + 2] = v.z
                val c = (i * 6 + j) * 4
                val core = if (j % 3 == 1) 1f else 0.72f
                colors[c] = 0.28f * core; colors[c + 1] = 0.72f * core
                colors[c + 2] = 1f; colors[c + 3] = 0.92f
                indices[i * 6 + j] = i * 6 + j
            }
        }
        return LightningMesh3D(positions, colors, indices)
    }

    private fun unit(): Float { state = state * 6364136223846793005L + 1442695040888963407L; return ((state ushr 40) and 0xFFFFFF).toFloat() / 0xFFFFFF }
    private fun signed() = unit() * 2f - 1f
    private fun normalized(v: Vec3): Vec3 { val l = sqrt(v.x*v.x+v.y*v.y+v.z*v.z).coerceAtLeast(0.000001f); return Vec3(v.x/l,v.y/l,v.z/l) }
    private fun cross(a: Vec3,b: Vec3) = Vec3(a.y*b.z-a.z*b.y,a.z*b.x-a.x*b.z,a.x*b.y-a.y*b.x)
}

/** Editable solid voxel volume. Surface meshing omits internal faces, allowing tunnels and caves. */
class VoxelTerrain3D(
    val sizeX: Int, val sizeY: Int, val sizeZ: Int,
    val voxelSize: Float = 1f,
    val origin: Vec3 = Vec3()
) {
    private val voxels: IntArray
    var revision: Long = 0L
        private set
    init {
        require(sizeX in 2..128 && sizeY in 2..128 && sizeZ in 2..128)
        require(voxelSize.isFinite() && voxelSize > 0f)
        voxels = IntArray(sizeX * sizeY * sizeZ)
    }
    fun fill(material: Int = 1, predicate: (Int, Int, Int) -> Boolean = { _, _, _ -> true }): VoxelTerrain3D {
        require(material in 0..255)
        for (z in 0 until sizeZ) for (y in 0 until sizeY) for (x in 0 until sizeX)
            if (predicate(x,y,z)) voxels[index(x,y,z)] = material
        revision++
        return this
    }
    fun setVoxel(x: Int, y: Int, z: Int, material: Int): VoxelTerrain3D {
        require(x in 0 until sizeX && y in 0 until sizeY && z in 0 until sizeZ && material in 0..255)
        voxels[index(x,y,z)] = material; revision++; return this
    }
    fun voxelAt(x: Int,y: Int,z: Int): Int {
        if (x !in 0 until sizeX || y !in 0 until sizeY || z !in 0 until sizeZ) return 0
        return voxels[index(x,y,z)]
    }
    /** Carves a spherical cavity or tunnel segment through solid voxels. */
    fun carveSphere(center: Vec3, radius: Float): VoxelTerrain3D {
        require(radius.isFinite() && radius > 0f)
        val cx = (center.x-origin.x)/voxelSize; val cy=(center.y-origin.y)/voxelSize; val cz=(center.z-origin.z)/voxelSize
        val r = radius / voxelSize
        for (z in max(0,floor(cz-r).toInt())..min(sizeZ-1,ceil(cz+r).toInt()))
            for (y in max(0,floor(cy-r).toInt())..min(sizeY-1,ceil(cy+r).toInt()))
                for (x in max(0,floor(cx-r).toInt())..min(sizeX-1,ceil(cx+r).toInt())) {
                    val dx=x+0.5f-cx; val dy=y+0.5f-cy; val dz=z+0.5f-cz
                    if (dx*dx+dy*dy+dz*dz <= r*r) voxels[index(x,y,z)] = 0
                }
        revision++; return this
    }
    fun carveTunnel(start: Vec3, end: Vec3, radius: Float, step: Float = voxelSize * 0.5f): VoxelTerrain3D {
        require(step.isFinite() && step > 0f && radius > 0f)
        val dx=end.x-start.x; val dy=end.y-start.y; val dz=end.z-start.z
        val length=sqrt(dx*dx+dy*dy+dz*dz)
        val count=ceil(length/step).toInt().coerceAtLeast(1)
        for (i in 0..count) { val t=i.toFloat()/count; carveSphere(Vec3(start.x+dx*t,start.y+dy*t,start.z+dz*t),radius) }
        return this
    }
    fun buildSurfaceMesh(): VoxelSurfaceMesh3D {
        val positions=ArrayList<Float>(); val normals=ArrayList<Float>(); val materials=ArrayList<Float>(); val indices=ArrayList<Int>()
        val dirs=arrayOf(intArrayOf(1,0,0),intArrayOf(-1,0,0),intArrayOf(0,1,0),intArrayOf(0,-1,0),intArrayOf(0,0,1),intArrayOf(0,0,-1))
        val corners=arrayOf(
            arrayOf(floatArrayOf(1f,0f,0f),floatArrayOf(1f,1f,0f),floatArrayOf(1f,1f,1f),floatArrayOf(1f,0f,1f)),
            arrayOf(floatArrayOf(0f,0f,1f),floatArrayOf(0f,1f,1f),floatArrayOf(0f,1f,0f),floatArrayOf(0f,0f,0f)),
            arrayOf(floatArrayOf(0f,1f,1f),floatArrayOf(1f,1f,1f),floatArrayOf(1f,1f,0f),floatArrayOf(0f,1f,0f)),
            arrayOf(floatArrayOf(0f,0f,0f),floatArrayOf(1f,0f,0f),floatArrayOf(1f,0f,1f),floatArrayOf(0f,0f,1f)),
            arrayOf(floatArrayOf(0f,0f,1f),floatArrayOf(1f,0f,1f),floatArrayOf(1f,1f,1f),floatArrayOf(0f,1f,1f)),
            arrayOf(floatArrayOf(1f,0f,0f),floatArrayOf(0f,0f,0f),floatArrayOf(0f,1f,0f),floatArrayOf(1f,1f,0f))
        )
        for(z in 0 until sizeZ) for(y in 0 until sizeY) for(x in 0 until sizeX) {
            val material=voxelAt(x,y,z); if(material==0) continue
            for(face in 0..5) {
                val d=dirs[face]; if(voxelAt(x+d[0],y+d[1],z+d[2])!=0) continue
                val base=positions.size/3
                for(corner in 0..3) {
                    val p=corners[face][corner]
                    positions += origin.x+(x+p[0])*voxelSize
                    positions += origin.y+(y+p[1])*voxelSize
                    positions += origin.z+(z+p[2])*voxelSize
                    normals += d[0].toFloat(); normals += d[1].toFloat(); normals += d[2].toFloat()
                    materials += material.toFloat()
                }
                indices += base; indices += base+1; indices += base+2
                indices += base; indices += base+2; indices += base+3
            }
        }
        return VoxelSurfaceMesh3D(positions.toFloatArray(),normals.toFloatArray(),materials.toFloatArray(),indices.toIntArray(),revision)
    }
    private fun index(x:Int,y:Int,z:Int)=(z*sizeY+y)*sizeX+x
}

data class VoxelSurfaceMesh3D(
    val positions: FloatArray, val normals: FloatArray, val materialIds: FloatArray,
    val indices: IntArray, val revision: Long
)
