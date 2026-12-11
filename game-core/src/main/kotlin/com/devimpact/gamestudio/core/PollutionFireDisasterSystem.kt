package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min
import kotlin.math.ln
import kotlin.math.sqrt

@Serializable enum class PollutionKind { AIR, WATER, SOIL, TOXIC_GAS, SMOKE, CHEMICAL, WASTE_LEACHATE }
@Serializable enum class FireFuelKind { WOOD, GRASS, FUEL, ELECTRICAL, BUILDING }
@Serializable enum class NaturalDisasterKind { EARTHQUAKE, FLOOD, TORNADO, WILDFIRE, VOLCANIC_ASH, VOLCANO, TSUNAMI, HURRICANE, DROUGHT, LANDSLIDE }
@Serializable data class PollutionCell(
    val id:String,val kind:PollutionKind,val position:Float3,val radius:Float,val concentration:Float,
    val decayPerHour:Float=0.5f,val sourceId:String?=null
) {
    init { require(id.isNotBlank()&&radius.isFinite()&&radius>0f&&concentration.isFinite()&&concentration in 0f..100f&&decayPerHour.isFinite()&&decayPerHour>=0f) }
}
@Serializable data class FireState(
    val id:String,val position:Float3,val radius:Float=1.5f,val intensity:Float=0.5f,val fuelKind:FireFuelKind=FireFuelKind.WOOD,
    val fuelRemaining:Float=100f,val spreadRatePerHour:Float=0.15f,val burningObjectId:String?=null,
    val elapsedSeconds:Float=0f,val smokePollutionId:String="smoke"
) {
    init { require(id.isNotBlank()&&radius.isFinite()&&radius>0f&&intensity.isFinite()&&intensity in 0f..1f&&fuelRemaining.isFinite()&&fuelRemaining>=0f&&spreadRatePerHour.isFinite()&&spreadRatePerHour>=0f&&elapsedSeconds.isFinite()&&elapsedSeconds>=0f) }
}
@Serializable data class DisasterState(
    val id:String,val kind:NaturalDisasterKind,val center:Float3,val radius:Float,val intensity:Float,
    val remainingSeconds:Float,val elapsedSeconds:Float=0f,
    val waveSpeedMetersPerSecond:Float=12f,val direction:Float3=Float3(1f,0f,0f)
) {
    init { require(id.isNotBlank()&&radius.isFinite()&&radius>0f&&intensity.isFinite()&&intensity in 0f..1f&&remainingSeconds.isFinite()&&remainingSeconds>=0f&&elapsedSeconds.isFinite()&&elapsedSeconds>=0f&&waveSpeedMetersPerSecond.isFinite()&&waveSpeedMetersPerSecond>0f) }
}
@Serializable data class FlammableObjectState(val objectId:String,val fuelKind:FireFuelKind,val fuelAmount:Float) {
    init { require(objectId.isNotBlank()&&fuelAmount.isFinite()&&fuelAmount>0f) }
}

@Serializable data class HazardTerrainCell(
    val id:String,val center:Float3,val radius:Float,val elevationMeters:Float,
    val soilMoisture:Float=0.5f,val soilStability:Float=0.8f,val vegetationFuel:Float=0.5f,
    val slopeDegrees:Float=0f,val downhillDirection:Float3=Float3(0f,0f,1f),
    val surfaceWaterDepthMeters:Float=0f
) {
    init { require(id.isNotBlank()&&radius.isFinite()&&radius>0f&&elevationMeters.isFinite()&&
        soilMoisture.isFinite()&&soilMoisture in 0f..1f&&soilStability.isFinite()&&soilStability in 0f..1f&&
        vegetationFuel.isFinite()&&vegetationFuel in 0f..1f&&slopeDegrees.isFinite()&&slopeDegrees in 0f..90f&&surfaceWaterDepthMeters.isFinite()&&surfaceWaterDepthMeters>=0f) }
}
@Serializable enum class WasteMaterial { ORGANIC, PLASTIC, METAL, GLASS, PAPER, MIXED, HAZARDOUS }
@Serializable data class WasteDeposit(
    val id:String,val position:Float3,val radius:Float,val massKg:Float,val material:WasteMaterial,
    val toxicity:Float=0f,val degradationPerDay:Float=0.001f,val ageDays:Float=0f
) {
    init { require(id.isNotBlank()&&radius.isFinite()&&radius>0f&&massKg.isFinite()&&massKg>0f&&
        toxicity.isFinite()&&toxicity in 0f..1f&&degradationPerDay.isFinite()&&degradationPerDay>=0f&&ageDays.isFinite()&&ageDays>=0f) }
}
@Serializable data class ChemicalSpill(
    val id:String,val chemicalName:String,val medium:PollutionKind,val position:Float3,val radius:Float,
    val massKg:Float,val toxicity:Float,val halfLifeHours:Float,val sourceId:String?=null
) {
    init { require(id.isNotBlank()&&chemicalName.isNotBlank()&&medium in setOf(PollutionKind.AIR,PollutionKind.WATER,PollutionKind.SOIL,PollutionKind.TOXIC_GAS)&&
        radius.isFinite()&&radius>0f&&massKg.isFinite()&&massKg>0f&&toxicity.isFinite()&&toxicity in 0f..1f&&halfLifeHours.isFinite()&&halfLifeHours>0f) }
}

@Serializable data class PollutionFireDisasterSnapshot(
    val pollution:List<PollutionCell> = emptyList(),val fires:List<FireState> = emptyList(),
    val disasters:List<DisasterState> = emptyList(),val sequence:Long=0,
    val flammableObjects:List<FlammableObjectState> = emptyList(),
    val terrain:List<HazardTerrainCell> = emptyList(),val waste:List<WasteDeposit> = emptyList(),
    val chemicalSpills:List<ChemicalSpill> = emptyList()
) {
    init { require(sequence>=0&&pollution.map{it.id}.distinct().size==pollution.size&&fires.map{it.id}.distinct().size==fires.size&&disasters.map{it.id}.distinct().size==disasters.size&&flammableObjects.map{it.objectId}.distinct().size==flammableObjects.size&&terrain.map{it.id}.distinct().size==terrain.size&&waste.map{it.id}.distinct().size==waste.size&&chemicalSpills.map{it.id}.distinct().size==chemicalSpills.size) }
}
data class HazardEvent(val type:String,val sourceId:String,val targetId:String?=null,val amount:Float=0f,val detail:String="")
data class HazardAdvanceResult(val snapshot:PollutionFireDisasterSnapshot,val events:List<HazardEvent>,val updatedHealth:Map<String,CharacterHealthState> = emptyMap())
data class ExplosionResult(val id:String,val affectedObjectIds:List<String>,val destroyedStructureIds:List<String>,val updatedHealth:Map<String,CharacterHealthState>,val events:List<HazardEvent>)
private data class TransientHazardVisual(val objectId:String,var remainingSeconds:Float)

