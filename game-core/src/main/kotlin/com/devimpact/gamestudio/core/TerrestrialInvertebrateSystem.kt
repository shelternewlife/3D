package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.min

@Serializable
enum class InvertebrateKind { BEE, ANT, BUTTERFLY, SPIDER, FLY, WORM }
@Serializable
enum class ButterflyLifeStage { EGG, LARVA, PUPA, ADULT }

@Serializable
data class InvertebrateSpeciesProfile(
    val speciesId:String,
    val kind:InvertebrateKind,
    val eggDurationDays:Float=4f,\n    val larvalDurationDays:Float=14f,\n    val pupaDurationDays:Float=10f,
    val dailyFoodNeed:Float=0.01f,
    val dailyMortality:Float=0.002f,
    val dailyReproduction:Float=0.01f,
    val pollinationPerAdultPerDay:Float=0f,
    val predationPerAdultPerDay:Float=0f,
    val decompositionPerAdultPerDay:Float=0f,
    val soilAerationPerAdultPerDay:Float=0f,
    val maximumPopulation:Int=1_000_000
) {
    init {
        require(speciesId.isNotBlank()&&listOf(eggDurationDays,larvalDurationDays,pupaDurationDays).all { it.isFinite()&&it>0f })
        require(listOf(dailyFoodNeed,dailyMortality,dailyReproduction,pollinationPerAdultPerDay,
            predationPerAdultPerDay,decompositionPerAdultPerDay,soilAerationPerAdultPerDay).all { it.isFinite()&&it>=0f })
        require(dailyMortality<=1f&&dailyReproduction<=1f&&maximumPopulation>0)
        when(kind){
            InvertebrateKind.BEE,InvertebrateKind.BUTTERFLY -> require(pollinationPerAdultPerDay>0f)
            InvertebrateKind.SPIDER -> require(predationPerAdultPerDay>0f)
            InvertebrateKind.FLY,InvertebrateKind.WORM -> require(decompositionPerAdultPerDay>0f)
            InvertebrateKind.ANT -> require(dailyFoodNeed>0f)
        }
    }
}
@Serializable
data class InvertebrateCohort(
    val ageDays:Float,val count:Int,val health:Float=1f,
    val butterflyStage:ButterflyLifeStage=ButterflyLifeStage.ADULT
) {
    init { require(ageDays.isFinite()&&ageDays>=0f&&count>=0&&health.isFinite()&&health in 0f..1f) }
}
@Serializable
data class InvertebrateHabitat(
    val habitatId:String,
    val floweringPlantUnits:Float,
    val nectarUnits:Float,
    val pollenUnits:Float,
    val detritusKg:Float,
    val soilOrganicMatterKg:Float,
    val preyBiomassKg:Float,
    val soilNutrientsKg:Float=0f,
    val soilAeration:Float=0f,
    val disturbance:Float=0f,
    val populations:Map<String,List<InvertebrateCohort>> = emptyMap()
) {
    init {
        require(habitatId.isNotBlank())
        require(listOf(floweringPlantUnits,nectarUnits,pollenUnits,detritusKg,soilOrganicMatterKg,
            preyBiomassKg,soilNutrientsKg,soilAeration,disturbance).all { it.isFinite()&&it>=0f })
        require(disturbance<=1f&&populations.values.flatten().all { it.count>=0 })
    }
}
@Serializable
data class InvertebrateSnapshot(
    val version:Int=1,val elapsedDays:Double=0.0,
    val species:List<InvertebrateSpeciesProfile> = emptyList(),
    val habitats:List<InvertebrateHabitat> = emptyList(),
    val fractionalBirths:Map<String,Float> = emptyMap()
) {
    init {
        require(version==1&&elapsedDays.isFinite()&&elapsedDays>=0.0)
        require(species.map { it.speciesId }.distinct().size==species.size)
        require(habitats.map { it.habitatId }.distinct().size==habitats.size)
        require(fractionalBirths.values.all { it.isFinite()&&it in 0f..0.999999f })
    }
}
data class InvertebrateHabitatReport(
    val habitatId:String,val populations:Map<String,Int>,
    val pollinationEvents:Float,val preyConsumedKg:Float,val detritusConsumedKg:Float,
    val soilOrganicMatterConsumedKg:Float,val nutrientsReleasedKg:Float,
    val soilAerationAdded:Float,val nectarRemaining:Float,val pollenRemaining:Float
)
data class InvertebrateAdvanceReport(
    val daysAdvanced:Float,val births:Int,val deaths:Int,val pollinationEvents:Float,
    val preyConsumedKg:Float,val detritusConsumedKg:Float,val soilOrganicMatterConsumedKg:Float,
    val nutrientsReleasedKg:Float,val soilAerationAdded:Float,
    val habitats:List<InvertebrateHabitatReport>
)

