package com.devimpact.gamestudio.desktop
import com.devimpact.gamestudio.core.*
import org.junit.Assert.*
import org.junit.Test

class CharacterNaturalLanguageCommandEngineTest {
 @Test fun parsesArabicAndEnglishTargets() {
  assertEquals("nose-width",CharacterNaturalLanguageCommandEngine.parse("اجعل الأنف أعرض بنسبة 10%")?.target)
  assertEquals("nose-projection",CharacterNaturalLanguageCommandEngine.parse("reduce nose projection")?.target)
  assertEquals("eye-spacing",CharacterNaturalLanguageCommandEngine.parse("increase distance between eyes")?.target)
  assertEquals("jaw",CharacterNaturalLanguageCommandEngine.parse("make the jaw wider")?.target)
  assertEquals("chin",CharacterNaturalLanguageCommandEngine.parse("اجعل الذقن أكثر بروزاً")?.target)
 }
 @Test fun executesLocalizedDeformationWithoutChangingOtherCharacter() {
  val scene=GameObjectScene();val first=scene.create(GameObjectType.CHARACTER,"First");val second=scene.create(GameObjectType.CHARACTER,"Second")
  val untouched=second.editableMesh?.vertices
  val result=CharacterNaturalLanguageCommandEngine.execute("make the nose wider by 10%",scene,first.id)
  assertTrue(result.message,result.accepted)
  assertEquals(untouched,scene.find(second.id)?.editableMesh?.vertices)
 }
 @Test fun rejectsMissingHairAndUnwiredFacialMuscles() {
  val scene=GameObjectScene();val c=scene.create(GameObjectType.CHARACTER,"Test")
  assertFalse(CharacterNaturalLanguageCommandEngine.execute("make hair longer 20%",scene,c.id).accepted)
  assertFalse(CharacterNaturalLanguageCommandEngine.execute("activate zygomaticus 40%",scene,c.id).accepted)
 }
 @Test fun materialCommandChangesPbrData() {
  val scene=GameObjectScene();val c=scene.create(GameObjectType.CHARACTER,"Test");val before=c.material
  val result=CharacterNaturalLanguageCommandEngine.execute("make skin blue",scene,c.id)
  assertTrue(result.message,result.accepted);assertNotEquals(before,c.material)
 }
}
