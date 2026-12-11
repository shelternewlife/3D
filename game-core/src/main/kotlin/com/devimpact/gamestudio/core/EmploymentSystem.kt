package com.devimpact.gamestudio.core

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.min

@Serializable
enum class WorkDay { MONDAY, TUESDAY, WEDNESDAY, THURSDAY, FRIDAY, SATURDAY, SUNDAY }
@Serializable
enum class EmploymentStatus { ACTIVE, SUSPENDED }

@Serializable
data class WorkSchedule(
    val workDays: Set<WorkDay> = setOf(WorkDay.MONDAY, WorkDay.TUESDAY, WorkDay.WEDNESDAY, WorkDay.THURSDAY, WorkDay.FRIDAY),
    val shiftStartHour: Float = 9f,
    val shiftEndHour: Float = 17f,
) {
    init {
        require(workDays.isNotEmpty())
        require(shiftStartHour.isFinite() && shiftStartHour in 0f..23.99f)
        require(shiftEndHour.isFinite() && shiftEndHour in 0.01f..24f && shiftEndHour > shiftStartHour)
    }
    fun isWorkingTime(day: WorkDay, hour: Float): Boolean =
        day in workDays && hour.isFinite() && hour >= shiftStartHour && hour < shiftEndHour
}

@Serializable
data class JobDefinition(
    val id: String, val title: String, val description: String, val hourlyWage: Float,
    val requiredQualifications: Set<String> = emptySet(), val maximumEmployees: Int = 1,
    val worksiteObjectId: String? = null, val workRadius: Float = 8f
) {
    init {
        require(id.isNotBlank() && id.length <= 64 && title.isNotBlank() && title.length <= 96)
        require(description.length <= 512 && hourlyWage.isFinite() && hourlyWage > 0f)
        require(requiredQualifications.all { it.isNotBlank() && it.length <= 64 })
        require(maximumEmployees in 1..10000 && workRadius.isFinite() && workRadius > 0f)
        require(worksiteObjectId == null || worksiteObjectId.isNotBlank())
    }
}

@Serializable
data class EmploymentRecord(
    val characterId: String, val jobId: String, val schedule: WorkSchedule,
    val qualifications: Set<String> = emptySet(), val status: EmploymentStatus = EmploymentStatus.ACTIVE,
    val clockedIn: Boolean = false, val workedSecondsThisPayPeriod: Double = 0.0,
    val accruedWages: Double = 0.0, val totalWorkedSeconds: Double = 0.0,
    val experienceHours: Float = 0f, val performance: Float = 1f
) {
    init {
        require(characterId.isNotBlank() && jobId.isNotBlank())
        require(qualifications.all { it.isNotBlank() && it.length <= 64 })
        require(listOf(workedSecondsThisPayPeriod, accruedWages, totalWorkedSeconds).all { it.isFinite() && it >= 0.0 })
        require(experienceHours.isFinite() && experienceHours >= 0f && performance.isFinite() && performance in 0f..2f)
        require(!clockedIn || status == EmploymentStatus.ACTIVE)
    }
}

@Serializable
data class PayrollAccount(val characterId: String, val balance: Double = 0.0, val lifetimeEarnings: Double = 0.0) {
    init {
        require(characterId.isNotBlank() && balance.isFinite() && balance >= 0.0 && lifetimeEarnings.isFinite() && lifetimeEarnings >= 0.0)
    }
}
@Serializable
data class PayrollPayment(val characterId: String, val jobId: String, val amount: Double, val workedSeconds: Double, val periodIndex: Long)

@Serializable
data class EmploymentSnapshot(
    val jobs: List<JobDefinition> = emptyList(), val employees: List<EmploymentRecord> = emptyList(),
    val accounts: List<PayrollAccount> = emptyList(), val payrollPayments: List<PayrollPayment> = emptyList(),
    val payrollElapsedSeconds: Double = 0.0, val payrollPeriodSeconds: Double = 604800.0, val periodIndex: Long = 0L
) {
    init {
        require(jobs.map { it.id }.distinct().size == jobs.size)
        require(employees.map { it.characterId }.distinct().size == employees.size)
        require(accounts.map { it.characterId }.distinct().size == accounts.size)
        require(payrollElapsedSeconds.isFinite() && payrollElapsedSeconds >= 0.0)
        require(payrollPeriodSeconds.isFinite() && payrollPeriodSeconds > 0.0 && periodIndex >= 0L)
    }
}

@Serializable
data class EmploymentEvent(val type: String, val characterId: String, val jobId: String, val amount: Double = 0.0, val detail: String)
data class EmploymentUpdate(val employee: EmploymentRecord?, val events: List<EmploymentEvent>, val payments: List<PayrollPayment> = emptyList())

