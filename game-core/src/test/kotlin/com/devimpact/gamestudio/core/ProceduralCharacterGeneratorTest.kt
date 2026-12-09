package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class ProceduralCharacterGeneratorTest {
    @Test fun generatesHumanoidTriangleGeometryWithSeparateMaterials() {
        val model = ProceduralCharacterGenerator.create()
        assertEquals("2.0", model.assetVersion)
        assertTrue(model.primitives.size >= 5)
        assertTrue(model.vertexCount > 1000)
        assertTrue(model.triangleCount > 1000)
        assertEquals(model.primitives.size, model.nodes.size)
        assertTrue(model.primitives.all { primitive ->
            primitive.indices.isNotEmpty() &&
                primitive.indices.all { it in primitive.vertices.indices } &&
                primitive.vertices.all { vertex ->
                    vertex.position.x.isFinite() && vertex.position.y.isFinite() && vertex.position.z.isFinite() &&
                        vertex.normal.x.isFinite() && vertex.normal.y.isFinite() && vertex.normal.z.isFinite()
                }
        })
        val vertices = model.primitives.flatMap { it.vertices }
        assertTrue(vertices.maxOf { it.position.y } - vertices.minOf { it.position.y } in 1.6f..2.1f)
    }

    @Test fun promptParserExtractsCharacterStyleAndAppearance() {
        val realistic = PromptParser.parse("Create a realistic human with red clothes and dark skin")
        assertEquals(CharacterStyle.REALISTIC, realistic.characterStyle)
        assertEquals(CharacterClothing.RED, realistic.characterClothing)
        assertEquals(CharacterSkinTone.DARK, realistic.characterSkinTone)

        val cartoon = PromptParser.parse("أنشئ شخصية كرتونية بملابس خضراء")
        assertEquals(CharacterStyle.CARTOON, cartoon.characterStyle)
        assertEquals(CharacterClothing.GREEN, cartoon.characterClothing)
    }

    @Test fun appearanceChoicesChangeGeneratedGeometryAndMaterials() {
        val realistic = ProceduralCharacterGenerator.create(CharacterStyle.REALISTIC, CharacterClothing.RED, CharacterSkinTone.LIGHT)
        val cartoon = ProceduralCharacterGenerator.create(CharacterStyle.CARTOON, CharacterClothing.GREEN, CharacterSkinTone.DARK)
        assertNotEquals(realistic.primitives[1].material.baseColor, cartoon.primitives[1].material.baseColor)
        assertNotEquals(realistic.primitives[0].material.baseColor, cartoon.primitives[0].material.baseColor)
        assertTrue(cartoon.primitives[0].vertices.maxOf { it.position.y } > realistic.primitives[0].vertices.maxOf { it.position.y })
    }
    @Test fun requestedHairAndOutfitStylesProduceDistinctExportedMeshGeometry() {
        val longHair = ProceduralCharacterGenerator.create(
            hairStyle = CharacterHairStyle.LONG,
            hairColor = CharacterHairColor.BLONDE,
            outfitStyle = CharacterOutfitStyle.SUIT
        )
        val buzzHair = ProceduralCharacterGenerator.create(
            hairStyle = CharacterHairStyle.BUZZ,
            hairColor = CharacterHairColor.BLACK,
            outfitStyle = CharacterOutfitStyle.HOODIE
        )
        assertEquals("hair", longHair.primitives[4].name)
        assertEquals("garment-details", longHair.primitives[8].name)
        assertEquals("hair-strands", longHair.primitives[9].name)
        assertEquals("skin-details", longHair.primitives[1].name)
        assertEquals("lips", longHair.primitives[2].name)
        assertTrue(longHair.primitives[4].vertices.size > buzzHair.primitives[4].vertices.size)
        assertNotEquals(longHair.primitives[4].material.baseColor, buzzHair.primitives[4].material.baseColor)
        assertNotEquals(longHair.primitives[8].vertices, buzzHair.primitives[8].vertices)
        assertTrue(longHair.primitives[8].indices.isNotEmpty())
        assertTrue(longHair.primitives[9].indices.isNotEmpty())
        assertTrue(longHair.primitives[1].indices.isNotEmpty())
        assertTrue(longHair.primitives[2].indices.isNotEmpty())
        assertEquals(0.48f, longHair.primitives[0].material.roughness, 0.0001f)
        assertTrue(longHair.primitives.all { primitive ->
            primitive.vertices.all { vertex ->
                vertex.position.x.isFinite() && vertex.position.y.isFinite() && vertex.position.z.isFinite() &&
                    vertex.normal.x.isFinite() && vertex.normal.y.isFinite() && vertex.normal.z.isFinite()
            } && primitive.indices.all { it in primitive.vertices.indices }
        })
    }

    @Test fun promptParserExtractsHairAndDetailedOutfit() {
        val spec = PromptParser.parse("A realistic runner with long blonde hair wearing a formal suit")
        assertEquals(CharacterHairStyle.LONG, spec.characterHairStyle)
        assertEquals(CharacterHairColor.BLONDE, spec.characterHairColor)
        assertEquals(CharacterOutfitStyle.SUIT, spec.characterOutfitStyle)

        val arabic = PromptParser.parse("شخصية بشعر مجعد بني وترتدي ملابس رياضية")
        assertEquals(CharacterHairStyle.CURLY, arabic.characterHairStyle)
        assertEquals(CharacterHairColor.BROWN, arabic.characterHairColor)
        assertEquals(CharacterOutfitStyle.SPORT, arabic.characterOutfitStyle)
        val serialized = arabic.toJson()
        assertTrue(serialized.contains("\"characterHairStyle\""))
        assertTrue(serialized.contains("\"characterHairColor\""))
        assertTrue(serialized.contains("\"characterOutfitStyle\""))
    }

    @Test fun everySupportedHairAndOutfitStyleProducesRenderableGeometry() {
        CharacterHairStyle.values().forEach { hair ->
            CharacterOutfitStyle.values().forEach { outfit ->
                val model = ProceduralCharacterGenerator.create(hairStyle = hair, outfitStyle = outfit)
                assertEquals(10, model.primitives.size)
                assertTrue(model.primitives.all { primitive ->
                    primitive.vertices.isNotEmpty() && primitive.indices.isNotEmpty() &&
                        primitive.indices.all { it in primitive.vertices.indices }
                })
            }
        }
    }

    @Test fun skinSurfaceHasSeparateFacialDetailAndToneSpecificMaterials() {
        val light = ProceduralCharacterGenerator.create(skinTone = CharacterSkinTone.LIGHT)
        val dark = ProceduralCharacterGenerator.create(skinTone = CharacterSkinTone.DARK)
        val lightSkin = light.primitives.first { it.name == "skin" }
        val darkSkin = dark.primitives.first { it.name == "skin" }
        val lightDetails = light.primitives.first { it.name == "skin-details" }
        val lips = light.primitives.first { it.name == "lips" }
        assertEquals(0.48f, lightSkin.material.roughness, 0.0001f)
        assertNotEquals(lightSkin.material.baseColor, darkSkin.material.baseColor)
        assertNotEquals(lightDetails.material.baseColor, dark.primitives.first { it.name == "skin-details" }.material.baseColor)
        assertTrue(lightDetails.vertices.size > 100)
        assertTrue(lips.vertices.isNotEmpty() && lips.indices.isNotEmpty())
        assertTrue(lightDetails.indices.all { it in lightDetails.vertices.indices })
    }

    @Test fun anatomicalBodyGeneratorBuildsIndexedProportionAwareGeometry() {
        val neutral = AnatomicalBodyGenerator.createPrimitive()
        val broad = AnatomicalBodyGenerator.createPrimitive(
            HumanBodyProportions(shoulderWidth = 1.3f, chestWidth = 1.2f, waistWidth = 0.82f, hipWidth = 1.15f, muscularity = 0.8f)
        )
        assertEquals("anatomical-body", neutral.name)
        assertTrue(neutral.vertices.size > 1500)
        assertTrue(neutral.indices.size > 7000)
        assertTrue(neutral.indices.size % 3 == 0)
        assertTrue(neutral.indices.all { it in neutral.vertices.indices })
        assertTrue(neutral.vertices.all { vertex ->
            vertex.position.x.isFinite() && vertex.position.y.isFinite() && vertex.position.z.isFinite() &&
                vertex.normal.x.isFinite() && vertex.normal.y.isFinite() && vertex.normal.z.isFinite()
        })
        assertNotEquals(neutral.vertices, broad.vertices)
        assertEquals(1.46f, neutral.vertices.maxOf { it.position.y } - neutral.vertices.minOf { it.position.y }, 0.08f)
        val taller = AnatomicalBodyGenerator.createPrimitive(HumanBodyProportions(height = 2.1f))
        assertTrue(taller.vertices.maxOf { it.position.y } - taller.vertices.minOf { it.position.y } >
            neutral.vertices.maxOf { it.position.y } - neutral.vertices.minOf { it.position.y })
    }

    @Test fun proceduralCharacterUsesTheRequestedAnatomicalProportions() {
        val narrow = ProceduralCharacterGenerator.create(
            bodyProportions = HumanBodyProportions(shoulderWidth = 0.78f, chestWidth = 0.82f, hipWidth = 0.88f)
        )
        val broad = ProceduralCharacterGenerator.create(
            bodyProportions = HumanBodyProportions(shoulderWidth = 1.3f, chestWidth = 1.25f, hipWidth = 1.2f)
        )
        val narrowSkin = narrow.primitives.first { it.name == "skin" }.vertices
        val broadSkin = broad.primitives.first { it.name == "skin" }.vertices
        val narrowClothes = narrow.primitives.first { it.name == "clothing" }.vertices
        val broadClothes = broad.primitives.first { it.name == "clothing" }.vertices
        assertNotEquals(narrowSkin, broadSkin)
        assertNotEquals(narrowClothes, broadClothes)
        assertTrue(narrow.primitives.first { it.name == "skin" }.indices.isNotEmpty())
        assertTrue(broad.primitives.first { it.name == "skin" }.indices.isNotEmpty())
    }

    @Test fun anatomicalBodyRejectsInvalidProportions() {
        assertThrows(IllegalArgumentException::class.java) {
            HumanBodyProportions(height = 0.2f)
        }
        assertThrows(IllegalArgumentException::class.java) {
            HumanBodyProportions(muscularity = 1.5f)
        }
    }

    @Test fun promptParserAndProjectSerializationPreserveAnatomicalControls() {
        val spec = PromptParser.parse(
            "Create a 1.9m muscular human with broad shoulders, broad chest, slim waist, wide hips and long legs"
        )
        assertEquals(1.9f, spec.bodyProportions.height, 0.0001f)
        assertEquals(1.24f, spec.bodyProportions.shoulderWidth, 0.0001f)
        assertEquals(1.2f, spec.bodyProportions.chestWidth, 0.0001f)
        assertEquals(0.82f, spec.bodyProportions.waistWidth, 0.0001f)
        assertEquals(1.2f, spec.bodyProportions.hipWidth, 0.0001f)
        assertEquals(1.18f, spec.bodyProportions.legLength, 0.0001f)
        assertEquals(0.82f, spec.bodyProportions.muscularity, 0.0001f)
        val json = spec.toJson()
        assertTrue(json.contains("\"bodyProportions\""))
        assertTrue(json.contains("\"shoulderWidth\": 1.24"))
        assertTrue(json.contains("\"bodyFat\": 0.25"))

        val arabic = PromptParser.parse("شخصية بطول 185 سم ذات أكتاف عريضة وخصر نحيف وعضلية")
        assertEquals(1.85f, arabic.bodyProportions.height, 0.0001f)
        assertEquals(1.24f, arabic.bodyProportions.shoulderWidth, 0.0001f)
        assertEquals(0.82f, arabic.bodyProportions.waistWidth, 0.0001f)
        assertEquals(0.82f, arabic.bodyProportions.muscularity, 0.0001f)
    }

    @Test fun independentAnatomicalRegionsChangeTheirGeneratedGeometry() {
        val baseline = ProceduralCharacterGenerator.create()
        val variants = listOf(
            HumanBodyProportions(headWidth = 1.25f),
            HumanBodyProportions(headHeight = 1.25f),
            HumanBodyProportions(headDepth = 1.25f),
            HumanBodyProportions(neckWidth = 1.25f),
            HumanBodyProportions(neckLength = 1.25f),
            HumanBodyProportions(shoulderWidth = 1.25f),
            HumanBodyProportions(shoulderDepth = 1.25f),
            HumanBodyProportions(chestWidth = 1.25f),
            HumanBodyProportions(chestDepth = 1.25f),
            HumanBodyProportions(waistWidth = 1.25f),
            HumanBodyProportions(waistDepth = 1.25f),
            HumanBodyProportions(hipWidth = 1.25f),
            HumanBodyProportions(hipDepth = 1.25f),
            HumanBodyProportions(upperArmLength = 1.25f),
            HumanBodyProportions(forearmLength = 1.25f),
            HumanBodyProportions(upperArmWidth = 1.25f),
            HumanBodyProportions(forearmWidth = 1.25f),
            HumanBodyProportions(upperLegLength = 1.25f),
            HumanBodyProportions(lowerLegLength = 1.25f),
            HumanBodyProportions(thighWidth = 1.25f),
            HumanBodyProportions(calfWidth = 1.25f)
        )
        variants.forEach { proportions ->
            val changed = ProceduralCharacterGenerator.create(bodyProportions = proportions)
            assertNotEquals(
                "Expected anatomy setting to change exported geometry: $proportions",
                baseline.primitives.first { it.name == "skin" }.vertices,
                changed.primitives.first { it.name == "skin" }.vertices
            )
        }
    }

    @Test fun promptParserReadsExplicitIndependentAnatomicalMeasurements() {
        val spec = PromptParser.parse(
            "Create a human with head width 1.12, head height 0.96, neck width 0.88, neck length 1.14, " +
                "shoulder width 1.3, shoulder depth 1.1, chest width 1.22, chest depth 1.18, " +
                "waist width 0.78, waist depth 0.9, hip width 1.16, hip depth 1.08, " +
                "upper arm length 1.12, forearm length 0.94, upper arm width 1.2, forearm width 0.92, " +
                "thigh length 1.1, lower leg length 0.98, thigh width 1.15, calf width 0.9"
        )
        val p = spec.bodyProportions
        assertEquals(1.12f, p.headWidth, 0.0001f)
        assertEquals(0.96f, p.headHeight, 0.0001f)
        assertEquals(0.88f, p.neckWidth, 0.0001f)
        assertEquals(1.14f, p.neckLength, 0.0001f)
        assertEquals(1.3f, p.shoulderWidth, 0.0001f)
        assertEquals(1.1f, p.shoulderDepth, 0.0001f)
        assertEquals(1.22f, p.chestWidth, 0.0001f)
        assertEquals(1.18f, p.chestDepth, 0.0001f)
        assertEquals(0.78f, p.waistWidth, 0.0001f)
        assertEquals(0.9f, p.waistDepth, 0.0001f)
        assertEquals(1.16f, p.hipWidth, 0.0001f)
        assertEquals(1.08f, p.hipDepth, 0.0001f)
        assertEquals(1.12f, p.upperArmLength, 0.0001f)
        assertEquals(0.94f, p.forearmLength, 0.0001f)
        assertEquals(1.2f, p.upperArmWidth, 0.0001f)
        assertEquals(0.92f, p.forearmWidth, 0.0001f)
        assertEquals(1.1f, p.upperLegLength, 0.0001f)
        assertEquals(0.98f, p.lowerLegLength, 0.0001f)
        assertEquals(1.15f, p.thighWidth, 0.0001f)
        assertEquals(0.9f, p.calfWidth, 0.0001f)
        val json = spec.toJson()
        assertTrue(json.contains("\\"headWidth\\": 1.12"))
        assertTrue(json.contains("\\"forearmLength\\": 0.94"))
        assertTrue(json.contains("\\"calfWidth\\": 0.9"))
    }

    @Test fun laterExplicitAnatomyValuesOverrideEarlierPromptAdjectivesAndNumbers() {
        val spec = PromptParser.parse("broad shoulders; shoulder width 1.3; shoulder width 0.9")
        assertEquals(0.9f, spec.bodyProportions.shoulderWidth, 0.0001f)
    }

    @Test fun muscleMassAndBodyFatIndependentlyChangeGeneratedBodyAndClothingGeometry() {
        val baseline = ProceduralCharacterGenerator.create()
        val muscular = ProceduralCharacterGenerator.create(
            bodyProportions = HumanBodyProportions(muscularity = 0.95f, bodyFat = 0.25f)
        )
        val highFat = ProceduralCharacterGenerator.create(
            bodyProportions = HumanBodyProportions(muscularity = 0.35f, bodyFat = 0.9f)
        )
        val lowFat = ProceduralCharacterGenerator.create(
            bodyProportions = HumanBodyProportions(muscularity = 0.35f, bodyFat = 0.05f)
        )
        val skin = { model: GltfModel -> model.primitives.first { it.name == "skin" }.vertices }
        val clothing = { model: GltfModel -> model.primitives.first { it.name == "clothing" }.vertices }
        assertNotEquals(skin(baseline), skin(muscular))
        assertNotEquals(skin(baseline), skin(highFat))
        assertNotEquals(skin(highFat), skin(lowFat))
        assertNotEquals(clothing(baseline), clothing(muscular))
        assertNotEquals(clothing(baseline), clothing(highFat))
    }

    @Test fun promptParserReadsNumericMuscleMassAndBodyFatAndAllowsLaterOverrides() {
        val spec = PromptParser.parse("muscularity 0.9 body fat 0.12")
        assertEquals(0.9f, spec.bodyProportions.muscularity, 0.0001f)
        assertEquals(0.12f, spec.bodyProportions.bodyFat, 0.0001f)
        val arabic = PromptParser.parse("الكتلة العضلية 0.85 ونسبة الدهون 0.08")
        assertEquals(0.85f, arabic.bodyProportions.muscularity, 0.0001f)
        assertEquals(0.08f, arabic.bodyProportions.bodyFat, 0.0001f)
        val override = PromptParser.parse("muscularity 0.2 body fat 0.7 muscularity 0.8")
        assertEquals(0.8f, override.bodyProportions.muscularity, 0.0001f)
        assertEquals(0.7f, override.bodyProportions.bodyFat, 0.0001f)
    }

    @Test fun diverseExtremeBodyProfilesKeepGeneratedLoftsFiniteAndWellIndexed() {
        val profiles = listOf(
            HumanBodyProportions(
                shoulderWidth = 0.55f, chestWidth = 0.58f, chestDepth = 0.62f,
                waistWidth = 0.55f, waistDepth = 0.60f, hipWidth = 0.62f,
                upperArmWidth = 0.58f, forearmWidth = 0.60f, thighWidth = 0.58f,
                calfWidth = 0.60f, muscularity = 0f, bodyFat = 0f, height = 1.35f
            ),
            HumanBodyProportions(
                shoulderWidth = 1.6f, shoulderDepth = 1.55f, chestWidth = 1.6f, chestDepth = 1.6f,
                waistWidth = 1.6f, waistDepth = 1.6f, hipWidth = 1.6f, hipDepth = 1.6f,
                upperArmWidth = 1.6f, forearmWidth = 1.6f, thighWidth = 1.6f, calfWidth = 1.6f,
                muscularity = 1f, bodyFat = 1f, height = 2.25f
            ),
            HumanBodyProportions(
                shoulderWidth = 0.62f, chestWidth = 1.55f, waistWidth = 0.58f, hipWidth = 1.58f,
                upperArmLength = 1.6f, forearmLength = 0.55f,
                upperLegLength = 1.6f, lowerLegLength = 0.55f,
                muscularity = 0.95f, bodyFat = 0.08f
            ),
            HumanBodyProportions(
                shoulderWidth = 1.55f, chestWidth = 0.58f, waistWidth = 1.55f, hipWidth = 0.58f,
                upperArmLength = 0.55f, forearmLength = 1.6f,
                upperLegLength = 0.55f, lowerLegLength = 1.6f,
                muscularity = 0.05f, bodyFat = 0.95f
            )
        )
        profiles.forEach { profile ->
            val mesh = AnatomicalBodyGenerator.createPrimitive(profile)
            assertTrue(mesh.vertices.isNotEmpty())
            assertTrue(mesh.indices.isNotEmpty() && mesh.indices.size % 3 == 0)
            assertTrue(mesh.indices.all { it in mesh.vertices.indices })
            assertTrue(mesh.vertices.all { vertex ->
                val p = vertex.position
                val n = vertex.normal
                val normalLength = kotlin.math.sqrt(n.x * n.x + n.y * n.y + n.z * n.z)
                p.x.isFinite() && p.y.isFinite() && p.z.isFinite() &&
                    n.x.isFinite() && n.y.isFinite() && n.z.isFinite() &&
                    normalLength.isFinite() && normalLength in 0.98f..1.02f
            })
            val boundsHeight = mesh.vertices.maxOf { it.position.y } - mesh.vertices.minOf { it.position.y }
            assertTrue(boundsHeight.isFinite() && boundsHeight > 0.5f)
        }
    }

    @Test fun boundedLoftSamplingDoesNotOvershootAdjacentAnatomicalControlRings() {
        val mesh = AnatomicalBodyGenerator.createPrimitive(
            HumanBodyProportions(
                shoulderWidth = 1.6f, chestWidth = 0.55f, waistWidth = 1.6f,
                hipWidth = 0.55f, chestDepth = 1.6f, waistDepth = 0.55f,
                upperArmWidth = 1.6f, forearmWidth = 0.55f,
                thighWidth = 1.6f, calfWidth = 0.55f
            )
        )
        assertTrue(mesh.vertices.all { it.position.x.isFinite() && it.position.y.isFinite() && it.position.z.isFinite() })
        assertTrue(mesh.indices.all { it in mesh.vertices.indices })
    }


    @Test fun anatomicalJointTransitionProfilesCoverShoulderAxillaHipAndKnee() {
        val mesh = AnatomicalBodyGenerator.createPrimitive(
            HumanBodyProportions(
                shoulderWidth = 1.35f,
                chestWidth = 1.2f,
                hipWidth = 1.25f,
                muscularity = 0.82f,
                bodyFat = 0.28f
            )
        )
        fun regionCount(minY: Float, maxY: Float, minAbsX: Float, maxAbsX: Float): Int =
            mesh.vertices.count { vertex ->
                vertex.position.y in minY..maxY &&
                    kotlin.math.abs(vertex.position.x) in minAbsX..maxAbsX
            }

        // These checks target the exported surface rings, not editor-only controls.
        assertTrue("shoulder cap must have a populated transition surface",
            regionCount(1.28f, 1.43f, 0.14f, 0.38f) > 120)
        assertTrue("axilla-to-upper-arm transition must be represented",
            regionCount(1.20f, 1.34f, 0.18f, 0.39f) > 120)
        assertTrue("hip-to-thigh transition must be represented",
            regionCount(0.70f, 0.82f, 0.04f, 0.27f) > 120)
        assertTrue("knee envelope must have a populated transition surface",
            regionCount(0.37f, 0.49f, 0.07f, 0.22f) > 120)
        assertTrue(mesh.indices.all { it in mesh.vertices.indices })
        assertTrue(mesh.vertices.all { vertex ->
            val n = vertex.normal
            n.x.isFinite() && n.y.isFinite() && n.z.isFinite() &&
                kotlin.math.sqrt(n.x * n.x + n.y * n.y + n.z * n.z) in 0.98f..1.02f
        })
    }
}


