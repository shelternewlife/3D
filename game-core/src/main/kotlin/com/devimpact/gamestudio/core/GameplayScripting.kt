package com.devimpact.gamestudio.core

/**
 * Small deterministic gameplay scripting language. It is intentionally not Kotlin
 * evaluation: scripts cannot access reflection, files, processes or arbitrary JVM APIs.
 *
 * Syntax:
 *   var health = 100
 *   fn heal
 *     set health = health + 10
 *   end
 *   on DAMAGE
 *     if health > 0
 *       set health = health - 10
 *     else
 *       call heal
 *     end
 *   end
 *   bind player scripts/player.game
 */
data class GameplayScriptProgram(
    val variables: Map<String, Double>,
    val functions: Map<String, List<ScriptInstruction>>,
    val events: Map<String, List<ScriptInstruction>>,
    val bindings: Map<String, String>
)

sealed class ScriptInstruction {
    data class Assign(val name: String, val expression: String) : ScriptInstruction()
    data class Invoke(val function: String) : ScriptInstruction()
    data class ApiCall(val name: String, val arguments: List<String>) : ScriptInstruction()
    data class Emit(val eventName: String) : ScriptInstruction()
    data class Branch(
        val left: String, val operator: String, val right: String,
        val whenTrue: List<ScriptInstruction>, val whenFalse: List<ScriptInstruction>
    ) : ScriptInstruction()
}

object GameplayScriptCompiler {
    private data class Block(val kind: String, val name: String, val body: MutableList<String>)

    fun compile(source: String): GameplayScriptProgram {
        require(source.length <= 256_000) { "Script exceeds 256 KB." }
        val globals = linkedMapOf<String, Double>()
        val functions = linkedMapOf<String, List<ScriptInstruction>>()
        val events = linkedMapOf<String, List<ScriptInstruction>>()
        val bindings = linkedMapOf<String, String>()
        val lines = source.lines().mapIndexedNotNull { index, raw ->
            val line = raw.substringBefore("#").trim()
            if (line.isBlank()) null else index + 1 to line
        }
        var index = 0
        while (index < lines.size) {
            val (lineNo, line) = lines[index]
            when {
                line.startsWith("var ") -> {
                    val pair = line.removePrefix("var ").split("=", limit = 2)
                    require(pair.size == 2) { "Line $lineNo: expected var name = value." }
                    val name = pair[0].trim()
                    validateIdentifier(name, lineNo)
                    require(name !in globals) { "Line $lineNo: duplicate variable $name." }
                    globals[name] = Expression.evaluate(pair[1].trim(), globals)
                }
                line.startsWith("fn ") || line.startsWith("on ") -> {
                    val kind = if (line.startsWith("fn ")) "fn" else "on"
                    val name = line.removePrefix("$kind ").trim()
                    validateIdentifier(name, lineNo)
                    val body = mutableListOf<String>()
                    index++
                    var depth = 1
                    while (index < lines.size && depth > 0) {
                        val nested = lines[index].second
                        if (nested.startsWith("if ")) depth++
                        if (nested == "end") depth--
                        if (depth > 0) body += nested
                        index++
                    }
                    require(depth == 0) { "Line $lineNo: missing end for $kind $name." }
                    val instructions = parseInstructions(body, lineNo)
                    val target = if (kind == "fn") functions else events
                    require(name !in target) { "Line $lineNo: duplicate $kind $name." }
                    target[name] = instructions
                    continue
                }
                line.startsWith("bind ") -> {
                    val pair = line.removePrefix("bind ").split(" ", limit = 2)
                    require(pair.size == 2 && pair[1].isNotBlank()) { "Line $lineNo: expected bind objectId scriptId." }
                    validateIdentifier(pair[0], lineNo)
                    bindings[pair[0]] = pair[1]
                }
                else -> error("Line $lineNo: unsupported top-level statement.")
            }
            index++
        }
        functions.values.flatten().filterIsInstance<ScriptInstruction.Invoke>().forEach {
            require(it.function in functions) { "Unknown function: ${it.function}" }
        }
        return GameplayScriptProgram(globals, functions, events, bindings)
    }

