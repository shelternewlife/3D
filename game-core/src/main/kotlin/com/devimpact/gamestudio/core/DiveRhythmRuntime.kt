package com.devimpact.gamestudio.core

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

@Serializable data class MarineCreature(val id:String,val species:String,val depthMeters:Double,val distanceMeters:Double,val aggression:Double=0.0,val discovered:Boolean=false)
@Serializable data class DiveState(
 val active:Boolean=false,val depthMeters:Double=0.0,val targetDepthMeters:Double=0.0,val maxDepthMeters:Double=0.0,val cylinderPressureBar:Double=200.0,
 val cylinderCapacityLiters:Double=12.0,val oxygenPercent:Double=21.0,val nitrogenLoad:Double=0.0,
 val bodyTemperatureC:Double=37.0,val health:Double=100.0,val visibilityMeters:Double=30.0,
 val elapsedSeconds:Double=0.0,val decompressionDebtSeconds:Double=0.0,val exploredZones:Set<String> = emptySet(),
 val samples:Set<String> = emptySet(),val creatures:List<MarineCreature> = emptyList(),val log:List<String> = emptyList(),
 val surfaced:Boolean=true,val revision:Long=0
){ val ambientPressureBar get()=1.0+depthMeters/10.0; val remainingGasLiters get()=cylinderPressureBar*cylinderCapacityLiters }
@Serializable enum class RhythmJudgement { PERFECT, GOOD, MISS }
@Serializable data class RhythmNote(val id:Int,val atMillis:Long,val lane:Int,val hit:Boolean=false,val judgement:RhythmJudgement?=null)
@Serializable data class RhythmCard(val id:String,val name:String,val description:String,val cost:Int,val score:Int,val shield:Int)
@Serializable data class RhythmPlayer(val name:String,val score:Int=0,val health:Int=100,val energy:Int=3,val combo:Int=0,val shield:Int=0)
@Serializable data class RhythmBattleState(val round:Int=0,val turn:Int=0,val player:RhythmPlayer=RhythmPlayer("You"),val opponent:RhythmPlayer=RhythmPlayer("Beat AI"),val hand:List<RhythmCard> = emptyList(),val playedCards:List<String> = emptyList(),val finished:Boolean=false,val winner:String?=null)
@Serializable data class RhythmState(
 val activeStage:Int=0,val stageName:String="Neon Current",val bpm:Int=120,val startedAtMillis:Long=0,val elapsedMillis:Long=0,
 val notes:List<RhythmNote> = emptyList(),val score:Long=0,val combo:Int=0,val bestCombo:Int=0,val perfect:Int=0,val good:Int=0,val misses:Int=0,
 val movementX:Double=0.0,val movementY:Double=0.0,val detectedFrequencyHz:Double=0.0,val detectedNote:String="—",val detectedAmplitude:Double=0.0,
 val battle:RhythmBattleState=RhythmBattleState(),val revision:Long=0
)
@Serializable data class DiveRhythmSnapshot(val dive:DiveState=DiveState(),val rhythm:RhythmState=RhythmState())

/** Stateful diving and rhythm game. Audio analysis accepts PCM samples captured from a real audio input. */
class DiveRhythmRuntime(seed:Long=991L){
 private val lock=ReentrantLock()
 private val random=kotlin.random.Random(seed)
 private val json=Json{prettyPrint=true;ignoreUnknownKeys=true}
 private var state=DiveRhythmSnapshot()
 fun snapshot()=lock.withLock{state}

