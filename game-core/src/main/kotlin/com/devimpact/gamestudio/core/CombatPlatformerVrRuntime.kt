package com.devimpact.gamestudio.core

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlin.math.*

@Serializable data class ArcadePoint(val x:Float,val y:Float)
@Serializable data class ArcadeRect(val left:Float,val top:Float,val right:Float,val bottom:Float) {
    fun contains(p:ArcadePoint)=p.x in left..right && p.y in top..bottom
}
@Serializable enum class DefenseTowerKind { ARROW,CANNON,ICE,LASER }
@Serializable data class DefenseEnemy(val id:String,val kind:String,val health:Float,val maxHealth:Float,val speed:Float,val reward:Int,val pathProgress:Float=0f,val x:Float=0f,val y:Float=0f,val slowedSeconds:Float=0f)
@Serializable data class DefenseTower(val id:String,val kind:DefenseTowerKind,val x:Float,val y:Float,val level:Int=1,val cooldown:Float=0f,val targetId:String?=null)
@Serializable data class DefenseProjectile(val id:String,val ownerId:String,val targetId:String?,val x:Float,val y:Float,val vx:Float,val vy:Float,val damage:Float,val radius:Float,val remaining:Float,val slowSeconds:Float=0f)
@Serializable data class DefenseWave(val number:Int,val spawned:Int,val total:Int,val spawnCooldown:Float=0f,val completed:Boolean=false)
@Serializable data class TowerDefenseState(
 val stage:Int=1,val wave:Int=0,val lives:Int=20,val currency:Int=180,val score:Long=0,val baseX:Float=94f,val baseY:Float=180f,
 val path:List<ArcadePoint> = listOf(ArcadePoint(0f,180f),ArcadePoint(160f,180f),ArcadePoint(160f,80f),ArcadePoint(340f,80f),ArcadePoint(340f,250f),ArcadePoint(520f,250f)),
 val buildPads:List<ArcadePoint> = listOf(ArcadePoint(90f,110f),ArcadePoint(220f,140f),ArcadePoint(280f,35f),ArcadePoint(410f,160f),ArcadePoint(465f,315f)),
 val towers:List<DefenseTower> = emptyList(),val enemies:List<DefenseEnemy> = emptyList(),val projectiles:List<DefenseProjectile> = emptyList(),
 val waveState:DefenseWave=DefenseWave(0,0,0),val waveActive:Boolean=false,val gameOver:Boolean=false,val stageComplete:Boolean=false,val elapsed:Float=0f,val nextId:Long=1
)
@Serializable data class PlatformerActor(val x:Float=45f,val y:Float=0f,val vx:Float=0f,val vy:Float=0f,val width:Float=22f,val height:Float=38f,val grounded:Boolean=true,val health:Int=3,val facing:Int=1)
@Serializable data class PlatformerState(
 val stage:Int=1,val worldWidth:Float=1200f,val worldHeight:Float=420f,val actor:PlatformerActor=PlatformerActor(),
 val platforms:List<ArcadeRect> = listOf(ArcadeRect(0f,360f,1200f,420f),ArcadeRect(180f,285f,300f,305f),ArcadeRect(390f,230f,510f,250f),ArcadeRect(620f,285f,760f,305f),ArcadeRect(850f,205f,1000f,225f)),
 val hazards:List<ArcadeRect> = listOf(ArcadeRect(330f,345f,375f,360f),ArcadeRect(780f,345f,825f,360f)),
 val enemies:List<ArcadeRect> = listOf(ArcadeRect(250f,330f,278f,360f),ArcadeRect(690f,330f,718f,360f)),
 val cameraX:Float=0f,val cameraY:Float=0f,val inputAxis:Float=0f,val completed:Boolean=false,val deaths:Int=0
)
@Serializable data class VrControllerState(val connected:Boolean=false,val x:Float=0f,val y:Float=0f,val z:Float=0f,val trigger:Float=0f,val grip:Float=0f,val buttons:Set<String> = emptySet())
@Serializable data class VrSpatialState(val enabled:Boolean=false,val supported:Boolean=false,val yaw:Float=0f,val pitch:Float=0f,val roll:Float=0f,val headTracked:Boolean=false,val left:VrControllerState=VrControllerState(),val right:VrControllerState=VrControllerState(),val gazeTargetId:String?=null,val lastInteraction:String?=null)
@Serializable data class CombatPlatformerVrSnapshot(val defense:TowerDefenseState=TowerDefenseState(),val platformer:PlatformerState=PlatformerState(),val vr:VrSpatialState=VrSpatialState())

