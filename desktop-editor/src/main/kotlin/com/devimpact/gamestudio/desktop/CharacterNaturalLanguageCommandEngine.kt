package com.devimpact.gamestudio.desktop

import com.devimpact.gamestudio.core.*

data class CharacterCommandIntent(
    val domain: String, val operation: String, val target: String,
    val amount: Float? = null, val color: Float3? = null,
    val unit: String? = null, val side: String = "both"
)
data class CharacterCommandExecutionResult(val accepted: Boolean, val message: String, val intent: CharacterCommandIntent? = null)

/** Deterministic bilingual command engine. It mutates only the supplied isolated character scene. */
object CharacterNaturalLanguageCommandEngine {
    private val numberPattern = Regex("""(-?\d+(?:[.,]\d+)?)\s*(%|mm|cm|deg|degrees|درجة|درجات)?""")
    private fun norm(value: String): String {
        val digits = value.map { ch -> when (ch) {
            in '٠'..'٩' -> ('0'.code + ch.code - '٠'.code).toChar()
            in '۰'..'۹' -> ('0'.code + ch.code - '۰'.code).toChar()
            else -> ch
        } }.joinToString("")
        return digits.lowercase().replace(Regex("[\\u064B-\\u065F\\u0670]"), "")
            .replace('أ','ا').replace('إ','ا').replace('آ','ا').replace('ى','ي').replace('ة','ه')
            .replace('ؤ','و').replace('ئ','ي').replace('ـ',' ')
            .replace(Regex("[،؛]"), " ").replace(Regex("\\s+"), " ").trim()
    }
    private fun has(t: String, vararg words: String) = words.any(t::contains)
    private fun numeric(t: String): Pair<Float,String?>? {
        val m = numberPattern.find(t) ?: return null
        return (m.groupValues[1].replace(',','.').toFloatOrNull() ?: return null) to m.groupValues.getOrNull(2)?.ifBlank { null }
    }
    private fun color(t: String): Float3? = when {
        has(t,"black","اسود") -> Float3(.015f,.012f,.01f)
        has(t,"brown","بني","اسمر") -> Float3(.22f,.09f,.035f)
        has(t,"blue","ازرق") -> Float3(.04f,.22f,.85f)
        has(t,"green","اخضر") -> Float3(.08f,.48f,.18f)
        has(t,"red","احمر") -> Float3(.75f,.04f,.035f)
        has(t,"blonde","اشقر") -> Float3(.72f,.52f,.18f)
        has(t,"white","ابيض") -> Float3(.92f,.92f,.92f)
        has(t,"grey","gray","رمادي") -> Float3(.35f,.35f,.35f)
        else -> null
    }
    private fun sign(t: String) = if (has(t,"smaller","narrower","shorter","reduce","decrease","less","lower","قلل","صغر","اخفض","انقص","اقصر","اضيق")) -1f else 1f
    private fun geoAmount(t: String, n: Pair<Float,String?>?): Float {
        val m = when {
            n == null -> if (has(t,"slightly","a little","قليلا","بشكل بسيط")) .12f else .2f
            n.second == "%" -> (n.first/25f).coerceIn(.04f,1f)
            n.second == "mm" -> (n.first/8f).coerceIn(.04f,1f)
            n.second == "cm" -> (n.first/.8f).coerceIn(.04f,1f)
            else -> (kotlin.math.abs(n.first)/100f).coerceIn(.04f,1f)
        }
        return m * sign(t)
    }
    fun parse(raw: String): CharacterCommandIntent? {
        val t=norm(raw); if(t.isBlank()) return null
        val n=numeric(t); val v=n?.first; val pct=n?.second=="%"
        val side=when {
            has(t,"left","يسار","اليسرى","الايسر") -> "left"
            has(t,"right","يمين","اليمنى","الايمن") -> "right"
            else -> "both"
        }
        if(has(t,"hair","شعر")) {
            val shade=color(t)
            return when {
                shade!=null -> CharacterCommandIntent("hair","color","hair",color=shade)
                has(t,"longer","lengthen","length","اطول","طول الشعر","زد طول") ->
                    CharacterCommandIntent("hair","length","hair",(v?.div(100f)?:.1f)*sign(t))
                has(t,"shorter","shorten","اقصر","قصر الشعر") ->
                    CharacterCommandIntent("hair","length","hair",-(v?.div(100f)?:.1f))
                has(t,"backward","comb back","للخلف","الى الخلف") -> CharacterCommandIntent("hair","flow","hair")
                else -> null
            }
        }

        if (has(t, "zygomaticus", "الوجنيه الكبرى", "الوجنية الكبرى", "orbicularis oculi", "الدويريه للعين", "الدويرية للعين", "frontalis", "عضله الجبهه", "عضلة الجبهة", "orbicularis oris", "الدويريه للفم", "الدويرية للفم", "corrugator", "المقطبه", "المقطبة", "depressor anguli", "خافضه زاويه الفم", "خافضة زاوية الفم")) {
            val muscleId = when {
                has(t, "zygomaticus major", "الوجنيه الكبرى", "الوجنية الكبرى") -> "zygomaticus_major"
                has(t, "orbicularis oculi", "الدويريه للعين", "الدويرية للعين") -> "orbicularis_oculi"
                has(t, "orbicularis oris", "الدويريه للفم", "الدويرية للفم") -> "orbicularis_oris"
                has(t, "frontalis", "عضله الجبهه", "عضلة الجبهة") -> "frontalis"
                has(t, "corrugator", "المقطبه", "المقطبة") -> "corrugator_supercilii"
                else -> "depressor_anguli_oris"
            }
            return CharacterCommandIntent("facial-muscle", "activation", muscleId, when {
                has(t, "relax", "release", "ارخ", "استرخ") -> 0f
                v != null && pct -> (v / 100f).coerceIn(0f, 1f)
                else -> 1f
            }, side = side)
        }
        if (has(t, "smile", "ابتسم", "ابتسامه", "ابتسامة", "frown", "عبوس", "surprise", "مفاجاه", "مفاجأة", "eye closure", "اغلق العين", "أغلق العين", "lip pucker", "ضم الشفتين")) {
            val expression = when {
                has(t, "smile", "ابتسم", "ابتسامه", "ابتسامة") -> "smile"
                has(t, "frown", "عبوس") -> "frown"
                has(t, "surprise", "مفاجاه", "مفاجأة") -> "surprise"
                has(t, "eye closure", "اغلق العين", "أغلق العين") -> "eye_closure"
                else -> "lip_pucker"
            }
            return CharacterCommandIntent("facial-muscle", "expression", expression, (v?.div(100f) ?: 1f).coerceIn(0f, 1f), side = side)
        }

        if(has(t,"masseter","temporalis","pterygoid","digastric","الماضغه","الصدغيه","الجناحيه","ذات البطنين","عضله","عضلات")) {
            val id=when {
                has(t,"masseter","الماضغه")->"masseter"
                has(t,"temporalis","الصدغيه")->"temporalis"
                has(t,"medial pterygoid","الجناحيه الانسيه")->"medial_pterygoid"
                has(t,"lateral pterygoid","الجناحيه الوحشيه")->"lateral_pterygoid"
                has(t,"digastric","ذات البطنين")->"digastric"
                else->return CharacterCommandIntent("muscle","unsupported","facial-muscle")
            }
            val activation=when {
                has(t,"relax","release","ارخ","استرخ")->0f
                v!=null && pct->(v/100f).coerceIn(0f,1f)
                else->1f
            }
            return CharacterCommandIntent("muscle","activation",id,activation,side=side)
        }
        if(has(t,"material","skin","roughness","metallic","glossy","glossier","shinier","smoother","rougher","matte","بشره","جلد","خشونه","اخشن","انعم","خامة","لامع","مطفي")) {
            val shade=color(t)
            return when {
                shade!=null->CharacterCommandIntent("material","color","skin",color=shade)
                has(t,"roughness","rougher","smoother","shinier","glossier","خشونه","اخشن","انعم","matte","مطفي")->CharacterCommandIntent("material","roughness","skin",geoAmount(t,n)*if(has(t,"glossy","glossier","shinier","smoother","لامع","انعم"))-1f else 1f)
                has(t,"metallic","metalness")->CharacterCommandIntent("material","metallic","skin",(v?.div(100f)?:.1f)*sign(t))
                else->null
            }
        }
        if(has(t,"nose","انف")) {
            val target=when {
                has(t,"nostril","nostrils","منخر","فتحه الانف","فتحتي الانف")->"nostril-width"
                has(t,"bridge","جسر")->"nose-bridge"
                has(t,"projection","protrusion","tip","طرف","بروز","بارز")->"nose-projection"
                else->"nose-width"
            }
            return CharacterCommandIntent("nose","deform",target,geoAmount(t,n),side=side)
        }
        if(has(t,"eyes","eye","عين","عيون")) {
            val target=when {
                has(t,"spacing","distance","apart","المسافه","التباعد","بين العينين")->"eye-spacing"
                has(t,"height","higher","lower","ارتفاع","ارفع العين")->"eye-height"
                has(t,"size","bigger","larger","smaller","حجم","اكبر","اصغر")->"eye-size"
                else->return null
            }
            return CharacterCommandIntent("eyes","deform",target,geoAmount(t,n),side=side)
        }
        if(has(t,"jaw","mandible","فك","الفك")) {
            if(has(t,"open","opening","افتح","فتح")) return CharacterCommandIntent("jaw","open","mandible",(v?:15f).coerceIn(0f,35f),unit="degrees")
            if(has(t,"close","اغلق","اقفل")) return CharacterCommandIntent("jaw","open","mandible",0f,unit="degrees")
            if(has(t,"angle","زاويه")) return CharacterCommandIntent("jaw","unsupported","jaw-angle")
            return CharacterCommandIntent("jaw","deform","jaw-width",geoAmount(t,n))
        }
        if(has(t,"face","وجه","cheek","خد","وجنه","chin","ذقن","forehead","جبهه","lips","شفاه","شفه")) {
            val target=when {
                has(t,"cheekbone","cheek bone","عظم الخد","عظام الخد")->"cheekbone"
                has(t,"cheek","خد","وجنه")->"cheek"
                has(t,"chin","ذقن") && has(t,"width","عرض")->"chin-width"
                has(t,"chin","ذقن")->"chin"
                has(t,"forehead","جبهه")->"forehead"
                has(t,"lip","شفاه","شفه")->"lips"
                has(t,"length","longer","shorter","طول","اطول","اقصر")->"face-length"
                else->"face-width"
            }
            return CharacterCommandIntent("face","deform",target,geoAmount(t,n),side=side)
        }
        return null
    }

