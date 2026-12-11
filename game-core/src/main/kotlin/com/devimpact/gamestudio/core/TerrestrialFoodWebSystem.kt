package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable
data class TerrestrialFoodWebSpecies(
    val speciesId:String,
    val trophicRole:EcosystemTrophicRole,
    val biomassPerIndividualKg:Float,
    val maximumBiomassKg:Float,
    val dailyGrowthRate:Float=0f,
    val dailyMaintenanceRate:Float=0f,
    val dailyMortalityRate:Float=0f,
    val energyKjPerKg:Float=1000f,
    val nutrientDemandKgPerKgGrowth:Float=0f,
    val decompositionRatePerDay:Float=0f
) {
    init {
        require(speciesId.isNotBlank() && biomassPerIndividualKg.isFinite() && biomassPerIndividualKg>0f)
        require(maximumBiomassKg.isFinite() && maximumBiomassKg>0f)
        require(listOf(dailyGrowthRate,dailyMaintenanceRate,dailyMortalityRate,decompositionRatePerDay)
            .all { it.isFinite() && it in 0f..1f })
        require(energyKjPerKg.isFinite() && energyKjPerKg>0f)
        require(nutrientDemandKgPerKgGrowth.isFinite() && nutrientDemandKgPerKgGrowth>=0f)
        if(trophicRole==EcosystemTrophicRole.PRODUCER) require(dailyGrowthRate>0f)
        if(trophicRole==EcosystemTrophicRole.DECOMPOSER) require(decompositionRatePerDay>0f)
    }
}
@Serializable
data class TerrestrialFeedingRelation(
    val consumerId:String,val foodId:String,val dailyIntakePerConsumerKg:Float,
    val assimilationEfficiency:Float=0.1f
) {
    init {
        require(consumerId.isNotBlank()&&foodId.isNotBlank()&&consumerId!=foodId)
        require(dailyIntakePerConsumerKg.isFinite()&&dailyIntakePerConsumerKg>=0f)
        require(assimilationEfficiency.isFinite()&&assimilationEfficiency in 0f..1f)
    }
}
@Serializable
data class TerrestrialFoodWebHabitat(
    val habitatId:String,val biome:TerrestrialBiomeType,
    val biomassKg:Map<String,Float> = emptyMap(),val detritusKg:Float=0f,val nutrientsKg:Float=0f
) {
    init {
        require(habitatId.isNotBlank()&&biomassKg.values.all { it.isFinite()&&it>=0f })
        require(detritusKg.isFinite()&&detritusKg>=0f&&nutrientsKg.isFinite()&&nutrientsKg>=0f)
    }
}
@Serializable
data class TerrestrialFoodWebSnapshot(
    val version:Int=1,val elapsedDays:Double=0.0,
    val species:List<TerrestrialFoodWebSpecies> = emptyList(),
    val feedingRelations:List<TerrestrialFeedingRelation> = emptyList(),
    val habitats:List<TerrestrialFoodWebHabitat> = emptyList()
) {
    init {
        require(version==1&&elapsedDays.isFinite()&&elapsedDays>=0.0)
        require(species.map { it.speciesId }.distinct().size==species.size)
        require(habitats.map { it.habitatId }.distinct().size==habitats.size)
    }
}
data class TerrestrialFeedingFlow(
    val consumerId:String,val foodId:String,val consumedKg:Float,val assimilatedKg:Float,val energyKj:Float
)
data class TerrestrialFoodWebReport(
    val habitatId:String,val biome:TerrestrialBiomeType,val biomassKg:Map<String,Float>,
    val totalLivingBiomassKg:Float,val detritusKg:Float,val nutrientsKg:Float,
    val trophicLevels:Map<String,Int>,val extinctSpecies:List<String>
)
data class TerrestrialFoodWebAdvanceReport(
    val daysAdvanced:Float,val feedingFlows:List<TerrestrialFeedingFlow>,
    val consumedBiomassKg:Float,val energyTransferredKj:Float,
    val detritusAddedKg:Float,val nutrientsRecycledKg:Float,
    val habitats:List<TerrestrialFoodWebReport>
)

