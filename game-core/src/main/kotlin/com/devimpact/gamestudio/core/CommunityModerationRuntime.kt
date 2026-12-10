package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable enum class CommunityContentKind { POST, IMAGE, VIDEO, GUIDE, CREATION }
@Serializable enum class CommunityContentStatus { PUBLISHED, HIDDEN, REMOVED }
@Serializable enum class CommunityReportTarget { PLAYER, CONTENT, COMMENT }
@Serializable enum class CommunityReportReason { SPAM, HARASSMENT, HATE, IMPERSONATION, CHEATING, INAPPROPRIATE_CONTENT, OTHER }
@Serializable enum class CommunityReportStatus { OPEN, UNDER_REVIEW, RESOLVED, DISMISSED }
@Serializable enum class CommunityModerationAction { WARN, HIDE_CONTENT, REMOVE_CONTENT, SUSPEND_PLAYER, BAN_PLAYER, RESTORE_CONTENT, DISMISS_REPORT }
@Serializable data class CommunityGroup(val communityId:String,val name:String,val ownerId:String,val memberIds:Set<String>,val createdAtMillis:Long) {
 init { require(communityId.isNotBlank()&&name.isNotBlank()&&ownerId in memberIds&&createdAtMillis>=0L) }
}
@Serializable data class CommunityPost(val contentId:String,val communityId:String,val authorId:String,val kind:CommunityContentKind,val title:String,val body:String,val createdAtMillis:Long,val status:CommunityContentStatus=CommunityContentStatus.PUBLISHED,val reactions:Map<String,Set<String>> = emptyMap()) {
 init { require(contentId.isNotBlank()&&communityId.isNotBlank()&&authorId.isNotBlank()&&title.isNotBlank()&&body.isNotBlank()&&body.length<=20000&&createdAtMillis>=0L) }
}
@Serializable data class CommunityComment(val commentId:String,val contentId:String,val authorId:String,val body:String,val createdAtMillis:Long,val status:CommunityContentStatus=CommunityContentStatus.PUBLISHED) {
 init { require(commentId.isNotBlank()&&contentId.isNotBlank()&&authorId.isNotBlank()&&body.isNotBlank()&&body.length<=4000&&createdAtMillis>=0L) }
}
@Serializable data class CommunityReport(val reportId:String,val reporterId:String,val targetType:CommunityReportTarget,val targetId:String,val reason:CommunityReportReason,val details:String,val createdAtMillis:Long,val status:CommunityReportStatus=CommunityReportStatus.OPEN,val reviewerId:String?=null,val resolution:String?=null) {
 init { require(reportId.isNotBlank()&&reporterId.isNotBlank()&&targetId.isNotBlank()&&details.length<=2000&&createdAtMillis>=0L) }
}
@Serializable data class CommunityModerationRecord(val recordId:String,val reportId:String,val moderatorId:String,val action:CommunityModerationAction,val targetId:String,val note:String,val createdAtMillis:Long) {
 init { require(recordId.isNotBlank()&&reportId.isNotBlank()&&moderatorId.isNotBlank()&&targetId.isNotBlank()&&createdAtMillis>=0L) }
}
@Serializable data class CommunityBlock(val blockerId:String,val blockedId:String,val createdAtMillis:Long) {
 init { require(blockerId.isNotBlank()&&blockedId.isNotBlank()&&blockerId!=blockedId&&createdAtMillis>=0L) }
}
@Serializable data class CommunitySnapshot(val communities:List<CommunityGroup> = emptyList(),val posts:List<CommunityPost> = emptyList(),val comments:List<CommunityComment> = emptyList(),val reports:List<CommunityReport> = emptyList(),val moderation:List<CommunityModerationRecord> = emptyList(),val blocks:List<CommunityBlock> = emptyList(),val bannedPlayerIds:Set<String> = emptySet(),val suspendedUntilMillis:Map<String,Long> = emptyMap(),val warningCounts:Map<String,Int> = emptyMap(),val nextId:Long=1L) {
 init { require(nextId>0L&&communities.map{it.communityId}.distinct().size==communities.size&&posts.map{it.contentId}.distinct().size==posts.size&&reports.map{it.reportId}.distinct().size==reports.size) }
}

