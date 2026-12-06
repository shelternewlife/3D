package com.devimpact.gamestudio.core
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
class RunnerProjectSpecTest {
 private val sample="""{"schemaVersion":1,"title":"Metro","packageName":"com.example.metro","theme":"city","laneCount":3,"startSpeed":8.0,"obstacles":[{"id":"barrier","color":"#F05252"}]}"""
 @Test fun parsesManualSpecification(){val s=RunnerSpecCodec.decode(sample);assertEquals("Metro",s.title);assertEquals(3,s.laneCount)}
 @Test fun rejectsInvalidLaneCount(){try{RunnerSpecCodec.decode(sample.replace("\"laneCount\":3","\"laneCount\":2"));fail("invalid lane count accepted")}catch(e:IllegalArgumentException){assertTrue(e.message!!.contains("laneCount"))}}
 @Test fun exportsAndroidProjectScaffold(){
  val temp=Files.createTempDirectory("runner-export").toFile()
  try {
   val r=AndroidProjectGenerator.generate(RunnerSpecCodec.decode(sample),temp)
   assertTrue(File(r.directory,"app/build.gradle.kts").isFile)
   assertTrue(File(r.directory,"app/src/main/java/com/example/metro/MainActivity.kt").isFile)
   assertTrue(File(r.directory,"app/src/main/assets/game-spec.json").isFile)
   assertTrue(File(r.directory,"app/src/main/assets/game-spec.txt").isFile)
   assertTrue(File(r.directory,"assets/player.svg").isFile)
   assertTrue(File(r.directory,"app/src/main/assets/game-spec.json").readText().contains("\\\"title\\\": \\\"Metro\\\""))
  } finally {
   temp.deleteRecursively()
  }
 }
}
