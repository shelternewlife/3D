package com.devimpact.gamestudio.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Creates a real, multi-surface humanoid mesh as a standard glTF model.
 * The returned geometry is consumed by the same renderer and asset pipeline as imported models.
 */
object ProceduralCharacterGenerator {
    private data class Surface(val vertices: MutableList<GltfVertex> = mutableListOf(), val indices: MutableList<Int> = mutableListOf())
    private data class Slot(val name: String, val color: Vec3, val metallic: Float = 0f, val roughness: Float = 0.72f)

    fun create(
        style: CharacterStyle = CharacterStyle.REALISTIC,
        clothing: CharacterClothing = CharacterClothing.BLUE,
        skinTone: CharacterSkinTone = CharacterSkinTone.MEDIUM
    ): GltfModel {
        val cartoon = style == CharacterStyle.CARTOON
        val headScale = if (cartoon) 1.2f else 1f
        val skin = when (skinTone) {
            CharacterSkinTone.LIGHT -> Vec3(0.88f, 0.68f, 0.53f)
            CharacterSkinTone.MEDIUM -> Vec3(0.63f, 0.39f, 0.25f)
            CharacterSkinTone.DARK -> Vec3(0.29f, 0.15f, 0.09f)
        }
        val outfit = when (clothing) {
            CharacterClothing.RED -> Vec3(0.78f, 0.035f, 0.055f)
            CharacterClothing.BLACK -> Vec3(0.035f, 0.045f, 0.065f)
            CharacterClothing.WHITE -> Vec3(0.82f, 0.85f, 0.88f)
            CharacterClothing.GREEN -> Vec3(0.055f, 0.38f, 0.16f)
            CharacterClothing.BLUE -> Vec3(0.035f, 0.19f, 0.72f)
        }
        val slots = listOf(
            Slot("skin", skin, roughness = 0.82f),
            Slot("clothing", outfit, roughness = 0.62f),
            Slot("hair", Vec3(0.045f, 0.028f, 0.02f), roughness = 0.9f),
            Slot("eye-white", Vec3(0.94f, 0.94f, 0.9f), roughness = 0.22f),
            Slot("pupil", Vec3(0.025f, 0.018f, 0.015f), roughness = 0.16f),
            Slot("shoes", Vec3(0.045f, 0.05f, 0.065f), metallic = 0.05f, roughness = 0.48f)
        )
        val surfaces = slots.map { Surface() }
        val skinMesh = surfaces[0]
        val clothesMesh = surfaces[1]
        val hairMesh = surfaces[2]
        val whitesMesh = surfaces[3]
        val pupilsMesh = surfaces[4]
        val shoesMesh = surfaces[5]
        fun sphere(mesh: Surface, x: Float, y: Float, z: Float, rx: Float, ry: Float, rz: Float) =
            ellipsoid(mesh, Vec3(x, y, z), Vec3(rx, ry, rz))
        fun limb(mesh: Surface, start: Vec3, end: Vec3, radius: Float) {
            val delta = end - start
            val length = sqrt(delta.x * delta.x + delta.y * delta.y + delta.z * delta.z)
            ellipsoid(mesh, (start + end) * 0.5f, Vec3(radius, length * 0.5f + radius * 0.25f, radius), delta)
        }

        // Full-height humanoid silhouette, assembled from smooth, intersecting anatomical volumes.
        sphere(clothesMesh, 0f, 1.08f, 0f, 0.255f, 0.34f, 0.145f)
        sphere(clothesMesh, 0f, 0.79f, 0f, 0.205f, 0.17f, 0.13f)
        sphere(skinMesh, 0f, 1.42f, 0f, 0.085f, 0.12f, 0.085f)
        sphere(skinMesh, 0f, 1.64f * headScale, 0f, 0.135f * headScale, 0.17f * headScale, 0.13f * headScale)
        sphere(hairMesh, 0f, 1.765f * headScale, 0.012f, 0.139f * headScale, 0.055f * headScale, 0.132f * headScale)
        sphere(hairMesh, 0f, 1.68f * headScale, 0.105f, 0.12f * headScale, 0.105f * headScale, 0.045f * headScale)

        for (side in listOf(-1f, 1f)) {
            sphere(skinMesh, side * 0.137f * headScale, 1.64f * headScale, 0f, 0.025f, 0.047f, 0.032f)
            sphere(whitesMesh, side * 0.052f * headScale, 1.665f * headScale, -0.115f * headScale, 0.025f, 0.018f, 0.012f)
            sphere(pupilsMesh, side * 0.052f * headScale, 1.665f * headScale, -0.126f * headScale, 0.010f, 0.012f, 0.006f)
            sphere(hairMesh, side * 0.052f * headScale, 1.705f * headScale, -0.111f * headScale, 0.031f, 0.008f, 0.009f)
            limb(clothesMesh, Vec3(side * 0.22f, 1.36f, 0f), Vec3(side * 0.34f, 0.98f, -0.005f), 0.075f)
            limb(skinMesh, Vec3(side * 0.34f, 0.98f, -0.005f), Vec3(side * 0.37f, 0.83f, -0.015f), 0.047f)
            sphere(skinMesh, side * 0.37f, 0.81f, -0.018f, 0.052f, 0.07f, 0.035f)
            limb(clothesMesh, Vec3(side * 0.115f, 0.78f, 0f), Vec3(side * 0.14f, 0.39f, 0f), 0.105f)
            limb(skinMesh, Vec3(side * 0.14f, 0.39f, 0f), Vec3(side * 0.145f, 0.105f, -0.005f), 0.067f)
            sphere(shoesMesh, side * 0.145f, 0.055f, -0.065f, 0.085f, 0.052f, 0.15f)
        }
        sphere(skinMesh, 0f, 1.625f * headScale, -0.135f * headScale, 0.023f, 0.032f, 0.028f)
        sphere(hairMesh, 0f, 1.575f * headScale, -0.126f * headScale, 0.036f, 0.006f, 0.008f)

        val primitives = surfaces.mapIndexed { index, surface ->
            GltfPrimitive(
                name = slots[index].name,
                vertices = surface.vertices,
                indices = surface.indices.toIntArray(),
                material = GltfMaterial(slots[index].name, slots[index].color, metallic = slots[index].metallic, roughness = slots[index].roughness),
                meshIndex = index
            )
        }
        val nodes = primitives.indices.map { index ->
            GltfNode(slots[index].name, index, Vec3(), floatArrayOf(0f, 0f, 0f, 1f), Vec3(1f, 1f, 1f), emptyList())
        }
        return GltfModel("2.0", primitives, nodes, nodes.indices.toList(), emptyList())
    }

