package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test
import java.nio.file.Files

class WeaponSystemTest {
    private fun targetScene(): Pair<GameObjectScene, GameObject> {
        val scene = GameObjectScene()
        val shooter = scene.create(GameObjectType.CHARACTER, "Shooter")
        val target = scene.create(GameObjectType.CHARACTER, "Target")
        target.transform = ObjectTransform(Float3(0f, 0f, 10f))
        return scene to shooter
    }

    @Test fun hitscanConsumesAmmoAndAppliesDamageThroughSceneGeometry() {
        val (scene, shooter) = targetScene()
        val target = scene.all().first { it.name == "Target" }
        var state = WeaponSystem.registerHealth(WeaponBattleState(), target.id, maximum = 100f, armor = 0f)
        state = WeaponSystem.equip(state, "rifle-1", shooter.id, WeaponCatalog.find("rifle")!!)
        val result = WeaponSystem.fire(scene, state, "rifle-1", Float3(0f, 0f, 1f))
        assertEquals(29, result.state.weapons.getValue("rifle-1").magazineAmmo)
        assertTrue(result.state.health.getValue(target.id).current < 100f)
        assertTrue(result.events.any { it.type == WeaponEventType.FIRED })
        assertTrue(result.events.any { it.type == WeaponEventType.HIT })
    }

    @Test fun explicitAimDirectionControlsHitscanTrajectory() {
        val (scene, shooter) = targetScene()
        val target = scene.all().first { it.name == "Target" }
        target.transform = ObjectTransform(Float3(10f, 0f, 0f))
        val state = WeaponSystem.registerHealth(WeaponBattleState(), target.id)
        val equipped = WeaponSystem.equip(state, "sidearm-aim", shooter.id, WeaponCatalog.find("sidearm")!!)
        val result = WeaponSystem.fire(scene, equipped, "sidearm-aim", Float3(1f, 0f, 0f))
        assertTrue(result.state.health.getValue(target.id).current < 100f)
    }

    @Test fun reloadCompletesAndRespectsReserveAmmo() {
        val (scene, shooter) = targetScene()
        var state = WeaponSystem.equip(WeaponBattleState(), "sidearm-1", shooter.id, WeaponCatalog.find("sidearm")!!, reserveAmmo = 5)
        state = state.copy(weapons = state.weapons + ("sidearm-1" to state.weapons.getValue("sidearm-1").copy(magazineAmmo = 2)))
        val started = WeaponSystem.reload(state, "sidearm-1")
        var operation = WeaponOperation(started.state)
        repeat(5) { operation = WeaponSystem.advance(scene, operation.state, 0.25f) }
        val weapon = operation.state.weapons.getValue("sidearm-1")
        assertEquals(7, weapon.magazineAmmo)
        assertEquals(0, weapon.reserveAmmo)
        assertTrue(operation.events.any { it.type == WeaponEventType.RELOADED })
    }

    @Test fun projectileTravelsAndDamagesTargetOnImpact() {
        val (scene, shooter) = targetScene()
        val target = scene.all().first { it.name == "Target" }
        var state = WeaponSystem.registerHealth(WeaponBattleState(), target.id)
        val launcher = WeaponDefinition(
            id = "test-projectile", displayName = "Test projectile", weaponClass = WeaponClass.SPECIAL,
            damage = 50f, maximumRange = 100f, shotsPerSecond = 1f, magazineCapacity = 2,
            reserveCapacity = 4, reloadSeconds = 1f, damageType = WeaponDamageType.ENERGY,
            projectileSpeed = 30f, projectileLifetime = 3f
        )
        state = WeaponSystem.equip(state, "projectile-1", shooter.id, launcher)
        val fired = WeaponSystem.fire(scene, state, "projectile-1", Float3(0f, 0f, 1f))
        assertEquals(1, fired.state.projectiles.size)
        val first = WeaponSystem.advance(scene, fired.state, 0.25f)
        assertEquals(1, first.state.projectiles.size)
        val advanced = WeaponSystem.advance(scene, first.state, 0.1f)
        assertTrue(advanced.state.projectiles.isEmpty())
        assertTrue(advanced.state.health.getValue(target.id).current < 100f)
    }


    @Test fun zeroSpreadKeepsEveryPelletOnTheAimAxis() {
        val directions = WeaponSystem.calculateShotDirections(Float3(0f, 0f, 4f), 0f, 8, 123L)
        assertEquals(8, directions.size)
        directions.forEach {
            assertEquals(0f, it.x, 0.000001f)
            assertEquals(0f, it.y, 0.000001f)
            assertEquals(1f, it.z, 0.000001f)
        }
    }

