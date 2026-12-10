package com.devimpact.gamestudio.core

/** Event-driven goal planner with scored options, executable actions, finite-state transitions and reward learning. */
enum class GoalAgentState { IDLE, EVALUATING, PLANNING, EXECUTING, WAITING_FOR_EVENT, SUCCEEDED, FAILED }
data class GoalDefinition(val id:String,val priority:Double=0.0,val triggerEvents:Set<String> = emptySet(),
    val successEvents:Set<String> = emptySet(),val failureEvents:Set<String> = emptySet()) {
    init { require(id.isNotBlank() && id.length<=80 && priority.isFinite()); require((triggerEvents+successEvents+failureEvents).all { it.isNotBlank() }) }
}
data class DecisionOption(val id:String,val goalId:String,val actionId:String,val utility:Double,val cost:Double=0.0,val risk:Double=0.0,
    val requiredValues:Map<String,Double> = emptyMap(),val requiredEvents:Set<String> = emptySet()) {
    init { require(id.isNotBlank() && goalId.isNotBlank() && actionId.isNotBlank()); require(utility.isFinite() && cost.isFinite() && cost>=0.0 && risk.isFinite() && risk in 0.0..1.0); require(requiredValues.values.all { it.isFinite() }) }
}
data class AgentEvent(val name:String,val values:Map<String,Double> = emptyMap()) {
    init { require(name.isNotBlank() && values.values.all { it.isFinite() }) }
}
data class ScoredDecision(val option:DecisionOption,val score:Double)
data class GoalPlan(val goalId:String,val rankedOptions:List<ScoredDecision>)
data class GoalActionResult(val success:Boolean,val reward:Double,val outputValues:Map<String,Double> = emptyMap(),val detail:String = "") {
    init { require(reward.isFinite() && reward in -1.0..1.0 && outputValues.values.all { it.isFinite() }) }
}
data class GoalDecisionRecord(val goalId:String,val optionId:String,val score:Double,val reward:Double,val success:Boolean,val detail:String)
data class GoalDecisionSnapshot(val state:GoalAgentState,val values:Map<String,Double>,val learnedUtilities:Map<String,Double>,
    val recentEvents:List<AgentEvent>,val history:List<GoalDecisionRecord>,val currentGoalId:String?,val currentOptionId:String?)

/**
 * Score = goal priority + authored utility + learned outcome utility - cost - risk.
 * Actions are executed by the host through the executor passed to execute().
 */
