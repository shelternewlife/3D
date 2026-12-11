package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class DefenseTurretSystemTest {
    private fun fixture(kind: DefenseTurretKind = DefenseTurretKind.LIGHT): Triple<GameObjectScene, TeamSystem, DefenseTurretRuntime> {
        val scene = GameObjectScene()
        val teams = TeamSystem()
        teams.createTeam("defenders", "Defenders")
        teams.createTeam("raiders", "Raiders")
        teams.setRelation("defenders", "raiders", TeamRelation.HOSTILE)
        val runtime = DefenseTurretSystem.install(scene, teams, DefenseTurretConfig(
            id = "turret-1", teamId = "defenders", kind = kind,
            position = Float3(0f, 0f, 0f), maximumRange = 150f
        ))
        return Triple(scene, teams, runtime)
    }

    @Test fun createsActualTurretGeometryAndWeapon() {
        val (scene, _, runtime) = fixture()
        val turret = runtime.turret
        assertNotNull(scene.find(turret.rootObjectId))
        assertNotNull(scene.find(turret.pivotObjectId))
        assertNotNull(scene.find(turret.barrelObjectId)?.mesh)
        assertNotNull(scene.find(turret.barrelObjectId)?.collider)
        assertTrue(runtime.weapons.weapons.containsKey(turret.weaponId))
        assertEquals(turret.maximumHealth, turret.health, 0.001f)
    }

    @Test fun turretTracksAndFiresAtRegisteredHostileTarget() {
        val (scene, teams, installed) = fixture()
        val target = scene.create(GameObjectType.CUBE, "hostile-target")
        target.transform = ObjectTransform(position = Float3(0f, 1.3f, 24f))
        target.collider = ColliderComponent(ColliderShape.BOX, radius = 0.5f, height = 1f)
        teams.assign(scene, target.id, "raiders")
        var runtime = DefenseTurretSystem.registerTarget(scene, installed, target.id, maximumHealth = 500f)

        var fired = false
        repeat(20) {
            val update = DefenseTurretSystem.update(scene, teams, runtime, 0.1f)
            runtime = update.runtime
            fired = fired || update.events.any { event -> event.type == WeaponEventType.FIRED }
        }
        assertTrue("Turret should acquire and fire at the hostile target.", fired)
        assertTrue(runtime.weapons.weapons[runtime.turret.weaponId]!!.magazineAmmo < 60)
        assertEquals(target.id, runtime.turret.currentTargetId)
    }

    @Test fun turretIgnoresNeutralAndAlliedTargets() {
        val (scene, teams, installed) = fixture()
        val neutral = scene.create(GameObjectType.CUBE, "neutral-target")
        neutral.transform = ObjectTransform(position = Float3(0f, 1.3f, 20f))
        neutral.collider = ColliderComponent(ColliderShape.BOX, radius = 0.5f, height = 1f)
        teams.createTeam("third-party", "Third Party")
        teams.assign(scene, neutral.id, "third-party")
        var runtime = DefenseTurretSystem.registerTarget(scene, installed, neutral.id)
        val update = DefenseTurretSystem.update(scene, teams, runtime, 0.1f)
        runtime = update.runtime
        assertNull(runtime.turret.currentTargetId)
        assertEquals(DefenseTurretStatus.IDLE, runtime.turret.status)
        assertTrue(runtime.weapons.weapons[runtime.turret.weaponId]!!.magazineAmmo == 60)
    }

    @Test fun destroyedTurretStopsAndRepairReactivatesIt() {
        val (scene, _, installed) = fixture()
        val destroyed = DefenseTurretSystem.applyDamage(scene, installed, installed.turret.maximumHealth)
        assertTrue(destroyed.turret.destroyed)
        assertFalse(scene.find(installed.turret.rootObjectId)!!.active)
        val repaired = DefenseTurretSystem.repair(scene, destroyed, 300f)
        assertEquals(300f, repaired.turret.health, 0.001f)
        assertTrue(scene.find(installed.turret.rootObjectId)!!.active)
    }

    @Test fun turretRuntimeIsSerializable() {
        val (_, _, runtime) = fixture(DefenseTurretKind.ANTI_AIR)
        val json = kotlinx.serialization.json.Json.encodeToString(DefenseTurretRuntime.serializer(), runtime)
        assertEquals(runtime, kotlinx.serialization.json.Json.decodeFromString(DefenseTurretRuntime.serializer(), json))
    }
}
