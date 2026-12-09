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
@Serializable data class PollutionFireDisasterSnapshot(
    val pollution:List<PollutionCell> = emptyList(),val fires:List<FireState> = emptyList(),val disasters:List<DisasterState> = emptyList(),val sequence:Long=0
) {
    init { require(sequence>=0&&pollution.map{it.id}.distinct().size==pollution.size&&fires.map{it.id}.distinct().size==fires.size&&disasters.map{it.id}.distinct().size==disasters.size) }
}
data class HazardEvent(val type:String,val sourceId:String,val targetId:String?=null,val amount:Float=0f,val detail:String="")
data class HazardAdvanceResult(val snapshot:PollutionFireDisasterSnapshot,val events:List<HazardEvent>)

/** Persistent environmental hazards: pollution exposure, spreading fires, suppression and natural-disaster damage. */
class PollutionFireDisasterSystem(initial:PollutionFireDisasterSnapshot=PollutionFireDisasterSnapshot()) {
    private val pollution=linkedMapOf<String,PollutionCell>().apply{initial.pollution.forEach{put(it.id,it)}}
    private val fires=linkedMapOf<String,FireState>().apply{initial.fires.forEach{put(it.id,it)}}
    private val disasters=linkedMapOf<String,DisasterState>().apply{initial.disasters.forEach{put(it.id,it)}}
    private var sequence=initial.sequence

    fun addPollution(id:String,kind:PollutionKind,position:Float3,radius:Float,concentration:Float,decayPerHour:Float=0.5f,sourceId:String?=null):PollutionCell {
        require(id.isNotBlank()&&pollution[id]==null)
        return PollutionCell(id,kind,position,radius,concentration,decayPerHour,sourceId).also{pollution[id]=it}
    }
    fun pollutionCells()=pollution.values.toList()
    fun fires()=fires.values.toList()
    fun disasters()=disasters.values.toList()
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
        fuelKind:FireFuelKind=FireFuelKind.WOOD,fuelAmount:Float=100f,burningObjectId:String?=null):FireState {
        require(fires[id]==null&&fuelAmount>0f)
        val state=FireState(id,position,radius,intensity,fuelKind,fuelAmount,burningObjectId=burningObjectId,smokePollutionId="smoke-$id")
        fires[id]=state
        val flame=scene.create(GameObjectType.PARTICLE_SYSTEM,"Fire $id")
        flame.transform=ObjectTransform(position,scale=Float3(radius,radius,radius))
        flame.particleSystem=ParticleSystemComponent(capacity=512,emissionRate=90f*intensity.coerceAtLeast(0.1f),lifetimeSeconds=1.2f,startSpeed=2.5f,gravity=-1.5f)
        flame.material=MaterialComponent(color=Float3(1f,0.28f,0.025f),emissive=Float3(1f,0.18f,0.01f))
        flame.collider=ColliderComponent(ColliderShape.SPHERE,true,radius=radius,height=radius*2f)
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
            scene.all().filter{it.name=="Fire $id"}.forEach{scene.remove(it.id)}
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

    /** Call from the world tick. Fire consumes fuel, spreads to nearby flammable scene objects and emits smoke. */
    fun advance(scene:GameObjectScene,deltaSeconds:Float):HazardAdvanceResult {
        require(deltaSeconds.isFinite()&&deltaSeconds in 0f..3600f)
        val events=mutableListOf<HazardEvent>()
        val hours=deltaSeconds/3600f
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
            else pollution[smoke.id]=smoke.copy(concentration=(smoke.concentration+12f*fire.intensity*hours).coerceAtMost(100f))
            val updated=fire.copy(fuelRemaining=remaining,elapsedSeconds=fire.elapsedSeconds+deltaSeconds,
                intensity=if(remaining<=0f)0f else fire.intensity)
            if(remaining<=0f){
                fires.remove(fire.id)
                scene.all().filter{it.name=="Fire ${fire.id}"||it.name=="Smoke ${fire.id}"}.forEach{scene.remove(it.id)}
                pollution[fire.smokePollutionId]?.let{pollution[it.id]=it.copy(concentration=(it.concentration*0.5f).coerceAtLeast(0f))}
                events+=HazardEvent("FIRE_BURNED_OUT",fire.id)
            }
            else fires[fire.id]=updated
            val spreadChance=(fire.spreadRatePerHour*hours*fire.intensity).coerceIn(0f,1f)
            if(spreadChance>0f) {
                val candidates=scene.all().filter{obj->obj.active&&obj.type !in setOf(GameObjectType.CHARACTER,GameObjectType.PARTICLE_SYSTEM,GameObjectType.CAMERA,GameObjectType.LIGHT)&&
                    distance(obj.transform.position,fire.position)<fire.radius*2.5f&&obj.name!="Fire ${fire.id}"&&obj.material?.color?.let{it.x+it.y+it.z>0.15f}!=false}
                candidates.take(2).forEach{target->
                    val token=((target.id.hashCode().toLong()*31L+fire.id.hashCode().toLong()+fire.elapsedSeconds.toLong()) and 0xffff).toFloat()/65535f
                    if(token<spreadChance&&fires.values.none{it.burningObjectId==target.id})
                        runCatching{ignite(scene,"spread-${fire.id}-${target.id}",target.transform.position,fire.radius*0.65f,(fire.intensity*0.65f).coerceAtLeast(0.15f),FireFuelKind.BUILDING,40f,target.id)}.onSuccess{events+=HazardEvent("FIRE_SPREAD",fire.id,target.id)}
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
        return HazardAdvanceResult(snapshot(),events)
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

    fun snapshot()=PollutionFireDisasterSnapshot(pollution.values.toList(),fires.values.toList(),disasters.values.toList(),sequence)
    private fun addOrIncreasePollution(id:String,kind:PollutionKind,position:Float3,radius:Float,concentration:Float,decay:Float,source:String){
        val old=pollution[id];if(old==null)addPollution(id,kind,position,radius,concentration,decay,source)
        else pollution[id]=old.copy(concentration=(old.concentration+concentration*0.02f).coerceAtMost(100f))
    }
    private fun distance(a:Float3,b:Float3):Float{val x=a.x-b.x;val y=a.y-b.y;val z=a.z-b.z;return sqrt(x*x+y*y+z*z)}
}