class GoalDecisionRuntime(initialValues:Map<String,Double> = emptyMap(),private val learningRate:Double=0.25,
    private val learnedWeight:Double=0.8,private val riskWeight:Double=1.0) {
    private val goals=linkedMapOf<String,GoalDefinition>()
    private val options=linkedMapOf<String,DecisionOption>()
    private val values=initialValues.toMutableMap()
    private val learned=mutableMapOf<String,Double>()
    private val events=ArrayDeque<AgentEvent>()
    private val history=mutableListOf<GoalDecisionRecord>()
    private var state=GoalAgentState.IDLE
    private var currentGoal:String?=null
    private var currentOption:ScoredDecision?=null

    init { require(learningRate.isFinite() && learningRate in 0.0..1.0 && learnedWeight.isFinite() && learnedWeight>=0.0 && riskWeight.isFinite() && riskWeight>=0.0); require(initialValues.values.all { it.isFinite() }) }
    fun registerGoal(goal:GoalDefinition) { require(goals.putIfAbsent(goal.id,goal)==null) { "Goal already registered: ${goal.id}" } }
    fun registerOption(option:DecisionOption) { require(option.goalId in goals) { "Register goal first: ${option.goalId}" }; require(options.putIfAbsent(option.id,option)==null) { "Option already registered: ${option.id}" } }
    fun setValue(name:String,value:Double) { require(name.isNotBlank() && value.isFinite()); values[name]=value }

    fun observe(event:AgentEvent) {
        values.putAll(event.values); events.addLast(event); while(events.size>64) events.removeFirst()
        var terminalEventObserved=false
        goals.values.forEach { goal ->
            if(event.name in goal.successEvents && currentGoal==goal.id) {
                learn(currentOption,1.0,true,"Observed ${event.name}")
                transition(GoalAgentState.SUCCEEDED)
                terminalEventObserved=true
            } else if(event.name in goal.failureEvents && currentGoal==goal.id) {
                learn(currentOption,-1.0,false,"Observed ${event.name}")
                transition(GoalAgentState.FAILED)
                terminalEventObserved=true
            }
        }
        if(!terminalEventObserved && state==GoalAgentState.WAITING_FOR_EVENT) transition(GoalAgentState.EVALUATING)
    }

    fun plan(goalId:String):GoalPlan {
        val goal=goals[goalId]?:error("Unknown goal: $goalId")
        val ranked=options.values.asSequence().filter { it.goalId==goalId && eligible(it) }
            .map { ScoredDecision(it,score(goal,it)) }.sortedWith(compareByDescending<ScoredDecision> { it.score }.thenBy { it.option.id }).toList()
        return GoalPlan(goalId,ranked)
    }

    fun evaluateOptions():List<ScoredDecision> {
        if(state==GoalAgentState.EXECUTING) error("Cannot evaluate while an action is executing.")
        if(state!=GoalAgentState.EVALUATING) transition(GoalAgentState.EVALUATING)
        return goals.values.asSequence()
            .filter { goal -> goal.triggerEvents.isEmpty() || events.any { it.name in goal.triggerEvents } }
            .flatMap { goal -> options.values.asSequence().filter { it.goalId==goal.id && eligible(it) }.map { ScoredDecision(it,score(goal,it)) } }
            .sortedWith(compareByDescending<ScoredDecision> { it.score }.thenBy { it.option.id }).toList()
    }

    fun decide():ScoredDecision? {
        val selected=evaluateOptions().firstOrNull()
        if(selected==null) { currentGoal=null; currentOption=null; transition(GoalAgentState.WAITING_FOR_EVENT); return null }
        currentGoal=selected.option.goalId; currentOption=selected; transition(GoalAgentState.PLANNING); return selected
    }

    fun execute(decision:ScoredDecision=currentOption?:error("No decision is planned."),
        executor:(DecisionOption,Map<String,Double>)->GoalActionResult):GoalActionResult {
        require(currentOption?.option?.id==decision.option.id) { "Decision is not the active plan." }
        transition(GoalAgentState.EXECUTING)
        val result=try { executor(decision.option,values.toMap()) }
            catch(failure:Exception) { GoalActionResult(false,-1.0,detail=failure.message?:failure.javaClass.simpleName) }
        values.putAll(result.outputValues)
        // An explicit success/failure event observed during the action wins and is not learned twice.
        if(state==GoalAgentState.EXECUTING) {
            learn(decision,result.reward,result.success,result.detail)
            transition(if(result.success) GoalAgentState.SUCCEEDED else GoalAgentState.FAILED)
        }
        return result
    }

    fun resetGoal() { currentGoal=null; currentOption=null; if(state!=GoalAgentState.IDLE) transition(GoalAgentState.IDLE) }
    fun snapshot()=GoalDecisionSnapshot(state,values.toMap(),learned.toMap(),events.toList(),history.toList(),currentGoal,currentOption?.option?.id)
    private fun eligible(option:DecisionOption)=option.requiredValues.all { (key,min)->(values[key]?:Double.NEGATIVE_INFINITY)>=min } &&
        option.requiredEvents.all { required->events.any { it.name==required } }
    private fun score(goal:GoalDefinition,option:DecisionOption)=goal.priority+option.utility+(learned[option.id]?:0.0)*learnedWeight-option.cost-option.risk*riskWeight
    private fun learn(decision:ScoredDecision?,reward:Double,success:Boolean,detail:String) {
        if(decision==null) return
        val previous=learned[decision.option.id]?:0.0
        learned[decision.option.id]=previous*(1.0-learningRate)+reward*learningRate
        history+=GoalDecisionRecord(decision.option.goalId,decision.option.id,decision.score,reward,success,detail.take(256))
        if(history.size>512) history.removeAt(0)
    }
    private fun transition(next:GoalAgentState) {
        val allowed=when(state) {
            GoalAgentState.IDLE->setOf(GoalAgentState.EVALUATING)
            GoalAgentState.EVALUATING->setOf(GoalAgentState.PLANNING,GoalAgentState.WAITING_FOR_EVENT,GoalAgentState.FAILED,GoalAgentState.IDLE)
            GoalAgentState.PLANNING->setOf(GoalAgentState.EXECUTING,GoalAgentState.EVALUATING,GoalAgentState.WAITING_FOR_EVENT,GoalAgentState.SUCCEEDED,GoalAgentState.FAILED,GoalAgentState.IDLE)
            GoalAgentState.EXECUTING->setOf(GoalAgentState.SUCCEEDED,GoalAgentState.FAILED)
            GoalAgentState.WAITING_FOR_EVENT->setOf(GoalAgentState.EVALUATING,GoalAgentState.IDLE)
            GoalAgentState.SUCCEEDED,GoalAgentState.FAILED->setOf(GoalAgentState.EVALUATING,GoalAgentState.IDLE)
        }
        require(next==state || next in allowed) { "Invalid agent state transition: $state -> $next" }
        state=next
    }
}
