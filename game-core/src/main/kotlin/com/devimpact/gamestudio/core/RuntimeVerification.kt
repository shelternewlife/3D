package com.devimpact.gamestudio.core

import java.util.concurrent.atomic.AtomicLong

enum class VerificationCategory {
    UNIT, FUNCTION, RULE, INTEGRATION, DATA_EXCHANGE, EVENT_FLOW, COMPATIBILITY,
    GAMEPLAY_CYCLE, UI, END_TO_END, USER_SCENARIO
}

enum class VerificationStatus { PASSED, FAILED, SKIPPED }

data class VerificationResult(
    val id: String,
    val category: VerificationCategory,
    val status: VerificationStatus,
    val durationNanos: Long,
    val failureMessage: String? = null
)

data class VerificationSummary(
    val results: List<VerificationResult>,
    val passed: Int,
    val failed: Int,
    val skipped: Int,
    val durationNanos: Long
) {
    val successful: Boolean get() = failed == 0
}

/** A test case executes real production objects supplied by the test/host, not a parallel mock implementation. */
data class VerificationCase(
    val id: String,
    val category: VerificationCategory,
    val execute: () -> Unit
) {
    init { require(id.isNotBlank()) }
}

class VerificationAssertion(message: String) : AssertionError(message)

object VerificationAssert {
    fun that(condition: Boolean, message: String) {
        if (!condition) throw VerificationAssertion(message)
    }

    fun <T> equal(expected: T, actual: T, message: String = "Expected <$expected> but was <$actual>.") {
        if (expected != actual) throw VerificationAssertion(message)
    }

    fun <T : Any> notNull(value: T?, message: String = "Expected a non-null value.") {
        if (value == null) throw VerificationAssertion(message)
    }

    fun fails(message: String, action: () -> Unit) {
        try { action() } catch (_: Throwable) { return }
        throw VerificationAssertion(message)
    }
}

/** Deterministic suite runner with per-case failure isolation and duration reporting. */
class RuntimeVerificationRunner {
    fun run(cases: List<VerificationCase>, skip: Set<String> = emptySet()): VerificationSummary {
        require(cases.map { it.id }.distinct().size == cases.size) { "Verification case IDs must be unique." }
        val started = System.nanoTime()
        val results = cases.map { test ->
            if (test.id in skip) {
                VerificationResult(test.id, test.category, VerificationStatus.SKIPPED, 0L)
            } else {
                val caseStarted = System.nanoTime()
                try {
                    test.execute()
                    VerificationResult(test.id, test.category, VerificationStatus.PASSED,
                        (System.nanoTime() - caseStarted).coerceAtLeast(0L))
                } catch (failure: Throwable) {
                    VerificationResult(test.id, test.category, VerificationStatus.FAILED,
                        (System.nanoTime() - caseStarted).coerceAtLeast(0L),
                        "${failure.javaClass.simpleName}: ${failure.message ?: "No failure message"}")
                }
            }
        }
        return VerificationSummary(results, results.count { it.status == VerificationStatus.PASSED },
            results.count { it.status == VerificationStatus.FAILED },
            results.count { it.status == VerificationStatus.SKIPPED },
            (System.nanoTime() - started).coerceAtLeast(0L))
    }
}

data class RuntimeEventRecord(val sequence: Long, val eventType: String, val sourceId: String, val payload: Map<String, String>)

/** Records the actual event stream passed through this probe and validates ordering and payload exchange. */
class RuntimeEventTrace {
    private val sequence = AtomicLong(0L)
    private val events = mutableListOf<RuntimeEventRecord>()

    @Synchronized fun record(eventType: String, sourceId: String, payload: Map<String, String> = emptyMap()): RuntimeEventRecord {
        require(eventType.isNotBlank() && sourceId.isNotBlank())
        return RuntimeEventRecord(sequence.incrementAndGet(), eventType, sourceId, payload.toMap()).also(events::add)
    }

