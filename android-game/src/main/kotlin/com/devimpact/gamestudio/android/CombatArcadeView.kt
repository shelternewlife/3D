package com.devimpact.gamestudio.android

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import com.devimpact.gamestudio.core.CombatPlatformerVrRuntime
import com.devimpact.gamestudio.core.DefenseTowerKind
import kotlin.math.max
import kotlin.math.min

/** Live 2D battlefield/platformer renderer. Tapping the battlefield fires a player projectile. */
class CombatArcadeView(
 context:Context,
 private val runtime:CombatPlatformerVrRuntime,
 var platformerMode:Boolean=false
):View(context){
 private val paint=Paint(Paint.ANTI_ALIAS_FLAG)
 private var lastFrame=System.nanoTime()
 var onStatus:(String)->Unit={}
 private fun color(c:Int,style:Paint.Style=Paint.Style.FILL,stroke:Float=2f){paint.color=c;paint.style=style;paint.strokeWidth=stroke}
 override fun onDraw(canvas:Canvas){
  super.onDraw(canvas)
  val dt=((System.nanoTime()-lastFrame)/1_000_000_000f).coerceIn(0f,0.05f);lastFrame=System.nanoTime()
  if(platformerMode)drawPlatformer(canvas,dt) else drawDefense(canvas,dt)
  postInvalidateDelayed(33)
 }
 private fun drawDefense(c:Canvas,dt:Float){
  val d=runtime.advanceDefense(dt);val sx=width/540f;val sy=height/360f
  c.save();c.scale(sx,sy);c.drawColor(Color.rgb(12,20,31))
  color(Color.rgb(34,61,67),Paint.Style.STROKE,22f)
  val path=Path().apply{moveTo(d.path.first().x,d.path.first().y);d.path.drop(1).forEach{lineTo(it.x,it.y)}}
  c.drawPath(path,paint)
  color(Color.rgb(190,206,213),Paint.Style.STROKE,2f);c.drawPath(path,paint)
  d.buildPads.forEachIndexed{index,p->
   color(Color.rgb(48,68,79));c.drawCircle(p.x,p.y,10f,paint)
   color(Color.LTGRAY,Paint.Style.STROKE,1.5f);c.drawCircle(p.x,p.y,10f,paint)
   color(Color.WHITE);paint.textSize=9f;c.drawText((index+1).toString(),p.x-3,p.y+3,paint)
  }
  d.towers.forEach{t->
   color(when(t.kind){DefenseTowerKind.ARROW->Color.rgb(76,190,130);DefenseTowerKind.CANNON->Color.rgb(225,145,72);DefenseTowerKind.ICE->Color.rgb(82,180,225);DefenseTowerKind.LASER->Color.rgb(208,94,226)})
   c.drawCircle(t.x,t.y,8f+t.level,paint);color(Color.WHITE);paint.textSize=9f;c.drawText("L"+t.level,t.x-6,t.y-12,paint)
  }
  d.enemies.forEach{e->
   color(if(e.kind=="armored")Color.rgb(202,87,75) else if(e.kind=="runner")Color.rgb(236,170,65) else Color.rgb(225,95,105))
   c.drawCircle(e.x,e.y,8f,paint);color(Color.DKGRAY);c.drawRect(e.x-9,e.y-14,e.x+9,e.y-11,paint)
   color(Color.GREEN);c.drawRect(e.x-9,e.y-14,e.x-9+18f*(e.health/e.maxHealth).coerceIn(0f,1f),e.y-11,paint)
  }
  d.projectiles.forEach{p->color(Color.YELLOW);c.drawCircle(p.x,p.y,p.radius.coerceAtLeast(2f),paint)}
  color(Color.WHITE);paint.textSize=12f;c.drawText("STAGE ${d.stage}  WAVE ${d.wave}/5  LIVES ${d.lives}  COINS ${d.currency}  SCORE ${d.score}",10f,17f,paint)
  c.drawText(if(d.gameOver)"BASE LOST" else if(d.stageComplete)"STAGE CLEARED" else if(d.waveActive)"DEFEND THE BASE" else "BUILD / START NEXT WAVE",10f,34f,paint)
  c.restore()
 }
 private fun drawPlatformer(c:Canvas,dt:Float){
  val p=runtime.advancePlatformer(dt);val sx=width/360f;val sy=height/420f
  c.save();c.scale(sx,sy);c.drawColor(Color.rgb(17,25,48));c.translate(-p.cameraX,0f)
  p.platforms.forEach{r->color(Color.rgb(74,130,113));c.drawRect(r.left,r.top,r.right,r.bottom,paint)}
  p.hazards.forEach{r->color(Color.rgb(230,75,55));c.drawRect(r.left,r.top,r.right,r.bottom,paint)}
  p.enemies.forEach{r->color(Color.rgb(200,90,115));c.drawRoundRect(r.left,r.top,r.right,r.bottom,5f,5f,paint)}
  val a=p.actor;color(Color.rgb(82,185,240));c.drawRoundRect(a.x,a.y,a.x+a.width,a.y+a.height,6f,6f,paint)
  color(Color.WHITE);paint.textSize=14f;c.drawText("STAGE ${p.stage}  HP ${a.health}  DEATHS ${p.deaths}",p.cameraX+8,20f,paint)
  c.drawText(if(p.completed)"STAGE COMPLETE" else "MOVE WITH LEFT / RIGHT • JUMP WITH BUTTON",p.cameraX+8,40f,paint)
  c.restore()
 }
 override fun onTouchEvent(event:MotionEvent):Boolean{
  if(event.action==MotionEvent.ACTION_DOWN||event.action==MotionEvent.ACTION_MOVE){
   if(!platformerMode){
    val sx=540f/width.coerceAtLeast(1);val sy=360f/height.coerceAtLeast(1)
    val snap=runtime.snapshot().defense
    runtime.firePlayerWeapon(24f,330f,event.x*sx,event.y*sy,if(event.pointerCount>1)"heavy" else "pulse")
   }
   return true
  }
  return true
 }
}
