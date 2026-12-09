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
 var kind by remember{mutableStateOf(InfantryEquipmentKind.HELMET)};var channel by remember{mutableStateOf("command")};var frequency by remember{mutableStateOf("150")};var range by remember{mutableStateOf("500")}
 var x by remember{mutableStateOf("0")};var y by remember{mutableStateOf("0")};var z by remember{mutableStateOf("0")};var msg by remember{mutableStateOf("Hold position")}
 var base by remember{mutableStateOf<DefenseBase?>(null)};var status by remember{mutableStateOf("Choose a soldier or build defensive structures.")}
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
     Text("Soldier equipment",style=MaterialTheme.typography.titleMedium)
     var soldierMenu by remember{mutableStateOf(false)}
     Box{OutlinedButton(onClick={soldierMenu=true},modifier=Modifier.fillMaxWidth()){Text(selected?.name?:"Select soldier")};DropdownMenu(soldierMenu,{soldierMenu=false}){soldiers.forEach{o->DropdownMenuItem(text={Text(o.name)},onClick={selectedId=o.id;soldierMenu=false})}}}
     Text("Loadout: "+(selected?.infantryEquipment?.items?.joinToString{it.kind.name}?: "empty"),style=MaterialTheme.typography.bodySmall)
     var gearMenu by remember{mutableStateOf(false)}
     Box{OutlinedButton(onClick={gearMenu=true},modifier=Modifier.fillMaxWidth()){Text(kind.name)};DropdownMenu(gearMenu,{gearMenu=false}){InfantryEquipmentKind.entries.forEach{k->DropdownMenuItem(text={Text(k.name)},onClick={kind=k;gearMenu=false})}}}
     Button(onClick={runCatching{
      val g=GameObjectScene(doc);val actor=g.find(selectedId?:error("Select soldier."))?:error("Soldier missing.")
      val isRadio=kind==InfantryEquipmentKind.RADIO||kind==InfantryEquipmentKind.RADIO_JAMMER
      val rf=frequency.toFloatOrNull()?:error("Invalid frequency.");val rr=range.toFloatOrNull()?:error("Invalid range.")
      val item=InfantryEquipmentItem(kind,protection=when(kind){InfantryEquipmentKind.HELMET->0.65f;InfantryEquipmentKind.BODY_ARMOR->0.55f;else->0f},visionMultiplier=when(kind){InfantryEquipmentKind.NIGHT_VISION->2f;InfantryEquipmentKind.BINOCULARS->2.5f;InfantryEquipmentKind.EYE_PROTECTION->1.15f;else->1f},hearingMultiplier=if(kind==InfantryEquipmentKind.HELMET)0.82f else 1f,radioRange=if(isRadio)rr else 0f,channel=channel,frequencyMHz=rf,transmitPower=if(isRadio)8f else 1f,jammerRange=if(kind==InfantryEquipmentKind.RADIO_JAMMER)rr else 0f)
      gear.hydrate(g);gear.equip(g,actor.id,item);commit(g,"Equipped "+kind.name+" on "+actor.name+".")
     }.onFailure{status=it.message?: "Equipment failed."}},modifier=Modifier.fillMaxWidth(),enabled=selected!=null){Text("Equip / replace")}
     OutlinedButton(onClick={runCatching{val g=GameObjectScene(doc);gear.hydrate(g);gear.unequip(g,selectedId?:error("Select soldier."),kind);commit(g,"Unequipped "+kind.name)}.onFailure{status=it.message?: "Unequip failed."}},modifier=Modifier.fillMaxWidth(),enabled=selected!=null){Text("Unequip")}
     OutlinedTextField(channel,{channel=it},label={Text("Radio channel")},modifier=Modifier.fillMaxWidth())
     OutlinedTextField(frequency,{frequency=it},label={Text("Frequency MHz")},modifier=Modifier.fillMaxWidth())
     OutlinedTextField(range,{range=it},label={Text("Radio / jammer range")},modifier=Modifier.fillMaxWidth())
     OutlinedTextField(msg,{msg=it},label={Text("Radio message")},modifier=Modifier.fillMaxWidth())
     Button(onClick={runCatching{val g=GameObjectScene(doc);gear.hydrate(g);val sid=selectedId?:error("Select sender.");val rid=soldiers.firstOrNull{it.id!=sid&&it.infantryEquipment?.items?.any{e->e.kind==InfantryEquipmentKind.RADIO}==true}?.id?:error("No second soldier with radio.");val result=gear.sendRadio(g,sid,rid,msg);status="Radio "+(if(result.delivered)"delivered" else "blocked")+" · quality "+(result.signalQuality*100).toInt()+"% · jammers "+result.interferenceSources;onStatus(status)}.onFailure{status=it.message?: "Radio failed."}},modifier=Modifier.fillMaxWidth(),enabled=selected!=null){Text("Transmit radio")}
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
     Text("Loadouts are serialized on soldier GameObjects and retained by scene save.",style=MaterialTheme.typography.bodySmall)
    }
   }
  }
 }}
}