    @Synchronized fun snapshot(): List<RuntimeEventRecord> = events.toList()
    @Synchronized fun clear() { events.clear(); sequence.set(0L) }

    @Synchronized fun requireOrder(vararg eventTypes: String): Boolean {
        if (eventTypes.isEmpty()) return true
        var cursor = 0
        events.forEach { event ->
            if (event.eventType == eventTypes[cursor]) cursor++
            if (cursor == eventTypes.size) return true
        }
        return false
    }

    @Synchronized fun requirePayload(eventType: String, key: String, expected: String): Boolean =
        events.any { it.eventType == eventType && it.payload[key] == expected }
}

data class CompatibilityRequirement(
    val component: String,
    val minimumApi: Int,
    val maximumApi: Int,
    val requiredCapabilities: Set<String> = emptySet()
)

data class RuntimeCompatibilityReport(
    val compatible: Boolean,
    val missingComponents: List<String>,
    val unsupportedApiComponents: List<String>,
    val missingCapabilities: Map<String, Set<String>>
)

/** Checks explicit runtime/API compatibility against capabilities reported by the real host. */
object RuntimeCompatibilityChecker {
    fun check(
        requirements: List<CompatibilityRequirement>,
        availableComponents: Set<String>,
        runtimeApi: Int,
        capabilities: Set<String>
    ): RuntimeCompatibilityReport {
        require(runtimeApi >= 0)
        val missing = requirements.map { it.component }.filterNot(availableComponents::contains)
        val unsupported = requirements.filter {
            it.component in availableComponents && runtimeApi !in it.minimumApi..it.maximumApi
        }.map { it.component }
        val missingCapabilities = requirements.filter { it.component in availableComponents }
            .mapNotNull { requirement ->
                (requirement.requiredCapabilities - capabilities).takeIf { it.isNotEmpty() }
                    ?.let { requirement.component to it }
            }.toMap()
        return RuntimeCompatibilityReport(missing.isEmpty() && unsupported.isEmpty() && missingCapabilities.isEmpty(),
            missing, unsupported, missingCapabilities)
    }
}

/** UI tests must provide an adapter connected to the real rendered UI/accessibility tree. */
interface UiInteractionPort {
    fun click(elementId: String): Boolean
    fun enterText(elementId: String, text: String): Boolean
    fun isVisible(elementId: String): Boolean
    fun textOf(elementId: String): String?
}

sealed interface UiVerificationStep {
    data class Click(val elementId: String) : UiVerificationStep
    data class EnterText(val elementId: String, val text: String) : UiVerificationStep
    data class AssertVisible(val elementId: String) : UiVerificationStep
    data class AssertText(val elementId: String, val expected: String) : UiVerificationStep
}

data class UiVerificationFailure(val stepIndex: Int, val reason: String)

object UiVerificationExecutor {
    fun execute(port: UiInteractionPort, steps: List<UiVerificationStep>): UiVerificationFailure? {
        steps.forEachIndexed { index, step ->
            val passed = when (step) {
                is UiVerificationStep.Click -> port.click(step.elementId)
                is UiVerificationStep.EnterText -> port.enterText(step.elementId, step.text)
                is UiVerificationStep.AssertVisible -> port.isVisible(step.elementId)
                is UiVerificationStep.AssertText -> port.textOf(step.elementId) == step.expected
            }
            if (!passed) return UiVerificationFailure(index, "UI step failed: $step")
        }
        return null
    }
}

data class WorkflowStep(val id: String, val action: () -> Boolean)
data class WorkflowExecution(val completedSteps: List<String>, val failedStep: String?)

/** Executes a real multi-operation scenario in order and stops at the first failed operation. */
object RuntimeWorkflowExecutor {
    fun execute(steps: List<WorkflowStep>): WorkflowExecution {
        require(steps.map { it.id }.distinct().size == steps.size)
        val completed = mutableListOf<String>()
        for (step in steps) {
            if (!step.action()) return WorkflowExecution(completed, step.id)
            completed += step.id
        }
        return WorkflowExecution(completed, null)
    }
}
