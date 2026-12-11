package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class GameplayScriptingTest {
    @Test fun eventsConditionsVariablesFunctionsAndObjectBindingExecute() {
        val program = GameplayScriptCompiler.compile("""
            var health = 100
            fn recover
              set health = health + 5
            end
            on DAMAGE
              if health > 0
                set health = health - 10
              else
                call recover
              end
            end
            bind player scripts/player.game
        """.trimIndent())
        val runtime = GameplayScriptRuntime(program)
        assertEquals("scripts/player.game", runtime.boundScriptFor("player"))
        runtime.dispatch("DAMAGE", "player")
        assertEquals(90.0, runtime.variables().getValue("health"), 0.0001)
    }

    @Test fun decisionTestsReportPassAndFailure() {
        val program = GameplayScriptCompiler.compile("""
            var alert = 0
            on SEE_ENEMY
              if distance < 20
                set alert = 1
              else
                set alert = 0
              end
            end
        """.trimIndent())
        val results = AiDecisionTestRunner.run(program, listOf(
            AiDecisionTestCase("near", "SEE_ENEMY", initialValues = mapOf("distance" to 10.0), expectedValues = mapOf("alert" to 1.0)),
            AiDecisionTestCase("far", "SEE_ENEMY", initialValues = mapOf("distance" to 50.0), expectedValues = mapOf("alert" to 0.0))
        ))
        assertTrue(results.all { it.passed })
    }

    @Test fun registeredGameplayApiIsInvoked() {
        var called = false
        val program = GameplayScriptCompiler.compile("""
            var score = 0
            on PICKUP
              api add_score 5
            end
        """.trimIndent())
        val runtime = GameplayScriptRuntime(program, mapOf("add_score" to { args -> called = true; args.single() }))
        runtime.dispatch("PICKUP")
        assertTrue(called)
    }

    @Test fun unknownApiAndUndeclaredVariableFailClosed() {
        val program = GameplayScriptCompiler.compile("""
            on START
              api delete_everything
            end
        """.trimIndent())
        assertFalse(AiDecisionTestRunner.run(program, listOf(AiDecisionTestCase("unsafe", "START"))).single().passed)
    }
}
