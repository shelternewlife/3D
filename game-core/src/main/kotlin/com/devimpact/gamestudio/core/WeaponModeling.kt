package com.devimpact.gamestudio.core
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@kotlinx.serialization.Serializable
data class WeaponAttachmentComponent(
 val definitionId:String,val displayName:String,val characterId:String?,val boneName:String="Hand_R",
 val anchorAtTail:Boolean=false,val offset:Float3=Float3(),val rotationDegrees:Float3=Float3()
){
 init{require(definitionId.isNotBlank()&&displayName.isNotBlank()&&(characterId==null||characterId.isNotBlank())&&boneName.isNotBlank());require(listOf(offset.x,offset.y,offset.z,rotationDegrees.x,rotationDegrees.y,rotationDegrees.z).all{it.isFinite()})}
}

/** Procedural editable low-poly weapon meshes. Local +Z points toward the muzzle. */
object WeaponModeling {
 private class Builder{
  val v=mutableListOf<Float3>();val ix=mutableListOf<Int>()
  fun tri(a:Int,b:Int,c:Int){ix+=a;ix+=b;ix+=c}
  fun box(c:Float3,s:Float3){val x=s.x/2;val y=s.y/2;val z=s.z/2;val b=v.size
   v+=listOf(Float3(c.x-x,c.y-y,c.z-z),Float3(c.x+x,c.y-y,c.z-z),Float3(c.x+x,c.y+y,c.z-z),Float3(c.x-x,c.y+y,c.z-z),Float3(c.x-x,c.y-y,c.z+z),Float3(c.x+x,c.y-y,c.z+z),Float3(c.x+x,c.y+y,c.z+z),Float3(c.x-x,c.y+y,c.z+z))
   listOf(intArrayOf(0,2,1,0,3,2),intArrayOf(4,5,6,4,6,7),intArrayOf(0,1,5,0,5,4),intArrayOf(3,7,6,3,6,2),intArrayOf(0,4,7,0,7,3),intArrayOf(1,2,6,1,6,5)).forEach{tri(b+it[0],b+it[1],b+it[2]);tri(b+it[3],b+it[4],b+it[5])}
  }
  fun barrel(c:Float3,r:Float,l:Float,n:Int=20){val b=v.size
   for(z in listOf(-l/2,l/2))for(i in 0 until n){val a=2*PI*i/n;v+=Float3(c.x+cos(a).toFloat()*r,c.y+sin(a).toFloat()*r,c.z+z)}
   val back=v.size;v+=Float3(c.x,c.y,c.z-l/2);val front=v.size;v+=Float3(c.x,c.y,c.z+l/2)
   for(i in 0 until n){val j=(i+1)%n;tri(b+i,b+j,b+n+j);tri(b+i,b+n+j,b+n+i);tri(back,b+j,b+i);tri(front,b+n+i,b+n+j)}
  }
  fun ring(c:Float3,o:Float,inn:Float,n:Int=24){val b=v.size
   for(r in listOf(inn,o))for(i in 0 until n){val a=2*PI*i/n;v+=Float3(c.x+cos(a).toFloat()*r,c.y+sin(a).toFloat()*r,c.z)}
   for(i in 0 until n){val j=(i+1)%n;tri(b+i,b+j,b+n+j);tri(b+i,b+n+j,b+n+i)}
  }
  fun build()=EditableMesh(v.toList(),ix.toList())
 }
 fun build(d:WeaponDefinition):EditableMesh{
  val b=Builder()
  if(d.weaponClass==WeaponClass.MELEE){b.box(Float3(0f,0f,-.04f),Float3(.065f,.065f,.18f));b.box(Float3(0f,0f,.20f),Float3(.018f,.095f,.48f));b.box(Float3(0f,0f,.45f),Float3(.075f,.018f,.045f));b.box(Float3(0f,0f,.50f),Float3(.055f,.012f,.055f));return b.build()}
  val side=d.weaponClass==WeaponClass.SIDEARM;val launcher=d.weaponClass==WeaponClass.LAUNCHER
  val sniper=d.weaponClass==WeaponClass.SNIPER||d.weaponClass==WeaponClass.MARKSMAN
  val shotgun=d.weaponClass==WeaponClass.SHOTGUN;val energy=d.weaponClass==WeaponClass.ENERGY||d.damageType==WeaponDamageType.ENERGY
  val length=when(d.weaponClass){WeaponClass.SIDEARM->.25f;WeaponClass.SUBMACHINE->.36f;WeaponClass.SHOTGUN->.43f;WeaponClass.SNIPER,WeaponClass.MARKSMAN->.48f;WeaponClass.SUPPORT->.50f;WeaponClass.LAUNCHER->.54f;else->.40f}
  val width=if(launcher).15f else if(side).105f else .12f
  b.box(Float3(0f,0f,0f),Float3(width,if(launcher).15f else .105f,length))
  b.box(Float3(0f,.06f,0f),Float3(width*.86f,.035f,length*.72f))
  if(launcher){b.barrel(Float3(0f,0f,.48f),.082f,.58f,32);b.barrel(Float3(0f,0f,-.25f),.073f,.14f,28);b.ring(Float3(0f,0f,.78f),.09f,.073f,32)}
  else{
   val bl=when(d.weaponClass){WeaponClass.SIDEARM->.20f;WeaponClass.SHOTGUN->.48f;WeaponClass.SNIPER->.56f;WeaponClass.MARKSMAN->.42f;WeaponClass.SUPPORT->.40f;else->.31f}
   b.barrel(Float3(0f,0f,length*.5f+bl*.42f),if(side).021f else .027f,bl,24);b.ring(Float3(0f,0f,length*.5f+bl*.84f),if(side).027f else .034f,if(side).018f else .021f,24)
   if(!side){b.box(Float3(0f,-.005f,-length*.58f),Float3(.105f,.09f,.22f));b.box(Float3(0f,-.14f,-.015f),Float3(.075f,.22f,.12f));b.box(Float3(0f,-.15f,.12f),Float3(.075f,.16f,.12f))
    if(shotgun){b.barrel(Float3(.055f,-.025f,length*.5f+.16f),.025f,.42f,18);b.box(Float3(0f,-.095f,.20f),Float3(.12f,.07f,.19f))}
    if(sniper){b.box(Float3(0f,.105f,-.005f),Float3(.045f,.07f,.24f));b.barrel(Float3(0f,.155f,-.005f),.045f,.28f,20);b.ring(Float3(0f,.155f,.14f),.052f,.04f,20)}
    else{b.box(Float3(0f,.085f,.04f),Float3(.045f,.055f,.12f));b.box(Float3(0f,.11f,-.16f),Float3(.035f,.045f,.055f))}
   }else{b.box(Float3(0f,-.115f,-.035f),Float3(.075f,.22f,.11f));b.box(Float3(0f,-.015f,.02f),Float3(.055f,.035f,.12f))}
  }
  if(energy){b.box(Float3(0f,.09f,.02f),Float3(.075f,.07f,.22f));b.box(Float3(0f,.095f,.02f),Float3(.035f,.085f,.14f));b.barrel(Float3(0f,0f,.35f),.034f,.30f,20)}
  b.box(Float3(0f,-.105f,.105f),Float3(.085f,.018f,.12f));repeat(3){i->b.box(Float3(0f,-.19f+i*.035f,-.025f),Float3(.078f,.008f,.09f))}
  b.box(Float3(0f,.075f,0f),Float3(.035f,.025f,length*.72f));b.box(Float3(-width*.54f,0f,-.02f),Float3(.018f,.045f,.12f));b.box(Float3(width*.54f,0f,-.02f),Float3(.018f,.045f,.12f))
  return b.build()
 }
 fun material(d:WeaponDefinition)=when{d.weaponClass==WeaponClass.MELEE->MaterialComponent(Float3(.66f,.69f,.73f),.88f,.22f);d.weaponClass==WeaponClass.LAUNCHER->MaterialComponent(Float3(.24f,.29f,.22f),.48f,.58f);d.weaponClass==WeaponClass.ENERGY||d.damageType==WeaponDamageType.ENERGY->MaterialComponent(Float3(.18f,.32f,.42f),.62f,.28f,Float3(.08f,.32f,.48f));else->MaterialComponent(Float3(.22f,.25f,.29f),.72f,.36f)}
 fun defaultBone()="Hand_R"
 fun defaultOffset(k:WeaponClass)=if(k==WeaponClass.SIDEARM)Float3(.015f,.015f,.025f)else Float3(.018f,.012f,.025f)
 fun defaultRotation(k:WeaponClass)=Float3()
}
