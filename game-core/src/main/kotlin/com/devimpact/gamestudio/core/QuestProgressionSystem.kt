package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable
enum class QuestKind { MAIN, SIDE }
@Serializable
enum class QuestStatus { AVAILABLE, ACTIVE, COMPLETED, FAILED }
@Serializable
data class ProgressionQuestObjective(
    val id: String,
    val eventType: String,
    val requiredCount: Int = 1,
    val targetId: String? = null,
    val description: String = ""
) {
    init {
        require(id.isNotBlank() && eventType.isNotBlank() && requiredCount > 0)
        require(targetId?.isNotBlank() != false)
    }
}
@Serializable
data class ProgressionQuestDefinition(
    val id: String,
    val title: String,
    val kind: QuestKind,
    val objectives: List<ProgressionQuestObjective>,
    val experienceReward: Int,
    val skillExperience: Map<String, Int> = emptyMap()
) {
    init {
        require(id.isNotBlank() && title.isNotBlank() && objectives.isNotEmpty())
        require(objectives.map { it.id }.distinct().size == objectives.size)
        require(experienceReward >= 0 && skillExperience.keys.all { it.isNotBlank() } &&
            skillExperience.values.all { it >= 0 })
    }
}
@Serializable
data class QuestProgress(val objectiveId: String, val currentCount: Int = 0) {
    init { require(objectiveId.isNotBlank() && currentCount >= 0) }
}
@Serializable
data class QuestRecord(
    val questId: String,
    val status: QuestStatus,
    val progress: List<QuestProgress>
) {
    init { require(questId.isNotBlank() && progress.map { it.objectiveId }.distinct().size == progress.size) }
}
@Serializable
data class SkillProgress(val skillId: String, val experience: Int = 0, val level: Int = 1) {
    init { require(skillId.isNotBlank() && experience >= 0 && level >= 1) }
}
@Serializable
data class UpgradeDefinition(
    val id: String,
    val skillId: String,
    val cost: Int,
    val prerequisites: Set<String> = emptySet(),
    val effectKey: String,
    val effectValue: Float
) {
    init {
        require(id.isNotBlank() && skillId.isNotBlank() && cost > 0 && effectKey.isNotBlank())
        require(prerequisites.none { it == id } && effectValue.isFinite())
    }
}
@Serializable
data class QuestProgressionSnapshot(
    val quests: List<QuestRecord> = emptyList(),
    val skills: List<SkillProgress> = emptyList(),
    val purchasedUpgrades: Set<String> = emptySet(),
    val experience: Int = 0,
    val upgradePoints: Int = 0
) {
    init {
        require(quests.map { it.questId }.distinct().size == quests.size)
        require(skills.map { it.skillId }.distinct().size == skills.size)
        require(experience >= 0 && upgradePoints >= 0)
    }
}
data class QuestProgressionEvent(
    val eventType: String,
    val targetId: String? = null,
    val amount: Int = 1,
    val detail: String = ""
) {
    init { require(eventType.isNotBlank() && targetId?.isNotBlank() != false && amount > 0) }
}
data class QuestProgressionUpdate(
    val snapshot: QuestProgressionSnapshot,
    val changedQuests: List<String>,
    val completedQuests: List<String>
)

/**
 * Event-driven mission, side-quest, skill and upgrade progression.
 * Gameplay systems publish completed actions through recordEvent; progress and rewards are
 * persisted in snapshot and can be restored without replaying old events.
 */