    @Test fun spreadIsDeterministicForReplayButVariesAcrossSeedsAndPellets() {
        val first = WeaponSystem.calculateShotDirections(Float3(0f, 0f, 1f), 7f, 12, 100L)
        val replay = WeaponSystem.calculateShotDirections(Float3(0f, 0f, 1f), 7f, 12, 100L)
        val nextShot = WeaponSystem.calculateShotDirections(Float3(0f, 0f, 1f), 7f, 12, 101L)
        assertEquals(first, replay)
        assertNotEquals(first, nextShot)
        assertTrue(first.distinct().size > 1)
        first.forEach { direction ->
            val cosine = direction.z.coerceIn(-1f, 1f)
            val angleDegrees = Math.toDegrees(kotlin.math.acos(cosine).toDouble())
            assertTrue("Pellet escaped configured spread cone: $angleDegrees", angleDegrees <= 7.001)
            assertEquals(1f, kotlin.math.sqrt(direction.x * direction.x + direction.y * direction.y + direction.z * direction.z), 0.0001f)
        }
    }

    @Test fun shotgunUsesSeparateSpreadDirectionsForItsPellets() {
        val (scene, shooter) = targetScene()
        val target = scene.all().first { it.name == "Target" }
        target.transform = ObjectTransform(Float3(0.6f, 0f, 10f))
        val shotgun = WeaponCatalog.find("shotgun")!!.copy(pelletCount = 64)
        val state = WeaponSystem.equip(WeaponBattleState(), "shotgun-spread", shooter.id, shotgun)
        val fired = WeaponSystem.fire(scene, state, "shotgun-spread", Float3(0f, 0f, 1f))
        assertEquals(7, fired.state.weapons.getValue("shotgun-spread").magazineAmmo)
        assertTrue(fired.events.any { it.type == WeaponEventType.FIRED })
        assertTrue(fired.events.any { it.type == WeaponEventType.HIT })
    }

    @Test fun weaponBattleStatePersistsAcrossJsonSaveAndLoad() {
        val (_, shooter) = targetScene()
        val state = WeaponSystem.equip(WeaponBattleState(), "rifle-1", shooter.id, WeaponCatalog.find("rifle")!!)
        val triggered = WeaponSystem.setTrigger(state, "rifle-1", true, Float3(0f, 0f, 1f))
        val directory = Files.createTempDirectory("weapon-state").toFile()
        val file = java.io.File(directory, "battle.json")
        try {
            WeaponSystem.save(triggered, file)
            assertEquals(triggered, WeaponSystem.load(file))
        } finally { directory.deleteRecursively() }
    }

    @Test fun invalidAimAndImpossibleWeaponTuningAreRejected() {
        val (scene, shooter) = targetScene()
        val state = WeaponSystem.equip(WeaponBattleState(), "sidearm-1", shooter.id, WeaponCatalog.find("sidearm")!!)
        assertThrows(IllegalArgumentException::class.java) {
            WeaponSystem.fire(scene, state, "sidearm-1", Float3())
        }
        assertThrows(IllegalArgumentException::class.java) {
            WeaponCatalog.find("sidearm")!!.copy(damage = Float.NaN)
        }
    }

    @Test fun impactPointsResolveToDistinctAnatomicalRegions() {
        val (scene, _) = targetScene()
        val target = scene.all().first { it.name == "Target" }
        assertEquals(BodyRegion.HEAD, WeaponSystem.resolveBodyRegion(target, Float3(0f, 0.78f, 10f)))
        assertEquals(BodyRegion.TORSO, WeaponSystem.resolveBodyRegion(target, Float3(0f, 0f, 10f)))
        assertEquals(BodyRegion.PELVIS, WeaponSystem.resolveBodyRegion(target, Float3(0f, -0.25f, 10f)))
        assertEquals(BodyRegion.LEFT_LEG, WeaponSystem.resolveBodyRegion(target, Float3(-0.1f, -0.7f, 10f)))
        assertEquals(BodyRegion.RIGHT_ARM, WeaponSystem.resolveBodyRegion(target, Float3(0.3f, 0.1f, 10f)))
    }

    @Test fun hitscanStoresRegionalDamageAndReportsTheHitRegion() {
        val (scene, shooter) = targetScene()
        val target = scene.all().first { it.name == "Target" }
        val state = WeaponSystem.registerHealth(WeaponBattleState(), target.id)
        val equipped = WeaponSystem.equip(state, "regional-rifle", shooter.id, WeaponCatalog.find("rifle")!!)
        val result = WeaponSystem.fire(scene, equipped, "regional-rifle", Float3(0f, 0.08f, 1f))
        val hit = result.events.first { it.type == WeaponEventType.HIT }
        assertEquals(BodyRegion.HEAD, hit.bodyRegion)
        val health = result.state.health.getValue(target.id)
        assertTrue(health.current < 100f)
        assertTrue(health.regionHealth.getValue(BodyRegion.HEAD) < 100f)
        assertEquals(100f, health.regionHealth.getValue(BodyRegion.TORSO), 0.0001f)
    }
}
