package com.devimpact.gamestudio.core

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class CinematicSequenceRuntimeTest {
    @Test fun timelineMovesVirtualCameraAndInterpolatesLookTarget() {
        val runtime=CinematicSequenceRuntime()
        runtime.start("first-contact")
        val start=runtime.snapshot()
        val moved=runtime.advance(0.25f)
        assertNotEquals(start.camera,moved.camera)
        assertNotEquals(start.target,moved.target)
        assertEquals("signal-detected",moved.eventId)
    }

    @Test fun shotCompletionTriggersEventsAndAdvancesDialogue() {
        val runtime=CinematicSequenceRuntime()
        runtime.start("first-contact")
        repeat(20){runtime.advance(0.25f)}
        val state=runtime.snapshot()
        assertEquals(1,state.shotIndex)
        assertTrue(state.triggeredEvents.contains("signal-detected"))
        assertEquals("SCOUT",state.speaker)
        assertEquals("character-approach",state.eventId)
    }

    @Test fun sequenceCompletionStopsPlaybackAndRecordsEveryCue() {
        val runtime=CinematicSequenceRuntime()
        runtime.start("storm-arrival")
        repeat(60){runtime.advance(0.25f)}
        val state=runtime.snapshot()
        assertTrue(state.completed)
        assertFalse(state.playing)
        assertEquals(3,state.triggeredEvents.size)
        assertTrue(state.triggeredEvents.contains("safe-zone-reached"))
    }

    @Test fun skipAndPauseControlTimelineWithoutLosingCueHistory() {
        val runtime=CinematicSequenceRuntime()
        runtime.start()
        runtime.setPlaying(false)
        val paused=runtime.advance(0.25f)
        assertEquals(0f,paused.elapsed,0.0001f)
        runtime.setPlaying(true)
        runtime.skipShot()
        assertEquals(1,runtime.snapshot().shotIndex)
        assertTrue(runtime.snapshot().triggeredEvents.contains("signal-detected"))
    }

    @Test fun cinematicSequenceStatePersistsAndRestores() {
        val root=Files.createTempDirectory("cinematic-runtime").toFile()
        try {
            val file=File(root,"cinematic.json")
            val first=CinematicSequenceRuntime()
            first.start("storm-arrival")
            repeat(7){first.advance(0.25f)}
            first.save(file)
            val second=CinematicSequenceRuntime()
            second.restore(file)
            assertEquals(first.snapshot(),second.snapshot())
        } finally { root.deleteRecursively() }
    }
}
