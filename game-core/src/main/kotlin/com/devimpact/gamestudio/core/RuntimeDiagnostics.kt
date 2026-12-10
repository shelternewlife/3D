package com.devimpact.gamestudio.core

import java.util.ArrayDeque
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.ceil

data class RuntimeFrameSample(
 val timestampNanos:Long,val frameTimeNanos:Long,val responseTimeMillis:Double=0.0,
 val cpuPercent:Double?=null,val gpuPercent:Double?=null,val memoryBytes:Long=0L,
 val objectCount:Int=0,val activeCharacterCount:Int=0,val particleCount:Int=0,
 val networkBytesIn:Long=0L,val networkBytesOut:Long=0L
) {
 init { require(timestampNanos>=0L&&frameTimeNanos>=0L&&responseTimeMillis>=0.0&&responseTimeMillis.isFinite()&&
  (cpuPercent==null||cpuPercent.isFinite()&&cpuPercent in 0.0..100.0)&&(gpuPercent==null||gpuPercent.isFinite()&&gpuPercent in 0.0..100.0)&&
  memoryBytes>=0L&&objectCount>=0&&activeCharacterCount>=0&&particleCount>=0&&networkBytesIn>=0L&&networkBytesOut>=0L) }
}
data class RuntimePerformanceSummary(
 val sampleCount:Int,val fps:Double,val averageFrameTimeMs:Double,val p95FrameTimeMs:Double,
 val averageResponseTimeMs:Double,val cpuPercent:Double?,val gpuPercent:Double?,val memoryBytes:Long,
 val objectCount:Int,val activeCharacterCount:Int,val particleCount:Int,val networkBytesInPerSecond:Double,val networkBytesOutPerSecond:Double
)
/** Bounded frame telemetry. CPU/GPU values are supplied by platform-specific host samplers, never fabricated. */
class RuntimePerformanceMonitor(private val capacity:Int=600) {
 private val samples=ArrayDeque<RuntimeFrameSample>()
 init { require(capacity in 2..100000) }
 @Synchronized fun record(sample:RuntimeFrameSample) {
  require(samples.isEmpty()||sample.timestampNanos>=samples.last().timestampNanos){"Samples must be chronological."}
  samples.addLast(sample);while(samples.size>capacity)samples.removeFirst()
 }
 @Synchronized fun snapshot()=samples.toList()
 @Synchronized fun summary():RuntimePerformanceSummary {
  val s=samples.toList();if(s.isEmpty())return RuntimePerformanceSummary(0,0.0,0.0,0.0,0.0,null,null,0,0,0,0,0.0,0.0)
  val times=s.map{it.frameTimeNanos/1_000_000.0}.sorted()
  val duration=((s.last().timestampNanos-s.first().timestampNanos)/1e9).coerceAtLeast(0.0)
  val totalIn=s.sumOf{it.networkBytesIn};val totalOut=s.sumOf{it.networkBytesOut}
  return RuntimePerformanceSummary(s.size,if(s.sumOf{it.frameTimeNanos}>0L)s.size*1e9/s.sumOf{it.frameTimeNanos} else 0.0,
   times.average(),times[(ceil(times.size*0.95).toInt()-1).coerceIn(0,times.lastIndex)],s.map{it.responseTimeMillis}.average(),
   s.mapNotNull{it.cpuPercent}.takeIf{it.isNotEmpty()}?.average(),s.mapNotNull{it.gpuPercent}.takeIf{it.isNotEmpty()}?.average(),
   s.last().memoryBytes,s.last().objectCount,s.last().activeCharacterCount,s.last().particleCount,
   if(duration>0.0)totalIn/duration else 0.0,if(duration>0.0)totalOut/duration else 0.0)
 }
}

