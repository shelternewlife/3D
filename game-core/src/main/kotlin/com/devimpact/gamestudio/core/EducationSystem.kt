package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable enum class EducationInstitutionType { SCHOOL, UNIVERSITY }
@Serializable data class EducationInstitution(val id:String,val name:String,val type:EducationInstitutionType,val sceneObjectId:String,
 val minimumAge:Float,val maximumAge:Float,val classrooms:Set<String>,val capacity:Int,val classroomObjects:Map<String,String> = emptyMap()) {
 init { require(id.isNotBlank() && name.isNotBlank() && sceneObjectId.isNotBlank()); require(minimumAge.isFinite() && maximumAge.isFinite() && minimumAge>=0f && maximumAge>minimumAge); require(classrooms.isNotEmpty() && classrooms.all{it.isNotBlank()}); require(capacity in 1..10000); require(classroomObjects.keys.all{it in classrooms}) }
}
@Serializable data class EducationTeacher(val characterId:String,val qualifications:Set<String>,val institutionId:String) {
 init { require(characterId.isNotBlank() && institutionId.isNotBlank() && qualifications.isNotEmpty()) }
}
@Serializable data class EducationStudent(val characterId:String,val institutionId:String,val enrolledAtGameDay:Long,val completedCredits:Float=0f,val learningBySubject:Map<String,Float> = emptyMap()) {
 init { require(characterId.isNotBlank() && institutionId.isNotBlank() && enrolledAtGameDay>=0L); require(completedCredits.isFinite() && completedCredits>=0f); require(learningBySubject.values.all{it.isFinite() && it in 0f..100f}) }
}
@Serializable data class EducationLesson(val id:String,val institutionId:String,val title:String,val subject:String,val classroomId:String,val teacherId:String,
 val day:WorkDay,val startHour:Float,val endHour:Float,val credits:Float=1f,val learningRatePerHour:Float=12f,val requiredQualifications:Set<String> = emptySet()) {
 init { require(id.isNotBlank() && institutionId.isNotBlank() && title.isNotBlank() && subject.isNotBlank() && classroomId.isNotBlank() && teacherId.isNotBlank()); require(startHour.isFinite() && startHour in 0f..23.99f && endHour.isFinite() && endHour in 0.01f..24f && endHour>startHour); require(credits.isFinite() && credits>0f && learningRatePerHour.isFinite() && learningRatePerHour>0f) }
 fun isInSession(currentDay:WorkDay,hour:Float)=day==currentDay && hour>=startHour && hour<endHour
}
@Serializable data class EducationAttendance(val lessonId:String,val characterId:String,val attendedSeconds:Float=0f,val completed:Boolean=false,val score:Float?=null) {
 init { require(lessonId.isNotBlank() && characterId.isNotBlank() && attendedSeconds.isFinite() && attendedSeconds>=0f); require(score==null || score.isFinite() && score in 0f..100f) }
}
@Serializable data class EducationSnapshot(val institutions:List<EducationInstitution> = emptyList(),val teachers:List<EducationTeacher> = emptyList(),val students:List<EducationStudent> = emptyList(),val lessons:List<EducationLesson> = emptyList(),val attendance:List<EducationAttendance> = emptyList()) {
 init { require(institutions.map{it.id}.distinct().size==institutions.size); require(teachers.map{it.characterId}.distinct().size==teachers.size); require(students.map{it.characterId}.distinct().size==students.size); require(lessons.map{it.id}.distinct().size==lessons.size) }
}
@Serializable data class EducationEvent(val type:String,val characterId:String,val institutionId:String,val lessonId:String?=null,val detail:String)
data class EducationUpdate(val snapshot:EducationSnapshot,val events:List<EducationEvent>)

