package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

@Serializable enum class WeatherKind { CLEAR, CLOUDY, FOG, RAIN, HEAVY_RAIN, THUNDERSTORM, SNOW, BLIZZARD, HEATWAVE }
@Serializable data class WeatherProfile(
    val precipitationPerHour:Float=0f,val ambientTemperatureOffsetC:Float=0f,val windSpeed:Float=0f,
    val visibility:Float=1f,val humidity:Float=0.35f,val wetnessPerHour:Float=0f,val movementMultiplier:Float=1f
) {
    init {
        require(listOf(precipitationPerHour,ambientTemperatureOffsetC,windSpeed,visibility,humidity,wetnessPerHour,movementMultiplier).all{it.isFinite()})
        require(precipitationPerHour>=0f&&windSpeed>=0f&&visibility in 0f..1f&&humidity in 0f..1f&&wetnessPerHour>=0f&&movementMultiplier in 0.1f..1f)
    }
}
@Serializable data class WeatherState(
    val kind:WeatherKind=WeatherKind.CLEAR,val intensity:Float=0f,val elapsedSeconds:Float=0f,
    val durationSeconds:Float=1800f,val profile:WeatherProfile=WeatherProfile(),val sequenceIndex:Int=0
) {
    init { require(intensity.isFinite()&&intensity in 0f..1f&&elapsedSeconds.isFinite()&&elapsedSeconds>=0f&&durationSeconds.isFinite()&&durationSeconds>0f&&sequenceIndex>=0) }
}
@Serializable data class WeatherCharacterExposure(
    val characterId:String,val baseMoveSpeed:Float,val wetness:Float=0f,val exposureSeconds:Float=0f
) {
    init { require(characterId.isNotBlank()&&baseMoveSpeed.isFinite()&&baseMoveSpeed>=0f&&wetness.isFinite()&&wetness in 0f..100f&&exposureSeconds.isFinite()&&exposureSeconds>=0f) }
}
@Serializable data class WeatherSurvivalSnapshot(
    val weather:WeatherState=WeatherState(),val exposures:List<WeatherCharacterExposure> = emptyList()
) {
    init { require(exposures.map{it.characterId}.distinct().size==exposures.size) }
}
data class WeatherAdvanceResult(val state:WeatherState,val changed:Boolean)
data class WeatherCharacterUpdate(
    val weather:WeatherState,val dailyNeeds:DailyNeedsState,val health:CharacterHealthState,
    val movementSpeedMultiplier:Float,val ambientTemperatureC:Float,val events:List<String>
)