/** Persistent environmental hazards: pollution exposure, spreading fires, suppression and natural-disaster damage. */
class PollutionFireDisasterSystem(initial:PollutionFireDisasterSnapshot=PollutionFireDisasterSnapshot()) {
    private val pollution=linkedMapOf<String,PollutionCell>().apply{initial.pollution.forEach{put(it.id,it)}}
    private val fires=linkedMapOf<String,FireState>().apply{initial.fires.forEach{put(it.id,it)}}
    private val disasters=linkedMapOf<String,DisasterState>().apply{initial.disasters.forEach{put(it.id,it)}}
    private val flammableObjects=linkedMapOf<String,FlammableObjectState>().apply{initial.flammableObjects.forEach{put(it.objectId,it)}}
    private val terrain=linkedMapOf<String,HazardTerrainCell>().apply{initial.terrain.forEach{put(it.id,it)}}
    private val waste=linkedMapOf<String,WasteDeposit>().apply{initial.waste.forEach{put(it.id,it)}}
    private val chemicalSpills=linkedMapOf<String,ChemicalSpill>().apply{initial.chemicalSpills.forEach{put(it.id,it)}}
    private var sequence=initial.sequence
    private val transientVisuals=mutableListOf<TransientHazardVisual>()
    private val disasterPhysics=DisasterPhysicsRuntime()

    fun eruptLava(id:String,vent:Float3,volumeCubicMeters:Float,temperatureCelsius:Float=1100f) =
        disasterPhysics.eruptLava(id,vent,volumeCubicMeters,temperatureCelsius)
    fun disasterPhysicsSnapshot() = disasterPhysics.snapshot()

    fun addPollution(id:String,kind:PollutionKind,position:Float3,radius:Float,concentration:Float,decayPerHour:Float=0.5f,sourceId:String?=null):PollutionCell {
        require(id.isNotBlank()&&pollution[id]==null)
        return PollutionCell(id,kind,position,radius,concentration,decayPerHour,sourceId).also{pollution[id]=it}
    }
    fun pollutionCells()=pollution.values.toList()
    fun fires()=fires.values.toList()
    fun disasters()=disasters.values.toList()
    fun flammableObjects()=flammableObjects.values.toList()
    fun terrainCells()=terrain.values.toList()
    fun wasteDeposits()=waste.values.toList()
    fun chemicalSpills()=chemicalSpills.values.toList()

