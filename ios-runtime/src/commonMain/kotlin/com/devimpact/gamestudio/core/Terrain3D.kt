package com.devimpact.gamestudio.core

import kotlin.math.*

enum class TerrainSculptMode { RAISE_LOWER, FLATTEN, SMOOTH }
enum class TerrainMaterialLayer { GRASS, ROCK, SAND, SNOW }

data class TerrainMeshData(
    val positions: FloatArray,
    val normals: FloatArray,
    val uvs: FloatArray,
    val materialWeights: FloatArray,
    val indices: IntArray,
    val revision: Long
)

/** Editable height-field terrain with deterministic noise generation, sculpting and four blended material layers. */
class Terrain3D(
    val width: Float,
    val depth: Float,
    val resolutionX: Int = 96,
    val resolutionZ: Int = 96
) {
    private val heights: FloatArray
    private val weights: FloatArray
    var revision: Long = 0L
        private set

    init {
        require(width.isFinite() && depth.isFinite() && width > 0f && depth > 0f)
        require(resolutionX in 2..512 && resolutionZ in 2..512)
        heights = FloatArray((resolutionX + 1) * (resolutionZ + 1))
        weights = FloatArray(heights.size * 4)
        for (i in heights.indices) weights[i * 4] = 1f
    }

    fun generate(seed: Long = 0x7E22L, amplitude: Float = 5f, frequency: Float = 0.035f, octaves: Int = 4): Terrain3D {
        require(amplitude.isFinite() && amplitude >= 0f && frequency.isFinite() && frequency > 0f)
        require(octaves in 1..8)
        for (z in 0..resolutionZ) for (x in 0..resolutionX) {
            var sum = 0f
            var norm = 0f
            var amp = 1f
            var freq = frequency
            repeat(octaves) { octave ->
                sum += valueNoise((x * width / resolutionX) * freq, (z * depth / resolutionZ) * freq, seed + octave * 7919L) * amp
                norm += amp
                amp *= 0.5f
                freq *= 2f
            }
            heights[index(x, z)] = (sum / norm) * amplitude
        }
        revision++
        return this
    }

    fun heightAt(worldX: Float, worldZ: Float): Float {
        val gx = ((worldX / width + 0.5f) * resolutionX).coerceIn(0f, resolutionX.toFloat())
        val gz = ((worldZ / depth + 0.5f) * resolutionZ).coerceIn(0f, resolutionZ.toFloat())
        val x0 = floor(gx).toInt().coerceAtMost(resolutionX - 1)
        val z0 = floor(gz).toInt().coerceAtMost(resolutionZ - 1)
        val tx = gx - x0
        val tz = gz - z0
        val a = lerp(heights[index(x0, z0)], heights[index(x0 + 1, z0)], tx)
        val b = lerp(heights[index(x0, z0 + 1)], heights[index(x0 + 1, z0 + 1)], tx)
        return lerp(a, b, tz)
    }

    fun sculpt(centerX: Float, centerZ: Float, radius: Float, strength: Float, mode: TerrainSculptMode, targetHeight: Float = heightAt(centerX, centerZ)): Terrain3D {
        require(listOf(centerX, centerZ, radius, strength, targetHeight).all { it.isFinite() })
        require(radius > 0f && strength in -20f..20f)
        val before = heights.copyOf()
        for (z in 0..resolutionZ) for (x in 0..resolutionX) {
            val px = x * width / resolutionX - width * 0.5f
            val pz = z * depth / resolutionZ - depth * 0.5f
            val distance = hypot(px - centerX, pz - centerZ)
            if (distance >= radius) continue
            val t = 1f - distance / radius
            val falloff = t * t * (3f - 2f * t)
            val i = index(x, z)
            heights[i] = when (mode) {
                TerrainSculptMode.RAISE_LOWER -> before[i] + strength * falloff
                TerrainSculptMode.FLATTEN -> before[i] + (targetHeight - before[i]) * (abs(strength).coerceIn(0f, 1f) * falloff)
                TerrainSculptMode.SMOOTH -> {
                    var total = 0f
                    var count = 0
                    for (nz in (z - 1).coerceAtLeast(0)..(z + 1).coerceAtMost(resolutionZ))
                        for (nx in (x - 1).coerceAtLeast(0)..(x + 1).coerceAtMost(resolutionX)) {
                            total += before[index(nx, nz)]
                            count++
                        }
                    before[i] + (total / count - before[i]) * (abs(strength).coerceIn(0f, 1f) * falloff)
                }
            }
        }
        revision++
        return this
    }

    fun paintMaterial(centerX: Float, centerZ: Float, radius: Float, layer: TerrainMaterialLayer, strength: Float): Terrain3D {
        require(centerX.isFinite() && centerZ.isFinite() && radius.isFinite() && radius > 0f)
        require(strength.isFinite() && strength in 0f..1f)
        val target = layer.ordinal
        for (z in 0..resolutionZ) for (x in 0..resolutionX) {
            val px = x * width / resolutionX - width * 0.5f
            val pz = z * depth / resolutionZ - depth * 0.5f
            val distance = hypot(px - centerX, pz - centerZ)
            if (distance >= radius) continue
            val falloff = 1f - distance / radius
            val amount = strength * falloff * falloff * (3f - 2f * falloff)
            val base = index(x, z) * 4
            for (channel in 0..3) weights[base + channel] *= 1f - amount
            weights[base + target] += amount
            var sum = 0f
            for (channel in 0..3) sum += weights[base + channel]
            for (channel in 0..3) weights[base + channel] /= sum.coerceAtLeast(0.000001f)
        }
        revision++
        return this
    }

    fun materialWeightsAt(x: Int, z: Int): FloatArray {
        require(x in 0..resolutionX && z in 0..resolutionZ)
        val start = index(x, z) * 4
        return weights.copyOfRange(start, start + 4)
    }

    fun buildMesh(): TerrainMeshData {
        val count = heights.size
        val positions = FloatArray(count * 3)
        val normals = FloatArray(count * 3)
        val uvs = FloatArray(count * 2)
        for (z in 0..resolutionZ) for (x in 0..resolutionX) {
            val i = index(x, z)
            val px = x * width / resolutionX - width * 0.5f
            val pz = z * depth / resolutionZ - depth * 0.5f
            val left = heights[index((x - 1).coerceAtLeast(0), z)]
            val right = heights[index((x + 1).coerceAtMost(resolutionX), z)]
            val down = heights[index(x, (z - 1).coerceAtLeast(0))]
            val up = heights[index(x, (z + 1).coerceAtMost(resolutionZ))]
            val normal = normalize(Vec3(left - right, 2f * width / resolutionX, down - up))
            positions[i * 3] = px
            positions[i * 3 + 1] = heights[i]
            positions[i * 3 + 2] = pz
            normals[i * 3] = normal.x
            normals[i * 3 + 1] = normal.y
            normals[i * 3 + 2] = normal.z
            uvs[i * 2] = x.toFloat() / resolutionX
            uvs[i * 2 + 1] = z.toFloat() / resolutionZ
        }
        val indices = IntArray(resolutionX * resolutionZ * 6)
        var cursor = 0
        for (z in 0 until resolutionZ) for (x in 0 until resolutionX) {
            val a = index(x, z); val b = index(x + 1, z); val c = index(x + 1, z + 1); val d = index(x, z + 1)
            indices[cursor++] = a; indices[cursor++] = d; indices[cursor++] = b
            indices[cursor++] = b; indices[cursor++] = d; indices[cursor++] = c
        }
        return TerrainMeshData(positions, normals, uvs, weights.copyOf(), indices, revision)
    }

    private fun index(x: Int, z: Int) = z * (resolutionX + 1) + x
    private fun valueNoise(x: Float, z: Float, seed: Long): Float {
        val ix = floor(x).toInt(); val iz = floor(z).toInt()
        val fx = smooth(x - ix); val fz = smooth(z - iz)
        val a = hash(ix, iz, seed); val b = hash(ix + 1, iz, seed)
        val c = hash(ix, iz + 1, seed); val d = hash(ix + 1, iz + 1, seed)
        return lerp(lerp(a, b, fx), lerp(c, d, fx), fz) * 2f - 1f
    }
    private fun hash(x: Int, z: Int, seed: Long): Float {
        var value = seed xor (x.toLong() * -7046029254386353131L) xor (z.toLong() * -4658895280553007687L)
        value = (value xor (value ushr 30)) * -4658895280553007687L
        value = (value xor (value ushr 27)) * -7723592293110705685L
        value = value xor (value ushr 31)
        return ((value ushr 40) and 0xFFFFFF).toFloat() / 0xFFFFFF
    }
    private fun smooth(value: Float) = value * value * (3f - 2f * value)
    private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t
    private fun normalize(v: Vec3): Vec3 {
        val length = sqrt(v.x * v.x + v.y * v.y + v.z * v.z).coerceAtLeast(0.000001f)
        return Vec3(v.x / length, v.y / length, v.z / length)
    }
}
