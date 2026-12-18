package app.aaps.implementation.plannedtreatment

import app.aaps.core.data.model.PT
import kotlin.time.Duration.Companion.minutes

/** Test fixture. Its executor and records cannot reach the app's treatment path. */
internal class PlannedTreatmentSimulator(
    private val saved: MutableMap<String, Entry>,
    private val now: () -> Long,
    private val replaceAlarms: (String, List<Alarm>) -> Unit,
    private val shouldHold: (PT) -> Boolean,
    private val remind: (String) -> Unit,
    private val fakeExecutor: (String) -> Unit
) {

    data class Entry(val plan: PT, val state: State = State.PLANNED, val records: Records? = null)

    data class Alarm(val planId: String, val revision: Int, val at: Long, val kind: Kind)

    data class Records(val bolusId: Long? = null, val carbsId: Long? = null)

    enum class InsulinResult { NOT_REQUESTED, COMPLETE, PARTIAL, NONE, UNKNOWN }

    enum class State { PLANNED, HELD, STARTED, EXECUTED, PARTIAL, FAILED, DELIVERY_UNKNOWN, SKIPPED, EXPIRED }

    enum class Kind { REMINDER, RUN, EXPIRE }

    fun applyPlan(plan: PT) {
        val previous = saved[plan.planId]
        if (previous != null && (previous.plan.revision >= plan.revision || previous.state != State.PLANNED)) return
        save(Entry(plan))
    }

    fun restore() {
        for (entry in saved.values.toList()) {
            if (entry.state == State.STARTED) save(entry.copy(state = State.DELIVERY_UNKNOWN))
            else schedule(entry)
        }
    }

    fun onAlarm(alarm: Alarm) {
        val entry = current(alarm.planId, alarm.revision) ?: return
        if (now() < alarm.at) return
        when (alarm.kind) {
            Kind.REMINDER -> if (entry.state == State.PLANNED && now() < entry.plan.bolusTimestamp) remind(alarm.planId)
            Kind.RUN      -> if (entry.state == State.PLANNED && now() >= entry.plan.bolusTimestamp) {
                when {
                    expireIfLate(entry)    -> Unit
                    shouldHold(entry.plan) -> save(entry.copy(state = State.HELD))
                    else                   -> start(entry)
                }
            }

            Kind.EXPIRE   -> if (entry.state == State.HELD) expireIfLate(entry)
        }
    }

    fun skip(planId: String, revision: Int): Boolean {
        val entry = current(planId, revision)?.takeIf { it.state == State.PLANNED } ?: return false
        save(entry.copy(state = State.SKIPPED))
        return true
    }

    fun confirmHold(planId: String, revision: Int): Boolean {
        val entry = current(planId, revision)?.takeIf { it.state == State.HELD } ?: return false
        if (expireIfLate(entry)) return false
        start(entry)
        return true
    }

    fun finish(planId: String, revision: Int, insulin: InsulinResult, records: Records): Boolean {
        val entry = current(planId, revision)?.takeIf { it.state == State.STARTED } ?: return false
        val expectsInsulin = entry.plan.plannedInsulin > 0
        val expectsCarbs = entry.plan.plannedCarbs > 0
        require(expectsInsulin == (insulin != InsulinResult.NOT_REQUESTED)) { "Outcome does not match the plan's insulin request" }
        require(expectsCarbs || records.carbsId == null) { "A plan without carbs cannot have a carb record" }
        val knownDelivery = insulin == InsulinResult.COMPLETE || insulin == InsulinResult.PARTIAL
        require(knownDelivery || insulin == InsulinResult.UNKNOWN || records.bolusId == null) { "An outcome with no delivered dose cannot have a bolus record" }
        val insulinComplete = !expectsInsulin || insulin == InsulinResult.COMPLETE
        val carbsComplete = !expectsCarbs || records.carbsId != null
        val state = when {
            insulin == InsulinResult.UNKNOWN || (knownDelivery && records.bolusId == null) -> State.DELIVERY_UNKNOWN
            insulinComplete && carbsComplete                                              -> State.EXECUTED
            records.bolusId != null || records.carbsId != null                             -> State.PARTIAL
            else                                                                          -> State.FAILED
        }
        save(entry.copy(state = state, records = records))
        return true
    }

    private fun current(planId: String, revision: Int): Entry? =
        saved[planId]?.takeIf { it.plan.isValid && it.plan.revision == revision }

    private fun expireIfLate(entry: Entry): Boolean {
        if (now() <= entry.plan.deadline) return false
        save(entry.copy(state = State.EXPIRED))
        return true
    }

    private fun start(entry: Entry) {
        save(entry.copy(state = State.STARTED))
        fakeExecutor(entry.plan.planId)
    }

    private fun save(entry: Entry) {
        saved[entry.plan.planId] = entry
        schedule(entry)
    }

    private fun schedule(entry: Entry) {
        val plan = entry.plan
        fun alarm(at: Long, kind: Kind) = Alarm(plan.planId, plan.revision, at, kind)
        val alarms = when {
            !plan.isValid                -> emptyList()
            entry.state == State.PLANNED -> buildList {
                val reminderTime = plan.bolusTimestamp - 5.minutes.inWholeMilliseconds
                if (reminderTime >= now()) add(alarm(reminderTime, Kind.REMINDER))
                add(alarm(plan.bolusTimestamp, Kind.RUN))
            }

            entry.state == State.HELD    -> listOf(alarm(plan.deadline + 1, Kind.EXPIRE))
            else                         -> emptyList()
        }
        replaceAlarms(plan.planId, alarms)
    }

    private val PT.deadline: Long get() = bolusTimestamp + 15.minutes.inWholeMilliseconds
}
