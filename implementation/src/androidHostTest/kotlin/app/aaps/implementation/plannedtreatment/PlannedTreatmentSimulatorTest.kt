package app.aaps.implementation.plannedtreatment

import app.aaps.core.data.model.PT
import app.aaps.implementation.plannedtreatment.PlannedTreatmentSimulator.Alarm
import app.aaps.implementation.plannedtreatment.PlannedTreatmentSimulator.Entry
import app.aaps.implementation.plannedtreatment.PlannedTreatmentSimulator.InsulinResult
import app.aaps.implementation.plannedtreatment.PlannedTreatmentSimulator.Kind
import app.aaps.implementation.plannedtreatment.PlannedTreatmentSimulator.Records
import app.aaps.implementation.plannedtreatment.PlannedTreatmentSimulator.State
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Test
import kotlin.time.Duration.Companion.minutes

class PlannedTreatmentSimulatorTest {

    private val plan = PT(mealTimestamp = 1_800_000_000_000L, plannedCarbs = 30, plannedInsulin = 1.0, utcOffset = 0)
    private val scheduledAt = plan.bolusTimestamp
    private var now = scheduledAt - 10.minutes.inWholeMilliseconds
    private val saved = mutableMapOf<String, Entry>()
    private val alarms = mutableMapOf<String, List<Alarm>>()
    private val reminders = mutableListOf<String>()
    private val requests = mutableListOf<String>()
    private var onRequest: () -> Unit = {}
    private var hold = false
    private var simulator = newSimulator()

    @Test
    fun `edit replaces both alarms and a stale alarm cannot start the plan`() {
        simulator.applyPlan(plan)
        val oldAlarm = alarm(Kind.RUN)

        val edited = plan.copy(mealTimestamp = plan.mealTimestamp + 12.minutes.inWholeMilliseconds, revision = 2)
        simulator.applyPlan(edited)
        assertEquals(edited.bolusTimestamp, alarm(Kind.RUN).at)
        assertEquals(edited.bolusTimestamp - 5.minutes.inWholeMilliseconds, alarm(Kind.REMINDER).at)

        now = oldAlarm.at
        simulator.onAlarm(oldAlarm)
        assertTrue(requests.isEmpty())
        fire(alarm(Kind.RUN))
        assertEquals(listOf(plan.planId), requests)
    }