    fun execute(raw: String, scene: GameObjectScene, id: String?): CharacterCommandExecutionResult {
        if(id.isNullOrBlank()) return CharacterCommandExecutionResult(false,"Select a character before issuing a command.")
        val character=scene.find(id)?.takeIf { it.type==GameObjectType.CHARACTER && it.parentId==null }
            ?: return CharacterCommandExecutionResult(false,"Selected character root is not present in the isolated session.")
        val command=parse(raw) ?: return CharacterCommandExecutionResult(false,"Unknown or unsupported command. Specify a supported face, nose, eye, jaw, masticatory-muscle, material or groomed-hair operation.")
        return try {
            when(command.domain) {
                "face","nose","eyes" -> {
                    val control=when(command.target) {
                        "face-width"->CharacterMeshControl.HEAD_WIDTH
                        "face-length"->CharacterMeshControl.FACE_LENGTH
                        "cheek"->CharacterMeshControl.CHEEK_FULLNESS
                        "cheekbone"->CharacterMeshControl.CHEEKBONE_PROMINENCE
                        "chin"->CharacterMeshControl.CHIN_PROJECTION
                        "chin-width"->CharacterMeshControl.CHIN_WIDTH
                        "forehead"->CharacterMeshControl.FOREHEAD_HEIGHT
                        "lips"->CharacterMeshControl.LIP_FULLNESS
                        "nose-width"->CharacterMeshControl.NOSE_WIDTH
                        "nose-projection"->CharacterMeshControl.NOSE_PROJECTION
                        "nose-bridge"->CharacterMeshControl.NOSE_BRIDGE_HEIGHT
                        "nostril-width"->CharacterMeshControl.NOSTRIL_WIDTH
                        "eye-spacing"->CharacterMeshControl.EYE_SPACING
                        "eye-size"->CharacterMeshControl.EYE_SIZE
                        "eye-height"->CharacterMeshControl.EYE_HEIGHT
                        "jaw-width"->CharacterMeshControl.JAW_WIDTH
                        else->error("Unsupported geometric target: "+command.target)
                    }
                    val before=character.editableMesh?:error("Character has no editable mesh.")
                    val after=scene.deformCharacterMesh(id,mapOf(control to (command.amount?:.2f)),command.side)
                    require(after.vertices!=before.vertices) { "The requested control produced no geometric change." }
                    CharacterCommandExecutionResult(true,"Applied "+command.target+" deformation to "+after.vertices.size+" vertices; mesh topology was retained.",command)
                }
                "jaw" -> {
                    if(command.operation=="deform") {
                        val before=character.editableMesh?:error("Character has no editable mesh.")
                        val after=scene.deformCharacterMesh(id,mapOf(CharacterMeshControl.JAW_WIDTH to (command.amount?:.2f)),command.side)
                        require(after.vertices!=before.vertices) { "Jaw width produced no geometric change." }
                        CharacterCommandExecutionResult(true,"Applied localized jaw-width deformation.",command)
                    } else {
                        require(command.operation=="open") { "Unsupported jaw operation." }
                        if(character.mandibleRig==null) scene.generateMandibleRig(id)
                        val rig=character.mandibleRig?:error("Mandible rig generation failed.")
                        val before=character.editableMesh?.vertices?:error("Character has no editable mesh.")
                        val fraction=Math.toRadians((command.amount?:15f).toDouble()).toFloat()/rig.maximumOpeningRadians
                        scene.setMandibleControls(id,character.mandibleControls.copy(opening=fraction.coerceIn(0f,1f)))
                        require(character.editableMesh?.vertices!=before) { "Jaw motion produced no geometry change." }
                        CharacterCommandExecutionResult(true,"Applied bilateral mandible opening through the TMJ rig.",command)
                    }
                }

                "facial-muscle" -> {
                    val before = character.editableMesh ?: error("Character has no editable mesh.")
                    val after = if (command.operation == "expression") {
                        scene.applyFacialMuscleExpression(id, command.target, command.amount ?: 1f)
                    } else {
                        val state = character.facialMuscles ?: error("Author and attach the requested facial muscles before activation.")
                        val candidates = state.muscles.filter { muscle ->
                            muscle.id.startsWith(command.target) && (command.side == "both" || muscle.side == command.side || muscle.side == "both")
                        }
                        require(candidates.isNotEmpty()) { "No authored ${command.target} muscle attachment exists for the requested side." }
                        var result = before
                        candidates.forEach { muscle -> result = scene.setFacialMuscleActivation(id, muscle.id, command.amount ?: 1f) }
                        result
                    }
                    require(after.vertices != before.vertices) { "Facial muscle activation produced no geometric change." }
                    CharacterCommandExecutionResult(true, "Applied ${command.target} facial muscle operation to ${after.vertices.size} vertices; mesh topology was retained.", command)
                }

                "muscle" -> {
                    require(command.operation=="activation") { "This muscle is not connected to an executable rig." }
                    require(command.side=="both") { "The current mandible muscle solver does not expose independent left/right muscle channels." }
                    if(character.mandibleRig==null) scene.generateMandibleRig(id)
                    scene.setMandibleMuscleActivation(id,command.target,command.amount?:0f)
                    scene.setMandibleMuscleDrivenMode(id,true)
                    CharacterCommandExecutionResult(true,"Updated "+command.target+" activation to "+(((command.amount?:0f)*100f).toInt())+"% through the mandible muscle solver.",command)
                }
                "material" -> {
                    val current=character.material?:error("Character has no editable Material Component.")
                    val updated=when(command.operation) {
                        "color"->current.copy(color=command.color?:error("Unsupported material color."))
                        "roughness"->current.copy(roughness=(current.roughness+(command.amount?:.1f)*.25f).coerceIn(.05f,1f))
                        "metallic"->current.copy(metallic=(current.metallic+(command.amount?:.1f)).coerceIn(0f,1f))
                        else->error("Unsupported material operation.")
                    }
                    require(updated!=current) { "Requested material value is already active or at its limit." }
                    character.material=updated
                    character.characterMaterialSet?.let { set ->
                        if(command.operation=="color") character.characterMaterialSet=set.copy(layers=set.layers.map { layer ->
                            if(layer.materialName.contains("skin",true)||layer.materialName.contains("face",true)) layer.copy(color=command.color!!) else layer
                        })
                    }
                    CharacterCommandExecutionResult(true,"Updated persistent PBR material data on the selected character.",command)
                }
                "hair" -> {
                    val current=character.hairGroom?:error("No Hair Groom Component is attached to this character.")
                    val next=when(command.operation) {
                        "color"->{val c=command.color?:error("Unsupported hair color.");current.copy(settings=current.settings.copy(colorR=c.x,colorG=c.y,colorB=c.z))}
                        "length"->{
                            require(current.guides.isNotEmpty()) { "Hair groom has no editable guides." }
                            val fraction=(command.amount?:.1f).coerceIn(-.8f,1.5f)
                            val factor=(1f+fraction).coerceIn(.2f,2.5f)
                            current.copy(settings=current.settings.copy(length=(current.settings.length*factor).coerceIn(.02f,1.2f)),
                                guides=current.guides.map { it.copy(length=(it.length*factor).coerceIn(.005f,1.5f) ) })
                        }
                        "flow"->HairGrooming.setFlowDirection(current,Vec3(0f,.05f,-1f))
                        else->error("Unsupported hair grooming operation.")
                    }
                    require(next!=current) { "Requested hair setting is already active." }
                    scene.setHairGrooming(id,next)
                    CharacterCommandExecutionResult(true,"Updated persistent hair grooming data for "+next.guides.size+" guides.",command)
                }
                else->error("Unsupported command domain.")
            }
        } catch(failure: Exception) {
            CharacterCommandExecutionResult(false,"Command rejected: "+(failure.message?:failure.javaClass.simpleName),command)
        }
    }
}
