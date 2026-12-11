package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

@Serializable data class PlayerAccountCredential(val playerId:String,val email:String,val saltHex:String,val passwordHashHex:String,val iterations:Int=210_000) {
 init { require(playerId.isNotBlank()&&email.isNotBlank()&&saltHex.length==32&&passwordHashHex.length==64&&iterations>=100_000) }
}
@Serializable data class PlayerAccountSettings(
 val language:String="en",val musicEnabled:Boolean=true,val soundEnabled:Boolean=true,
 val vibrationEnabled:Boolean=true,val pushEnabled:Boolean=true,val eventNotifications:Boolean=true,
 val rewardNotifications:Boolean=true,val friendNotifications:Boolean=true,val reminderNotifications:Boolean=true
) { init { require(language.matches(Regex("[a-z]{2}(-[A-Z]{2})?"))) } }
@Serializable data class PlayerGameStatistics(
 val gamesPlayed:Long=0,val wins:Long=0,val losses:Long=0,val draws:Long=0,
 val totalScore:Long=0,val bestScore:Long=0,val playTimeSeconds:Long=0,val coinsEarned:Long=0
) { init { require(listOf(gamesPlayed,wins,losses,draws,totalScore,bestScore,playTimeSeconds,coinsEarned).all{it>=0}) } }
@Serializable data class PlayerAchievement(val achievementId:String,val title:String,val description:String,val unlockedAtMillis:Long,val progress:Long=1) {
 init { require(achievementId.isNotBlank()&&title.isNotBlank()&&description.isNotBlank()&&unlockedAtMillis>=0L&&progress>=0L) }
}
@Serializable data class PlayerGameSession(val sessionId:String,val startedAtMillis:Long,val endedAtMillis:Long,val score:Long,val result:String) {
 init { require(sessionId.isNotBlank()&&startedAtMillis>=0L&&endedAtMillis>=startedAtMillis&&score>=0L&&result in setOf("win","loss","draw","quit")) }
}
@Serializable data class PlayerIdentityProfile(
 val playerId:String,val playerName:String,val avatarUri:String?=null,val createdAtMillis:Long,
 val settings:PlayerAccountSettings=PlayerAccountSettings(),val statistics:PlayerGameStatistics=PlayerGameStatistics(),
 val achievements:List<PlayerAchievement> = emptyList(),val history:List<PlayerGameSession> = emptyList(),
 val revision:Long=0L,val updatedAtMillis:Long=createdAtMillis
) {
 init { require(playerId.isNotBlank()&&playerName.isNotBlank()&&playerName.length<=24&&createdAtMillis>=0L&&revision>=0L&&updatedAtMillis>=createdAtMillis&&achievements.map{it.achievementId}.distinct().size==achievements.size&&history.map{it.sessionId}.distinct().size==history.size) }
}
@Serializable data class PlayerGameNotification(
 val notificationId:String,val playerId:String,val category:PlayerNotificationCategory,val title:String,val body:String,
 val createdAtMillis:Long,val scheduledAtMillis:Long?=null,val read:Boolean=false,val delivered:Boolean=false
) {
 init { require(notificationId.isNotBlank()&&playerId.isNotBlank()&&title.isNotBlank()&&body.isNotBlank()&&createdAtMillis>=0L&&(scheduledAtMillis==null||scheduledAtMillis>=createdAtMillis)) }
}
@Serializable enum class PlayerNotificationCategory { IN_GAME, EVENT, REWARD, FRIEND, REMINDER }
@Serializable data class PlayerAccountSnapshot(
 val credentials:List<PlayerAccountCredential> = emptyList(),val profiles:List<PlayerIdentityProfile> = emptyList(),
 val notifications:List<PlayerGameNotification> = emptyList(),val activePlayerId:String?=null,val nextId:Long=1L
) {
 init { require(credentials.map{it.playerId}.distinct().size==credentials.size&&credentials.map{it.email.lowercase()}.distinct().size==credentials.size&&profiles.map{it.playerId}.distinct().size==profiles.size&&nextId>0L&&(activePlayerId==null||credentials.any{it.playerId==activePlayerId})) }
}
enum class CloudConflictPolicy { PREFER_NEWER, PREFER_CLOUD, PREFER_LOCAL }
enum class PlayerSyncStatus { UP_TO_DATE, UPLOADED, DOWNLOADED, MERGED }
data class PlayerSyncResult(val status:PlayerSyncStatus,val profile:PlayerIdentityProfile,val conflictsResolved:Int)
interface PlayerAccountCloudStore {
 fun download(playerId:String):PlayerIdentityProfile?
 fun upload(profile:PlayerIdentityProfile,expectedRemoteRevision:Long?):PlayerIdentityProfile
}

