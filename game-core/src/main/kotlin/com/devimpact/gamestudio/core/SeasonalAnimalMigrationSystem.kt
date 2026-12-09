package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable
enum class MigrationSeason { SPRING, SUMMER, AUTUMN, WINTER }
@Serializable
data class SeasonalMigratorySpecies(
    val speciesId:String,val departureSeason:MigrationSeason,val returnSeason:MigrationSeason,
    val migrationFractionPerDay:Float,val minimumDestinationSuitability:Float=0.35f,
    val minimumSuitabilityGain:Float=0.08f,val maximumPopulationPerHabitat:Int=100000
) {
    init {
        require(speciesId.isNotBlank()&&migrationFractionPerDay.isFinite()&&migrationFractionPerDay in 0f..1f)
        require(minimumDestinationSuitability.isFinite()&&minimumDestinationSuitability in 0f..1f)
        require(minimumSuitabilityGain.isFinite()&&minimumSuitabilityGain in 0f..1f&&maximumPopulationPerHabitat>0)
        require(departureSeason!=returnSeason)
    }
}
@Serializable
data class SeasonalMigrationHabitat(
    val habitatId:String,val biome:TerrestrialBiomeType,val temperatureC:Float,
    val foodBiomassKg:Float,val waterLitres:Float,val shelter:Float=0.7f,
    val snowCover:Float=0f,val disturbance:Float=0f,val connectedHabitatIds:List<String> = emptyList(),
    val populations:Map<String,List<TerrestrialWildlifeCohort>> = emptyMap()
) {
    init {
        require(habitatId.isNotBlank()&&listOf(temperatureC,foodBiomassKg,waterLitres,shelter,snowCover,disturbance).all { it.isFinite() })
        require(foodBiomassKg>=0f&&waterLitres>=0f&&shelter in 0f..1f&&snowCover in 0f..1f&&disturbance in 0f..1f)
        require(habitatId !in connectedHabitatIds&&connectedHabitatIds.distinct().size==connectedHabitatIds.size)
        require(populations.values.flatten().all { it.count>=0 })
    }
}
@Serializable
data class SeasonalMigrationSnapshot(
    val version:Int=1,val elapsedDays:Double=0.0,val seasonDay:Int=0,
    val species:List<SeasonalMigratorySpecies> = emptyList(),
    val habitats:List<SeasonalMigrationHabitat> = emptyList(),
    val fractionalMigrationRemainders:Map<String,Float> = emptyMap()
) {
    init {
        require(version==1&&elapsedDays.isFinite()&&elapsedDays>=0.0&&seasonDay in 0..89)
        require(species.map { it.speciesId }.distinct().size==species.size)
        require(habitats.map { it.habitatId }.distinct().size==habitats.size)
        require(fractionalMigrationRemainders.values.all { it.isFinite()&&it in 0f..0.999999f })
    }
}
data class SeasonalMigrationEvent(
    val speciesId:String,val sourceHabitatId:String,val destinationHabitatId:String,
    val individualsMoved:Int,val season:MigrationSeason,val destinationSuitability:Float
)
data class SeasonalMigrationReport(
    val daysAdvanced:Float,val season:MigrationSeason,val dayOfSeason:Int,
    val events:List<SeasonalMigrationEvent>,val populationsByHabitat:Map<String,Map<String,Int>>
)

