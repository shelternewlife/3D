package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class QuestProgressionSystemTest {
    @Test fun mainAndSideQuestsAdvanceFromRealEventsAndGrantRewards() {
        val system = QuestProgressionSystem(listOf(
            ProgressionQuestDefinition("main_1", "First steps", QuestKind.MAIN,
                listOf(ProgressionQuestObjective("craft", "ITEM_CRAFTED", 2, "bandage")), 100,
                mapOf("crafting" to 150)),
            ProgressionQuestDefinition("side_1", "Explore", QuestKind.SIDE,
                listOf(ProgressionQuestObjective("discover", "AREA_DISCOVERED", 1, "old_ruins")), 25)
        ))
        system.acceptQuest("main_1")
        system.acceptQuest("side_1")
        assertTrue(system.recordEvent(QuestProgressionEvent("ITEM_CRAFTED", "bandage")).completedQuests.isEmpty())
        assertEquals(listOf("main_1"), system.recordEvent(
            QuestProgressionEvent("ITEM_CRAFTED", "bandage")).completedQuests)
        assertEquals(listOf("side_1"), system.recordEvent(
            QuestProgressionEvent("AREA_DISCOVERED", "old_ruins")).completedQuests)
        assertEquals(125, system.totalExperience())
        assertEquals(2, system.skill("crafting").level)
        assertEquals(2, system.availableUpgradePoints())
    }

    @Test fun unrelatedEventsAndWrongTargetsDoNotAdvanceQuest() {
        val system = QuestProgressionSystem(listOf(ProgressionQuestDefinition("hunt", "Hunt", QuestKind.SIDE,
            listOf(ProgressionQuestObjective("wolf", "ENEMY_DEFEATED", 3, "wolf")), 10)))
        system.acceptQuest("hunt")
        system.recordEvent(QuestProgressionEvent("ENEMY_DEFEATED", "boar", 3))
        assertEquals(0, system.quest("hunt")!!.progress.single().currentCount)
        system.recordEvent(QuestProgressionEvent("ENEMY_DEFEATED", "wolf", 2))
        assertEquals(2, system.quest("hunt")!!.progress.single().currentCount)
    }

    @Test fun skillLevelsUnlockUpgradeTreeAndApplyModifiers() {
        val system = QuestProgressionSystem(upgrades = listOf(
            UpgradeDefinition("strong_tools", "crafting", 1, effectKey = "craft_speed", effectValue = 0.1f),
            UpgradeDefinition("master_tools", "crafting", 1, setOf("strong_tools"),
                effectKey = "craft_speed", effectValue = 0.2f)
        ))
        assertFalse(system.canPurchaseUpgrade("strong_tools"))
        system.addSkillExperience("crafting", 200)
        assertTrue(system.canPurchaseUpgrade("strong_tools"))
        system.purchaseUpgrade("strong_tools")
        assertTrue(system.canPurchaseUpgrade("master_tools"))
        system.purchaseUpgrade("master_tools")
        assertEquals(0.3f, system.effect("craft_speed"), 0.0001f)
        val restored = QuestProgressionSystem(upgrades = listOf(
            UpgradeDefinition("strong_tools", "crafting", 1, effectKey = "craft_speed", effectValue = 0.1f),
            UpgradeDefinition("master_tools", "crafting", 1, setOf("strong_tools"),
                effectKey = "craft_speed", effectValue = 0.2f)
        ), initial = system.snapshot())
        assertEquals(0.3f, restored.effect("craft_speed"), 0.0001f)
    }

    @Test fun questCompletionIsNotRewardedTwice() {
        val system = QuestProgressionSystem(listOf(ProgressionQuestDefinition("deliver", "Deliver", QuestKind.MAIN,
            listOf(ProgressionQuestObjective("delivery", "CARGO_DELIVERED", 1)), 40)))
        system.acceptQuest("deliver")
        system.recordEvent(QuestProgressionEvent("CARGO_DELIVERED"))
        system.recordEvent(QuestProgressionEvent("CARGO_DELIVERED"))
        assertEquals(40, system.totalExperience())
    }
}