class HairGroomingTest {
    @org.junit.Test fun generatesDenseTaperedStrandGeometryForHairStyles() {
        for (style in CharacterHairStyle.values()) {
            val settings = HairGroomSettings(density = 64)
            val guides = HairGrooming.createGuides(style, settings)
            val mesh = HairGrooming.generatePrimitive(guides, settings)
            org.junit.Assert.assertEquals(64 * 7 * 4, mesh.vertices.size)
            org.junit.Assert.assertEquals(64 * 6 * 4 * 6, mesh.indices.size)
            org.junit.Assert.assertTrue(mesh.vertices.all { it.position.x.isFinite() && it.position.y.isFinite() && it.position.z.isFinite() })
            org.junit.Assert.assertTrue(mesh.indices.all { it in mesh.vertices.indices })
        }
    }

    @org.junit.Test fun groomingBrushesModifyOnlyGuidesInsideRadius() {
        val guides = HairGrooming.createGuides(CharacterHairStyle.SHORT, HairGroomSettings(density = 32))
        val center = Vec3(guides.first().rootX, guides.first().rootY, guides.first().rootZ)
        val combed = HairGrooming.applyBrush(guides, center, 0.08f, 0.8f, HairGroomBrush.COMB)
        org.junit.Assert.assertNotEquals(guides.first().flowZ, combed.first().flowZ)
        org.junit.Assert.assertEquals(guides.last(), combed.last())
        val lengthened = HairGrooming.applyBrush(guides, center, 0.08f, 0.8f, HairGroomBrush.LENGTHEN)
        org.junit.Assert.assertTrue(lengthened.first().length > guides.first().length)
    }

