package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.sqrt

@Serializable
enum class CharacterGoal { SEEK_WATER, SEEK_FOOD, SLEEP, REST, WORK, SOCIALIZE, WANDER, IDLE }

@Serializable
data class CharacterAutonomyState(
    val characterId:String,
    val survival:SurvivalNeedsState,
    val dailyNeeds:DailyNeedsState,
    val psychology:PsychologicalState,
    val goal:CharacterGoal=CharacterGoal.IDLE,
    val targetObjectId:String?=null,
    val targetProductId:String?=null,
    val decisionCooldown:Float=0f,
    val actionCooldown:Float=0f,
    val decisionCount:Long=0L,
    val elapsedSeconds:Float=0f
) {
    init {
        require(characterId.isNotBlank() && survival.characterId==characterId &&
            dailyNeeds.characterId==characterId && psychology.characterId==characterId)
        require(decisionCooldown.isFinite() && decisionCooldown>=0f && actionCooldown.isFinite() && actionCooldown>=0f)
        require(decisionCount>=0L && elapsedSeconds.isFinite() && elapsedSeconds>=0f)
    }
}

@Serializable
data class CharacterAutonomySnapshot(val characters:List<CharacterAutonomyState> = emptyList()) {
    init { require(characters.map{it.characterId}.distinct().size==characters.size) }
}

@Serializable
data class CharacterDecisionEvent(val characterId:String,val type:String,val goal:CharacterGoal,val targetId:String?=null,val detail:String="")

data class CharacterAutonomyUpdate(
    val snapshot:CharacterAutonomySnapshot,
    val events:List<CharacterDecisionEvent>,
    val movement:PopulationMovementReport
)

/**
 * Utility-based autonomous resident AI. It evaluates real survival/social/employment state,
 * chooses a goal, navigates to world objects, and executes purchases, consumption, sleep,
 * work attendance and social interactions through the existing gameplay systems.
 */
class CharacterAutonomySystem(initial:CharacterAutonomySnapshot=CharacterAutonomySnapshot()) {
    private val agents=linkedMapOf<String,CharacterAutonomyState>().apply{initial.characters.forEach{put(it.characterId,it)}}

    fun state(characterId:String):CharacterAutonomyState?=agents[characterId]
    fun all():List<CharacterAutonomyState> = agents.values.toList()
    fun snapshot()=CharacterAutonomySnapshot(agents.values.toList())

    fun register(scene:GameObjectScene,characterId:String,
        survival:SurvivalNeedsState=SurvivalNeedsSystem.create(scene,characterId),
        dailyNeeds:DailyNeedsState=HygieneDailyNeedsSystem.create(characterId),
        psychology:PsychologicalState=PsychologicalStateSystem.create(scene,characterId)):CharacterAutonomyState {
        val character=scene.find(characterId)?:error("Character does not exist.")
        require(character.active && character.type==GameObjectType.CHARACTER && character.character!=null)
        require(characterId !in agents)
        require(survival.characterId==characterId && dailyNeeds.characterId==characterId && psychology.characterId==characterId)
        return CharacterAutonomyState(characterId,survival,dailyNeeds,psychology).also{agents[characterId]=it}
    }

    fun unregister(characterId:String):Boolean=agents.remove(characterId)!=null