 fun startDive()=lock.withLock{
  val fauna=listOf(
   MarineCreature("reef-fish","Reef fish",8.0,22.0),MarineCreature("turtle","Green sea turtle",18.0,35.0),
   MarineCreature("ray","Manta ray",32.0,48.0),MarineCreature("shark","Reef shark",45.0,65.0,0.18),
   MarineCreature("angler","Deep-sea anglerfish",180.0,95.0,0.35),MarineCreature("squid","Giant squid",260.0,120.0,0.25))
  val d=DiveState(active=true,surfaced=false,creatures=fauna,log=listOf("Dive started; regulator and pressure checks passed."),revision=state.dive.revision+1)
  state=state.copy(dive=d);d
 }
 fun setDiveTargetDepth(depth:Double)=lock.withLock{
  require(depth.isFinite()&&depth in 0.0..300.0);val d=state.dive;require(d.active)
  val n=d.copy(targetDepthMeters=depth,maxDepthMeters=max(d.maxDepthMeters,depth),surfaced=false,revision=d.revision+1,
   log=(d.log+"Depth target set to ${depth.toInt()} m; descent/ascent will be simulated over time.").takeLast(40))
  state=state.copy(dive=n);n
 }
 fun advanceDive(seconds:Double,exertion:Double=1.0)=lock.withLock{
  require(seconds.isFinite()&&seconds in 0.01..60.0&&exertion.isFinite()&&exertion in 0.0..3.0)
  val d=state.dive;require(d.active || d.depthMeters>0.0)
  val commandedTarget=if(d.cylinderPressureBar<=0.0&&d.targetDepthMeters>=d.depthMeters)0.0 else d.targetDepthMeters
  val rate=if(commandedTarget>=d.depthMeters)0.30 else 0.15
  val step=rate*seconds
  val nextDepth=when { commandedTarget>d.depthMeters -> min(commandedTarget,d.depthMeters+step); commandedTarget<d.depthMeters -> max(commandedTarget,d.depthMeters-step); else -> d.depthMeters }
  val averagePressure=1+(d.depthMeters+nextDepth)/20
  val gasUsed=20*exertion*averagePressure*seconds/(d.cylinderCapacityLiters*60)
  val gas=(d.cylinderPressureBar-gasUsed).coerceAtLeast(0.0)
  val hypoxia=if(gas<=0)seconds*1.8 else 0.0
  val coldLoss=if(d.depthMeters>25)seconds*0.002 else 0.0
  val nitrogen=(d.nitrogenLoad+((d.depthMeters+nextDepth)/2)*seconds/9000).coerceAtMost(100.0)
  val debt=if(nextDepth>18)d.decompressionDebtSeconds+seconds*(nextDepth-18)/120 else (d.decompressionDebtSeconds-seconds*0.35).coerceAtLeast(0.0)
  val fauna=d.creatures.map{it.copy(distanceMeters=(it.distanceMeters+(random.nextDouble()-0.5)*seconds*(0.2+it.aggression)).coerceAtLeast(2.0))}
  val health=(d.health-hypoxia-coldLoss-(if(debt>90)seconds*0.08 else 0.0)).coerceIn(0.0,100.0)
  val n=d.copy(depthMeters=nextDepth,cylinderPressureBar=gas,oxygenPercent=if(gas<=0)0.0 else 21.0,nitrogenLoad=nitrogen,decompressionDebtSeconds=debt,health=health,
   bodyTemperatureC=(d.bodyTemperatureC-coldLoss).coerceAtLeast(30.0),visibilityMeters=(30-nextDepth*0.07).coerceAtLeast(2.0),
   elapsedSeconds=d.elapsedSeconds+seconds,creatures=fauna,active=gas>0&&health>0&&nextDepth>0.0,surfaced=nextDepth<=0.0,revision=d.revision+1)
  state=state.copy(dive=n);n
 }
 fun exploreDeepZone(zoneId:String)=lock.withLock{
  require(zoneId.isNotBlank());val d=state.dive
  if(!d.active||d.depthMeters<20||d.cylinderPressureBar<=30||zoneId in d.exploredZones)return false
  state=state.copy(dive=d.copy(exploredZones=d.exploredZones+zoneId,log=(d.log+"Mapped deep zone: ${zoneId} at ${d.depthMeters.toInt()} m.").takeLast(40),revision=d.revision+1));true
 }
 fun scanMarineLife():List<MarineCreature> = lock.withLock{
  val d=state.dive;if(!d.active)return emptyList()
  val seen=d.creatures.filter{abs(it.depthMeters-d.depthMeters)<=max(18.0,d.visibilityMeters)&&it.distanceMeters<=d.visibilityMeters*2}
  val ids=seen.map{it.id}.toSet()
  state=state.copy(dive=d.copy(creatures=d.creatures.map{if(it.id in ids)it.copy(discovered=true)else it},log=(d.log+"Sonar scan detected ${seen.size} marine species.").takeLast(40),revision=d.revision+1));seen.map{it.copy(discovered=true)}
 }
 fun collectMarineSample(id:String)=lock.withLock{
  val d=state.dive;val c=d.creatures.firstOrNull{it.id==id&&it.discovered&&it.distanceMeters<=d.visibilityMeters*2}?:return false
  if(!d.active||d.cylinderPressureBar<=30||id in d.samples)return false
  state=state.copy(dive=d.copy(samples=d.samples+id,log=(d.log+"Biological sample secured: ${c.species}.").takeLast(40),revision=d.revision+1));true
 }
 fun ascendDive(seconds:Double)=lock.withLock{
  require(seconds.isFinite()&&seconds in 0.01..60.0);val d=state.dive;require(d.active||d.depthMeters>0.0)
  val rate=9.0/60;val depth=(d.depthMeters-rate*seconds).coerceAtLeast(0.0)
  val averagePressure=1+(d.depthMeters+depth)/20
  val gas=(d.cylinderPressureBar-20*averagePressure*seconds/(d.cylinderCapacityLiters*60)).coerceAtLeast(0.0)
  val health=(d.health-(if(gas<=0.0)seconds*1.8 else 0.0)).coerceAtLeast(0.0)
  val debt=(d.decompressionDebtSeconds-seconds*(if(d.depthMeters<=6)1.5 else 0.25)).coerceAtLeast(0.0)
  val n=d.copy(depthMeters=depth,cylinderPressureBar=gas,oxygenPercent=if(gas<=0.0)0.0 else 21.0,health=health,
   nitrogenLoad=(d.nitrogenLoad-seconds*0.03).coerceAtLeast(0.0),decompressionDebtSeconds=debt,
   targetDepthMeters=0.0,surfaced=depth<=0,active=depth>0&&gas>0.0&&health>0.0,revision=d.revision+1,log=(d.log+if(depth<=0)"Surfaced; dive completed." else "Controlled ascent to ${depth.toInt()} m.").takeLast(40))
  state=state.copy(dive=n);n
 }