class QuestProgressionSystem(
    definitions: List<ProgressionQuestDefinition> = emptyList(),
    upgrades: List<UpgradeDefinition> = emptyList(),
    initial: QuestProgressionSnapshot = QuestProgressionSnapshot()
) {
    private val definitions = linkedMapOf<String, ProgressionQuestDefinition>().apply {
        definitions.forEach { require(it.id !in this); put(it.id, it) }
    }
    private val upgrades = linkedMapOf<String, UpgradeDefinition>().apply {
        upgrades.forEach { require(it.id !in this); put(it.id, it) }
    }
    private val records = linkedMapOf<String, QuestRecord>().apply { initial.quests.forEach { put(it.questId, it) } }
    private val skills = linkedMapOf<String, SkillProgress>().apply { initial.skills.forEach { put(it.skillId, it) } }
    private val purchased = initial.purchasedUpgrades.toMutableSet()
    private var experience = initial.experience
    private var upgradePoints = initial.upgradePoints

    init {
        require(records.keys.all { it in this.definitions }) { "Snapshot contains an unknown quest." }
        require(purchased.all { it in this.upgrades }) { "Snapshot contains an unknown upgrade." }
        require(purchased.all { id -> this.upgrades[id]!!.prerequisites.all { it in purchased } })
    }

    fun registerQuest(definition: ProgressionQuestDefinition) {
        require(definition.id !in definitions) { "Quest ID already exists." }
        definitions[definition.id] = definition
    }
    fun registerUpgrade(definition: UpgradeDefinition) {
        require(definition.id !in upgrades) { "Upgrade ID already exists." }
        require(definition.prerequisites.all { it in upgrades }) { "Upgrade prerequisite must be registered first." }
        upgrades[definition.id] = definition
    }
    fun quest(id: String) = records[id]
    fun availableQuests(kind: QuestKind? = null): List<ProgressionQuestDefinition> =
        definitions.values.filter { (kind == null || it.kind == kind) &&
            records[it.id]?.status.let { status -> status == null || status == QuestStatus.AVAILABLE } }
    fun allQuests() = records.values.toList()
    fun skill(id: String) = skills[id] ?: SkillProgress(id)
    fun allSkills() = skills.values.toList()
    fun totalExperience() = experience
    fun availableUpgradePoints() = upgradePoints
    fun purchasedUpgrades(): Set<String> = purchased.toSet()

    fun acceptQuest(questId: String): QuestRecord {
        val definition = definitions[questId] ?: error("Quest definition not found.")
        val existing = records[questId]
        require(existing == null || existing.status == QuestStatus.AVAILABLE) { "Quest is not available." }
        val record = QuestRecord(questId, QuestStatus.ACTIVE,
            definition.objectives.map { QuestProgress(it.id) })
        records[questId] = record
        return record
    }

    /** Feed this with actual gameplay outcomes (e.g. ITEM_CRAFTED, ENEMY_DEFEATED, AREA_DISCOVERED). */
    fun recordEvent(event: QuestProgressionEvent): QuestProgressionUpdate {
        val changed = mutableListOf<String>()
        val completed = mutableListOf<String>()
        records.values.filter { it.status == QuestStatus.ACTIVE }.toList().forEach { old ->
            val definition = definitions[old.questId] ?: return@forEach
            var didChange = false
            val nextProgress = old.progress.map { progress ->
                val objective = definition.objectives.first { it.id == progress.objectiveId }
                val matches = objective.eventType == event.eventType &&
                    (objective.targetId == null || objective.targetId == event.targetId)
                if (!matches || progress.currentCount >= objective.requiredCount) progress
                else {
                    didChange = true
                    progress.copy(currentCount = (progress.currentCount + event.amount).coerceAtMost(objective.requiredCount))
                }
            }
            if (didChange) {
                val isComplete = definition.objectives.all { objective ->
                    nextProgress.first { it.objectiveId == objective.id }.currentCount >= objective.requiredCount
                }
                val next = old.copy(status = if (isComplete) QuestStatus.COMPLETED else QuestStatus.ACTIVE,
                    progress = nextProgress)
                records[old.questId] = next
                changed += old.questId
                if (isComplete) {
                    completed += old.questId
                    grantExperience(definition.experienceReward)
                    definition.skillExperience.forEach { (skillId, xp) -> addSkillExperience(skillId, xp) }
                }
            }
        }
        return QuestProgressionUpdate(snapshot(), changed, completed)
    }

    fun addSkillExperience(skillId: String, amount: Int): SkillProgress {
        require(skillId.isNotBlank() && amount >= 0)
        val old = skill(skillId)
        val total = old.experience + amount
        val level = levelFor(total)
        val gained = (level - old.level).coerceAtLeast(0)
        if (gained > 0) upgradePoints += gained
        return old.copy(experience = total, level = level).also { skills[skillId] = it }
    }

    fun addExperience(amount: Int) {
        require(amount >= 0)
        grantExperience(amount)
    }

    fun canPurchaseUpgrade(upgradeId: String): Boolean {
        val upgrade = upgrades[upgradeId] ?: return false
        return upgradeId !in purchased && upgradePoints >= upgrade.cost &&
            upgrade.prerequisites.all { it in purchased } && skill(upgrade.skillId).level >= 2
    }

    fun purchaseUpgrade(upgradeId: String): UpgradeDefinition {
        val upgrade = upgrades[upgradeId] ?: error("Upgrade not found.")
        require(canPurchaseUpgrade(upgradeId)) {
            "Upgrade requirements are not met: requires skill level 2, prerequisites and enough points."
        }
        upgradePoints -= upgrade.cost
        purchased += upgradeId
        return upgrade
    }

    /** Sum of purchased modifiers sharing an effect key; gameplay systems apply this to their calculations. */
    fun effect(effectKey: String): Float {
        require(effectKey.isNotBlank())
        return purchased.asSequence().mapNotNull { upgrades[it] }
            .filter { it.effectKey == effectKey }.sumOf { it.effectValue.toDouble() }.toFloat()
    }

    fun upgradeTree(skillId: String): List<UpgradeDefinition> =
        upgrades.values.filter { it.skillId == skillId }

    fun snapshot() = QuestProgressionSnapshot(records.values.toList(), skills.values.toList(),
        purchased.toSet(), experience, upgradePoints)

    private fun grantExperience(amount: Int) {
        experience += amount
        val earnedPoints = experience / 100 - (experience - amount) / 100
        if (earnedPoints > 0) upgradePoints += earnedPoints
    }
    private fun levelFor(xp: Int): Int {
        var level = 1
        while (level < 100 && xp >= level * 100) level++
        return level
    }
}