/** Deterministic tower-defense, 2D platform physics, and sensor-driven spatial input simulation. */
class CombatPlatformerVrRuntime {
 private val lock=Any()
 private val json=Json{prettyPrint=true;ignoreUnknownKeys=true}
 private var state=CombatPlatformerVrSnapshot()
 fun snapshot()=synchronized(lock){state}

 fun startDefenseStage(stage:Int=1)=synchronized(lock){
  require(stage in 1..20)
  val d=TowerDefenseState(stage=stage,wave=0,lives=20+stage,currency=180+stage*20,score=0,buildPads=TowerDefenseState().buildPads)
  state=state.copy(defense=d);d
 }
 fun startNextWave()=synchronized(lock){
  val d=state.defense;require(!d.gameOver&&!d.stageComplete&&!d.waveActive&&d.wave<5)
  val number=d.wave+1;val total=5+number*2+d.stage
  val wave=DefenseWave(number,0,total,0.2f,false)
  val n=d.copy(wave=number,waveState=wave,waveActive=true)
  state=state.copy(defense=n);n
 }
 fun buildTower(padIndex:Int,kind:DefenseTowerKind)=synchronized(lock){
  val d=state.defense;require(!d.gameOver&&padIndex in d.buildPads.indices)
  val p=d.buildPads[padIndex];require(d.towers.none{hypot(it.x-p.x,it.y-p.y)<1f})
  val cost=towerCost(kind);require(d.currency>=cost)
  val tower=DefenseTower("tower-${d.nextId}",kind,p.x,p.y)
  val n=d.copy(currency=d.currency-cost,towers=d.towers+tower,nextId=d.nextId+1)
  state=state.copy(defense=n);tower
 }
 fun upgradeTower(id:String)=synchronized(lock){
  val d=state.defense;val tower=d.towers.firstOrNull{it.id==id}?:error("Unknown tower.")
  require(tower.level<5);val cost=upgradeCost(tower);require(d.currency>=cost)
  val upgraded=tower.copy(level=tower.level+1)
  val n=d.copy(currency=d.currency-cost,towers=d.towers.map{if(it.id==id)upgraded else it})
  state=state.copy(defense=n);upgraded
 }
 fun aimTower(id:String,targetId:String?)=synchronized(lock){
  val d=state.defense;require(d.towers.any{it.id==id});require(targetId==null||d.enemies.any{it.id==targetId})
  val n=d.copy(towers=d.towers.map{if(it.id==id)it.copy(targetId=targetId)else it});state=state.copy(defense=n);n
 }
 fun firePlayerWeapon(x:Float,y:Float,aimX:Float,aimY:Float,weapon:String="pulse")=synchronized(lock){
  val d=state.defense;require(!d.gameOver&&listOf(x,y,aimX,aimY).all{it.isFinite()})
  val dx=aimX-x;val dy=aimY-y;val len=hypot(dx,dy).coerceAtLeast(0.001f)
  val damage=when(weapon){"heavy"->55f;"rapid"->12f;else->25f}
  val speed=when(weapon){"heavy"->260f;"rapid"->390f;else->330f}
  val p=DefenseProjectile("player-shot-${d.nextId}","player",null,x,y,dx/len*speed,dy/len*speed,damage,4f,2.5f)
  state=state.copy(defense=d.copy(projectiles=d.projectiles+p,nextId=d.nextId+1));p
 }
 fun advanceDefense(delta:Float)=synchronized(lock){
  require(delta.isFinite()&&delta in 0f..0.25f)
  var d=state.defense;if(d.gameOver||d.stageComplete||delta==0f)return@synchronized d
  var elapsed=d.elapsed+delta;var currency=d.currency;var score=d.score;var lives=d.lives;var nextId=d.nextId
  var enemies=d.enemies.toMutableList();var towers=d.towers.toMutableList();var shots=d.projectiles.toMutableList()
  var wave=d.waveState;var active=d.waveActive
  if(active&&wave.spawned<wave.total){
   val cooldown=wave.spawnCooldown-delta
   if(cooldown<=0f){
    val kind=when{wave.number>=4&&wave.spawned%5==0->"armored";wave.spawned%4==3->"runner";else->"scout"}
    val hp=(38f+wave.number*13f+d.stage*5f)*(if(kind=="armored")2.1f else 1f)
    enemies+=DefenseEnemy("enemy-$nextId",kind,hp,hp,(if(kind=="runner")42f else 25f)+wave.number*2f,8+wave.number*2f,x=d.path.first().x,y=d.path.first().y)
    nextId++;wave=wave.copy(spawned=wave.spawned+1,spawnCooldown=if(kind=="runner")0.55f else 0.9f)
   }else wave=wave.copy(spawnCooldown=cooldown)
  }
  enemies=enemies.mapNotNull{e->
   val slow=(e.slowedSeconds-delta).coerceAtLeast(0f)
   val moved=advanceAlongPath(e,d.path,(e.speed*(if(slow>0f)0.48f else 1f)*delta)/pathLength(d.path))
   if(moved.pathProgress>=0.999f){lives--;null}else moved.copy(slowedSeconds=slow)
  }.toMutableList()
  towers=towers.map{it.copy(cooldown=(it.cooldown-delta).coerceAtLeast(0f))}.toMutableList()
  towers.indices.forEach{i->
   val t=towers[i];if(t.cooldown>0f) return@forEach
   val range=when(t.kind){DefenseTowerKind.ARROW->115f;DefenseTowerKind.CANNON->92f;DefenseTowerKind.ICE->100f;DefenseTowerKind.LASER->135f}+(t.level-1)*12f
   val target=enemies.filter{hypot(it.x-t.x,it.y-t.y)<=range}.maxByOrNull{it.pathProgress}?:return@forEach
   val damage=(when(t.kind){DefenseTowerKind.ARROW->17f;DefenseTowerKind.CANNON->38f;DefenseTowerKind.ICE->8f;DefenseTowerKind.LASER->25f}*(1f+(t.level-1)*0.42f))
   val speed=if(t.kind==DefenseTowerKind.CANNON)210f else 310f
   val dx=target.x-t.x;val dy=target.y-t.y;val len=hypot(dx,dy).coerceAtLeast(0.001f)
   shots+=DefenseProjectile("tower-shot-$nextId",t.id,target.id,t.x,t.y,dx/len*speed,dy/len*speed,damage,if(t.kind==DefenseTowerKind.CANNON)8f else 4f,2.5f,if(t.kind==DefenseTowerKind.ICE)2.2f else 0f)
   nextId++;towers[i]=t.copy(cooldown=(when(t.kind){DefenseTowerKind.ARROW->0.62f;DefenseTowerKind.CANNON->1.45f;DefenseTowerKind.ICE->0.9f;DefenseTowerKind.LASER->0.42f}/(1f+(t.level-1)*0.18f)),targetId=target.id)
  }
  val remainingShots=mutableListOf<DefenseProjectile>()
  shots.forEach{p->
   val nx=p.x+p.vx*delta;val ny=p.y+p.vy*delta
   val target=if(p.targetId!=null)enemies.firstOrNull{it.id==p.targetId} else enemies.minByOrNull{hypot(it.x-nx,it.y-ny)}
   if(target!=null&&distanceToSegment(target.x,target.y,p.x,p.y,nx,ny)<=p.radius+9f){
    enemies=enemies.mapNotNull{e->
     if(e.id!=target.id)e else{
      val hp=e.health-p.damage
      if(hp<=0f){currency+=e.reward;score+=e.reward*10L;null}
      else e.copy(health=hp,slowedSeconds=max(e.slowedSeconds,p.slowSeconds))
     }
    }.toMutableList()
   }else if(p.remaining>delta&&nx in -40f..600f&&ny in -40f..430f)remainingShots+=p.copy(x=nx,y=ny,remaining=p.remaining-delta)
  }
  val doneWave=active&&wave.spawned>=wave.total&&enemies.isEmpty()
  if(doneWave){active=false;wave=wave.copy(completed=true);currency+=45+d.stage*8}
  val complete=doneWave&&wave.number>=5
  d=d.copy(elapsed=elapsed,currency=currency,score=score,lives=lives,enemies=enemies,towers=towers,projectiles=remainingShots,
   waveState=wave,waveActive=active,gameOver=lives<=0,stageComplete=complete,nextId=nextId)
  state=state.copy(defense=d);d
 }
 private fun towerCost(k:DefenseTowerKind)=when(k){DefenseTowerKind.ARROW->65;DefenseTowerKind.CANNON->95;DefenseTowerKind.ICE->80;DefenseTowerKind.LASER->125}
 private fun upgradeCost(t:DefenseTower)=35*t.level+if(t.kind==DefenseTowerKind.LASER)20 else 0
 private fun pathLength(path:List<ArcadePoint>)=path.zipWithNext().sumOf{hypot(it.second.x-it.first.x,it.second.y-it.first.y).toDouble()}.toFloat().coerceAtLeast(1f)
 private fun advanceAlongPath(e:DefenseEnemy,path:List<ArcadePoint>,amount:Float):DefenseEnemy{
  val progress=(e.pathProgress+amount).coerceAtMost(1f);val distance=progress*pathLength(path);var left=distance
  for(i in 0 until path.lastIndex){val a=path[i];val b=path[i+1];val length=hypot(b.x-a.x,b.y-a.y);if(left<=length||i==path.lastIndex-1){val f=(left/length.coerceAtLeast(0.001f)).coerceIn(0f,1f);return e.copy(pathProgress=progress,x=a.x+(b.x-a.x)*f,y=a.y+(b.y-a.y)*f)};left-=length}
  return e.copy(pathProgress=progress,x=path.last().x,y=path.last().y)
 }