/** School and university runtime with real scene campuses/classrooms, admission, teachers, lessons, attendance, learning and assessments. */
class EducationSystem(initial:EducationSnapshot=EducationSnapshot()) {
 private val institutions=linkedMapOf<String,EducationInstitution>().apply{initial.institutions.forEach{put(it.id,it)}}
 private val teachers=linkedMapOf<String,EducationTeacher>().apply{initial.teachers.forEach{put(it.characterId,it)}}
 private val students=linkedMapOf<String,EducationStudent>().apply{initial.students.forEach{put(it.characterId,it)}}
 private val lessons=linkedMapOf<String,EducationLesson>().apply{initial.lessons.forEach{put(it.id,it)}}
 private val attendance=linkedMapOf<Pair<String,String>,EducationAttendance>().apply{initial.attendance.forEach{put(it.lessonId to it.characterId,it)}}
 fun snapshot()=EducationSnapshot(institutions.values.toList(),teachers.values.toList(),students.values.toList(),lessons.values.toList(),attendance.values.toList())
 fun institution(id:String)=institutions[id]
 fun student(id:String)=students[id]
 fun teacher(id:String)=teachers[id]
 fun lessons(institutionId:String)=lessons.values.filter{it.institutionId==institutionId}
 fun createInstitution(scene:GameObjectScene,id:String,name:String,type:EducationInstitutionType,position:Float3,classrooms:Set<String>,capacity:Int=500,
  minimumAge:Float=if(type==EducationInstitutionType.SCHOOL)5f else 17f,maximumAge:Float=if(type==EducationInstitutionType.SCHOOL)18f else 120f):EducationInstitution {
  require(id !in institutions && classrooms.isNotEmpty())
  val building=scene.create(GameObjectType.EMPTY_PARENT,name); scene.setTransform(building.id,ObjectTransform(position))
  val roomObjects=linkedMapOf<String,String>()
  classrooms.forEachIndexed{index,roomName->
   val room=scene.create(GameObjectType.EMPTY_PARENT,roomName,building.id)
   scene.setTransform(room.id,ObjectTransform(Float3((index%4)*5f,0f,(index/4)*5f)))
   roomObjects[roomName]=room.id
  }
  return EducationInstitution(id,name,type,building.id,minimumAge,maximumAge,classrooms,capacity,roomObjects).also{institutions[id]=it}
 }
 fun registerTeacher(scene:GameObjectScene,life:CharacterLifeState,institutionId:String,qualifications:Set<String>):EducationTeacher {
  requireCharacter(scene,life.characterId); require(life.ageYears>=18f){"Teachers must be adults."}
  require(institutionId in institutions && qualifications.isNotEmpty() && qualifications.all{it.isNotBlank()})
  require(life.characterId !in teachers && life.characterId !in students)
  return EducationTeacher(life.characterId,qualifications,institutionId).also{teachers[life.characterId]=it}
 }
 fun enroll(scene:GameObjectScene,life:CharacterLifeState,institutionId:String,gameDay:Long):EducationStudent {
  requireCharacter(scene,life.characterId); val school=institutions[institutionId]?:error("Institution does not exist.")
  require(life.ageYears in school.minimumAge..school.maximumAge); require(life.characterId !in students && life.characterId !in teachers)
  require(students.values.count{it.institutionId==institutionId}<school.capacity)
  return EducationStudent(life.characterId,institutionId,gameDay).also{students[life.characterId]=it}
 }
 fun defineLesson(lesson:EducationLesson):EducationLesson {
  val school=institutions[lesson.institutionId]?:error("Institution does not exist.")
  require(lesson.id !in lessons && lesson.classroomId in school.classrooms)
  val teacher=teachers[lesson.teacherId]?:error("Teacher is not registered.")
  require(teacher.institutionId==lesson.institutionId && teacher.qualifications.containsAll(lesson.requiredQualifications))
  require(lessons.values.none{it.teacherId==lesson.teacherId && it.day==lesson.day && it.startHour<lesson.endHour && lesson.startHour<it.endHour}){"Teacher timetable conflict."}
  lessons[lesson.id]=lesson; return lesson
 }
 fun advance(scene:GameObjectScene,day:WorkDay,hour:Float,deltaSeconds:Float,attendanceRadius:Float=8f):EducationUpdate {
  require(hour.isFinite() && hour in 0f..24f && deltaSeconds.isFinite() && deltaSeconds in 0f..60f && attendanceRadius.isFinite() && attendanceRadius>0f)
  val events=mutableListOf<EducationEvent>()
  lessons.values.filter{it.isInSession(day,hour)}.forEach{lesson->
   val school=institutions.getValue(lesson.institutionId); val roomId=school.classroomObjects[lesson.classroomId]?:school.sceneObjectId
   if(!near(scene,lesson.teacherId,roomId,attendanceRadius)) events+=EducationEvent("TEACHER_ABSENT",lesson.teacherId,school.id,lesson.id,"Lesson paused: teacher absent from classroom.")
   else students.values.filter{it.institutionId==school.id}.forEach studentLoop@{student->
    if(!near(scene,student.characterId,roomId,attendanceRadius))return@studentLoop
    val key=lesson.id to student.characterId; val old=attendance[key]?:EducationAttendance(lesson.id,student.characterId)
    attendance[key]=old.copy(attendedSeconds=old.attendedSeconds+deltaSeconds)
    val prior=student.learningBySubject[lesson.subject]?:0f
    students[student.characterId]=student.copy(learningBySubject=student.learningBySubject+(lesson.subject to (prior+lesson.learningRatePerHour*deltaSeconds/3600f).coerceIn(0f,100f)))
    if(old.attendedSeconds==0f && deltaSeconds>0f)events+=EducationEvent("LESSON_ATTENDED",student.characterId,school.id,lesson.id,"Attending "+lesson.title+".")
   }
  }
  return EducationUpdate(snapshot(),events)
 }
 fun assess(lessonId:String,studentId:String,score:Float):EducationUpdate {
  require(score.isFinite() && score in 0f..100f); val lesson=lessons[lessonId]?:error("Lesson does not exist.")
  val pupil=students[studentId]?:error("Student is not enrolled."); require(pupil.institutionId==lesson.institutionId)
  val old=attendance[lessonId to studentId]?:error("No attendance record.")
  require(old.attendedSeconds>=(lesson.endHour-lesson.startHour)*1800f){"Student must attend at least half the lesson."}
  attendance[lessonId to studentId]=old.copy(completed=score>=50f,score=score)
  students[studentId]=pupil.copy(completedCredits=pupil.completedCredits+if(score>=50f)lesson.credits else 0f)
  return EducationUpdate(snapshot(),listOf(EducationEvent("ASSESSMENT_RECORDED",studentId,lesson.institutionId,lessonId,"Assessment recorded; passed="+(score>=50f))))
 }
 fun withdraw(characterId:String)=students.remove(characterId)
 private fun near(scene:GameObjectScene,characterId:String,objectId:String,radius:Float):Boolean {
  val character=scene.find(characterId)?:return false; val target=scene.find(objectId)?:return false
  return character.active && target.active && distanceSquared(character.transform.position,target.transform.position)<=radius*radius
 }
}