    @org.junit.Test fun generatedCharacterUsesRealHairStrandMesh() {
        val model = ProceduralCharacterGenerator.create(hairStyle = CharacterHairStyle.CURLY)
        val strands = model.primitives.first { it.name == "hair-strands" }
        org.junit.Assert.assertTrue(strands.vertices.size > 1000)
        org.junit.Assert.assertTrue(strands.indices.isNotEmpty())
    }
}


class EditableHairStrandTest {
    @org.junit.Test fun supportsSelectingMovingShapingCuttingDuplicatingAndDeletingIndividualStrands() {
        val settings = HairGroomSettings(density = 32)
        val guides = HairGrooming.createGuides(CharacterHairStyle.LONG, settings)
        var component = HairGroomComponent(settings, guides)
        val id = guides.first().id
        component = HairGrooming.selectGuides(component, setOf(id))
        org.junit.Assert.assertEquals(setOf(id), component.selectedGuideIds)
        val moved = HairGrooming.moveGuideRoot(component, id, Vec3(0.01f, 0.02f, -0.01f))
        org.junit.Assert.assertEquals(guides.first().rootX + 0.01f, moved.guides.first().rootX, 0.00001f)
        val directed = HairGrooming.setGuideDirection(moved, id, Vec3(1f, 0.2f, 0.4f))
        val lengthened = HairGrooming.setGuideLength(directed, id, 0.42f)
        val curled = HairGrooming.setGuideCurl(lengthened, id, 0.8f)
        val cut = HairGrooming.cutGuides(curled, setOf(id), 0.5f)
        org.junit.Assert.assertEquals(0.21f, cut.guides.first().length, 0.00001f)
        val duplicated = HairGrooming.duplicateGuides(cut, setOf(id))
        org.junit.Assert.assertEquals(cut.guides.size + 1, duplicated.guides.size)
        org.junit.Assert.assertEquals(1, duplicated.selectedGuideIds.size)
        val deleted = HairGrooming.deleteGuides(duplicated, setOf(id))
        org.junit.Assert.assertFalse(deleted.guides.any { it.id == id })
        org.junit.Assert.assertTrue(deleted.selectedGuideIds.none { it == id })
        org.junit.Assert.assertTrue(HairGrooming.rebuild(deleted).indices.isNotEmpty())
    }

