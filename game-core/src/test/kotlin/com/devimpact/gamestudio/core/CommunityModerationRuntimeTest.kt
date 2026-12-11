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
