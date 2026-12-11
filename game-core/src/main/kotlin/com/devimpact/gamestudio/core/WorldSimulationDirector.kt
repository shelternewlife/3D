package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.sqrt
import kotlin.random.Random

@Serializable
data class ProductionPlan(val id:String,val businessId:String,val marketId:String,val goodId:String,val unitsPerPeriod:Int,
    val operatingCostMinor:Long,val desiredStockRatio:Float=0.85f,val minimumDemandUnits:Long=1L,val enabled:Boolean=true) {
    init { require(id.isNotBlank()&&businessId.isNotBlank()&&marketId.isNotBlank()&&goodId.isNotBlank())
        require(unitsPerPeriod in 1..100000&&operatingCostMinor>=0L&&desiredStockRatio.isFinite()&&desiredStockRatio in 0.05f..2f&&minimumDemandUnits>=0L) }
}
@Serializable
data class ProductionDecision(val planId:String,val producedUnits:Int,val reason:String,val costMinor:Long,val resultingStock:Int)
@Serializable
data class ConsumerProfile(val characterId:String,val marketId:String,val preferredGoods:Map<String,Float>,
    val reserveBalanceMinor:Long=0L,val maxUnitsPerGood:Int=2,val purchaseCooldownPeriods:Int=1) {
    init { require(characterId.isNotBlank()&&marketId.isNotBlank()&&preferredGoods.isNotEmpty())
        require(preferredGoods.values.all{it.isFinite()&&it in 0f..1f}&&reserveBalanceMinor>=0L&&maxUnitsPerGood in 1..100&&purchaseCooldownPeriods>=0) }
}
@Serializable
data class ConsumerState(val profile:ConsumerProfile,val cooldown:Int=0,val lastPurchased:Map<String,Int> = emptyMap()) {
    init { require(cooldown>=0&&lastPurchased.values.all{it>=0}) }
}
data class ConsumerDecision(val characterId:String,val goodId:String,val quantity:Int,val unitPriceMinor:Long,val purchased:Boolean,val reason:String)
@Serializable
data class RoutineActivity(val id:String,val startHour:Int,val endHour:Int,val destination:Float3,
    val socialTargetId:String?=null,val interactionType:String="CONVERSATION",val priority:Int=0) {
    init { require(id.isNotBlank()&&startHour in 0..23&&endHour in 0..24&&startHour!=endHour)
        require(socialTargetId?.isNotBlank()!=false&&interactionType.isNotBlank())
        require(listOf(destination.x,destination.y,destination.z).all{it.isFinite()}) }
    fun isActive(hour:Int)=if(startHour<endHour) hour>=startHour&&hour<endHour else hour>=startHour||hour<endHour
}
@Serializable
data class ResidentRoutine(val characterId:String,val activities:List<RoutineActivity>) {
    init { require(characterId.isNotBlank()&&activities.isNotEmpty()&&activities.map{it.id}.distinct().size==activities.size) }
}
data class RoutineDecision(val characterId:String,val activityId:String,val destinationSet:Boolean,val socialEvent:String?=null)
@Serializable
data class TacticalCoverPoint(val id:String,val position:Float3,val protection:Float=0.5f) {
    init { require(id.isNotBlank()&&protection.isFinite()&&protection in 0f..1f) }
}
@Serializable
data class TacticalUnit(val characterId:String,val cohesion:Float=0.5f,val morale:Float=1f) {
    init { require(characterId.isNotBlank()&&cohesion.isFinite()&&cohesion in 0f..1f&&morale.isFinite()&&morale in 0f..1f) }
}
@Serializable
data class EnemyTacticalOrder(val unitId:String,val targetId:String,val mode:String,val destination:Float3,
    val cooperatingUnitIds:List<String>,val selectedCoverId:String?=null)
data class ThreatAssessment(val observerId:String,val threatId:String,val distance:Float,val severity:Float)

