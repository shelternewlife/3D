package com.devimpact.gamestudio.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class MilitaryModelCategory { SOLDIER, EQUIPMENT, WEAPON }

data class MilitaryModelAsset(
    val id: String,
    val displayName: String,
    val category: MilitaryModelCategory,
    val description: String,
    val tags: Set<String>,
    val generatedAtRuntime: Boolean = true
) {
    init {
        require(id.isNotBlank() && displayName.isNotBlank() && description.isNotBlank())
        require(tags.isNotEmpty())
    }
}

enum class MilitarySoldierArchetype { INFANTRY, RECON, MEDIC, HEAVY }

/**
 * Built-in military model library. Entries resolve to actual indexed geometry or a complete
 * procedural glTF character; this is not a thumbnail/name-only catalog.
 *
 * Weapon entries reuse WeaponCatalog definitions and WeaponModeling geometry.
 * Equipment entries produce editable triangle meshes with per-kind geometry and materials.
 */
object MilitaryModelLibrary {
    private val soldiers = listOf(
        MilitaryModelAsset("soldier-infantry", "Infantry Soldier", MilitaryModelCategory.SOLDIER,
            "Realistic humanoid soldier base with field-green uniform.", setOf("human", "infantry", "uniform")),
        MilitaryModelAsset("soldier-recon", "Recon Soldier", MilitaryModelCategory.SOLDIER,
            "Realistic lightweight reconnaissance character.", setOf("human", "recon", "scout")),
        MilitaryModelAsset("soldier-medic", "Combat Medic", MilitaryModelCategory.SOLDIER,
            "Realistic field medic character with high-visibility medical accents.", setOf("human", "medic", "support")),
        MilitaryModelAsset("soldier-heavy", "Heavy Infantry", MilitaryModelCategory.SOLDIER,
            "Broad-proportioned heavy infantry character.", setOf("human", "heavy", "armor"))
    )

    private val equipment = InfantryEquipmentKind.values().map { kind ->
        MilitaryModelAsset("equipment-${kind.name.lowercase().replace('_', '-')}",
            kind.name.lowercase().replace('_', ' ').replaceFirstChar { it.uppercase() },
            MilitaryModelCategory.EQUIPMENT,
            "Editable procedural 3D geometry for ${kind.name.lowercase().replace('_', ' ')}.",
            setOf("equipment", kind.slot.name.lowercase(), kind.name.lowercase()))
    }

    private val weapons = WeaponCatalog.all().map { definition ->
        MilitaryModelAsset("weapon-${definition.id}", definition.displayName, MilitaryModelCategory.WEAPON,
            "Editable procedural mesh backed by the ${definition.weaponClass.name.lowercase()} gameplay definition.",
            setOf("weapon", definition.weaponClass.name.lowercase(), definition.damageType.name.lowercase()))
    }

    private val catalog = (soldiers + equipment + weapons).associateBy { it.id }

    fun all(): List<MilitaryModelAsset> = catalog.values.sortedWith(
        compareBy<MilitaryModelAsset> { it.category.ordinal }.thenBy { it.displayName }
    )

    fun find(id: String): MilitaryModelAsset? = catalog[id]

    fun search(query: String, category: MilitaryModelCategory? = null): List<MilitaryModelAsset> {
        val term = query.trim()
        return all().filter { asset ->
            (category == null || asset.category == category) &&
                (term.isEmpty() || asset.displayName.contains(term, true) ||
                    asset.id.contains(term, true) || asset.tags.any { it.contains(term, true) })
        }
    }

