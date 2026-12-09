package com.devimpact.gamestudio.core
import org.junit.Assert.*
import org.junit.Test

class UrbanInteriorSystemTest {
 private fun home(scene:GameObjectScene):Pair<GameObject,HomeResidence> {
  val owner=scene.create(GameObjectType.CHARACTER,"Resident")
  return owner to HousingSystem().createHome(scene,owner.id,"Home",Float3(0f,0f,0f))
 }
 @Test fun zoningAndUrbanExpansionCreateDistinctSceneZones() {
  val scene=GameObjectScene();val system=UrbanInteriorSystem()
  val residential=system.createZone(scene,"res","Residential",CityZoneKind.RESIDENTIAL,Float3(),30f,30f)
  val commercial=system.expandZone(scene,residential.id,"shops","Commercial",20f,20f,"EAST")
  val industrial=system.expandZone(scene,commercial.id,"industry","Industrial",25f,25f,"NORTH")
  assertEquals(CityZoneKind.RESIDENTIAL,residential.kind)
  assertEquals(CityZoneKind.COMMERCIAL,commercial.kind)
  assertEquals(CityZoneKind.INDUSTRIAL,industrial.kind)
  assertEquals(1,commercial.expansionLevel)
  assertTrue(scene.find(industrial.sceneObjectId)!!.active)
  assertNotNull(runCatching{system.expandZone(scene,residential.id,"overlap","Overlap",20f,20f,"EAST")}.exceptionOrNull())
 }
 @Test fun roomsHaveCollidableGeometryAndFunctionalFurniture() {
  val scene=GameObjectScene();val (owner,home)=home(scene);val system=UrbanInteriorSystem()
  val room=system.createRoom(scene,home,"bedroom","Bedroom",Float3(),6f,5f)
  val subtree=scene.subtree(room.sceneRootId)
  assertTrue(subtree.count{it.collider?.enabled==true}>=5)
  val bed=system.furnish(scene,room.id,"bed",InteriorItemKind.BED,Float3(0f,0.25f,0f))
  val chair=system.furnish(scene,room.id,"chair",InteriorItemKind.CHAIR,Float3(1.5f,0.4f,0f))
  assertTrue(system.interact(scene,bed.id,owner.id,InteriorAction.SLEEP).item.powered)
  assertTrue(system.interact(scene,chair.id,owner.id,InteriorAction.SIT).item.powered)
 }
 @Test fun appliancesLightingStorageAndArrangementAreOperable() {
  val scene=GameObjectScene();val (owner,home)=home(scene);val system=UrbanInteriorSystem()
  val room=system.createRoom(scene,home,"kitchen","Kitchen",Float3(),6f,5f)
  val fridge=system.furnish(scene,room.id,"fridge",InteriorItemKind.REFRIGERATOR,Float3(-1f,1f,0f))
  system.interact(scene,fridge.id,owner.id,InteriorAction.STORE,InteriorStoredItem("food",8))
  assertEquals(8,system.item(fridge.id)!!.storage.single().quantity)
  system.interact(scene,fridge.id,owner.id,InteriorAction.TAKE,InteriorStoredItem("food",3))
  assertEquals(5,system.item(fridge.id)!!.storage.single().quantity)
  val lamp=system.furnish(scene,room.id,"lamp",InteriorItemKind.LAMP,Float3(0f,2f,0f))
  system.interact(scene,lamp.id,owner.id,InteriorAction.SWITCH_ON)
  assertTrue(scene.find(lamp.sceneObjectId)!!.light!!.enabled)
  val moved=system.rearrange(scene,fridge.id,Float3(1f,1f,0f),Float3(0f,90f,0f))
  assertEquals(1f,moved.position.x)
  assertEquals(90f,scene.find(fridge.sceneObjectId)!!.transform.rotationDegrees.y)
 }
 @Test fun snapshotRestoresZonesRoomsAndInteractionState() {
  val scene=GameObjectScene();val (_,home)=home(scene);val system=UrbanInteriorSystem()
  system.createZone(scene,"z","Housing",CityZoneKind.RESIDENTIAL,Float3(),30f,30f)
  val room=system.createRoom(scene,home,"r","Living",Float3(),5f,5f)
  system.furnish(scene,room.id,"tv",InteriorItemKind.TELEVISION,Float3(0f,1f,0f))
  val restored=UrbanInteriorSystem(system.snapshot())
  assertEquals(CityZoneKind.RESIDENTIAL,restored.zone("z")!!.kind)
  assertEquals(InteriorItemKind.TELEVISION,restored.item("tv")!!.kind)
 }
}