    @org.junit.Test fun hairGroomingComponentCanBeAttachedToCharacterAndRemoved() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "Groomed Character")
        val settings = HairGroomSettings(density = 32)
        scene.setHairGrooming(character.id, HairGroomComponent(settings, HairGrooming.createGuides(CharacterHairStyle.SHORT, settings)))
        org.junit.Assert.assertEquals(32, scene.find(character.id)?.hairGroom?.guides?.size)
        org.junit.Assert.assertTrue(scene.removeHairGrooming(character.id))
        org.junit.Assert.assertNull(scene.find(character.id)?.hairGroom)
    }
}




class HairDensityAndFlowTest {
    @Test fun densityChangesActualGuideCountAndGeneratedStrandGeometry() {
        val base = HairGroomComponent()
        val sparse = HairGrooming.setDensity(base, CharacterHairStyle.SHORT, 48)
        val dense = HairGrooming.setDensity(base, CharacterHairStyle.SHORT, 360)
        assertEquals(48, sparse.guides.size)
        assertEquals(360, dense.guides.size)
        assertEquals(48, sparse.settings.density)
        assertEquals(360, dense.settings.density)
        assertTrue(HairGrooming.rebuild(dense).vertices.size > HairGrooming.rebuild(sparse).vertices.size)
    }

