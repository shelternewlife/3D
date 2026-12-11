package com.devimpact.gamestudio.core
import kotlinx.serialization.Serializable
@Serializable enum class AssessmentKind { QUIZ, EXAM, FINAL_EXAM, PRACTICAL }
@Serializable data class EducationAssessment(val id:String,val lessonId:String,val studentId:String,val kind:AssessmentKind,val passMark:Float=50f,val score:Float?=null,val attempted:Boolean=false,val gameDay:Long=0L) {
 init { require(listOf(id,lessonId,studentId).all{it.isNotBlank()}); require(passMark.isFinite()&&passMark in 0f..100f); require(score==null||score.isFinite()&&score in 0f..100f); require(gameDay>=0L); require(!attempted||score!=null) }
}
@Serializable data class EducationCertificate(val id:String,val studentId:String,val institutionId:String,val subject:String,val title:String,val issuedAtGameDay:Long,val credits:Float,val finalScore:Float,val assessmentIds:List<String>,val qualificationCode:String) {
 init { require(listOf(id,studentId,institutionId,subject,title,qualificationCode).all{it.isNotBlank()}); require(issuedAtGameDay>=0L&&credits.isFinite()&&credits>0f&&finalScore.isFinite()&&finalScore in 0f..100f&&assessmentIds.isNotEmpty()) }
}
@Serializable data class EducationProgressSnapshot(val assessments:List<EducationAssessment> = emptyList(),val certificates:List<EducationCertificate> = emptyList()) {
 init { require(assessments.map{it.id}.distinct().size==assessments.size&&certificates.map{it.id}.distinct().size==certificates.size) }
}
@Serializable data class EducationProgressEvent(val type:String,val characterId:String,val recordId:String,val detail:String)
data class EducationProgressUpdate(val snapshot:EducationProgressSnapshot,val events:List<EducationProgressEvent>)
/** Knowledge is acquired by EducationSystem lesson attendance; this system grades assessments and issues verifiable credentials. */
class EducationProgressSystem(initial:EducationProgressSnapshot=EducationProgressSnapshot()) {
 private val exams=linkedMapOf<String,EducationAssessment>().apply{initial.assessments.forEach{put(it.id,it)}}
 private val certificates=linkedMapOf<String,EducationCertificate>().apply{initial.certificates.forEach{put(it.id,it)}}
 fun snapshot()=EducationProgressSnapshot(exams.values.toList(),certificates.values.toList())
 fun certificatesFor(studentId:String)=certificates.values.filter{it.studentId==studentId}
 fun certificate(id:String)=certificates[id]
 fun scheduleAssessment(education:EducationSystem,id:String,lessonId:String,studentId:String,kind:AssessmentKind,gameDay:Long,passMark:Float=50f):EducationAssessment {
  require(id !in exams&&gameDay>=0L&&passMark.isFinite()&&passMark in 0f..100f)
  val institution=education.student(studentId)?.institutionId?:error("Student is not enrolled.")
  val lesson=education.lessons(institution).firstOrNull{it.id==lessonId}?:error("Lesson not found for this student.")
  return EducationAssessment(id,lesson.id,studentId,kind,passMark,gameDay=gameDay).also{exams[id]=it}
 }
 fun attempt(education:EducationSystem,id:String,score:Float,gameDay:Long,requiredMastery:Float=20f):EducationProgressUpdate {
  require(score.isFinite()&&score in 0f..100f&&gameDay>=0L&&requiredMastery.isFinite()&&requiredMastery in 0f..100f)
  val exam=exams[id]?:error("Assessment does not exist."); require(!exam.attempted){"Assessment already submitted."}
  val student=education.student(exam.studentId)?:error("Student is not enrolled.")
  val lesson=education.lessons(student.institutionId).first{it.id==exam.lessonId}
  require((student.learningBySubject[lesson.subject]?:0f)>=requiredMastery){"Required subject knowledge has not been acquired."}
  val attendance=education.snapshot().attendance.firstOrNull{it.lessonId==lesson.id&&it.characterId==student.characterId}?:error("No lesson attendance.")
  require(attendance.attendedSeconds>=(lesson.endHour-lesson.startHour)*1800f){"At least half the lesson must be attended."}
  exams[id]=exam.copy(score=score,attempted=true)
  val events=mutableListOf(EducationProgressEvent("ASSESSMENT_GRADED",student.characterId,id,"Score "+score+"/100; passed="+(score>=exam.passMark)))
  if(score>=exam.passMark) {
   val cert=EducationCertificate("cert:"+student.characterId+":"+id,student.characterId,lesson.institutionId,lesson.subject,lesson.subject+" proficiency certificate",gameDay,lesson.credits,score,listOf(id),lesson.subject.trim().uppercase().replace(Regex("[^A-Z0-9]+"),"_").trim('_').take(48))
   certificates[cert.id]=cert
   events+=EducationProgressEvent("CERTIFICATE_ISSUED",student.characterId,cert.id,"Passed assessment; credential issued.")
  }
  return EducationProgressUpdate(snapshot(),events)
 }
 fun verifyCertificate(certificateId:String,studentId:String)=certificates[certificateId]?.studentId==studentId
 fun qualifications(studentId:String)=certificates.values.filter{it.studentId==studentId}.map{it.qualificationCode}.toSet()
 fun hasQualification(studentId:String,code:String)=qualifications(studentId).contains(code)
 fun applyForCertifiedJob(employment:EmploymentSystem,scene:GameObjectScene,studentId:String,jobId:String,schedule:WorkSchedule):EmploymentUpdate {
  val job=employment.job(jobId)?:error("Job does not exist."); val earned=qualifications(studentId)
  require(earned.containsAll(job.requiredQualifications)){"Missing certificate-backed qualifications."}
  return employment.apply(scene,studentId,jobId,earned,schedule)
 }
}