/**
 * Population-level functional ecology for six terrestrial invertebrate groups.
 * Bees and adult butterflies pollinate; ants forage; spiders capture prey; flies process
 * detritus; worms process soil organic matter and increase soil aeration. Butterflies
 * progress through egg, larva, pupa and adult cohorts.
 */
class TerrestrialInvertebrateSystem(initial:InvertebrateSnapshot=InvertebrateSnapshot()) {
    private val species=linkedMapOf<String,InvertebrateSpeciesProfile>().apply { initial.species.forEach { put(it.speciesId,it) } }
    private val habitats=linkedMapOf<String,InvertebrateHabitat>().apply { initial.habitats.forEach { put(it.habitatId,it) } }
    private val birthRemainders=initial.fractionalBirths.toMutableMap()
    var elapsedDays=initial.elapsedDays;private set
    init {
        require(habitats.values.all { h->h.populations.keys.all { it in species } })
    }
    fun registerSpecies(profile:InvertebrateSpeciesProfile){
        require(profile.speciesId !in species);species[profile.speciesId]=profile
    }
    fun addHabitat(habitat:InvertebrateHabitat){
        require(habitat.habitatId !in habitats&&habitat.populations.keys.all { it in species })
        habitats[habitat.habitatId]=habitat
    }
    fun setPopulation(habitatId:String,speciesId:String,cohorts:List<InvertebrateCohort>){
        val h=habitat(habitatId);val p=species[speciesId]?:error("Unknown invertebrate species: $speciesId")
        require(cohorts.sumOf { it.count }<=p.maximumPopulation)
        require(p.kind==InvertebrateKind.BUTTERFLY||cohorts.all { it.butterflyStage==ButterflyLifeStage.ADULT })
        habitats[habitatId]=h.copy(populations=h.populations+(speciesId to cohorts))
    }
    fun updateResources(habitatId:String,floweringPlantUnits:Float?=null,nectarUnits:Float?=null,
        pollenUnits:Float?=null,detritusKg:Float?=null,soilOrganicMatterKg:Float?=null,
        preyBiomassKg:Float?=null,soilNutrientsKg:Float?=null,disturbance:Float?=null){
        val h=habitat(habitatId)
        val values=listOf(floweringPlantUnits,nectarUnits,pollenUnits,detritusKg,soilOrganicMatterKg,
            preyBiomassKg,soilNutrientsKg,disturbance).filterNotNull()
        require(values.all { it.isFinite()&&it>=0f }&&(disturbance==null||disturbance<=1f))
        habitats[habitatId]=h.copy(floweringPlantUnits=floweringPlantUnits?:h.floweringPlantUnits,
            nectarUnits=nectarUnits?:h.nectarUnits,pollenUnits=pollenUnits?:h.pollenUnits,
            detritusKg=detritusKg?:h.detritusKg,soilOrganicMatterKg=soilOrganicMatterKg?:h.soilOrganicMatterKg,
            preyBiomassKg=preyBiomassKg?:h.preyBiomassKg,soilNutrientsKg=soilNutrientsKg?:h.soilNutrientsKg,
            disturbance=disturbance?:h.disturbance)
    }
    fun habitat(id:String)=habitats[id]?:error("Unknown invertebrate habitat: $id")
    fun snapshot()=InvertebrateSnapshot(elapsedDays=elapsedDays,species=species.values.toList(),
        habitats=habitats.values.toList(),fractionalBirths=birthRemainders.toMap())
    fun reports()=habitats.values.map { report(it,0f,0f,0f,0f,0f,0f) }

