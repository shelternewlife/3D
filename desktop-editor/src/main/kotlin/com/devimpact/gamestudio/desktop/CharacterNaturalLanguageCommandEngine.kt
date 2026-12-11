package com.devimpact.gamestudio.desktop
import com.devimpact.gamestudio.core.*

data class CharacterCommandIntent(val domain:String,val operation:String,val target:String,val amount:Float?=null,val color:Float3?=null)
data class CharacterCommandExecutionResult(val accepted:Boolean,val message:String,val intent:CharacterCommandIntent?=null)

/** Deterministic bilingual command engine. It commits only real scene mutations. */
object CharacterNaturalLanguageCommandEngine {
 private fun norm(s:String)=s.trim().lowercase().replace('أ','ا').replace('إ','ا').replace('آ','ا').replace('ى','ي')
 private fun number(s:String):Float?=s.split(' ').firstNotNullOfOrNull { it.trimEnd('%',',','.').replace(',','.').toFloatOrNull() }
 private fun color(t:String):Float3?=when {
  t.contains("black")||t.contains("اسود")->Float3(.015f,.012f,.01f)
  t.contains("brown")||t.contains("بني")->Float3(.22f,.09f,.035f)
  t.contains("blue")||t.contains("ازرق")->Float3(.04f,.22f,.85f)
  t.contains("green")||t.contains("اخضر")->Float3(.08f,.48f,.18f)
  t.contains("red")||t.contains("احمر")->Float3(.75f,.04f,.035f)
  t.contains("blonde")||t.contains("اشقر")->Float3(.72f,.52f,.18f)
  else->null
 }
 fun parse(raw:String):CharacterCommandIntent? {
  val t=norm(raw); if(t.isBlank())return null
  val n=number(t); val pct=t.contains('%')
  val magnitude=((n?:5f)/(if(pct)25f else 100f)).coerceIn(.04f,1f)
  val negative=listOf("smaller","narrower","reduce","decrease","less","قلل","صغر","اخفض","انقص").any(t::contains)
  val v=if(negative)-magnitude else magnitude
  if(t.contains("hair")||t.contains("شعر")) return when {
   color(t)!=null->CharacterCommandIntent("hair","color","hair",color=color(t))
   listOf("longer","length","اطول","طول").any(t::contains)->CharacterCommandIntent("hair","length","hair",v)
   listOf("backward","comb back","للخلف","اتجاه").any(t::contains)->CharacterCommandIntent("hair","flow","hair")
   else->null
  }
  if(listOf("material","skin","لون البشرة","لون الجلد","roughness","خشونة","خامة").any(t::contains))
   return if(color(t)!=null)CharacterCommandIntent("material","color","skin",color=color(t))
   else if(t.contains("roughness")||t.contains("خشونة"))CharacterCommandIntent("material","roughness","skin",v) else null
  if(listOf("masseter","temporalis","pterygoid","digastric","عضلة","عضلات").any(t::contains)) {
   val id=when {
    t.contains("masseter")||t.contains("الماضغة")->"masseter"
    t.contains("temporalis")||t.contains("الصدغية")->"temporalis"
    t.contains("medial pterygoid")||t.contains("الجناحية الانسية")->"medial_pterygoid"
    t.contains("lateral pterygoid")||t.contains("الجناحية الوحشية")->"lateral_pterygoid"
    t.contains("digastric")||t.contains("ذات البطنين")->"digastric"
    else->return CharacterCommandIntent("muscle","unsupported","facial-muscle")
   }
   val activation=when {t.contains("relax")||t.contains("ارخ")->0f;pct->((n?:0f)/100f).coerceIn(0f,1f);else->1f}
   return CharacterCommandIntent("muscle","activation",id,activation)
  }
  if(listOf("jaw","mandible","فك").any(t::contains)) {
   if(listOf("open","افتح","فتح").any(t::contains))return CharacterCommandIntent("jaw","open","mandible",n?:15f)
   if(listOf("close","اغلق").any(t::contains))return CharacterCommandIntent("jaw","open","mandible",0f)
   return CharacterCommandIntent("jaw","width","jaw",v)
  }
  if(t.contains("nose")||t.contains("انف"))return when {
   listOf("projection","protrusion","بروز","بارز").any(t::contains)->CharacterCommandIntent("nose","projection","nose-projection",v)
   listOf("width","wide","wider","broad","اعرض","اوسع","عرض").any(t::contains)->CharacterCommandIntent("nose","width","nose-width",v)
   else->null
  }
  if(listOf("eyes","eye","عين","عيون").any(t::contains))
   return if(listOf("spacing","distance","apart","المسافة","التباعد").any(t::contains))CharacterCommandIntent("eyes","spacing","eye-spacing",v) else null
  if(listOf("face","وجه","cheek","خد","وجنة","chin","ذقن","forehead","جبهة").any(t::contains))return when {
   listOf("cheekbone","cheek bone","عظم الخد","عظام الخد").any(t::contains)->CharacterCommandIntent("face","cheekbone","cheekbone",v)
   listOf("cheek","خد","وجنة").any(t::contains)->CharacterCommandIntent("face","cheek","cheek",v)
   listOf("chin","ذقن").any(t::contains)->CharacterCommandIntent("face","chin","chin",v)
   listOf("forehead","جبهة").any(t::contains)->CharacterCommandIntent("face","forehead","forehead",v)
   listOf("width","wider","broader","اعرض","اوسع","عرض").any(t::contains)->CharacterCommandIntent("face","width","face-width",v)
   else->null
  }
  return null
 }
 fun execute(raw:String,scene:GameObjectScene,id:String?):CharacterCommandExecutionResult {
  if(id.isNullOrBlank())return CharacterCommandExecutionResult(false,"Select a character before issuing a command.")
  val o=scene.find(id)?.takeIf{it.type==GameObjectType.CHARACTER&&it.parentId==null}
   ?:return CharacterCommandExecutionResult(false,"Selected character root is not present in the isolated session.")
  val c=parse(raw)?:return CharacterCommandExecutionResult(false,"Unknown or unsupported command. Supported: face, nose, eye spacing, jaw, material, hair and mandible muscles.")
  return try {
   when(c.domain) {
    "face","nose","eyes"->{
     val control=when(c.target) {
      "face-width"->CharacterMeshControl.HEAD_WIDTH
      "cheek"->CharacterMeshControl.CHEEK_FULLNESS
      "cheekbone"->CharacterMeshControl.CHEEKBONE_PROMINENCE
      "chin"->CharacterMeshControl.CHIN_PROJECTION
      "forehead"->CharacterMeshControl.FOREHEAD_HEIGHT
      "nose-width"->CharacterMeshControl.NOSE_WIDTH
      "nose-projection"->CharacterMeshControl.NOSE_PROJECTION
      "eye-spacing"->CharacterMeshControl.EYE_SPACING
      else->error("Unsupported geometric target.")
     }
     val before=o.editableMesh?:error("Character has no editable mesh.")
     val after=scene.deformCharacterMesh(id,mapOf(control to (c.amount?:.2f)))
     require(after.vertices!=before.vertices){"No geometric change was produced."}
     CharacterCommandExecutionResult(true,"Applied ${c.target} deformation to ${after.vertices.size} vertices; topology is retained.",c)
    }
    "jaw"->{
     if(c.operation=="open") {
      if(o.mandibleRig==null)scene.generateMandibleRig(id)
      val rig=o.mandibleRig?:error("Mandible rig generation failed.")
      val fraction=Math.toRadians((c.amount?:15f).toDouble()).toFloat()/rig.maximumOpeningRadians
      val before=o.editableMesh?.vertices
      scene.setMandibleControls(id,o.mandibleControls.copy(opening=fraction.coerceIn(0f,1f)))
      require(o.editableMesh?.vertices!=before){"Jaw motion produced no geometry change."}
     } else {
      val before=o.editableMesh?.vertices?:error("Character has no editable mesh.")
      val after=scene.deformCharacterMesh(id,mapOf(CharacterMeshControl.JAW_WIDTH to (c.amount?:.2f)))
      require(after.vertices!=before){"Jaw width produced no geometry change."}
     }
     CharacterCommandExecutionResult(true,"Applied mandible/jaw operation to the isolated character.",c)
    }
    "muscle"->{
     require(c.operation=="activation"){"This facial muscle is not connected to an executable rig."}
     if(o.mandibleRig==null)scene.generateMandibleRig(id)
     val value=c.amount?:0f
     scene.setMandibleMuscleActivation(id,c.target,value)
     scene.setMandibleMuscleDrivenMode(id,true)
     CharacterCommandExecutionResult(true,"Updated mandible muscle ${c.target} activation to ${(value*100f).toInt()}%.",c)
    }
    "material"->{
     val current=o.material?:error("Character has no editable Material Component.")
     if(c.operation=="color") {
      o.material=current.copy(color=c.color?:error("Unsupported color."))
      o.characterMaterialSet?.let{set->o.characterMaterialSet=set.copy(layers=set.layers.map{layer->
       if(layer.materialName.contains("skin",true)||layer.materialName.contains("face",true))layer.copy(color=c.color!!)else layer
      })}
     } else {
      val next=(current.roughness+(c.amount?:.1f)*.25f).coerceIn(.05f,1f)
      require(next!=current.roughness){"Roughness is already at the requested limit."}
      o.material=current.copy(roughness=next)
     }
     CharacterCommandExecutionResult(true,"Updated persistent PBR material component data.",c)
    }
    "hair"->{
     val current=o.hairGroom?:error("No Hair Groom Component is attached to this character.")
     val next=when(c.operation) {
      "color"->{val x=c.color?:error("Unsupported hair color.");current.copy(settings=current.settings.copy(colorR=x.x,colorG=x.y,colorB=x.z))}
      "length"->{require(current.guides.isNotEmpty()){"Hair groom has no editable guides."};val f=1f+(c.amount?:.2f);current.copy(settings=current.settings.copy(length=(current.settings.length*f).coerceIn(.02f,1.2f)),guides=current.guides.map{it.copy(length=(it.length*f).coerceIn(.005f,1.5f))})}
      "flow"->HairGrooming.setFlowDirection(current,Vec3(0f,.05f,-1f))
      else->error("Unsupported hair operation.")
     }
     require(next!=current){"Requested hair setting is already active."}
     scene.setHairGrooming(id,next)
     CharacterCommandExecutionResult(true,"Updated persistent hair groom settings and ${next.guides.size} guides.",c)
    }
    else->error("Unsupported command domain.")
   }
  }catch(e:Exception){CharacterCommandExecutionResult(false,"Command rejected: "+(e.message?:e.javaClass.simpleName),c)}
 }
}
