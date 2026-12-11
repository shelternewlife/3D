package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class RuntimeVerificationTest {
    @Test fun runnerExecutesIndependentCasesAndReportsFailureWithoutStoppingSuite() {
        val summary = RuntimeVerificationRunner().run(listOf(
            VerificationCase("unit-vector", VerificationCategory.UNIT) { VerificationAssert.equal(4, 2 + 2) },
            VerificationCase("rule-invalid", VerificationCategory.RULE) { VerificationAssert.fails("invalid rule accepted") { require(false) } },
            VerificationCase("workflow", VerificationCategory.END_TO_END) { VerificationAssert.that(true, "workflow failed") }
        ))
        assertEquals(3, summary.results.size)
        assertEquals(2, summary.passed)
        assertEquals(1, summary.failed)
        assertFalse(summary.successful)
    }

    @Test fun eventTraceChecksRealOrderAndPayloadPropagation() {
        val trace = RuntimeEventTrace()
        trace.record("PLAYER_JOINED", "auth", mapOf("player" to "p-1"))
        trace.record("PROFILE_LOADED", "profile", mapOf("player" to "p-1"))
        trace.record("SCENE_ENTERED", "scene", mapOf("player" to "p-1"))
        assertTrue(trace.requireOrder("PLAYER_JOINED", "PROFILE_LOADED", "SCENE_ENTERED"))
        assertTrue(trace.requirePayload("PROFILE_LOADED", "player", "p-1"))
        assertFalse(trace.requireOrder("SCENE_ENTERED", "PLAYER_JOINED"))
    }

    @Test fun compatibilityDetectsMissingApiAndCapabilities() {
        val report = RuntimeCompatibilityChecker.check(
            listOf(CompatibilityRequirement("renderer", 3, 5, setOf("compute", "texture-array"))),
            setOf("renderer"), 2, setOf("texture-array")
        )
        assertFalse(report.compatible)
        assertEquals(listOf("renderer"), report.unsupportedApiComponents)
        assertEquals(setOf("compute"), report.missingCapabilities["renderer"])
    }

    @Test fun uiScenarioUsesSuppliedRenderedUiAdapter() {
        val values = mutableMapOf("name" to "")
        val visible = setOf("name", "save")
        val port = object : UiInteractionPort {
            override fun click(elementId: String) = elementId == "save" && values["name"].orEmpty().isNotBlank()
            override fun enterText(elementId: String, text: String): Boolean {
                if (elementId !in visible) return false
                values[elementId] = text
                return true
            }
            override fun isVisible(elementId: String) = elementId in visible
            override fun textOf(elementId: String) = values[elementId]
        }
        val failure = UiVerificationExecutor.execute(port, listOf(
            UiVerificationStep.AssertVisible("name"),
            UiVerificationStep.EnterText("name", "World"),
            UiVerificationStep.AssertText("name", "World"),
            UiVerificationStep.Click("save")
        ))
        assertNull(failure)
    }

    @Test fun endToEndWorkflowStopsAtFailedOperationAndPreservesTrace() {
        val state = mutableListOf<String>()
        val result = RuntimeWorkflowExecutor.execute(listOf(
            WorkflowStep("create-project") { state += "created"; true },
            WorkflowStep("import-scene") { state += "imported"; true },
            WorkflowStep("publish") { false },
            WorkflowStep("should-not-run") { state += "unexpected"; true }
        ))
        assertEquals(listOf("create-project", "import-scene"), result.completedSteps)
        assertEquals("publish", result.failedStep)
        assertEquals(listOf("created", "imported"), state)
    }
}