    fun registerTerrainCell(cell:HazardTerrainCell):HazardTerrainCell {
        require(cell.id !in terrain) { "Terrain cell already registered." }
        terrain[cell.id]=cell
        return cell
    }
    fun addWasteDeposit(deposit:WasteDeposit):WasteDeposit {
        require(deposit.id !in waste) { "Waste deposit already exists." }
        waste[deposit.id]=deposit
        return deposit
    }
    fun cleanupWaste(id:String,removedMassKg:Float):WasteDeposit? {
        require(removedMassKg.isFinite()&&removedMassKg>0f)
        val old=waste[id]?:return null
        val remaining=old.massKg-removedMassKg
        if(remaining<=0f){waste.remove(id);return null}
        return old.copy(massKg=remaining).also{waste[id]=it}
    }
    fun addChemicalSpill(spill:ChemicalSpill):ChemicalSpill {
        require(spill.id !in chemicalSpills)
        chemicalSpills[spill.id]=spill
        val concentration=(spill.massKg*spill.toxicity*10f).coerceIn(0.1f,100f)
        addPollution("chemical-${spill.id}",spill.medium,spill.position,spill.radius,concentration,
            decayPerHour=ln(2f)/spill.halfLifeHours,sourceId=spill.sourceId?:spill.id)
        return spill
    }
    fun remediateChemicalSpill(id:String,removedMassKg:Float):ChemicalSpill? {
        require(removedMassKg.isFinite()&&removedMassKg>0f)
        val old=chemicalSpills[id]?:return null
        val remaining=old.massKg-removedMassKg
        if(remaining<=0f){chemicalSpills.remove(id);pollution.remove("chemical-$id");return null}
        val updated=old.copy(massKg=remaining)
        chemicalSpills[id]=updated
        pollution["chemical-$id"]?.let{cell->pollution[cell.id]=cell.copy(concentration=(cell.concentration*remaining/old.massKg).coerceAtLeast(0f))}
        return updated
    }
    fun registerFlammableObject(scene:GameObjectScene,objectId:String,fuelKind:FireFuelKind,fuelAmount:Float=100f):FlammableObjectState {
        val obj=scene.find(objectId)?:error("Flammable object does not exist in the scene.")
        require(obj.active&&obj.type !in setOf(GameObjectType.CHARACTER,GameObjectType.PARTICLE_SYSTEM,GameObjectType.CAMERA,GameObjectType.LIGHT))
        require(obj.collider?.enabled==true&&obj.material!=null) { "Flammable objects need an active collider and a material." }
        require(fuelAmount.isFinite()&&fuelAmount>0f&&objectId !in flammableObjects)
        return FlammableObjectState(objectId,fuelKind,fuelAmount).also{flammableObjects[objectId]=it}
    }
    fun unregisterFlammableObject(objectId:String):Boolean = flammableObjects.remove(objectId)!=null
    fun igniteObject(scene:GameObjectScene,fireId:String,objectId:String,radius:Float=1.5f,intensity:Float=0.6f,
        spreadRatePerHour:Float=0.15f):FireState {
        val fuel=flammableObjects[objectId]?:error("Object has not been registered as flammable.")
        val obj=scene.find(objectId)?:error("Flammable object is missing from the scene.")
        require(obj.active)
        return ignite(scene,fireId,obj.transform.position,radius,intensity,fuel.fuelKind,fuel.fuelAmount,objectId,spreadRatePerHour)
    }
    fun pollutionAt(position:Float3,kind:PollutionKind?=null):Float {
        return pollution.values.filter{kind==null||it.kind==kind}.sumOf { cell ->
            val distance=distance(position,cell.position)
            if(distance>=cell.radius)0.0 else (cell.concentration*(1f-distance/cell.radius)).toDouble()
        }.toFloat().coerceIn(0f,100f)
    }
    fun cleanPollution(id:String,amount:Float):PollutionCell? {
        require(amount.isFinite()&&amount>0f)
        val cell=pollution[id]?:return null
        val next=cell.copy(concentration=(cell.concentration-amount).coerceAtLeast(0f))
        if(next.concentration<=0f)pollution.remove(id) else pollution[id]=next
        return next
    }
    fun ignite(scene:GameObjectScene,id:String,position:Float3,radius:Float=1.5f,intensity:Float=0.6f,
        fuelKind:FireFuelKind=FireFuelKind.WOOD,fuelAmount:Float=100f,burningObjectId:String?=null,
        spreadRatePerHour:Float=0.15f):FireState {
        require(fires[id]==null&&fuelAmount.isFinite()&&fuelAmount>0f&&intensity.isFinite()&&intensity>0f&&spreadRatePerHour.isFinite()&&spreadRatePerHour>=0f)
        val state=FireState(id,position,radius,intensity,fuelKind,fuelAmount,spreadRatePerHour,burningObjectId,smokePollutionId="smoke-$id")
        fires[id]=state
        if(burningObjectId!=null)flammableObjects.remove(burningObjectId)
        val flame=scene.create(GameObjectType.PARTICLE_SYSTEM,"Fire $id")
        flame.transform=ObjectTransform(position,scale=Float3(radius,radius,radius))
        flame.particleSystem=ParticleSystemComponent(capacity=512,emissionRate=90f*intensity.coerceAtLeast(0.1f),lifetimeSeconds=1.2f,startSpeed=2.5f,gravity=-1.5f)
        flame.material=MaterialComponent(color=Float3(1f,0.28f,0.025f),emissive=Float3(1f,0.18f,0.01f))
        flame.collider=ColliderComponent(ColliderShape.SPHERE,true,radius=radius,height=radius*2f)
        val smoke=scene.create(GameObjectType.PARTICLE_SYSTEM,"Smoke $id")
        smoke.transform=ObjectTransform(position.copy(y=position.y+radius*0.45f),scale=Float3(radius*1.8f,radius*2.4f,radius*1.8f))
        smoke.particleSystem=ParticleSystemComponent(capacity=768,emissionRate=42f*intensity.coerceAtLeast(0.1f),lifetimeSeconds=4.5f,startSpeed=0.8f,gravity=-0.18f)
        smoke.material=MaterialComponent(color=Float3(0.22f,0.22f,0.22f),roughness=1f)
        smoke.collider=ColliderComponent(ColliderShape.SPHERE,true,radius=radius*1.5f,height=radius*3f)
        addPollution(state.smokePollutionId,PollutionKind.SMOKE,position,radius*8f,35f*intensity,decayPerHour=2f,sourceId=id)
        return state
    }
    fun extinguish(scene:GameObjectScene,id:String,waterLiters:Float):Boolean {
        require(waterLiters.isFinite()&&waterLiters>0f)
        val fire=fires[id]?:return false
        val reduction=when(fire.fuelKind){FireFuelKind.WOOD,FireFuelKind.GRASS->waterLiters*0.08f;FireFuelKind.FUEL->waterLiters*0.018f;FireFuelKind.ELECTRICAL->waterLiters*0.045f;FireFuelKind.BUILDING->waterLiters*0.035f}
        val next=fire.copy(intensity=(fire.intensity-reduction).coerceAtLeast(0f))
        if(next.intensity<=0.01f||waterLiters>=fire.intensity*50f) {
            fires.remove(id)
            pollution.remove(fire.smokePollutionId)
            scene.all().filter{it.name=="Fire $id"||it.name=="Smoke $id"}.forEach{scene.remove(it.id)}
        } else {
            fires[id]=next
            scene.all().firstOrNull{it.name=="Fire $id"}?.let{flame->
                flame.particleSystem=flame.particleSystem?.copy(emissionRate=90f*next.intensity.coerceAtLeast(0.1f))
                flame.transform=flame.transform.copy(scale=Float3(next.radius*next.intensity.coerceAtLeast(0.1f),next.radius,next.radius*next.intensity.coerceAtLeast(0.1f)))
            }
            scene.all().firstOrNull{it.name=="Smoke $id"}?.let{smoke->
                smoke.particleSystem=smoke.particleSystem?.copy(emissionRate=42f*next.intensity.coerceAtLeast(0.05f))
            }
            pollution[fire.smokePollutionId]?.let{cell->
                pollution[cell.id]=cell.copy(concentration=(cell.concentration*(next.intensity/fire.intensity.coerceAtLeast(0.001f))).coerceAtLeast(0f))
            }
        }
        return true
    }
    fun startDisaster(id:String,kind:NaturalDisasterKind,center:Float3,radius:Float,intensity:Float,durationSeconds:Float,
        waveSpeedMetersPerSecond:Float=12f,direction:Float3=Float3(1f,0f,0f)):DisasterState {
        require(disasters[id]==null&&durationSeconds>0f&&waveSpeedMetersPerSecond.isFinite()&&waveSpeedMetersPerSecond>0f)
        return DisasterState(id,kind,center,radius,intensity,durationSeconds,waveSpeedMetersPerSecond=waveSpeedMetersPerSecond,direction=direction).also{disasters[id]=it}
    }