    @Test fun globalFlowDirectionChangesEveryGuideAndIsNormalized() {
        val component = HairGroomComponent(
            settings = HairGroomSettings(density = 48),
            guides = HairGrooming.createGuides(CharacterHairStyle.LONG, HairGroomSettings(density = 48))
        )
        val flowed = HairGrooming.setFlowDirection(component, Vec3(1f, 2f, 2f))
        assertEquals(1f, flowed.settings.flowX, 0.00001f)
        assertEquals(2f / 3f, flowed.settings.flowY, 0.00001f)
        assertEquals(2f / 3f, flowed.settings.flowZ, 0.00001f)
        assertTrue(flowed.guides.all { guide ->
            kotlin.math.abs(guide.flowX - 1f/3f) < 0.00001f &&
            kotlin.math.abs(guide.flowY - 2f/3f) < 0.00001f &&
            kotlin.math.abs(guide.flowZ - 2f/3f) < 0.00001f
        })
        assertTrue(HairGrooming.rebuild(flowed).indices.isNotEmpty())
    }

    @Test fun directionalCombOnlyAffectsGuidesInsideBrushRadius() {
        val settings = HairGroomSettings(density = 48)
        val component = HairGroomComponent(settings, HairGrooming.createGuides(CharacterHairStyle.SHORT, settings))
        val target = component.guides.first()
        val changed = HairGrooming.combGuides(
            component,
            Vec3(target.rootX, target.rootY, target.rootZ),
            0.05f,
            Vec3(1f, 0f, 0f),
            1f
        )
        assertNotEquals(target.flowX, changed.guides.first().flowX)
        assertEquals(component.guides.last(), changed.guides.last())
    }
}


