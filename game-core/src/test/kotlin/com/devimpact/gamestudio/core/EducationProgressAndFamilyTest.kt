package com.devimpact.gamestudio.core
import org.junit.Assert.*
import org.junit.Test
class EducationProgressAndFamilyTest {
 @Test fun passedExamIssuesVerifiableCertificateAfterLearningAndAttendance() {
  val scene=GameObjectScene();val teacher=scene.create(GameObjectType.CHARACTER,"Teacher");val student=scene.create(GameObjectType.CHARACTER,"Student")
  val education=EducationSystem();val school=education.createInstitution(scene,"school","School",EducationInstitutionType.SCHOOL,Float3(),setOf("Room"))
  education.registerTeacher(scene,CharacterLifecycleSystem.create(scene,teacher.id,30f),school.id,setOf("math"));education.enroll(scene,CharacterLifecycleSystem.create(scene,student.id,16f),school.id,0L)
  val room=scene.find(school.classroomObjects.getValue("Room"))!!;scene.setTransform(teacher.id,ObjectTransform(room.transform.position));scene.setTransform(student.id,ObjectTransform(room.transform.position))
  education.defineLesson(EducationLesson("algebra",school.id,"Algebra","math","Room",teacher.id,WorkDay.MONDAY,9f,10f,learningRatePerHour=100f))
  repeat(30){education.advance(scene,WorkDay.MONDAY,9.5f,60f)}
  val progress=EducationProgressSystem();progress.scheduleAssessment(education,"exam","algebra",student.id,AssessmentKind.EXAM,1L)
  val cert=progress.attempt(education,"exam",88f,1L).snapshot.certificates.single()
  assertEquals(88f,cert.finalScore);assertTrue(progress.verifyCertificate(cert.id,student.id));assertTrue(progress.hasQualification(student.id,"MATH"))
 }
 @Test fun familyCareDutyRequiresProximityAndBuildsChildDevelopment() {
  val scene=GameObjectScene();val parent=scene.create(GameObjectType.CHARACTER,"Parent");val child=scene.create(GameObjectType.CHARACTER,"Child")
  val family=FamilySystem();val home=family.createHousehold(scene,"home","Home",CharacterLifecycleSystem.create(scene,parent.id,32f),0L)
  val social=SocialRelationshipSystem();family.addChild(scene,social,home.id,CharacterLifecycleSystem.create(scene,child.id,5f),setOf(parent.id),0L)
  family.assignResponsibility(home.id,"teach",parent.id,child.id,FamilyResponsibilityType.EDUCATE,1L,30f)
  scene.setTransform(child.id,ObjectTransform(Float3(100f,0f,0f)));assertFalse(family.advance(scene,0L,30f).snapshot.responsibilities.single().completed)
  scene.setTransform(child.id,ObjectTransform());val result=family.advance(scene,0L,30f)
  assertTrue(result.snapshot.responsibilities.single().completed);assertTrue(result.snapshot.childDevelopment.single().learningProgress>0f)
  assertEquals(FamilyRelation.PARENT,social.familyRelation(parent.id,child.id))
 }
}