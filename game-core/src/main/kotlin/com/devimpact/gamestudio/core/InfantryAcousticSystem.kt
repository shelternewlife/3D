package com.devimpact.gamestudio.core
import kotlin.math.sqrt
data class AcousticSample(val audible:Boolean,val soundPressure:Float,val distance:Float,val occlusion:Float,val estimatedLowPassHz:Float)
/** Scene-space acoustic propagation: distance loss, solid-geometry occlusion and hearing-device gain. */
object InfantryAcousticSystem {
 fun evaluate(scene:GameObjectScene,sourceId:String,listenerId:String,sourceLevel:Float=1f,ambientNoise:Float=0.05f,hearingGain:Float=1f):AcousticSample {
  require(sourceLevel.isFinite()&&sourceLevel>=0f&&ambientNoise.isFinite()&&ambientNoise>=0f&&hearingGain.isFinite()&&hearingGain in 0.25f..4f)
  val source=scene.find(sourceId)?:error("Sound source is missing.");val listener=scene.find(listenerId)?:error("Listener is missing.")
  val a=source.transform.position;val b=listener.transform.position;val dx=b.x-a.x;val dy=b.y-a.y;val dz=b.z-a.z
  val distance=sqrt(dx*dx+dy*dy+dz*dz);val length2=(distance*distance).coerceAtLeast(0.0001f);var blockers=0
  scene.all().forEach{o->if(!o.active||o.id==sourceId||o.id==listenerId||o.parentId==sourceId||o.parentId==listenerId)return@forEach
   val c=o.collider?.takeIf{it.enabled&&!it.isTrigger}?:return@forEach
   val ox=o.transform.position.x-a.x;val oy=o.transform.position.y-a.y;val oz=o.transform.position.z-a.z
   val t=((ox*dx+oy*dy+oz*dz)/length2).coerceIn(0f,1f);if(t<=0.02f||t>=0.98f)return@forEach
   val px=a.x+dx*t;val py=a.y+dy*t;val pz=a.z+dz*t
   val radius=when(c.shape){ColliderShape.SPHERE->c.radius;ColliderShape.CAPSULE->c.radius+c.height*0.5f;ColliderShape.BOX->sqrt(o.transform.scale.x*o.transform.scale.x+o.transform.scale.y*o.transform.scale.y+o.transform.scale.z*o.transform.scale.z)*0.5f}
   val x=o.transform.position.x-px;val y=o.transform.position.y-py;val z=o.transform.position.z-pz
   if(x*x+y*y+z*z<=radius*radius)blockers++
  }
  val occlusion=Math.pow(0.42,blockers.toDouble()).toFloat();val pressure=sourceLevel*hearingGain*occlusion/(1f+distance*distance*0.015f)
  val audible=source.active&&listener.active&&pressure>ambientNoise
  return AcousticSample(audible,pressure,distance,occlusion,(18000f-blockers*3200f).coerceIn(900f,18000f))
 }
}
