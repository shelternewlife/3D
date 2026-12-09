package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@Serializable
enum class TerrestrialBiomeType { FOREST, DESERT, MOUNTAIN, POLAR }
@Serializable
enum class TerrestrialDiet { HERBIVORE, CARNIVORE, OMNIVORE }
@Serializable
data class TerrestrialSpeciesProfile(val speciesId:String,val biome:TerrestrialBiomeType,val diet:TerrestrialDiet,
    val preferredTemperatureC:Float,val temperatureToleranceC:Float,val waterNeedLitresPerIndividualDay:Float,
    val foodNeedKgPerIndividualDay:Float,val reproductionPerAdultPerDay:Float,val dailyMortality:Float,
    val migrationRatePerDay:Float=0f,val maximumPopulationPerHabitat:Int=100000) {
    init {
        require(speciesId.isNotBlank()&&listOf(preferredTemperatureC,temperatureToleranceC,waterNeedLitresPerIndividualDay,
            foodNeedKgPerIndividualDay,reproductionPerAdultPerDay,dailyMortality,migrationRatePerDay).all { it.isFinite() })
        require(temperatureToleranceC>0f&&waterNeedLitresPerIndividualDay>=0f&&foodNeedKgPerIndividualDay>=0f&&
            reproductionPerAdultPerDay in 0f..1f&&dailyMortality in 0f..1f&&migrationRatePerDay in 0f..1f&&maximumPopulationPerHabitat>0)
    }
}
@Serializable
data class TerrestrialWildlifeCohort(val ageDays:Float,val count:Int,val health:Float=1f) {
    init { require(ageDays.isFinite()&&ageDays>=0f&&count>=0&&health.isFinite()&&health in 0f..1f) }
}
@Serializable
data class TerrestrialBiomeHabitat(val id:String,val biome:TerrestrialBiomeType,val areaHectares:Float,
    val temperatureC:Float,val rainfallMmPerDay:Float,val soilWaterLitres:Float,val waterCapacityLitres:Float,
    val plantBiomassKg:Float,val preyBiomassKg:Float,val snowCover:Float=0f,val elevationMetres:Float=0f,
    val disturbance:Float=0f,val connectedIds:List<String> = emptyList(),
    val populations:Map<String,List<TerrestrialWildlifeCohort>> = emptyMap()) {
    init {
        require(id.isNotBlank()&&listOf(areaHectares,temperatureC,rainfallMmPerDay,soilWaterLitres,waterCapacityLitres,
            plantBiomassKg,preyBiomassKg,snowCover,elevationMetres,disturbance).all { it.isFinite() })
        require(areaHectares>0f&&rainfallMmPerDay>=0f&&soilWaterLitres>=0f&&waterCapacityLitres>0f&&
            soilWaterLitres<=waterCapacityLitres&&plantBiomassKg>=0f&&preyBiomassKg>=0f&&snowCover in 0f..1f&&
            elevationMetres>=0f&&disturbance in 0f..1f&&id !in connectedIds&&connectedIds.distinct().size==connectedIds.size)
    }
}
@Serializable
data class TerrestrialBiomeSnapshot(val version:Int=1,val elapsedDays:Double=0.0,
    val species:List<TerrestrialSpeciesProfile> = emptyList(),val habitats:List<TerrestrialBiomeHabitat> = emptyList()) {
    init { require(version==1&&elapsedDays.isFinite()&&elapsedDays>=0.0)
        require(species.map { it.speciesId }.distinct().size==species.size&&habitats.map { it.id }.distinct().size==habitats.size) }
}
data class TerrestrialBiomeReport(val habitatId:String,val biome:TerrestrialBiomeType,val totalAnimals:Int,
    val populations:Map<String,Int>,val plantBiomassKg:Float,val preyBiomassKg:Float,
    val soilWaterLitres:Float,val habitatSuitability:Float)
data class TerrestrialBiomeAdvanceReport(val daysAdvanced:Float,val births:Int,val deaths:Int,
    val foodConsumedKg:Float,val waterConsumedLitres:Float,val migrations:Int,val habitats:List<TerrestrialBiomeReport>)

