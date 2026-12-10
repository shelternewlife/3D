package com.devimpact.gamestudio.desktop
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.devimpact.gamestudio.core.*

@Composable
internal fun MilitaryFieldEquipmentDialog(scene:GameObjectSceneDocument,onSceneChange:(GameObjectSceneDocument)->Unit,onStatus:(String)->Unit,onDismiss:()->Unit) {
 var doc by remember { mutableStateOf(scene) };var selectedId by remember{mutableStateOf(scene.objects.firstOrNull{it.type==GameObjectType.CHARACTER}?.id)}
 var kind by remember{mutableStateOf(InfantryEquipmentKind.HELMET)};var rarity by remember{mutableStateOf(InfantryEquipmentRarity.COMMON)}
 var channel by remember{mutableStateOf("command")};var frequency by remember{mutableStateOf("150")};var range by remember{mutableStateOf("500")}
 var x by remember{mutableStateOf("0")};var y by remember{mutableStateOf("0")};var z by remember{mutableStateOf("0")};var msg by remember{mutableStateOf("Hold position")}
 var base by remember{mutableStateOf<DefenseBase?>(null)};var status by remember{mutableStateOf("Choose a soldier and manage equipment condition.")}
 val audio=remember{SpatialAudioRuntime()};DisposableEffect(Unit){onDispose{audio.close()}}
 val sceneGraph=remember(doc){GameObjectScene(doc)};val soldiers=sceneGraph.all().filter{it.type==GameObjectType.CHARACTER&&it.character!=null};val selected=soldiers.firstOrNull{it.id==selectedId}
 val gear=remember{InfantryEquipmentSystem()};val cover=remember{InfantryCoverSystem()}
 fun commit(g:GameObjectScene,s:String){doc=g.document();onSceneChange(doc);status=s;onStatus(s)}
 LaunchedEffect(doc){gear.hydrate(GameObjectScene(doc))}
 Dialog(onDismissRequest=onDismiss){Surface(shape=MaterialTheme.shapes.large,modifier=Modifier.widthIn(min=700.dp,max=980.dp).heightIn(max=850.dp)){
  Column(Modifier.fillMaxWidth().padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
   Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){Text("MILITARY FIELD EQUIPMENT & DEFENSE",style=MaterialTheme.typography.titleLarge);TextButton(onClick=onDismiss){Text("Close")}}
   Divider()
   Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(14.dp)){
    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(6.dp)){
     Text("Soldier equipment · Head / Body / Hands / Back / Special",style=MaterialTheme.typography.titleMedium)
     var soldierMenu by remember{mutableStateOf(false)}
     Box{OutlinedButton(onClick={soldierMenu=true},modifier=Modifier.fillMaxWidth()){Text(selected?.name?:"Select soldier")};DropdownMenu(soldierMenu,{soldierMenu=false}){soldiers.forEach{o->DropdownMenuItem(text={Text(o.name)},onClick={selectedId=o.id;soldierMenu=false})}}}
     val equipped=selected?.infantryEquipment?.items.orEmpty()
     Text(if(equipped.isEmpty())"Loadout: empty" else equipped.joinToString("\n"){it.kind.name+" · "+it.slot.name+" · "+it.rarity.name+" · "+it.durability.toInt()+"/"+it.maxDurability.toInt()+(if(it.broken)" · BROKEN" else "")},style=MaterialTheme.typography.bodySmall)
     var gearMenu by remember{mutableStateOf(false)}
     Box{OutlinedButton(onClick={gearMenu=true},modifier=Modifier.fillMaxWidth()){Text(kind.name+" ("+kind.slot.name+")")};DropdownMenu(gearMenu,{gearMenu=false}){InfantryEquipmentKind.entries.forEach{k->DropdownMenuItem(text={Text(k.name+" · "+k.slot.name)},onClick={kind=k;gearMenu=false})}}}
     var rarityMenu by remember{mutableStateOf(false)}
     Box{OutlinedButton(onClick={rarityMenu=true},modifier=Modifier.fillMaxWidth()){Text("Rarity: "+rarity.name)};DropdownMenu(rarityMenu,{rarityMenu=false}){InfantryEquipmentRarity.entries.forEach{r->DropdownMenuItem(text={Text(r.name)},onClick={rarity=r;rarityMenu=false})}}}
     Button(onClick={runCatching{
      val g=GameObjectScene(doc);val actor=g.find(selectedId?:error("Select soldier."))?:error("Soldier missing.")
      val rf=frequency.toFloatOrNull()?:error("Invalid frequency.");val rr=range.toFloatOrNull()?:error("Invalid range.")
      val radio=kind==InfantryEquipmentKind.RADIO||kind==InfantryEquipmentKind.RADIO_JAMMER
      val item=InfantryEquipmentItem(kind,protection=when(kind){InfantryEquipmentKind.HELMET->0.65f;InfantryEquipmentKind.BODY_ARMOR->0.55f;else->0f},visionMultiplier=when(kind){InfantryEquipmentKind.NIGHT_VISION->2f;InfantryEquipmentKind.BINOCULARS->2.5f;InfantryEquipmentKind.EYE_PROTECTION->1.15f;InfantryEquipmentKind.RANGEFINDER->1.4f;else->1f},hearingMultiplier=if(kind==InfantryEquipmentKind.HELMET)0.82f else 1f,radioRange=if(radio)rr else 0f,channel=channel,frequencyMHz=rf,transmitPower=if(radio)8f else 1f,jammerRange=if(kind==InfantryEquipmentKind.RADIO_JAMMER)rr else 0f,rarity=rarity,maxDurability=when(rarity){InfantryEquipmentRarity.COMMON->100f;InfantryEquipmentRarity.RARE->140f;InfantryEquipmentRarity.EPIC->180f;InfantryEquipmentRarity.LEGENDARY->240f},durability=when(rarity){InfantryEquipmentRarity.COMMON->100f;InfantryEquipmentRarity.RARE->140f;InfantryEquipmentRarity.EPIC->180f;InfantryEquipmentRarity.LEGENDARY->240f})
      gear.hydrate(g);val old=gear.replace(g,actor.id,item);commit(g,"Equipped "+kind.name+" ["+rarity.name+"]"+(if(old!=null)"; previous slot item replaced." else "."))
     }.onFailure{status=it.message?: "Equipment failed."}},modifier=Modifier.fillMaxWidth(),enabled=selected!=null){Text("Equip / replace slot")}
     OutlinedButton(onClick={runCatching{val g=GameObjectScene(doc);gear.hydrate(g);gear.unequip(g,selectedId?:error("Select soldier."),kind);commit(g,"Unequipped "+kind.name)}.onFailure{status=it.message?: "Unequip failed."}},modifier=Modifier.fillMaxWidth(),enabled=selected!=null){Text("Unequip")}
     OutlinedButton(onClick={runCatching{val g=GameObjectScene(doc);gear.hydrate(g);val worn=gear.consumeDurability(g,selectedId?:error("Select soldier."),kind,10f);commit(g,kind.name+" wear: "+worn.durability.toInt()+"/"+worn.maxDurability.toInt()+(if(worn.broken) " · BROKEN — effects disabled" else ""))}.onFailure{status=it.message?: "Wear failed."}},modifier=Modifier.fillMaxWidth(),enabled=equipped.any{it.kind==kind&&!it.broken}){Text("Apply 10 durability wear")}
     OutlinedButton(onClick={runCatching{val g=GameObjectScene(doc);gear.hydrate(g);val fixed=gear.repair(g,selectedId?:error("Select soldier."),kind,25f);commit(g,"Repaired "+kind.name+": "+fixed.durability.toInt()+"/"+fixed.maxDurability.toInt())}.onFailure{status=it.message?: "Repair failed."}},modifier=Modifier.fillMaxWidth(),enabled=equipped.any{it.kind==kind&&it.durability<it.maxDurability}){Text("Repair +25")}
     OutlinedButton(onClick={runCatching{val g=GameObjectScene(doc);gear.hydrate(g);val fixed=gear.maintain(g,selectedId?:error("Select soldier."),kind);commit(g,"Maintained "+kind.name+": "+fixed.durability.toInt()+"/"+fixed.maxDurability.toInt())}.onFailure{status=it.message?: "Maintenance failed."}},modifier=Modifier.fillMaxWidth(),enabled=equipped.any{it.kind==kind&&!it.broken&&it.durability<it.maxDurability}){Text("Maintenance")}
     OutlinedTextField(channel,{channel=it},label={Text("Radio channel")},modifier=Modifier.fillMaxWidth())
     OutlinedTextField(frequency,{frequency=it},label={Text("Frequency MHz")},modifier=Modifier.fillMaxWidth())
     OutlinedTextField(range,{range=it},label={Text("Radio / jammer range")},modifier=Modifier.fillMaxWidth())
     OutlinedTextField(msg,{msg=it},label={Text("Radio message")},modifier=Modifier.fillMaxWidth())
     Button(onClick={runCatching{val g=GameObjectScene(doc);gear.hydrate(g);val sid=selectedId?:error("Select sender.");val rid=soldiers.firstOrNull{it.id!=sid&&it.infantryEquipment?.items?.any{e->e.kind==InfantryEquipmentKind.RADIO&&!e.broken}==true}?.id?:error("No second soldier with working radio.");val result=gear.sendRadio(g,sid,rid,msg);commit(g,"Radio "+(if(result.delivered)"delivered" else "blocked")+" · quality "+(result.signalQuality*100).toInt()+"% · jammers "+result.interferenceSources)}.onFailure{status=it.message?: "Radio failed."}},modifier=Modifier.fillMaxWidth(),enabled=selected!=null){Text("Transmit radio")}
     OutlinedButton(onClick={runCatching{val g=GameObjectScene(doc);gear.hydrate(g);val sid=selectedId?:error("Select scout.");val contacts=gear.detectNearby(g,sid);commit(g,"Detector scan: "+contacts.size+" contacts"+(if(contacts.isEmpty())"." else " · "+contacts.take(4).joinToString{it.name+" ("+it.distanceMeters.toInt()+"m)"}))}.onFailure{status=it.message?: "Detector scan failed."}},modifier=Modifier.fillMaxWidth(),enabled=equipped.any{it.kind==InfantryEquipmentKind.DETECTOR&&!it.broken}){Text("Scan with detector")}
     OutlinedButton(onClick={runCatching{val g=GameObjectScene(doc);gear.hydrate(g);val sid=selectedId?:error("Select navigator.");val target=soldiers.firstOrNull{it.id!=sid}?:error("Need a target character.");val reading=gear.navigationReading(g,sid,target.id);commit(g,reading.source+" · bearing "+reading.bearingDegrees.toInt()+"° · distance "+reading.distanceMeters.toInt()+" m · target "+target.name)}.onFailure{status=it.message?: "Navigation failed."}},modifier=Modifier.fillMaxWidth(),enabled=selected!=null&&soldiers.size>1){Text("Use compass / GPS / rangefinder")}
     OutlinedButton(onClick={runCatching{val g=GameObjectScene(doc);val src=selected?:error("Select source.");val listener=soldiers.firstOrNull{it.id!=src.id}?:error("Need another soldier.");val sample=InfantryAcousticSystem.evaluate(g,src.id,listener.id);audio.playTone(src.transform.position,listener.transform.position,Float3(0f,0f,1f),1f-sample.occlusion);status="3D sound audible="+sample.audible+" pressure="+sample.soundPressure+" obstruction="+(1f-sample.occlusion);onStatus(status)}.onFailure{status=it.message?: "Acoustic test failed."}},modifier=Modifier.fillMaxWidth(),enabled=soldiers.size>1){Text("Play 3D acoustic test")}
    }
    Divider(Modifier.width(1.dp).height(550.dp))
    Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(6.dp)){
     Text("Defenses and cover",style=MaterialTheme.typography.titleMedium)
     OutlinedTextField(x,{x=it},label={Text("World X")},modifier=Modifier.fillMaxWidth());OutlinedTextField(y,{y=it},label={Text("World Y")},modifier=Modifier.fillMaxWidth());OutlinedTextField(z,{z=it},label={Text("World Z")},modifier=Modifier.fillMaxWidth())
     Button(onClick={runCatching{val g=GameObjectScene(doc);base=DefenseConstructionSystem.buildBase(g,DefenseBaseConfig(origin=Float3(x.toFloat(),y.toFloat(),z.toFloat())));commit(g,"Built defensive base: walls, gate, watchtowers and bunker.")}.onFailure{status=it.message?: "Base build failed."}},modifier=Modifier.fillMaxWidth()){Text("Build defensive base")}
     Button(onClick={runCatching{val g=GameObjectScene(doc);val b=base?:error("Build base first.");base=DefenseConstructionSystem.addTrench(g,b,Float3(x.toFloat(),y.toFloat(),z.toFloat()));commit(g,"Built collidable trench with floor, revetments and firing step.")}.onFailure{status=it.message?: "Trench build failed."}},modifier=Modifier.fillMaxWidth()){Text("Build trench")}
     Button(onClick={runCatching{val g=GameObjectScene(doc);val b=base?:error("Build base first.");base=DefenseConstructionSystem.addGuardPost(g,b,Float3(x.toFloat(),y.toFloat(),z.toFloat()));commit(g,"Built raised guard post with platform, supports, parapets and ramp.")}.onFailure{status=it.message?: "Guard post build failed."}},modifier=Modifier.fillMaxWidth()){Text("Build guard post")}
     OutlinedButton(onClick={runCatching{val g=GameObjectScene(doc);val a=cover.takeCover(g,selectedId?:error("Select soldier."),Float3(x.toFloat(),y.toFloat(),z.toFloat()),posture=InfantryPosture.CROUCHING);commit(g,"Soldier assigned to cover "+a.coverObjectId)}.onFailure{status=it.message?: "Cover failed."}},modifier=Modifier.fillMaxWidth(),enabled=selected!=null){Text("Take cover")}
     OutlinedButton(onClick={runCatching{val g=GameObjectScene(doc);cover.setPosture(g,selectedId?:error("Select soldier."),InfantryPosture.PRONE);commit(g,"Soldier went prone.")}.onFailure{status=it.message?: "Posture failed."}},modifier=Modifier.fillMaxWidth(),enabled=selected!=null){Text("Go prone")}
     OutlinedButton(onClick={runCatching{val g=GameObjectScene(doc);cover.leaveCover(g,selectedId?:error("Select soldier."));commit(g,"Soldier left cover.")}.onFailure{status=it.message?: "Cover exit failed."}},modifier=Modifier.fillMaxWidth(),enabled=selected!=null){Text("Leave cover")}
     Text(status,style=MaterialTheme.typography.bodySmall)
     Text("Equipment condition and rarity are stored in each soldier's scene component and saved with the project scene.",style=MaterialTheme.typography.bodySmall)
    }
   }
  }
 }}
}
