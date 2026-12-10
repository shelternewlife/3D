package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class CommunityModerationRuntimeTest {
 @Test fun communityContentAndReactionsAreStateful() {
  val r=CommunityModerationRuntime();val c=r.createCommunity("owner","Builders",1);r.joinCommunity(c.communityId,"member")
  val p=r.createPost(c.communityId,"member",CommunityContentKind.GUIDE,"Build","Instructions",2)
  assertEquals(setOf("member"),r.react(p.contentId,"member","like").reactions["like"])
  assertEquals("Helpful",r.addComment(p.contentId,"owner","Helpful",3).body)
 }
 @Test fun reportReviewChangesContentAndAuditsAction() {
  val r=CommunityModerationRuntime();val c=r.createCommunity("owner","World",1);r.joinCommunity(c.communityId,"player")
  val p=r.createPost(c.communityId,"player",CommunityContentKind.POST,"Spam","Bad link",2)
  val report=r.report("owner",CommunityReportTarget.CONTENT,p.contentId,CommunityReportReason.SPAM,"Spam link",3)
  r.review(report.reportId,"moderator",CommunityModerationAction.HIDE_CONTENT,"Hidden pending review",4)
  assertEquals(CommunityContentStatus.HIDDEN,r.content(p.contentId)?.status)
  assertEquals(CommunityReportStatus.RESOLVED,r.report(report.reportId)?.status)
  assertEquals(1,r.moderationHistory().size)
 }
 @Test fun moderatorBanAndSuspensionAreEnforced() {
  val r=CommunityModerationRuntime();val report=r.report("reporter",CommunityReportTarget.PLAYER,"bad",CommunityReportReason.HARASSMENT,"",1)
  r.review(report.reportId,"mod",CommunityModerationAction.BAN_PLAYER,"Repeated abuse",2)
  assertTrue(r.isPlayerBanned("bad"));assertFalse(r.canInteract("bad","reporter"))
 }
 @Test fun blocksPreventInteractionsAndDuplicateReportsAreRejected() {
  val r=CommunityModerationRuntime();r.block("a","b",1);assertFalse(r.canInteract("a","b"))
  try {r.report("a",CommunityReportTarget.PLAYER,"b",CommunityReportReason.HARASSMENT,"",2);r.report("a",CommunityReportTarget.PLAYER,"b",CommunityReportReason.HARASSMENT,"",3);fail()}catch(_:IllegalArgumentException){}
 }
}
class RuntimeDiagnosticsTest {
 @Test fun performanceSummaryTracksLoadAndNetworkRates() {
  val p=RuntimePerformanceMonitor(10)
  p.record(RuntimeFrameSample(1_000_000_000,16_000_000,8.0,50.0,40.0,1024,1000,300,200,100,50))
  p.record(RuntimeFrameSample(2_000_000_000,20_000_000,10.0,60.0,45.0,2048,1200,400,300,200,100))
  val s=p.summary();assertEquals(50.0,s.fps,0.01);assertEquals(2048L,s.memoryBytes);assertEquals(150.0,s.networkBytesInPerSecond,0.01)
 }
 @Test fun exceptionReportsAreGroupedAndLogsBounded() {
  val d=RuntimeDiagnostics(100);d.recordException(1,"render",IllegalStateException("device lost"));d.recordException(2,"render",IllegalStateException("device lost"))
  assertEquals(2,d.failureReports().single().count);assertEquals(2,d.logs().size)
 }
 @Test fun resourcesCloseOnceAndOwnerCanBeReleased() {
  val registry=RuntimeResourceRegistry();var closes=0
  val resource=object:ManagedRuntimeResource {override val resourceId="gpu-1";override val resourceType="texture";override fun close(){closes++}}
  registry.register(resource,"scene",1);assertEquals(1,registry.snapshot(100).leaks.size)
  assertTrue(registry.release("gpu-1"));assertFalse(registry.release("gpu-1"));assertEquals(1,closes)
  assertEquals(1L,registry.snapshot(100).releasedCount);assertEquals(1L,registry.snapshot(100).duplicateReleaseCount)
 }
 @Test fun objectPoolReusesAndTrimsInstances() {
  val pool=RuntimeObjectPool(2,{StringBuilder()},{it.setLength(0)})
  val a=pool.acquire();a.append("data");assertTrue(pool.release(a));val b=pool.acquire()
  assertSame(a,b);assertEquals(1L,pool.stats().reused);pool.release(b);assertEquals(1,pool.trim(0))
 }
}