/** Shared but biome-parameterized ecology for forests, deserts, mountains and polar habitats. */
class TerrestrialBiomeSystem(initial:TerrestrialBiomeSnapshot=TerrestrialBiomeSnapshot()) {
    private val species=linkedMapOf<String,TerrestrialSpeciesProfile>().apply { initial.species.forEach { put(it.speciesId,it) } }
    private val habitats=linkedMapOf<String,TerrestrialBiomeHabitat>().apply { initial.habitats.forEach { put(it.id,it) } }
    var elapsedDays=initial.elapsedDays;private set
    init { habitats.values.forEach { h->require(h.populations.keys.all { it in species }&&h.connectedIds.all { it in habitats })
        require(h.populations.keys.all { species.getValue(it).biome==h.biome }) } }
    fun registerSpecies(p:TerrestrialSpeciesProfile){require(p.speciesId !in species);species[p.speciesId]=p}
    fun addHabitat(h:TerrestrialBiomeHabitat){require(h.id !in habitats&&h.connectedIds.all { it in habitats }&&h.populations.keys.all { it in species })
        require(h.populations.keys.all { species.getValue(it).biome==h.biome });habitats[h.id]=h}
    fun connect(a:String,b:String){require(a!=b);val x=habitat(a);val y=habitat(b)
        habitats[a]=x.copy(connectedIds=(x.connectedIds+b).distinct());habitats[b]=y.copy(connectedIds=(y.connectedIds+a).distinct())}
    fun setPopulation(id:String,speciesId:String,cohorts:List<TerrestrialWildlifeCohort>){
        val h=habitat(id);val p=species[speciesId]?:error("Unknown species")
        require(p.biome==h.biome&&cohorts.sumOf { it.count }<=p.maximumPopulationPerHabitat)
        habitats[id]=h.copy(populations=h.populations+(speciesId to cohorts))
    }
    fun updateEnvironment(id:String,temperatureC:Float?=null,rainfallMmPerDay:Float?=null,soilWaterLitres:Float?=null,
        plantBiomassKg:Float?=null,preyBiomassKg:Float?=null,snowCover:Float?=null,disturbance:Float?=null){
        val h=habitat(id);val water=soilWaterLitres?:h.soilWaterLitres
        require(water.isFinite()&&water in 0f..h.waterCapacityLitres)
        habitats[id]=h.copy(temperatureC=temperatureC?:h.temperatureC,rainfallMmPerDay=rainfallMmPerDay?:h.rainfallMmPerDay,
            soilWaterLitres=water,plantBiomassKg=plantBiomassKg?:h.plantBiomassKg,preyBiomassKg=preyBiomassKg?:h.preyBiomassKg,
            snowCover=snowCover?:h.snowCover,disturbance=disturbance?:h.disturbance)
    }
    fun habitat(id:String)=habitats[id]?:error("Unknown terrestrial habitat: $id")
    fun snapshot()=TerrestrialBiomeSnapshot(elapsedDays=elapsedDays,species=species.values.toList(),habitats=habitats.values.toList())
    fun reports()=habitats.values.map(::report)
    fun advance(deltaDays:Float):TerrestrialBiomeAdvanceReport{
        require(deltaDays.isFinite()&&deltaDays in 0f..30f)
        var left=deltaDays;var births=0;var deaths=0;var food=0f;var water=0f;var migrations=0
        while(left>0.00001f){
            val dt=min(left,0.25f)
            for((id,old) in habitats.toMap()){
                val rainfall=old.rainfallMmPerDay*old.areaHectares*10f*dt
                var soil=(old.soilWaterLitres+rainfall).coerceAtMost(old.waterCapacityLitres)
                var plants=(old.plantBiomassKg+old.rainfallMmPerDay*old.areaHectares*0.02f*dt-
                    old.temperatureC.coerceAtLeast(0f)*old.areaHectares*0.001f*dt).coerceAtLeast(0f)
                var prey=old.preyBiomassKg
                val next=old.populations.toMutableMap()
                for((sid,groups) in old.populations){
                    val p=species.getValue(sid);val suitable=suitability(old,p)
                    val updated=mutableListOf<TerrestrialWildlifeCohort>()
                    for(g in groups){
                        val waterNeed=g.count*p.waterNeedLitresPerIndividualDay*dt
                        val waterTaken=min(soil,waterNeed);soil-=waterTaken;water+=waterTaken
                        val foodPool=if(p.diet==TerrestrialDiet.HERBIVORE)plants else if(p.diet==TerrestrialDiet.CARNIVORE)prey else plants+prey
                        val requested=g.count*p.foodNeedKgPerIndividualDay*dt
                        val eaten=min(foodPool,requested)
                        if(p.diet==TerrestrialDiet.HERBIVORE)plants-=eaten
                        else if(p.diet==TerrestrialDiet.CARNIVORE)prey-=eaten
                        else {val plantPart=min(plants,eaten*0.5f);plants-=plantPart;prey-=(eaten-plantPart).coerceAtMost(prey)}
                        food+=eaten
                        val foodFit=if(requested<=0f)1f else eaten/requested
                        val waterFit=if(waterNeed<=0f)1f else waterTaken/waterNeed
                        val health=(g.health+(min(foodFit,waterFit)-0.55f)*0.025f*dt-old.disturbance*0.01f*dt).coerceIn(0f,1f)
                        val mortality=(p.dailyMortality+(1f-suitable)*0.025f+(1f-health)*0.02f+old.disturbance*0.02f).coerceIn(0f,1f)
                        val expected=g.count*mortality*dt
                        val lost=min(g.count,expected.toInt());deaths+=lost
                        val survivors=g.count-lost
                        if(survivors>0)updated+=TerrestrialWildlifeCohort(g.ageDays+dt,survivors,health)
                    }
                    val adults=updated.filter { it.ageDays>=365f }.sumOf { it.count }
                    val newborn=(adults*p.reproductionPerAdultPerDay*suitable*dt).toInt()
                    val capped=min(newborn,(p.maximumPopulationPerHabitat-updated.sumOf { it.count }).coerceAtLeast(0))
                    if(capped>0){updated+=TerrestrialWildlifeCohort(0f,capped,0.8f);births+=capped}
                    next[sid]=updated
                }
                habitats[id]=old.copy(soilWaterLitres=soil,plantBiomassKg=plants,preyBiomassKg=prey,populations=next)
            }
            migrations+=migrate(dt)
            elapsedDays+=dt;left-=dt
        }
        return TerrestrialBiomeAdvanceReport(deltaDays,births,deaths,food,water,migrations,reports())
    }
    private fun migrate(dt:Float):Int{
        var moved=0
        for(sourceId in habitats.keys.toList()) for(p in species.values){
            val source=habitats[sourceId]?:continue
            if(source.biome!=p.biome)continue
            val groups=source.populations[p.speciesId].orEmpty();val total=groups.sumOf { it.count };if(total==0)continue
            val destination=source.connectedIds.mapNotNull { habitats[it] }.filter { it.biome==p.biome }
                .maxByOrNull { suitability(it,p) }?:continue
            if(suitability(destination,p)<=suitability(source,p)+0.12f)continue
            val current=destination.populations[p.speciesId].orEmpty()
            val cap=(p.maximumPopulationPerHabitat-current.sumOf { it.count }).coerceAtLeast(0)
            val amount=min((total*p.migrationRatePerDay*dt).toInt(),cap);if(amount<=0)continue
            var left=amount;val remain=mutableListOf<TerrestrialWildlifeCohort>();val transfer=mutableListOf<TerrestrialWildlifeCohort>()
            for(g in groups){val take=min(left,g.count);if(take>0)transfer+=g.copy(count=take);if(g.count>take)remain+=g.copy(count=g.count-take);left-=take}
            val s=habitats.getValue(sourceId);val d=habitats.getValue(destination.id)
            habitats[sourceId]=s.copy(populations=s.populations+(p.speciesId to remain))
            habitats[d.id]=d.copy(populations=d.populations+(p.speciesId to (d.populations[p.speciesId].orEmpty()+transfer)))
            moved+=amount
        }
        return moved
    }
    private fun suitability(h:TerrestrialBiomeHabitat,p:TerrestrialSpeciesProfile):Float{
        val temp=(1f-abs(h.temperatureC-p.preferredTemperatureC)/p.temperatureToleranceC).coerceIn(0f,1f)
        val water=(h.soilWaterLitres/h.waterCapacityLitres).coerceIn(0f,1f)
        val food=if(p.diet==TerrestrialDiet.CARNIVORE)h.preyBiomassKg/(h.preyBiomassKg+100f)
            else h.plantBiomassKg/(h.plantBiomassKg+100f)
        val biome=when(h.biome){
            TerrestrialBiomeType.FOREST -> (0.6f+water*0.4f)*(1f-h.disturbance*0.4f)
            TerrestrialBiomeType.DESERT -> (0.45f+temp*0.35f+(1f-h.snowCover)*0.2f)*(0.5f+water*0.5f)
            TerrestrialBiomeType.MOUNTAIN -> (0.5f+temp*0.3f+(h.elevationMetres/5000f).coerceIn(0f,0.2f))*(1f-h.snowCover*0.5f)
            TerrestrialBiomeType.POLAR -> (0.55f+temp*0.25f+h.snowCover*0.2f)*(0.5f+food*0.5f)
        }
        return (temp*0.35f+water*0.2f+food*0.2f+biome*0.25f).coerceIn(0f,1f)
    }
    private fun report(h:TerrestrialBiomeHabitat):TerrestrialBiomeReport{
        val populations=h.populations.mapValues { it.value.sumOf { c->c.count } }
        val suitability=if(populations.isEmpty())0f else populations.keys.mapNotNull { species[it]?.let { p->suitability(h,p) } }.average().toFloat()
        return TerrestrialBiomeReport(h.id,h.biome,populations.values.sum(),populations,h.plantBiomassKg,h.preyBiomassKg,h.soilWaterLitres,suitability)
    }
}
