package com.devimpact.gamestudio.core
import kotlinx.serialization.Serializable
import kotlin.math.abs

@Serializable data class UrbanZone(val id:String,val name:String,val kind:CityZoneKind,val center:Float3,val width:Float,val depth:Float,val sceneObjectId:String,val parentZoneId:String?=null,val expansionLevel:Int=0,val active:Boolean=true)
@Serializable data class InteriorRoom(val id:String,val homeId:String,val name:String,val center:Float3,val width:Float,val depth:Float,val height:Float,val sceneRootId:String,val furnitureIds:List<String> = emptyList())
@Serializable enum class InteriorItemKind { BED,CHAIR,TABLE,CABINET,WARDROBE,SOFA,LAMP,CEILING_LIGHT,REFRIGERATOR,OVEN,STOVE,SINK,SHOWER,TOILET,TELEVISION,COMPUTER,PLANT,PICTURE,RUG,DOOR,WINDOW }
@Serializable enum class InteriorAction { SLEEP,SIT,OPEN,CLOSE,SWITCH_ON,SWITCH_OFF,STORE,TAKE }
@Serializable data class InteriorStoredItem(val itemId:String,val quantity:Int) { init { require(itemId.isNotBlank()&&quantity in 1..100000) } }
@Serializable data class InteriorItem(val id:String,val roomId:String,val kind:InteriorItemKind,val sceneObjectId:String,val position:Float3,val rotationDegrees:Float3=Float3(),val active:Boolean=true,val powered:Boolean=false,val open:Boolean=false,val storage:List<InteriorStoredItem> = emptyList())
@Serializable data class UrbanInteriorSnapshot(val zones:List<UrbanZone> = emptyList(),val rooms:List<InteriorRoom> = emptyList(),val items:List<InteriorItem> = emptyList())
data class InteriorActionResult(val item:InteriorItem,val message:String,val quantityChanged:Int=0)