/** Deterministic weather cycle and per-character exposure effects; persist snapshot() with the world save. */
class WeatherSurvivalSystem(initial:WeatherSurvivalSnapshot=WeatherSurvivalSnapshot(),private val cycle:List<WeatherKind> =
    listOf(WeatherKind.CLEAR,WeatherKind.CLOUDY,WeatherKind.RAIN,WeatherKind.FOG,WeatherKind.CLEAR)) {
    private var current=initial.weather
    private val exposures=linkedMapOf<String,WeatherCharacterExposure>().apply{initial.exposures.forEach{put(it.characterId,it)}}
    init { require(cycle.isNotEmpty()) }
    fun state()=current
    fun exposure(characterId:String)=exposures[characterId]
    fun setWeather(kind:WeatherKind,intensity:Float=defaultIntensity(kind),durationSeconds:Float=1800f):WeatherState {
        require(intensity.isFinite()&&intensity in 0f..1f&&durationSeconds.isFinite()&&durationSeconds>0f)
        current=WeatherState(kind,intensity,0f,durationSeconds,profileFor(kind,intensity),current.sequenceIndex)
        return current
    }
    fun advance(deltaSeconds:Float):WeatherAdvanceResult {
        require(deltaSeconds.isFinite()&&deltaSeconds in 0f..86400f)
        val old=current
        var elapsed=current.elapsedSeconds+deltaSeconds
        var index=current.sequenceIndex
        var kind=current.kind
        var duration=current.durationSeconds
        var changed=false
        while(elapsed>=duration) {
            elapsed-=duration
            index=(index+1)%cycle.size
            kind=cycle[index]
            duration=defaultDuration(kind)
            changed=true
        }
        current=current.copy(kind=kind,intensity=if(changed)defaultIntensity(kind) else current.intensity,
            elapsedSeconds=elapsed,durationSeconds=duration,profile=if(changed)profileFor(kind,defaultIntensity(kind)) else current.profile,
            sequenceIndex=index)
        return WeatherAdvanceResult(current,changed||old.kind!=current.kind)
    }

    /** Applies rain/snow wetness, wind chill, heat exposure, hypothermia/heat damage and real movement-speed changes. */
    fun updateCharacter(scene:GameObjectScene,world:EnvironmentWorldRuntime,daily:DailyNeedsState,health:CharacterHealthState,
        deltaSeconds:Float,shelterProtection:Float=0f,clothingInsulation:Float=0.35f,activityLevel:Float=0f,seasonalTemperatureOffsetC:Float=0f):WeatherCharacterUpdate {
        require(deltaSeconds.isFinite()&&deltaSeconds in 0f..86400f)
        require(shelterProtection.isFinite()&&shelterProtection in 0f..1f&&clothingInsulation.isFinite()&&clothingInsulation in 0f..1f)
        require(activityLevel.isFinite()&&activityLevel in 0f..2f&&seasonalTemperatureOffsetC.isFinite()&&seasonalTemperatureOffsetC in -30f..30f&&daily.characterId==health.characterId)
        val character=scene.find(daily.characterId)?:error("Character does not exist.")
        require(character.active&&character.type==GameObjectType.CHARACTER&&character.character!=null)
        val oldExposure=exposures[daily.characterId]?:WeatherCharacterExposure(daily.characterId,character.character!!.moveSpeed)
        val p=current.profile
        val exposed=1f-shelterProtection
        val precipitation=p.wetnessPerHour*current.intensity*exposed*deltaSeconds/3600f
        val drying=(if(shelterProtection>0.5f)7f else 2f)*deltaSeconds/3600f
        val wetness=(daily.wetness+precipitation-drying).coerceIn(0f,100f)
        val baseAmbient=HygieneDailyNeedsSystem.ambientTemperatureC(world.settings,world.lighting().timeOfDayHours,character.transform.position.y)
        val windChill=(p.windSpeed*0.12f*exposed*(1f-clothingInsulation)).coerceAtMost(8f)
        val ambient=(baseAmbient+seasonalTemperatureOffsetC+p.ambientTemperatureOffsetC*current.intensity-windChill).coerceIn(-40f,60f)
        val insulation=(clothingInsulation*(1f-wetness/130f)).coerceIn(0f,0.95f)
        val protectedAmbient=22f+(ambient-22f)*(1f-shelterProtection*0.82f)
        val target=(37f+(protectedAmbient-22f)*0.12f*(1f-insulation)+activityLevel*0.12f).coerceIn(25f,45f)
        val rate=if(target<daily.bodyTemperatureC)0.22f else 0.16f
        val bodyTemp=(daily.bodyTemperatureC+(target-daily.bodyTemperatureC)*(1f-exp(-rate*deltaSeconds/3600f))).coerceIn(25f,45f)
        val nextDaily=daily.copy(wetness=wetness,bodyTemperatureC=bodyTemp,elapsedSeconds=daily.elapsedSeconds+deltaSeconds)
        val thermalDamage=((35f-bodyTemp).coerceAtLeast(0f)*0.45f+(bodyTemp-39f).coerceAtLeast(0f)*0.35f)*deltaSeconds/3600f
        val healthUpdate=HygieneDailyNeedsSystem.applyHealthConsequences(nextDaily,health,thermalDamage)
        val wetPenalty=(wetness/100f)*if(ambient<10f)0.25f else 0.08f
        val coldPenalty=if(bodyTemp<35f)0.3f else 0f
        val weatherMultiplier=(p.movementMultiplier-(1f-p.movementMultiplier)*current.intensity*exposed*0.35f-wetPenalty-coldPenalty).coerceIn(0.25f,1f)
        character.character=character.character!!.copy(moveSpeed=oldExposure.baseMoveSpeed*weatherMultiplier)
        exposures[daily.characterId]=oldExposure.copy(wetness=wetness,exposureSeconds=oldExposure.exposureSeconds+deltaSeconds)
        val events=mutableListOf<String>()
        if(precipitation>0f)events+="PRECIPITATION_EXPOSURE"
        if(wetness>=70f&&oldExposure.wetness<70f)events+="CLOTHING_SOAKED"
        if(bodyTemp<35f&&daily.bodyTemperatureC>=35f)events+="HYPOTHERMIA"
        if(bodyTemp>39f&&daily.bodyTemperatureC<=39f)events+="HYPERTHERMIA"
        if(thermalDamage>0f)events+="WEATHER_HEALTH_DAMAGE"
        if(p.visibility<0.5f&&current.intensity>0.2f)events+="LOW_VISIBILITY"
        return WeatherCharacterUpdate(current,healthUpdate.dailyNeeds,healthUpdate.health.state,weatherMultiplier,ambient,events+healthUpdate.health.events.map{it.type})
    }
    fun movementVisibilityMultiplier()=(1f-(1f-current.profile.visibility)*current.intensity).coerceIn(0.1f,1f)
    fun snapshot()=WeatherSurvivalSnapshot(current,exposures.values.toList())

    companion object {
        fun defaultIntensity(kind:WeatherKind)=when(kind){WeatherKind.CLEAR->0f;WeatherKind.CLOUDY->0.45f;WeatherKind.FOG->0.65f;WeatherKind.RAIN->0.55f;WeatherKind.HEAVY_RAIN->0.9f;WeatherKind.THUNDERSTORM->1f;WeatherKind.SNOW->0.65f;WeatherKind.BLIZZARD->1f;WeatherKind.HEATWAVE->0.8f}
        fun defaultDuration(kind:WeatherKind)=when(kind){WeatherKind.THUNDERSTORM,WeatherKind.BLIZZARD->900f;WeatherKind.CLEAR->2400f;else->1800f}
        fun profileFor(kind:WeatherKind,intensity:Float):WeatherProfile {
            val base=when(kind){
                WeatherKind.CLEAR->WeatherProfile()
                WeatherKind.CLOUDY->WeatherProfile(ambientTemperatureOffsetC=-1f,visibility=0.95f,humidity=0.55f)
                WeatherKind.FOG->WeatherProfile(ambientTemperatureOffsetC=-2f,windSpeed=1f,visibility=0.22f,humidity=0.95f,movementMultiplier=0.92f)
                WeatherKind.RAIN->WeatherProfile(precipitationPerHour=3f,ambientTemperatureOffsetC=-3f,windSpeed=5f,visibility=0.78f,humidity=0.9f,wetnessPerHour=30f,movementMultiplier=0.9f)
                WeatherKind.HEAVY_RAIN->WeatherProfile(precipitationPerHour=12f,ambientTemperatureOffsetC=-5f,windSpeed=12f,visibility=0.55f,humidity=1f,wetnessPerHour=75f,movementMultiplier=0.78f)
                WeatherKind.THUNDERSTORM->WeatherProfile(precipitationPerHour=20f,ambientTemperatureOffsetC=-6f,windSpeed=22f,visibility=0.35f,humidity=1f,wetnessPerHour=100f,movementMultiplier=0.65f)
                WeatherKind.SNOW->WeatherProfile(precipitationPerHour=2f,ambientTemperatureOffsetC=-12f,windSpeed=7f,visibility=0.7f,humidity=0.8f,wetnessPerHour=18f,movementMultiplier=0.82f)
                WeatherKind.BLIZZARD->WeatherProfile(precipitationPerHour=8f,ambientTemperatureOffsetC=-22f,windSpeed=35f,visibility=0.12f,humidity=0.95f,wetnessPerHour=45f,movementMultiplier=0.48f)
                WeatherKind.HEATWAVE->WeatherProfile(ambientTemperatureOffsetC=14f,windSpeed=2f,visibility=0.9f,humidity=0.25f,movementMultiplier=0.9f)
            }
            return base
        }
    }
}
