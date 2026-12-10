package com.devimpact.gamestudio.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Builds a usable, multi-material humanoid asset. Hair and garment details are actual
 * indexed triangle geometry in separate glTF primitives, not viewport-only decoration.
 */
enum class CharacterFacialShape { OVAL, ROUND, SQUARE, HEART, DIAMOND, LONG }
enum class CharacterEyeShape { ALMOND, ROUND, NARROW, WIDE }
enum class CharacterBeardStyle { NONE, STUBBLE, MUSTACHE, GOATEE, SHORT_BOXED, FULL }

object ProceduralCharacterGenerator {
    private data class Surface(val vertices: MutableList<GltfVertex> = mutableListOf(), val indices: MutableList<Int> = mutableListOf(), val quadFaces: MutableList<List<Int>> = mutableListOf(), val quadFeatureLoops: MutableMap<String, List<Int>> = mutableMapOf())
    private data class Slot(val name: String, val color: Vec3, val metallic: Float = 0f, val roughness: Float = 0.72f)

    fun create(
        style: CharacterStyle = CharacterStyle.REALISTIC,
        clothing: CharacterClothing = CharacterClothing.BLUE,
        skinTone: CharacterSkinTone = CharacterSkinTone.MEDIUM,
        hairStyle: CharacterHairStyle = CharacterHairStyle.SHORT,
        hairColor: CharacterHairColor = CharacterHairColor.BLACK,
        outfitStyle: CharacterOutfitStyle = CharacterOutfitStyle.CASUAL,
        bodyProportions: HumanBodyProportions = HumanBodyProportions(),
        morphWeights: Map<String, Float> = emptyMap(),
        facialShape: CharacterFacialShape = CharacterFacialShape.OVAL,
        eyeShape: CharacterEyeShape = CharacterEyeShape.ALMOND,
        beardStyle: CharacterBeardStyle = CharacterBeardStyle.NONE,
        skinColor: Vec3? = null,
        eyeColor: Vec3 = Vec3(0.12f, 0.07f, 0.035f),
        beardColor: Vec3? = null
    ): GltfModel {
        listOfNotNull(skinColor, beardColor).forEach { color ->
            require(listOf(color.x, color.y, color.z).all { it.isFinite() && it in 0f..1f })
        }
        require(listOf(eyeColor.x, eyeColor.y, eyeColor.z).all { it.isFinite() && it in 0f..1f })
        val cartoon = style == CharacterStyle.CARTOON
        val bodyHeightScale = bodyProportions.height / 1.8f
        val headScale = (if (cartoon) 1.2f else 1f) * bodyHeightScale
        val eyeWidthScale = when (eyeShape) {
            CharacterEyeShape.ALMOND -> 1.00f
            CharacterEyeShape.ROUND -> 0.94f
            CharacterEyeShape.NARROW -> 0.82f
            CharacterEyeShape.WIDE -> 1.16f
        }
        val eyeHeightScale = when (eyeShape) {
            CharacterEyeShape.ALMOND -> 1.00f
            CharacterEyeShape.ROUND -> 1.18f
            CharacterEyeShape.NARROW -> 0.72f
            CharacterEyeShape.WIDE -> 0.92f
        }
        val upperArmScale = bodyProportions.armLength * bodyProportions.upperArmLength
        val forearmScale = bodyProportions.armLength * bodyProportions.forearmLength
        val upperLegScale = bodyProportions.legLength * bodyProportions.upperLegLength
        val lowerLegScale = bodyProportions.legLength * bodyProportions.lowerLegLength
        val skin = when (skinTone) {
            CharacterSkinTone.LIGHT -> Vec3(0.88f, 0.68f, 0.53f)
            CharacterSkinTone.MEDIUM -> Vec3(0.63f, 0.39f, 0.25f)
            CharacterSkinTone.DARK -> Vec3(0.29f, 0.15f, 0.09f)
        }
        val finalSkin = skinColor ?: skin
        val outfit = when (clothing) {
            CharacterClothing.RED -> Vec3(0.78f, 0.035f, 0.055f)
            CharacterClothing.BLACK -> Vec3(0.035f, 0.045f, 0.065f)
            CharacterClothing.WHITE -> Vec3(0.82f, 0.85f, 0.88f)
            CharacterClothing.GREEN -> Vec3(0.055f, 0.38f, 0.16f)
            CharacterClothing.BLUE -> Vec3(0.035f, 0.19f, 0.72f)
        }
        val hair = when (hairColor) {
            CharacterHairColor.BLACK -> Vec3(0.035f, 0.022f, 0.018f)
            CharacterHairColor.BROWN -> Vec3(0.19f, 0.075f, 0.028f)
            CharacterHairColor.BLONDE -> Vec3(0.78f, 0.58f, 0.22f)
            CharacterHairColor.RED -> Vec3(0.48f, 0.075f, 0.025f)
            CharacterHairColor.SILVER -> Vec3(0.48f, 0.50f, 0.53f)
        }
        val finalBeard = beardColor ?: hair
        val trim = when (outfitStyle) {
            CharacterOutfitStyle.SUIT -> Vec3(0.82f, 0.68f, 0.28f)
            CharacterOutfitStyle.HOODIE -> Vec3(0.12f, 0.12f, 0.15f)
            CharacterOutfitStyle.JACKET -> Vec3(0.16f, 0.17f, 0.19f)
            CharacterOutfitStyle.SPORT -> Vec3(0.92f, 0.92f, 0.92f)
            CharacterOutfitStyle.CASUAL -> Vec3(0.88f, 0.88f, 0.88f)
        }
        val skinDetail = when (skinTone) {
            CharacterSkinTone.LIGHT -> Vec3(0.48f, 0.20f, 0.16f)
            CharacterSkinTone.MEDIUM -> Vec3(0.34f, 0.105f, 0.075f)
            CharacterSkinTone.DARK -> Vec3(0.20f, 0.055f, 0.045f)
        }
        val lipColor = when (skinTone) {
            CharacterSkinTone.LIGHT -> Vec3(0.58f, 0.22f, 0.20f)
            CharacterSkinTone.MEDIUM -> Vec3(0.38f, 0.12f, 0.10f)
            CharacterSkinTone.DARK -> Vec3(0.25f, 0.075f, 0.065f)
        }
        val slots = listOf(
            Slot("skin", finalSkin, roughness = 0.48f),
            Slot("skin-details", skinDetail, roughness = 0.58f),
            Slot("lips", lipColor, roughness = 0.42f),
            Slot("clothing", outfit, roughness = 0.62f),
            Slot("hair", hair, roughness = 0.9f),
            Slot("eye-white", Vec3(0.94f, 0.94f, 0.9f), roughness = 0.22f),
            Slot("pupil", Vec3(0.025f, 0.018f, 0.015f), roughness = 0.16f),
            Slot("shoes", Vec3(0.045f, 0.05f, 0.065f), metallic = 0.05f, roughness = 0.48f),
            Slot("garment-details", trim, roughness = 0.58f),
            Slot("hair-strands", hair * 0.78f, roughness = 0.82f),
            Slot("beard", finalBeard, roughness = 0.88f),
            Slot("iris", eyeColor, roughness = 0.2f)
        )
        val surfaces = slots.map { Surface() }
        val skinMesh = surfaces[0]
        val skinDetailMesh = surfaces[1]
        val lipMesh = surfaces[2]
        val clothesMesh = surfaces[3]
        val hairMesh = surfaces[4]
        val whitesMesh = surfaces[5]
        val pupilsMesh = surfaces[6]
        val shoesMesh = surfaces[7]
        val detailMesh = surfaces[8]
        val strandMesh = surfaces[9]
        val beardMesh = surfaces[10]
        val irisMesh = surfaces[11]
        fun sphere(mesh: Surface, x: Float, y: Float, z: Float, rx: Float, ry: Float, rz: Float) =
            ellipsoid(mesh, Vec3(x, y, z), Vec3(rx, ry, rz))
        fun limb(mesh: Surface, start: Vec3, end: Vec3, radius: Float) {
            val delta = end - start
            val length = sqrt(delta.x * delta.x + delta.y * delta.y + delta.z * delta.z)
            ellipsoid(mesh, (start + end) * 0.5f, Vec3(radius, length * 0.5f + radius * 0.25f, radius), delta)
        }

        // The body underneath the outfit is generated as proportion-aware ring geometry.
        // Clothing remains a separate outer surface and does not replace the anatomical base.
        val anatomicalBody = AnatomicalBodyGenerator.createPrimitive(bodyProportions)
        val anatomicalBase = skinMesh.vertices.size
        skinMesh.vertices.addAll(anatomicalBody.vertices)
        anatomicalBody.indices.forEach { skinMesh.indices += anatomicalBase + it }

        // Garment base volumes.
        sphere(clothesMesh, 0f, 1.225f * bodyHeightScale, 0f,
            0.225f * bodyProportions.chestWidth * bodyProportions.shoulderWidth * (1f + bodyProportions.muscularity * 0.10f + bodyProportions.bodyFat * 0.06f),
            0.235f * bodyHeightScale,
            0.145f * bodyProportions.chestDepth * bodyProportions.shoulderDepth * (1f + bodyProportions.muscularity * 0.05f + bodyProportions.bodyFat * 0.10f))
        sphere(clothesMesh, 0f, 1.015f * bodyHeightScale, 0f,
            0.17f * bodyProportions.waistWidth * (1f + bodyProportions.bodyFat * 0.22f - bodyProportions.muscularity * 0.035f),
            0.205f * bodyHeightScale,
            0.12f * bodyProportions.waistDepth * (1f + bodyProportions.bodyFat * 0.18f))
        sphere(clothesMesh, 0f, 0.79f * bodyHeightScale, 0f,
            0.205f * bodyProportions.hipWidth * (1f + bodyProportions.bodyFat * 0.12f),
            0.17f * bodyHeightScale,
            0.13f * bodyProportions.hipDepth * (1f + bodyProportions.bodyFat * 0.18f))
        sphere(skinMesh, 0f, (1.385f + 0.085f * bodyProportions.neckLength) * bodyHeightScale, 0f, 0.071f * bodyProportions.neckWidth, 0.105f * bodyHeightScale * bodyProportions.neckLength, 0.068f * bodyProportions.neckWidth)
        sphere(skinMesh, 0f, 1.64f * headScale, 0f, 0.135f * headScale * bodyProportions.headWidth, 0.17f * headScale * bodyProportions.headHeight, 0.13f * headScale * bodyProportions.headDepth)

        // Deformation-ready facial quad patch: explicit eye and mouth apertures with
        // closed boundary loops, stored as polygon faces alongside render triangles.
        val facialTopology = FacialQuadTopology.create(
            headScale, bodyProportions.headWidth, bodyProportions.headHeight, bodyProportions.headDepth
        )
        val faceVertexBase = skinMesh.vertices.size
        val faceXRadius = 0.12f * headScale * bodyProportions.headWidth
        val faceYRadius = 0.15f * headScale * bodyProportions.headHeight
        val faceZRadius = 0.13f * headScale * bodyProportions.headDepth
        facialTopology.mesh.vertices.forEach { point ->
            val rawNormal = Vec3(
                point.x / (0.135f * headScale * bodyProportions.headWidth).let { it * it },
                (point.y - 1.64f * headScale) / (0.17f * headScale * bodyProportions.headHeight).let { it * it },
                point.z / (faceZRadius * faceZRadius)
            )
            val normalLength = sqrt(rawNormal.x * rawNormal.x + rawNormal.y * rawNormal.y + rawNormal.z * rawNormal.z).coerceAtLeast(0.00001f)
            val normal = Vec3(rawNormal.x / normalLength, rawNormal.y / normalLength, rawNormal.z / normalLength)
            skinMesh.vertices += GltfVertex(
                point.let { Vec3(it.x, it.y, it.z) },
                normal,
                (point.x / (faceXRadius * 2f) + 0.5f) to ((point.y / headScale - 1.49f) / 0.30f)
            )
        }
        val faceEditable = facialTopology.mesh.toEditableMesh()
        faceEditable.indices.forEach { skinMesh.indices += faceVertexBase + it }
        facialTopology.mesh.faces.forEach { face -> skinMesh.quadFaces += face.map { faceVertexBase + it } }
        skinMesh.quadFeatureLoops["left-eye"] = facialTopology.loops.leftEye.map { faceVertexBase + it }
        skinMesh.quadFeatureLoops["right-eye"] = facialTopology.loops.rightEye.map { faceVertexBase + it }
        skinMesh.quadFeatureLoops["mouth"] = facialTopology.loops.mouth.map { faceVertexBase + it }
        skinMesh.quadFeatureLoops["face-outline"] = facialTopology.loops.outer.map { faceVertexBase + it }

        // Hair cap, temples and nape. Each selected style adds distinct volume geometry.
        sphere(hairMesh, 0f, 1.765f * headScale, 0.012f, 0.139f * headScale, 0.055f * headScale, 0.132f * headScale)
        sphere(hairMesh, 0f, 1.68f * headScale, 0.105f, 0.12f * headScale, 0.105f * headScale, 0.045f * headScale)
        when (hairStyle) {
            CharacterHairStyle.SHORT -> {
                sphere(hairMesh, 0f, 1.715f * headScale, -0.102f * headScale, 0.115f * headScale, 0.045f * headScale, 0.045f * headScale)
                for (i in -2..2) limb(strandMesh, Vec3(i * 0.035f, 1.78f * headScale, -0.015f), Vec3(i * 0.045f, 1.735f * headScale, -0.12f * headScale), 0.012f)
            }
            CharacterHairStyle.LONG -> {
                for (side in listOf(-1f, 1f)) {
                    limb(hairMesh, Vec3(side * 0.115f * headScale, 1.68f * headScale, 0.01f), Vec3(side * 0.14f * headScale, 1.31f, 0.025f), 0.047f)
                    limb(hairMesh, Vec3(side * 0.14f * headScale, 1.34f, 0.025f), Vec3(side * 0.12f * headScale, 1.12f, 0.035f), 0.04f)
                    for (strand in -1..1) limb(strandMesh, Vec3(side * (0.105f + strand * 0.018f), 1.66f, 0.055f), Vec3(side * (0.12f + strand * 0.02f), 1.17f, 0.055f), 0.009f)
                }
            }
            CharacterHairStyle.CURLY -> {
                for (row in 0..2) for (column in -3..3) {
                    val x = column * 0.035f * headScale
                    val y = (1.735f - row * 0.043f) * headScale
                    val z = if (row == 0) -0.07f else 0.025f
                    sphere(hairMesh, x, y, z, 0.035f * headScale, 0.038f * headScale, 0.034f * headScale)
                }
                for (side in listOf(-1f, 1f)) sphere(hairMesh, side * 0.125f, 1.65f * headScale, 0.015f, 0.045f, 0.095f, 0.05f)
            }
            CharacterHairStyle.PONYTAIL -> {
                sphere(hairMesh, 0f, 1.68f * headScale, 0.135f, 0.055f, 0.07f, 0.055f)
                limb(hairMesh, Vec3(0f, 1.67f * headScale, 0.15f), Vec3(0.015f, 1.43f, 0.24f), 0.045f)
                limb(hairMesh, Vec3(0.015f, 1.45f, 0.24f), Vec3(0.055f, 1.24f, 0.28f), 0.032f)
                sphere(detailMesh, 0f, 1.655f * headScale, 0.15f, 0.045f, 0.018f, 0.045f)
            }
            CharacterHairStyle.BUZZ -> {
                sphere(hairMesh, 0f, 1.755f * headScale, 0.005f, 0.137f * headScale, 0.035f * headScale, 0.13f * headScale)
            }
        }

        // Replace placeholder strokes with guide-driven, tapered strand geometry.
        strandMesh.vertices.clear()
        strandMesh.indices.clear()
        val groomSettings = when (hairStyle) {
            CharacterHairStyle.BUZZ -> HairGroomSettings(density = 160, length = 0.035f, strandRadius = 0.0015f, curl = 0.02f)
            CharacterHairStyle.CURLY -> HairGroomSettings(density = 420, length = 0.12f, strandRadius = 0.0032f, curl = 0.72f, clump = 0.32f)
            CharacterHairStyle.LONG -> HairGroomSettings(density = 360, length = 0.30f, strandRadius = 0.0025f, flowY = -0.10f, flowZ = 1f)
            CharacterHairStyle.PONYTAIL -> HairGroomSettings(density = 300, length = 0.24f, strandRadius = 0.0026f, flowY = -0.20f, flowZ = 1f)
            CharacterHairStyle.SHORT -> HairGroomSettings()
        }
        val groomGuides = HairGrooming.createGuides(hairStyle, groomSettings)
        val groomedStrands = HairGrooming.generatePrimitive(groomGuides, groomSettings, headScale)
        strandMesh.vertices.addAll(groomedStrands.vertices)
        groomedStrands.indices.forEach { strandMesh.indices += it }

        // Facial planes, articulated-looking eyelid rims, brows and nostril creases.
        for (side in listOf(-1f, 1f)) {
            sphere(skinDetailMesh, side * 0.052f * headScale, 1.681f * headScale, -0.113f * headScale, 0.031f, 0.009f, 0.009f)
            limb(skinDetailMesh, Vec3(side * 0.025f * headScale, 1.704f * headScale, -0.112f * headScale), Vec3(side * 0.083f * headScale, 1.704f * headScale, -0.103f * headScale), 0.008f)
            limb(skinDetailMesh, Vec3(side * 0.027f * headScale, 1.678f * headScale, -0.121f * headScale), Vec3(side * 0.077f * headScale, 1.676f * headScale, -0.116f * headScale), 0.0045f * headScale)
            limb(skinDetailMesh, Vec3(side * 0.028f * headScale, 1.650f * headScale, -0.119f * headScale), Vec3(side * 0.076f * headScale, 1.651f * headScale, -0.114f * headScale), 0.0035f * headScale)
            sphere(skinDetailMesh, side * 0.018f * headScale, 1.596f * headScale, -0.160f * headScale, 0.005f * headScale, 0.003f * headScale, 0.0025f * headScale)
            sphere(skinDetailMesh, side * 0.018f * headScale, 1.602f * headScale, -0.135f * headScale, 0.006f, 0.004f, 0.004f)
            sphere(skinDetailMesh, side * 0.072f * headScale, 1.61f * headScale, -0.105f * headScale, 0.028f, 0.018f, 0.009f)
            for (freckle in 0..4) {
                val x = side * (0.064f + (freckle % 3) * 0.012f) * headScale
                val y = (1.625f - (freckle / 3) * 0.014f) * headScale
                sphere(skinDetailMesh, x, y, -0.116f * headScale, 0.0028f, 0.0028f, 0.002f)
            }
        }
        // Separate upper/lower lip volumes and mouth corners for independent morph control.
        sphere(lipMesh, 0f, 1.592f * headScale, -0.137f * headScale, 0.034f * headScale, 0.006f * headScale, 0.009f * headScale)
        sphere(lipMesh, 0f, 1.580f * headScale, -0.135f * headScale, 0.031f * headScale, 0.006f * headScale, 0.008f * headScale)
        for (side in listOf(-1f, 1f)) {
            sphere(lipMesh, side * 0.032f * headScale, 1.586f * headScale, -0.135f * headScale, 0.007f * headScale, 0.005f * headScale, 0.007f * headScale)
        }
        sphere(skinDetailMesh, 0f, 1.615f * headScale, -0.139f * headScale, 0.012f, 0.018f, 0.012f)
        for (side in listOf(-1f, 1f)) {
            sphere(skinMesh, side * 0.137f * headScale, 1.64f * headScale, 0f, 0.025f, 0.047f, 0.032f)
            sphere(whitesMesh, side * 0.052f * headScale, 1.665f * headScale, -0.115f * headScale,
                0.025f * eyeWidthScale, 0.018f * eyeHeightScale, 0.012f)
            sphere(pupilsMesh, side * 0.052f * headScale, 1.665f * headScale, -0.126f * headScale, 0.010f, 0.012f, 0.006f)
            sphere(hairMesh, side * 0.052f * headScale, 1.705f * headScale, -0.111f * headScale, 0.031f, 0.008f, 0.009f)
            val wristY = (1.045f - 0.21f * forearmScale) * bodyHeightScale
            val kneeY = (0.78f - 0.39f * upperLegScale) * bodyHeightScale
            val ankleY = (0.39f - 0.295f * lowerLegScale) * bodyHeightScale
            // Upper sleeves and lower arms.
            limb(clothesMesh, Vec3(side * 0.22f * bodyProportions.shoulderWidth, 1.36f * bodyHeightScale, 0f), Vec3(side * 0.30f * bodyProportions.shoulderWidth, (1.36f - 0.32f * upperArmScale) * bodyHeightScale, -0.005f), 0.075f * bodyProportions.upperArmWidth)
            limb(clothesMesh, Vec3(side * 0.30f * bodyProportions.shoulderWidth, (1.36f - 0.32f * upperArmScale) * bodyHeightScale, -0.005f), Vec3(side * 0.365f * bodyProportions.shoulderWidth, (1.045f - 0.21f * forearmScale) * bodyHeightScale, -0.012f), 0.055f * bodyProportions.forearmWidth)
            sphere(skinMesh, side * 0.365f * bodyProportions.shoulderWidth, wristY - 0.025f, -0.018f, 0.052f * bodyProportions.forearmWidth, 0.07f, 0.035f * bodyProportions.forearmWidth)
            // Trousers, lower legs, footwear.
            limb(clothesMesh, Vec3(side * 0.115f * bodyProportions.hipWidth, 0.78f * bodyHeightScale, 0f), Vec3(side * 0.132f * bodyProportions.hipWidth, (0.78f - 0.39f * upperLegScale) * bodyHeightScale, 0f), 0.105f * bodyProportions.thighWidth)
            limb(clothesMesh, Vec3(side * 0.132f * bodyProportions.hipWidth, (0.78f - 0.39f * upperLegScale) * bodyHeightScale, 0f), Vec3(side * 0.145f * bodyProportions.hipWidth, ankleY, -0.004f), 0.065f * bodyProportions.calfWidth)
            sphere(shoesMesh, side * 0.145f * bodyProportions.hipWidth, ankleY - 0.04f, -0.065f, 0.085f * bodyProportions.calfWidth, 0.052f, 0.15f)
            // Garment cuffs and shoe soles are separate, editable material geometry.
            limb(detailMesh, Vec3(side * 0.35f * bodyProportions.shoulderWidth, wristY + 0.025f * bodyHeightScale, -0.012f), Vec3(side * 0.365f * bodyProportions.shoulderWidth, wristY - 0.025f * bodyHeightScale, -0.012f), 0.058f * bodyProportions.forearmWidth)
            limb(detailMesh, Vec3(side * 0.132f * bodyProportions.hipWidth, kneeY + 0.025f * bodyHeightScale, 0f), Vec3(side * 0.134f * bodyProportions.hipWidth, kneeY - 0.025f * bodyHeightScale, 0f), 0.068f * bodyProportions.thighWidth)
            sphere(detailMesh, side * 0.145f * bodyProportions.hipWidth, ankleY - 0.077f, -0.065f, 0.086f * bodyProportions.calfWidth, 0.016f, 0.15f)
            // Real seam piping along the outside trouser legs.
            limb(detailMesh, Vec3(side * 0.205f * bodyProportions.hipWidth, 0.72f * bodyHeightScale, -0.018f), Vec3(side * 0.205f * bodyProportions.hipWidth, kneeY, -0.018f), 0.008f)
            // Shoe laces as short raised cross-bars.
            for (lace in 0..2) {
                val y = ankleY - 0.037f + lace * 0.012f
                limb(detailMesh, Vec3(side * 0.145f * bodyProportions.hipWidth - 0.025f, y, -0.15f), Vec3(side * 0.145f * bodyProportions.hipWidth + 0.025f, y, -0.15f), 0.0045f)
            }
        }

        // Outfit-specific construction: jacket panels, hoodie hood/pocket, suit lapels/tie,
        // or sports stripes are separate, physically exported mesh surfaces.
        when (outfitStyle) {
            CharacterOutfitStyle.CASUAL -> {
                sphere(detailMesh, 0f, 1.16f, -0.145f, 0.085f, 0.035f, 0.012f)
                for (button in 0..2) sphere(detailMesh, 0f, 1.08f - button * 0.065f, -0.151f, 0.009f, 0.009f, 0.006f)
            }
            CharacterOutfitStyle.SUIT -> {
                limb(detailMesh, Vec3(0f, 1.38f, -0.145f), Vec3(-0.09f, 1.13f, -0.151f), 0.035f)
                limb(detailMesh, Vec3(0f, 1.38f, -0.145f), Vec3(0.09f, 1.13f, -0.151f), 0.035f)
                sphere(detailMesh, 0f, 1.22f, -0.16f, 0.028f, 0.11f, 0.012f)
                sphere(detailMesh, 0f, 1.065f, -0.157f, 0.055f, 0.035f, 0.012f)
                for (button in 0..1) sphere(detailMesh, 0.045f, 1.12f - button * 0.075f, -0.151f, 0.008f, 0.008f, 0.006f)
                sphere(detailMesh, -0.16f, 1.16f, -0.105f, 0.055f, 0.045f, 0.012f)
            }
            CharacterOutfitStyle.HOODIE -> {
                sphere(clothesMesh, 0f, 1.405f, 0.075f, 0.145f, 0.13f, 0.075f)
                sphere(detailMesh, 0f, 1.405f, 0.14f, 0.095f, 0.085f, 0.012f)
                sphere(detailMesh, 0f, 0.91f, -0.135f, 0.12f, 0.055f, 0.018f)
                for (side in listOf(-1f, 1f)) limb(detailMesh, Vec3(side * 0.035f, 1.32f, -0.145f), Vec3(side * 0.045f, 1.18f, -0.15f), 0.006f)
            }
            CharacterOutfitStyle.JACKET -> {
                limb(detailMesh, Vec3(0f, 1.39f, -0.151f), Vec3(0f, 0.91f, -0.14f), 0.012f)
                for (side in listOf(-1f, 1f)) {
                    limb(detailMesh, Vec3(side * 0.02f, 1.37f, -0.15f), Vec3(side * 0.095f, 1.2f, -0.151f), 0.025f)
                    sphere(detailMesh, side * 0.16f, 1.14f, -0.13f, 0.045f, 0.035f, 0.012f)
                }
                for (button in 0..2) sphere(detailMesh, 0f, 1.26f - button * 0.09f, -0.158f, 0.008f, 0.008f, 0.006f)
            }
            CharacterOutfitStyle.SPORT -> {
                for (side in listOf(-1f, 1f)) {
                    limb(detailMesh, Vec3(side * 0.22f, 1.35f, -0.01f), Vec3(side * 0.34f, 1.02f, -0.01f), 0.012f)
                    limb(detailMesh, Vec3(side * 0.205f, 0.72f, -0.09f), Vec3(side * 0.22f, 0.43f, -0.09f), 0.012f)
                }
                sphere(detailMesh, 0f, 1.405f, -0.14f, 0.035f, 0.025f, 0.012f)
            }
        }
        // Belt, waistband, fly and visible top-stitching complete the lower garment.
        limb(detailMesh, Vec3(-0.17f, 0.79f, -0.115f), Vec3(0.17f, 0.79f, -0.115f), 0.018f)
        sphere(detailMesh, 0f, 0.79f, -0.137f, 0.022f, 0.018f, 0.008f)
        limb(detailMesh, Vec3(0f, 0.75f, -0.125f), Vec3(0f, 0.57f, -0.105f), 0.006f)

        // Anatomical nose bridge, tip and alar wings are independent mesh geometry,
        // so the corresponding facial morph targets deform real vertices.
        fun faceX(value: Float) = value * headScale * bodyProportions.headWidth
        fun faceY(value: Float) = (1.64f + (value - 1.64f) * bodyProportions.headHeight) * headScale
        fun faceZ(value: Float) = value * headScale * bodyProportions.headDepth
        sphere(skinMesh, faceX(0f), faceY(1.654f), faceZ(-0.126f),
            0.017f * headScale * bodyProportions.headWidth,
            0.047f * headScale * bodyProportions.headHeight,
            0.021f * headScale * bodyProportions.headDepth)
        sphere(skinMesh, faceX(0f), faceY(1.610f), faceZ(-0.158f),
            0.029f * headScale * bodyProportions.headWidth,
            0.022f * headScale * bodyProportions.headHeight,
            0.026f * headScale * bodyProportions.headDepth)
        for (side in listOf(-1f, 1f)) {
            sphere(skinMesh, faceX(side * 0.023f), faceY(1.608f), faceZ(-0.143f),
                0.017f * headScale * bodyProportions.headWidth,
                0.014f * headScale * bodyProportions.headHeight,
                0.018f * headScale * bodyProportions.headDepth)
        }
        sphere(skinMesh, 0f, 1.625f * headScale, -0.135f * headScale, 0.023f, 0.032f, 0.028f)
        sphere(hairMesh, 0f, 1.575f * headScale, -0.126f * headScale, 0.036f, 0.006f, 0.008f)

        // Facial hair is generated as real tapered/ellipsoid geometry, not a texture decal.
        val beardScale = headScale
        when (beardStyle) {
            CharacterBeardStyle.NONE -> Unit
            CharacterBeardStyle.STUBBLE -> {
                sphere(beardMesh, 0f, 1.555f * beardScale, -0.116f * beardScale, 0.074f * beardScale, 0.035f * beardScale, 0.014f * beardScale)
                for (side in listOf(-1f, 1f)) sphere(beardMesh, side * 0.071f * beardScale, 1.59f * beardScale, -0.103f * beardScale, 0.018f * beardScale, 0.042f * beardScale, 0.012f * beardScale)
            }
            CharacterBeardStyle.MUSTACHE -> for (side in listOf(-1f, 1f)) {
                limb(beardMesh, Vec3(0f, 1.594f * beardScale, -0.145f * beardScale),
                    Vec3(side * 0.047f * beardScale, 1.586f * beardScale, -0.139f * beardScale), 0.009f * beardScale)
            }
            CharacterBeardStyle.GOATEE -> {
                sphere(beardMesh, 0f, 1.548f * beardScale, -0.128f * beardScale, 0.033f * beardScale, 0.044f * beardScale, 0.014f * beardScale)
                for (side in listOf(-1f, 1f)) limb(beardMesh, Vec3(side * 0.012f, 1.59f * beardScale, -0.14f * beardScale),
                    Vec3(side * 0.035f, 1.585f * beardScale, -0.136f * beardScale), 0.008f * beardScale)
            }
            CharacterBeardStyle.SHORT_BOXED, CharacterBeardStyle.FULL -> {
                val fullness = if (beardStyle == CharacterBeardStyle.FULL) 1.18f else 1f
                sphere(beardMesh, 0f, 1.548f * beardScale, -0.115f * beardScale, 0.078f * beardScale, 0.05f * fullness * beardScale, 0.022f * beardScale)
                for (side in listOf(-1f, 1f)) {
                    sphere(beardMesh, side * 0.073f * beardScale, 1.592f * beardScale, -0.096f * beardScale,
                        0.023f * beardScale, 0.063f * fullness * beardScale, 0.018f * beardScale)
                    limb(beardMesh, Vec3(side * 0.018f, 1.596f * beardScale, -0.145f * beardScale),
                        Vec3(side * 0.052f * beardScale, 1.586f * beardScale, -0.137f * beardScale), 0.009f * beardScale)
                }
            }
        }
        // Eye presets deform the actual sclera, iris and pupil meshes.
        val eyeWidthScale = when (eyeShape) {
            CharacterEyeShape.ALMOND -> 1f
            CharacterEyeShape.ROUND -> 0.88f
            CharacterEyeShape.NARROW -> 1.12f
            CharacterEyeShape.WIDE -> 1.22f
        }
        val eyeHeightScale = when (eyeShape) {
            CharacterEyeShape.ALMOND -> 1f
            CharacterEyeShape.ROUND -> 1.22f
            CharacterEyeShape.NARROW -> 0.72f
            CharacterEyeShape.WIDE -> 0.92f
        }
        // Independent iris geometry gives each eye a selectable real material colour.
        for (side in listOf(-1f, 1f)) {
            sphere(irisMesh, side * 0.052f * headScale, 1.665f * headScale, -0.128f * headScale,
                0.0115f * headScale * eyeWidthScale, 0.0125f * headScale * eyeHeightScale, 0.0045f * headScale)
            sphere(pupilsMesh, side * 0.052f * headScale, 1.665f * headScale, -0.133f * headScale,
                0.0048f * headScale * eyeWidthScale, 0.006f * headScale * eyeHeightScale, 0.003f * headScale)
        }

        // Scale the actual head accessory and facial meshes around the skull center.
        // Long hair below the skull keeps its length while the cap follows head height.
        val headCenter = Vec3(0f, 1.64f * headScale, 0f)
        fun deformHeadSurface(surface: Surface, scaleHeadHeight: Boolean) {
            surface.vertices.indices.forEach { vertexIndex ->
                val vertex = surface.vertices[vertexIndex]
                val local = vertex.position - headCenter
                val heightFactor = if (scaleHeadHeight || kotlin.math.abs(local.y) <= 0.22f * headScale) {
                    bodyProportions.headHeight
                } else 1f
                val position = headCenter + Vec3(
                    local.x * bodyProportions.headWidth,
                    local.y * heightFactor,
                    local.z * bodyProportions.headDepth
                )
                val rawNormal = Vec3(
                    vertex.normal.x / bodyProportions.headWidth,
                    vertex.normal.y / heightFactor,
                    vertex.normal.z / bodyProportions.headDepth
                )
                val normalLength = sqrt(rawNormal.x * rawNormal.x + rawNormal.y * rawNormal.y + rawNormal.z * rawNormal.z)
                    .coerceAtLeast(0.00001f)
                val normal = Vec3(rawNormal.x / normalLength, rawNormal.y / normalLength, rawNormal.z / normalLength)
                surface.vertices[vertexIndex] = vertex.copy(position = position, normal = normal)
            }
        }
        listOf(skinDetailMesh, lipMesh, whitesMesh, pupilsMesh, irisMesh, beardMesh).forEach { deformHeadSurface(it, true) }
        listOf(hairMesh, strandMesh).forEach { deformHeadSurface(it, false) }

        // Face-shape presets deform the actual skull/face vertex positions and facial features.
        fun faceFactors(y: Float): Pair<Float, Float> {
            val t = ((y / headScale - 1.47f) / 0.29f).coerceIn(0f, 1f)
            val jaw = when (facialShape) {
                CharacterFacialShape.OVAL -> 0.92f + 0.08f * t
                CharacterFacialShape.ROUND -> 1.04f - 0.02f * t
                CharacterFacialShape.SQUARE -> 1.08f - 0.02f * t
                CharacterFacialShape.HEART -> 0.78f + 0.28f * t
                CharacterFacialShape.DIAMOND -> 0.82f + 0.20f * kotlin.math.sin(t * PI).toFloat()
                CharacterFacialShape.LONG -> 0.91f
            }
            val height = when (facialShape) {
                CharacterFacialShape.ROUND -> 0.94f
                CharacterFacialShape.LONG -> 1.10f
                else -> 1f
            }
            return jaw to height
        }
        fun shapeFace(surface: Surface, onlyHead: Boolean) {
            surface.vertices.indices.forEach { index ->
                val vertex = surface.vertices[index]
                if (onlyHead && vertex.position.y < 1.43f * headScale) return@forEach
                val (width, height) = faceFactors(vertex.position.y)
                val centerY = 1.64f * headScale
                val position = Vec3(vertex.position.x * width, centerY + (vertex.position.y - centerY) * height, vertex.position.z)
                surface.vertices[index] = vertex.copy(position = position)
            }
        }
        shapeFace(skinMesh, true)
        listOf(skinDetailMesh, lipMesh, whitesMesh, pupilsMesh, irisMesh, beardMesh).forEach { shapeFace(it, false) }

        val primitives = surfaces.mapIndexed { index, surface ->
            GltfPrimitive(
                name = slots[index].name,
                vertices = surface.vertices,
                indices = surface.indices.toIntArray(),
                material = GltfMaterial(slots[index].name, slots[index].color, metallic = slots[index].metallic, roughness = slots[index].roughness),
                meshIndex = index,
                quadFaces = surface.quadFaces.toList(),
                quadFeatureLoops = surface.quadFeatureLoops.toMap()
            )
        }
        val nodes = primitives.indices.map { index ->
            GltfNode(slots[index].name, index, Vec3(), floatArrayOf(0f, 0f, 0f, 1f), Vec3(1f, 1f, 1f), emptyList())
        }
        val generated = MorphTargets.apply(GltfModel("2.0", primitives, nodes, nodes.indices.toList(), emptyList()), morphWeights)
        return EyeballMotionSystem.separateProceduralEyes(generated)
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