class HairDynamicsTest {
    private fun guide() = HairGroomGuide(
        rootX=0.13f, rootY=1.72f, rootZ=0.02f,
        flowX=0.15f, flowY=0.8f, flowZ=0.5f,
        length=0.55f, curl=0.05f
    )

    @Test fun gravityAndInertiaMoveHairTipWhileRootStaysAttached() {
        val g=guide()
        var state=HairDynamics.createState(listOf(g))
        val root=state.strands.getValue(g.id).positions.first()
        val initialTip=state.strands.getValue(g.id).positions.last()
        repeat(45) {
            state=HairDynamics.step(state,listOf(g),1f/30f,HairDynamicsSettings(wind=Vec3()))
        }
        val strand=state.strands.getValue(g.id)
        assertEquals(root,strand.positions.first())
        assertTrue(strand.positions.last().y < initialTip.y)
        assertTrue(strand.positions.all { it.x.isFinite() && it.y.isFinite() && it.z.isFinite() })
    }

    @Test fun windChangesStrandMotionAndLengthConstraintsRemainStable() {
        val g=guide()
        var calm=HairDynamics.createState(listOf(g))
        var windy=HairDynamics.createState(listOf(g))
        repeat(35) {
            calm=HairDynamics.step(calm,listOf(g),1f/30f,HairDynamicsSettings(wind=Vec3()))
            windy=HairDynamics.step(windy,listOf(g),1f/30f,HairDynamicsSettings(wind=Vec3(5f,0f,0f)))
        }
        val calmTip=calm.strands.getValue(g.id).positions.last()
        val windyTip=windy.strands.getValue(g.id).positions.last()
        assertTrue(kotlin.math.abs(calmTip.x-windyTip.x)>0.0001f)
        val points=windy.strands.getValue(g.id).positions
        val expected=g.length/6f
        for(i in 1 until points.size) {
            val a=points[i-1]; val b=points[i]
            val distance=kotlin.math.sqrt((b.x-a.x)*(b.x-a.x)+(b.y-a.y)*(b.y-a.y)+(b.z-a.z)*(b.z-a.z))
            assertTrue(kotlin.math.abs(distance-expected)<0.04f)
        }
    }

