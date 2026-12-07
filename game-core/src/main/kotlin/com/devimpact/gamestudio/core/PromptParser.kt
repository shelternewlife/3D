package com.devimpact.gamestudio.core

object PromptParser {
    fun parse(prompt: String): GameSpec {
        val source = prompt.trim()
        val normalized = source.lowercase()
        val theme = when {
            listOf("jungle", "forest", "غابة", "أدغال", "forêt").any(normalized::contains) -> EnvironmentTheme.JUNGLE
            listOf("desert", "صحراء", "désert").any(normalized::contains) -> EnvironmentTheme.DESERT
            listOf("snow", "winter", "ثلج", "جليد", "neige", "hiver").any(normalized::contains) -> EnvironmentTheme.SNOW
            listOf("future", "cyber", "neon", "مستقبل", "futur", "néon").any(normalized::contains) -> EnvironmentTheme.FUTURISTIC
            else -> EnvironmentTheme.CITY
        }
        val lanes = Regex("(?:\\b| )([3-5])\\s*(?:lanes?|مسارات|voies)", RegexOption.IGNORE_CASE)
            .find(source)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 3
        val speed = Regex("(?:speed|سرعة|vitesse)\\s*[:=]?\\s*(\\d+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE)
            .find(source)?.groupValues?.getOrNull(1)?.toFloatOrNull()?.coerceIn(2f, 30f) ?: 8f
        val obstacles = buildList {
            if (listOf("train", "قطار").any(normalized::contains)) add("train")
            if (listOf("barrier", "حاجز", "obstacle").any(normalized::contains)) add("barrier")
            if (listOf("tunnel", "نفق").any(normalized::contains)) add("tunnel")
            if (isEmpty()) addAll(listOf("barrier", "train"))
        }
        val title = source.lineSequence().firstOrNull()?.take(48)?.ifBlank { null }
            ?: "My \${theme.name.lowercase().replaceFirstChar { it.uppercase() }} Runner"
        val style = if (listOf("cartoon", "toon", "stylized", "كرتون", "كرتوني", "رسوم متحركة").any(normalized::contains))
            CharacterStyle.CARTOON else CharacterStyle.REALISTIC
        val clothing = when {
            listOf("red", "أحمر", "حمراء", "rouge").any(normalized::contains) -> CharacterClothing.RED
            listOf("black", "أسود", "سوداء", "noir").any(normalized::contains) -> CharacterClothing.BLACK
            listOf("white", "أبيض", "بيضاء", "blanc").any(normalized::contains) -> CharacterClothing.WHITE
            listOf("green", "أخضر", "خضراء", "vert").any(normalized::contains) -> CharacterClothing.GREEN
            else -> CharacterClothing.BLUE
        }
        val skin = when {
            listOf("dark skin", "dark-skinned", "بشرة داكنة", "أسمر", "سمراء").any(normalized::contains) -> CharacterSkinTone.DARK
            listOf("light skin", "fair skin", "بشرة فاتحة", "فاتح البشرة").any(normalized::contains) -> CharacterSkinTone.LIGHT
            else -> CharacterSkinTone.MEDIUM
        }
        return GameSpec(
            title = title, theme = theme, laneCount = lanes.coerceIn(3, 5),
            startSpeed = speed, obstacles = obstacles, originalPrompt = source,
            characterStyle = style, characterClothing = clothing, characterSkinTone = skin
        )
    }
}