 fun startRhythmStage(stage:Int=1,now:Long=System.currentTimeMillis())=lock.withLock{
  require(stage in 1..5);val bpm=90+stage*12;val beat=60000L/bpm
  val notes=(0 until 24+stage*4).map{i->RhythmNote(i,now+1800L+i*beat,i%4)}
  val cards=listOf(RhythmCard("sync","Perfect Sync","Build combo momentum.",1,12,0),RhythmCard("guard","Tempo Guard","Shield the next hit.",1,4,18),
   RhythmCard("surge","Bass Surge","High score; higher energy cost.",2,28,0),RhythmCard("echo","Echo Chain","Bonus based on your combo.",1,8,0))
  val b=RhythmBattleState(round=stage,hand=cards)
  val r=RhythmState(activeStage=stage,stageName=listOf("Neon Current","Pulse Harbor","Deep Signal","Starlight Run","Final Resonance")[stage-1],bpm=bpm,startedAtMillis=now,notes=notes,battle=b,revision=state.rhythm.revision+1)
  state=state.copy(rhythm=r);r
 }
 fun hitRhythm(now:Long=System.currentTimeMillis())=lock.withLock{
  val r=state.rhythm;require(r.activeStage>0)
  val i=r.notes.indices.filter{!r.notes[it].hit}.minByOrNull{abs(r.notes[it].atMillis-now)}?:-1
  if(i<0||abs(r.notes[i].atMillis-now)>180){
   state=state.copy(rhythm=r.copy(misses=r.misses+1,combo=0,movementX=0.0,movementY=-0.2,revision=r.revision+1));return RhythmJudgement.MISS
  }
  val delta=abs(r.notes[i].atMillis-now);val j=if(delta<=55)RhythmJudgement.PERFECT else RhythmJudgement.GOOD
  val combo=r.combo+1;val lane=r.notes[i].lane
  state=state.copy(rhythm=r.copy(notes=r.notes.toMutableList().also{it[i]=it[i].copy(hit=true,judgement=j)},score=r.score+(if(j==RhythmJudgement.PERFECT)100 else 55)+combo*2,
   combo=combo,bestCombo=max(r.bestCombo,combo),perfect=r.perfect+(if(j==RhythmJudgement.PERFECT)1 else 0),good=r.good+(if(j==RhythmJudgement.GOOD)1 else 0),
   movementX=(lane-1.5)/1.5,movementY=if(j==RhythmJudgement.PERFECT)0.65 else 0.35,elapsedMillis=max(0,now-r.startedAtMillis),revision=r.revision+1));j
 }
 /** Goertzel note detector for PCM16 microphone/audio frames; returns dominant frequency and nearest equal-tempered note. */
 fun analyzeAudio(samples:ShortArray,sampleRate:Int):Pair<Double,String> = lock.withLock{
  require(sampleRate in 8000..192000&&samples.size>=256)
  val mean=samples.map{it.toDouble()}.average();val centered=DoubleArray(samples.size){samples[it]-mean}
  val amplitude=sqrt(centered.sumOf{it*it}/centered.size)/32768.0
  var bestF=0.0;var bestP=0.0
  for(k in 0..47){val f=55.0*2.0.pow(k/12.0);if(f>=sampleRate/2.0)continue
   val coeff=2*cos(2*PI*f/sampleRate);var q1=0.0;var q2=0.0
   for(v in centered){val q0=coeff*q1-q2+v;q2=q1;q1=q0}
   val power=q1*q1+q2*q2-coeff*q1*q2;if(power>bestP){bestP=power;bestF=f}
  }
  val midi=if(bestF>0) (69+12*ln(bestF/440)/ln(2.0)).roundToInt() else 0
  val names=arrayOf("C","C♯","D","D♯","E","F","F♯","G","G♯","A","A♯","B")
  val note=if(bestF>0)names[Math.floorMod(midi,12)]+(midi/12-1)else"—"
  val motionX=if(amplitude<0.01)0.0 else when { bestF in 55.0..180.0 -> -1.0; bestF in 181.0..320.0 -> 1.0; else -> 0.0 }
  val motionY=if(amplitude<0.01)0.0 else if(bestF>=500.0)0.65 else if(bestF>0.0)0.35 else 0.0
  state=state.copy(rhythm=state.rhythm.copy(detectedFrequencyHz=bestF,detectedNote=note,detectedAmplitude=amplitude,movementX=motionX,movementY=motionY,revision=state.rhythm.revision+1))
  bestF to note
 }
 fun playRhythmCard(id:String)=lock.withLock{
  val r=state.rhythm;val b=r.battle;require(!b.finished)
  val card=b.hand.firstOrNull{it.id==id}?:error("Card not in hand.");require(b.player.energy>=card.cost)
  val comboBonus=if(id=="echo")b.player.combo*3 else 0
  val player=b.player.copy(score=b.player.score+card.score+comboBonus,energy=b.player.energy-card.cost,shield=b.player.shield+card.shield,combo=if(id=="sync")b.player.combo+1 else b.player.combo)
  val aiCard=when{b.opponent.health<35->"guard";b.player.score>b.opponent.score->"surge";(b.round+b.turn)%2==0->"echo";else->"sync"}
  val damage=when(aiCard){"surge"->22;"echo"->12;"sync"->10;else->0};val absorbed=min(player.shield,damage)
  val opponent=b.opponent.copy(score=b.opponent.score+if(aiCard=="guard")5 else damage,health=(b.opponent.health-max(0,card.score/4-b.opponent.shield)).coerceAtLeast(0),energy=(b.opponent.energy-1).coerceAtLeast(0),shield=if(aiCard=="guard")16 else 0)
  val you=player.copy(health=(player.health-damage+absorbed).coerceAtLeast(0),shield=(player.shield-absorbed).coerceAtLeast(0),energy=(player.energy+1).coerceAtMost(5))
  val done=you.health<=0||opponent.health<=0||b.turn+1>=8
  val winner=if(!done)null else when{you.health>opponent.health->you.name;opponent.health>you.health->opponent.name;you.score>=opponent.score->you.name;else->opponent.name}
  val n=b.copy(turn=b.turn+1,player=you,opponent=opponent,playedCards=b.playedCards+id,finished=done,winner=winner)
  state=state.copy(rhythm=r.copy(battle=n,revision=r.revision+1));n
 }
 fun advanceRhythmClock(now:Long=System.currentTimeMillis())=lock.withLock{
  val r=state.rhythm;if(r.activeStage==0)return r
  val missed=r.notes.count{!it.hit&&now-it.atMillis>180}
  val notes=r.notes.map{if(!it.hit&&now-it.atMillis>180)it.copy(hit=true,judgement=RhythmJudgement.MISS)else it}
  val n=r.copy(notes=notes,misses=r.misses+missed,combo=if(missed>0)0 else r.combo,elapsedMillis=max(0,now-r.startedAtMillis),revision=r.revision+if(missed>0)1 else 0)
  state=state.copy(rhythm=n);n
 }
 fun save(file:File)=lock.withLock{
  file.parentFile?.mkdirs();val temp=File(file.parentFile,".${file.name}.tmp");temp.writeText(json.encodeToString(state))
  runCatching{Files.move(temp.toPath(),file.toPath(),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE)}.getOrElse{Files.move(temp.toPath(),file.toPath(),StandardCopyOption.REPLACE_EXISTING)}
 }
 fun restore(file:File)=lock.withLock{
  require(file.isFile&&file.length() in 1..(10L*1024L*1024L));val restored=json.decodeFromString<DiveRhythmSnapshot>(file.readText())
  require(restored.dive.depthMeters in 0.0..300.0&&restored.dive.cylinderPressureBar in 0.0..200.0&&restored.rhythm.bpm in 0..200);state=restored
 }
}