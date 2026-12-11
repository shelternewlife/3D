package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class WeatherSurvivalSystemTest {
    @Test fun rainSoaksCharacterAndChangesActualMovementSpeed() {
        val scene=GameObjectScene();val c=scene.create(GameObjectType.CHARACTER,"Player")
        val world=EnvironmentWorldRuntime(EnvironmentWorldSettings(biome=EnvironmentBiome.GRASSLAND))
        val weather=WeatherSurvivalSystem();weather.setWeather(WeatherKind.HEAVY_RAIN,1f,600f)
        val daily=DailyNeedsState(c.id);val health=HealthInjuryDiseaseSystem.create(c.id)
        val update=weather.updateCharacter(scene,world,daily,health,3600f)
        assertTrue(update.dailyNeeds.wetness>50f)
        assertTrue(c.character!!.moveSpeed<5f)
        assertTrue(update.events.contains("PRECIPITATION_EXPOSURE"))
    }
    @Test fun shelterProtectsFromRainAndWind() {
        val scene=GameObjectScene();val c=scene.create(GameObjectType.CHARACTER,"Player")
        val world=EnvironmentWorldRuntime(EnvironmentWorldSettings())
        val weather=WeatherSurvivalSystem();weather.setWeather(WeatherKind.THUNDERSTORM,1f,600f)
        val daily=DailyNeedsState(c.id);val health=HealthInjuryDiseaseSystem.create(c.id)
        val exposed=weather.updateCharacter(scene,world,daily,health,1800f,shelterProtection=0f)
        val shelteredSystem=WeatherSurvivalSystem();shelteredSystem.setWeather(WeatherKind.THUNDERSTORM,1f,600f)
        val sheltered=shelteredSystem.updateCharacter(scene,world,daily,health,1800f,shelterProtection=1f)
        assertTrue(exposed.dailyNeeds.wetness>sheltered.dailyNeeds.wetness)
        assertTrue(exposed.movementSpeedMultiplier<sheltered.movementSpeedMultiplier)
    }
    @Test fun blizzardCausesColdExposureAndVisibilityPenalty() {
        val scene=GameObjectScene();val c=scene.create(GameObjectType.CHARACTER,"Player")
        val world=EnvironmentWorldRuntime(EnvironmentWorldSettings(biome=EnvironmentBiome.MOUNTAIN))
        val weather=WeatherSurvivalSystem();weather.setWeather(WeatherKind.BLIZZARD,1f,1200f)
        var daily=DailyNeedsState(c.id,bodyTemperatureC=30f)
        val health=HealthInjuryDiseaseSystem.create(c.id)
        val update=weather.updateCharacter(scene,world,daily,health,7200f,clothingInsulation=0f)
        assertTrue(update.dailyNeeds.bodyTemperatureC<35f)
        assertTrue(update.health.health<100f)
        assertTrue(weather.movementVisibilityMultiplier()<0.2f)
    }
    @Test fun heatwaveIncreasesThermalStress() {
        val scene=GameObjectScene();val c=scene.create(GameObjectType.CHARACTER,"Player")
        val world=EnvironmentWorldRuntime(EnvironmentWorldSettings(biome=EnvironmentBiome.DESERT))
        val weather=WeatherSurvivalSystem();weather.setWeather(WeatherKind.HEATWAVE,1f,1200f)
        val update=weather.updateCharacter(scene,world,DailyNeedsState(c.id,bodyTemperatureC=39.5f),
            HealthInjuryDiseaseSystem.create(c.id),3600f,shelterProtection=0f,clothingInsulation=0f)
        assertTrue(update.health.health<100f)
        assertTrue(update.events.contains("WEATHER_HEALTH_DAMAGE"))
    }
    @Test fun weatherCycleAdvancesAndSnapshotRestores() {
        val weather=WeatherSurvivalSystem(cycle=listOf(WeatherKind.CLEAR,WeatherKind.RAIN,WeatherKind.FOG))
        weather.setWeather(WeatherKind.CLEAR,0f,10f);val result=weather.advance(11f)
        assertEquals(WeatherKind.RAIN,result.state.kind)
        val restored=WeatherSurvivalSystem(weather.snapshot())
        assertEquals(weather.snapshot(),restored.snapshot())
    }
}
