package com.devimpact.gamestudio.core

enum class EnvironmentTheme { CITY, JUNGLE, DESERT, SNOW, FUTURISTIC }
enum class RunnerAction { JUMP, SLIDE, LANE_SWITCH }
enum class CharacterStyle { REALISTIC, CARTOON }
enum class CharacterClothing { BLUE, RED, BLACK, WHITE, GREEN }
enum class CharacterSkinTone { LIGHT, MEDIUM, DARK }
enum class CharacterHairStyle { SHORT, LONG, CURLY, PONYTAIL, BUZZ }
enum class CharacterHairColor { BLACK, BROWN, BLONDE, RED, SILVER }
enum class CharacterOutfitStyle { CASUAL, SUIT, HOODIE, JACKET, SPORT }

data class GameSpec(
    val title: String = "My Endless Runner",
    val theme: EnvironmentTheme = EnvironmentTheme.CITY,
    val laneCount: Int = 3,
    val startSpeed: Float = 8f,
    val coinFrequency: Int = 4,
    val obstacles: List<String> = listOf("barrier", "train"),
    val enabledActions: Set<RunnerAction> = setOf(RunnerAction.JUMP, RunnerAction.SLIDE, RunnerAction.LANE_SWITCH),
    val originalPrompt: String = "",
    val characterStyle: CharacterStyle = CharacterStyle.REALISTIC,
    val characterClothing: CharacterClothing = CharacterClothing.BLUE,
    val characterSkinTone: CharacterSkinTone = CharacterSkinTone.MEDIUM,
    val characterHairStyle: CharacterHairStyle = CharacterHairStyle.SHORT,
    val characterHairColor: CharacterHairColor = CharacterHairColor.BLACK,
    val characterOutfitStyle: CharacterOutfitStyle = CharacterOutfitStyle.CASUAL,
    val bodyProportions: HumanBodyProportions = HumanBodyProportions(),
    val morphWeights: Map<String, Float> = emptyMap()
) {
    fun validate(): List<String> = buildList {
        if (title.isBlank()) add("Game title cannot be empty.")
        if (laneCount !in 3..5) add("Lane count must be between 3 and 5.")
        if (startSpeed !in 2f..30f) add("Start speed must be between 2 and 30.")
        if (coinFrequency !in 1..20) add("Coin frequency must be between 1 and 20.")
        if (obstacles.isEmpty()) add("At least one obstacle type is required.")
        runCatching { MorphTargets.validate(morphWeights) }.onFailure { add(it.message ?: "Invalid morph weights.") }
    }

    fun toJson(): String {
        fun quote(value: String) = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\""
        return """
            {
              "schemaVersion": 1,
              "title": \${quote(title)},
              "theme": \${quote(theme.name.lowercase())},
              "laneCount": $laneCount,
              "startSpeed": $startSpeed,
              "coinFrequency": $coinFrequency,
              "obstacles": [\${obstacles.joinToString(",") { quote(it) }}],
              "enabledActions": [\${enabledActions.joinToString(",") { quote(it.name.lowercase()) }}],
              "originalPrompt": \${quote(originalPrompt)},
              "characterStyle": \${quote(characterStyle.name.lowercase())},
              "characterClothing": \${quote(characterClothing.name.lowercase())},
              "characterSkinTone": \${quote(characterSkinTone.name.lowercase())},
              "characterHairStyle": \${quote(characterHairStyle.name.lowercase())},
              "characterHairColor": \${quote(characterHairColor.name.lowercase())},
              "characterOutfitStyle": \${quote(characterOutfitStyle.name.lowercase())},
              "morphWeights": {\n                ${morphWeights.entries.sortedBy { it.key }.joinToString(",\\n") { (id, weight) -> quote(id) + ": " + weight }}\n              },\n              "bodyProportions": {
                "height": ${bodyProportions.height},
                "headWidth": ${bodyProportions.headWidth},
                "headHeight": ${bodyProportions.headHeight},
                "headDepth": ${bodyProportions.headDepth},
                "neckWidth": ${bodyProportions.neckWidth},
                "neckLength": ${bodyProportions.neckLength},
                "shoulderWidth": ${bodyProportions.shoulderWidth},
                "shoulderDepth": ${bodyProportions.shoulderDepth},
                "chestWidth": ${bodyProportions.chestWidth},
                "chestDepth": ${bodyProportions.chestDepth},
                "waistWidth": ${bodyProportions.waistWidth},
                "waistDepth": ${bodyProportions.waistDepth},
                "hipWidth": ${bodyProportions.hipWidth},
                "hipDepth": ${bodyProportions.hipDepth},
                "upperArmLength": ${bodyProportions.upperArmLength},
                "forearmLength": ${bodyProportions.forearmLength},
                "upperArmWidth": ${bodyProportions.upperArmWidth},
                "forearmWidth": ${bodyProportions.forearmWidth},
                "upperLegLength": ${bodyProportions.upperLegLength},
                "lowerLegLength": ${bodyProportions.lowerLegLength},
                "thighWidth": ${bodyProportions.thighWidth},
                "calfWidth": ${bodyProportions.calfWidth},
                "armLength": ${bodyProportions.armLength},
                "legLength": ${bodyProportions.legLength},
                "muscularity": ${bodyProportions.muscularity},
                "bodyFat": ${bodyProportions.bodyFat}
              }
            }
        """.trimIndent()
    }
}

data class RunnerState(
    var lane: Int = 1,
    var distance: Float = 0f,
    var score: Int = 0,
    var speed: Float = 8f,
    var jumping: Boolean = false,
    var sliding: Boolean = false,
    var gameOver: Boolean = false
) {
    fun moveLeft(laneCount: Int) { lane = (lane - 1).coerceAtLeast(0).coerceAtMost(laneCount - 1) }
    fun moveRight(laneCount: Int) { lane = (lane + 1).coerceAtMost(laneCount - 1) }
    fun update(deltaSeconds: Float) {
        if (gameOver || deltaSeconds <= 0f) return
        val dt = deltaSeconds.coerceAtMost(0.05f)
        distance += speed * dt
        score = distance.toInt()
        speed = (speed + 0.025f * dt).coerceAtMost(24f)
    }
    fun reset(initialSpeed: Float = 8f) {
        lane = 1; distance = 0f; score = 0; speed = initialSpeed
        jumping = false; sliding = false; gameOver = false
    }
}