    /** Applies a radial blast to real scene rigid bodies, registered structures and supplied character health states. */
    fun explode(scene:GameObjectScene,id:String,center:Float3,radius:Float,power:Float,
        destruction:EnvironmentDestructionSystem?=null,
        characterHealth:Map<String,CharacterHealthState> = emptyMap()):ExplosionResult {
        require(id.isNotBlank()&&radius.isFinite()&&radius>0f&&power.isFinite()&&power>0f)
        val affected=mutableListOf<String>()
        val destroyed=mutableListOf<String>()
        val events=mutableListOf<HazardEvent>()
        val updatedHealth=characterHealth.toMutableMap()
        scene.all().filter{it.active&&it.type!=GameObjectType.PARTICLE_SYSTEM}.forEach{obj->
            val d=distance(obj.transform.position,center)
            if(d>radius)return@forEach
            val falloff=(1f-d/radius).coerceAtLeast(0f)
            affected+=obj.id
            obj.rigidBody?.let{body->
                val dx=obj.transform.position.x-center.x;val dy=obj.transform.position.y-center.y;val dz=obj.transform.position.z-center.z
                val length=sqrt(dx*dx+dy*dy+dz*dz).coerceAtLeast(0.001f)
                val impulse=power*falloff/body.mass
                obj.rigidBody=body.copy(linearVelocity=Float3(body.linearVelocity.x+dx/length*impulse,
                    body.linearVelocity.y+dy/length*impulse+impulse*0.22f,body.linearVelocity.z+dz/length*impulse))
                events+=HazardEvent("EXPLOSION_IMPULSE",id,obj.id,impulse)
            }
            if(obj.type==GameObjectType.CHARACTER&&obj.character!=null) {
                val state=updatedHealth[obj.id]
                if(state!=null&&state.alive) {
                    val damage=HealthInjuryDiseaseSystem.applyDamage(state,(power*falloff).coerceAtMost(state.maximumHealth*2f),
                        BodyRegion.TORSO,WeaponDamageType.EXPLOSIVE)
                    updatedHealth[obj.id]=damage.state
                    events+=HazardEvent("EXPLOSION_CHARACTER_DAMAGE",id,obj.id,state.health-damage.state.health)
                } else events+=HazardEvent("EXPLOSION_CHARACTER_EXPOSED",id,obj.id,power*falloff)
            }
        }
        destruction?.structures()?.forEach{structure->
            val root=scene.find(structure.rootObjectId)?:return@forEach
            val d=distance(root.transform.position,center)
            if(d>radius)return@forEach
            val result=destruction.applyDamage(scene,structure.id,power*(1f-d/radius).coerceAtLeast(0f))
            events+=HazardEvent("EXPLOSION_STRUCTURE_DAMAGE",id,structure.id,result.appliedDamage)
            if(result.destroyedNow){destroyed+=structure.id;events+=HazardEvent("EXPLOSION_STRUCTURE_DESTROYED",id,structure.id)}
        }
        val flash=scene.create(GameObjectType.PARTICLE_SYSTEM,"Explosion $id")
        flash.transform=ObjectTransform(center,scale=Float3(radius*0.8f,radius*0.8f,radius*0.8f))
        flash.particleSystem=ParticleSystemComponent(capacity=1024,emissionRate=900f,lifetimeSeconds=0.65f,startSpeed=power.coerceAtMost(35f),gravity=2.5f)
        flash.material=MaterialComponent(color=Float3(1f,0.48f,0.08f),emissive=Float3(1f,0.42f,0.04f))
        transientVisuals+=TransientHazardVisual(flash.id,0.8f)
        val smoke=scene.create(GameObjectType.PARTICLE_SYSTEM,"Explosion Smoke $id")
        smoke.transform=ObjectTransform(center,scale=Float3(radius,radius*1.4f,radius))
        smoke.particleSystem=ParticleSystemComponent(capacity=1200,emissionRate=160f,lifetimeSeconds=5f,startSpeed=1.2f,gravity=-0.12f)
        smoke.material=MaterialComponent(color=Float3(0.18f,0.18f,0.18f),roughness=1f)
        transientVisuals+=TransientHazardVisual(smoke.id,5f)
        addOrIncreasePollution("explosion-smoke-$id",PollutionKind.SMOKE,center,radius*5f,(power*1.8f).coerceIn(1f,100f),0.6f,id)
        events+=HazardEvent("EXPLOSION_DETONATED",id,amount=power,detail="radius=$radius")
        return ExplosionResult(id,affected,destroyed,updatedHealth,events)
    }