    /** Returns a complete multi-primitive humanoid glTF model, not a proxy mesh. */
    fun buildSoldier(id: String): GltfModel {
        val asset = catalog[id] ?: error("Unknown military model: $id")
        require(asset.category == MilitaryModelCategory.SOLDIER) { "The selected asset is not a soldier." }
        val clothing = when (id) {
            "soldier-recon" -> CharacterClothing.BLACK
            "soldier-medic" -> CharacterClothing.WHITE
            "soldier-heavy" -> CharacterClothing.GREEN
            else -> CharacterClothing.GREEN
        }
        val proportions = when (id) {
            "soldier-heavy" -> HumanBodyProportions(shoulderWidth = 1.18f, chestWidth = 1.12f, armLength = 1.04f)
            "soldier-recon" -> HumanBodyProportions(height = 1.76f, shoulderWidth = 0.96f)
            "soldier-medic" -> HumanBodyProportions(height = 1.72f)
            else -> HumanBodyProportions()
        }
        return ProceduralCharacterGenerator.create(
            style = CharacterStyle.REALISTIC,
            clothing = clothing,
            hairStyle = CharacterHairStyle.SHORT,
            outfitStyle = CharacterOutfitStyle.CASUAL,
            bodyProportions = proportions
        )
    }

    /** Creates an editable mesh and material for one real equipment catalog entry. */
    fun buildEquipment(id: String, bodyHeight: Float = 1.8f): Pair<EditableMesh, MaterialComponent> {
        val asset = catalog[id] ?: error("Unknown military model: $id")
        require(asset.category == MilitaryModelCategory.EQUIPMENT) { "The selected asset is not equipment." }
        require(bodyHeight.isFinite() && bodyHeight in 0.5f..3.0f)
        val kind = InfantryEquipmentKind.valueOf(id.removePrefix("equipment-").uppercase().replace('-', '_'))
        return EquipmentMeshBuilder.build(kind, bodyHeight) to equipmentMaterial(kind)
    }

    /** Creates the same editable geometry used by the weapon modeling subsystem. */
    fun buildWeapon(id: String): Pair<EditableMesh, MaterialComponent> {
        val asset = catalog[id] ?: error("Unknown military model: $id")
        require(asset.category == MilitaryModelCategory.WEAPON) { "The selected asset is not a weapon." }
        val definition = WeaponCatalog.find(id.removePrefix("weapon-")) ?: error("Weapon definition is missing.")
        return WeaponModeling.build(definition) to WeaponModeling.material(definition)
    }

    /** Instantiates generated equipment as a real editable child object in the scene graph. */
    fun attachEquipment(
        scene: GameObjectScene,
        characterId: String,
        assetId: String,
        bodyHeight: Float = 1.8f
    ): GameObject {
        val character = scene.find(characterId) ?: error("Character not found.")
        require(character.type == GameObjectType.CHARACTER && character.character != null) {
            "Military equipment can only be attached to a character object."
        }
        val asset = catalog[assetId] ?: error("Unknown military model: $assetId")
        require(asset.category == MilitaryModelCategory.EQUIPMENT) { "The selected asset is not equipment." }
        val kind = InfantryEquipmentKind.valueOf(assetId.removePrefix("equipment-").uppercase().replace('-', '_'))
        val (mesh, material) = buildEquipment(assetId, bodyHeight)
        val item = scene.create(GameObjectType.CUBE, "military-${kind.name.lowercase()}-$characterId", characterId)
        item.editableMesh = mesh
        item.material = material
        item.mesh = MeshComponent(GameObjectType.CUBE, material.color)
        item.collider = null
        item.transform = ObjectTransform(position = when (kind.slot) {
            InfantryEquipmentSlot.HEAD -> Float3(0f, bodyHeight * .88f, .02f)
            InfantryEquipmentSlot.BODY -> Float3(0f, bodyHeight * .54f, 0f)
            InfantryEquipmentSlot.HANDS -> Float3(.22f, bodyHeight * .48f, .04f)
            InfantryEquipmentSlot.BACK -> Float3(0f, bodyHeight * .52f, -.22f)
            InfantryEquipmentSlot.SPECIAL -> Float3(-.22f, bodyHeight * .52f, .04f)
        })
        return item
    }

