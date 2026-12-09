package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.*
import java.util.UUID

@Serializable
enum class PlantLifeStage { SEED, SEEDLING, JUVENILE, MATURE, DORMANT, DEAD }

@Serializable
data class PlantSpeciesProfile(
    val id: String, val matureBiomassKg: Float, val maxPlantsPerHectare: Float = 10000f,
    val germinationDays: Float, val seedlingDays: Float, val juvenileDays: Float,
    val growthRatePerDay: Float, val photosynthesisKgPerDayAtFullLight: Float,
    val waterLitresPerKgPerDay: Float, val nutrientKgPerKgPerDay: Float,
    val temperatureMinC: Float, val temperatureOptimalC: Float, val temperatureMaxC: Float,
    val lightRequirement: Float = 0.5f, val droughtTolerance: Float = 0.25f,
    val shadeTolerance: Float = 0.25f, val seedProductionPerMaturePlant: Float = 20f,
    val seedViability: Float = 0.65f, val seedDispersalRadiusMetres: Float = 8f,
    val mortalityRatePerDay: Float = 0.0005f,
    val preferredBiomes: Map<EnvironmentBiome, Float> = EnvironmentBiome.values().associateWith { 1f }
) {
    init {
        require(id.isNotBlank())
        require(listOf(matureBiomassKg,maxPlantsPerHectare,germinationDays,seedlingDays,juvenileDays,
            growthRatePerDay,photosynthesisKgPerDayAtFullLight,waterLitresPerKgPerDay,nutrientKgPerKgPerDay,
            temperatureMinC,temperatureOptimalC,temperatureMaxC,lightRequirement,droughtTolerance,shadeTolerance,
            seedProductionPerMaturePlant,seedViability,seedDispersalRadiusMetres,mortalityRatePerDay).all { it.isFinite() })
        require(matureBiomassKg>0f && maxPlantsPerHectare>0f && germinationDays>=0f && seedlingDays>=0f && juvenileDays>=0f)
        require(growthRatePerDay in 0f..2f && photosynthesisKgPerDayAtFullLight>=0f)
        require(waterLitresPerKgPerDay>=0f && nutrientKgPerKgPerDay>=0f)
        require(temperatureMinC<temperatureOptimalC && temperatureOptimalC<temperatureMaxC)
        require(lightRequirement in 0f..1f && droughtTolerance in 0f..1f && shadeTolerance in 0f..1f)
        require(seedProductionPerMaturePlant>=0f && seedViability in 0f..1f && seedDispersalRadiusMetres>=0f)
        require(mortalityRatePerDay in 0f..1f && preferredBiomes.values.all { it.isFinite() && it in 0f..1f })
    }
}

@Serializable
data class PlantCohort(
    val id:String, val speciesId:String, val count:Float, val ageDays:Float,
    val biomassKgPerPlant:Float, val health:Float=1f, val stage:PlantLifeStage=PlantLifeStage.SEEDLING
) {
    init {
        require(id.isNotBlank() && speciesId.isNotBlank())
        require(listOf(count,ageDays,biomassKgPerPlant,health).all { it.isFinite() })
        require(count>=0f && ageDays>=0f && biomassKgPerPlant>=0f && health in 0f..1f)
    }
}

@Serializable
data class PlantGrowthPatch(
    val id:String, val biome:EnvironmentBiome, val areaSquareMetres:Float,
    val soilWaterLitres:Float, val soilWaterCapacityLitres:Float,
    val soilNutrientsKg:Float, val soilNutrientCapacityKg:Float,
    val sunlightHoursPerDay:Float=8f, val shadeFraction:Float=0f, val temperatureC:Float=20f,
    val pollutionIndex:Float=0f, val disturbanceIndex:Float=0f,
    val centerXMetres:Float=0f, val centerZMetres:Float=0f,
    val cohorts:List<PlantCohort> = emptyList()
) {
    init {
        require(id.isNotBlank() && areaSquareMetres.isFinite() && areaSquareMetres>0f)
        require(listOf(soilWaterLitres,soilWaterCapacityLitres,soilNutrientsKg,soilNutrientCapacityKg).all { it.isFinite() && it>=0f })
        require(soilWaterLitres<=soilWaterCapacityLitres && soilNutrientsKg<=soilNutrientCapacityKg)
        require(sunlightHoursPerDay.isFinite() && sunlightHoursPerDay in 0f..24f)
        require(shadeFraction.isFinite() && shadeFraction in 0f..1f && temperatureC.isFinite())
        require(pollutionIndex.isFinite() && pollutionIndex in 0f..1f && disturbanceIndex.isFinite() && disturbanceIndex in 0f..1f)
        require(centerXMetres.isFinite() && centerZMetres.isFinite())
        require(cohorts.map { it.id }.distinct().size==cohorts.size)
    }
}