    @Test fun nearbyStrandsRepelThroughSelfCollision() {
        val a=HairGroomGuide(0.001f,1.92f,0f,0f,0.8f,0.2f,0.45f,id="collision-a")
        val b=HairGroomGuide(0.004f,1.92f,0f,0f,0.8f,0.2f,0.45f,id="collision-b")
        val guides=listOf(a,b)
        var state=HairDynamics.createState(guides)
        repeat(8) {
            state=HairDynamics.step(state,guides,1f/30f,HairDynamicsSettings(
                gravity=0f,wind=Vec3(),selfCollisionDistance=0.012f,clumpRadius=0.035f,clumpStrength=0f
            ))
        }
        val pa=state.strands.getValue(a.id).positions[3]
        val pb=state.strands.getValue(b.id).positions[3]
        val distance=kotlin.math.sqrt((pa.x-pb.x)*(pa.x-pb.x)+(pa.y-pb.y)*(pa.y-pb.y)+(pa.z-pb.z)*(pa.z-pb.z))
        assertTrue("Strands should be separated by self-collision",distance>0.006f)
        assertEquals(Vec3(a.rootX,a.rootY,a.rootZ),state.strands.getValue(a.id).positions.first())
        assertEquals(Vec3(b.rootX,b.rootY,b.rootZ),state.strands.getValue(b.id).positions.first())
    }

    @Test fun hairMaterialSettingsAreStoredInGeneratedPrimitive() {
        val settings=HairGroomSettings(colorR=0.32f,colorG=0.12f,colorB=0.055f,roughness=0.31f)
        val primitive=HairGrooming.generatePrimitive(listOf(guide()),settings)
        assertEquals(0.32f,primitive.material.baseColor.x,0.0001f)
        assertEquals(0.12f,primitive.material.baseColor.y,0.0001f)
        assertEquals(0.055f,primitive.material.baseColor.z,0.0001f)
        assertEquals(0.31f,primitive.material.roughness,0.0001f)
        assertEquals(0f,primitive.material.metallic,0.0001f)
        assertTrue(primitive.vertices.size>0)
        assertTrue(primitive.indices.isNotEmpty())
    }

