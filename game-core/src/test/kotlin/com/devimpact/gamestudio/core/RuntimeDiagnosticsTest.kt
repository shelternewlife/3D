package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class RuntimeDiagnosticsTest {
 @Test fun performanceSummaryTracksLoadAndNetworkRates() {
  val p=RuntimePerformanceMonitor(10)
  p.record(RuntimeFrameSample(1_000_000_000,16_000_000,8.0,50.0,40.0,1024,1000,300,200,100,50))
  p.record(RuntimeFrameSample(2_000_000_000,20_000_000,10.0,60.0,45.0,2048,1200,400,300,200,100))
  val s=p.summary()
  assertEquals(55.56,s.fps,0.02);assertEquals(2048L,s.memoryBytes)
  assertEquals(300.0,s.networkBytesInPerSecond,0.01)
 }
 @Test fun exceptionReportsAreGroupedAndLogsBounded() {
  val d=RuntimeDiagnostics(100)
  d.recordException(1,"render",IllegalStateException("device lost"))
  d.recordException(2,"render",IllegalStateException("device lost"))
  assertEquals(2,d.failureReports().single().count);assertEquals(2,d.logs().size)
 }
 @Test fun resourcesCloseOnceAndOwnerCanBeReleased() {
  val registry=RuntimeResourceRegistry();var closes=0
  val resource=object:ManagedRuntimeResource {
   override val resourceId="gpu-1";override val resourceType="texture"
   override fun close(){closes++}
  }
  registry.register(resource,"scene",1);assertEquals(1,registry.snapshot(100).leaks.size)
  assertTrue(registry.release("gpu-1"));assertFalse(registry.release("gpu-1"));assertEquals(1,closes)
  assertEquals(1L,registry.snapshot(100).releasedCount);assertEquals(1L,registry.snapshot(100).duplicateReleaseCount)
 }
 @Test fun objectPoolReusesAndTrimsInstances() {
  val pool=RuntimeObjectPool(2,{StringBuilder()},{it.setLength(0)})
  val a=pool.acquire();a.append("data");assertTrue(pool.release(a));val b=pool.acquire()
  assertSame(a,b);assertEquals(1L,pool.stats().reused);pool.release(b);assertEquals(1,pool.trim(0))
 }
 @Test fun capacityControllerBoundsPopulationsAndNetworkPressure() {
  val c=RuntimeCapacityController(2,3,4,100,1000)
  assertTrue(c.reserveCharacters(2));assertFalse(c.reserveCharacters())
  assertTrue(c.reserveObjects(3));assertEquals(4,c.reserveParticles(10))
  assertFalse(c.reserveNetworkBytes(101,100));assertTrue(c.reserveNetworkBytes(100,100))
  assertEquals(RuntimePressureLevel.CRITICAL,c.snapshot(100,950,1000).pressure)
  assertEquals(2,c.releaseCharacters(5));assertEquals(3,c.releaseObjects(5));assertEquals(4,c.releaseParticles(9))
 }
}