@Serializable
data class PlantGrowthSnapshot(val version:Int=1,val elapsedDays:Double=0.0,
    val species:List<PlantSpeciesProfile> = emptyList(),val patches:List<PlantGrowthPatch> = emptyList()) {
    init {
        require(version==1 && elapsedDays.isFinite() && elapsedDays>=0.0)
        require(species.map { it.id }.distinct().size==species.size && patches.map { it.id }.distinct().size==patches.size)
    }
}

data class PlantPatchReport(
    val patchId:String,val totalPlants:Float,val livingPlants:Float,val totalBiomassKg:Float,
    val speciesRichness:Int,val soilWaterLitres:Float,val soilNutrientsKg:Float,val averageHealth:Float,
    val stageCounts:Map<PlantLifeStage,Float>,val speciesBiomassKg:Map<String,Float>
)
data class PlantGrowthAdvanceReport(
    val daysAdvanced:Float,val biomassProducedKg:Float,val plantsGerminated:Float,val seedsProduced:Float,
    val plantsDied:Float,val waterConsumedLitres:Float,val nutrientsConsumedKg:Float,val patches:List<PlantPatchReport>
)

/** Cohort-based growth, germination, resource uptake, mortality and spatial seed dispersal. */
class PlantGrowthSystem(initial:PlantGrowthSnapshot=PlantGrowthSnapshot()) {
    private val species=linkedMapOf<String,PlantSpeciesProfile>().apply { initial.species.forEach { put(it.id,it) } }
    private val patches=linkedMapOf<String,PlantGrowthPatch>().apply { initial.patches.forEach { put(it.id,it) } }
    var elapsedDays:Double=initial.elapsedDays
        private set
    init { validateReferences() }

    fun registerSpecies(profile:PlantSpeciesProfile) {
        require(profile.id !in species) { "Plant species already registered: ${profile.id}" }; species[profile.id]=profile
    }
    fun addPatch(patch:PlantGrowthPatch) {
        require(patch.id !in patches) { "Plant patch already exists: ${patch.id}" }
        require(patch.cohorts.all { it.speciesId in species }) { "Patch contains an unknown plant species." }
        patches[patch.id]=patch
    }
    fun plant(patchId:String,speciesId:String,count:Float,initialStage:PlantLifeStage=PlantLifeStage.SEEDLING,
        initialBiomassKgPerPlant:Float=0.01f,ageDays:Float=0f,cohortId:String=UUID.randomUUID().toString()):PlantCohort {
        require(count.isFinite() && count>0f && initialBiomassKgPerPlant.isFinite() && initialBiomassKgPerPlant>=0f)
        require(ageDays.isFinite() && ageDays>=0f)
        val profile=species[speciesId] ?: error("Unknown plant species: $speciesId")
        val patch=patches[patchId] ?: error("Unknown plant patch: $patchId")
        require(patch.cohorts.none { it.id==cohortId })
        val cohort=PlantCohort(cohortId,speciesId,count,ageDays,initialBiomassKgPerPlant.coerceAtMost(profile.matureBiomassKg),stage=initialStage)
        patches[patchId]=patch.copy(cohorts=patch.cohorts+cohort); return cohort
    }
    fun removeCohort(patchId:String,cohortId:String):Boolean {
        val patch=patches[patchId] ?: return false
        val next=patch.cohorts.filterNot { it.id==cohortId }
        if(next.size==patch.cohorts.size) return false
        patches[patchId]=patch.copy(cohorts=next); return true
    }
    fun updatePatchConditions(patchId:String,soilWaterLitres:Float?=null,soilNutrientsKg:Float?=null,
        sunlightHoursPerDay:Float?=null,shadeFraction:Float?=null,temperatureC:Float?=null,
        pollutionIndex:Float?=null,disturbanceIndex:Float?=null) {
        val p=patches[patchId] ?: error("Unknown plant patch: $patchId")
        val water=soilWaterLitres ?: p.soilWaterLitres; val nutrients=soilNutrientsKg ?: p.soilNutrientsKg
        require(water.isFinite() && water in 0f..p.soilWaterCapacityLitres)
        require(nutrients.isFinite() && nutrients in 0f..p.soilNutrientCapacityKg)
        val updated=p.copy(soilWaterLitres=water,soilNutrientsKg=nutrients,
            sunlightHoursPerDay=sunlightHoursPerDay ?: p.sunlightHoursPerDay,
            shadeFraction=shadeFraction ?: p.shadeFraction,temperatureC=temperatureC ?: p.temperatureC,
            pollutionIndex=pollutionIndex ?: p.pollutionIndex,disturbanceIndex=disturbanceIndex ?: p.disturbanceIndex)
        patches[patchId]=updated
    }
    fun snapshot()=PlantGrowthSnapshot(elapsedDays=elapsedDays,species=species.values.toList(),patches=patches.values.toList())
    fun reports()=patches.values.map(::report)