    /**
     * Advance all residents once per simulation tick. Call this once (not once per character).
     * deltaSeconds is deliberately capped at two seconds to keep movement and decisions stable.
     */
    fun advance(scene:GameObjectScene,movement:PopulationMovementSystem,food:FoodCommerceSystem,
        housing:HousingSystem,employment:EmploymentSystem,social:SocialRelationshipSystem,
        deltaSeconds:Float,day:WorkDay,hour:Float,world:EnvironmentWorldRuntime?=null, memory:CharacterMemorySystem?=null):CharacterAutonomyUpdate {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..2f)
        require(hour.isFinite() && hour in 0f..24f)
        if(deltaSeconds==0f)return CharacterAutonomyUpdate(snapshot(),emptyList(),movement.advance(0f))
        val events=mutableListOf<CharacterDecisionEvent>()
        val registeredMovementIds=movement.agents().asSequence().map{it.objectId}.toHashSet()
        agents.keys.toList().forEach { id ->
            if(id !in registeredMovementIds)movement.registerResident(id)
        }
        memory?.advance(deltaSeconds)
        agents.values.toList().forEach { old ->
            val eventStart=events.size
            val character=scene.find(old.characterId)
            if(character==null || !character.active || !old.survival.alive) {
                if(old.goal!=CharacterGoal.IDLE)events+=CharacterDecisionEvent(old.characterId,"AGENT_INACTIVE",CharacterGoal.IDLE)
                agents[old.characterId]=old.copy(goal=CharacterGoal.IDLE,targetObjectId=null,targetProductId=null)
                return@forEach
            }
            var survival=SurvivalNeedsSystem.update(scene,old.survival,deltaSeconds).state
            var daily=if(world!=null)HygieneDailyNeedsSystem.update(scene,world,old.dailyNeeds,deltaSeconds,
                activityLevel=if(old.goal==CharacterGoal.WORK)0.8f else 0.25f).state else
                old.dailyNeeds.copy(elapsedSeconds=old.dailyNeeds.elapsedSeconds+deltaSeconds)
            if(survival.resting && survival.fatigue<=20f)survival=SurvivalNeedsSystem.setResting(survival,false).state
            if(survival.sleeping && survival.sleepiness<=15f)survival=SurvivalNeedsSystem.setSleeping(survival,false).state
            val psychology=PsychologicalStateSystem.update(scene,old.psychology,deltaSeconds,
                survival=survival,dailyNeeds=daily).state
            var next=old.copy(survival=survival,dailyNeeds=daily,psychology=psychology,
                decisionCooldown=(old.decisionCooldown-deltaSeconds).coerceAtLeast(0f),
                actionCooldown=(old.actionCooldown-deltaSeconds).coerceAtLeast(0f),
                elapsedSeconds=old.elapsedSeconds+deltaSeconds)
            if(next.decisionCooldown<=0f || !goalStillValid(next,scene,food,housing,employment,day,hour)) {
                val decision=chooseGoal(next,scene,food,housing,employment,social,day,hour,memory)
                if(decision.first!=next.goal || decision.second!=next.targetObjectId || decision.third!=next.targetProductId) {
                    events+=CharacterDecisionEvent(next.characterId,"GOAL_SELECTED",decision.first,decision.second,
                        "Utility decision #${next.decisionCount+1}")
                }
                next=next.copy(goal=decision.first,targetObjectId=decision.second,targetProductId=decision.third,
                    decisionCooldown=4f,decisionCount=next.decisionCount+1)
                if(decision.first==CharacterGoal.WANDER) {
                    val seed=(next.characterId.hashCode().toLong()*31L+next.decisionCount*17L).toInt()
                    val angle=((seed xor(seed ushr 16)) and 0x7fffffff).toFloat()/Int.MAX_VALUE.toFloat()*6.2831855f
                    val destination=Float3(character.transform.position.x+kotlin.math.cos(angle)*7f,
                        character.transform.position.y,character.transform.position.z+kotlin.math.sin(angle)*7f)
                    movement.setDestination(next.characterId,destination)
                } else if(decision.second!=null) {
                    val selectedTargetId=decision.second
                    val target=selectedTargetId?.let { targetPosition(scene,decision.first,it,housing,next.characterId) }
                    if(target!=null)movement.setDestination(next.characterId,target)
                } else movement.clearDestination(next.characterId)
            }
            if(next.actionCooldown<=0f) {
                when(next.goal) {
                    CharacterGoal.SEEK_FOOD,CharacterGoal.SEEK_WATER -> {
                        val productId=next.targetProductId
                        val shopId=next.targetObjectId
                        if(productId!=null) {
                            val product=food.product(productId)
                            val shop=shopId?.let{food.shop(it)}
                            val shopObject=shop?.let{scene.find(it.sceneObjectId)}
                            val ready=if(shopId==null) (food.inventory(next.characterId).items[productId]?:0)>0
                                else shop!=null && shopObject!=null && distance(character.transform.position,shopObject.transform.position)<=4f
                            if(product!=null && ready) {
                                if(shopId!=null)food.buy(scene,next.characterId,shopId,productId,1)
                                val consumed=food.consume(next.characterId,productId,1,survival)
                                survival=consumed.survival?.state?:survival
                                next=next.copy(survival=survival,goal=CharacterGoal.IDLE,targetObjectId=null,targetProductId=null,
                                    actionCooldown=12f,decisionCooldown=0f)
                                events+=CharacterDecisionEvent(next.characterId,"NEED_SATISFIED",
                                    if(product.kind==ConsumableKind.FOOD)CharacterGoal.SEEK_FOOD else CharacterGoal.SEEK_WATER,
                                    shopId,"Purchased and consumed ${product.name}.")
                            }
                        }
                    }
                    CharacterGoal.SLEEP,CharacterGoal.REST -> {
                        val home=housing.homeOf(next.characterId)
                        val kind=if(next.goal==CharacterGoal.SLEEP)HomeFurnitureKind.BED else HomeFurnitureKind.CHAIR
                        val furniture=home?.furniture?.firstOrNull{it.kind==kind}
                        if(next.goal==CharacterGoal.REST && furniture==null && !survival.resting) {
                            survival=SurvivalNeedsSystem.setResting(survival,true).state
                            next=next.copy(survival=survival,actionCooldown=20f,decisionCooldown=0f)
                            events+=CharacterDecisionEvent(next.characterId,"REST_STARTED",next.goal)
                        } else if(home!=null && furniture!=null) {
                            val obj=scene.find(furniture.sceneObjectId)
                            if(obj!=null && distance(character.transform.position,worldPosition(scene,home.sceneRootId,obj.transform.position))<=4f) {
                                val action=if(next.goal==CharacterGoal.SLEEP)HomeUseAction.START_SLEEP else HomeUseAction.SIT
                                val result=housing.use(scene,home.id,next.characterId,furniture.id,action,survival)
                                survival=result.survivalUpdate?.state?:survival
                                next=next.copy(survival=survival,actionCooldown=20f,decisionCooldown=0f)
                                events+=CharacterDecisionEvent(next.characterId,"NEED_ACTION_STARTED",next.goal,home.id)
                            }
                        }
                    }
                    CharacterGoal.WORK -> {
                        var employee=employment.employee(next.characterId)
                        if(employee==null && next.targetProductId!=null) {
                            val offered=employment.job(next.targetProductId)
                            if(offered!=null && offered.requiredQualifications.isEmpty()) {
                                employment.apply(scene,next.characterId,offered.id,emptySet(),WorkSchedule())
                                employee=employment.employee(next.characterId)
                                events+=CharacterDecisionEvent(next.characterId,"JOB_ACCEPTED",CharacterGoal.WORK,offered.id,
                                    "Autonomously accepted an available entry-level job.")
                            }
                        }
                        val job=employee?.let{employment.job(it.jobId)}
                        val inShift=employee!=null && employee.status==EmploymentStatus.ACTIVE && employee.schedule.isWorkingTime(day,hour)
                        if(!inShift && employee?.clockedIn==true) {
                            employment.clockOut(next.characterId)
                            events+=CharacterDecisionEvent(next.characterId,"CLOCKED_OUT",CharacterGoal.WORK,employee.jobId)
                        } else if(inShift && !employee!!.clockedIn) {
                            val atWork=job?.worksiteObjectId?.let{siteId->
                                val site=scene.find(siteId)
                                site!=null && distance(character.transform.position,site.transform.position)<=job.workRadius
                            }?:true
                            if(atWork) {
                                employment.clockIn(scene,next.characterId,day,hour)
                                events+=CharacterDecisionEvent(next.characterId,"CLOCKED_IN",CharacterGoal.WORK,employee.jobId)
                            }
                        }
                    }
                    CharacterGoal.SOCIALIZE -> {
                        val otherId=next.targetObjectId
                        val other=otherId?.let{scene.find(it)}
                        if(other!=null && other.active && distance(character.transform.position,other.transform.position)<=2.5f) {
                            val interaction=social.interact(scene,next.characterId,otherId,SocialInteraction.conversation())
                            next=next.copy(goal=CharacterGoal.IDLE,targetObjectId=null,actionCooldown=30f,decisionCooldown=0f)
                            events+=CharacterDecisionEvent(next.characterId,"SOCIAL_INTERACTION",CharacterGoal.SOCIALIZE,otherId,
                                "Friendship=${interaction.bond.friendship}, trust=${interaction.bond.trust}")
                            interaction.events.forEach { socialEvent ->
                                events+=CharacterDecisionEvent(next.characterId,socialEvent.type,CharacterGoal.SOCIALIZE,otherId,socialEvent.detail)
                            }
                        }
                    }
                    else -> Unit
                }
            }
            events.drop(eventStart).forEach { memory?.observe(it) }
            agents[next.characterId]=next
        }
        val movementReport=movement.advance(deltaSeconds)
        employment.advance(scene,deltaSeconds,day,hour)
        social.advance(deltaSeconds)
        return CharacterAutonomyUpdate(snapshot(),events,movementReport)
    }

    private fun chooseGoal(state:CharacterAutonomyState,scene:GameObjectScene,food:FoodCommerceSystem,
        housing:HousingSystem,employment:EmploymentSystem,social:SocialRelationshipSystem,day:WorkDay,hour:Float,
        memory:CharacterMemorySystem?):Triple<CharacterGoal,String?,String?> {
        val id=state.characterId
        // Successful and failed outcomes shift the thresholds modestly without allowing
        // learned preferences to suppress critical survival behavior.
        val waterBias=(memory?.learnedUtility(id,CharacterGoal.SEEK_WATER)?:0f).coerceIn(-1f,1f)
        val foodBias=(memory?.learnedUtility(id,CharacterGoal.SEEK_FOOD)?:0f).coerceIn(-1f,1f)
        val sleepBias=(memory?.learnedUtility(id,CharacterGoal.SLEEP)?:0f).coerceIn(-1f,1f)
        val restBias=(memory?.learnedUtility(id,CharacterGoal.REST)?:0f).coerceIn(-1f,1f)
        val waterThreshold=(38f+waterBias*3f).coerceIn(35f,41f)
        val foodThreshold=(42f+foodBias*3f).coerceIn(39f,45f)
        val sleepThreshold=(68f-sleepBias*3f).coerceIn(65f,71f)
        val fatigueThreshold=(82f-sleepBias*3f).coerceIn(79f,85f)
        if(state.survival.thirst<waterThreshold) {
            val candidate=findConsumableShop(scene,food,id,ConsumableKind.DRINK)
            if(candidate!=null)return Triple(CharacterGoal.SEEK_WATER,candidate.first,candidate.second)
        }
        if(state.survival.hunger<foodThreshold) {
            val candidate=findConsumableShop(scene,food,id,ConsumableKind.FOOD)
            if(candidate!=null)return Triple(CharacterGoal.SEEK_FOOD,candidate.first,candidate.second)
        }
        if(state.survival.sleepiness>sleepThreshold || state.survival.fatigue>fatigueThreshold) {
            val home=housing.homeOf(id)
            val bed=home?.furniture?.firstOrNull{it.kind==HomeFurnitureKind.BED}
            if(home!=null && bed!=null)return Triple(CharacterGoal.SLEEP,bed.sceneObjectId,null)
            if(state.survival.fatigue>(65f-restBias*2f).coerceIn(63f,67f)) {
                val home=housing.homeOf(id)
                val chair=home?.furniture?.firstOrNull{it.kind==HomeFurnitureKind.CHAIR}
                if(chair!=null)return Triple(CharacterGoal.REST,chair.sceneObjectId,null)
                return Triple(CharacterGoal.REST,null,null)
            }
        }
        val employee=employment.employee(id)
        val job=employee?.let{employment.job(it.jobId)}
        if(employee!=null && employee.status==EmploymentStatus.ACTIVE && employee.schedule.isWorkingTime(day,hour)) {
            val site=job?.worksiteObjectId
            if(site!=null && scene.find(site)?.active==true)return Triple(CharacterGoal.WORK,site,job?.id ?: employee.jobId)
            if(site==null)return Triple(CharacterGoal.WORK,null,job?.id ?: employee.jobId)
        } else if(employee==null) {
            val available=employment.availableJobs().asSequence()
                .filter{it.requiredQualifications.isEmpty()}
                .filter{it.worksiteObjectId==null || scene.find(it.worksiteObjectId)?.active==true}
                .minByOrNull{candidate->
                    candidate.worksiteObjectId?.let{siteId->scene.find(siteId)?.let{distance(scene.find(id)!!.transform.position,it.transform.position)}}?:0f
                }
            if(available!=null)return Triple(CharacterGoal.WORK,available.worksiteObjectId,available.id)
        }
        val characterPosition=scene.find(id)!!.transform.position
        val socialCandidate=scene.all().asSequence()
            .filter{it.id!=id && it.active && it.type==GameObjectType.CHARACTER && it.character!=null}
            .filter{distance(characterPosition,it.transform.position)<=18f}
            .map{candidate->candidate to social.relationship(id,candidate.id)}
            .filter{(_,bond)->bond?.isEnemy!=true}
            .filter{(_,bond)->bond==null || (bond.friendship<35f && bond.secondsSinceInteraction>=30f)}
            .minWithOrNull(compareBy<Pair<GameObject,SocialBond?>>(
                {it.second?.friendship?:0f},
                {distance(characterPosition,it.first.transform.position)}
            ))?.first
        if(socialCandidate!=null && (state.psychology.happiness<55f || state.psychology.stress>60f ||
                social.relationship(id,socialCandidate.id)==null ||
                (social.relationship(id,socialCandidate.id)?.friendship?:100f)<35f ||
                (memory?.learnedUtility(id,CharacterGoal.SOCIALIZE) ?: 0f)>0.35f)) {
            return Triple(CharacterGoal.SOCIALIZE,socialCandidate.id,null)
        }
        return Triple(CharacterGoal.WANDER,null,null)
    }

    private fun findConsumableShop(scene:GameObjectScene,food:FoodCommerceSystem,characterId:String,
        kind:ConsumableKind):Pair<String?,String>? {
        val inventory=food.inventory(characterId)
        val snapshot=food.snapshot()
        val wallet=food.wallet(characterId)
        val products=snapshot.products.filter{it.kind==kind}
        products.firstOrNull{(inventory.items[it.id]?:0)>0}?.let{return null to it.id}
        return products.asSequence().filter{wallet.balance>=it.unitPrice}
            .flatMap{product->snapshot.shops.asSequence().filter{shop->
                val stock=shop.stock.firstOrNull{it.productId==product.id}
                stock!=null && stock.quantity>0 && scene.find(shop.sceneObjectId)?.active==true &&
                    wallet.balance>=product.unitPrice*shop.priceMultiplier
            }.map{shop->Triple(shop,product,scene.find(shop.sceneObjectId)!!)}}
            .minByOrNull{distance(scene.find(characterId)!!.transform.position,it.third.transform.position)}
            ?.let{it.first.id to it.second.id}
    }

    private fun goalStillValid(state:CharacterAutonomyState,scene:GameObjectScene,food:FoodCommerceSystem,
        housing:HousingSystem,employment:EmploymentSystem,day:WorkDay,hour:Float):Boolean = when(state.goal) {
        CharacterGoal.SEEK_FOOD,CharacterGoal.SEEK_WATER -> state.targetProductId!=null &&
            food.product(state.targetProductId)!=null && if(state.targetObjectId==null)
                (food.inventory(state.characterId).items[state.targetProductId]?:0)>0
            else food.shop(state.targetObjectId)!=null
        CharacterGoal.SLEEP -> housing.homeOf(state.characterId)?.furniture?.any{it.kind==HomeFurnitureKind.BED}==true
        CharacterGoal.WORK -> employment.employee(state.characterId)?.let{it.status==EmploymentStatus.ACTIVE && it.schedule.isWorkingTime(day,hour)}==true ||
            (employment.employee(state.characterId)==null && state.targetProductId!=null &&
                employment.availableJobs().any{it.id==state.targetProductId})
        CharacterGoal.SOCIALIZE -> state.targetObjectId?.let{scene.find(it)?.active==true}==true
        else -> state.goal==CharacterGoal.WANDER || state.goal==CharacterGoal.REST || state.goal==CharacterGoal.IDLE
    }

    private fun targetPosition(scene:GameObjectScene,goal:CharacterGoal,targetId:String,housing:HousingSystem,
        characterId:String):Float3? {
        val target=scene.find(targetId)?:return null
        return if(goal==CharacterGoal.SLEEP || goal==CharacterGoal.REST) {
            val home=housing.homeOf(characterId)?:return target.transform.position
            worldPosition(scene,home.sceneRootId,target.transform.position)
        } else target.transform.position
    }

    private fun worldPosition(scene:GameObjectScene,rootId:String,local:Float3):Float3 {
        val root=scene.find(rootId)?:return local
        return Float3(root.transform.position.x+local.x,root.transform.position.y+local.y,root.transform.position.z+local.z)
    }

    private fun distance(a:Float3,b:Float3):Float {
        val x=a.x-b.x;val y=a.y-b.y;val z=a.z-b.z
        return sqrt(x*x+y*y+z*z)
    }
}