enum class RuntimeLogLevel { DEBUG, INFO, WARNING, ERROR, FATAL }
data class RuntimeLogEntry(val timestampMillis:Long,val level:RuntimeLogLevel,val category:String,val message:String,val throwableType:String?=null,val stackTrace:String?=null)
data class RuntimeFailureReport(val signature:String,val count:Int,val firstSeenMillis:Long,val lastSeenMillis:Long,val exceptionType:String,val message:String,val sampleStackTrace:String?)
fun interface RuntimeLogSink { fun append(entry:RuntimeLogEntry) }\nclass RuntimeDiagnostics(private val capacity:Int=5000,private val sink:RuntimeLogSink?=null) {
 private val logs=ArrayDeque<RuntimeLogEntry>();private val failures=linkedMapOf<String,RuntimeFailureReport>()
 init { require(capacity in 100..100000) }
 @Synchronized fun log(entry:RuntimeLogEntry) { require(entry.timestampMillis>=0L&&entry.category.isNotBlank()&&entry.message.isNotBlank());logs.addLast(entry);while(logs.size>capacity)logs.removeFirst();sink?.append(entry) }
 @Synchronized fun recordException(timestampMillis:Long,category:String,throwable:Throwable):RuntimeFailureReport {
  val type=throwable.javaClass.name;val message=throwable.message?:type
  val stack=throwable.stackTraceToString().take(12000);val signature="$type:$message"
  val previous=failures[signature]
  val report=if(previous==null)RuntimeFailureReport(signature,1,timestampMillis,timestampMillis,type,message,stack)
   else previous.copy(count=previous.count+1,lastSeenMillis=timestampMillis)
  failures[signature]=report
  log(RuntimeLogEntry(timestampMillis,RuntimeLogLevel.ERROR,category,message,type,stack))
  return report
 }
 @Synchronized fun logs(limit:Int=500):List<RuntimeLogEntry>{require(limit in 1..capacity);return logs.toList().takeLast(limit)}
 @Synchronized fun failureReports()=failures.values.sortedWith(compareByDescending<RuntimeFailureReport>{it.count}.thenByDescending{it.lastSeenMillis})
 @Synchronized fun clearLogs()=logs.clear()
}

interface ManagedRuntimeResource:AutoCloseable { val resourceId:String; val resourceType:String }
data class ResourceLeak(val resourceId:String,val resourceType:String,val allocatedAtMillis:Long,val owner:String)
data class ResourceMemorySnapshot(val activeCount:Int,val releasedCount:Long,val duplicateReleaseCount:Long,val leaks:List<ResourceLeak>)
/** Tracks explicit resource ownership and closes each registered resource exactly once. */
class RuntimeResourceRegistry {
 private data class Entry(val resource:ManagedRuntimeResource,val allocatedAt:Long,val owner:String)
 private val active=linkedMapOf<String,Entry>();private val released=mutableSetOf<String>()
 private var releasedCount=0L;private var duplicateReleaseCount=0L
 @Synchronized fun register(resource:ManagedRuntimeResource,owner:String,nowMillis:Long) {
  require(resource.resourceId.isNotBlank()&&resource.resourceType.isNotBlank()&&owner.isNotBlank()&&nowMillis>=0L)
  require(resource.resourceId !in active&&resource.resourceId !in released){"Resource ID was already registered or released."}
  active[resource.resourceId]=Entry(resource,nowMillis,owner)
 }
 @Synchronized fun release(resourceId:String):Boolean {
  val entry=active.remove(resourceId)
  if(entry==null){if(resourceId in released)duplicateReleaseCount++;return false}
  try { entry.resource.close() } finally { released+=resourceId;releasedCount++ }
  return true
 }
 @Synchronized fun releaseOwner(owner:String):Int { val ids=active.filterValues{it.owner==owner}.keys.toList();ids.forEach{release(it)};return ids.size }
 @Synchronized fun releaseAll():Int { val ids=active.keys.toList();ids.forEach{release(it)};return ids.size }
 @Synchronized fun snapshot(nowMillis:Long,leakAgeMillis:Long=60000L):ResourceMemorySnapshot {
  require(nowMillis>=0L&&leakAgeMillis>=0L)
  val leaks=active.map{(id,e)->ResourceLeak(id,e.resource.resourceType,e.allocatedAt,e.owner)}.filter{nowMillis-it.allocatedAtMillis>=leakAgeMillis}
  return ResourceMemorySnapshot(active.size,releasedCount,duplicateReleaseCount,leaks)
 }
}