 private fun distanceToSegment(px:Float,py:Float,ax:Float,ay:Float,bx:Float,by:Float):Float{
  val dx=bx-ax;val dy=by-ay;val lengthSquared=dx*dx+dy*dy
  if(lengthSquared<=0.0001f)return hypot(px-ax,py-ay)
  val t=(((px-ax)*dx+(py-ay)*dy)/lengthSquared).coerceIn(0f,1f)
  return hypot(px-(ax+t*dx),py-(ay+t*dy))
 }
\n fun setPlatformerInput(axis:Float)=synchronized(lock){require(axis.isFinite());val p=state.platformer;val a=p.actor.copy(vx=axis.coerceIn(-1f,1f)*170f,facing=if(axis<0)-1 else if(axis>0)1 else p.actor.facing);state=state.copy(platformer=p.copy(actor=a,inputAxis=axis.coerceIn(-1f,1f)))}
 fun jumpPlatformer()=synchronized(lock){val p=state.platformer;if(!p.actor.grounded)return@synchronized false;state=state.copy(platformer=p.copy(actor=p.actor.copy(vy=-390f,grounded=false)));true}
 fun advancePlatformer(delta:Float)=synchronized(lock){
  require(delta.isFinite()&&delta in 0f..0.1f);var p=state.platformer;var a=p.actor
  if(p.completed||delta==0f)return@synchronized p
  val vx=a.vx;var vy=(a.vy+980f*delta).coerceAtMost(620f);var nx=(a.x+vx*delta).coerceIn(0f,p.worldWidth-a.width);var ny=a.y+vy*delta;var grounded=false
  val oldBottom=a.y+a.height;val newBottom=ny+a.height
  if(vy>=0f){val floor=p.platforms.filter{nx+a.width>it.left&&nx<it.right&&oldBottom<=it.top+4f&&newBottom>=it.top}.minByOrNull{it.top};if(floor!=null){ny=floor.top-a.height;vy=0f;grounded=true}}
  p.hazards.firstOrNull{nx+a.width>it.left&&nx<it.right&&ny+a.height>it.top&&ny<it.bottom}?.let{a=a.copy(health=(a.health-1).coerceAtLeast(0));nx=45f;ny=0f;vy=0f;p=p.copy(deaths=p.deaths+1)}
  p.enemies.firstOrNull{nx+a.width>it.left&&nx<it.right&&ny+a.height>it.top&&ny<it.bottom}?.let{a=a.copy(health=(a.health-1).coerceAtLeast(0));nx=max(0f,nx-40f)}
  if(ny>p.worldHeight+100){a=a.copy(health=(a.health-1).coerceAtLeast(0));nx=45f;ny=0f;vy=0f;p=p.copy(deaths=p.deaths+1)}
  val cam=(nx-130f).coerceIn(0f,p.worldWidth-360f)
  p=p.copy(actor=a.copy(x=nx,y=ny,vx=vx,vy=vy,grounded=grounded),cameraX=cam,completed=nx>=p.worldWidth-a.width-5f)
  state=state.copy(platformer=p);p
 }
 fun restartPlatformer(stage:Int=1)=synchronized(lock){
  require(stage in 1..20)
  val offset=(stage-1)*16f
  val rise=(stage%3)*8f
  val width=1200f+stage*80f
  val p=PlatformerState(stage=stage,worldWidth=width,
   platforms=listOf(ArcadeRect(0f,360f,width,420f),ArcadeRect(180f+offset,285f-rise,300f+offset,305f-rise),
    ArcadeRect(390f+offset,230f-rise,510f+offset,250f-rise),ArcadeRect(620f+offset,285f-rise,760f+offset,305f-rise),
    ArcadeRect(850f+offset,205f-rise,1000f+offset,225f-rise)),
   hazards=listOf(ArcadeRect(330f+offset,345f,375f+offset,360f),ArcadeRect(780f+offset,345f,825f+offset,360f)),
   enemies=listOf(ArcadeRect(250f+offset,330f,278f+offset,360f),ArcadeRect(690f+offset,330f,718f+offset,360f)))
  state=state.copy(platformer=p);p
 }

