package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.min

@Serializable
data class MarineMigrationSpecies(val speciesId:String,val migrationRatePerDay:Float,
    val temperaturePreferenceC:Float,val temperatureToleranceC:Float,val oxygenMinimumMgL:Float,
    val foodNeedKgPerIndividualDay:Float=0.01f,val maximumPopulationPerHabitat:Int=1000000) {
    init {
        require(speciesId.isNotBlank() && listOf(migrationRatePerDay,temperaturePreferenceC,temperatureToleranceC,
            oxygenMinimumMgL,foodNeedKgPerIndividualDay).all { it.isFinite() })
        require(migrationRatePerDay in 0f..1f&&temperatureToleranceC>0f&&oxygenMinimumMgL>=0f&&
            foodNeedKgPerIndividualDay>=0f&&maximumPopulationPerHabitat>0)
    }
}
@Serializable
data class MarineMigrationHabitat(val id:String,val temperatureC:Float,val oxygenMgL:Float,
    val foodBiomassKg:Float,val pollution:Float=0f,val connectedIds:List<String> = emptyList(),
    val populations:Map<String,Int> = emptyMap()) {
    init {
        require(id.isNotBlank()&&listOf(temperatureC,oxygenMgL,foodBiomassKg,pollution).all { it.isFinite() })
        require(oxygenMgL>=0f&&foodBiomassKg>=0f&&pollution in 0f..1f&&connectedIds.distinct().size==connectedIds.size&&id !in connectedIds)
        require(populations.values.all { it>=0 })
    }
}
@Serializable
data class MarineMigrationSnapshot(val version:Int=1,val elapsedDays:Double=0.0,
    val species:List<MarineMigrationSpecies> = emptyList(),val habitats:List<MarineMigrationHabitat> = emptyList()) {
    init { require(version==1&&elapsedDays.isFinite()&&elapsedDays>=0.0)
        require(species.map { it.speciesId }.distinct().size==species.size&&habitats.map { it.id }.distinct().size==habitats.size) }
}
data class MarineMigrationReport(val speciesId:String,val sourceId:String,val destinationId:String,
    val individualsMoved:Int,val sourceSuitability:Float,val destinationSuitability:Float)
data class MarineMigrationAdvanceReport(val daysAdvanced:Float,val movements:List<MarineMigrationReport>,
    val populationsByHabitat:Map<String,Map<String,Int>>)

/** Seasonal and habitat-quality driven population migration across explicitly connected marine habitats. */
class MarineMigrationSystem(initial:MarineMigrationSnapshot=MarineMigrationSnapshot()) {
    private val species=linkedMapOf<String,MarineMigrationSpecies>().apply { initial.species.forEach { put(it.speciesId,it) } }
    private val habitats=linkedMapOf<String,MarineMigrationHabitat>().apply { initial.habitats.forEach { put(it.id,it) } }
    var elapsedDays=initial.elapsedDays;private set
    init { habitats.values.forEach { require(it.populations.keys.all { key->key in species }&&it.connectedIds.all { id->id in habitats }) } }
    fun registerSpecies(p:MarineMigrationSpecies){require(p.speciesId !in species);species[p.speciesId]=p}
    fun addHabitat(h:MarineMigrationHabitat){require(h.id !in habitats&&h.connectedIds.all { it in habitats }&&h.populations.keys.all { it in species });habitats[h.id]=h}
    fun connect(a:String,b:String){
        require(a!=b);val x=habitat(a);val y=habitat(b)
        habitats[a]=x.copy(connectedIds=(x.connectedIds+b).distinct())
        habitats[b]=y.copy(connectedIds=(y.connectedIds+a).distinct())
    }
    fun setPopulation(habitatId:String,speciesId:String,count:Int){
        require(speciesId in species&&count>=0&&count<=species.getValue(speciesId).maximumPopulationPerHabitat)
        val h=habitat(habitatId);habitats[habitatId]=h.copy(populations=h.populations+(speciesId to count))
    }
    fun updateHabitat(id:String,temperatureC:Float?=null,oxygenMgL:Float?=null,foodBiomassKg:Float?=null,pollution:Float?=null){
        val h=habitat(id);habitats[id]=h.copy(temperatureC=temperatureC?:h.temperatureC,oxygenMgL=oxygenMgL?:h.oxygenMgL,
            foodBiomassKg=foodBiomassKg?:h.foodBiomassKg,pollution=pollution?:h.pollution)
    }
    fun habitat(id:String)=habitats[id]?:error("Unknown marine habitat: $id")
    fun snapshot()=MarineMigrationSnapshot(elapsedDays=elapsedDays,species=species.values.toList(),habitats=habitats.values.toList())
    fun advance(deltaDays:Float):MarineMigrationAdvanceReport {
        require(deltaDays.isFinite()&&deltaDays in 0f..30f)
        val movements=mutableListOf<MarineMigrationReport>()
        var remaining=deltaDays
        while(remaining>0.00001f){
            val dt=min(remaining,0.25f)
            for(sourceId in habitats.keys.toList()) for(p in species.values){
                val source=habitats.getValue(sourceId);val count=source.populations[p.speciesId]?:0
                if(count<=0)continue
                val candidates=source.connectedIds.mapNotNull { habitats[it] }.map { it to suitability(it,p) }
                val best=candidates.maxByOrNull { it.second }?:continue
                val from=suitability(source,p)
                if(best.second<from+0.08f)continue
                val destination=habitats[best.first.id]?:continue
                val current=destination.populations[p.speciesId]?:0
                val cap=(p.maximumPopulationPerHabitat-current).coerceAtLeast(0)
                val move=min((count*p.migrationRatePerDay*dt).toInt(),cap)
                if(move<=0)continue
                habitats[sourceId]=source.copy(populations=source.populations+(p.speciesId to count-move))
                habitats[destination.id]=destination.copy(populations=destination.populations+(p.speciesId to current+move))
                movements+=MarineMigrationReport(p.speciesId,sourceId,destination.id,move,from,best.second)
            }
            elapsedDays+=dt;remaining-=dt
        }
        return MarineMigrationAdvanceReport(deltaDays,movements,habitats.mapValues { it.value.populations })
    }
    private fun suitability(h:MarineMigrationHabitat,p:MarineMigrationSpecies):Float {
        val thermal=(1f-kotlin.math.abs(h.temperatureC-p.temperaturePreferenceC)/p.temperatureToleranceC).coerceIn(0f,1f)
        val oxygen=if(p.oxygenMinimumMgL<=0f)1f else (h.oxygenMgL/p.oxygenMinimumMgL).coerceIn(0f,1f)
        val food=(h.foodBiomassKg/(h.foodBiomassKg+p.foodNeedKgPerIndividualDay*1000f+0.001f)).coerceIn(0f,1f)
        return (thermal*0.4f+oxygen*0.25f+food*0.25f+(1f-h.pollution)*0.1f).coerceIn(0f,1f)
    }
}