    private fun ellipsoid(surface: Surface, center: Vec3, radii: Vec3, axis: Vec3? = null) {
        require(radii.x > 0f && radii.y > 0f && radii.z > 0f)
        val direction = axis ?: Vec3(0f, 1f, 0f)
        val length = sqrt(direction.x * direction.x + direction.y * direction.y + direction.z * direction.z).coerceAtLeast(0.00001f)
        val up = Vec3(direction.x / length, direction.y / length, direction.z / length)
        val reference = if (kotlin.math.abs(up.y) < 0.92f) Vec3(0f, 1f, 0f) else Vec3(1f, 0f, 0f)
        val rawRight = Vec3(reference.y * up.z - reference.z * up.y, reference.z * up.x - reference.x * up.z, reference.x * up.y - reference.y * up.x)
        val rightLength = sqrt(rawRight.x * rawRight.x + rawRight.y * rawRight.y + rawRight.z * rawRight.z).coerceAtLeast(0.00001f)
        val right = Vec3(rawRight.x / rightLength, rawRight.y / rightLength, rawRight.z / rightLength)
        val forward = Vec3(up.y * right.z - up.z * right.y, up.z * right.x - up.x * right.z, up.x * right.y - up.y * right.x)
        val base = surface.vertices.size
        val rings = 12
        val segments = 20
        for (ring in 0..rings) {
            val phi = -PI / 2.0 + PI * ring / rings
            val ny = sin(phi).toFloat()
            val radial = cos(phi).toFloat()
            for (segment in 0..segments) {
                val theta = 2.0 * PI * segment / segments
                val nx = radial * cos(theta).toFloat()
                val nz = radial * sin(theta).toFloat()
                val local = Vec3(nx * radii.x, ny * radii.y, nz * radii.z)
                val position = center + right * local.x + up * local.y + forward * local.z
                val normalRaw = right * (nx / radii.x) + up * (ny / radii.y) + forward * (nz / radii.z)
                val normalLength = sqrt(normalRaw.x * normalRaw.x + normalRaw.y * normalRaw.y + normalRaw.z * normalRaw.z).coerceAtLeast(0.00001f)
                val normal = Vec3(normalRaw.x / normalLength, normalRaw.y / normalLength, normalRaw.z / normalLength)
                surface.vertices += GltfVertex(position, normal, segment.toFloat() / segments to (1f - ring.toFloat() / rings))
            }
        }
        for (ring in 0 until rings) for (segment in 0 until segments) {
            val a = base + ring * (segments + 1) + segment
            val b = a + segments + 1
            surface.indices += listOf(a, b, a + 1, a + 1, b, b + 1)
        }
    }
}