    fun advance(deltaDays:Float):PlantGrowthAdvanceReport {
        require(deltaDays.isFinite() && deltaDays in 0f..30f)
        var remaining=deltaDays; var biomass=0f; var germinated=0f; var seeds=0f; var deaths=0f; var waterUsed=0f; var nutrientsUsed=0f
        while(remaining>0.00001f) {
            val dt=min(remaining,0.25f); val nextPatches=linkedMapOf<String,PlantGrowthPatch>()
            val seedTransfers=mutableListOf<Pair<String,PlantCohort>>()
            for((patchId,p) in patches) {
                var water=p.soilWaterLitres; var nutrients=p.soilNutrientsKg; val next=mutableListOf<PlantCohort>()
                val living=p.cohorts.filter { it.stage!=PlantLifeStage.DEAD && it.count>EPS }
                val density=living.sumOf { it.count.toDouble() }.toFloat()/p.areaSquareMetres
                for(c in p.cohorts) {
                    val sp=species.getValue(c.speciesId)
                    if(c.stage==PlantLifeStage.DEAD || c.count<=EPS) { next+=c; continue }
                    val suit=suitability(sp,p)
                    if(c.stage==PlantLifeStage.SEED) {
                        val germ=c.count*(suit*dt/max(0.25f,sp.germinationDays)).coerceIn(0f,1f)
                        germinated+=germ
                        next+=c.copy(count=c.count-germ,ageDays=c.ageDays+dt)
                        if(germ>EPS) next+=PlantCohort("${c.id}-g${(elapsedDays*1000).toLong()}",c.speciesId,germ,0f,0.001f,suit,PlantLifeStage.SEEDLING)
                        continue
                    }
                    val light=(p.sunlightHoursPerDay/12f*(1f-p.shadeFraction*(1f-sp.shadeTolerance))/
                        max(0.1f,sp.lightRequirement)).coerceIn(0f,1f)
                    val temp=temperatureFactor(sp,p.temperatureC)
                    val waterNeed=c.count*c.biomassKgPerPlant*sp.waterLitresPerKgPerDay*dt
                    val nutrientNeed=c.count*c.biomassKgPerPlant*sp.nutrientKgPerKgPerDay*dt
                    val wf=if(waterNeed<=EPS) 1f else (water/waterNeed).coerceIn(0f,1f)
                    val nf=if(nutrientNeed<=EPS) 1f else (nutrients/nutrientNeed).coerceIn(0f,1f)
                    val capacity=sp.maxPlantsPerHectare*p.areaSquareMetres/10000f
                    val crowd=(1f-density/max(EPS,capacity)).coerceIn(0.05f,1f)
                    val stress=(1f-p.pollutionIndex*0.65f)*(1f-p.disturbanceIndex*0.75f)
                    val potential=sp.growthRatePerDay*c.biomassKgPerPlant*light*temp*nf*max(sp.droughtTolerance,wf)*crowd*stress*dt
                    val photo=sp.photosynthesisKgPerDayAtFullLight*c.count*light*temp*dt
                    val growth=min(sp.matureBiomassKg-c.biomassKgPerPlant,min(potential,photo/max(EPS,c.count))).coerceAtLeast(0f)
                    val resourceRatio=if(potential<=EPS) 0f else growth/potential
                    val usedWater=min(water,waterNeed*resourceRatio); val usedNutrients=min(nutrients,nutrientNeed*resourceRatio)
                    water-=usedWater; nutrients-=usedNutrients; waterUsed+=usedWater; nutrientsUsed+=usedNutrients
                    biomass+=growth*c.count
                    val mortalityRate=sp.mortalityRatePerDay+(1f-wf)*0.025f+(1f-nf)*0.012f+
                        p.pollutionIndex*0.02f+p.disturbanceIndex*0.04f+(1f-temp)*0.02f
                    val survived=c.count*exp(-mortalityRate*dt); deaths+=c.count-survived
                    val age=c.ageDays+dt
                    val health=(c.health+(temp*light*wf*nf*0.08f-(1f-wf)*0.12f-(1f-nf)*0.06f-
                        p.pollutionIndex*0.1f-p.disturbanceIndex*0.12f)*dt).coerceIn(0f,1f)
                    val stage=when {
                        health<=0.03f -> PlantLifeStage.DORMANT
                        age<sp.seedlingDays -> PlantLifeStage.SEEDLING
                        age<sp.seedlingDays+sp.juvenileDays || c.biomassKgPerPlant+growth<sp.matureBiomassKg*0.8f -> PlantLifeStage.JUVENILE
                        else -> PlantLifeStage.MATURE
                    }
                    if(stage==PlantLifeStage.MATURE && health>0.35f) {
                        val produced=sp.seedProductionPerMaturePlant*survived*dt/365f*(0.25f+0.75f*health)*sp.seedViability
                        if(produced>EPS) {
                            seeds+=produced
                            seedTransfers+=patchId to PlantCohort("${c.id}-s${(elapsedDays*1000+dt*1000).toLong()}",c.speciesId,produced,0f,0f,1f,PlantLifeStage.SEED)
                        }
                    }
                    next+=c.copy(count=survived,ageDays=age,biomassKgPerPlant=c.biomassKgPerPlant+growth,health=health,stage=stage)
                }
                nextPatches[patchId]=p.copy(soilWaterLitres=water.coerceAtLeast(0f),soilNutrientsKg=nutrients.coerceAtLeast(0f),cohorts=next)
            }
            patches.clear(); patches.putAll(nextPatches)
            for((originId,seed) in seedTransfers) {
                val origin=patches.getValue(originId); val sp=species.getValue(seed.speciesId)
                val target=patches.values.filter { candidate ->
                    candidate.id != originId && (sp.preferredBiomes[candidate.biome] ?: 0f)>0f && distance(origin,candidate)<=sp.seedDispersalRadiusMetres
                }.minByOrNull { distance(origin,it) } ?: origin
                val existing=target.cohorts.indexOfFirst { it.id==seed.id }
                val cohorts=if(existing<0) target.cohorts+seed else target.cohorts.toMutableList().also { it[existing]=it[existing].copy(count=it[existing].count+seed.count) }
                patches[target.id]=target.copy(cohorts=cohorts)
            }
            elapsedDays+=dt.toDouble(); remaining-=dt
        }
        return PlantGrowthAdvanceReport(deltaDays,biomass,germinated,seeds,deaths,waterUsed,nutrientsUsed,reports())
    }
    private fun suitability(s:PlantSpeciesProfile,p:PlantGrowthPatch):Float {
        val biome=s.preferredBiomes[p.biome] ?: 0f
        val light=(p.sunlightHoursPerDay/12f*(1f-p.shadeFraction*(1f-s.shadeTolerance))).coerceIn(0f,1f)
        val water=(p.soilWaterLitres/max(EPS,p.soilWaterCapacityLitres)).coerceIn(0f,1f)
        return (biome*temperatureFactor(s,p.temperatureC)*(1f-p.pollutionIndex*0.8f)*
            (1f-p.disturbanceIndex*0.8f)*max(s.droughtTolerance,water)*(0.35f+0.65f*light)).coerceIn(0f,1f)
    }
    private fun temperatureFactor(s:PlantSpeciesProfile,t:Float):Float=when {
        t<=s.temperatureMinC || t>=s.temperatureMaxC -> 0f
        t<=s.temperatureOptimalC -> ((t-s.temperatureMinC)/(s.temperatureOptimalC-s.temperatureMinC)).coerceIn(0f,1f)
        else -> ((s.temperatureMaxC-t)/(s.temperatureMaxC-s.temperatureOptimalC)).coerceIn(0f,1f)
    }
    private fun distance(a:PlantGrowthPatch,b:PlantGrowthPatch)=sqrt((a.centerXMetres-b.centerXMetres).pow(2)+(a.centerZMetres-b.centerZMetres).pow(2))
    private fun report(p:PlantGrowthPatch):PlantPatchReport {
        val living=p.cohorts.filter { it.stage!=PlantLifeStage.DEAD && it.count>EPS }
        val stages=PlantLifeStage.values().associateWith { st -> living.filter { it.stage==st }.sumOf { it.count.toDouble() }.toFloat() }
        val bySpecies=living.groupBy { it.speciesId }.mapValues { (_,cs)->cs.sumOf { (it.count*it.biomassKgPerPlant).toDouble() }.toFloat() }
        val count=living.sumOf { it.count.toDouble() }.toFloat()
        return PlantPatchReport(p.id,p.cohorts.sumOf { it.count.toDouble() }.toFloat(),count,bySpecies.values.sum(),bySpecies.size,
            p.soilWaterLitres,p.soilNutrientsKg,if(count<=EPS) 0f else living.sumOf { (it.health*it.count).toDouble() }.toFloat()/count,stages,bySpecies)
    }
    private fun validateReferences() {
        require(patches.values.all { p->p.cohorts.all { it.speciesId in species } }) { "Plant patch contains an unknown plant species." }
    }
    private companion object { const val EPS=0.000001f }
}