/** Biomass- and energy-accounted terrestrial food web, scoped to forest/desert/mountain/polar habitats. */
class TerrestrialFoodWebSystem(initial:TerrestrialFoodWebSnapshot=TerrestrialFoodWebSnapshot()) {
    private val species=linkedMapOf<String,TerrestrialFoodWebSpecies>().apply { initial.species.forEach { put(it.speciesId,it) } }
    private val links=initial.feedingRelations.toMutableList()
    private val habitats=linkedMapOf<String,TerrestrialFoodWebHabitat>().apply { initial.habitats.forEach { put(it.habitatId,it) } }
    var elapsedDays=initial.elapsedDays;private set
    init {
        require(links.all { it.consumerId in species&&it.foodId in species })
        require(habitats.values.all { h->h.biomassKg.keys.all { it in species } })
        validateLinks()
    }
    fun registerSpecies(p:TerrestrialFoodWebSpecies){require(p.speciesId !in species);species[p.speciesId]=p}
    fun addFeedingRelation(link:TerrestrialFeedingRelation){
        require(link !in links&&link.consumerId in species&&link.foodId in species)
        require(species.getValue(link.consumerId).trophicRole in setOf(EcosystemTrophicRole.HERBIVORE,EcosystemTrophicRole.CARNIVORE,EcosystemTrophicRole.OMNIVORE))
        require(species.getValue(link.foodId).trophicRole!=EcosystemTrophicRole.DECOMPOSER)
        links+=link
    }
    fun addHabitat(h:TerrestrialFoodWebHabitat){
        require(h.habitatId !in habitats&&h.biomassKg.keys.all { it in species })
        h.biomassKg.forEach { (id,mass)->require(mass<=species.getValue(id).maximumBiomassKg) }
        habitats[h.habitatId]=h
    }
    fun setBiomass(habitatId:String,speciesId:String,biomassKg:Float){
        require(biomassKg.isFinite()&&biomassKg>=0f&&speciesId in species)
        val h=habitat(habitatId);require(biomassKg<=species.getValue(speciesId).maximumBiomassKg)
        habitats[habitatId]=h.copy(biomassKg=h.biomassKg+(speciesId to biomassKg))
    }
    fun habitat(id:String)=habitats[id]?:error("Unknown terrestrial food-web habitat: $id")
    fun snapshot()=TerrestrialFoodWebSnapshot(elapsedDays=elapsedDays,species=species.values.toList(),
        feedingRelations=links.toList(),habitats=habitats.values.toList())
    fun trophicLevels():Map<String,Int>{
        val levels=species.keys.associateWith { if(species.getValue(it).trophicRole==EcosystemTrophicRole.PRODUCER)1 else 2 }.toMutableMap()
        repeat(species.size){
            links.forEach { link->levels[link.consumerId]=maxOf(levels[link.consumerId]?:2,(levels[link.foodId]?:1)+1) }
        }
        return levels
    }
    fun reports()=habitats.values.map { h->
        val live=h.biomassKg.filterValues { it>0f }
        TerrestrialFoodWebReport(h.habitatId,h.biome,h.biomassKg,h.biomassKg.values.sum(),h.detritusKg,h.nutrientsKg,
            trophicLevels(),species.keys.filter { (h.biomassKg[it]?:0f)<=0f })
    }
    fun advance(deltaDays:Float):TerrestrialFoodWebAdvanceReport{
        require(deltaDays.isFinite()&&deltaDays in 0f..30f)
        val flows=mutableListOf<TerrestrialFeedingFlow>();var detritusAdded=0f;var recycled=0f;var remaining=deltaDays
        while(remaining>0.00001f){
            val dt=minOf(remaining,0.25f)
            for((id,original) in habitats.toMap()){
                val biomass=original.biomassKg.toMutableMap();var detritus=original.detritusKg;var nutrients=original.nutrientsKg
                for(p in species.values.filter { it.trophicRole==EcosystemTrophicRole.PRODUCER }){
                    val current=biomass[p.speciesId]?:0f
                    val potential=current*p.dailyGrowthRate*dt*(1f-current/p.maximumBiomassKg).coerceAtLeast(0f)
                    val growth=if(p.nutrientDemandKgPerKgGrowth<=0f)potential else minOf(potential,nutrients/p.nutrientDemandKgPerKgGrowth)
                    biomass[p.speciesId]=minOf(p.maximumBiomassKg,current+growth)
                    nutrients=(nutrients-growth*p.nutrientDemandKgPerKgGrowth).coerceAtLeast(0f)
                }
                data class Request(val link:TerrestrialFeedingRelation,val amount:Float)
                val requests=links.mapNotNull { l->
                    val consumer=biomass[l.consumerId]?:0f
                    if(consumer<=0f)null else Request(l,consumer*l.dailyIntakePerConsumerKg*dt)
                }
                val totals=requests.groupBy { it.link.foodId }.mapValues { (_,rs)->rs.sumOf { it.amount.toDouble() }.toFloat() }
                val consumed=mutableMapOf<String,Float>()
                for(r in requests){
                    val available=biomass[r.link.foodId]?:0f
                    val requested=totals.getValue(r.link.foodId)
                    val eaten=if(requested<=0f)0f else r.amount*minOf(1f,available/requested)
                    consumed[r.link.foodId]=(consumed[r.link.foodId]?:0f)+eaten
                    val cp=species.getValue(r.link.consumerId);val current=biomass[r.link.consumerId]?:0f
                    val assimilated=minOf(eaten*r.link.assimilationEfficiency,(cp.maximumBiomassKg-current).coerceAtLeast(0f))
                    biomass[r.link.consumerId]=current+assimilated
                    detritus+=eaten-assimilated;detritusAdded+=eaten-assimilated
                    flows+=TerrestrialFeedingFlow(r.link.consumerId,r.link.foodId,eaten,assimilated,
                        eaten*species.getValue(r.link.foodId).energyKjPerKg*r.link.assimilationEfficiency)
                }
                consumed.forEach { (food,mass)->biomass[food]=((biomass[food]?:0f)-mass).coerceAtLeast(0f) }
                for(p in species.values.filter { it.trophicRole in setOf(EcosystemTrophicRole.HERBIVORE,EcosystemTrophicRole.CARNIVORE,EcosystemTrophicRole.OMNIVORE) }){
                    val current=biomass[p.speciesId]?:0f
                    val loss=minOf(current,current*(p.dailyMaintenanceRate+p.dailyMortalityRate)*dt)
                    biomass[p.speciesId]=(current-loss).coerceAtLeast(0f);detritus+=loss;detritusAdded+=loss
                }
                val decomposers=species.values.filter { it.trophicRole==EcosystemTrophicRole.DECOMPOSER }
                val capacity=decomposers.sumOf { ((biomass[it.speciesId]?:0f)*it.decompositionRatePerDay*dt).toDouble() }.toFloat()
                val processed=minOf(detritus,capacity)
                if(processed>0f){
                    detritus-=processed;nutrients+=processed*0.7f;recycled+=processed*0.7f
                    val weight=decomposers.sumOf { (biomass[it.speciesId]?:0f).toDouble() }.toFloat()
                    if(weight>0f)decomposers.forEach { p->
                        val share=(biomass[p.speciesId]?:0f)/weight
                        biomass[p.speciesId]=minOf(p.maximumBiomassKg,(biomass[p.speciesId]?:0f)+processed*0.1f*share)
                    }
                }
                habitats[id]=original.copy(biomassKg=biomass,detritusKg=detritus,nutrientsKg=nutrients)
            }
            elapsedDays+=dt;remaining-=dt
        }
        return TerrestrialFoodWebAdvanceReport(deltaDays,flows,flows.sumOf { it.consumedKg.toDouble() }.toFloat(),
            flows.sumOf { it.energyKj.toDouble() }.toFloat(),detritusAdded,recycled,reports())
    }
    private fun validateLinks(){
        links.forEach { l->
            require(l.consumerId in species&&l.foodId in species)
            require(species.getValue(l.consumerId).trophicRole in setOf(EcosystemTrophicRole.HERBIVORE,EcosystemTrophicRole.CARNIVORE,EcosystemTrophicRole.OMNIVORE))
            require(species.getValue(l.foodId).trophicRole!=EcosystemTrophicRole.DECOMPOSER)
        }
    }
}
