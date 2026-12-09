package com.devimpact.gamestudio.core

import org.junit.Assert.*
import org.junit.Test

class EmploymentSystemTest {
    private fun setup(): Triple<GameObjectScene, GameObject, GameObject> {
        val scene = GameObjectScene()
        val character = scene.create(GameObjectType.CHARACTER, "Worker")
        val site = scene.create(GameObjectType.CUBE, "Workplace")
        return Triple(scene, character, site)
    }

    private fun job(site: GameObject) = JobDefinition(
        id = "engineer", title = "Engineer", description = "Builds and maintains systems.",
        hourlyWage = 24f, requiredQualifications = setOf("engineering"),
        maximumEmployees = 2, worksiteObjectId = site.id, workRadius = 5f
    )

    @Test fun hiringRequiresCharacterQualificationsAndAvailableVacancy() {
        val (scene, worker, site) = setup()
        val system = EmploymentSystem()
        system.defineJob(job(site))
        assertNotNull(runCatching {
            system.apply(scene, worker.id, "engineer", emptySet(), WorkSchedule())
        }.exceptionOrNull())
        val hired = system.apply(scene, worker.id, "engineer", setOf("engineering"), WorkSchedule())
        assertEquals("engineer", hired.employee?.jobId)
        assertEquals(1, system.employees("engineer").size)
    }

    @Test fun attendanceRequiresScheduledDayTimeAndPhysicalWorksite() {
        val (scene, worker, site) = setup()
        val system = EmploymentSystem()
        system.defineJob(job(site))
        system.apply(scene, worker.id, "engineer", setOf("engineering"), WorkSchedule())
        assertNotNull(runCatching {
            system.clockIn(scene, worker.id, WorkDay.SATURDAY, 10f)
        }.exceptionOrNull())
        worker.transform = worker.transform.copy(position = Float3(100f, 0f, 0f))
        assertNotNull(runCatching {
            system.clockIn(scene, worker.id, WorkDay.MONDAY, 10f)
        }.exceptionOrNull())
        worker.transform = worker.transform.copy(position = Float3())
        assertTrue(system.clockIn(scene, worker.id, WorkDay.MONDAY, 10f).employee!!.clockedIn)
    }

    @Test fun workTimeAccruesWagesAndPayrollDepositsToCharacterAccount() {
        val (scene, worker, site) = setup()
        val system = EmploymentSystem()
        system.defineJob(job(site))
        system.apply(scene, worker.id, "engineer", setOf("engineering"), WorkSchedule())
        system.setPayrollPeriod(60.0)
        system.clockIn(scene, worker.id, WorkDay.MONDAY, 10f)
        val updates = system.advance(scene, 60f, WorkDay.MONDAY, 10.5f)
        assertTrue(updates.flatMap { it.events }.any { it.type == "SALARY_PAID" })
        assertEquals(0.4, system.account(worker.id).balance, 0.0001)
        assertEquals(0.4, system.account(worker.id).lifetimeEarnings, 0.0001)
        assertEquals(1, system.snapshot().payrollPayments.size)
    }

    @Test fun employeeIsAutomaticallyClockedOutWhenLeavingWorksite() {
        val (scene, worker, site) = setup()
        val system = EmploymentSystem()
        system.defineJob(job(site))
        system.apply(scene, worker.id, "engineer", setOf("engineering"), WorkSchedule())
        system.clockIn(scene, worker.id, WorkDay.MONDAY, 10f)
        worker.transform = worker.transform.copy(position = Float3(50f, 0f, 0f))
        val updates = system.advance(scene, 1f, WorkDay.MONDAY, 10f)
        assertFalse(system.employee(worker.id)!!.clockedIn)
        assertTrue(updates.flatMap { it.events }.any { it.type == "CLOCKED_OUT_AUTOMATICALLY" })
    }

    @Test fun snapshotRestorePreservesEmploymentAndPayrollAccounts() {
        val (scene, worker, site) = setup()
        val system = EmploymentSystem()
        system.defineJob(job(site))
        system.apply(scene, worker.id, "engineer", setOf("engineering"), WorkSchedule())
        system.clockIn(scene, worker.id, WorkDay.MONDAY, 10f)
        system.advance(scene, 60f, WorkDay.MONDAY, 10.5f)
        val restored = EmploymentSystem(system.snapshot())
        assertEquals("engineer", restored.employee(worker.id)!!.jobId)
        assertEquals(24f, restored.job("engineer")!!.hourlyWage)
        assertEquals(system.employee(worker.id)!!.accruedWages, restored.employee(worker.id)!!.accruedWages, 0.000001)
    }

    @Test fun terminatingContractSettlesOutstandingWages() {
        val (scene, worker, site) = setup()
        val system = EmploymentSystem()
        system.defineJob(job(site))
        system.apply(scene, worker.id, "engineer", setOf("engineering"), WorkSchedule())
        system.clockIn(scene, worker.id, WorkDay.MONDAY, 10f)
        system.advance(scene, 30f, WorkDay.MONDAY, 10.5f)
        val result = system.terminate(worker.id)
        assertNull(system.employee(worker.id))
        assertTrue(result.payments.isNotEmpty())
        assertEquals(0.2, system.account(worker.id).balance, 0.0001)
    }
}