    private fun parseInstructions(lines: List<String>, originLine: Int): List<ScriptInstruction> {
        var cursor = 0
        fun parseBlock(): List<ScriptInstruction> {
            val result = mutableListOf<ScriptInstruction>()
            while (cursor < lines.size) {
                val line = lines[cursor++]
                when {
                    line == "end" || line == "else" -> { cursor--; return result }
                    line.startsWith("set ") -> {
                        val pair = line.removePrefix("set ").split("=", limit = 2)
                        require(pair.size == 2) { "Line $originLine: expected set name = expression." }
                        val name = pair[0].trim(); validateIdentifier(name, originLine)
                        result += ScriptInstruction.Assign(name, pair[1].trim())
                    }
                    line.startsWith("call ") -> result += ScriptInstruction.Invoke(line.removePrefix("call ").trim())
                    line.startsWith("emit ") -> result += ScriptInstruction.Emit(line.removePrefix("emit ").trim())
                    line.startsWith("api ") -> {
                        val tokens = line.removePrefix("api ").split(Regex("\\s+"))
                        require(tokens.first().isNotBlank()) { "Line $originLine: API name is missing." }
                        result += ScriptInstruction.ApiCall(tokens.first(), tokens.drop(1))
                    }
                    line.startsWith("if ") -> {
                        val condition = Regex("^if\\s+(.+?)\\s*(>=|<=|==|!=|>|<)\\s*(.+)$").matchEntire(line)
                            ?: error("Line $originLine: invalid if condition.")
                        val yes = parseBlock()
                        val no = if (cursor < lines.size && lines[cursor] == "else") {
                            cursor++; parseBlock()
                        } else emptyList()
                        require(cursor < lines.size && lines[cursor] == "end") { "Line $originLine: if block missing end." }
                        cursor++
                        result += ScriptInstruction.Branch(
                            condition.groupValues[1].trim(), condition.groupValues[2],
                            condition.groupValues[3].trim(), yes, no
                        )
                    }
                    else -> error("Line $originLine: unsupported instruction '$line'.")
                }
            }
            return result
        }
        return parseBlock()
    }

    private fun validateIdentifier(value: String, line: Int) {
        require(Regex("^[A-Za-z_][A-Za-z0-9_.-]{0,63}$").matches(value)) {
            "Line $line: invalid identifier '$value'."
        }
    }
}

class GameplayScriptRuntime(
    program: GameplayScriptProgram,
    private val api: Map<String, (List<Double>) -> Double> = emptyMap(),
    private val maxInstructionsPerEvent: Int = 10_000
) {
    private val variables = program.variables.toMutableMap()
    private val functions = program.functions
    private val events = program.events
    private val bindings = program.bindings
    private var instructionCount = 0

    fun variables(): Map<String, Double> = variables.toMap()
    fun boundScriptFor(objectId: String): String? = bindings[objectId]

    fun setVariable(name: String, value: Double) {
        require(Regex("^[A-Za-z_][A-Za-z0-9_.-]{0,63}$").matches(name) && value.isFinite())
        variables[name] = value
    }

    fun dispatch(eventName: String, sourceObjectId: String? = null): Int {
        if (sourceObjectId != null && bindings.isNotEmpty() && sourceObjectId !in bindings) return 0
        val instructions = events[eventName] ?: events.entries.firstOrNull { it.key.equals(eventName, true) }?.value ?: return 0
        instructionCount = 0
        execute(instructions, 0)
        return instructionCount
    }

    private fun execute(instructions: List<ScriptInstruction>, depth: Int) {
        require(depth <= 32) { "Script call depth exceeded." }
        instructions.forEach { instruction ->
            instructionCount++
            require(instructionCount <= maxInstructionsPerEvent) { "Script instruction budget exceeded." }
            when (instruction) {
                is ScriptInstruction.Assign -> {
                    require(instruction.name in variables) { "Undeclared variable: ${instruction.name}" }
                    variables[instruction.name] = Expression.evaluate(instruction.expression, variables)
                }
                is ScriptInstruction.Invoke -> execute(functions[instruction.function]
                    ?: error("Unknown function: ${instruction.function}"), depth + 1)
                is ScriptInstruction.ApiCall -> {
                    val fn = api[instruction.name] ?: error("Unregistered gameplay API: ${instruction.name}")
                    val args = instruction.arguments.map { Expression.evaluate(it, variables) }
                    val result = fn(args)
                    require(result.isFinite()) { "Gameplay API returned a non-finite value." }
                }
                is ScriptInstruction.Emit -> dispatch(instruction.eventName)
                is ScriptInstruction.Branch -> {
                    val left = Expression.evaluate(instruction.left, variables)
                    val right = Expression.evaluate(instruction.right, variables)
                    val pass = when (instruction.operator) {
                        ">" -> left > right; ">=" -> left >= right
                        "<" -> left < right; "<=" -> left <= right
                        "==" -> left == right; else -> left != right
                    }
                    execute(if (pass) instruction.whenTrue else instruction.whenFalse, depth + 1)
                }
            }
        }
    }
}

