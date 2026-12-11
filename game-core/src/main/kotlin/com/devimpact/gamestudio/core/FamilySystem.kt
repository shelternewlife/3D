package com.devimpact.gamestudio.core
import kotlinx.serialization.Serializable
@Serializable data class FamilyMember(val characterId:String,val role:String,val joinedAtGameDay:Long,val isGuardian:Boolean=false,val isDependent:Boolean=false) { init { require(characterId.isNotBlank()&&role.isNotBlank()&&joinedAtGameDay>=0L) } }
@Serializable data class FamilyHousehold(val id:String,val name:String,val members:List<FamilyMember>,val sharedResources:Float=0f,val familyCohesion:Float=50f,val developmentScore:Float=0f,val completedCareTasks:Int=0) {
 init { require(id.isNotBlank()&&name.isNotBlank()&&members.isNotEmpty()&&members.map{it.characterId}.distinct().size==members.size); require(sharedResources.isFinite()&&sharedResources>=0f&&familyCohesion.isFinite()&&familyCohesion in 0f..100f&&developmentScore.isFinite()&&developmentScore>=0f&&completedCareTasks>=0) }
}
@Serializable enum class FamilyResponsibilityType { FEED_CHILD,SUPERVISE,EDUCATE,HEALTH_CARE,HOUSEHOLD_WORK,FINANCIAL_SUPPORT,EMOTIONAL_SUPPORT }
@Serializable data class FamilyResponsibility(val id:String,val householdId:String,val assignedTo:String,val beneficiaryId:String?,val type:FamilyResponsibilityType,val dueGameDay:Long,val requiredSeconds:Float,val progressSeconds:Float=0f,val completed:Boolean=false) {
 init { require(listOf(id,householdId,assignedTo).all{it.isNotBlank()}&&(beneficiaryId==null||beneficiaryId.isNotBlank())); require(dueGameDay>=0L&&requiredSeconds.isFinite()&&requiredSeconds>0f&&progressSeconds.isFinite()&&progressSeconds>=0f&&(!completed||progressSeconds>=requiredSeconds)) }
}
@Serializable data class ChildDevelopment(val childId:String,val householdId:String,val careQuality:Float=50f,val learningProgress:Float=0f,val socialDevelopment:Float=0f,val healthCareCount:Int=0,val elapsedCareSeconds:Float=0f) {
 init { require(childId.isNotBlank()&&householdId.isNotBlank()&&listOf(careQuality,learningProgress,socialDevelopment).all{it.isFinite()&&it in 0f..100f}&&healthCareCount>=0&&elapsedCareSeconds.isFinite()&&elapsedCareSeconds>=0f) }
}
@Serializable data class FamilySnapshot(val households:List<FamilyHousehold> = emptyList(),val responsibilities:List<FamilyResponsibility> = emptyList(),val childDevelopment:List<ChildDevelopment> = emptyList()) {
 init { require(households.map{it.id}.distinct().size==households.size&&responsibilities.map{it.id}.distinct().size==responsibilities.size&&childDevelopment.map{it.childId}.distinct().size==childDevelopment.size) }
}
@Serializable data class FamilyEvent(val type:String,val householdId:String,val characterId:String,val detail:String)
data class FamilyUpdate(val snapshot:FamilySnapshot,val events:List<FamilyEvent>)
/** Household, kinship, guardianship, family duties and child development with scene-proximity validation. */
class FamilySystem(initial:FamilySnapshot=FamilySnapshot()) {
 private val homes=linkedMapOf<String,FamilyHousehold>().apply{initial.households.forEach{put(it.id,it)}}
 private val duties=linkedMapOf<String,FamilyResponsibility>().apply{initial.responsibilities.forEach{put(it.id,it)}}
 private val children=linkedMapOf<String,ChildDevelopment>().apply{initial.childDevelopment.forEach{put(it.childId,it)}}
 fun snapshot()=FamilySnapshot(homes.values.toList(),duties.values.toList(),children.values.toList())
 fun household(id:String)=homes[id]
 fun householdOf(characterId:String)=homes.values.firstOrNull{h->h.members.any{it.characterId==characterId}}
 fun responsibilitiesFor(characterId:String)=duties.values.filter{it.assignedTo==characterId||it.beneficiaryId==characterId}
 fun developmentOf(childId:String)=children[childId]
 fun createHousehold(scene:GameObjectScene,id:String,name:String,founder:CharacterLifeState,gameDay:Long):FamilyHousehold {
  require(id !in homes&&gameDay>=0L&&founder.ageYears>=18f){"Adult founder required."}; requireCharacter(scene,founder.characterId); require(householdOf(founder.characterId)==null)
  return FamilyHousehold(id,name,listOf(FamilyMember(founder.characterId,"FOUNDER",gameDay,isGuardian=true))).also{homes[id]=it}
 }
 fun addAdultPartner(scene:GameObjectScene,social:SocialRelationshipSystem,romance:SocialFamilyLifecycleSystem,householdId:String,partner:CharacterLifeState,mutualConsent:Boolean,gameDay:Long):FamilyUpdate {
  val home=homes[householdId]?:error("Household missing."); require(partner.ageYears>=18f&&mutualConsent&&gameDay>=0L); requireCharacter(scene,partner.characterId); require(householdOf(partner.characterId)==null)
  val founder=home.members.first{it.isGuardian}; val bond=romance.romanticBond(founder.characterId,partner.characterId)
  require(bond?.status==RomanticStatus.MARRIED||bond?.status==RomanticStatus.ENGAGED){"Mutual engaged/married relationship required."}
  social.setFamilyRelation(scene,founder.characterId,partner.characterId,FamilyRelation.SPOUSE)
  homes[householdId]=home.copy(members=home.members+FamilyMember(partner.characterId,"SPOUSE",gameDay,isGuardian=true))
  return FamilyUpdate(snapshot(),listOf(FamilyEvent("FAMILY_MEMBER_ADDED",householdId,partner.characterId,"Spouse joined household.")))
 }
 fun addChild(scene:GameObjectScene,social:SocialRelationshipSystem,householdId:String,child:CharacterLifeState,parentIds:Set<String>,gameDay:Long,adopted:Boolean=false):FamilyUpdate {
  val home=homes[householdId]?:error("Household missing."); requireCharacter(scene,child.characterId); require(child.ageYears<18f&&gameDay>=0L)
  require(householdOf(child.characterId)==null&&parentIds.isNotEmpty()&&parentIds.all{p->home.members.any{it.characterId==p&&it.isGuardian}})
  parentIds.forEach{social.setFamilyRelation(scene,it,child.characterId,FamilyRelation.PARENT)}
  homes[householdId]=home.copy(members=home.members+FamilyMember(child.characterId,if(adopted)"ADOPTED_CHILD" else "CHILD",gameDay,isDependent=true))
  children[child.characterId]=ChildDevelopment(child.characterId,householdId)
  return FamilyUpdate(snapshot(),listOf(FamilyEvent(if(adopted)"CHILD_ADOPTED" else "CHILD_JOINED",householdId,child.characterId,"Child added with guardian and kinship records.")))
 }
 fun assignResponsibility(householdId:String,id:String,assignedTo:String,beneficiaryId:String?,type:FamilyResponsibilityType,dueGameDay:Long,requiredSeconds:Float):FamilyResponsibility {
  val home=homes[householdId]?:error("Household missing."); require(id !in duties&&home.members.any{it.characterId==assignedTo&&!it.isDependent})
  require(beneficiaryId==null||home.members.any{it.characterId==beneficiaryId})
  val care=type in setOf(FamilyResponsibilityType.FEED_CHILD,FamilyResponsibilityType.SUPERVISE,FamilyResponsibilityType.EDUCATE,FamilyResponsibilityType.HEALTH_CARE)
  require(!care||(beneficiaryId!=null&&home.members.any{it.characterId==beneficiaryId&&it.isDependent}))
  return FamilyResponsibility(id,householdId,assignedTo,beneficiaryId,type,dueGameDay,requiredSeconds).also{duties[id]=it}
 }
 fun advance(scene:GameObjectScene,gameDay:Long,deltaSeconds:Float,careRadius:Float=4f):FamilyUpdate {
  require(gameDay>=0L&&deltaSeconds.isFinite()&&deltaSeconds in 0f..60f&&careRadius.isFinite()&&careRadius>0f); val events=mutableListOf<FamilyEvent>()
  duties.values.filter{!it.completed&&gameDay<=it.dueGameDay}.toList().forEach{task->
   val adult=scene.find(task.assignedTo); val child=task.beneficiaryId?.let{scene.find(it)}
   val nearby=adult?.active==true&&adult.type==GameObjectType.CHARACTER&&(task.beneficiaryId==null||(child?.active==true&&dist2(adult.transform.position,child.transform.position)<=careRadius*careRadius))
   if(!nearby||deltaSeconds<=0f)return@forEach
   val progress=(task.progressSeconds+deltaSeconds).coerceAtMost(task.requiredSeconds); val next=task.copy(progressSeconds=progress,completed=progress>=task.requiredSeconds); duties[task.id]=next
   if(next.completed) {
    val home=homes.getValue(task.householdId); val care=task.type in setOf(FamilyResponsibilityType.FEED_CHILD,FamilyResponsibilityType.SUPERVISE,FamilyResponsibilityType.EDUCATE,FamilyResponsibilityType.HEALTH_CARE)
    if(care&&task.beneficiaryId!=null) { val old=children.getValue(task.beneficiaryId); val gain=12f
     children[task.beneficiaryId]=old.copy(careQuality=(old.careQuality+gain).coerceAtMost(100f),learningProgress=(old.learningProgress+if(task.type==FamilyResponsibilityType.EDUCATE)gain*1.5f else 0f).coerceAtMost(100f),socialDevelopment=(old.socialDevelopment+if(task.type==FamilyResponsibilityType.SUPERVISE)gain else 0f).coerceAtMost(100f),healthCareCount=old.healthCareCount+if(task.type==FamilyResponsibilityType.HEALTH_CARE)1 else 0,elapsedCareSeconds=old.elapsedCareSeconds+task.requiredSeconds)
    }
    homes[home.id]=home.copy(completedCareTasks=home.completedCareTasks+1,familyCohesion=(home.familyCohesion+1f).coerceAtMost(100f),developmentScore=home.developmentScore+if(care)1f else 0.25f)
    events+=FamilyEvent("RESPONSIBILITY_COMPLETED",task.householdId,task.assignedTo,"Completed "+task.type)
   }
  }
  duties.values.filter{!it.completed&&gameDay>it.dueGameDay}.forEach{events+=FamilyEvent("RESPONSIBILITY_OVERDUE",it.householdId,it.assignedTo,"Overdue "+it.type)}
  return FamilyUpdate(snapshot(),events)
 }
 fun recordFamilyInteraction(scene:GameObjectScene,social:SocialRelationshipSystem,householdId:String,firstId:String,secondId:String,interaction:SocialInteraction):FamilyUpdate {
  val home=homes[householdId]?:error("Household missing."); require(home.members.any{it.characterId==firstId}&&home.members.any{it.characterId==secondId})
  val result=social.interact(scene,firstId,secondId,interaction); val delta=(interaction.friendshipDelta+interaction.trustDelta)/200f
  homes[householdId]=home.copy(familyCohesion=(home.familyCohesion+delta).coerceIn(0f,100f))
  return FamilyUpdate(snapshot(),result.events.map{FamilyEvent(it.type,householdId,firstId,it.detail)})
 }
 private fun requireCharacter(scene:GameObjectScene,id:String){val obj=scene.find(id)?:error("Character missing.");require(obj.active&&obj.type==GameObjectType.CHARACTER&&obj.character!=null)}
 private fun dist2(a:Float3,b:Float3):Float{val x=a.x-b.x;val y=a.y-b.y;val z=a.z-b.z;return x*x+y*y+z*z}
}