@Serializable
data class GeneratedMission(val id:String,val title:String,val objective:String,val targetCount:Int,val rewardMinor:Long,val timeLimitSeconds:Int,val tags:List<String>)
@Serializable
data class GeneratedCharacter(val id:String,val name:String,val role:String,val traits:List<String>,val aggression:Float,val sociability:Float,val needs:Map<String,Float>)
@Serializable
data class GeneratedWorldItem(val id:String,val name:String,val category:String,val valueMinor:Long,val weight:Float,val durability:Float,val tags:List<String>)
@Serializable
data class GeneratedWorldEvent(val id:String,val type:String,val location:Float3,val intensity:Float,val durationSeconds:Int,val affectedFactionIds:List<String>)
@Serializable
data class GeneratedScenario(val id:String,val biome:String,val difficulty:Int,val missionIds:List<String>,val characterIds:List<String>,val eventIds:List<String>,val resourceMultiplier:Float)
@Serializable
data class GeneratedContentBundle(val missions:List<GeneratedMission>,val characters:List<GeneratedCharacter>,val items:List<GeneratedWorldItem>,val events:List<GeneratedWorldEvent>,val scenario:GeneratedScenario)

/** Live simulation director: economic decisions, resident schedules, social interactions and coordinated enemy movement. */
class WorldSimulationDirector(private val economy:EconomyMarketSystem,private val scene:GameObjectScene,
    private val relationships:SocialRelationshipSystem,private val movement:PopulationMovementSystem,
    private val teams:TeamSystem,seed:Long=1L) {
    private val productionPlans=linkedMapOf<String,ProductionPlan>()
    private val consumers=linkedMapOf<String,ConsumerState>()
    private val routines=linkedMapOf<String,ResidentRoutine>()
    private val lastRoutineActivity=mutableMapOf<String,String>()
    private val socialCooldowns=mutableMapOf<String,Float>()

    fun advance(deltaSeconds:Float) {
        require(deltaSeconds.isFinite()&&deltaSeconds in 0f..3600f)
        socialCooldowns.entries.toList().forEach { (key,value) ->
            val next=(value-deltaSeconds).coerceAtLeast(0f)
            if(next==0f)socialCooldowns.remove(key) else socialCooldowns[key]=next
        }
    }

    fun registerProductionPlan(plan:ProductionPlan) {
        require(economy.good(plan.goodId)!=null&&economy.market(plan.marketId)!=null&&plan.id !in productionPlans)
        productionPlans[plan.id]=plan
    }
    fun productionPlans()=productionPlans.values.toList()

    /** Production follows recent demand and target-stock gaps, and pays real operating costs. */
    fun runProductionPeriod():List<ProductionDecision> {
        val result=mutableListOf<ProductionDecision>()
        productionPlans.values.filter{it.enabled}.forEach { plan ->
            val market=economy.market(plan.marketId)?:return@forEach
            val stock=market.stock.firstOrNull{it.goodId==plan.goodId}
            if(stock==null){result+=ProductionDecision(plan.id,0,"GOOD_NOT_LISTED",0L,0);return@forEach}
            val target=(stock.targetQuantity*plan.desiredStockRatio).toInt().coerceAtLeast(1)
            val quantity=minOf(plan.unitsPerPeriod,(target-stock.quantity).coerceAtLeast(0))
            when {
                quantity==0 -> result+=ProductionDecision(plan.id,0,"STOCK_TARGET_MET",0L,stock.quantity)
                stock.demandUnits<plan.minimumDemandUnits&&stock.quantity>stock.targetQuantity/2 ->
                    result+=ProductionDecision(plan.id,0,"INSUFFICIENT_DEMAND",0L,stock.quantity)
                economy.wallet(plan.businessId).balanceMinor<plan.operatingCostMinor ->
                    result+=ProductionDecision(plan.id,0,"INSUFFICIENT_CAPITAL",0L,stock.quantity)
                else -> {
                    if(plan.operatingCostMinor>0L)economy.debitWallet(plan.businessId,plan.operatingCostMinor)
                    economy.deliverStock(plan.marketId,plan.goodId,quantity)
                    val updated=economy.market(plan.marketId)?.stock?.firstOrNull{it.goodId==plan.goodId}?.quantity?:stock.quantity+quantity
                    result+=ProductionDecision(plan.id,quantity,"DEMAND_AND_STOCK_GAP",plan.operatingCostMinor,updated)
                }
            }
        }
        return result
    }

    fun registerConsumer(profile:ConsumerProfile) {
        require(scene.find(profile.characterId)?.let{it.active&&it.type==GameObjectType.CHARACTER&&it.character!=null}==true)
        require(economy.market(profile.marketId)!=null&&profile.preferredGoods.keys.all{economy.good(it)!=null})
        require(profile.characterId !in consumers)
        if(economy.snapshot().wallets.none{it.ownerId==profile.characterId})economy.openWallet(profile.characterId)
        consumers[profile.characterId]=ConsumerState(profile)
    }

    /** Residents rank preferred goods by preference-adjusted price and buy through the real market transaction. */
    fun runConsumerPeriod():List<ConsumerDecision> {
        val result=mutableListOf<ConsumerDecision>()
        consumers.values.toList().forEach { old ->
            if(old.cooldown>0){consumers[old.profile.characterId]=old.copy(cooldown=old.cooldown-1);return@forEach}
            val p=old.profile
            val candidates=p.preferredGoods.mapNotNull{(goodId,preference)->
                val market=economy.market(p.marketId)?:return@mapNotNull null
                val stock=market.stock.firstOrNull{it.goodId==goodId}?:return@mapNotNull null
                if(stock.quantity<=0)return@mapNotNull null
                val price=economy.quote(p.marketId,goodId)
                val funds=(economy.wallet(p.characterId).balanceMinor-p.reserveBalanceMinor).coerceAtLeast(0L)
                val quantity=minOf(p.maxUnitsPerGood,stock.quantity,(funds/price).coerceAtMost(p.maxUnitsPerGood.toLong()).toInt())
                if(quantity<=0)null else Triple(goodId,preference/(price.toDouble()/economy.good(goodId)!!.basePriceMinor).coerceAtLeast(0.01),quantity)
            }.sortedByDescending{it.second}
            val chosen=candidates.firstOrNull()
            if(chosen==null){
                result+=ConsumerDecision(p.characterId,"",0,0L,false,"NO_AFFORDABLE_PREFERRED_STOCK")
                consumers[p.characterId]=old.copy(cooldown=1)
            } else {
                val (goodId,_,quantity)=chosen
                try {
                    val trade=economy.buy(scene,p.characterId,p.marketId,goodId,quantity)
                    result+=ConsumerDecision(p.characterId,goodId,quantity,trade.trade.unitPriceMinor,true,"BEST_PREFERENCE_PRICE_SCORE")
                    consumers[p.characterId]=old.copy(cooldown=p.purchaseCooldownPeriods,lastPurchased=old.lastPurchased+(goodId to quantity))
                } catch(e:IllegalArgumentException) {
                    result+=ConsumerDecision(p.characterId,goodId,quantity,economy.quote(p.marketId,goodId),false,"TRADE_REJECTED")
                    consumers[p.characterId]=old.copy(cooldown=1)
                }
            }
        }
        return result
    }

    fun registerRoutine(routine:ResidentRoutine) {
        require(scene.find(routine.characterId)?.let{it.active&&it.type==GameObjectType.CHARACTER&&it.character!=null}==true)
        require(movement.agents().any{it.objectId==routine.characterId}){"Register resident with PopulationMovementSystem first."}
        require(routine.characterId !in routines)
        routines[routine.characterId]=routine
    }

    /** Selects scheduled activity and changes real resident movement; social choices update persistent bonds. */
    fun runResidentRoutines(hour:Int):List<RoutineDecision> {
        require(hour in 0..23)
        return routines.values.mapNotNull { routine ->
            val activity=routine.activities.filter{it.isActive(hour)}.maxByOrNull{it.priority}?:return@mapNotNull null
            if(lastRoutineActivity[routine.characterId]!=activity.id){
                movement.setDestination(routine.characterId,activity.destination)
                lastRoutineActivity[routine.characterId]=activity.id
            }
            var event:String?=null
            val targetId=activity.socialTargetId
            if(targetId!=null){
                val a=scene.find(routine.characterId)?.transform?.position
                val b=scene.find(targetId)?.transform?.position
                val socialKey=if(routine.characterId<targetId) "${routine.characterId}|$targetId" else "$targetId|${routine.characterId}"
                if(a!=null&&b!=null&&distanceSquared(a,b)<=9f&&(socialCooldowns[socialKey]?:0f)<=0f){
                    val interaction=when(activity.interactionType){
                        "HELP"->SocialInteraction.help();"GIFT"->SocialInteraction.gift()
                        "RECONCILIATION"->SocialInteraction.reconcile();"INSULT"->SocialInteraction.insult()
                        else->SocialInteraction.conversation()
                    }
                    val bond=relationships.interact(scene,routine.characterId,targetId,interaction).bond
                    socialCooldowns[socialKey]=60f
                    event=when{bond.isFriend->"FRIENDLY_INTERACTION";bond.isEnemy->"HOSTILE_RELATIONSHIP";else->"SOCIAL_BOND_UPDATED"}
                }
            }
            RoutineDecision(routine.characterId,activity.id,true,event)
        }
    }

    /** Detects hostile targets, shares target assignments and moves registered enemies to flank/cover positions. */
    fun coordinateEnemies(units:List<TacticalUnit>,cover:List<TacticalCoverPoint>,detectionRadius:Float=45f):List<EnemyTacticalOrder> {
        require(detectionRadius.isFinite()&&detectionRadius in 2f..250f)
        val active=units.mapNotNull{u->scene.find(u.characterId)?.takeIf{it.active&&it.character!=null}?.let{u to it}}
        val orders=mutableListOf<EnemyTacticalOrder>()
        active.forEach{(unit,obj)->
            val origin=obj.transform.position
            val target=active.asSequence().filter{(_,other)->other.id!=obj.id&&teams.areHostile(obj.id,other.id)}
                .mapNotNull{(_,other)->val d=sqrt(distanceSquared(origin,other.transform.position));if(d<=detectionRadius)other to d else null}
                .minByOrNull{it.second}?:return@forEach
            val targetId=target.first.id
            val allies=active.filter{(ally,allyObj)->ally.characterId!=unit.characterId&&
                teams.teamOf(ally.characterId)==teams.teamOf(unit.characterId)&&
                distanceSquared(allyObj.transform.position,origin)<=detectionRadius*detectionRadius}
                .sortedBy{distanceSquared(it.second.transform.position,target.first.transform.position)}
            val danger=(1f-target.second/detectionRadius).coerceIn(0f,1f)
            val mode=when{unit.morale<0.25f||danger>0.85f->"FALL_BACK";unit.cohesion>0.65f&&allies.size>=2->"FLANK_AND_SUPPRESS";else->"FOCUS_TARGET"}
            val tp=target.first.transform.position
            val safeCover=cover.filter{it.protection>0f}.maxByOrNull{it.protection*100f-
                sqrt(distanceSquared(it.position,tp))*0.35f-sqrt(distanceSquared(it.position,origin))*0.2f}
            val destination=when(mode){
                "FALL_BACK"->safeCover?.position?:Float3(origin.x+(origin.x-tp.x),origin.y,origin.z+(origin.z-tp.z))
                "FLANK_AND_SUPPRESS"->{val dx=origin.x-tp.x;val dz=origin.z-tp.z;val len=sqrt(dx*dx+dz*dz).coerceAtLeast(0.001f)
                    Float3(tp.x+dz/len*7f,origin.y,tp.z-dx/len*7f)}
                else->safeCover?.position?:tp
            }
            if(movement.agents().any{it.objectId==unit.characterId})movement.setDestination(unit.characterId,destination)
            orders+=EnemyTacticalOrder(unit.characterId,targetId,mode,destination,allies.take(4).map{it.first.characterId},safeCover?.id)
        }
        return orders
    }

    fun assessThreats(observerIds:List<String>,detectionRadius:Float=45f):List<ThreatAssessment>{
        require(detectionRadius.isFinite()&&detectionRadius>0f)
        val targets=scene.all().filter{it.active&&it.type==GameObjectType.CHARACTER&&it.character!=null}
        return observerIds.flatMap{id->
            val observer=scene.find(id)?.takeIf{it.active}?:return@flatMap emptyList()
            targets.filter{it.id!=id&&teams.areHostile(id,it.id)}.mapNotNull{target->
                val distance=sqrt(distanceSquared(observer.transform.position,target.transform.position))
                if(distance>detectionRadius)null else ThreatAssessment(id,target.id,distance,(1f-distance/detectionRadius).coerceIn(0f,1f))
            }.sortedByDescending{it.severity}
        }
    }

    /** Deterministic seeded content records ready for validation and instantiation by the scene host. */
    fun generateContent(seed:Long,missionCount:Int=3,characterCount:Int=8,itemCount:Int=12,eventCount:Int=4,
        location:Float3=Float3(0f,0f,0f)):GeneratedContentBundle{
        require(missionCount in 1..30&&characterCount in 1..100&&itemCount in 1..200&&eventCount in 1..50)
        require(listOf(location.x,location.y,location.z).all{it.isFinite()})
        val rng=Random(seed)
        val roles=listOf("TRADER","GUARD","SCOUT","MEDIC","BUILDER","CITIZEN","ENGINEER")
        val traits=listOf("CAUTIOUS","CURIOUS","GENEROUS","AMBITIOUS","LOYAL","SOCIABLE","RESOURCEFUL","STUBBORN")
        val goods=listOf("FOOD","WATER","TOOLS","MEDICINE","MATERIALS","FUEL","CLOTHING")
        val biomes=listOf("FOREST","DESERT","URBAN","COASTAL","MOUNTAIN","GRASSLAND")
        val eventTypes=listOf("MARKET_SHORTAGE","STORM","WILDLIFE_MIGRATION","POWER_OUTAGE","CARGO_ARRIVAL","FACTION_TENSION")
        val missions=(0 until missionCount).map{i->
            val objective=listOf("DELIVER_SUPPLIES","RESCUE_SURVIVORS","SECURE_AREA","REPAIR_INFRASTRUCTURE","INVESTIGATE_SIGNAL")[rng.nextInt(5)]
            GeneratedMission("mission-$seed-$i","Operation ${i+1}",objective,rng.nextInt(1,6),rng.nextLong(500,15001),
                rng.nextInt(300,3601),listOf(objective,biomes[rng.nextInt(biomes.size)]))
        }
        val characters=(0 until characterCount).map{i->
            GeneratedCharacter("npc-$seed-$i","Resident ${i+1}",roles[rng.nextInt(roles.size)],traits.shuffled(rng).take(rng.nextInt(2,5)),
                rng.nextFloat(),rng.nextFloat(),mapOf("hunger" to rng.nextFloat(),"thirst" to rng.nextFloat(),"fatigue" to rng.nextFloat()))
        }
        val items=(0 until itemCount).map{i->
            val category=goods[rng.nextInt(goods.size)]
            GeneratedWorldItem("item-$seed-$i","${category.lowercase().replaceFirstChar{it.uppercase()}} ${i+1}",category,
                rng.nextLong(50,5001),rng.nextFloat()*25f+0.1f,rng.nextFloat(),listOf(category))
        }
        val events=(0 until eventCount).map{i->
            GeneratedWorldEvent("event-$seed-$i",eventTypes[rng.nextInt(eventTypes.size)],
                Float3(location.x+rng.nextFloat()*100f-50f,location.y,location.z+rng.nextFloat()*100f-50f),
                rng.nextFloat(),rng.nextInt(30,1801),emptyList())
        }
        val scenario=GeneratedScenario("scenario-$seed",biomes[rng.nextInt(biomes.size)],rng.nextInt(1,11),
            missions.map{it.id},characters.map{it.id},events.map{it.id},0.65f+rng.nextFloat()*0.7f)
        return GeneratedContentBundle(missions,characters,items,events,scenario)
    }

    private fun distanceSquared(a:Float3,b:Float3):Float{val x=a.x-b.x;val y=a.y-b.y;val z=a.z-b.z;return x*x+y*y+z*z}
}