private object Expression {
    fun evaluate(source: String, variables: Map<String, Double>): Double {
        val expression = source.trim()
        require(expression.isNotBlank() && expression.length <= 128) { "Invalid expression." }
        val match = Regex("^(.+?)\\s*([+*/-])\\s*(.+)$").matchEntire(expression)
        val value = if (match == null) atom(expression, variables) else {
            val left = atom(match.groupValues[1].trim(), variables)
            val right = atom(match.groupValues[3].trim(), variables)
            when (match.groupValues[2]) {
                "+" -> left + right; "-" -> left - right; "*" -> left * right
                else -> { require(right != 0.0) { "Division by zero." }; left / right }
            }
        }
        require(value.isFinite()) { "Expression produced a non-finite value." }
        return value
    }

    private fun atom(token: String, variables: Map<String, Double>): Double =
        token.toDoubleOrNull() ?: variables[token] ?: error("Unknown variable or number: $token")
}

/** Deterministic decision test runner: runs event cases and captures variables and API calls. */
data class AiDecisionTestCase(
    val name: String,
    val eventName: String,
    val sourceObjectId: String? = null,
    val initialValues: Map<String, Double> = emptyMap(),
    val expectedValues: Map<String, Double> = emptyMap()
)

data class AiDecisionTestResult(
    val caseName: String,
    val passed: Boolean,
    val actualValues: Map<String, Double>,
    val failure: String? = null
)

object AiDecisionTestRunner {
    fun run(
        program: GameplayScriptProgram,
        cases: List<AiDecisionTestCase>,
        api: Map<String, (List<Double>) -> Double> = emptyMap()
    ): List<AiDecisionTestResult> = cases.map { test ->
        runCatching {
            val runtime = GameplayScriptRuntime(program, api)
            test.initialValues.forEach(runtime::setVariable)
            runtime.dispatch(test.eventName, test.sourceObjectId)
            val actual = runtime.variables()
            val failures = test.expectedValues.filter { (key, expected) ->
                val value = actual[key] ?: return@filter true
                kotlin.math.abs(value - expected) > 0.000001
            }
            AiDecisionTestResult(test.name, failures.isEmpty(), actual,
                failures.takeIf { it.isNotEmpty() }?.entries?.joinToString { "${it.key}: expected ${it.value}, got ${actual[it.key]}" })
        }.getOrElse { AiDecisionTestResult(test.name, false, emptyMap(), it.message ?: "Test failed.") }
    }
}

/** Versioned extension contract; plugins are loaded by a host-specific classloader. */
data class GameplayPluginDescriptor(
    val id: String,
    val version: String,
    val apiVersion: String,
    val minimumHostVersion: String,
    val maximumHostVersion: String? = null
) {
    init {
        require(Regex("^[A-Za-z][A-Za-z0-9_.-]{1,63}$").matches(id))
        require(listOf(version, apiVersion, minimumHostVersion).all { it.matches(Regex("^\\d+\\.\\d+\\.\\d+$")) })
        require(maximumHostVersion == null || maximumHostVersion.matches(Regex("^\\d+\\.\\d+\\.\\d+$")))
    }
}

/** Public extension point implemented by plugin JARs and discovered through ServiceLoader. */
interface GameplayPlugin {
    val descriptor: GameplayPluginDescriptor
    fun onLoad(context: GameplayPluginContext)
    fun onUnload()
}

class GameplayPluginContext(
    val hostVersion: String,
    private val apiRegistrar: (String, (List<Double>) -> Double) -> Unit,
    private val logger: (String) -> Unit
) {
    fun registerApi(name: String, function: (List<Double>) -> Double) {
        require(Regex("^[A-Za-z][A-Za-z0-9_.-]{0,63}$").matches(name))
        apiRegistrar(name, function)
    }
    fun log(message: String) {
        logger(message.take(2000))
    }
}