    /** Instantiates an editable weapon mesh and persists its hand attachment metadata. */
    fun attachWeapon(scene: GameObjectScene, characterId: String, assetId: String): GameObject {
        val character = scene.find(characterId) ?: error("Character not found.")
        require(character.type == GameObjectType.CHARACTER && character.character != null) {
            "Weapons can only be attached to a character object."
        }
        val asset = catalog[assetId] ?: error("Unknown military model: $assetId")
        require(asset.category == MilitaryModelCategory.WEAPON) { "The selected asset is not a weapon." }
        val definition = WeaponCatalog.find(assetId.removePrefix("weapon-")) ?: error("Weapon definition is missing.")
        val (mesh, material) = buildWeapon(assetId)
        val item = scene.create(GameObjectType.CUBE, "military-weapon-${definition.id}", characterId)
        item.editableMesh = mesh
        item.material = material
        item.mesh = MeshComponent(GameObjectType.CUBE, material.color)
        item.collider = null
        item.weaponAttachment = WeaponAttachmentComponent(
            definitionId = definition.id,
            displayName = definition.displayName,
            characterId = characterId,
            boneName = WeaponModeling.defaultBone(),
            offset = WeaponModeling.defaultOffset(definition.weaponClass),
            rotationDegrees = WeaponModeling.defaultRotation(definition.weaponClass)
        )
        return item
    }

    private fun equipmentMaterial(kind: InfantryEquipmentKind): MaterialComponent {
        val green = Float3(0.19f, 0.24f, 0.16f)
        val dark = Float3(0.075f, 0.09f, 0.075f)
        val metal = Float3(0.34f, 0.37f, 0.35f)
        val color = when (kind) {
            InfantryEquipmentKind.HELMET, InfantryEquipmentKind.BODY_ARMOR,
            InfantryEquipmentKind.CAMOUFLAGE, InfantryEquipmentKind.BACKPACK -> green
            InfantryEquipmentKind.EYE_PROTECTION, InfantryEquipmentKind.NIGHT_VISION,
            InfantryEquipmentKind.BINOCULARS, InfantryEquipmentKind.HEADLAMP -> dark
            InfantryEquipmentKind.COMPASS, InfantryEquipmentKind.MULTITOOL,
            InfantryEquipmentKind.DETECTOR, InfantryEquipmentKind.RANGEFINDER -> metal
            InfantryEquipmentKind.MEDICAL_KIT -> Float3(0.72f, 0.12f, 0.1f)
            InfantryEquipmentKind.RADIO, InfantryEquipmentKind.RADIO_JAMMER -> Float3(0.12f, 0.16f, 0.13f)
            else -> Float3(0.25f, 0.21f, 0.15f)
        }
        return MaterialComponent(color, metallic = if (color == metal) 0.62f else 0.08f, roughness = 0.78f)
    }
}

private object EquipmentMeshBuilder {
    private class Builder {
        val vertices = mutableListOf<Float3>()
        val indices = mutableListOf<Int>()

        fun triangle(a: Int, b: Int, c: Int) { indices += a; indices += b; indices += c }

        fun box(center: Float3, size: Float3) {
            require(size.x > 0f && size.y > 0f && size.z > 0f)
            val x = size.x * .5f; val y = size.y * .5f; val z = size.z * .5f
            val base = vertices.size
            vertices += listOf(
                Float3(center.x-x, center.y-y, center.z-z), Float3(center.x+x, center.y-y, center.z-z),
                Float3(center.x+x, center.y+y, center.z-z), Float3(center.x-x, center.y+y, center.z-z),
                Float3(center.x-x, center.y-y, center.z+z), Float3(center.x+x, center.y-y, center.z+z),
                Float3(center.x+x, center.y+y, center.z+z), Float3(center.x-x, center.y+y, center.z+z)
            )
            val faces = listOf(
                intArrayOf(0,2,1,0,3,2), intArrayOf(4,5,6,4,6,7),
                intArrayOf(0,1,5,0,5,4), intArrayOf(3,7,6,3,6,2),
                intArrayOf(0,4,7,0,7,3), intArrayOf(1,2,6,1,6,5)
            )
            faces.forEach { f -> triangle(base+f[0],base+f[1],base+f[2]); triangle(base+f[3],base+f[4],base+f[5]) }
        }

