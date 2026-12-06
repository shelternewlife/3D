package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class RunnerProjectSpecTest {
    private val sample = """{"schemaVersion":1,"title":"Metro","packageName":"com.example.metro","theme":"city","laneCount":3,"startSpeed":8.0,"obstacles":[{"id":"barrier","color":"#F05252"}]}"""

    @Test fun parsesManualSpecification() {
        val spec = RunnerSpecCodec.decode(sample)
        assertEquals("Metro", spec.title)
        assertEquals(3, spec.laneCount)
    }

    @Test fun rejectsInvalidLaneCount() {
        try {
            RunnerSpecCodec.decode(sample.replace("\"laneCount\":3", "\"laneCount\":2"))
            fail("invalid lane count accepted")
        } catch (e: IllegalArgumentException) {
            assertTrue(e.message!!.contains("laneCount"))
        }
    }

    @Test fun exportsStandaloneProjectWithSharedEngineRuntime() {
        val temp = Files.createTempDirectory("runner-export").toFile()
        try {
            val report = AndroidProjectGenerator.generate(RunnerSpecCodec.decode(sample), temp)
            assertTrue(File(report.directory, "app/build.gradle.kts").isFile)
            assertTrue(File(report.directory, "app/build.gradle.kts").readText().contains("kotlinx-serialization-json"))
            assertTrue(File(report.directory, "app/src/main/java/com/example/metro/MainActivity.kt").isFile)
            assertTrue(File(report.directory, "app/src/main/java/com/devimpact/gamestudio/core/Engine3D.kt").isFile)
            assertTrue(File(report.directory, "app/src/main/java/com/devimpact/gamestudio/core/Scene3D.kt").isFile)
            assertTrue(File(report.directory, "app/src/main/java/com/devimpact/gamestudio/core/GltfImporter.kt").isFile)
            assertTrue(File(report.directory, "app/src/main/java/com/devimpact/gamestudio/core/GltfSkinning.kt").isFile)
            assertTrue(File(report.directory, "app/src/main/java/com/devimpact/gamestudio/android/RunnerRenderer.kt").isFile)
            val generatedRenderer = File(report.directory, "app/src/main/java/com/devimpact/gamestudio/android/RunnerRenderer.kt").readText()
            assertTrue(generatedRenderer.contains("GltfImporter.load"))
            assertTrue(generatedRenderer.contains("glDrawElements"))
            assertTrue(generatedRenderer.contains("uTexture"))
            assertTrue(generatedRenderer.contains("uJointMatrices"))
            assertTrue(generatedRenderer.contains("GltfSkinning.evaluate"))
            assertTrue(File(report.directory, "app/src/main/assets/game-spec.json").isFile)
            assertTrue(File(report.directory, "app/src/main/assets/game-spec.txt").isFile)
            assertTrue(File(report.directory, "assets/player.svg").isFile)
            assertTrue(File(report.directory, "app/src/main/assets/game-spec.json").readText().contains("\"title\": \"Metro\""))
            val activity = File(report.directory, "app/src/main/java/com/example/metro/MainActivity.kt").readText()
            assertTrue(activity.contains("EndlessRunnerEngine"))
            assertTrue(activity.contains("RunnerRenderer(engine)"))
            assertTrue(activity.contains("CameraStyle.CINEMATIC"))
            assertTrue(activity.contains("playerColor = rgb"))
            assertTrue(activity.contains("topHud.text"))
            // Regression guard: preserve HUD interpolations in the generated Android Kotlin source.
            assertTrue(activity.contains("""GAME OVER  •  SCORE ${'
        } finally {
            temp.deleteRecursively()
        }
    }

    @Test fun generatorDoesNotOverwriteAnExistingGameProject() {
        val temp = Files.createTempDirectory("runner-export-collision").toFile()
        try {
            val spec = RunnerSpecCodec.decode(sample)
            val first = AndroidProjectGenerator.generate(spec, temp)
            val second = AndroidProjectGenerator.generate(spec, temp)
            assertNotEquals(first.directory.canonicalPath, second.directory.canonicalPath)
            assertTrue(first.directory.isDirectory)
            assertTrue(second.directory.isDirectory)
        } finally {
            temp.deleteRecursively()
        }
    }
}
}{frame.score}  •  SWIPE TO RESTART"""))
            assertTrue(activity.contains("""SCORE ${'
        } finally {
            temp.deleteRecursively()
        }
    }

    @Test fun generatorDoesNotOverwriteAnExistingGameProject() {
        val temp = Files.createTempDirectory("runner-export-collision").toFile()
        try {
            val spec = RunnerSpecCodec.decode(sample)
            val first = AndroidProjectGenerator.generate(spec, temp)
            val second = AndroidProjectGenerator.generate(spec, temp)
            assertNotEquals(first.directory.canonicalPath, second.directory.canonicalPath)
            assertTrue(first.directory.isDirectory)
            assertTrue(second.directory.isDirectory)
        } finally {
            temp.deleteRecursively()
        }
    }
}
}{frame.score}  •  COINS ${'
        } finally {
            temp.deleteRecursively()
        }
    }

    @Test fun generatorDoesNotOverwriteAnExistingGameProject() {
        val temp = Files.createTempDirectory("runner-export-collision").toFile()
        try {
            val spec = RunnerSpecCodec.decode(sample)
            val first = AndroidProjectGenerator.generate(spec, temp)
            val second = AndroidProjectGenerator.generate(spec, temp)
            assertNotEquals(first.directory.canonicalPath, second.directory.canonicalPath)
            assertTrue(first.directory.isDirectory)
            assertTrue(second.directory.isDirectory)
        } finally {
            temp.deleteRecursively()
        }
    }
}
}{frame.coins}  •  SPEED ${'
        } finally {
            temp.deleteRecursively()
        }
    }

    @Test fun generatorDoesNotOverwriteAnExistingGameProject() {
        val temp = Files.createTempDirectory("runner-export-collision").toFile()
        try {
            val spec = RunnerSpecCodec.decode(sample)
            val first = AndroidProjectGenerator.generate(spec, temp)
            val second = AndroidProjectGenerator.generate(spec, temp)
            assertNotEquals(first.directory.canonicalPath, second.directory.canonicalPath)
            assertTrue(first.directory.isDirectory)
            assertTrue(second.directory.isDirectory)
        } finally {
            temp.deleteRecursively()
        }
    }
}
}{"%.1f".format(frame.speed)}"""))
            assertTrue(activity.contains("private fun rgb"))
            assertTrue(File(report.directory, "app/src/main/AndroidManifest.xml").readText().contains("<uses-feature"))
        } finally {
            temp.deleteRecursively()
        }
    }

    @Test fun generatorDoesNotOverwriteAnExistingGameProject() {
        val temp = Files.createTempDirectory("runner-export-collision").toFile()
        try {
            val spec = RunnerSpecCodec.decode(sample)
            val first = AndroidProjectGenerator.generate(spec, temp)
            val second = AndroidProjectGenerator.generate(spec, temp)
            assertNotEquals(first.directory.canonicalPath, second.directory.canonicalPath)
            assertTrue(first.directory.isDirectory)
            assertTrue(second.directory.isDirectory)
        } finally {
            temp.deleteRecursively()
        }
    }
}
