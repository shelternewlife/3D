package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable

@Serializable enum class ClimateSeason { SPRING, SUMMER, AUTUMN, WINTER }
@Serializable data class ClimateCalendarState(
    val year:Int=1,
    val dayOfYear:Int=172,
    val secondsIntoDay:Float=0f
) {
    init { require(year>=1&&dayOfYear in 1..360&&secondsIntoDay.isFinite()&&secondsIntoDay>=0f) }
}
@Serializable data class SeasonalClimateSnapshot(
    val calendar:ClimateCalendarState=ClimateCalendarState(),
    val weather:WeatherSurvivalSnapshot=WeatherSurvivalSnapshot()
)
data class ClimateAdvanceResult(
    val calendar:ClimateCalendarState,
    val season:ClimateSeason,
    val weather:WeatherState,
    val lighting:EnvironmentLightingSnapshot,
    val seasonChanged:Boolean,
    val weatherChanged:Boolean
)

/**
 * Shared world calendar: 360-day year, four 90-day seasons.
 * Advances the real world clock, seasonal solar declination and renderer atmosphere,
 * while forwarding weather transitions to the existing survival/weather simulation.
 */
class SeasonalClimateSystem(
    private val world:EnvironmentWorldRuntime,
    initial:SeasonalClimateSnapshot=SeasonalClimateSnapshot(),
    private val weatherSystem:WeatherSurvivalSystem=WeatherSurvivalSystem(initial.weather)
) {
    private var calendar=initial.calendar
    private var activeSeason=seasonFor(calendar.dayOfYear)

    init {
        require(calendar.secondsIntoDay < world.settings.dayLengthSeconds)
        world.setSeasonalDayOfYear(solarDayOfYear(calendar.dayOfYear))
        applyAtmosphere()
    }

    fun calendar()=calendar
    fun season()=activeSeason
    fun weather()=weatherSystem.state()
    fun weatherSystem()=weatherSystem

    fun setCalendar(year:Int,dayOfYear:Int,secondsIntoDay:Float=0f):ClimateAdvanceResult {
        require(year>=1&&dayOfYear in 1..360&&secondsIntoDay.isFinite()&&secondsIntoDay>=0f&&secondsIntoDay<world.settings.dayLengthSeconds)
        calendar=ClimateCalendarState(year,dayOfYear,secondsIntoDay)
        val next=seasonFor(dayOfYear)
        activeSeason=next
        world.setSeasonalDayOfYear(solarDayOfYear(dayOfYear))
        applyAtmosphere()
        return result(false,false)
    }

    fun advance(deltaSeconds:Float):ClimateAdvanceResult {
        require(deltaSeconds.isFinite()&&deltaSeconds in 0f..86400f)
        val oldSeason=activeSeason
        var remaining=deltaSeconds
        var weatherChanged=false
        while(remaining>0f) {
            val step=minOf(remaining,10f)
            val weatherResult=weatherSystem.advance(step)
            weatherChanged=weatherChanged||weatherResult.changed
            val dayLength=world.settings.dayLengthSeconds
            var daySeconds=calendar.secondsIntoDay+step
            var day=calendar.dayOfYear
            var year=calendar.year
            while(daySeconds>=dayLength) {
                daySeconds-=dayLength
                day++
                if(day>360){day=1;year++}
            }
            calendar=ClimateCalendarState(year,day,daySeconds)
            world.advance(step)
            val nextSeason=seasonFor(day)
            if(nextSeason!=activeSeason)activeSeason=nextSeason
            world.setSeasonalDayOfYear(solarDayOfYear(day))
            remaining-=step
        }
        applyAtmosphere()
        return result(oldSeason!=activeSeason,weatherChanged)
    }

    fun updateCharacter(
        scene:GameObjectScene,daily:DailyNeedsState,health:CharacterHealthState,deltaSeconds:Float,
        shelterProtection:Float=0f,clothingInsulation:Float=0.35f,activityLevel:Float=0f
    ):WeatherCharacterUpdate = weatherSystem.updateCharacter(
        scene,world,daily,health,deltaSeconds,shelterProtection,clothingInsulation,activityLevel,
        seasonalTemperatureOffsetC(activeSeason)
    )

    fun snapshot()=SeasonalClimateSnapshot(calendar,weatherSystem.snapshot())

    private fun applyAtmosphere() {
        val w=weatherSystem.state()
        val seasonalCloud=when(activeSeason){ClimateSeason.SPRING->0.38f;ClimateSeason.SUMMER->0.18f;ClimateSeason.AUTUMN->0.48f;ClimateSeason.WINTER->0.62f}
        val weatherCloud=when(w.kind){
            WeatherKind.CLEAR->0f;WeatherKind.CLOUDY->0.55f;WeatherKind.FOG->0.35f
            WeatherKind.RAIN->0.72f;WeatherKind.HEAVY_RAIN->0.9f;WeatherKind.THUNDERSTORM->1f
            WeatherKind.SNOW->0.82f;WeatherKind.BLIZZARD->1f;WeatherKind.HEATWAVE->0.12f
        }*w.intensity
        val clouds=(seasonalCloud+weatherCloud*(1f-seasonalCloud)).coerceIn(0f,1f)
        val fog=(1f-w.profile.visibility)*0.08f*w.intensity
        val wind=(world.settings.windSpeed*(1f-w.intensity)+w.profile.windSpeed*w.intensity).coerceIn(0f,100f)
        world.setAtmosphere(clouds,fog,wind,world.settings.windDirectionDegrees)
    }

    private fun result(seasonChanged:Boolean,weatherChanged:Boolean)=ClimateAdvanceResult(
        calendar,activeSeason,weatherSystem.state(),world.lighting(),seasonChanged,weatherChanged
    )

    companion object {
        fun seasonFor(dayOfYear:Int):ClimateSeason {
            require(dayOfYear in 1..360)
            return when(dayOfYear){in 1..90->ClimateSeason.SPRING;in 91..180->ClimateSeason.SUMMER;in 181..270->ClimateSeason.AUTUMN;else->ClimateSeason.WINTER}
        }
        fun seasonalTemperatureOffsetC(season:ClimateSeason)=when(season){
            ClimateSeason.SPRING->7f;ClimateSeason.SUMMER->15f;ClimateSeason.AUTUMN->4f;ClimateSeason.WINTER->-12f
        }
        private fun solarDayOfYear(day:Int)=((day-1)*365/360+1).coerceIn(1,365)
    }
}