    fun advance(deltaDays:Float):InvertebrateAdvanceReport {
        require(deltaDays.isFinite()&&deltaDays in 0f..30f)
        var left=deltaDays;var births=0;var deaths=0;var pollination=0f
        var preyConsumed=0f;var detritusConsumed=0f;var soilConsumed=0f;var nutrientsReleased=0f;var aeration=0f
        val perHabitat=mutableMapOf<String,FloatArray>()
        while(left>0.00001f){
            val dt=min(left,0.25f)
            for((id,old) in habitats.toMap()){
                var nectar=old.nectarUnits;var pollen=old.pollenUnits;var flowers=old.floweringPlantUnits;var detritus=old.detritusKg
                var soilOrganic=old.soilOrganicMatterKg;var prey=old.preyBiomassKg;var nutrients=old.soilNutrientsKg
                var soilAir=old.soilAeration
                val groups=old.populations.toMutableMap()\n                var habitatPollination=0f;var habitatPrey=0f;var habitatDetritus=0f;var habitatSoil=0f;var habitatNutrients=0f;var habitatAeration=0f
                for((sid,cohorts) in old.populations){
                    val p=species.getValue(sid);val next=mutableListOf<InvertebrateCohort>()
                    for(c in cohorts){
                        var age=c.ageDays+dt;var count=c.count;var health=c.health
                        if(count<=0)continue
                        when(p.kind){
                            InvertebrateKind.BEE -> {
                                val need=count*p.dailyFoodNeed*dt
                                val taken=minOf(nectar,need);nectar-=taken
                                val pollenTaken=minOf(pollen,need*0.35f);pollen-=pollenTaken
                                val fit=if(need<=0f)1f else minOf(1f,(taken+pollenTaken)/need)
                                health=(health+(fit-0.6f)*0.025f*dt-old.disturbance*0.015f*dt).coerceIn(0f,1f)
                                val service=count*p.pollinationPerAdultPerDay*dt*(taken/need.coerceAtLeast(0.0001f)).coerceIn(0f,1f)
                                pollination+=service;habitatPollination+=service
                                val key="$id|$sid";val exact=count*p.dailyReproduction*dt+ (birthRemainders[key]?:0f)
                                val born=exact.toInt();birthRemainders[key]=exact-born.toFloat()
                                val cap=(p.maximumPopulation-groups[sid].orEmpty().sumOf { it.count }).coerceAtLeast(0)
                                val actual=minOf(born,cap);if(actual>0){next+=InvertebrateCohort(0f,actual,0.85f);births+=actual}
                            }
                            InvertebrateKind.ANT -> {
                                val need=count*p.dailyFoodNeed*dt;val taken=minOf(detritus,need)
                                detritus-=taken;detritusConsumed+=taken;habitatDetritus+=taken
                                health=(health+((if(need<=0f)1f else taken/need)-0.55f)*0.02f*dt-old.disturbance*0.01f*dt).coerceIn(0f,1f)
                            }
                            InvertebrateKind.BUTTERFLY -> {
                                when(c.butterflyStage){
                                    ButterflyLifeStage.EGG -> if(age>=p.eggDurationDays){age-=p.eggDurationDays;next+=c.copy(ageDays=age,butterflyStage=ButterflyLifeStage.LARVA);continue}
                                    ButterflyLifeStage.LARVA -> {
                                        val need=count*p.dailyFoodNeed*dt;val taken=minOf(flowers,need);flowers-=taken
                                        val fit=if(need<=0f)1f else taken/need
                                        health=(health+(fit-0.5f)*0.02f*dt).coerceIn(0f,1f)
                                        if(age>=p.larvalDurationDays){age-=p.larvalDurationDays;next+=c.copy(ageDays=age,health=health,butterflyStage=ButterflyLifeStage.PUPA);continue}
                                    }
                                    ButterflyLifeStage.PUPA -> if(age>=p.pupaDurationDays){age-=p.pupaDurationDays;next+=c.copy(ageDays=age,health=health,butterflyStage=ButterflyLifeStage.ADULT);continue}
                                    ButterflyLifeStage.ADULT -> {
                                        val need=count*p.dailyFoodNeed*dt;val taken=minOf(nectar,need);nectar-=taken
                                        val fit=if(need<=0f)1f else taken/need
                                        health=(health+(fit-0.55f)*0.025f*dt).coerceIn(0f,1f)
                                        val service=count*p.pollinationPerAdultPerDay*dt*fit;pollination+=service;habitatPollination+=service
                                        val key="$id|$sid|eggs";val exact=count*p.dailyReproduction*dt+(birthRemainders[key]?:0f)
                                        val born=exact.toInt();birthRemainders[key]=exact-born
                                        val cap=(p.maximumPopulation-groups[sid].orEmpty().sumOf { it.count }).coerceAtLeast(0)
                                        val actual=minOf(born,cap);if(actual>0){next+=InvertebrateCohort(0f,actual,0.8f,ButterflyLifeStage.EGG);births+=actual}
                                    }
                                }
                            }
                            InvertebrateKind.SPIDER -> {
                                val eaten=minOf(prey,count*p.predationPerAdultPerDay*dt)
                                prey-=eaten;preyConsumed+=eaten;habitatPrey+=eaten
                                val fit=if(p.predationPerAdultPerDay<=0f)1f else eaten/(count*p.predationPerAdultPerDay*dt).coerceAtLeast(0.0001f)
                                health=(health+(fit-0.5f)*0.02f*dt).coerceIn(0f,1f)
                            }
                            InvertebrateKind.FLY -> {
                                val eaten=minOf(detritus,count*p.dailyFoodNeed*dt)
                                detritus-=eaten;detritusConsumed+=eaten;habitatDetritus+=eaten
                                val processed=minOf(detritus,count*p.decompositionPerAdultPerDay*dt)
                                detritus-=processed;nutrients+=processed*0.65f;nutrientsReleased+=processed*0.65f;habitatNutrients+=processed*0.65f
                                health=(health+((if(p.dailyFoodNeed<=0f)1f else eaten/(count*p.dailyFoodNeed*dt).coerceAtLeast(0.0001f))-0.5f)*0.02f*dt).coerceIn(0f,1f)
                            }
                            InvertebrateKind.WORM -> {
                                val eaten=minOf(soilOrganic,count*p.dailyFoodNeed*dt)
                                soilOrganic-=eaten;soilConsumed+=eaten;habitatSoil+=eaten
                                val processed=minOf(soilOrganic,count*p.decompositionPerAdultPerDay*dt)
                                soilOrganic-=processed;nutrients+=processed*0.75f;nutrientsReleased+=processed*0.75f;habitatNutrients+=processed*0.75f
                                val air=count*p.soilAerationPerAdultPerDay*dt
                                soilAir+=air;aeration+=air;habitatAeration+=air
                                health=(health+((if(p.dailyFoodNeed<=0f)1f else eaten/(count*p.dailyFoodNeed*dt).coerceAtLeast(0.0001f))-0.5f)*0.02f*dt).coerceIn(0f,1f)
                            }
                        }
                        val mortality=(p.dailyMortality+(1f-health)*0.015f+old.disturbance*0.01f).coerceIn(0f,1f)
                        val lost=minOf(count,(count*mortality*dt).toInt());count-=lost;deaths+=lost
                        if(count>0)next+=c.copy(ageDays=age,count=count,health=health)
                    }
                    groups[sid]=next
                }
                habitats[id]=old.copy(nectarUnits=nectar,pollenUnits=pollen,detritusKg=detritus,
                    floweringPlantUnits=flowers,soilOrganicMatterKg=soilOrganic,preyBiomassKg=prey,soilNutrientsKg=nutrients,
                    soilAeration=soilAir,populations=groups)
                val previous=perHabitat[id]?:FloatArray(6)\n                val current=floatArrayOf(habitatPollination,habitatPrey,habitatDetritus,habitatSoil,habitatNutrients,habitatAeration)\n                perHabitat[id]=FloatArray(6){previous[it]+current[it]}
            }
            elapsedDays+=dt;left-=dt
        }
        val reports=habitats.values.map { h->
            val values=perHabitat[h.habitatId]?:FloatArray(6)
            report(h,values[0],values[1],values[2],values[3],values[4],values[5])
        }
        return InvertebrateAdvanceReport(deltaDays,births,deaths,pollination,preyConsumed,detritusConsumed,
            soilConsumed,nutrientsReleased,aeration,reports)
    }
    private fun report(h:InvertebrateHabitat,pollination:Float,prey:Float,detritus:Float,soil:Float,
        nutrients:Float,aeration:Float,unused:Float)=InvertebrateHabitatReport(
        h.habitatId,h.populations.mapValues { (_,groups)->groups.sumOf { it.count } },
        pollination,prey,detritus,soil,nutrients,aeration,h.nectarUnits,h.pollenUnits)
}