/** Employment contracts, qualification checks, scheduled attendance, time tracking and automatic wage payments. */
class EmploymentSystem(initial: EmploymentSnapshot = EmploymentSnapshot()) {
    private val jobs = linkedMapOf<String, JobDefinition>().apply { initial.jobs.forEach { put(it.id, it) } }
    private val employees = linkedMapOf<String, EmploymentRecord>().apply { initial.employees.forEach { put(it.characterId, it) } }
    private val accounts = linkedMapOf<String, PayrollAccount>().apply { initial.accounts.forEach { put(it.characterId, it) } }
    private val payments = initial.payrollPayments.toMutableList()
    private var payrollElapsedSeconds = initial.payrollElapsedSeconds
    private var payrollPeriodSeconds = initial.payrollPeriodSeconds
    private var periodIndex = initial.periodIndex

    fun defineJob(job: JobDefinition) {
        require(!jobs.containsKey(job.id)) { "Job '${job.id}' already exists." }
        jobs[job.id] = job
    }
    fun updateJob(job: JobDefinition) {
        require(jobs.containsKey(job.id)) { "Unknown job '${job.id}'." }
        require(employees.values.count { it.jobId == job.id } <= job.maximumEmployees)
        jobs[job.id] = job
    }
    fun job(jobId: String): JobDefinition? = jobs[jobId]
    fun availableJobs(): List<JobDefinition> = jobs.values.filter { job ->
        employees.values.count { it.jobId == job.id && it.status == EmploymentStatus.ACTIVE } < job.maximumEmployees
    }
    fun employee(characterId: String): EmploymentRecord? = employees[characterId]
    fun employees(jobId: String): List<EmploymentRecord> = employees.values.filter { it.jobId == jobId }

    fun apply(scene: GameObjectScene, characterId: String, jobId: String, qualifications: Set<String>, schedule: WorkSchedule): EmploymentUpdate {
        requireCharacter(scene, characterId)
        require(jobId in jobs) { "Unknown job '${jobId}'." }
        require(characterId !in employees) { "Character already has an employment record." }
        val job = jobs.getValue(jobId)
        require(qualifications.containsAll(job.requiredQualifications)) { "Required qualifications are missing." }
        require(employees.values.count { it.jobId == jobId && it.status == EmploymentStatus.ACTIVE } < job.maximumEmployees) { "The job has no vacancies." }
        val record = EmploymentRecord(characterId, jobId, schedule, qualifications)
        employees[characterId] = record
        accounts.putIfAbsent(characterId, PayrollAccount(characterId))
        return EmploymentUpdate(record, listOf(EmploymentEvent("JOB_ACCEPTED", characterId, jobId, detail = "Employment contract created.")))
    }

    fun setStatus(characterId: String, status: EmploymentStatus): EmploymentUpdate {
        val old = employees[characterId] ?: error("Character is not employed.")
        val next = old.copy(status = status, clockedIn = false)
        employees[characterId] = next
        return EmploymentUpdate(next, listOf(EmploymentEvent(if (status == EmploymentStatus.ACTIVE) "EMPLOYMENT_REACTIVATED" else "EMPLOYMENT_SUSPENDED", characterId, old.jobId, detail = "Employment status changed.")))
    }

    fun terminate(characterId: String): EmploymentUpdate {
        val old = employees.remove(characterId) ?: return EmploymentUpdate(null, emptyList())
        val paid = if (old.accruedWages > 0.0) {
            val account = accounts[characterId] ?: PayrollAccount(characterId)
            accounts[characterId] = account.copy(balance = account.balance + old.accruedWages, lifetimeEarnings = account.lifetimeEarnings + old.accruedWages)
            val payment = PayrollPayment(characterId, old.jobId, old.accruedWages, old.workedSecondsThisPayPeriod, periodIndex)
            payments += payment
            listOf(payment)
        } else emptyList()
        return EmploymentUpdate(null, listOf(EmploymentEvent("EMPLOYMENT_TERMINATED", characterId, old.jobId, old.accruedWages, "Contract ended; outstanding wages settled.")), paid)
    }

    fun clockIn(scene: GameObjectScene, characterId: String, day: WorkDay, hour: Float): EmploymentUpdate {
        val old = employees[characterId] ?: error("Character has no job.")
        val job = jobs.getValue(old.jobId)
        require(old.status == EmploymentStatus.ACTIVE && !old.clockedIn)
        require(old.schedule.isWorkingTime(day, hour)) { "Current time is outside the employee's scheduled shift." }
        validateWorksite(scene, characterId, job)
        val next = old.copy(clockedIn = true)
        employees[characterId] = next
        return EmploymentUpdate(next, listOf(EmploymentEvent("CLOCKED_IN", characterId, old.jobId, detail = "Attendance started.")))
    }

    fun clockOut(characterId: String): EmploymentUpdate {
        val old = employees[characterId] ?: error("Character has no job.")
        if (!old.clockedIn) return EmploymentUpdate(old, emptyList())
        val next = old.copy(clockedIn = false)
        employees[characterId] = next
        return EmploymentUpdate(next, listOf(EmploymentEvent("CLOCKED_OUT", characterId, old.jobId, detail = "Attendance ended; wages remain accrued until payroll.")))
    }

