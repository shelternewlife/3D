package com.devimpact.gamestudio.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GoalDecisionRuntimeTest {
    @Test fun evaluatesPreconditionsAndGoalPriority() {
        val runtime=GoalDecisionRuntime(mapOf("energy" to 80.0))
        runtime.registerGoal(GoalDefinition("shelter",2.0,setOf("NIGHT")))
        runtime.registerGoal(GoalDefinition("explore",1.0))
        runtime.registerOption(DecisionOption("sleep","shelter","go_home",8.0,cost=1.0,requiredValues=mapOf("energy" to 20.0)))
        runtime.registerOption(DecisionOption("walk","explore","explore",8.0,risk=0.2))
        runtime.observe(AgentEvent("NIGHT"))
        val decision=runtime.decide()
        assertNotNull(decision); assertEquals("sleep",decision.option.id)
        assertEquals(GoalAgentState.PLANNING,runtime.snapshot().state)
    }
    @Test fun executesActionsAndLearnsFromReward() {
        val runtime=GoalDecisionRuntime(learningRate=0.5)
        runtime.registerGoal(GoalDefinition("collect"))
        runtime.registerOption(DecisionOption("safe","collect","collect_resource",1.0))
        val decision=runtime.decide()!!
        val result=runtime.execute(decision) { option,values ->
            assertEquals("collect_resource",option.actionId)
            GoalActionResult(true,1.0,mapOf("resources" to ((values["resources"]?:0.0)+1.0)),"collected")
        }
        assertTrue(result.success); assertEquals(1.0,runtime.snapshot().values["resources"])
        assertEquals(0.5,runtime.snapshot().learnedUtilities["safe"])
    }
    @Test fun reactsToEventsAndWorldState() {
        val runtime=GoalDecisionRuntime(mapOf("ammo" to 0.0))
        runtime.registerGoal(GoalDefinition("defend",triggerEvents=setOf("ATTACK")))
        runtime.registerOption(DecisionOption("fire","defend","fire_weapon",4.0,requiredValues=mapOf("ammo" to 1.0)))
        assertEquals(null,runtime.decide()); assertEquals(GoalAgentState.WAITING_FOR_EVENT,runtime.snapshot().state)
        runtime.observe(AgentEvent("ATTACK",mapOf("ammo" to 3.0)))
        assertEquals("fire",runtime.decide()!!.option.id)
    }
    @Test fun negativeOutcomeChangesFutureOptionRanking() {
        val runtime=GoalDecisionRuntime(learningRate=1.0,learnedWeight=2.0)
        runtime.registerGoal(GoalDefinition("travel"))
        runtime.registerOption(DecisionOption("risky","travel","bridge",5.0,risk=0.1))
        runtime.registerOption(DecisionOption("safe","travel","path",4.0))
        val first=runtime.decide()!!; assertEquals("risky",first.option.id)
        runtime.execute(first) { _,_->GoalActionResult(false,-1.0,detail="bridge failed") }
        runtime.resetGoal()
        assertEquals("safe",runtime.decide()!!.option.id)
    }
    @Test fun successEventsDriveStateMachine() {
        val runtime=GoalDecisionRuntime()
        runtime.registerGoal(GoalDefinition("deliver",successEvents=setOf("DELIVERED")))
        runtime.registerOption(DecisionOption("route","deliver","move_cargo",2.0))
        runtime.decide(); runtime.observe(AgentEvent("DELIVERED"))
        assertEquals(GoalAgentState.EVALUATING,runtime.snapshot().state)
        assertTrue(runtime.snapshot().history.single().success)
    }
}
