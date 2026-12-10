package com.devimpact.gamestudio.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomaticSpeechLipSyncTest {
    @Test
    fun mapsCommonArpabetPhonesToVisemes() {
        assertEquals("MBP", PhonemeVisemeMap.visemeFor("P"))
        assertEquals("MBP", PhonemeVisemeMap.visemeFor("M"))
        assertEquals("FV", PhonemeVisemeMap.visemeFor("V"))
        assertEquals("AA", PhonemeVisemeMap.visemeFor("AE1"))
        assertEquals("EE", PhonemeVisemeMap.visemeFor("IY0"))
        assertEquals("OH", PhonemeVisemeMap.visemeFor("OW"))
        assertEquals("OO", PhonemeVisemeMap.visemeFor("UW"))
        assertEquals("TH", PhonemeVisemeMap.visemeFor("DH"))
    }

    @Test
    fun sampledTimelineBlendsAdjacentVisemesAndIsDeterministic() {
        val analysis = SpeechLipSyncAnalysis(
            transcript = "map",
            language = "en",
            words = listOf(AlignedWord("map", 0.0, 0.4)),
            phonemes = listOf(
                AlignedPhoneme("M", 0.0, 0.12, "MBP"),
                AlignedPhoneme("AE1", 0.12, 0.28, "AA"),
                AlignedPhoneme("P", 0.28, 0.4, "MBP")
            ),
            durationSeconds = 0.4,
            engineDescription = "test fixture"
        )
        val first = analysis.sampleVisemes(0.13)
        val second = analysis.sampleVisemes(0.13)
        assertEquals(first, second)
        assertTrue(first.isNotEmpty())
        assertEquals(1f, first.values.sum(), 0.0001f)
    }

    @Test
    fun silenceAndOutOfRangeTimesProduceNoViseme() {
        val analysis = SpeechLipSyncAnalysis(
            transcript = "hello",
            language = "en",
            words = emptyList(),
            phonemes = listOf(AlignedPhoneme("HH", 0.2, 0.3, "REST")),
            durationSeconds = 1.0,
            engineDescription = "test fixture"
        )
        assertTrue(analysis.sampleVisemes(0.0).isEmpty())
        assertTrue(analysis.sampleVisemes(2.0).isEmpty())
    }
}
