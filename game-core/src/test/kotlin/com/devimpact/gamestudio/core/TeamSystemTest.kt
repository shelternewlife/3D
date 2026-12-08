package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class TeamSystemTest {
    @Test fun teamsCanBeCreatedAssignedAndMembersCanLeave() {
        val scene = GameObjectScene()
        val alpha = scene.create(GameObjectType.CUBE, "Alpha unit")
        val bravo = scene.create(GameObjectType.CUBE, "Bravo unit")
        val teams = TeamSystem()
        teams.createTeam("alpha", "Alpha")
        teams.createTeam("bravo", "Bravo")
        teams.assign(scene, alpha.id, "alpha")
        teams.assign(scene, bravo.id, "bravo")
        assertEquals("alpha", teams.teamOf(alpha.id)!!.id)
        assertEquals(listOf(alpha.id), teams.members(scene, "alpha").map { it.id })
        assertTrue(teams.leave(alpha.id))
        assertNull(teams.teamOf(alpha.id))
        assertFalse(teams.leave(alpha.id))
    }

    @Test fun diplomacyIsSymmetricAndUnknownTeamsAreNeutral() {
        val scene = GameObjectScene()
        val a = scene.create(GameObjectType.CUBE, "A")
        val b = scene.create(GameObjectType.CUBE, "B")
        val c = scene.create(GameObjectType.CUBE, "C")
        val teams = TeamSystem()
        teams.createTeam("a", "A")
        teams.createTeam("b", "B")
        teams.assign(scene, a.id, "a")
        teams.assign(scene, b.id, "b")
        assertEquals(TeamRelation.NEUTRAL, teams.relation(a.id, b.id))
        teams.setRelation("a", "b", TeamRelation.HOSTILE)
        assertTrue(teams.areHostile(a.id, b.id))
        assertTrue(teams.areHostile(b.id, a.id))
        assertEquals(TeamRelation.NEUTRAL, teams.relation(a.id, c.id))
        teams.setRelation("a", "b", TeamRelation.ALLIED)
        assertTrue(teams.areAllied(a.id, b.id))
    }

    @Test fun targetSelectionOnlyReturnsLiveRegisteredEnemiesInRange() {
        val scene = GameObjectScene()
        val observer = scene.create(GameObjectType.CUBE, "Observer")
        val nearEnemy = scene.create(GameObjectType.CUBE, "Near enemy")
        nearEnemy.transform = nearEnemy.transform.copy(position = Float3(0f, 0f, 10f))
        val farEnemy = scene.create(GameObjectType.CUBE, "Far enemy")
        farEnemy.transform = farEnemy.transform.copy(position = Float3(0f, 0f, 100f))
        val ally = scene.create(GameObjectType.CUBE, "Ally")
        ally.transform = ally.transform.copy(position = Float3(0f, 0f, 5f))
        val deadEnemy = scene.create(GameObjectType.CUBE, "Dead enemy")
        val teams = TeamSystem()
        teams.createTeam("blue", "Blue")
        teams.createTeam("red", "Red")
        teams.assign(scene, observer.id, "blue")
        listOf(nearEnemy, farEnemy, deadEnemy).forEach { teams.assign(scene, it.id, "red") }
        teams.assign(scene, ally.id, "blue")
        teams.setRelation("blue", "red", TeamRelation.HOSTILE)
        val health = mapOf(
            nearEnemy.id to WeaponHealth(100f, 100f),
            farEnemy.id to WeaponHealth(100f, 100f),
            deadEnemy.id to WeaponHealth(100f, 0f, eliminated = true),
            ally.id to WeaponHealth(100f, 100f)
        )
        val targets = teams.selectTargets(scene, observer.id, health, maximumRange = 50f)
        assertEquals(listOf(nearEnemy.id), targets.map { it.objectId })
    }

    @Test fun diplomacyAndMembershipSurviveSnapshotRestore() {
        val scene = GameObjectScene()
        val a = scene.create(GameObjectType.CUBE, "A")
        val b = scene.create(GameObjectType.CUBE, "B")
        val original = TeamSystem()
        original.createTeam("red", "Red")
        original.createTeam("blue", "Blue")
        original.assign(scene, a.id, "red")
        original.assign(scene, b.id, "blue")
        original.setRelation("red", "blue", TeamRelation.HOSTILE)
        val restored = TeamSystem(original.snapshot())
        assertEquals(TeamRelation.HOSTILE, restored.relation(a.id, b.id))
        assertEquals("red", restored.teamOf(a.id)!!.id)
    }

    @Test fun vehicleCombatAIUsesFactionHostilityToPopulateItsTargetAllowList() {
        val scene = GameObjectScene()
        val built = scene.createVehicle(VehicleKind.MILITARY_JEEP)
        val root = scene.find(built.rootId)!!
        val friendly = scene.create(GameObjectType.SPHERE, "Friendly")
        friendly.transform = ObjectTransform(Float3(0f, root.transform.position.y + 1.35f, 8f))
        friendly.collider = ColliderComponent(ColliderShape.SPHERE, radius = 1f, height = 2f)
        val enemy = scene.create(GameObjectType.SPHERE, "Enemy")
        enemy.transform = ObjectTransform(Float3(0f, root.transform.position.y + 1.35f, 18f))
        enemy.collider = ColliderComponent(ColliderShape.SPHERE, radius = 1f, height = 2f)
        VehicleWeaponSystem.registerTarget(scene, built.rootId, friendly.id)
        VehicleWeaponSystem.registerTarget(scene, built.rootId, enemy.id)
        VehicleWeaponSystem.configureCombatAI(scene, built.rootId, VehicleCombatAIComponent(enabled = true))
        val teams = TeamSystem()
        teams.createTeam("blue", "Blue")
        teams.createTeam("red", "Red")
        teams.assign(scene, built.rootId, "blue")
        teams.assign(scene, friendly.id, "blue")
        teams.assign(scene, enemy.id, "red")
        teams.setRelation("blue", "red", TeamRelation.HOSTILE)
        teams.updateVehicleCombatAI(scene, built.rootId, 0.05f)
        val updated = scene.find(built.rootId)!!.vehicle!!
        assertEquals(listOf(enemy.id), updated.combatAI!!.hostileTargetIds)
        assertTrue(updated.weaponLoadout!!.battleState.health.getValue(enemy.id).current < 100f)
        assertEquals(100f, updated.weaponLoadout!!.battleState.health.getValue(friendly.id).current)
    }
}