 fun setVrEnabled(enabled:Boolean)=synchronized(lock){state=state.copy(vr=state.vr.copy(enabled=enabled,headTracked=if(enabled)state.vr.headTracked else false,gazeTargetId=if(enabled)state.vr.gazeTargetId else null));state.vr}
 fun updateHeadPose(yaw:Float,pitch:Float,roll:Float,tracked:Boolean=true)=synchronized(lock){
  require(listOf(yaw,pitch,roll).all{it.isFinite()});val v=state.vr.copy(yaw=wrapAngle(yaw),pitch=pitch.coerceIn(-1.55f,1.55f),roll=wrapAngle(roll),headTracked=tracked,supported=tracked)
  state=state.copy(vr=v);v
 }
 fun updateVrController(left:Boolean,x:Float,y:Float,z:Float,trigger:Float,grip:Float,buttons:Set<String>,connected:Boolean=true)=synchronized(lock){
  require(listOf(x,y,z,trigger,grip).all{it.isFinite()})
  val controller=VrControllerState(connected,x.coerceIn(-2f,2f),y.coerceIn(-2f,2f),z.coerceIn(-2f,2f),trigger.coerceIn(0f,1f),grip.coerceIn(0f,1f),buttons)
  val v=if(left)state.vr.copy(left=controller)else state.vr.copy(right=controller);state=state.copy(vr=v);v
 }
 /** Head-gaze ray selects an actual enemy or tower; interaction fires at enemies or upgrades a tower. */
 fun spatialInteract(maxDistance:Float=450f)=synchronized(lock){
  require(maxDistance.isFinite()&&maxDistance>0f);val v=state.vr;require(v.enabled&&v.headTracked)
  val origin=ArcadePoint(260f,180f);val dx=sin(v.yaw);val dy=-sin(v.pitch)
  val candidates=state.defense.enemies.map{Triple(it.id,ArcadePoint(it.x,it.y),it.id)}+
   state.defense.towers.map{Triple(it.id,ArcadePoint(it.x,it.y),it.id)}
  val target=candidates.mapNotNull{c->val rx=c.second.x-origin.x;val ry=c.second.y-origin.y;val dist=hypot(rx,ry);val dot=(rx*dx+ry*dy)/dist.coerceAtLeast(0.001f);if(dist<=maxDistance&&dot>0.92f)c to dist else null}.minByOrNull{it.second}
  val id=target?.first?.first
  state=state.copy(vr=v.copy(gazeTargetId=id,lastInteraction=if(id==null)"NO_TARGET" else "GAZE_SELECTED:$id"));id
 }
 fun save(file:File)=synchronized(lock){file.parentFile?.mkdirs();val tmp=File(file.parentFile,".${file.name}.tmp");tmp.writeText(json.encodeToString(state));runCatching{Files.move(tmp.toPath(),file.toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE)}.getOrElse{Files.move(tmp.toPath(),file.toPath(),StandardCopyOption.REPLACE_EXISTING)}}
 fun restore(file:File)=synchronized(lock){require(file.isFile&&file.length() in 1..(10L*1024L*1024L));val s=json.decodeFromString<CombatPlatformerVrSnapshot>(file.readText());require(s.defense.stage in 1..20&&s.defense.lives in 0..10000&&s.platformer.actor.health in -100..100);state=s}
 private fun wrapAngle(v:Float):Float{var x=v;while(x>PI)x-=2f*PI.toFloat();while(x< -PI)x+=2f*PI.toFloat();return x}
}