    /** Call from the world tick. Fire consumes fuel, spreads to nearby flammable scene objects and emits smoke. */
    fun advance(scene:GameObjectScene,deltaSeconds:Float,destruction:EnvironmentDestructionSystem?=null,
        characterHealth:Map<String,CharacterHealthState> = emptyMap()):HazardAdvanceResult {
        require(deltaSeconds.isFinite()&&deltaSeconds in 0f..3600f)
        val events=mutableListOf<HazardEvent>()
        val hours=deltaSeconds/3600f
        transientVisuals.toList().forEach{effect->
            effect.remainingSeconds-=deltaSeconds
            if(effect.remainingSeconds<=0f){scene.remove(effect.objectId);transientVisuals.remove(effect)}
        }
        pollution.values.toList().forEach{cell->
            val next=cell.copy(concentration=(cell.concentration-cell.decayPerHour*hours).coerceAtLeast(0f))
            if(next.concentration<=0.01f)pollution.remove(cell.id) else pollution[cell.id]=next
        }
        fires.values.toList().forEach{fire->
            val burnRate=when(fire.fuelKind){FireFuelKind.WOOD->7f;FireFuelKind.GRASS->16f;FireFuelKind.FUEL->28f;FireFuelKind.ELECTRICAL->12f;FireFuelKind.BUILDING->5f}
            val consumed=burnRate*fire.intensity*hours
            val remaining=(fire.fuelRemaining-consumed).coerceAtLeast(0f)
            val smoke=pollution[fire.smokePollutionId]
            if(smoke==null)addPollution(fire.smokePollutionId,PollutionKind.SMOKE,fire.position,fire.radius*8f,35f*fire.intensity,2f,fire.id)
            else pollution[smoke.id]=smoke.copy(position=smoke.position.copy(y=smoke.position.y+deltaSeconds*0.08f),
                radius=(smoke.radius+deltaSeconds*0.025f).coerceAtMost(fire.radius*12f),
                concentration=(smoke.concentration+12f*fire.intensity*hours).coerceAtMost(100f))
            scene.all().firstOrNull{it.name=="Smoke ${fire.id}"}?.let{visual->
                visual.transform=visual.transform.copy(position=visual.transform.position.copy(y=visual.transform.position.y+deltaSeconds*0.08f),
                    scale=Float3(visual.transform.scale.x+deltaSeconds*0.01f,visual.transform.scale.y+deltaSeconds*0.015f,visual.transform.scale.z+deltaSeconds*0.01f))
            }
            val updated=fire.copy(fuelRemaining=remaining,elapsedSeconds=fire.elapsedSeconds+deltaSeconds,
                intensity=if(remaining<=0f)0f else fire.intensity)
            if(remaining<=0f){
                fires.remove(fire.id)
                scene.all().filter{it.name=="Fire ${fire.id}"||it.name=="Smoke ${fire.id}"}.forEach{scene.remove(it.id)}
                pollution[fire.smokePollutionId]?.let{pollution[it.id]=it.copy(concentration=(it.concentration*0.5f).coerceAtLeast(0f))}
                events+=HazardEvent("FIRE_BURNED_OUT",fire.id)
            }
            else fires[fire.id]=updated
            if(destruction!=null)destruction.structures().forEach{structure->
                val root=scene.find(structure.rootObjectId)?:return@forEach
                if(distance(root.transform.position,fire.position)<=fire.radius*1.5f&&!structure.destroyed) {
                    val burnDamage=burnRate*fire.intensity*hours*5f
                    if(burnDamage>0f) {
                        val result=destruction.applyDamage(scene,structure.id,burnDamage)
                        if(result.appliedDamage>0f)events+=HazardEvent("FIRE_STRUCTURE_DAMAGE",fire.id,structure.id,result.appliedDamage)
                        if(result.destroyedNow)events+=HazardEvent("FIRE_STRUCTURE_DESTROYED",fire.id,structure.id)
                    }
                }
            }
            val spreadChance=(fire.spreadRatePerHour*hours*fire.intensity).coerceIn(0f,1f)
            if(spreadChance>0f) {
                val candidates=flammableObjects.values.filter{fuel->
                    scene.find(fuel.objectId)?.let{it.active&&distance(it.transform.position,fire.position)<fire.radius*2.5f}==true
                }.take(2)
                candidates.forEach{fuel->
                    val target=scene.find(fuel.objectId)?:return@forEach
                    val token=((target.id.hashCode().toLong()*31L+fire.id.hashCode().toLong()+fire.elapsedSeconds.toLong()) and 0xffff).toFloat()/65535f
                    if(token<spreadChance)runCatching{
                        ignite(scene,"spread-${fire.id}-${target.id}",target.transform.position,fire.radius*0.65f,
                            (fire.intensity*0.65f).coerceAtLeast(0.15f),fuel.fuelKind,fuel.fuelAmount,target.id,fire.spreadRatePerHour)
                    }.onSuccess{events+=HazardEvent("FIRE_SPREAD",fire.id,target.id)}
                }
            }
            scene.all().filter{it.type==GameObjectType.CHARACTER&&it.active}.forEach{character->
                val d=distance(character.transform.position,fire.position)
                if(d<fire.radius*2f)events+=HazardEvent("FIRE_HEAT_EXPOSURE",fire.id,character.id,(fire.intensity*(1f-d/(fire.radius*2f))*deltaSeconds/10f).coerceAtMost(100f))
            }
        }
        waste.values.toList().forEach{deposit->
            val days=deltaSeconds/86400f
            val degraded=min(deposit.massKg,deposit.massKg*deposit.degradationPerDay*days)
            val left=deposit.massKg-degraded
            if(left<=0.001f)waste.remove(deposit.id) else waste[deposit.id]=deposit.copy(massKg=left,ageDays=deposit.ageDays+days)
            if(degraded>0f&&(deposit.material==WasteMaterial.ORGANIC||deposit.material==WasteMaterial.PAPER||deposit.material==WasteMaterial.MIXED||deposit.material==WasteMaterial.HAZARDOUS)){
                val kind=if(deposit.toxicity>0.25f||deposit.material==WasteMaterial.HAZARDOUS)PollutionKind.WASTE_LEACHATE else PollutionKind.SOIL
                addOrIncreasePollution("waste-leachate-${deposit.id}",kind,deposit.position,deposit.radius*1.5f,
                    (degraded*deposit.toxicity*20f).coerceIn(0.05f,5f),0.05f,deposit.id)
            }
        }
        chemicalSpills.values.toList().forEach{spill->
            val cell=pollution["chemical-${spill.id}"]
            if(cell==null||cell.concentration<=0.01f)chemicalSpills.remove(spill.id)
            else {
                val remainingFraction=kotlin.math.exp(-ln(2.0)*hours/spill.halfLifeHours.toDouble()).toFloat()
                val remainingMass=spill.massKg*remainingFraction
                if(remainingMass<=0.0001f){chemicalSpills.remove(spill.id);pollution.remove(cell.id)}
                else chemicalSpills[spill.id]=spill.copy(massKg=remainingMass)
            }
        }
        terrain.values.toList().forEach{cell->
            var moisture=cell.soilMoisture
            var stability=cell.soilStability
            var fuel=cell.vegetationFuel
            var waterDepth=(cell.surfaceWaterDepthMeters-0.015f*hours).coerceAtLeast(0f)
            disasters.values.filter{hazard->
                val influenceRadius=if(hazard.kind==NaturalDisasterKind.TSUNAMI)min(hazard.radius,(hazard.elapsedSeconds+deltaSeconds)*hazard.waveSpeedMetersPerSecond)else hazard.radius
                distance(hazard.center,cell.center)<influenceRadius+cell.radius
            }.forEach{hazard->
                val influenceRadius=if(hazard.kind==NaturalDisasterKind.TSUNAMI)min(hazard.radius,(hazard.elapsedSeconds+deltaSeconds)*hazard.waveSpeedMetersPerSecond)else hazard.radius
                val falloff=(1f-distance(hazard.center,cell.center)/(influenceRadius+cell.radius)).coerceIn(0f,1f)
                when(hazard.kind){
                    NaturalDisasterKind.DROUGHT->{moisture=(moisture-0.015f*hazard.intensity*falloff*hours).coerceAtLeast(0f);fuel=(fuel-0.003f*hazard.intensity*falloff*hours).coerceAtLeast(0f)}
                    NaturalDisasterKind.FLOOD->{moisture=(moisture+0.08f*hazard.intensity*falloff*hours).coerceAtMost(1f);waterDepth+=0.18f*hazard.intensity*falloff*hours;stability=(stability-0.012f*hazard.intensity*falloff*hours).coerceAtLeast(0f)}
                    NaturalDisasterKind.TSUNAMI->{moisture=(moisture+0.12f*hazard.intensity*falloff*hours).coerceAtMost(1f);waterDepth+=0.35f*hazard.intensity*falloff*hours;stability=(stability-0.02f*hazard.intensity*falloff*hours).coerceAtLeast(0f)}
                    NaturalDisasterKind.HURRICANE->{moisture=(moisture+0.025f*hazard.intensity*falloff*hours).coerceAtMost(1f);waterDepth+=0.06f*hazard.intensity*falloff*hours;stability=(stability-0.006f*hazard.intensity*falloff*hours).coerceAtLeast(0f)}
                    NaturalDisasterKind.EARTHQUAKE->{stability=(stability-0.12f*hazard.intensity*falloff).coerceAtLeast(0f)}
                    NaturalDisasterKind.LANDSLIDE->{stability=(stability-0.1f*hazard.intensity*falloff).coerceAtLeast(0f)}
                    NaturalDisasterKind.WILDFIRE,NaturalDisasterKind.VOLCANO->{fuel=(fuel-0.06f*hazard.intensity*falloff*hours).coerceAtLeast(0f)}
                    else->{}
                }
            }
            terrain[cell.id]=cell.copy(soilMoisture=moisture,soilStability=stability,vegetationFuel=fuel,surfaceWaterDepthMeters=waterDepth)
        }
        disasters.values.toList().forEach{disaster->
            val remaining=(disaster.remainingSeconds-deltaSeconds).coerceAtLeast(0f)
            val elapsed=disaster.elapsedSeconds+deltaSeconds
            val activeRadius=if(disaster.kind==NaturalDisasterKind.TSUNAMI)
                (elapsed*disaster.waveSpeedMetersPerSecond).coerceAtMost(disaster.radius) else disaster.radius
            val affected=scene.all().filter{it.active&&distance(it.transform.position,disaster.center)<=activeRadius}
            affected.filter{it.type==GameObjectType.CHARACTER&&it.character!=null}.forEach{character->
                val falloff=(1f-distance(character.transform.position,disaster.center)/disaster.radius).coerceAtLeast(0f)
                val amount=when(disaster.kind){
                    NaturalDisasterKind.EARTHQUAKE->disaster.intensity*falloff*18f*hours
                    NaturalDisasterKind.FLOOD->disaster.intensity*falloff*9f*hours
                    NaturalDisasterKind.TORNADO->disaster.intensity*falloff*24f*hours
                    NaturalDisasterKind.WILDFIRE->disaster.intensity*falloff*16f*hours
                    NaturalDisasterKind.VOLCANIC_ASH->disaster.intensity*falloff*6f*hours
                    NaturalDisasterKind.VOLCANO->disaster.intensity*falloff*22f*hours
                    NaturalDisasterKind.TSUNAMI->disaster.intensity*falloff*22f*hours
                    NaturalDisasterKind.HURRICANE->disaster.intensity*falloff*14f*hours
                    NaturalDisasterKind.DROUGHT->disaster.intensity*falloff*2f*hours
                    NaturalDisasterKind.LANDSLIDE->disaster.intensity*falloff*20f*hours
                }
                if(amount>0f)events+=HazardEvent("DISASTER_EXPOSURE",disaster.id,character.id,amount,disaster.kind.name)
                val localDepth=terrain.values.filter{distance(it.center,character.transform.position)<=it.radius}.maxOfOrNull{it.surfaceWaterDepthMeters}?:0f
                if(disaster.kind==NaturalDisasterKind.FLOOD||disaster.kind==NaturalDisasterKind.TSUNAMI||disaster.kind==NaturalDisasterKind.HURRICANE||localDepth>0.1f)
                    character.character=character.character!!.copy(moveSpeed=(character.character!!.moveSpeed*(1f-0.45f*disaster.intensity*falloff-0.2f*localDepth).coerceAtLeast(0.15f)).coerceAtLeast(0.5f))
                if(disaster.kind==NaturalDisasterKind.TORNADO||disaster.kind==NaturalDisasterKind.EARTHQUAKE||disaster.kind==NaturalDisasterKind.TSUNAMI||disaster.kind==NaturalDisasterKind.HURRICANE||disaster.kind==NaturalDisasterKind.LANDSLIDE) {
                    val dx=character.transform.position.x-disaster.center.x;val dz=character.transform.position.z-disaster.center.z
                    val push=when(disaster.kind){NaturalDisasterKind.TORNADO->5f;NaturalDisasterKind.TSUNAMI->3f;NaturalDisasterKind.HURRICANE->4f;NaturalDisasterKind.LANDSLIDE->6f;else->1.2f}
                    character.transform=character.transform.copy(position=character.transform.position.copy(x=character.transform.position.x+dx*push*disaster.intensity*hours,z=character.transform.position.z+dz*push*disaster.intensity*hours))
                }
            }
            when(disaster.kind){
                NaturalDisasterKind.FLOOD->addOrIncreasePollution("flood-${disaster.id}",PollutionKind.WATER,disaster.center,disaster.radius,30f*disaster.intensity,0.1f,disaster.id)
                NaturalDisasterKind.VOLCANIC_ASH,NaturalDisasterKind.VOLCANO->{
                    addOrIncreasePollution("ash-${disaster.id}",PollutionKind.AIR,disaster.center,disaster.radius*3f,45f*disaster.intensity,0.3f,disaster.id)
                    addOrIncreasePollution("volcanic-soil-${disaster.id}",PollutionKind.SOIL,disaster.center,disaster.radius,18f*disaster.intensity,0.05f,disaster.id)
                    if(disaster.kind==NaturalDisasterKind.VOLCANO&&fires.values.none{distance(it.position,disaster.center)<disaster.radius*0.2f})
                        runCatching{ignite(scene,"lava-fire-${disaster.id}",disaster.center,disaster.radius*0.12f,disaster.intensity,FireFuelKind.GRASS,1000f)}
                            .onSuccess{events+=HazardEvent("VOLCANIC_HEAT_FRONT",disaster.id)}
                }
                NaturalDisasterKind.TSUNAMI->addOrIncreasePollution("tsunami-${disaster.id}",PollutionKind.WATER,disaster.center,activeRadius.coerceAtLeast(1f),55f*disaster.intensity,0.08f,disaster.id)
                NaturalDisasterKind.HURRICANE->addOrIncreasePollution("hurricane-rain-${disaster.id}",PollutionKind.WATER,disaster.center,disaster.radius,8f*disaster.intensity,0.2f,disaster.id)
                NaturalDisasterKind.DROUGHT->addOrIncreasePollution("dust-${disaster.id}",PollutionKind.AIR,disaster.center,disaster.radius*1.5f,5f*disaster.intensity,0.15f,disaster.id)
                NaturalDisasterKind.LANDSLIDE->addOrIncreasePollution("landslide-sediment-${disaster.id}",PollutionKind.WATER,disaster.center,disaster.radius*2f,20f*disaster.intensity,0.08f,disaster.id)
                NaturalDisasterKind.WILDFIRE->if(fires.values.none{distance(it.position,disaster.center)<disaster.radius*0.25f})runCatching{ignite(scene,"wildfire-${disaster.id}",disaster.center,disaster.radius*0.2f,disaster.intensity,FireFuelKind.GRASS,500f)}.onSuccess{events+=HazardEvent("WILDFIRE_IGNITED",disaster.id)}
                else->{}
            }
            if(remaining<=0f){disasters.remove(disaster.id);events+=HazardEvent("DISASTER_ENDED",disaster.id)}
            else disasters[disaster.id]=disaster.copy(remainingSeconds=remaining,elapsedSeconds=elapsed)
            if(disaster.kind==NaturalDisasterKind.EARTHQUAKE||disaster.kind==NaturalDisasterKind.TORNADO||disaster.kind==NaturalDisasterKind.HURRICANE||disaster.kind==NaturalDisasterKind.TSUNAMI||disaster.kind==NaturalDisasterKind.LANDSLIDE){
                affected.filter{it.type!=GameObjectType.CHARACTER&&it.rigidBody!=null}.forEach{obj->
                    val rb=obj.rigidBody!!
                    val direction=when(disaster.kind){
                        NaturalDisasterKind.HURRICANE->disaster.direction
                        NaturalDisasterKind.LANDSLIDE->terrain.values.firstOrNull{distance(it.center,obj.transform.position)<=it.radius}?.downhillDirection?:disaster.direction
                        else->Float3(obj.transform.position.x-disaster.center.x,0f,obj.transform.position.z-disaster.center.z)
                    }
                    val scale=when(disaster.kind){NaturalDisasterKind.TSUNAMI->18f;NaturalDisasterKind.HURRICANE->26f;NaturalDisasterKind.LANDSLIDE->20f;else->12f}
                    val impulse=disaster.intensity*hours*scale
                    val length=sqrt(direction.x*direction.x+direction.y*direction.y+direction.z*direction.z).coerceAtLeast(0.001f)
                    obj.rigidBody=rb.copy(linearVelocity=Float3(rb.linearVelocity.x+direction.x/length*impulse,
                        rb.linearVelocity.y+impulse*0.4f,rb.linearVelocity.z+direction.z/length*impulse))
                }
            }
        }
        val physicsEvents=disasterPhysics.advance(scene,disasters.values.toList(),terrain.values.toList(),deltaSeconds,destruction)
        disasterPhysics.surfaceWaterDepths().forEach{(cellId,depth)->terrain[cellId]?.let{terrain[cellId]=it.copy(surfaceWaterDepthMeters=depth)}}
        physicsEvents.forEach{event->events+=HazardEvent(event.type,event.sourceId,event.targetId,event.amount,"disaster-physics")}
        val updatedHealth=characterHealth.toMutableMap()
        characterHealth.forEach{(characterId,state)->
            if(state.alive) {
                var nextHealth=applyHazardEvents(state,events.filter{it.targetId==characterId}).first
                val character=scene.find(characterId)
                if(character!=null&&nextHealth.alive) {
                    val position=character.transform.position
                    val air=(pollutionAt(position,PollutionKind.AIR)+pollutionAt(position,PollutionKind.SMOKE)+
                        pollutionAt(position,PollutionKind.TOXIC_GAS)+pollutionAt(position,PollutionKind.CHEMICAL)).coerceIn(0f,100f)
                    val respirator=character.infantryEquipment?.items?.firstOrNull{it.kind==InfantryEquipmentKind.RESPIRATOR}
                    val protection=if(respirator!=null&&!respirator.broken) (0.75f*respirator.condition).coerceIn(0f,0.75f) else 0f
                    val exposure=updateCharacterExposure(position,nextHealth,deltaSeconds,protection)
                    nextHealth=exposure.first
                    events+=exposure.second
                    if(respirator!=null&&!respirator.broken&&air>=1f&&deltaSeconds>0f) {
                        val wear=deltaSeconds*(air/100f)*0.0015f
                        if(wear>0f) {
                            val component=character.infantryEquipment!!
                            character.infantryEquipment=component.copy(items=component.items.map{item->
                                if(item.kind==InfantryEquipmentKind.RESPIRATOR) item.copy(durability=(item.durability-wear).coerceAtLeast(0f)) else item
                            })
                            if(respirator.durability>0f&&respirator.durability-wear<=0f)
                                events+=HazardEvent("RESPIRATOR_FILTER_EXHAUSTED",characterId,characterId,air)
                        }
                    }
                }
                updatedHealth[characterId]=nextHealth
            }
        }
        // Unstable, steep terrain fails into a downhill debris flow and damages nearby structures.
        terrain.values.filter{it.soilStability<0.18f&&it.slopeDegrees>=18f}.forEach{cell->
            val triggerId="landslide-${cell.id}-${sequence++}"
            if(disasters[triggerId]==null&&disasters.values.none{it.kind==NaturalDisasterKind.LANDSLIDE&&distance(it.center,cell.center)<it.radius+cell.radius}){
                val slide=DisasterState(triggerId,NaturalDisasterKind.LANDSLIDE,cell.center,cell.radius*1.5f,0.75f,90f,direction=cell.downhillDirection)
                disasters[triggerId]=slide
                events+=HazardEvent("LANDSLIDE_TRIGGERED",cell.id,triggerId,cell.soilStability,"slope=${cell.slopeDegrees}")
            }
        }
        destruction?.structures()?.forEach{structure->
            val root=scene.find(structure.rootObjectId)?:return@forEach
            disasters.values.filter{it.kind in setOf(NaturalDisasterKind.EARTHQUAKE,NaturalDisasterKind.TSUNAMI,NaturalDisasterKind.HURRICANE,NaturalDisasterKind.LANDSLIDE,NaturalDisasterKind.VOLCANO)}
                .forEach{hazard->
                    val d=distance(root.transform.position,hazard.center)
                    if(d<=hazard.radius&&!structure.destroyed){
                        val scale=when(hazard.kind){NaturalDisasterKind.EARTHQUAKE->24f;NaturalDisasterKind.TSUNAMI->28f;NaturalDisasterKind.HURRICANE->18f;NaturalDisasterKind.LANDSLIDE->32f;else->12f}
                        val damage=hazard.intensity*(1f-d/hazard.radius).coerceAtLeast(0f)*scale*hours
                        if(damage>0f){val applied=destruction.applyDamage(scene,structure.id,damage);if(applied.appliedDamage>0f)events+=HazardEvent("DISASTER_STRUCTURE_DAMAGE",hazard.id,structure.id,applied.appliedDamage,hazard.kind.name)}
                    }
                }
        }
        return HazardAdvanceResult(snapshot(),events,updatedHealth)
    }