/** Real scene-backed zoning, expansion, rooms, furniture, appliances and interaction state. */
class UrbanInteriorSystem(initial:UrbanInteriorSnapshot=UrbanInteriorSnapshot()) {
 private val zones=linkedMapOf<String,UrbanZone>().apply{initial.zones.forEach{put(it.id,it)}}
 private val rooms=linkedMapOf<String,InteriorRoom>().apply{initial.rooms.forEach{put(it.id,it)}}
 private val items=linkedMapOf<String,InteriorItem>().apply{initial.items.forEach{put(it.id,it)}}
 fun snapshot()=UrbanInteriorSnapshot(zones.values.toList(),rooms.values.toList(),items.values.toList())
 fun zones()=zones.values.filter{it.active}
 fun rooms(homeId:String)=rooms.values.filter{it.homeId==homeId}
 fun items(roomId:String)=items.values.filter{it.roomId==roomId&&it.active}
 fun zone(id:String)=zones[id]
 fun room(id:String)=rooms[id]
 fun item(id:String)=items[id]
 fun createZone(scene:GameObjectScene,id:String,name:String,kind:CityZoneKind,center:Float3,width:Float,depth:Float):UrbanZone {
  require(id.isNotBlank()&&id !in zones&&width.isFinite()&&depth.isFinite()&&width>=8f&&depth>=8f)
  require(listOf(center.x,center.y,center.z).all{it.isFinite()})
  val plot=scene.create(GameObjectType.CUBE,name+" "+kind.name+" Zone")
  plot.transform=ObjectTransform(Float3(center.x,center.y-0.05f,center.z),scale=Float3(width,0.1f,depth))
  plot.material=MaterialComponent(color=zoneColor(kind),roughness=0.96f);plot.collider=plot.collider!!.copy(shape=ColliderShape.BOX,isTrigger=true)
  return UrbanZone(id,name,kind,center,width,depth,plot.id).also{zones[id]=it}
 }
 fun expandZone(scene:GameObjectScene,parentId:String,newId:String,name:String,width:Float,depth:Float,direction:String):UrbanZone {
  val p=zones[parentId]?:error("Parent zone missing.");require(p.active&&newId !in zones&&width>=8f&&depth>=8f&&width.isFinite()&&depth.isFinite())
  val c=when(direction.uppercase()){"NORTH"->Float3(p.center.x,p.center.y,p.center.z-p.depth/2f-depth/2f-1f);"SOUTH"->Float3(p.center.x,p.center.y,p.center.z+p.depth/2f+depth/2f+1f);"EAST"->Float3(p.center.x+p.width/2f+width/2f+1f,p.center.y,p.center.z);"WEST"->Float3(p.center.x-p.width/2f-width/2f-1f,p.center.y,p.center.z);else->error("Invalid expansion direction.")}
  require(zones.values.filter{it.active}.none{abs(c.x-it.center.x)<(width+it.width)/2f&&abs(c.z-it.center.z)<(depth+it.depth)/2f}){"Expansion overlaps an existing zone."}
  val z=createZone(scene,newId,name,p.kind,c,width,depth);return z.copy(parentZoneId=parentId,expansionLevel=p.expansionLevel+1).also{zones[newId]=it}
 }
 fun createRoom(scene:GameObjectScene,home:HomeResidence,id:String,name:String,center:Float3,width:Float,depth:Float,height:Float=2.8f):InteriorRoom {
  require(id !in rooms&&width in 2f..30f&&depth in 2f..30f&&height in 2f..8f)
  require(scene.find(home.sceneRootId)?.active==true&&listOf(center.x,center.y,center.z).all{it.isFinite()})
  val root=scene.create(GameObjectType.EMPTY_PARENT,name+" Room",home.sceneRootId);root.transform=ObjectTransform(center)
  fun part(label:String,pos:Float3,size:Float3,solid:Boolean=true) { val o=scene.create(GameObjectType.CUBE,label,root.id);o.transform=ObjectTransform(pos,scale=size);o.material=MaterialComponent(color=Float3(0.76f,0.73f,0.66f),roughness=0.86f);if(solid)o.collider=o.collider!!.copy(shape=ColliderShape.BOX) }
  part(name+" Floor",Float3(0f,-0.06f,0f),Float3(width,0.12f,depth));part(name+" North Wall",Float3(0f,height/2f,-depth/2f),Float3(width,height,0.12f));part(name+" South Wall",Float3(0f,height/2f,depth/2f),Float3(width,height,0.12f));part(name+" West Wall",Float3(-width/2f,height/2f,0f),Float3(0.12f,height,depth));part(name+" East Wall",Float3(width/2f,height/2f,0f),Float3(0.12f,height,depth))
  return InteriorRoom(id,home.id,name,center,width,depth,height,root.id).also{rooms[id]=it}
 }
 fun furnish(scene:GameObjectScene,roomId:String,id:String,kind:InteriorItemKind,position:Float3,rotationDegrees:Float3=Float3()):InteriorItem {
  val r=rooms[roomId]?:error("Room missing.");require(id !in items&&listOf(position.x,position.y,position.z,rotationDegrees.x,rotationDegrees.y,rotationDegrees.z).all{it.isFinite()})
  require(abs(position.x)<=r.width/2f-0.25f&&abs(position.z)<=r.depth/2f-0.25f&&position.y in 0f..r.height)
  val root=scene.find(r.sceneRootId)?:error("Room root missing.");val light=kind==InteriorItemKind.LAMP||kind==InteriorItemKind.CEILING_LIGHT
  val o=scene.create(if(light)GameObjectType.LIGHT else GameObjectType.CUBE,kind.name.lowercase().replace('_',' ').replaceFirstChar{it.uppercase()},root.id)
  o.transform=ObjectTransform(position,rotationDegrees,dimensions(kind))
  if(light)o.light=LightComponent(kind="POINT",intensity=0f,range=if(kind==InteriorItemKind.CEILING_LIGHT)14f else 8f,enabled=false) else {o.material=MaterialComponent(color=itemColor(kind),roughness=0.78f);o.collider=o.collider!!.copy(shape=ColliderShape.BOX,isTrigger=kind in setOf(InteriorItemKind.RUG,InteriorItemKind.PICTURE))}
  val item=InteriorItem(id,roomId,kind,o.id,position,rotationDegrees);items[id]=item;rooms[roomId]=r.copy(furnitureIds=r.furnitureIds+id);return item
 }
 fun rearrange(scene:GameObjectScene,id:String,position:Float3,rotation:Float3):InteriorItem {
  val old=items[id]?:error("Item missing.");val r=rooms[old.roomId]?:error("Room missing.")
  require(abs(position.x)<=r.width/2f-0.25f&&abs(position.z)<=r.depth/2f-0.25f&&position.y in 0f..r.height&&listOf(position.x,position.y,position.z,rotation.x,rotation.y,rotation.z).all{it.isFinite()})
  val o=scene.find(old.sceneObjectId)?:error("Scene item missing.");o.transform=ObjectTransform(position,rotation,o.transform.scale)
  return old.copy(position=position,rotationDegrees=rotation).also{items[id]=it}
 }
 fun interact(scene:GameObjectScene,id:String,characterId:String,action:InteriorAction,stack:InteriorStoredItem?=null):InteriorActionResult {
  val old=items[id]?:error("Item missing.");val r=rooms[old.roomId]?:error("Room missing.");val actor=scene.find(characterId)?:error("Character missing.")
  require(old.active&&actor.active&&actor.type==GameObjectType.CHARACTER&&actor.character!=null)
  val root=scene.find(r.sceneRootId)?:error("Room root missing.");val dx=actor.transform.position.x-root.transform.position.x-old.position.x;val dy=actor.transform.position.y-root.transform.position.y-old.position.y;val dz=actor.transform.position.z-root.transform.position.z-old.position.z
  require(dx*dx+dy*dy+dz*dz<=16f){"Move closer to the item."};val o=scene.find(old.sceneObjectId)?:error("Scene object missing.");var changed=0
  val next=when(action){
   InteriorAction.SLEEP->{require(old.kind==InteriorItemKind.BED);old.copy(powered=true)}
   InteriorAction.SIT->{require(old.kind in setOf(InteriorItemKind.CHAIR,InteriorItemKind.SOFA));old.copy(powered=true)}
   InteriorAction.OPEN,InteriorAction.CLOSE->{require(old.kind in setOf(InteriorItemKind.CABINET,InteriorItemKind.WARDROBE,InteriorItemKind.REFRIGERATOR,InteriorItemKind.OVEN,InteriorItemKind.DOOR,InteriorItemKind.WINDOW));val open=action==InteriorAction.OPEN;o.collider=o.collider?.copy(enabled=!open);old.copy(open=open)}
   InteriorAction.SWITCH_ON,InteriorAction.SWITCH_OFF->{require(old.kind in setOf(InteriorItemKind.LAMP,InteriorItemKind.CEILING_LIGHT,InteriorItemKind.TELEVISION,InteriorItemKind.COMPUTER,InteriorItemKind.OVEN,InteriorItemKind.STOVE));val on=action==InteriorAction.SWITCH_ON;if(o.light!=null)o.light=o.light!!.copy(enabled=on,intensity=if(on)1.4f else 0f);old.copy(powered=on)}
   InteriorAction.STORE->{require(old.kind in setOf(InteriorItemKind.CABINET,InteriorItemKind.WARDROBE,InteriorItemKind.REFRIGERATOR)&&stack!=null);val p=old.storage.firstOrNull{it.itemId==stack.itemId};changed=stack.quantity;old.copy(storage=if(p==null)old.storage+stack else old.storage.map{if(it.itemId==stack.itemId)it.copy(quantity=Math.addExact(it.quantity,stack.quantity))else it})}
   InteriorAction.TAKE->{require(old.kind in setOf(InteriorItemKind.CABINET,InteriorItemKind.WARDROBE,InteriorItemKind.REFRIGERATOR)&&stack!=null);val p=old.storage.firstOrNull{it.itemId==stack.itemId}?:error("Stored item missing.");require(p.quantity>=stack.quantity);changed=-stack.quantity;val left=p.quantity-stack.quantity;old.copy(storage=if(left==0)old.storage.filterNot{it.itemId==stack.itemId}else old.storage.map{if(it.itemId==stack.itemId)it.copy(quantity=left)else it})}
  }
  items[id]=next;return InteriorActionResult(next,action.name+" completed for "+old.kind.name,changed)
 }
 fun removeItem(scene:GameObjectScene,id:String):Boolean {val old=items.remove(id)?:return false;scene.remove(old.sceneObjectId);rooms[old.roomId]?.let{rooms[old.roomId]=it.copy(furnitureIds=it.furnitureIds.filterNot{f->f==id})};return true}
 private fun zoneColor(k:CityZoneKind)=when(k){CityZoneKind.RESIDENTIAL->Float3(0.35f,0.62f,0.38f);CityZoneKind.COMMERCIAL->Float3(0.22f,0.48f,0.78f);CityZoneKind.INDUSTRIAL->Float3(0.58f,0.48f,0.32f);else->Float3(0.48f,0.5f,0.48f)}
 private fun dimensions(k:InteriorItemKind)=when(k){
  InteriorItemKind.BED->Float3(2f,0.45f,1.35f);InteriorItemKind.CHAIR->Float3(0.6f,0.95f,0.6f);InteriorItemKind.TABLE->Float3(1.5f,0.8f,1f);InteriorItemKind.CABINET,InteriorItemKind.WARDROBE->Float3(1f,1.8f,0.65f);InteriorItemKind.SOFA->Float3(2.2f,0.9f,0.9f);InteriorItemKind.LAMP,InteriorItemKind.CEILING_LIGHT->Float3(0.25f,0.25f,0.25f);InteriorItemKind.REFRIGERATOR->Float3(0.9f,2f,0.8f);InteriorItemKind.OVEN,InteriorItemKind.STOVE->Float3(0.8f,0.9f,0.7f);InteriorItemKind.SINK->Float3(1f,0.9f,0.6f);InteriorItemKind.SHOWER->Float3(1f,2f,1f);InteriorItemKind.TOILET->Float3(0.5f,0.8f,0.7f);InteriorItemKind.TELEVISION->Float3(1.4f,0.9f,0.12f);InteriorItemKind.COMPUTER->Float3(0.65f,0.55f,0.55f);InteriorItemKind.PLANT->Float3(0.45f,1f,0.45f);InteriorItemKind.PICTURE->Float3(1f,0.7f,0.08f);InteriorItemKind.RUG->Float3(2.2f,0.04f,1.6f);InteriorItemKind.DOOR->Float3(0.95f,2.1f,0.12f);InteriorItemKind.WINDOW->Float3(1.4f,1f,0.1f)
 }
 private fun itemColor(k:InteriorItemKind)=when(k){InteriorItemKind.BED,InteriorItemKind.CHAIR,InteriorItemKind.TABLE,InteriorItemKind.CABINET,InteriorItemKind.WARDROBE,InteriorItemKind.SOFA,InteriorItemKind.DOOR->Float3(0.42f,0.27f,0.16f);InteriorItemKind.WINDOW->Float3(0.28f,0.52f,0.68f);InteriorItemKind.PLANT->Float3(0.2f,0.55f,0.24f);InteriorItemKind.RUG->Float3(0.55f,0.2f,0.18f);else->Float3(0.55f,0.58f,0.6f)}
}