    /** Call with the simulation weekday and hour; delta is limited to one minute to preserve schedule boundaries. */
    fun advance(scene: GameObjectScene, deltaSeconds: Float, day: WorkDay, hour: Float, performance: Map<String, Float> = emptyMap()): List<EmploymentUpdate> {
        require(deltaSeconds.isFinite() && deltaSeconds in 0f..60f)
        require(hour.isFinite() && hour in 0f..24f)
        performance.values.forEach { require(it.isFinite() && it in 0f..2f) }
        if (deltaSeconds == 0f) return emptyList()
        val events = mutableListOf<EmploymentEvent>()
        employees.values.toList().forEach { old ->
            if (!old.clockedIn) return@forEach
            val job = jobs.getValue(old.jobId)
            val character = scene.find(old.characterId)
            val inShift = old.schedule.isWorkingTime(day, hour)
            val atWorksite = character != null && character.active && (job.worksiteObjectId == null || run {
                val site = scene.find(job.worksiteObjectId)
                site != null && site.active && distanceSquared(character.transform.position, site.transform.position) <= job.workRadius * job.workRadius
            })
            if (old.status != EmploymentStatus.ACTIVE || !inShift || !atWorksite) {
                employees[old.characterId] = old.copy(clockedIn = false)
                events += EmploymentEvent("CLOCKED_OUT_AUTOMATICALLY", old.characterId, old.jobId, detail = if (!atWorksite) "Employee left the worksite or it is unavailable." else "Scheduled shift ended or employment was suspended.")
                return@forEach
            }
            val rating = performance[old.characterId] ?: old.performance
            val workSeconds = deltaSeconds
            val earned = job.hourlyWage.toDouble() * rating.toDouble() * workSeconds.toDouble() / 3600.0
            val next = old.copy(
                workedSecondsThisPayPeriod = old.workedSecondsThisPayPeriod + workSeconds,
                accruedWages = old.accruedWages + earned,
                totalWorkedSeconds = old.totalWorkedSeconds + workSeconds,
                experienceHours = old.experienceHours + workSeconds / 3600f,
                performance = rating
            )
            employees[old.characterId] = next
            if (old.workedSecondsThisPayPeriod == 0.0 && workSeconds > 0f) events += EmploymentEvent("WORK_STARTED", old.characterId, old.jobId, detail = "Scheduled work is being performed.")
        }
        payrollElapsedSeconds += deltaSeconds.toDouble()
        val paid = mutableListOf<PayrollPayment>()
        while (payrollElapsedSeconds >= payrollPeriodSeconds) {
            payrollElapsedSeconds -= payrollPeriodSeconds
            periodIndex += 1
            employees.values.toList().forEach { employee ->
                if (employee.accruedWages <= 0.0) return@forEach
                val amount = employee.accruedWages
                val account = accounts[employee.characterId] ?: PayrollAccount(employee.characterId)
                accounts[employee.characterId] = account.copy(balance = account.balance + amount, lifetimeEarnings = account.lifetimeEarnings + amount)
                val payment = PayrollPayment(employee.characterId, employee.jobId, amount, employee.workedSecondsThisPayPeriod, periodIndex)
                paid += payment
                payments += payment
                events += EmploymentEvent("SALARY_PAID", employee.characterId, employee.jobId, amount, "Payroll deposited into the character account.")
                employees[employee.characterId] = employee.copy(accruedWages = 0.0, workedSecondsThisPayPeriod = 0.0)
            }
        }
        return if (events.isEmpty() && paid.isEmpty()) emptyList() else listOf(EmploymentUpdate(null, events, paid))
    }

    fun account(characterId: String): PayrollAccount = accounts[characterId] ?: PayrollAccount(characterId)
    fun setPayrollPeriod(seconds: Double) {
        require(seconds.isFinite() && seconds >= 60.0)
        payrollPeriodSeconds = seconds
        payrollElapsedSeconds = min(payrollElapsedSeconds, seconds)
    }
    fun snapshot(): EmploymentSnapshot = EmploymentSnapshot(jobs.values.toList(), employees.values.toList(), accounts.values.toList(), payments.toList(), payrollElapsedSeconds, payrollPeriodSeconds, periodIndex)

    private fun requireCharacter(scene: GameObjectScene, id: String): GameObject {
        val character = scene.find(id) ?: error("Character '${id}' does not exist.")
        require(character.active && character.type == GameObjectType.CHARACTER && character.character != null) { "Employment requires an active scene character." }
        return character
    }
    private fun validateWorksite(scene: GameObjectScene, characterId: String, job: JobDefinition) {
        val character = requireCharacter(scene, characterId)
        val worksiteId = job.worksiteObjectId ?: return
        val site = scene.find(worksiteId) ?: error("Job worksite does not exist.")
        require(site.active && distanceSquared(character.transform.position, site.transform.position) <= job.workRadius * job.workRadius) { "Character must be at the assigned worksite to clock in." }
    }
    private fun distanceSquared(a: Float3, b: Float3): Float {
        val dx = a.x - b.x; val dy = a.y - b.y; val dz = a.z - b.z
        return dx * dx + dy * dy + dz * dz
    }
}