/** Season-clock driven migration along explicit habitat corridors with food, water and shelter checks. */
class SeasonalAnimalMigrationSystem(initial:SeasonalMigrationSnapshot=SeasonalMigrationSnapshot()) {
    private val species=linkedMapOf<String,SeasonalMigratorySpecies>().apply { initial.species.forEach { put(it.speciesId,it) } }
    private val habitats=linkedMapOf<String,SeasonalMigrationHabitat>().apply { initial.habitats.forEach { put(it.habitatId,it) } }
    private val remainders=initial.fractionalMigrationRemainders.toMutableMap()
    var elapsedDays=initial.elapsedDays;private set
    var seasonDay=initial.seasonDay;private set
    val season:MigrationSeason get()=MigrationSeason.values()[(seasonDay/90).coerceIn(0,3)]
    init {
        require(habitats.values.all { h->h.populations.keys.all { it in species }&&h.connectedHabitatIds.all { it in habitats } })
    }
    fun registerSpecies(profile:SeasonalMigratorySpecies){require(profile.speciesId !in species);species[profile.speciesId]=profile}
    fun addHabitat(h:SeasonalMigrationHabitat){
        require(h.habitatId !in habitats&&h.connectedHabitatIds.all { it in habitats }&&h.populations.keys.all { it in species })
        habitats[h.habitatId]=h
    }
    fun connect(a:String,b:String){
        require(a!=b);val x=habitat(a);val y=habitat(b)
        habitats[a]=x.copy(connectedHabitatIds=(x.connectedHabitatIds+b).distinct())
        habitats[b]=y.copy(connectedHabitatIds=(y.connectedHabitatIds+a).distinct())
    }
    fun setPopulation(habitatId:String,speciesId:String,cohorts:List<TerrestrialWildlifeCohort>){
        require(speciesId in species&&cohorts.sumOf { it.count }<=species.getValue(speciesId).maximumPopulationPerHabitat)
        val h=habitat(habitatId);habitats[habitatId]=h.copy(populations=h.populations+(speciesId to cohorts))
    }
    fun updateHabitat(id:String,temperatureC:Float?=null,foodBiomassKg:Float?=null,waterLitres:Float?=null,
        shelter:Float?=null,snowCover:Float?=null,disturbance:Float?=null){
        val h=habitat(id);val values=listOf(temperatureC,foodBiomassKg,waterLitres,shelter,snowCover,disturbance).filterNotNull()
        require(values.all { it.isFinite() }&&(foodBiomassKg==null||foodBiomassKg>=0f)&&(waterLitres==null||waterLitres>=0f))
        habitats[id]=h.copy(temperatureC=temperatureC?:h.temperatureC,foodBiomassKg=foodBiomassKg?:h.foodBiomassKg,
            waterLitres=waterLitres?:h.waterLitres,shelter=shelter?:h.shelter,snowCover=snowCover?:h.snowCover,
            disturbance=disturbance?:h.disturbance)
    }
    fun habitat(id:String)=habitats[id]?:error("Unknown migration habitat: $id")
    fun snapshot()=SeasonalMigrationSnapshot(elapsedDays=elapsedDays,seasonDay=seasonDay,
        species=species.values.toList(),habitats=habitats.values.toList(),fractionalMigrationRemainders=remainders.toMap())
    fun advance(deltaDays:Float):SeasonalMigrationReport{
        require(deltaDays.isFinite()&&deltaDays in 0f..365f)
        val events=mutableListOf<SeasonalMigrationEvent>()
        var remaining=deltaDays
        while(remaining>0.00001f){
            val dayStep=minOf(remaining,1f)
            val activeSeason=season
            for(p in species.values){
                if(activeSeason!=p.departureSeason&&activeSeason!=p.returnSeason)continue
                for(sourceId in habitats.keys.toList()){
                    val source=habitats[sourceId]?:continue
                    val cohortList=source.populations[p.speciesId].orEmpty()
                    val total=cohortList.sumOf { it.count };if(total<=0)continue
                    val candidates=source.connectedHabitatIds.mapNotNull { habitats[it] }
                        .map { it to suitability(it,p) }
                        .filter { it.second>=p.minimumDestinationSuitability }
                    val target=candidates.maxByOrNull { (_,score)->score }?:continue
                    val sourceScore=suitability(source,p)
                    if(target.second<sourceScore+p.minimumSuitabilityGain)continue
                    val key="${p.speciesId}|${sourceId}|${activeSeason.name}"
                    val exact=total*p.migrationFractionPerDay*dayStep+(remainders[key]?:0f)
                    val proposed=exact.toInt()
                    remainders[key]=exact-proposed
                    val targetCount=target.first.populations[p.speciesId].orEmpty().sumOf { it.count }
                    val capacity=(p.maximumPopulationPerHabitat-targetCount).coerceAtLeast(0)
                    val amount=minOf(proposed,capacity,total)
                    if(amount<=0)continue
                    var left=amount
                    val remainingGroups=mutableListOf<TerrestrialWildlifeCohort>()
                    val movedGroups=mutableListOf<TerrestrialWildlifeCohort>()
                    for(g in cohortList){
                        val take=minOf(left,g.count)
                        if(take>0)movedGroups+=g.copy(count=take)
                        if(g.count>take)remainingGroups+=g.copy(count=g.count-take)
                        left-=take
                    }
                    val currentSource=habitats.getValue(sourceId)
                    val currentTarget=habitats.getValue(target.first.habitatId)
                    habitats[sourceId]=currentSource.copy(populations=currentSource.populations+(p.speciesId to remainingGroups))
                    habitats[target.first.habitatId]=currentTarget.copy(populations=currentTarget.populations+
                        (p.speciesId to (currentTarget.populations[p.speciesId].orEmpty()+movedGroups)))
                    events+=SeasonalMigrationEvent(p.speciesId,sourceId,target.first.habitatId,amount,activeSeason,target.second)
                }
            }
            seasonDay=(seasonDay+dayStep.toInt()).mod(360)
            elapsedDays+=dayStep;remaining-=dayStep
        }
        return SeasonalMigrationReport(deltaDays,season,seasonDay,events,
            habitats.mapValues { (_,h)->h.populations.mapValues { (_,groups)->groups.sumOf { it.count } } })
    }
    private fun suitability(h:SeasonalMigrationHabitat,p:SeasonalMigratorySpecies):Float{
        val food=(h.foodBiomassKg/(h.foodBiomassKg+100f)).coerceIn(0f,1f)
        val water=(h.waterLitres/(h.waterLitres+1000f)).coerceIn(0f,1f)
        return (food*0.35f+water*0.2f+h.shelter*0.2f+(1f-h.snowCover)*0.1f+
            (1f-h.disturbance)*0.15f).coerceIn(0f,1f)
    }
}
