package com.devimpact.gamestudio.core

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class SurvivalManagementPuzzleRuntimeTest {
    @Test fun shelterCapacityAndProtectionAreEnforced() {
        val runtime = SurvivalManagementPuzzleRuntime()
        assertTrue(runtime.enterShelter("p1", "old-bunker"))
        assertFalse(runtime.enterShelter("p1", "old-bunker"))
        assertTrue(runtime.leaveShelter("p1"))
        assertTrue(runtime.buildShelter("field", "Field shelter", 1, 70, 20))
        assertTrue(runtime.enterShelter("p2", "field"))
        assertFalse(runtime.enterShelter("p3", "field"))
        assertEquals(30, runtime.snapshot().resources.materials)
    }

    @Test fun shelterOccupantsConsumeShelterStoresBeforeGlobalResources() {
        val runtime = SurvivalManagementPuzzleRuntime()
        assertTrue(runtime.enterShelter("p1", "old-bunker"))
        runtime.advance(1.0)
        val shelter = runtime.snapshot().shelters.single()
        assertEquals(39, shelter.supplies.food)
        assertEquals(38, shelter.supplies.water)
        assertEquals(40, runtime.snapshot().resources.food)
        assertEquals(40, runtime.snapshot().resources.water)
    }

    @Test fun hazardsCreateEmergenciesAndSuccessfulResponseRemovesRisk() {
        val runtime = SurvivalManagementPuzzleRuntime()
        assertTrue(runtime.triggerRisk("fire-1", SurvivalRiskKind.FIRE, 75))
        val emergency = runtime.snapshot().emergencies.single()
        assertEquals(EmergencyStatus.ACTIVE, emergency.status)
        assertFalse(runtime.respondToEmergency(emergency.id, "responder", 0))
        assertTrue(runtime.respondToEmergency(emergency.id, "responder", 3))
        assertEquals(EmergencyStatus.RESOLVED, runtime.snapshot().emergencies.single().status)
        assertFalse(runtime.snapshot().risks.single().active)
    }

    @Test fun shelterProtectionReducesActualHazardExposureDamage() {
        val exposed = SurvivalManagementPuzzleRuntime()
        exposed.triggerRisk("flood", SurvivalRiskKind.FLOOD, 60, WorldPosition(), 20.0)
        assertEquals(94, exposed.applyRiskExposure("p1", WorldPosition()))

        val sheltered = SurvivalManagementPuzzleRuntime()
        sheltered.buildShelter("field", "Field", 2, 85, 10)
        sheltered.enterShelter("p1", "field")
        sheltered.triggerRisk("flood", SurvivalRiskKind.FLOOD, 60, WorldPosition(), 20.0)
        assertEquals(99, sheltered.applyRiskExposure("p1", WorldPosition()))
    }

    @Test fun hazardExposureCanBeAppliedToTheActualPlayerHealth() {
        val world = LivingWorldSimulationRuntime()
        world.createCharacter("p1", "Ari", CharacterClass.SCOUT)
        val survival = SurvivalManagementPuzzleRuntime()
        survival.triggerRisk("fire", SurvivalRiskKind.FIRE, 60, WorldPosition(), 20.0)
        val before = survival.snapshot().survivalHealth["p1"] ?: 100
        val after = survival.applyRiskExposure("p1", WorldPosition())
        assertTrue(world.damagePlayer("p1", before - after))
        assertEquals(94, world.snapshot().players.single().health)
    }

    @Test fun emergencyDeadlineCanFailWithoutResponse() {
        val runtime = SurvivalManagementPuzzleRuntime()
        runtime.triggerRisk("toxic-1", SurvivalRiskKind.TOXIC_FOG, 100)
        runtime.advance(2.0)
        assertEquals(EmergencyStatus.FAILED, runtime.snapshot().emergencies.single().status)
    }

    @Test fun institutionsBuildFacilitiesHireStaffAndTrackBudgetFlows() {
        val runtime = SurvivalManagementPuzzleRuntime()
        assertTrue(runtime.createInstitution("org", "Civic Works", 10000))
        assertTrue(runtime.buildFacility("org", FacilityState("clinic", "Clinic", FacilityKind.CLINIC, revenuePerHour = 35), 2500))
        runtime.advance(1.0)
        assertEquals(7500L, runtime.snapshot().institutions.single().budget)
        assertTrue(runtime.hireEmployee("org", EmployeeState("medic", "Mira", EmployeeRole.MEDIC, 12)))
        assertTrue(runtime.assignEmployee("org", "medic", "clinic"))
        runtime.advance(1.0)
        val org = runtime.snapshot().institutions.single()
        assertEquals(7523L, org.budget)
        assertEquals(35L, org.cumulativeRevenue)
        assertEquals(12L, org.cumulativeExpenses)
        assertEquals("clinic", org.employees.single().assignedFacilityId)
        assertTrue(runtime.hireEmployee("org", EmployeeState("clerk", "Nora", EmployeeRole.CLERK, 5)))
        assertFalse(runtime.assignEmployee("org", "clerk", "clinic"))
    }

    @Test fun budgetsCannotBeWithdrawnBelowZero() {
        val runtime = SurvivalManagementPuzzleRuntime()
        runtime.createInstitution("org", "Civic Works", 100)
        assertFalse(runtime.transferBudget("org", -101))
        assertTrue(runtime.transferBudget("org", -40))
        assertEquals(60L, runtime.snapshot().institutions.single().budget)
    }

    @Test fun survivalChallengeAdvancesAndCompletesOnlyAfterDuration() {
        val runtime = SurvivalManagementPuzzleRuntime()
        assertTrue(runtime.startSurvivalChallenge("endurance", "Endurance", 1.0, 10, 10))
        runtime.advance(0.5)
        assertFalse(runtime.snapshot().challenge!!.completed)
        runtime.advance(0.5)
        assertTrue(runtime.snapshot().challenge!!.completed)
        assertEquals(30, runtime.snapshot().resources.food)
        assertEquals(30, runtime.snapshot().resources.water)
        assertFalse(runtime.startSurvivalChallenge("second", "Second", 1.0, 1, 1))
    }

    @Test fun fourPuzzleMechanicsRequireTheirActualConditions() {
        val runtime = SurvivalManagementPuzzleRuntime()
        assertFalse(runtime.submitLogicSequence("logic-sequence", 31))
        assertTrue(runtime.submitLogicSequence("logic-sequence", 32))
        assertFalse(runtime.balanceLever("physics-lever", 2.0, 3.0, 2.0, 2.0))
        assertTrue(runtime.balanceLever("physics-lever", 2.0, 3.0, 3.0, 2.0))
        assertFalse(runtime.rotateSpatialPath("spatial-rotation", "north", 0))
        assertTrue(runtime.rotateSpatialPath("spatial-rotation", "north", 1))
        assertTrue(runtime.beginPuzzle("temporal-gate"))
        assertFalse(runtime.submitPuzzle("temporal-gate", "open"))
        runtime.advance(0.001)
        assertTrue(runtime.submitPuzzle("temporal-gate", "OPEN"))
        assertTrue(runtime.snapshot().puzzles.filter { it.solved }.size == 4)
    }

    @Test fun interactivePuzzleRequiresOrderedSwitchActivation() {
        val runtime = SurvivalManagementPuzzleRuntime()
        assertFalse(runtime.performPuzzleStep("interactive-switches", "blue"))
        assertFalse(runtime.performPuzzleStep("interactive-switches", "red"))
        assertFalse(runtime.performPuzzleStep("interactive-switches", "blue"))
        assertTrue(runtime.performPuzzleStep("interactive-switches", "green"))
        assertTrue(runtime.snapshot().puzzles.first { it.id == "interactive-switches" }.solved)
    }

    @Test fun allManagementAndPuzzleStateSurvivesSaveRestore() {
        val root = Files.createTempDirectory("survival-state").toFile()
        try {
            val file = File(root, "state.json")
            val runtime = SurvivalManagementPuzzleRuntime()
            runtime.buildShelter("field", "Field", 2, 60, 10)
            runtime.triggerRisk("flood", SurvivalRiskKind.FLOOD, 45)
            runtime.createInstitution("org", "Civic Works", 5000)
            runtime.buildFacility("org", FacilityState("farm", "Farm", FacilityKind.FARM, revenuePerHour = 20), 1000)
            runtime.submitLogicSequence("logic-sequence", 32)
            runtime.save(file)
            val restored = SurvivalManagementPuzzleRuntime()
            restored.restore(file)
            assertEquals(runtime.snapshot(), restored.snapshot())
        } finally { root.deleteRecursively() }
    }
}
