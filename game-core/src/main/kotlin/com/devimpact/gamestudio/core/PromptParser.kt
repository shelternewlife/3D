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
            .findAll(source).lastOrNull()?.groupValues?.getOrNull(1)?.toFloatOrNull()?.coerceIn(2f, 30f) ?: 8f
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
        fun dimension(
            default: Float,
            labels: List<String>,
            broadTerms: List<String> = emptyList(),
            narrowTerms: List<String> = emptyList(),
            broadValue: Float = 1.2f,
            narrowValue: Float = 0.82f
        ): Float {
            val labelPattern = labels.joinToString("|") { Regex.escape(it) }
            val numeric = Regex("(?:$labelPattern)\\s*(?:[:=]|to|of|بمقدار)?\\s*(\\d+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE)
                .findAll(source).lastOrNull()?.groupValues?.getOrNull(1)?.toFloatOrNull()
            if (numeric != null) return numeric.coerceIn(0.55f, 1.6f)
            return when {
                broadTerms.any(normalized::contains) -> broadValue
                narrowTerms.any(normalized::contains) -> narrowValue
                else -> default
            }
        }
        fun composition(
            default: Float,
            labels: List<String>,
            terms: List<String>,
            value: Float,
            fallbackTerms: List<String> = emptyList(),
            fallbackValue: Float = default
        ): Float {
            val labelPattern = labels.joinToString("|") { Regex.escape(it) }
            val numeric = Regex("(?:$labelPattern)\\s*(?:[:=]|to|of|بمقدار)?\\s*(\\d+(?:\\.\\d+)?)", RegexOption.IGNORE_CASE)
                .findAll(source).lastOrNull()?.groupValues?.getOrNull(1)?.toFloatOrNull()
            return numeric?.coerceIn(0f, 1f) ?: when {
                terms.any(normalized::contains) -> value
                fallbackTerms.any(normalized::contains) -> fallbackValue
                else -> default
            }
        }
        val bodyProportions = HumanBodyProportions(
            height = requestedHeight,
            headWidth = dimension(1f, listOf("head width", "عرض الرأس"), listOf("wide head", "broad head", "رأس عريض"), listOf("narrow head", "رأس ضيق")),
            headHeight = dimension(1f, listOf("head height", "ارتفاع الرأس"), listOf("long head", "رأس طويل"), listOf("short head", "رأس قصير")),
            headDepth = dimension(1f, listOf("head depth", "عمق الرأس"), listOf("deep head", "رأس عميق"), listOf("shallow head", "رأس مسطح")),
            neckWidth = dimension(1f, listOf("neck width", "عرض الرقبة"), listOf("thick neck", "wide neck", "رقبة عريضة", "رقبة سميكة"), listOf("thin neck", "narrow neck", "رقبة نحيفة", "رقبة رفيعة")),
            neckLength = dimension(1f, listOf("neck length", "طول الرقبة"), listOf("long neck", "رقبة طويلة"), listOf("short neck", "رقبة قصيرة")),
            shoulderWidth = dimension(1f, listOf("shoulder width", "عرض الكتفين", "عرض الأكتاف"), listOf("broad shoulders", "wide shoulders", "أكتاف عريضة", "كتفان عريضان"), listOf("narrow shoulders", "أكتاف ضيقة", "كتفان ضيقان"), 1.24f, 0.82f),
            shoulderDepth = dimension(1f, listOf("shoulder depth", "عمق الكتفين"), listOf("deep shoulders", "كتفان عميقان"), listOf("shallow shoulders", "كتفان مسطحان")),
            chestWidth = dimension(1f, listOf("chest width", "عرض الصدر"), listOf("broad chest", "wide chest", "صدر عريض", "صدر واسع"), listOf("narrow chest", "صدر ضيق"), 1.2f, 0.84f),
            chestDepth = dimension(1f, listOf("chest depth", "عمق الصدر"), listOf("deep chest", "صدر عميق"), listOf("shallow chest", "صدر مسطح")),
            waistWidth = dimension(1f, listOf("waist width", "عرض الخصر"), listOf("wide waist", "thick waist", "خصر عريض"), listOf("slim waist", "narrow waist", "خصر نحيف", "خصر ضيق"), 1.2f, 0.82f),
            waistDepth = dimension(1f, listOf("waist depth", "عمق الخصر"), listOf("deep waist", "خصر عميق"), listOf("shallow waist", "خصر مسطح")),
            hipWidth = dimension(1f, listOf("hip width", "pelvis width", "عرض الحوض", "عرض الوركين"), listOf("wide hips", "broad hips", "wide pelvis", "وركان عريضان", "حوض عريض"), listOf("narrow hips", "narrow pelvis", "وركان ضيقان", "حوض ضيق"), 1.2f, 0.84f),
            hipDepth = dimension(1f, listOf("hip depth", "pelvis depth", "عمق الحوض"), listOf("deep pelvis", "حوض عميق"), listOf("shallow pelvis", "حوض مسطح")),
            upperArmLength = dimension(1f, listOf("upper arm length", "طول العضد"), listOf("long upper arms", "عضد طويل"), listOf("short upper arms", "عضد قصير")),
            forearmLength = dimension(1f, listOf("forearm length", "طول الساعد"), listOf("long forearms", "ساعد طويل"), listOf("short forearms", "ساعد قصير")),
            upperArmWidth = dimension(1f, listOf("upper arm width", "عرض العضد"), listOf("thick upper arms", "عضد عريض"), listOf("thin upper arms", "عضد نحيف")),
            forearmWidth = dimension(1f, listOf("forearm width", "عرض الساعد"), listOf("thick forearms", "ساعد عريض"), listOf("thin forearms", "ساعد نحيف")),
            upperLegLength = dimension(1f, listOf("thigh length", "upper leg length", "طول الفخذ"), listOf("long thighs", "فخذ طويل"), listOf("short thighs", "فخذ قصير")),
            lowerLegLength = dimension(1f, listOf("lower leg length", "shin length", "طول أسفل الساق"), listOf("long lower legs", "ساق سفلية طويلة"), listOf("short lower legs", "ساق سفلية قصيرة")),
            thighWidth = dimension(1f, listOf("thigh width", "عرض الفخذ"), listOf("thick thighs", "فخذان عريضان"), listOf("thin thighs", "فخذان نحيفان")),
            calfWidth = dimension(1f, listOf("calf width", "عرض السمانة"), listOf("thick calves", "سمانة عريضة"), listOf("thin calves", "سمانة نحيفة")),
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
            muscularity = composition(
                0.35f,
                listOf("muscularity", "muscle mass", "muscle level", "الكتلة العضلية", "نسبة العضلات", "مستوى العضلات"),
                listOf("muscular", "bodybuilder", "highly muscular", "عضلي", "مفتول العضلات", "كتلة عضلية كبيرة"),
                0.82f,
                listOf("slim build", "lean build", "نحيف البنية", "رشيق البنية"),
                0.12f
            ),
            bodyFat = composition(
                0.25f,
                listOf("body fat", "fat mass", "fat level", "نسبة الدهون", "الدهون", "مستوى الدهون"),
                listOf("stocky", "heavyset", "heavy build", "ممتلئ الجسم", "بدين", "دهون مرتفعة"),
                0.72f,
                listOf("lean build", "slim build", "lean physique", "slim physique", "نحيف البنية", "قليل الدهون"),
                0.12f
            )
        )
        val morphAliases = mapOf(
            "jaw_width" to listOf("jaw width", "عرض الفك"),
            "cheek_fullness" to listOf("cheek fullness", "full cheeks", "امتلاء الخدين"),
            "cheekbone_prominence" to listOf("cheekbone prominence", "بروز عظمتي الوجنتين"),
            "chin_projection" to listOf("chin projection", "بروز الذقن"),
            "chin_width" to listOf("chin width", "عرض الذقن"),
            "nose_width" to listOf("nose width", "عرض الأنف"),
            "nose_length" to listOf("nose length", "طول الأنف"),
            "nose_bridge" to listOf("nose bridge", "جسر الأنف"),
            "lip_fullness" to listOf("lip fullness", "امتلاء الشفاه"),
            "eye_spacing" to listOf("eye spacing", "المسافة بين العينين"),
            "eye_size" to listOf("eye size", "حجم العينين"),
            "brow_prominence" to listOf("brow prominence", "بروز الحاجبين"),
            "forehead_height" to listOf("forehead height", "ارتفاع الجبهة"),
            "head_width" to listOf("head shape width", "عرض الرأس"),
            "neck_thickness" to listOf("neck thickness", "سماكة الرقبة"),
            "shoulder_mass" to listOf("shoulder mass", "كتلة الكتفين"),
            "chest_volume" to listOf("chest volume", "حجم الصدر"),
            "waist_width" to listOf("waist shape width", "عرض الخصر"),
            "belly_fullness" to listOf("belly fullness", "امتلاء البطن"),
            "hip_width" to listOf("hip shape width", "عرض الوركين"),
            "glute_volume" to listOf("glute volume", "حجم الأرداف"),
            "upper_arm_volume" to listOf("upper arm volume", "حجم العضد"),
            "forearm_volume" to listOf("forearm volume", "حجم الساعد"),
            "thigh_volume" to listOf("thigh volume", "حجم الفخذ"),
            "calf_volume" to listOf("calf volume", "حجم السمانة")
        )
        val facialArabicAliases = mapOf(
            "eye_width" to listOf("عرض العينين"),
            "eye_height" to listOf("ارتفاع العينين"),
            "eye_depth" to listOf("عمق العينين"),
            "eye_tilt" to listOf("ميل العينين"),
            "left_eye_width" to listOf("عرض العين اليسرى"),
            "right_eye_width" to listOf("عرض العين اليمنى"),
            "left_eye_height" to listOf("ارتفاع العين اليسرى"),
            "right_eye_height" to listOf("ارتفاع العين اليمنى"),
            "upper_eyelid_fullness" to listOf("امتلاء الجفن العلوي"),
            "lower_eyelid_fullness" to listOf("امتلاء الجفن السفلي"),
            "eyelid_opening" to listOf("فتحة الجفن", "اتساع فتحة العين"),
            "brow_height" to listOf("ارتفاع الحاجبين"),
            "brow_angle" to listOf("زاوية الحاجبين", "ميل الحاجبين"),
            "brow_thickness" to listOf("سماكة الحاجبين"),
            "left_brow_height" to listOf("ارتفاع الحاجب الأيسر"),
            "right_brow_height" to listOf("ارتفاع الحاجب الأيمن"),
            "nose_bridge_width" to listOf("عرض جسر الأنف"),
            "nose_bridge_projection" to listOf("بروز جسر الأنف"),
            "nose_tip_projection" to listOf("بروز طرف الأنف"),
            "nose_tip_rotation" to listOf("زاوية طرف الأنف"),
            "nostril_width" to listOf("عرض فتحتي الأنف"),
            "nostril_flare" to listOf("اتساع فتحتي الأنف"),
            "mouth_width" to listOf("عرض الفم"),
            "upper_lip_fullness" to listOf("امتلاء الشفة العليا"),
            "lower_lip_fullness" to listOf("امتلاء الشفة السفلى"),
            "mouth_corner_angle" to listOf("زاوية طرفي الفم", "ارتفاع زوايا الفم"),
            "mouth_corner_drop" to listOf("انخفاض زوايا الفم", "تدلي طرفي الفم"),
            "philtrum_length" to listOf("طول النثرة", "طول المنطقة بين الأنف والشفة"),
            "jaw_angle" to listOf("زاوية الفك"),
            "chin_height" to listOf("ارتفاع الذقن"),
            "temple_width" to listOf("عرض الصدغين")
        )
        val expandedMorphAliases = morphAliases.toMutableMap()
        MorphTargets.definitions.filter { it.category == "Face" }.forEach { target ->
            expandedMorphAliases[target.id] = expandedMorphAliases[target.id].orEmpty() +
                target.label.lowercase() + facialArabicAliases[target.id].orEmpty()
        }
        val morphWeights = expandedMorphAliases.mapNotNull { (id, aliases) ->
            val labels = aliases.joinToString("|") { Regex.escape(it) }
            val pattern = Regex("(?:$labels)\\s*(?:weight|strength|[:=]|بمقدار)?\\s*(0(?:\\.\\d+)?|1(?:\\.0+)?)", RegexOption.IGNORE_CASE)
            val value = pattern.findAll(source).lastOrNull()?.groupValues?.getOrNull(1)?.toFloatOrNull()
            value?.let { id to it.coerceIn(0f, 1f) }
        }.toMap()
        return GameSpec(
            title = title, theme = theme, laneCount = lanes.coerceIn(3, 5),
            startSpeed = speed, obstacles = obstacles, originalPrompt = source,
            characterStyle = style, characterClothing = clothing, characterSkinTone = skin,
            characterHairStyle = hairStyle, characterHairColor = hairColor, characterOutfitStyle = outfitStyle,
            bodyProportions = bodyProportions, morphWeights = morphWeights
        )
    }
}