/** In-process community domain service. Persist snapshot() in the host's account/backend storage. */
class CommunityModerationRuntime(initial:CommunitySnapshot=CommunitySnapshot()) {
 private val communities=initial.communities.associateBy{it.communityId}.toMutableMap()
 private val posts=initial.posts.associateBy{it.contentId}.toMutableMap()
 private val comments=initial.comments.associateBy{it.commentId}.toMutableMap()
 private val reports=initial.reports.associateBy{it.reportId}.toMutableMap()
 private val moderation=initial.moderation.toMutableList()
 private val blocks=initial.blocks.associateBy{it.blockerId to it.blockedId}.toMutableMap()
 private val banned=initial.bannedPlayerIds.toMutableSet()
 private val suspended=initial.suspendedUntilMillis.toMutableMap()
 private val warnings=initial.warningCounts.toMutableMap()
 private var nextId=initial.nextId
 private fun id(prefix:String)="$prefix-${nextId++}"
 @Synchronized fun snapshot()=CommunitySnapshot(communities.values.toList(),posts.values.toList(),comments.values.toList(),reports.values.toList(),moderation.toList(),blocks.values.toList(),banned.toSet(),suspended.toMap(),warnings.toMap(),nextId)
 @Synchronized fun createCommunity(ownerId:String,name:String,now:Long):CommunityGroup {
  require(ownerId.isNotBlank()&&name.isNotBlank()&&name.length<=80&&now>=0L)
  val c=CommunityGroup(id("community"),name.trim(),ownerId,setOf(ownerId),now);communities[c.communityId]=c;return c
 }
 @Synchronized fun joinCommunity(communityId:String,playerId:String):CommunityGroup {
  require(playerId.isNotBlank()&&!isPlayerBanned(playerId));val c=communities[communityId]?:error("Unknown community.")
  require(!isBlockedEitherWay(playerId,c.ownerId)){"Interaction is blocked."}
  return c.copy(memberIds=c.memberIds+playerId).also{communities[communityId]=it}
 }
 @Synchronized fun leaveCommunity(communityId:String,playerId:String):Boolean {
  val c=communities[communityId]?:return false;require(playerId in c.memberIds)
  require(playerId!=c.ownerId){"Owner must transfer ownership before leaving."}
  communities[communityId]=c.copy(memberIds=c.memberIds-playerId);return true
 }
 @Synchronized fun createPost(communityId:String,authorId:String,kind:CommunityContentKind,title:String,body:String,now:Long):CommunityPost {
  require(now>=0L);val c=communities[communityId]?:error("Unknown community.")
  require(authorId in c.memberIds){"Join the community before publishing."};require(!isPlayerBanned(authorId)){"Player is banned from community publishing."};require(!isPlayerSuspended(authorId,now)){"Player is temporarily suspended."}
  require(!isBlockedEitherWay(authorId,c.ownerId))
  val p=CommunityPost(id("post"),communityId,authorId,kind,title.trim(),body.trim(),now);posts[p.contentId]=p;return p
 }
 @Synchronized fun addComment(contentId:String,authorId:String,body:String,now:Long):CommunityComment {
  val p=posts[contentId]?:error("Unknown content.");require(p.status==CommunityContentStatus.PUBLISHED)
  require(authorId in communities.getValue(p.communityId).memberIds){"Only community members can comment."};require(!isPlayerBanned(authorId)&&!isPlayerSuspended(authorId,now)){"Player cannot comment while restricted."}
  require(!isBlockedEitherWay(authorId,p.authorId)){"Interaction is blocked."}
  val c=CommunityComment(id("comment"),contentId,authorId,body.trim(),now);comments[c.commentId]=c;return c
 }
 @Synchronized fun react(contentId:String,playerId:String,reaction:String,enabled:Boolean=true):CommunityPost {
  require(reaction.isNotBlank()&&reaction.length<=24);val p=posts[contentId]?:error("Unknown content.")
  require(p.status==CommunityContentStatus.PUBLISHED&&playerId in communities.getValue(p.communityId).memberIds&&!isPlayerBanned(playerId))
  require(!isBlockedEitherWay(playerId,p.authorId)){"Interaction is blocked."}
  val users=p.reactions[reaction].orEmpty().toMutableSet()
  if(enabled)users+=playerId else users-=playerId
  val next=p.copy(reactions=if(users.isEmpty())p.reactions-reaction else p.reactions+(reaction to users))
  posts[contentId]=next;return next
 }
 @Synchronized fun block(blockerId:String,blockedId:String,now:Long):CommunityBlock {
  require(now>=0L&&blockerId.isNotBlank()&&blockedId.isNotBlank()&&blockerId!=blockedId)
  val b=CommunityBlock(blockerId,blockedId,now);blocks[blockerId to blockedId]=b;return b
 }
 @Synchronized fun unblock(blockerId:String,blockedId:String)=blocks.remove(blockerId to blockedId)!=null
 @Synchronized fun isPlayerBanned(playerId:String)=playerId in banned
 @Synchronized fun isPlayerSuspended(playerId:String,nowMillis:Long)=((suspended[playerId]?:0L)>nowMillis)
 @Synchronized fun isBlockedEitherWay(a:String,b:String)=a to b in blocks||b to a in blocks
 @Synchronized fun canInteract(senderId:String,recipientId:String)=senderId!=recipientId&&!isBlockedEitherWay(senderId,recipientId)
 @Synchronized fun report(reporterId:String,targetType:CommunityReportTarget,targetId:String,reason:CommunityReportReason,details:String,now:Long):CommunityReport {
  require(reporterId.isNotBlank()&&targetId.isNotBlank()&&details.length<=2000&&now>=0L)
  val exists=when(targetType){CommunityReportTarget.PLAYER->targetId.isNotBlank();CommunityReportTarget.CONTENT->targetId in posts;CommunityReportTarget.COMMENT->targetId in comments}
  require(exists){"Report target does not exist."}
  require(!(targetType==CommunityReportTarget.PLAYER&&reporterId==targetId)){"Cannot report yourself."}
  require(reports.values.none{it.reporterId==reporterId&&it.targetType==targetType&&it.targetId==targetId&&it.status in setOf(CommunityReportStatus.OPEN,CommunityReportStatus.UNDER_REVIEW)}){"An active report already exists."}
  val r=CommunityReport(id("report"),reporterId,targetType,targetId,reason,details,now);reports[r.reportId]=r;return r
 }
 @Synchronized fun reviewQueue(limit:Int=100):List<CommunityReport> {
  require(limit in 1..1000);return reports.values.filter{it.status in setOf(CommunityReportStatus.OPEN,CommunityReportStatus.UNDER_REVIEW)}.sortedBy{it.createdAtMillis}.take(limit)
 }
 @Synchronized fun assignForReview(reportId:String,moderatorId:String):CommunityReport {
  require(moderatorId.isNotBlank());val report=reports[reportId]?:error("Unknown report.")
  require(report.status==CommunityReportStatus.OPEN){"Only open reports can be assigned."}
  return report.copy(status=CommunityReportStatus.UNDER_REVIEW,reviewerId=moderatorId).also{reports[reportId]=it}
 }
 @Synchronized fun review(reportId:String,moderatorId:String,action:CommunityModerationAction,note:String,now:Long):CommunityModerationRecord {
  require(moderatorId.isNotBlank()&&note.length<=2000&&now>=0L)
  val r=reports[reportId]?:error("Unknown report.");require(r.status in setOf(CommunityReportStatus.OPEN,CommunityReportStatus.UNDER_REVIEW)){"Report is already closed."}
  when(action) {
   CommunityModerationAction.HIDE_CONTENT,CommunityModerationAction.REMOVE_CONTENT,CommunityModerationAction.RESTORE_CONTENT->{
    when(r.targetType){
     CommunityReportTarget.CONTENT->{val p=posts[r.targetId]?:error("Content no longer exists.");posts[r.targetId]=p.copy(status=when(action){CommunityModerationAction.HIDE_CONTENT->CommunityContentStatus.HIDDEN;CommunityModerationAction.REMOVE_CONTENT->CommunityContentStatus.REMOVED;else->CommunityContentStatus.PUBLISHED})}
     CommunityReportTarget.COMMENT->{val c=comments[r.targetId]?:error("Comment no longer exists.");comments[r.targetId]=c.copy(status=when(action){CommunityModerationAction.HIDE_CONTENT->CommunityContentStatus.HIDDEN;CommunityModerationAction.REMOVE_CONTENT->CommunityContentStatus.REMOVED;else->CommunityContentStatus.PUBLISHED})}
     CommunityReportTarget.PLAYER->error("Content action cannot target a player.")
    }
   }
   CommunityModerationAction.SUSPEND_PLAYER,CommunityModerationAction.BAN_PLAYER,CommunityModerationAction.WARN->{require(r.targetType==CommunityReportTarget.PLAYER){"Player action requires a player report."};when(action){CommunityModerationAction.BAN_PLAYER->banned+=r.targetId;CommunityModerationAction.SUSPEND_PLAYER->suspended[r.targetId]=Math.addExact(now,24L*60L*60L*1000L);CommunityModerationAction.WARN->warnings[r.targetId]=(warnings[r.targetId]?:0)+1;else->Unit}}
   CommunityModerationAction.DISMISS_REPORT->Unit
  }
  val record=CommunityModerationRecord(id("moderation"),reportId,moderatorId,action,r.targetId,note,now);moderation+=record
  reports[reportId]=r.copy(status=if(action==CommunityModerationAction.DISMISS_REPORT)CommunityReportStatus.DISMISSED else CommunityReportStatus.RESOLVED,reviewerId=moderatorId,resolution=note)
  return record
 }
 @Synchronized fun content(contentId:String)=posts[contentId]
 @Synchronized fun report(reportId:String)=reports[reportId]
 @Synchronized fun moderationHistory(limit:Int=500):List<CommunityModerationRecord>{require(limit in 1..5000);return moderation.takeLast(limit)}
}
