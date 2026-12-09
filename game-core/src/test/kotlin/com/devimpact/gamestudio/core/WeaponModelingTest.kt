package com.devimpact.gamestudio.core
import org.junit.Assert.*
import org.junit.Test
class WeaponModelingTest{
 private fun rigged():Pair<GameObjectScene,GameObject>{val s=GameObjectScene();val c=s.create(GameObjectType.CHARACTER,"Armed");s.generateAutoRig(c.id);return s to c}
 @Test fun allWeaponClassesProduceEditableMeshes(){WeaponClass.values().forEach{k->val d=WeaponCatalog.all().firstOrNull{it.weaponClass==k}?:WeaponDefinition("test-${k.name.lowercase()}","Test ${k.name}",k,20f,100f,2f,10,30,1.5f);val m=WeaponModeling.build(d);assertTrue(m.vertices.size>20);assertTrue(m.indices.size>30);assertTrue(m.indices.all{it in m.vertices.indices})}}
 @Test fun weaponIsEditableAndPersistsHandBinding(){val(s,c)=rigged();val w=s.createWeapon(c.id,WeaponCatalog.find("rifle")!!);assertNotNull(w.editableMesh);assertEquals(c.id,w.parentId);assertEquals("Hand_R",w.weaponAttachment!!.boneName);val copy=GameObjectScene(s.document()).find(w.id)!!;assertEquals(w.editableMesh,copy.editableMesh);assertEquals(w.weaponAttachment,copy.weaponAttachment)}
 @Test fun weaponCanDetachAndReattachToOtherHand(){val(s,a)=rigged();val b=s.create(GameObjectType.CHARACTER,"Second");s.generateAutoRig(b.id);val w=s.createWeapon(a.id,WeaponCatalog.find("sidearm")!!);s.detachWeapon(w.id);assertNull(w.parentId);s.attachWeapon(w.id,b.id,"Hand_L");assertEquals(b.id,w.parentId);assertEquals("Hand_L",w.weaponAttachment!!.boneName)}
 @Test fun gripOffsetsAreValidated(){val(s,c)=rigged();val w=s.createWeapon(c.id,WeaponCatalog.find("rifle")!!);val p=Float3(.03f,.04f,.05f);s.setWeaponAttachment(w.id,p,Float3(2f,4f,6f));assertEquals(p,w.weaponAttachment!!.offset);assertTrue(runCatching{s.setWeaponAttachment(w.id,Float3(Float.NaN,0f,0f))}.isFailure)}
 @Test fun removingRigDetachesWeaponButKeepsMesh(){val(s,c)=rigged();val w=s.createWeapon(c.id,WeaponCatalog.find("rifle")!!);s.removeAutoRig(c.id);assertNull(w.parentId);assertNull(w.weaponAttachment!!.characterId);assertNotNull(w.editableMesh)}
 @Test fun unknownHandBoneIsRejected(){val(s,c)=rigged();assertTrue(runCatching{s.createWeapon(c.id,WeaponCatalog.find("rifle")!!,"MissingHand")}.isFailure)}
}
