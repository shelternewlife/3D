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
}