/** Reuses allocated objects and enforces a hard upper bound on retained instances. */
class RuntimeObjectPool<T:Any>(private val maxRetained:Int,private val factory:()->T,private val reset:(T)->Unit={}) {
 private val free=ArrayDeque<T>();private val leased=java.util.IdentityHashMap<T,Boolean>()
 private var created=0L;private var reused=0L
 init { require(maxRetained>=0) }
 @Synchronized fun acquire():T {
  val item=if(free.isEmpty()){created++;factory()}else{reused++;free.removeLast()}
  check(leased.put(item,true)==null){"Pool returned an already leased object."};return item
 }
 @Synchronized fun release(item:T):Boolean {
  if(leased.remove(item)==null)return false
  reset(item);if(free.size<maxRetained)free.addLast(item);return true
 }
 @Synchronized fun trim(targetRetained:Int=0):Int { require(targetRetained in 0..maxRetained);var removed=0;while(free.size>targetRetained){free.removeLast();removed++};return removed }
 @Synchronized fun stats()=ObjectPoolStats(created,reused,leased.size,free.size)
}
data class ObjectPoolStats(val created:Long,val reused:Long,val leased:Int,val retained:Int)

enum class RuntimePressureLevel { NORMAL, ELEVATED, HIGH, CRITICAL }
data class RuntimeCapacitySnapshot(val characters:Int,val objects:Int,val particles:Int,val networkBytesThisWindow:Long,val pressure:RuntimePressureLevel)
/** Admission control for high-population scenes and bursty effects/network traffic. Host systems must reserve before spawning/sending and release when work ends. */
class RuntimeCapacityController(
 private val maxCharacters:Int=5000,
 private val maxObjects:Int=50000,
 private val maxParticles:Int=100000,
 private val maxNetworkBytesPerWindow:Long=2_000_000L,
 private val networkWindowMillis:Long=1000L
) {
 private var characters=0;private var objects=0;private var particles=0
 private var windowStart=0L;private var networkBytes=0L
 init { require(maxCharacters>0&&maxObjects>0&&maxParticles>0&&maxNetworkBytesPerWindow>0L&&networkWindowMillis>0L) }
 @Synchronized fun reserveCharacters(count:Int=1):Boolean { require(count>0);if(count>maxCharacters-characters)return false;characters+=count;return true }
 @Synchronized fun releaseCharacters(count:Int=1):Int { require(count>0);val released=count.coerceAtMost(characters);characters-=released;return released }
 @Synchronized fun reserveObjects(count:Int=1):Boolean { require(count>0);if(count>maxObjects-objects)return false;objects+=count;return true }
 @Synchronized fun releaseObjects(count:Int=1):Int { require(count>0);val released=count.coerceAtMost(objects);objects-=released;return released }
 @Synchronized fun reserveParticles(count:Int):Int { require(count>=0);val accepted=count.coerceAtMost(maxParticles-particles);particles+=accepted;return accepted }
 @Synchronized fun releaseParticles(count:Int):Int { require(count>=0);val released=count.coerceAtMost(particles);particles-=released;return released }
 @Synchronized fun reserveNetworkBytes(bytes:Long,nowMillis:Long):Boolean {
  require(bytes>=0L&&nowMillis>=0L)
  if(nowMillis-windowStart>=networkWindowMillis||nowMillis<windowStart){windowStart=nowMillis;networkBytes=0L}
  if(bytes>maxNetworkBytesPerWindow-networkBytes)return false
  networkBytes+=bytes;return true
 }
 @Synchronized fun snapshot(nowMillis:Long,memoryBytes:Long,memoryBudgetBytes:Long):RuntimeCapacitySnapshot {
  require(nowMillis>=0L&&memoryBytes>=0L&&memoryBudgetBytes>0L)
  val ratio=memoryBytes.toDouble()/memoryBudgetBytes
  val pressure=when {
   ratio>=0.95||characters>=maxCharacters||objects>=maxObjects||particles>=maxParticles->RuntimePressureLevel.CRITICAL
   ratio>=0.85||characters>=maxCharacters*0.9||objects>=maxObjects*0.9||particles>=maxParticles*0.9->RuntimePressureLevel.HIGH
   ratio>=0.7||characters>=maxCharacters*0.75||objects>=maxObjects*0.75||particles>=maxParticles*0.75->RuntimePressureLevel.ELEVATED
   else->RuntimePressureLevel.NORMAL
  }
  if(nowMillis-windowStart>=networkWindowMillis||nowMillis<windowStart){windowStart=nowMillis;networkBytes=0L}
  return RuntimeCapacitySnapshot(characters,objects,particles,networkBytes,pressure)
 }
}
