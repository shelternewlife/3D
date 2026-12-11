package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
@Serializable enum class DailyActivity { WAKE_UP, BREAKFAST, SCHOOL, UNIVERSITY, WORK, LUNCH, SHOPPING, ENTERTAINMENT, DINNER, SLEEP }
@Serializable data class DailyLifeScheduleEntry(val activity:DailyActivity,val startHour:Float,val endHour:Float,val weekdays:Set<WorkDay> = WorkDay.values().toSet(),val targetId:String?=null) {
 init { require(startHour.isFinite() && startHour in 0f..23.99f && endHour.isFinite() && endHour in 0.01f..24f && endHour>startHour && weekdays.isNotEmpty()) }
}
@Serializable data class CharacterDailyLifeSchedule(val characterId:String,val entries:List<DailyLifeScheduleEntry>) {
 init { require(characterId.isNotBlank() && entries.isNotEmpty()); require(entries.sortedBy{it.startHour}.zipWithNext().all{it.first.endHour<=it.second.startHour}){"Daily schedule entries cannot overlap."} }
}
@Serializable data class DailyScheduleState(val characterId:String,val activeActivity:DailyActivity?=null,val completedActivities:Set<String> = emptySet(),val lastDay:WorkDay?=null,val lastHour:Float = -1f)
@Serializable data class DailyScheduleEvent(val characterId:String,val type:String,val activity:DailyActivity,val targetId:String?=null,val detail:String="")
data class DailyScheduleUpdate(val state:DailyScheduleState,val events:List<DailyScheduleEvent>)

/** Time-window scheduler for resident routines; emits reliable activity transitions for gameplay execution. */
class DailyLifeScheduleSystem {
 private val schedules=linkedMapOf<String,CharacterDailyLifeSchedule>(); private val states=linkedMapOf<String,DailyScheduleState>()
 fun register(schedule:CharacterDailyLifeSchedule):DailyScheduleState { require(schedule.characterId !in schedules); schedules[schedule.characterId]=schedule; return DailyScheduleState(schedule.characterId).also{states[schedule.characterId]=it} }
 fun setSchedule(schedule:CharacterDailyLifeSchedule):DailyScheduleState { schedules[schedule.characterId]=schedule; val old=states[schedule.characterId]?:DailyScheduleState(schedule.characterId); return old.copy(activeActivity=null).also{states[schedule.characterId]=it} }
 fun state(id:String)=states[id]
 fun schedule(id:String)=schedules[id]
 fun snapshot()=schedules.values.toList()
 fun advance(id:String,day:WorkDay,hour:Float):DailyScheduleUpdate {
  require(hour.isFinite() && hour in 0f..24f); val plan=schedules[id]?:error("Character has no daily schedule."); val old=states[id]?:DailyScheduleState(id)
  val entry=plan.entries.firstOrNull{day in it.weekdays && hour>=it.startHour && hour<it.endHour}; val activity=entry?.activity
  val events=mutableListOf<DailyScheduleEvent>()
  if(old.activeActivity!=activity) { old.activeActivity?.let{events+=DailyScheduleEvent(id,"ACTIVITY_ENDED",it,detail="Scheduled time window ended.")}; entry?.let{events+=DailyScheduleEvent(id,"ACTIVITY_STARTED",it.activity,it.targetId,"Scheduled activity started.")} }
  val completed=if(old.activeActivity!=null && old.activeActivity!=activity)old.completedActivities+(old.lastDay.toString()+":"+old.activeActivity.name) else old.completedActivities
  val next=DailyScheduleState(id,activity,completed,day,hour); states[id]=next; return DailyScheduleUpdate(next,events)
 }
 fun defaultFor(life:CharacterLifeState,job:EmploymentRecord?=null,education:EducationStudent?=null):CharacterDailyLifeSchedule {
  val entries=mutableListOf(DailyLifeScheduleEntry(DailyActivity.WAKE_UP,6.5f,7f),DailyLifeScheduleEntry(DailyActivity.BREAKFAST,7f,7.5f),
   DailyLifeScheduleEntry(DailyActivity.LUNCH,12f,12.75f),DailyLifeScheduleEntry(DailyActivity.SHOPPING,17f,17.75f),
   DailyLifeScheduleEntry(DailyActivity.ENTERTAINMENT,18f,20f),DailyLifeScheduleEntry(DailyActivity.DINNER,20f,20.5f),DailyLifeScheduleEntry(DailyActivity.SLEEP,22f,24f))
  fun addWithLunchBreak(activity:DailyActivity,start:Float,end:Float,days:Set<WorkDay>,target:String?) {
   if(start<12f) { val until=kotlin.math.min(end,12f); if(until>start)entries+=DailyLifeScheduleEntry(activity,start,until,days,target) }
   if(end>12.75f) { val from=kotlin.math.max(start,12.75f); if(end>from)entries+=DailyLifeScheduleEntry(activity,from,end,days,target) }
  }
  if(education!=null) {
   val activity=if(life.ageYears>=17f)DailyActivity.UNIVERSITY else DailyActivity.SCHOOL
   addWithLunchBreak(activity,8f,15f,setOf(WorkDay.MONDAY,WorkDay.TUESDAY,WorkDay.WEDNESDAY,WorkDay.THURSDAY,WorkDay.FRIDAY),education.institutionId)
  } else if(job!=null) addWithLunchBreak(DailyActivity.WORK,job.schedule.shiftStartHour,job.schedule.shiftEndHour,job.schedule.workDays,job.jobId)
  return CharacterDailyLifeSchedule(life.characterId,entries.sortedBy{it.startHour})
 }
}


/** Concrete handlers for routine events. Returned states must be written back to the owning character runtime. */
object DailyActivityExecutor {
    fun wakeUp(survival: SurvivalNeedsState): SurvivalNeedsUpdate =
        SurvivalNeedsSystem.setSleeping(survival, false)

    fun sleep(survival: SurvivalNeedsState): SurvivalNeedsUpdate =
        SurvivalNeedsSystem.setSleeping(survival, true)

    fun eat(food: FoodCommerceSystem, characterId: String, productId: String,
            quantity: Int, survival: SurvivalNeedsState): FoodActionResult =
        food.consume(characterId, productId, quantity, survival)

    fun shop(scene: GameObjectScene, food: FoodCommerceSystem, characterId: String,
             shopId: String, productId: String, quantity: Int): FoodActionResult =
        food.buy(scene, characterId, shopId, productId, quantity)

    fun clockIn(scene: GameObjectScene, employment: EmploymentSystem, characterId: String,
                day: WorkDay, hour: Float): EmploymentUpdate =
        employment.clockIn(scene, characterId, day, hour)

    fun clockOut(employment: EmploymentSystem, characterId: String): EmploymentUpdate =
        employment.clockOut(characterId)

    fun attendLessons(education: EducationSystem, scene: GameObjectScene, day: WorkDay,
                      hour: Float, deltaSeconds: Float): EducationUpdate =
        education.advance(scene, day, hour, deltaSeconds)

    fun entertainment(psychology: PsychologicalState): PsychologicalUpdate =
        PsychologicalStateSystem.applyStimulus(psychology,
            PsychologicalStimulus("LEISURE_ACTIVITY", happinessDelta = 7f, stressDelta = -5f,
                anxietyDelta = -3f, moraleDelta = 3f))
}
