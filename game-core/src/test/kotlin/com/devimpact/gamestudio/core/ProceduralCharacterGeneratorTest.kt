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
        assertEquals(1.335f, neutral.vertices.maxOf { it.position.y } - neutral.vertices.minOf { it.position.y }, 0.08f)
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

}
