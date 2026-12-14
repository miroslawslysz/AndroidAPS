package app.aaps.database.plannedtreatment

import app.aaps.database.AppRepository
import app.aaps.database.entities.PlannedTreatment
import app.aaps.database.transactions.Transaction

suspend fun AppRepository.insertPlannedTreatments(plans: List<PlannedTreatment>): List<PlannedTreatment> =
    runTransactionForResultSuspend(object : Transaction<List<PlannedTreatment>>() {
        override suspend fun run(): List<PlannedTreatment> {
            require(plans.all { it.id == 0L }) { "New plans must not have a local database ID" }
            val ids = database.plannedTreatmentDao.insert(plans)
            return plans.zip(ids) { plan, id -> plan.copy(id = id) }.also { database.changes.addAll(it) }
        }
    })

suspend fun AppRepository.updatePlannedTreatment(plan: PlannedTreatment): Boolean {
    require(plan.isValid && plan.status == PlannedTreatment.Status.PLANNED) { "Only valid plans can be edited before execution" }
    return changePendingPlan(plan.planId, plan.revision) {
        it.copy(
            mealTimestamp = plan.mealTimestamp,
            utcOffset = plan.utcOffset,
            plannedCarbs = plan.plannedCarbs,
            plannedInsulin = plan.plannedInsulin,
            insulinMinutesBefore = plan.insulinMinutesBefore,
            mealAlarm = plan.mealAlarm,
            revision = nextRevision(it.revision)
        )
    }
}

suspend fun AppRepository.invalidatePlannedTreatment(planId: String, expectedRevision: Int): Boolean =
    changePendingPlan(planId, expectedRevision) { it.copy(isValid = false, revision = nextRevision(it.revision)) }

suspend fun AppRepository.getPlannedTreatment(planId: String): PlannedTreatment? =
    database.plannedTreatmentDao.findByPlanId(planId)

suspend fun AppRepository.getPlannedTreatments(from: Long, until: Long, status: PlannedTreatment.Status?): List<PlannedTreatment> =
    database.plannedTreatmentDao.getBetween(from, until, status)

private suspend fun AppRepository.changePendingPlan(
    planId: String,
    expectedRevision: Int,
    change: (PlannedTreatment) -> PlannedTreatment
): Boolean =
    runTransactionForResultSuspend(object : Transaction<Boolean>() {
        override suspend fun run(): Boolean {
            val current = database.plannedTreatmentDao.findByPlanId(planId) ?: return false
            if (!current.isValid || current.revision != expectedRevision || current.status != PlannedTreatment.Status.PLANNED) return false
            val changed = change(current)
            check(database.plannedTreatmentDao.update(changed) == 1) { "Planned treatment update did not affect one row" }
            database.changes.add(changed)
            return true
        }
    })

private fun nextRevision(revision: Int): Int {
    check(revision < Int.MAX_VALUE) { "Planned treatment revision is out of range" }
    return revision + 1
}
