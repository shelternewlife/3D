package com.devimpact.gamestudio.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DialogueAndGameOutcomeSystemTest {
    private fun dialogue(progression: QuestProgressionSystem? = null): DialogueSystem {
        val definition = DialogueDefinition(
            id = "refugee-meeting",
            startNodeId = "meeting",
            nodes = listOf(
                DialogueNode("meeting", "Scout", "The bridge is blocked. What should we do?", listOf(
                    DialogueChoice("pay", "Pay for passage", "safe", effects = DialogueEffect(
                        reputationChanges = mapOf("settlement" to 10),
                        itemChanges = mapOf("coin" to -3),
                        setFlags = mapOf("bridge_open" to true)
                    ), conditions = listOf(DialogueCondition(DialogueConditionKind.ITEM_COUNT_AT_LEAST, "coin", 3))),
                    DialogueChoice("threaten", "Threaten the guards", "hostile", effects = DialogueEffect(
                        reputationChanges = mapOf("settlement" to -20),
                        setFlags = mapOf("guards_hostile" to true)
                    ))
                )),
                DialogueNode("safe", "Scout", "The group crosses safely.", emptyList(), terminal = true),
                DialogueNode("hostile", "Scout", "The guards raise the alarm.", emptyList(), terminal = true)
            )
        )
        return DialogueSystem(definition, DialogueSessionSnapshot(
            dialogueId = definition.id, currentNodeId = definition.startNodeId, inventory = mapOf("coin" to 5)
        ), progression)
    }

    @Test fun choicesApplyPersistentConsequencesAndGateOtherBranches() {
        val system = dialogue()
        assertEquals(setOf("pay", "threaten"), system.availableChoices().map { it.id }.toSet())
        val result = system.choose("pay")
        assertEquals("safe", result.snapshot.currentNodeId)
        assertEquals(2, result.snapshot.inventory["coin"])
        assertEquals(10, result.snapshot.reputation["settlement"])
        assertTrue(result.snapshot.flags["bridge_open"] == true)
        assertTrue(result.snapshot.completed)
        assertTrue(system.availableChoices().isEmpty())
        assertFailsWith<IllegalStateException> { system.choose("threaten") }
    }

    @Test fun unavailableChoiceCannotSpendItemsOrChangeState() {
        val system = dialogue()
        val before = system.snapshot()
        assertFailsWith<IllegalStateException> { system.choose("missing") }
        assertEquals(before, system.snapshot())
    }

    @Test fun objectiveCompletionWinsOnlyAfterAllRequiredObjectivesAndRetryResetsRun() {
        val system = GameOutcomeSystem("checkpoint-village")
        system.start("blue")
        assertEquals(GameRunStatus.RUNNING,
            system.completeObjective("bridge", setOf("bridge", "radio")).status)
        val won = system.completeObjective("radio", setOf("bridge", "radio"))
        assertEquals(GameRunStatus.VICTORY, won.status)
        assertEquals("ALL_OBJECTIVES_COMPLETED", won.resultReason)
        val retry = system.retry()
        assertEquals(GameRunStatus.READY, retry.status)
        assertEquals(2, retry.attempt)
        assertTrue(retry.completedObjectives.isEmpty())
        assertEquals("checkpoint-village", retry.checkpointId)
    }

    @Test fun mandatoryFailureAndPlayerDeathCauseDefeat() {
        val failed = GameOutcomeSystem("start")
        failed.start("blue")
        assertEquals(GameRunStatus.DEFEAT, failed.failObjective("protect-camp", true).status)

        val dead = GameOutcomeSystem("start")
        dead.start("blue")
        val health = CharacterHealthState(characterId = "player", health = 0f)
        assertEquals(GameRunStatus.DEFEAT, dead.resolvePlayerHealth(health).status)
    }

    @Test fun battleWinnerMapsToVictoryOrDefeatAndDraw() {
        val winner = GameOutcomeSystem("start")
        winner.start("blue")
        val won = BattleMatchSnapshot(phase = BattleMatchPhase.FINISHED, winnerTeamId = "blue")
        assertEquals(GameRunStatus.VICTORY, winner.resolveBattle(won).status)

        val loser = GameOutcomeSystem("start")
        loser.start("blue")
        val lost = BattleMatchSnapshot(phase = BattleMatchPhase.FINISHED, winnerTeamId = "red")
        assertEquals(GameRunStatus.DEFEAT, loser.resolveBattle(lost).status)

        val draw = GameOutcomeSystem("start")
        draw.start("blue")
        val tied = BattleMatchSnapshot(phase = BattleMatchPhase.FINISHED)
        assertEquals(GameRunStatus.DRAW, draw.resolveBattle(tied).status)
    }
}