/**
 * Local account and player-data domain. The host persists snapshot() and supplies a cloud store
 * backed by its authenticated HTTPS service. Passwords are salted PBKDF2 hashes, never plaintext.
 */
class PlayerAccountRuntime(initial:PlayerAccountSnapshot=PlayerAccountSnapshot()) {
 private val credentials=initial.credentials.associateBy{it.playerId}.toMutableMap()
 private val profiles=initial.profiles.associateBy{it.playerId}.toMutableMap()
 private val notifications=initial.notifications.toMutableList()
 private var activePlayerId:String?=initial.activePlayerId
 private var nextId=initial.nextId
 private val random=SecureRandom()
 private fun id(prefix:String)="$prefix-${nextId++}"
 private fun active():PlayerIdentityProfile=profiles[activePlayerId]?:error("No player is signed in.")
 @Synchronized fun snapshot()=PlayerAccountSnapshot(credentials.values.toList(),profiles.values.toList(),notifications.toList(),activePlayerId,nextId)
 @Synchronized fun currentProfile():PlayerIdentityProfile?=activePlayerId?.let{profiles[it]}

 @Synchronized fun exportPersonalData(playerId:String):Map<String,String> {
  val profile=profiles[playerId]?:return emptyMap()
  val playerNotifications=notifications.filter{it.playerId==playerId}
  return mapOf("profile.json" to Json.encodeToString(profile),"notifications.json" to Json.encodeToString(playerNotifications))
 }
 @Synchronized fun deletePersonalData(playerId:String):Long {
  val profileRemoved=profiles.remove(playerId)!=null
  val credentialRemoved=credentials.remove(playerId)!=null
  val before=notifications.size
  notifications.removeAll{it.playerId==playerId}
  if(activePlayerId==playerId) activePlayerId=null
  return (if(profileRemoved) 1L else 0L)+(if(credentialRemoved) 1L else 0L)+(before-notifications.size).toLong()
 }
 @Synchronized fun createAccount(email:String,password:CharArray,playerName:String,nowMillis:Long):PlayerIdentityProfile {
  require(nowMillis>=0L&&email.matches(Regex("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$"))&&playerName.isNotBlank()&&playerName.length<=24)
  val normalized=email.trim().lowercase()
  require(credentials.values.none{it.email==normalized}){"An account with this email already exists."}
  validatePassword(password)
  val playerId=id("player");val salt=ByteArray(16).also(random::nextBytes)
  val hash=derive(password,salt,210_000)
  val credential=PlayerAccountCredential(playerId,normalized,salt.toHex(),hash.toHex())
  val profile=PlayerIdentityProfile(playerId,playerName.trim(),createdAtMillis=nowMillis)
  credentials[playerId]=credential;profiles[playerId]=profile;activePlayerId=playerId
  return profile
 }
 @Synchronized fun signIn(email:String,password:CharArray):PlayerIdentityProfile {
  val normalized=email.trim().lowercase()
  val credential=credentials.values.firstOrNull{it.email==normalized}?:error("Invalid email or password.")
  val actual=derive(password,credential.saltHex.hexBytes(),credential.iterations)
  if(!MessageDigest.isEqual(actual,credential.passwordHashHex.hexBytes()))error("Invalid email or password.")
  activePlayerId=credential.playerId
  return profiles[credential.playerId]?:error("Player profile is missing.")
 }
 @Synchronized fun signOut(){activePlayerId=null}
 @Synchronized fun updateIdentity(playerName:String=active().playerName,avatarUri:String?=active().avatarUri,nowMillis:Long):PlayerIdentityProfile {
  require(nowMillis>=active().updatedAtMillis&&playerName.isNotBlank()&&playerName.length<=24)
  return updateProfile{it.copy(playerName=playerName.trim(),avatarUri=avatarUri,revision=it.revision+1,updatedAtMillis=nowMillis)}
 }
 @Synchronized fun updateSettings(settings:PlayerAccountSettings,nowMillis:Long):PlayerIdentityProfile {
  require(nowMillis>=active().updatedAtMillis)
  return updateProfile{it.copy(settings=settings,revision=it.revision+1,updatedAtMillis=nowMillis)}
 }
 @Synchronized fun recordSession(session:PlayerGameSession):PlayerIdentityProfile {
  val p=active();require(p.history.none{it.sessionId==session.sessionId})
  val stats=p.statistics
  val updated=stats.copy(gamesPlayed=stats.gamesPlayed+1,wins=stats.wins+if(session.result=="win")1 else 0,
   losses=stats.losses+if(session.result=="loss")1 else 0,draws=stats.draws+if(session.result=="draw")1 else 0,
   totalScore=stats.totalScore+session.score,bestScore=maxOf(stats.bestScore,session.score),
   playTimeSeconds=stats.playTimeSeconds+(session.endedAtMillis-session.startedAtMillis)/1000)
  return updateProfile{it.copy(statistics=updated,history=(it.history+session).takeLast(500),revision=it.revision+1,updatedAtMillis=session.endedAtMillis)}
 }
 @Synchronized fun addCoins(amount:Long,nowMillis:Long):PlayerIdentityProfile {
  require(amount>=0L&&nowMillis>=active().updatedAtMillis)
  return updateProfile{it.copy(statistics=it.statistics.copy(coinsEarned=it.statistics.coinsEarned+amount),revision=it.revision+1,updatedAtMillis=nowMillis)}
 }
 @Synchronized fun unlockAchievement(achievementId:String,title:String,description:String,nowMillis:Long):PlayerIdentityProfile {
  val p=active();require(nowMillis>=p.updatedAtMillis)
  if(p.achievements.any{it.achievementId==achievementId})return p
  require(achievementId.isNotBlank()&&title.isNotBlank()&&description.isNotBlank())
  return updateProfile{it.copy(achievements=it.achievements+PlayerAchievement(achievementId,title,description,nowMillis),revision=it.revision+1,updatedAtMillis=nowMillis)}
 }
 @Synchronized fun notify(category:PlayerNotificationCategory,title:String,body:String,nowMillis:Long,scheduledAtMillis:Long?=null):PlayerGameNotification {
  val p=active();require(nowMillis>=0L&&title.isNotBlank()&&body.isNotBlank()&&(scheduledAtMillis==null||scheduledAtMillis>=nowMillis))
  val enabled=when(category){PlayerNotificationCategory.IN_GAME->true;PlayerNotificationCategory.EVENT->p.settings.pushEnabled&&p.settings.eventNotifications;PlayerNotificationCategory.REWARD->p.settings.pushEnabled&&p.settings.rewardNotifications;PlayerNotificationCategory.FRIEND->p.settings.pushEnabled&&p.settings.friendNotifications;PlayerNotificationCategory.REMINDER->p.settings.pushEnabled&&p.settings.reminderNotifications}
  require(enabled){"This notification category is disabled in player settings."}
  return PlayerGameNotification(id("notification"),p.playerId,category,title,body,nowMillis,scheduledAtMillis).also(notifications::add)
 }
 @Synchronized fun pendingNotifications(nowMillis:Long):List<PlayerGameNotification> {
  require(nowMillis>=0L);return notifications.filter{it.playerId==activePlayerId&&!it.read&&!it.delivered&&(it.scheduledAtMillis==null||it.scheduledAtMillis<=nowMillis)}
 }
 @Synchronized fun markNotificationDelivered(notificationId:String):Boolean=updateNotification(notificationId){it.copy(delivered=true)}
 @Synchronized fun markNotificationRead(notificationId:String):Boolean=updateNotification(notificationId){it.copy(read=true)}
 @Synchronized fun restoreProgress(profile:PlayerIdentityProfile):PlayerIdentityProfile {
  require(profile.playerId==active().playerId)
  return updateProfile{mergeProfiles(it,profile,CloudConflictPolicy.PREFER_CLOUD)}
 }
 @Synchronized fun sync(cloud:PlayerAccountCloudStore,policy:CloudConflictPolicy=CloudConflictPolicy.PREFER_NEWER):PlayerSyncResult {
  val local=active();val remote=cloud.download(local.playerId)
  if(remote==null) {
   val uploaded=cloud.upload(local,null);profiles[local.playerId]=uploaded
   return PlayerSyncResult(PlayerSyncStatus.UPLOADED,uploaded,0)
  }
  require(remote.playerId==local.playerId){"Cloud returned a different player identity."}
  if(remote.revision==local.revision&&remote==local)return PlayerSyncResult(PlayerSyncStatus.UP_TO_DATE,local,0)
  val merged=mergeProfiles(local,remote,policy)
  val uploaded=cloud.upload(merged,remote.revision)
  profiles[local.playerId]=uploaded
  val status=when {local==remote->PlayerSyncStatus.UP_TO_DATE;merged==remote->PlayerSyncStatus.DOWNLOADED;else->PlayerSyncStatus.MERGED}
  return PlayerSyncResult(status,uploaded,if(local!=remote)1 else 0)
 }
 private fun updateProfile(transform:(PlayerIdentityProfile)->PlayerIdentityProfile):PlayerIdentityProfile {
  val updated=transform(active());profiles[updated.playerId]=updated;return updated
 }
 private fun updateNotification(id:String,transform:(PlayerGameNotification)->PlayerGameNotification):Boolean {
  val index=notifications.indexOfFirst{it.notificationId==id&&it.playerId==activePlayerId};if(index<0)return false
  notifications[index]=transform(notifications[index]);return true
 }
 private fun validatePassword(password:CharArray) { require(password.size>=10&&password.size<=256){"Password must contain at least 10 characters."} }
 private fun derive(password:CharArray,salt:ByteArray,iterations:Int):ByteArray {
  val spec=PBEKeySpec(password,salt,iterations,256)
  return try{SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded}finally{spec.clearPassword()}
 }
 private fun ByteArray.toHex()=joinToString(""){"%02x".format(it)}
 private fun String.hexBytes():ByteArray { require(length%2==0);return chunked(2).map{it.toInt(16).toByte()}.toByteArray() }
 companion object {
  fun mergeProfiles(local:PlayerIdentityProfile,cloud:PlayerIdentityProfile,policy:CloudConflictPolicy):PlayerIdentityProfile {
   require(local.playerId==cloud.playerId)
   val winner=when(policy){CloudConflictPolicy.PREFER_LOCAL->local;CloudConflictPolicy.PREFER_CLOUD->cloud;CloudConflictPolicy.PREFER_NEWER->if(local.updatedAtMillis>=cloud.updatedAtMillis)local else cloud}
   val sessions=(local.history+cloud.history).distinctBy{it.sessionId}.sortedBy{it.endedAtMillis}.takeLast(500)
   val achievements=(local.achievements+cloud.achievements).groupBy{it.achievementId}.values.map{it.minBy{a->a.unlockedAtMillis}}.sortedBy{it.unlockedAtMillis}
   val stats=PlayerGameStatistics(
    gamesPlayed=maxOf(local.statistics.gamesPlayed,cloud.statistics.gamesPlayed),wins=maxOf(local.statistics.wins,cloud.statistics.wins),
    losses=maxOf(local.statistics.losses,cloud.statistics.losses),draws=maxOf(local.statistics.draws,cloud.statistics.draws),
    totalScore=maxOf(local.statistics.totalScore,cloud.statistics.totalScore),bestScore=maxOf(local.statistics.bestScore,cloud.statistics.bestScore),
    playTimeSeconds=maxOf(local.statistics.playTimeSeconds,cloud.statistics.playTimeSeconds),coinsEarned=maxOf(local.statistics.coinsEarned,cloud.statistics.coinsEarned))
   return winner.copy(statistics=stats,history=sessions,achievements=achievements,revision=maxOf(local.revision,cloud.revision)+1,updatedAtMillis=maxOf(local.updatedAtMillis,cloud.updatedAtMillis))
  }
  fun encode(snapshot:PlayerAccountSnapshot)=Json.encodeToString(snapshot)
  fun decode(value:String)=Json.decodeFromString<PlayerAccountSnapshot>(value)
 }
}
