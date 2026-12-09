package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

@Serializable enum class PollutionKind { AIR, WATER, SOIL, TOXIC_GAS, SMOKE }
@Serializable enum class FireFuelKind { WOOD, GRASS, FUEL, ELECTRICAL, BUILDING }
@Serializable enum class NaturalDisasterKind { EARTHQUAKE, FLOOD, TORNADO, WILDFIRE, VOLCANIC_ASH }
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
    val remainingSeconds:Float,val elapsedSeconds:Float=0f
) {
    init { require(id.isNotBlank()&&radius.isFinite()&&radius>0f&&intensity.isFinite()&&intensity in 0f..1f&&remainingSeconds.isFinite()&&remainingSeconds>=0f&&elapsedSeconds.isFinite()&&elapsedSeconds>=0f) }
}
@Serializable data class FlammableObjectState(val objectId:String,val fuelKind:FireFuelKind,val fuelAmount:Float) {
    init { require(objectId.isNotBlank()&&fuelAmount.isFinite()&&fuelAmount>0f) }
}
@Serializable data class PollutionFireDisasterSnapshot(
    val pollution:List<PollutionCell> = emptyList(),val fires:List<FireState> = emptyList(),
    val disasters:List<DisasterState> = emptyList(),val sequence:Long=0,
    val flammableObjects:List<FlammableObjectState> = emptyList()
) {
    init { require(sequence>=0&&pollution.map{it.id}.distinct().size==pollution.size&&fires.map{it.id}.distinct().size==fires.size&&disasters.map{it.id}.distinct().size==disasters.size&&flammableObjects.map{it.objectId}.distinct().size==flammableObjects.size) }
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
    private var sequence=initial.sequence
    private val transientVisuals=mutableListOf<TransientHazardVisual>()

    fun addPollution(id:String,kind:PollutionKind,position:Float3,radius:Float,concentration:Float,decayPerHour:Float=0.5f,sourceId:String?=null):PollutionCell {
        require(id.isNotBlank()&&pollution[id]==null)
        return PollutionCell(id,kind,position,radius,concentration,decayPerHour,sourceId).also{pollution[id]=it}
    }
    fun pollutionCells()=pollution.values.toList()
    fun fires()=fires.values.toList()
    fun disasters()=disasters.values.toList()
    fun flammableObjects()=flammableObjects.values.toList()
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
    fun startDisaster(id:String,kind:NaturalDisasterKind,center:Float3,radius:Float,intensity:Float,durationSeconds:Float):DisasterState {
        require(disasters[id]==null&&durationSeconds>0f)
        return DisasterState(id,kind,center,radius,intensity,durationSeconds).also{disasters[id]=it}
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
        disasters.values.toList().forEach{disaster->
            val remaining=(disaster.remainingSeconds-deltaSeconds).coerceAtLeast(0f)
            val elapsed=disaster.elapsedSeconds+deltaSeconds
            val affected=scene.all().filter{it.active&&distance(it.transform.position,disaster.center)<=disaster.radius}
            affected.filter{it.type==GameObjectType.CHARACTER&&it.character!=null}.forEach{character->
                val falloff=(1f-distance(character.transform.position,disaster.center)/disaster.radius).coerceAtLeast(0f)
                val amount=when(disaster.kind){
                    NaturalDisasterKind.EARTHQUAKE->disaster.intensity*falloff*18f*hours
                    NaturalDisasterKind.FLOOD->disaster.intensity*falloff*9f*hours
                    NaturalDisasterKind.TORNADO->disaster.intensity*falloff*24f*hours
                    NaturalDisasterKind.WILDFIRE->disaster.intensity*falloff*16f*hours
                    NaturalDisasterKind.VOLCANIC_ASH->disaster.intensity*falloff*6f*hours
                }
                if(amount>0f)events+=HazardEvent("DISASTER_EXPOSURE",disaster.id,character.id,amount,disaster.kind.name)
                if(disaster.kind==NaturalDisasterKind.FLOOD)character.character=character.character!!.copy(moveSpeed=(character.character!!.moveSpeed*(1f-0.45f*disaster.intensity*falloff)).coerceAtLeast(0.5f))
                if(disaster.kind==NaturalDisasterKind.TORNADO||disaster.kind==NaturalDisasterKind.EARTHQUAKE) {
                    val dx=character.transform.position.x-disaster.center.x;val dz=character.transform.position.z-disaster.center.z
                    val push=if(disaster.kind==NaturalDisasterKind.TORNADO)5f else 1.2f
                    character.transform=character.transform.copy(position=character.transform.position.copy(x=character.transform.position.x+dx*push*disaster.intensity*hours,z=character.transform.position.z+dz*push*disaster.intensity*hours))
                }
            }
            when(disaster.kind){
                NaturalDisasterKind.FLOOD->addOrIncreasePollution("flood-${disaster.id}",PollutionKind.WATER,disaster.center,disaster.radius,30f*disaster.intensity,0.1f,disaster.id)
                NaturalDisasterKind.VOLCANIC_ASH->addOrIncreasePollution("ash-${disaster.id}",PollutionKind.AIR,disaster.center,disaster.radius*3f,45f*disaster.intensity,0.3f,disaster.id)
                NaturalDisasterKind.WILDFIRE->if(fires.values.none{distance(it.position,disaster.center)<disaster.radius*0.25f})runCatching{ignite(scene,"wildfire-${disaster.id}",disaster.center,disaster.radius*0.2f,disaster.intensity,FireFuelKind.GRASS,500f)}.onSuccess{events+=HazardEvent("WILDFIRE_IGNITED",disaster.id)}
                else->{}
            }
            if(remaining<=0f){disasters.remove(disaster.id);events+=HazardEvent("DISASTER_ENDED",disaster.id)}
            else disasters[disaster.id]=disaster.copy(remainingSeconds=remaining,elapsedSeconds=elapsed)
            if(disaster.kind==NaturalDisasterKind.EARTHQUAKE||disaster.kind==NaturalDisasterKind.TORNADO){
                affected.filter{it.type!=GameObjectType.CHARACTER&&it.rigidBody!=null}.forEach{obj->
                    val rb=obj.rigidBody!!
                    val impulse=disaster.intensity*hours*12f
                    obj.rigidBody=rb.copy(linearVelocity=Float3(rb.linearVelocity.x+impulse,rb.linearVelocity.y+impulse*0.4f,rb.linearVelocity.z-impulse))
                }
            }
        }
        val updatedHealth=characterHealth.toMutableMap()
        characterHealth.forEach{(characterId,state)->
            if(state.alive)updatedHealth[characterId]=applyHazardEvents(state,events.filter{it.targetId==characterId}).first
        }
        return HazardAdvanceResult(snapshot(),events,updatedHealth)
    }

    /** Integrates accumulated air/smoke/toxic exposure into respiratory disease and persistent health damage. */
    fun updateCharacterExposure(position:Float3,health:CharacterHealthState,deltaSeconds:Float,protection:Float=0f):Pair<CharacterHealthState,List<HazardEvent>> {
        require(deltaSeconds.isFinite()&&deltaSeconds>=0f&&protection.isFinite()&&protection in 0f..1f)
        val air=(pollutionAt(position,PollutionKind.AIR)+pollutionAt(position,PollutionKind.SMOKE)+pollutionAt(position,PollutionKind.TOXIC_GAS)).coerceIn(0f,100f)*(1f-protection)
        val water=pollutionAt(position,PollutionKind.WATER)
        val soil=pollutionAt(position,PollutionKind.SOIL)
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

    fun snapshot()=PollutionFireDisasterSnapshot(pollution.values.toList(),fires.values.toList(),disasters.values.toList(),sequence,flammableObjects.values.toList())
    private fun addOrIncreasePollution(id:String,kind:PollutionKind,position:Float3,radius:Float,concentration:Float,decay:Float,source:String){
        val old=pollution[id];if(old==null)addPollution(id,kind,position,radius,concentration,decay,source)
        else pollution[id]=old.copy(concentration=(old.concentration+concentration*0.02f).coerceAtMost(100f))
    }
    private fun distance(a:Float3,b:Float3):Float{val x=a.x-b.x;val y=a.y-b.y;val z=a.z-b.z;return sqrt(x*x+y*y+z*z)}
}
