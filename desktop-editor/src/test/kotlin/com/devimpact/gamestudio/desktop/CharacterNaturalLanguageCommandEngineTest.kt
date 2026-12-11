package com.devimpact.gamestudio.desktop

import com.devimpact.gamestudio.core.*
import org.junit.Assert.*
import org.junit.Test

class CharacterNaturalLanguageCommandEngineTest {
    @Test fun parsesArabicAndEnglishTargetsAndUnits() {
        assertEquals("nose-width", CharacterNaturalLanguageCommandEngine.parse("اجعل الأنف أعرض بنسبة 10%")?.target)
        assertEquals("nose-projection", CharacterNaturalLanguageCommandEngine.parse("reduce nose projection")?.target)
        assertEquals("nostril-width", CharacterNaturalLanguageCommandEngine.parse("صغّر فتحتي الأنف")?.target)
        assertEquals("nose-bridge", CharacterNaturalLanguageCommandEngine.parse("raise the nose bridge by 2 mm")?.target)
        assertEquals("eye-spacing", CharacterNaturalLanguageCommandEngine.parse("increase distance between eyes")?.target)
        assertEquals("eye-size", CharacterNaturalLanguageCommandEngine.parse("make eyes larger 5%")?.target)
        assertEquals("jaw-width", CharacterNaturalLanguageCommandEngine.parse("make the jaw wider")?.target)
        assertEquals("chin", CharacterNaturalLanguageCommandEngine.parse("اجعل الذقن أكثر بروزاً")?.target)
        assertEquals("face-length", CharacterNaturalLanguageCommandEngine.parse("increase face length")?.target)
        assertEquals("left", CharacterNaturalLanguageCommandEngine.parse("raise left eye height")?.side)
        assertEquals("roughness", CharacterNaturalLanguageCommandEngine.parse("make skin shinier")?.operation)
        assertTrue((CharacterNaturalLanguageCommandEngine.parse("make skin shinier")?.amount ?: 0f) < 0f)
    }

    @Test fun executesLocalizedDeformationWithoutChangingOtherCharacter() {
        val scene = GameObjectScene()
        val first = scene.create(GameObjectType.CHARACTER, "First")
        val second = scene.create(GameObjectType.CHARACTER, "Second")
        val firstBefore = first.editableMesh?.vertices
        val untouched = second.editableMesh?.vertices
        val result = CharacterNaturalLanguageCommandEngine.execute("make the nose wider by 10%", scene, first.id)
        assertTrue(result.message, result.accepted)
        assertNotEquals(firstBefore, scene.find(first.id)?.editableMesh?.vertices)
        assertEquals(untouched, scene.find(second.id)?.editableMesh?.vertices)
    }

    @Test fun rejectsMissingHairAndUnsupportedFacialExpressionMuscles() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "Test")
        assertFalse(CharacterNaturalLanguageCommandEngine.execute("make hair longer 20%", scene, character.id).accepted)
        assertFalse(CharacterNaturalLanguageCommandEngine.execute("activate zygomaticus 40%", scene, character.id).accepted)
    }

    @Test fun materialCommandChangesPersistentPbrData() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "Test")
        val before = character.material
        val result = CharacterNaturalLanguageCommandEngine.execute("make skin blue", scene, character.id)
        assertTrue(result.message, result.accepted)
        assertNotEquals(before, character.material)
        assertEquals(Float3(.04f, .22f, .85f), character.material?.color)
    }

    @Test fun hairCommandsChangeActualGuideAndGroomSettings() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "Hair")
        val guide = HairGroomGuide(0f, 1.7f, 0f, 0f, 1f, 0f, .2f)
        scene.setHairGrooming(character.id, HairGroomComponent(guides = listOf(guide)))
        val before = scene.find(character.id)!!.hairGroom!!
        val result = CharacterNaturalLanguageCommandEngine.execute("make hair longer 20%", scene, character.id)
        assertTrue(result.message, result.accepted)
        val after = scene.find(character.id)!!.hairGroom!!
        assertTrue(after.guides.single().length > before.guides.single().length)
        assertTrue(after.settings.length > before.settings.length)
    }

    @Test fun masticatoryMuscleCommandsDriveTheMandibleSolver() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "Jaw")
        scene.generateMandibleRig(character.id)
        val before = character.editableMesh?.vertices
        val result = CharacterNaturalLanguageCommandEngine.execute("activate masseter 40%", scene, character.id)
        assertTrue(result.message, result.accepted)
        assertTrue(character.mandibleMuscleDriven)
        assertEquals(.4f, character.mandibleMuscleActivations["masseter"] ?: -1f, .0001f)
        assertNotEquals(before, character.editableMesh?.vertices)
    }

    @Test fun jawOpeningUsesTheMandibleRig() {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "Jaw")
        val before = character.editableMesh?.vertices
        val result = CharacterNaturalLanguageCommandEngine.execute("open jaw 15 degrees", scene, character.id)
        assertTrue(result.message, result.accepted)
        assertNotNull(character.mandibleRig)
        assertNotEquals(before, character.editableMesh?.vertices)
    }

    @Test fun parsesBilingualFacialMuscleAndExpressionCommands() {
        val zygomaticus = CharacterNaturalLanguageCommandEngine.parse("activate zygomaticus major 40%")
        assertEquals("facial-muscle", zygomaticus?.domain)
        assertEquals("zygomaticus_major", zygomaticus?.target)
        assertEquals(.4f, zygomaticus?.amount ?: -1f, .0001f)
        val orbicularis = CharacterNaturalLanguageCommandEngine.parse("فعّل العضلة الدويرية للعين اليمنى")
        assertEquals("orbicularis_oculi", orbicularis?.target)
        assertEquals("right", orbicularis?.side)
        assertEquals("smile", CharacterNaturalLanguageCommandEngine.parse("نفّذ ابتسامة خفيفة")?.target)
    }

    @Test fun refusesCommandsWithoutASelectedCharacter() {
        assertFalse(CharacterNaturalLanguageCommandEngine.execute("make the nose wider", GameObjectScene(), null).accepted)
    }
}
