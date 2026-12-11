package com.devimpact.gamestudio.core

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class LivingWorldSimulationRuntimeTest {
    @Test fun questsAdvanceAndGrantRealProgressionAndCredits() {
        val world = LivingWorldSimulationRuntime(seed = 7)
        val player = world.createCharacter("p1", "Ari", CharacterClass.SCOUT)
        assertTrue(world.acceptQuest(player.id, "field-supply"))
        assertTrue(world.advanceObjective(player.id, "collect-coins", 10))
        val saved = world.snapshot().players.single()
        assertTrue(saved.completedQuests.contains("field-supply"))
        assertFalse(saved.activeQuests.contains("field-supply"))
        assertEquals(125, saved.credits)
        assertEquals(60, saved.experience)
    }

    @Test fun lootCanBeCollectedAndEquipmentMustBeOwned() {
        val world = LivingWorldSimulationRuntime(seed = 17)
        world.createCharacter("p1", "Ari", CharacterClass.GUARDIAN)
        assertFalse(world.equip("p1", "scout-vest"))
        repeat(100) { world.grantLoot("p1") }
        val p = world.snapshot().players.single()
        assertTrue(p.inventory.values.sum() > 0)
        if ((p.inventory["scout-vest"] ?: 0) > 0) {
            assertTrue(world.equip("p1", "scout-vest"))
            assertEquals("scout-vest", world.snapshot().players.single().equipment[GearSlot.BODY])
        }
    }

    @Test fun marketTradingAndProfessionProductionChangeSharedStock() {
        val world = LivingWorldSimulationRuntime(seed = 3)
        world.createCharacter("p1", "Ari", CharacterClass.ENGINEER)
        world.setProfession("p1", Profession.FARMER)
        world.startProduction("p1", "food", 10)
        repeat(4) { world.advance(0.25) }
        assertTrue(world.snapshot().market.first { it.id == "food" }.stock > 120)
        assertTrue(world.buy("p1", "food", 2))
        assertEquals(2, world.snapshot().players.single().inventory["food"])
        assertTrue(world.sell("p1", "food", 1))
        assertEquals(1, world.snapshot().players.single().inventory["food"])
        assertTrue(world.snapshot().market.first { it.id == "food" }.stock > 0)
    }

    @Test fun vehicleMovesAndConsumesFuel() {
        val world = LivingWorldSimulationRuntime()
        world.createCharacter("p1", "Ari", CharacterClass.ENGINEER)
        world.addVehicle(VehicleState("car-1", LivingWorldVehicleKind.CAR, "p1", WorldPosition(), speed = 1.0))
        assertTrue(world.setVehicleDestination("p1", "car-1", WorldPosition(50.0, 0.0, 0.0)))
        world.advance(0.25)
        val car = world.snapshot().vehicles.single()
        assertNull(car.destination)
        assertEquals(50.0, car.position.x, 0.01)
        assertTrue(car.fuel < 100.0)
    }

    @Test fun fearChaseCooperationAndBossFightHaveStateTransitions() {
        val world = LivingWorldSimulationRuntime()
        world.createCharacter("p1", "Ari", CharacterClass.GUARDIAN)
        world.createCharacter("p2", "Bo", CharacterClass.MEDIC)
        assertTrue(world.socialize("p1", "p2", 12))
        assertTrue(world.spawnThreat("p1"))
        assertTrue(world.triggerHorrorEvent("p1", 40))
        assertTrue(world.snapshot().tension >= 40)
        assertFalse(world.escapeThreat("p1"))
        world.movePlayer("p1", WorldPosition(50.0, 0.0, 50.0))
        assertTrue(world.escapeThreat("p1"))
        world.createTeamMission("raid", "Power station", 3)
        assertTrue(world.contributeToTeamMission("p1", 1))
        assertTrue(world.contributeToTeamMission("p2", 2))
        assertTrue(world.snapshot().teamMission!!.completed)
        world.spawnBoss("boss-1", "Iron Warden", 20)
        assertTrue(world.damageBoss("p1", 20))
        assertTrue(world.snapshot().boss!!.defeated)
    }

    @Test fun citizenInteractionsAndWorldStateSurviveSaveRestore() {
        val root = Files.createTempDirectory("living-world-test").toFile()
        try {
            val file = File(root, "world.json")
            val world = LivingWorldSimulationRuntime(worldId = "shared-world")
            world.createCharacter("p1", "Ari", CharacterClass.TRADER)
            assertTrue(world.interactWithCitizen("p1", "citizen-merchant"))
            world.acceptQuest("p1", "first-patrol")
            world.advance(0.25)
            world.save(file)

            val restored = LivingWorldSimulationRuntime(worldId = "shared-world")
            restored.restore(file)
            val state = restored.snapshot()
            assertEquals("Ari", state.players.single().name)
            assertEquals(1, state.players.single().activeQuests.size)
            assertEquals(3, state.citizens.size)
            assertEquals(world.snapshot().market, state.market)
            assertTrue(state.revision > 0)
        } finally { root.deleteRecursively() }
    }

    @Test fun runnerCountersDoNotAwardDuplicateFrameProgress() {
        val world = LivingWorldSimulationRuntime()
        world.createCharacter("p1", "Ari", CharacterClass.SCOUT)
        assertTrue(world.acceptQuest("p1", "first-patrol"))
        assertTrue(world.recordRunnerMetrics("p1", 100, 2))
        val afterFirst = world.snapshot().players.single().experience
        assertFalse(world.recordRunnerMetrics("p1", 100, 2))
        assertEquals(afterFirst, world.snapshot().players.single().experience)
    }

    @Test fun classesApplyMedicTraderAndEngineerMechanics() {
        val world = LivingWorldSimulationRuntime(seed = 21)
        world.connectPlayer(PlayerCharacter("medic", "Mira", CharacterClass.MEDIC, health = 40, inventory = mapOf("medkit" to 1)))
        world.connectPlayer(PlayerCharacter("target", "Ari", CharacterClass.SCOUT, health = 20))
        assertTrue(world.healPlayer("medic", "target"))
        assertEquals(80, world.snapshot().players.first { it.id == "target" }.health)
        assertEquals(0, world.snapshot().players.first { it.id == "medic" }.inventory["medkit"])
        world.connectPlayer(PlayerCharacter("self-medic", "Self", CharacterClass.MEDIC, health = 30, inventory = mapOf("medkit" to 1)))
        assertTrue(world.healPlayer("self-medic", "self-medic"))
        assertEquals(0, world.snapshot().players.first { it.id == "self-medic" }.inventory["medkit"])
        assertEquals(90, world.snapshot().players.first { it.id == "self-medic" }.health)

        world.createCharacter("trader", "Nora", CharacterClass.TRADER)
        world.createCharacter("scout", "Rafi", CharacterClass.SCOUT)
        assertTrue(world.buy("trader", "food", 2))
        assertTrue(world.buy("scout", "food", 2))
        val traderCredits = world.snapshot().players.first { it.id == "trader" }.credits
        val scoutCredits = world.snapshot().players.first { it.id == "scout" }.credits
        assertEquals(86, traderCredits)
        assertEquals(84, scoutCredits)

        world.createCharacter("engineer", "Tariq", CharacterClass.ENGINEER)
        world.setProfession("engineer", Profession.MECHANIC)
        world.setProfession("scout", Profession.BUILDER)
        val engineerOrder = world.startProduction("engineer", "food", 10)
        val scoutOrder = world.startProduction("scout", "food", 10)
        val orders = world.snapshot().production.associateBy { it.id }
        assertTrue(orders.getValue(engineerOrder).hoursRequired < orders.getValue(scoutOrder).hoursRequired)
    }

    @Test fun runnerProgressResetsCleanlyBetweenRuns() {
        val world = LivingWorldSimulationRuntime()
        world.createCharacter("p1", "Ari", CharacterClass.SCOUT)
        world.recordRunnerMetrics("p1", 100, 5)
        val firstRunXp = world.snapshot().players.single().experience
        world.recordRunnerMetrics("p1", 0, 0)
        world.recordRunnerMetrics("p1", 20, 1)
        assertTrue(world.snapshot().players.single().experience > firstRunXp)
    }

}
