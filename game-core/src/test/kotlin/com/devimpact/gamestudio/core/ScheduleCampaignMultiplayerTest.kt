package com.devimpact.gamestudio.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ScheduleCampaignMultiplayerTest {
    @Test fun independentSchedulesEmitDueActionsAndPersistDailyOccurrences() {
        val system=CharacterDailyScheduleSystem()
        system.setSchedule(CampaignCharacterDailySchedule("worker-a",listOf(CampaignDailyScheduleEntry("wake",360,DailyActionKind.WAKE),CampaignDailyScheduleEntry("shift",480,DailyActionKind.WORK))))
        system.setSchedule(CampaignCharacterDailySchedule("guard-b",listOf(CampaignDailyScheduleEntry("patrol",420,DailyActionKind.PATROL,durationMinutes=60))))
        val due=system.advance(500)
        assertEquals(listOf("worker-a:wake","guard-b:patrol","worker-a:shift"),due.map{"${it.characterId}:${it.entry.id}"})
        assertTrue(system.advance(500).isEmpty())
        val restored=CharacterDailyScheduleSystem(system.snapshot())
        assertTrue(restored.advance(2000).isNotEmpty())
    }
    @Test fun campaignUnlocksNextStageOnlyAfterAllObjectives() {
        val definition=CampaignDefinition("north","Northern Campaign",listOf(
            CampaignStageDefinition("intro","Outpost",objectives=listOf(CampaignObjectiveDefinition("secure","AREA_SECURED",targetId="outpost"),CampaignObjectiveDefinition("supplies","SUPPLIES_DELIVERED",2))),
            CampaignStageDefinition("bridge","Bridge",prerequisites=setOf("intro"),objectives=listOf(CampaignObjectiveDefinition("cross","BRIDGE_CROSSED")))
        ))
        val system=CampaignSystem(definition)
        assertEquals(CampaignStageStatus.AVAILABLE,system.stage("intro")?.status)
        assertFailsWith<IllegalArgumentException>{system.startStage("bridge")}
        system.startStage("intro"); system.recordEvent("AREA_SECURED","outpost")
        assertEquals(CampaignStageStatus.ACTIVE,system.stage("intro")?.status)
        val update=system.recordEvent("SUPPLIES_DELIVERED",amount=2)
        assertEquals(listOf("intro"),update.newlyCompletedStages)
        assertEquals(CampaignStageStatus.AVAILABLE,system.stage("bridge")?.status)
    }
    @Test fun cooperativeAndCompetitiveSessionsScoreAndFinish() {
        val coop=MultiplayerSessionSystem("coop-1",MultiplayerMode.COOPERATIVE,10)
        coop.join(MultiplayerPlayer("p1","Player One","blue")); coop.join(MultiplayerPlayer("p2","Player Two","blue"))
        coop.setReady("p1",true); coop.setReady("p2",true); coop.start()
        assertEquals(5,coop.contribute("p1","rescue",5).sharedScore)
        assertEquals(MultiplayerStatus.FINISHED,coop.contribute("p2","rescue",5).status)
        val versus=MultiplayerSessionSystem("versus-1",MultiplayerMode.COMPETITIVE,3)
        versus.join(MultiplayerPlayer("a","A","red")); versus.join(MultiplayerPlayer("b","B","blue"))
        versus.setReady("a",true); versus.setReady("b",true); versus.start()
        val result=versus.contribute("b","capture",3)
        assertEquals(MultiplayerStatus.FINISHED,result.status); assertEquals("blue",result.winningTeamId)
    }
    @Test fun disconnectedPlayersCannotScore() {
        val system=MultiplayerSessionSystem("session",MultiplayerMode.COOPERATIVE,20)
        system.join(MultiplayerPlayer("a","A","team")); system.join(MultiplayerPlayer("b","B","team"))
        system.setReady("a",true); system.setReady("b",true); system.start(); system.disconnect("a")
        assertFailsWith<IllegalArgumentException>{system.contribute("a","goal")}
    }
}
