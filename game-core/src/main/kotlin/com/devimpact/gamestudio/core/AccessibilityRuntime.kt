package com.devimpact.gamestudio.core

enum class ColorVisionMode { STANDARD, PROTANOPIA, DEUTERANOPIA, TRITANOPIA, HIGH_CONTRAST }
enum class AlternativeControlMode { STANDARD, LEFT_HANDED, ONE_HANDED, KEYBOARD_ONLY, GAMEPAD_ONLY }

data class AccessibilityPreferences(
    val colorVisionMode: ColorVisionMode = ColorVisionMode.STANDARD,
    val textScale: Float = 1f,
    val localeTag: String = "en",
    val alternativeControls: AlternativeControlMode = AlternativeControlMode.STANDARD,
    val sensitivity: Float = 1f,
    val reduceMotion: Boolean = false
) {
    init {
        require(textScale in 0.75f..2.5f && textScale.isFinite())
        require(localeTag.matches(Regex("[a-z]{2,3}(-[A-Z]{2})?")))
        require(sensitivity in 0.1f..5f && sensitivity.isFinite())
    }
}

data class SemanticColorPalette(
    val success: Int,
    val warning: Int,
    val danger: Int,
    val information: Int,
    val neutral: Int
)

/** Produces distinguishable semantic colors and a high-contrast palette without relying on hue alone. */
object AccessibleColorPalette {
    fun forMode(mode: ColorVisionMode): SemanticColorPalette = when (mode) {
        ColorVisionMode.STANDARD -> SemanticColorPalette(0xFF16834A.toInt(), 0xFFB56B00.toInt(), 0xFFC62828.toInt(), 0xFF1565C0.toInt(), 0xFF555555.toInt())
        ColorVisionMode.PROTANOPIA, ColorVisionMode.DEUTERANOPIA -> SemanticColorPalette(0xFF0072B2.toInt(), 0xFFE69F00.toInt(), 0xFFCC79A7.toInt(), 0xFF56B4E9.toInt(), 0xFF333333.toInt())
        ColorVisionMode.TRITANOPIA -> SemanticColorPalette(0xFF009E73.toInt(), 0xFFD55E00.toInt(), 0xFF882255.toInt(), 0xFF0072B2.toInt(), 0xFF222222.toInt())
        ColorVisionMode.HIGH_CONTRAST -> SemanticColorPalette(0xFF00FF00.toInt(), 0xFFFFFF00.toInt(), 0xFFFF4040.toInt(), 0xFF40C4FF.toInt(), 0xFFFFFFFF.toInt())
    }
}

/** Locale-aware visible-string resolver. Missing translations are reported and use an explicit fallback. */
class VisibleTextCatalog(
    private val translations: Map<String, Map<String, String>>,
    private val fallbackLocale: String = "en"
) {
    fun resolve(key: String, localeTag: String): String {
        require(key.isNotBlank())
        return translations[localeTag]?.get(key)
            ?: translations[localeTag.substringBefore('-')]?.get(key)
            ?: translations[fallbackLocale]?.get(key)
            ?: key
    }

    fun missingKeys(localeTag: String, requiredKeys: Set<String>): Set<String> {
        val locale = translations[localeTag] ?: translations[localeTag.substringBefore('-')].orEmpty()
        return requiredKeys - locale.keys
    }
}

/** Maps physical inputs to semantic actions so alternative devices/layouts can share gameplay bindings. */
class AlternativeControlMapper(
    private val bindings: Map<AlternativeControlMode, Map<String, String>>
) {
    fun actionFor(mode: AlternativeControlMode, inputCode: String): String? =
        bindings[mode]?.get(inputCode) ?: bindings[AlternativeControlMode.STANDARD]?.get(inputCode)
}

class AccessibilityRuntime(initial: AccessibilityPreferences = AccessibilityPreferences()) {
    @Volatile private var current = initial
    fun preferences(): AccessibilityPreferences = current
    fun update(preferences: AccessibilityPreferences) { current = preferences }
    fun scaleText(baseSp: Float): Float {
        require(baseSp > 0f && baseSp.isFinite())
        return baseSp * current.textScale
    }
    fun scaleInput(rawInput: Float): Float {
        require(rawInput.isFinite())
        return (rawInput * current.sensitivity).coerceIn(-1f, 1f)
    }
    fun shouldAnimate(): Boolean = !current.reduceMotion
    fun semanticColors(): SemanticColorPalette = AccessibleColorPalette.forMode(current.colorVisionMode)
}