        fun cylinder(center: Float3, radius: Float, height: Float, sides: Int = 20) {
            require(radius > 0f && height > 0f && sides >= 8)
            val base = vertices.size
            for (y in listOf(-height*.5f, height*.5f)) for (i in 0 until sides) {
                val a = 2.0 * PI * i / sides
                vertices += Float3(center.x + cos(a).toFloat()*radius, center.y+y, center.z + sin(a).toFloat()*radius)
            }
            val bottom = vertices.size; vertices += Float3(center.x,center.y-height*.5f,center.z)
            val top = vertices.size; vertices += Float3(center.x,center.y+height*.5f,center.z)
            for (i in 0 until sides) {
                val n = (i+1)%sides
                triangle(base+i,base+n,base+sides+n); triangle(base+i,base+sides+n,base+sides+i)
                triangle(bottom,base+n,base+i); triangle(top,base+sides+i,base+sides+n)
            }
        }

        fun mesh() = EditableMesh(vertices.toList(), indices.toList())
    }

    fun build(kind: InfantryEquipmentKind, height: Float): EditableMesh {
        val b = Builder()
        val s = height / 1.8f
        when (kind) {
            InfantryEquipmentKind.HELMET -> {
                b.cylinder(Float3(0f,0f,0f), .145f*s, .11f*s, 32)
                b.box(Float3(0f,-.045f*s,.012f*s), Float3(.32f*s,.025f*s,.28f*s))
                b.box(Float3(0f,-.075f*s,0f), Float3(.24f*s,.025f*s,.22f*s))
            }
            InfantryEquipmentKind.BODY_ARMOR, InfantryEquipmentKind.CAMOUFLAGE -> {
                b.box(Float3(0f,0f,0f), Float3(.34f*s,.43f*s,.20f*s))
                b.box(Float3(-.19f*s,.06f*s,0f), Float3(.09f*s,.25f*s,.18f*s))
                b.box(Float3(.19f*s,.06f*s,0f), Float3(.09f*s,.25f*s,.18f*s))
                repeat(4) { i -> b.box(Float3((i-1.5f)*.09f*s,-.12f*s,.112f*s), Float3(.07f*s,.09f*s,.035f*s)) }
            }
            InfantryEquipmentKind.BACKPACK -> {
                b.box(Float3(0f,0f,-.12f*s), Float3(.30f*s,.40f*s,.16f*s))
                repeat(3) { i -> b.box(Float3(0f,(i-1)*.13f*s,-.025f*s), Float3(.32f*s,.035f*s,.18f*s)) }
                b.box(Float3(-.12f*s,0f,.02f*s), Float3(.035f*s,.38f*s,.035f*s))
                b.box(Float3(.12f*s,0f,.02f*s), Float3(.035f*s,.38f*s,.035f*s))
            }
            InfantryEquipmentKind.BINOCULARS, InfantryEquipmentKind.NIGHT_VISION -> {
                repeat(2) { i -> b.cylinder(Float3((i-.5f)*.12f*s,0f,0f),.045f*s,.11f*s,24) }
                b.box(Float3(0f,0f,-.055f*s),Float3(.22f*s,.055f*s,.045f*s))
                if (kind == InfantryEquipmentKind.NIGHT_VISION) b.box(Float3(0f,-.075f*s,0f),Float3(.05f*s,.09f*s,.07f*s))
            }
            InfantryEquipmentKind.EYE_PROTECTION -> {
                repeat(2) { i -> b.box(Float3((i-.5f)*.12f*s,0f,0f),Float3(.105f*s,.07f*s,.025f*s)) }
                b.box(Float3(0f,0f,-.025f*s),Float3(.045f*s,.018f*s,.02f*s))
            }
            InfantryEquipmentKind.RADIO, InfantryEquipmentKind.RADIO_JAMMER -> {
                b.box(Float3(0f,0f,0f),Float3(.13f*s,.23f*s,.065f*s))
                b.cylinder(Float3(.035f*s,.15f*s,0f),.008f*s,.13f*s,10)
                repeat(3) { i -> b.box(Float3(0f,(i-.7f)*.045f*s,.037f*s),Float3(.075f*s,.018f*s,.008f*s)) }
            }
            InfantryEquipmentKind.HEADLAMP -> {
                b.box(Float3(0f,0f,0f),Float3(.19f*s,.045f*s,.045f*s))
                b.cylinder(Float3(0f,-.015f*s,.035f*s),.035f*s,.045f*s,24)
            }
            InfantryEquipmentKind.RESPIRATOR -> {
                b.box(Float3(0f,0f,0f),Float3(.18f*s,.13f*s,.09f*s))
                repeat(2) { i -> b.cylinder(Float3((i-.5f)*.13f*s,-.015f*s,.05f*s),.035f*s,.035f*s,20) }
            }
            InfantryEquipmentKind.GLOVES, InfantryEquipmentKind.BOOTS -> {
                b.box(Float3(0f,0f,0f), if (kind == InfantryEquipmentKind.GLOVES) Float3(.13f*s,.06f*s,.17f*s) else Float3(.13f*s,.12f*s,.25f*s))
                if (kind == InfantryEquipmentKind.BOOTS) b.box(Float3(0f,-.055f*s,.035f*s),Float3(.15f*s,.035f*s,.29f*s))
            }
            InfantryEquipmentKind.COMPASS, InfantryEquipmentKind.GPS, InfantryEquipmentKind.RANGEFINDER,
            InfantryEquipmentKind.DETECTOR -> {
                b.cylinder(Float3(0f,0f,0f),.075f*s,.035f*s,32)
                b.box(Float3(0f,0f,.025f*s),Float3(.10f*s,.012f*s,.012f*s))
                b.box(Float3(0f,0f,-.035f*s),Float3(.035f*s,.018f*s,.02f*s))
            }
            InfantryEquipmentKind.MAP_CASE, InfantryEquipmentKind.MEDICAL_KIT,
            InfantryEquipmentKind.REPAIR_KIT, InfantryEquipmentKind.MULTITOOL -> {
                b.box(Float3(0f,0f,0f),Float3(.19f*s,.16f*s,.08f*s))
                b.box(Float3(0f,.015f*s,.045f*s),Float3(.13f*s,.09f*s,.012f*s))
                if (kind == InfantryEquipmentKind.MEDICAL_KIT) {
                    b.box(Float3(0f,.015f*s,.054f*s),Float3(.025f*s,.10f*s,.008f*s))
                    b.box(Float3(0f,.015f*s,.055f*s),Float3(.10f*s,.025f*s,.008f*s))
                }
            }
            InfantryEquipmentKind.ROPE, InfantryEquipmentKind.CLIMBING_HARNESS -> {
                repeat(3) { i -> b.cylinder(Float3(0f,(i-1)*.045f*s,0f),.065f*s,.025f*s,24) }
                b.box(Float3(0f,-.13f*s,.02f*s),Float3(.25f*s,.035f*s,.035f*s))
            }
            InfantryEquipmentKind.BREACH_TOOL -> {
                b.box(Float3(0f,0f,0f),Float3(.045f*s,.34f*s,.045f*s))
                b.box(Float3(0f,.17f*s,0f),Float3(.20f*s,.055f*s,.055f*s))
                b.box(Float3(0f,-.16f*s,0f),Float3(.09f*s,.05f*s,.07f*s))
            }
        }
        require(b.vertices.isNotEmpty() && b.indices.isNotEmpty()) { "Equipment geometry generation returned an empty mesh." }
        return b.mesh()
    }
}
