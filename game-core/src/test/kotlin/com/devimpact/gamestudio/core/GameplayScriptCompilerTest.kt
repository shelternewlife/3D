package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class GameplayScriptCompilerTest {
    @Test fun rejectsUnknownTopLevelAndMalformedBlocks() {
        assertThrows(IllegalStateException::class.java) {
            GameplayScriptCompiler.compile("execute arbitrary code")
        }
        assertThrows(IllegalArgumentException::class.java) {
            GameplayScriptCompiler.compile("on HIT\nset x = 1")
        }
    }

    @Test fun scriptApiCanBeBoundToRealGameActions() {
        var score = 0.0
        val program = GameplayScriptCompiler.compile("""
            var current = 0
            on COLLECT
              api award 25
            end
        """.trimIndent())
        GameplayScriptRuntime(program, mapOf("award" to { args -> score += args.single(); score })).dispatch("COLLECT")
        assertEquals(25.0, score, 0.0001)
    }
}
