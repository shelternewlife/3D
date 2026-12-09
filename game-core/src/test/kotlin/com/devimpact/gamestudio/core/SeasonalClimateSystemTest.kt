package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class SeasonalClimateSystemTest {
    @Test fun calendarAdvancesDayNightAndChangesSeasonAtBoundaries() {
        val world=EnvironmentWorldRuntime(EnvironmentWorldSettings(dayLengthSeconds=100f,dayOfYear=89))
        val climate=SeasonalClimateSystem(world)
        climate.setCalendar(2,90,90f)
        val before=world.lighting().sunDirection
        val springEnd=climate.advance(20f)
        assertEquals(ClimateSeason.SUMMER,springEnd.season)
        assertEquals(2,springEnd.calendar.year)
        assertEquals(91,springEnd.calendar.dayOfYear)
        assertNotEquals(before,springEnd.lighting.sunDirection)
    }

    @Test fun winterAndSummerChangeSolarDeclinationAndSeasonalTemperature() {
        val world=EnvironmentWorldRuntime(EnvironmentWorldSettings(dayLengthSeconds=100f))
        val climate=SeasonalClimateSystem(world)
        climate.setCalendar(1,180)
        val summerSun=world.lighting().sunDirection
        climate.setCalendar(1,270)
        val autumnSun=world.lighting().sunDirection
        assertNotEquals(summerSun,autumnSun)
        assertTrue(SeasonalClimateSystem.seasonalTemperatureOffsetC(ClimateSeason.SUMMER)>
            SeasonalClimateSystem.seasonalTemperatureOffsetC(ClimateSeason.WINTER))
    }

    @Test fun weatherChangesActualSkyAtmosphereAndCalendarSnapshotRestores() {
        val world=EnvironmentWorldRuntime(EnvironmentWorldSettings(dayLengthSeconds=100f))
        val weather=WeatherSurvivalSystem()
        val climate=SeasonalClimateSystem(world,weatherSystem=weather)
        weather.setWeather(WeatherKind.THUNDERSTORM,1f,500f)
        val result=climate.advance(5f)
        assertTrue(world.settings.cloudCoverage>0.9f)
        assertTrue(world.settings.fogDensity>0f)
        assertTrue(world.settings.windSpeed>3f)
        val restored=SeasonalClimateSystem(EnvironmentWorldRuntime(world.settings),climate.snapshot())
        assertEquals(climate.snapshot(),restored.snapshot())
    }

    @Test fun seasonalTemperatureIsAppliedToCharacterExposure() {
        val scene=GameObjectScene()
        val character=scene.create(GameObjectType.CHARACTER,"Player")
        val world=EnvironmentWorldRuntime(EnvironmentWorldSettings(dayLengthSeconds=100f))
        val climate=SeasonalClimateSystem(world)
        climate.setCalendar(1,270)
        val daily=DailyNeedsState(character.id,bodyTemperatureC=36f)
        val update=climate.updateCharacter(scene,daily,HealthInjuryDiseaseSystem.create(character.id),600f)
        assertTrue(update.ambientTemperatureC<30f)
    }
}