    /** Integrates accumulated air/smoke/toxic exposure into respiratory disease and persistent health damage. */
    fun updateCharacterExposure(position:Float3,health:CharacterHealthState,deltaSeconds:Float,protection:Float=0f):Pair<CharacterHealthState,List<HazardEvent>> {
        require(deltaSeconds.isFinite()&&deltaSeconds>=0f&&protection.isFinite()&&protection in 0f..1f)
        val air=(pollutionAt(position,PollutionKind.AIR)+pollutionAt(position,PollutionKind.SMOKE)+pollutionAt(position,PollutionKind.TOXIC_GAS)+pollutionAt(position,PollutionKind.CHEMICAL)).coerceIn(0f,100f)*(1f-protection)
        val water=(pollutionAt(position,PollutionKind.WATER)+pollutionAt(position,PollutionKind.WASTE_LEACHATE)).coerceIn(0f,100f)
        val soil=(pollutionAt(position,PollutionKind.SOIL)+pollutionAt(position,PollutionKind.WASTE_LEACHATE)).coerceIn(0f,100f)
        var state=health;val events=mutableListOf<HazardEvent>()
        if(air>=15f&&state.alive){
            val damage=air*deltaSeconds/3600f*0.025f
            if(damage>0f){state=HealthInjuryDiseaseSystem.applyDamage(state,damage,BodyRegion.TORSO,WeaponDamageType.KINETIC).state;events+=HazardEvent("AIR_POLLUTION_DAMAGE","pollution",health.characterId,damage)}
            if(air>=55f&&!state.diseases.any{it.type==DiseaseType.RESPIRATORY})state=HealthInjuryDiseaseSystem.inflictDisease(state,DiseaseType.RESPIRATORY,(air*0.35f).coerceIn(1f,60f)).state
        }
        if((water>=65f||soil>=80f)&&state.alive&&!state.diseases.any{it.type==DiseaseType.POISONING})
            state=HealthInjuryDiseaseSystem.inflictDisease(state,DiseaseType.POISONING,((water+soil)*0.25f).coerceIn(1f,80f)).state
        if(water>=65f||soil>=80f)events+=HazardEvent("CONTAMINATED_ENVIRONMENT","pollution",health.characterId,max(water,soil))
        return state to events
    }
    /** Applies fire and disaster event damage to the persistent character-health state. */
    fun applyHazardEvents(health:CharacterHealthState,events:List<HazardEvent>):Pair<CharacterHealthState,List<HealthEvent>> {
        var state=health
        val output=mutableListOf<HealthEvent>()
        events.filter{it.targetId==health.characterId&&it.amount>0f&&it.type in setOf("FIRE_HEAT_EXPOSURE","DISASTER_EXPOSURE")}.forEach{event->
            if(state.alive){
                val damageType=if(event.type=="FIRE_HEAT_EXPOSURE") WeaponDamageType.EXPLOSIVE else WeaponDamageType.KINETIC
                val damage=HealthInjuryDiseaseSystem.applyDamage(state,event.amount,BodyRegion.TORSO,damageType)
                state=damage.state
                output+=damage.events
            }
        }
        return state to output
    }

    fun snapshot()=PollutionFireDisasterSnapshot(pollution.values.toList(),fires.values.toList(),disasters.values.toList(),sequence,flammableObjects.values.toList(),terrain.values.toList(),waste.values.toList(),chemicalSpills.values.toList())
    private fun addOrIncreasePollution(id:String,kind:PollutionKind,position:Float3,radius:Float,concentration:Float,decay:Float,source:String){
        val old=pollution[id];if(old==null)addPollution(id,kind,position,radius,concentration,decay,source)
        else pollution[id]=old.copy(concentration=(old.concentration+concentration*0.02f).coerceAtMost(100f))
    }
    private fun distance(a:Float3,b:Float3):Float{val x=a.x-b.x;val y=a.y-b.y;val z=a.z-b.z;return sqrt(x*x+y*y+z*z)}
}
