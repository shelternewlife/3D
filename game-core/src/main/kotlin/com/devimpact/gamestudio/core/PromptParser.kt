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
        val hairStyle = when {
            listOf("ponytail", "ذيل حصان", "ذيل الحصان", "queue de cheval").any(normalized::contains) -> CharacterHairStyle.PONYTAIL
            listOf("curly hair", "curly", "afro", "مجعد", "شعر مجعد", "bouclé").any(normalized::contains) -> CharacterHairStyle.CURLY
            listOf("long hair", "long hairstyle", "شعر طويل", "cheveux longs").any(normalized::contains) ||
                (normalized.contains("long") && (normalized.contains("hair") || normalized.contains("شعر"))) -> CharacterHairStyle.LONG
            listOf("buzz cut", "shaved head", "حليق", "شعر محلوق", "rasé").any(normalized::contains) -> CharacterHairStyle.BUZZ
            else -> CharacterHairStyle.SHORT
        }
        val hairColor = when {
            listOf("blonde hair", "blond hair", "شعر أشقر", "cheveux blonds").any(normalized::contains) -> CharacterHairColor.BLONDE
            listOf("brown hair", "شعر بني", "بني", "cheveux bruns").any(normalized::contains) -> CharacterHairColor.BROWN
            listOf("red hair", "شعر أحمر", "cheveux roux").any(normalized::contains) -> CharacterHairColor.RED
            listOf("silver hair", "grey hair", "gray hair", "شعر فضي", "شعر رمادي").any(normalized::contains) -> CharacterHairColor.SILVER
            else -> CharacterHairColor.BLACK
        }
        val outfitStyle = when {
            listOf("suit", "business suit", "formal suit", "بدلة رسمية", "بدلة", "costume").any(normalized::contains) -> CharacterOutfitStyle.SUIT
            listOf("hoodie", "hooded sweatshirt", "سويت شيرت بقبعة", "هودي", "sweat à capuche").any(normalized::contains) -> CharacterOutfitStyle.HOODIE
            listOf("leather jacket", "jacket", "coat", "سترة", "جاكيت", "veste").any(normalized::contains) -> CharacterOutfitStyle.JACKET
            listOf("sportswear", "tracksuit", "sport outfit", "ملابس رياضية", "بدلة رياضية", "tenue de sport").any(normalized::contains) -> CharacterOutfitStyle.SPORT
            else -> CharacterOutfitStyle.CASUAL
        }
        fun hasAny(vararg terms: String) = terms.any(normalized::contains)
        val heightToken = Regex("(?:height|الطول|بطول|طول|hauteur)\\s*[:=]?\\s*(\\d+(?:\\.\\d+)?)\\s*(cm|m)?", RegexOption.IGNORE_CASE)
            .find(source)
        val rawHeight = heightToken?.groupValues?.getOrNull(1)?.toFloatOrNull()
        val heightUnit = heightToken?.groupValues?.getOrNull(2)?.lowercase().orEmpty()
        val requestedHeight = rawHeight?.let { if (heightUnit == "cm" || it > 3f) it / 100f else it }?.coerceIn(1.35f, 2.25f) ?: 1.8f
        val bodyProportions = HumanBodyProportions(
            height = requestedHeight,
            shoulderWidth = when {
                hasAny("broad shoulders", "wide shoulders", "أكتاف عريضة", "كتفان عريضان") -> 1.24f
                hasAny("narrow shoulders", "أكتاف ضيقة", "كتفان ضيقان") -> 0.82f
                else -> 1f
            },
            chestWidth = when {
                hasAny("broad chest", "wide chest", "صدر عريض", "صدر واسع") -> 1.2f
                hasAny("narrow chest", "صدر ضيق") -> 0.84f
                else -> 1f
            },
            waistWidth = when {
                hasAny("slim waist", "narrow waist", "خصر نحيف", "خصر ضيق") -> 0.82f
                hasAny("wide waist", "thick waist", "خصر عريض") -> 1.2f
                else -> 1f
            },
            hipWidth = when {
                hasAny("wide hips", "broad hips", "وركان عريضان", "حوض عريض") -> 1.2f
                hasAny("narrow hips", "وركان ضيقان", "حوض ضيق") -> 0.84f
                else -> 1f
            },
            armLength = when {
                hasAny("long arms", "ذراعان طويلان", "أذرع طويلة") -> 1.18f
                hasAny("short arms", "ذراعان قصيران", "أذرع قصيرة") -> 0.84f
                else -> 1f
            },
            legLength = when {
                hasAny("long legs", "ساقان طويلتان", "أرجل طويلة") -> 1.18f
                hasAny("short legs", "ساقان قصيرتان", "أرجل قصيرة") -> 0.84f
                else -> 1f
            },
            muscularity = when {
                hasAny("muscular", "bodybuilder", "highly muscular", "عضلي", "مفتول العضلات") -> 0.82f
                hasAny("slim build", "lean build", "نحيف البنية", "رشيق البنية") -> 0.12f
                else -> 0.35f
            },
            bodyFat = when {
                hasAny("stocky", "heavyset", "heavy build", "ممتلئ الجسم", "بدين") -> 0.72f
                hasAny("lean build", "slim build", "lean physique", "slim physique", "نحيف البنية", "قليل الدهون") -> 0.12f
                else -> 0.25f
            }
        )
        return GameSpec(
            title = title, theme = theme, laneCount = lanes.coerceIn(3, 5),
            startSpeed = speed, obstacles = obstacles, originalPrompt = source,
            characterStyle = style, characterClothing = clothing, characterSkinTone = skin,
            characterHairStyle = hairStyle, characterHairColor = hairColor, characterOutfitStyle = outfitStyle,
            bodyProportions = bodyProportions
        )
    }
}