    @Test
    fun `deleting a plan removes alarms and rejects a callback already in flight`() {
        simulator.applyPlan(plan)
        val oldAlarm = alarm(Kind.RUN)
        simulator.applyPlan(plan.copy(isValid = false, revision = 2))
        assertTrue(alarms.isEmpty())
        fire(oldAlarm)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `restart restores alarms but does not replay a started command`() {
        simulator.applyPlan(plan)
        restart()
        val restored = alarm(Kind.RUN)
        assertEquals(scheduledAt, restored.at)

        fire(restored)
        restart()
        simulator.onAlarm(restored)
        assertTrue(alarms.isEmpty())
        assertEquals(listOf(plan.planId), requests)
        assertEquals(State.DELIVERY_UNKNOWN, saved.getValue(plan.planId).state)
        assertFalse(simulator.confirmHold(plan.planId, plan.revision))
    }

    @Test
    fun `five minute reminder allows skip before start and a late skip is rejected`() {
        simulator.applyPlan(plan)
        val runAlarm = alarm(Kind.RUN)
        val reminder = alarm(Kind.REMINDER)
        assertEquals(scheduledAt - 5.minutes.inWholeMilliseconds, reminder.at)
        fire(reminder)
        assertEquals(listOf(plan.planId), reminders)
        assertTrue(simulator.skip(plan.planId, plan.revision))
        assertTrue(alarms.isEmpty())
        fire(runAlarm)
        assertTrue(requests.isEmpty())

        val next = plan.copy(planId = "00000000-0000-4000-8000-000000000001")
        simulator.applyPlan(next)
        fire(alarms.getValue(next.planId).single { it.kind == Kind.RUN })
        assertFalse(simulator.skip(next.planId, next.revision))
        assertEquals(listOf(next.planId), requests)
    }

    @Test
    fun `duplicate alarm starts the fake executor only once even if the reminder was missed`() {
        simulator.applyPlan(plan)
        val runAlarm = alarm(Kind.RUN)
        onRequest = {
            onRequest = {}
            simulator.onAlarm(runAlarm)
        }
        fire(runAlarm)
        simulator.onAlarm(runAlarm)
        assertTrue(reminders.isEmpty())
        assertEquals(listOf(plan.planId), requests)
    }

    @Test
    fun `held plan can be confirmed once at the original deadline`() {
        hold = true
        simulator.applyPlan(plan)
        fire(alarm(Kind.RUN))
        assertEquals(State.HELD, saved.getValue(plan.planId).state)
        assertTrue(requests.isEmpty())

        now = scheduledAt + 15.minutes.inWholeMilliseconds
        assertTrue(simulator.confirmHold(plan.planId, plan.revision))
        assertFalse(simulator.confirmHold(plan.planId, plan.revision))
        assertEquals(listOf(plan.planId), requests)
    }

    @Test
    fun `restart restores expiry for a hold that nobody confirms`() {
        hold = true
        simulator.applyPlan(plan)
        fire(alarm(Kind.RUN))
        restart()
        val expiry = alarm(Kind.EXPIRE)
        assertEquals(scheduledAt + 15.minutes.inWholeMilliseconds + 1, expiry.at)

        fire(expiry)
        assertEquals(State.EXPIRED, saved.getValue(plan.planId).state)
        assertFalse(simulator.confirmHold(plan.planId, plan.revision))
        assertTrue(alarms.isEmpty())
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `late alarm after restart cannot send a request`() {
        simulator.applyPlan(plan)
        now = scheduledAt + 15.minutes.inWholeMilliseconds + 1
        restart()
        simulator.onAlarm(alarm(Kind.RUN))
        assertEquals(State.EXPIRED, saved.getValue(plan.planId).state)
        assertTrue(requests.isEmpty())
    }

    @Test
    fun `a full outcome keeps both exact record links and ignores a second outcome`() {
        simulator.applyPlan(plan)
        fire(alarm(Kind.RUN))
        val records = Records(bolusId = 12L, carbsId = 34L)
        assertTrue(simulator.finish(plan.planId, plan.revision, InsulinResult.COMPLETE, records))
        assertFalse(simulator.finish(plan.planId, plan.revision, InsulinResult.UNKNOWN, Records()))
        assertEquals(Entry(plan, State.EXECUTED, records), saved.getValue(plan.planId))
    }

    @Test
    fun `a known partial dose remains partial even when the full meal is recorded`() {
        simulator.applyPlan(plan)
        fire(alarm(Kind.RUN))
        val records = Records(bolusId = 12L, carbsId = 34L)
        assertTrue(simulator.finish(plan.planId, plan.revision, InsulinResult.PARTIAL, records))
        assertEquals(Entry(plan, State.PARTIAL, records), saved.getValue(plan.planId))
    }

    @Test
    fun `a known failure without records is not a reviewable hold`() {
        simulator.applyPlan(plan)
        fire(alarm(Kind.RUN))
        assertTrue(simulator.finish(plan.planId, plan.revision, InsulinResult.NONE, Records()))
        assertEquals(State.FAILED, saved.getValue(plan.planId).state)
        assertFalse(simulator.confirmHold(plan.planId, plan.revision))
    }

    @Test
    fun `an unknown insulin outcome stays unknown even when carbs were recorded`() {
        simulator.applyPlan(plan)
        val runAlarm = alarm(Kind.RUN)
        fire(runAlarm)
        val records = Records(carbsId = 34L)
        assertTrue(simulator.finish(plan.planId, plan.revision, InsulinResult.UNKNOWN, records))
        assertEquals(Entry(plan, State.DELIVERY_UNKNOWN, records), saved.getValue(plan.planId))
        assertFalse(simulator.confirmHold(plan.planId, plan.revision))
        simulator.onAlarm(runAlarm)
        assertEquals(listOf(plan.planId), requests)
    }

    private fun alarm(kind: Kind) = alarms.getValue(plan.planId).single { it.kind == kind }

    private fun fire(alarm: Alarm) {
        now = alarm.at
        simulator.onAlarm(alarm)
    }

    private fun restart() {
        alarms.clear()
        simulator = newSimulator()
        simulator.restore()
    }

    private fun newSimulator() = PlannedTreatmentSimulator(
        saved = saved,
        now = { now },
        replaceAlarms = { id, updated ->
            if (updated.isEmpty()) alarms.remove(id) else alarms[id] = updated
        },
        shouldHold = { hold },
        remind = { reminders.add(it) },
        fakeExecutor = {
            requests.add(it)
            onRequest()
        }
    )
}