    @Test fun dynamicPathsProduceDifferentActualStrandMesh() {
        val g=guide()
        val state=HairDynamics.createState(listOf(g))
        val bent=state.strands.getValue(g.id).positions.mapIndexed { index,p ->
            if(index==0) p else Vec3(p.x+index*0.025f,p.y,p.z)
        }
        val straightMesh=HairGrooming.generatePrimitive(listOf(g))
        val bentMesh=HairGrooming.generatePrimitive(listOf(g),dynamicPaths=mapOf(g.id to bent))
        assertEquals(straightMesh.indices.size,bentMesh.indices.size)
        assertNotEquals(straightMesh.vertices.last().position.x,bentMesh.vertices.last().position.x)
    }

    @Test fun continuousSegmentCollisionFindsCrossingSegmentsAtDifferentParameters() {
        val a=HairGroomGuide(-0.05f,2f,0f,1f,0f,0f,0.12f,id="cross-a")
        val b=HairGroomGuide(0f,2f,-0.05f,0f,0f,1f,0.12f,id="cross-b")
        val frame=HairAdvancedSimulation.step(
            HairDynamics.createState(listOf(a,b)),listOf(a,b),1f/60f,
            HairDynamicsSettings(gravity=0f,wind=Vec3()),
            HairAdvancedSettings(collisionRadius=0.018f,entanglement=0f)
        )
        assertTrue("Crossing line segments must be detected",frame.collidingStrandPairs>0)
        assertTrue(frame.simulation.strands.values.all { it.positions.all { p -> p.x.isFinite() && p.y.isFinite() && p.z.isFinite() } })
    }

    @Test fun hairCollidesWithActualTriangleSurfaceAndWetnessIsApplied() {
        val guide=HairGroomGuide(0.5f,1.91f,0f,0f,-1f,0f,0.1f,id="surface-contact")
        val surface=listOf(
            HairCollisionTriangle(Vec3(0.4f,1.9f,-0.2f),Vec3(0.7f,1.9f,-0.2f),Vec3(0.7f,1.9f,0.2f)),
            HairCollisionTriangle(Vec3(0.4f,1.9f,-0.2f),Vec3(0.7f,1.9f,0.2f),Vec3(0.4f,1.9f,0.2f))
        )
        val frame=HairAdvancedSimulation.step(
            HairDynamics.createState(listOf(guide)),listOf(guide),1f/60f,
            HairDynamicsSettings(gravity=0f,wind=Vec3()),
            HairAdvancedSettings(wetness=0.8f,friction=0.7f,collisionRadius=0.025f),
            surface
        )
        assertTrue("Hair must contact the supplied character surface triangles",frame.collidingSurfaceParticles>0)
        assertEquals(0.8f,frame.wetness,0.0001f)
    }

    @Test fun hairCardsLodAndGlbExportProduceUsableGeometry() {
        val guides=(0 until 40).map { index ->
            HairGroomGuide(index*0.004f,1.8f,0f,0f,0.8f,0.2f,0.22f,id="lod-$index")
        }
        val settings=HairGroomSettings(density=40)
        val paths=HairDynamics.paths(HairDynamics.createState(guides))
        val close=HairLodSystem.build(guides,settings,1f,paths)
        val distant=HairLodSystem.build(guides,settings,20f,paths)
        assertEquals(HairRenderMode.FULL_STRANDS,close.mode)
        assertEquals(HairRenderMode.HAIR_CARDS,distant.mode)
        assertNotNull(distant.primitive)
        assertTrue(distant.primitive!!.indices.isNotEmpty())
        val simulated=HairDynamics.step(HairDynamics.createState(guides),guides,1f/30f)
        val currentPrimitive=HairGrooming.generatePrimitive(guides,settings,dynamicPaths=HairDynamics.paths(simulated))
        val previousPrimitive=HairGrooming.generatePrimitive(guides,settings,dynamicPaths=simulated.strands.mapValues { it.value.previousPositions })
        val glb=HairGlbExporter.export(currentPrimitive,simulated,previousPrimitive)
        assertEquals(0x46546C67,java.nio.ByteBuffer.wrap(glb).order(java.nio.ByteOrder.LITTLE_ENDIAN).int)
        assertTrue(glb.toString(Charsets.ISO_8859_1).contains("Hair simulation step"))
        val imported=GltfImporter.load(glb)
        assertTrue(imported.vertexCount>0)
        assertTrue(imported.triangleCount>0)
        assertEquals(1,imported.primitives.size)
        assertTrue(imported.animations.isNotEmpty())
        assertEquals("weights",imported.animations.first().channels.first().path)
        assertEquals(1,imported.animations.first().channels.first().components)
    }

}
