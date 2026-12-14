package app.aaps.plugins.sync.nsclientV3.plannedtreatment

import app.aaps.core.data.model.PT
import app.aaps.core.interfaces.clientcontrol.FailureReason
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.db.PersistenceLayer
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.interfaces.logging.LTag
import app.aaps.core.nssdk.localmodel.clientcontrol.PlannedTreatmentChange
import app.aaps.core.objects.constraints.ConstraintObject
import dev.zacsweers.metro.Inject
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

@Inject
class PlannedTreatmentCommandHandler(
    private val persistenceLayer: PersistenceLayer,
    private val constraints: ConstraintsChecker,
    private val logger: AAPSLogger
) {

    /** Called only after client-control signature, replay and role checks. */
    suspend fun apply(change: PlannedTreatmentChange, now: Long): FailureReason? {
        return when (change) {
            is PlannedTreatmentChange.Create -> {
                if (change.plans.isEmpty() || change.plans.map { it.planId }.toSet().size != change.plans.size) return invalid()
                val plans = change.plans.map { it.toValidatedPlan(now, 1) ?: return invalid() }
                if (persistenceLayer.insertNewPlannedTreatments(plans)) null else FailureReason.PlanChanged
            }

            is PlannedTreatmentChange.Edit -> {
                val plan = change.plan.toValidatedPlan(now, change.expectedRevision) ?: return invalid()
                if (persistenceLayer.updatePlannedTreatment(plan)) null else rejectedChange(plan.planId)
            }

            is PlannedTreatmentChange.Delete -> {
                if (!validPlanId(change.planId) || change.expectedRevision < 1) return invalid()
                if (persistenceLayer.invalidatePlannedTreatment(change.planId, change.expectedRevision)) null else rejectedChange(change.planId)
            }
        }
    }

    private suspend fun rejectedChange(planId: String): FailureReason {
        val current = persistenceLayer.getPlannedTreatment(planId)
        if (current != null) persistenceLayer.requestPlannedTreatmentPublication(planId)
        return if (current != null && current.isValid && current.status != PT.Status.PLANNED) FailureReason.PlanAlreadyStarted
        else FailureReason.PlanChanged
    }

    private fun PlannedTreatmentChange.Meal.toValidatedPlan(now: Long, revision: Int): PT? {
        if (!validPlanId(planId) || revision !in 1 until Int.MAX_VALUE || mealTimestamp <= now || insulinMinutesBefore < 0 ||
            mealTimestamp < Long.MIN_VALUE + insulinMinutesBefore.minutes.inWholeMilliseconds ||
            utcOffset !in -18.hours.inWholeMilliseconds..18.hours.inWholeMilliseconds ||
            plannedCarbs < 0 || !plannedInsulin.isFinite() || plannedInsulin < 0.0 ||
            (plannedInsulin == 0.0 && plannedCarbs == 0)
        ) return null

        val plan = PT(mealTimestamp, plannedCarbs, plannedInsulin, insulinMinutesBefore, mealAlarm, planId, utcOffset, revision = revision)
        if (plan.bolusTimestamp <= now ||
            (plannedInsulin > 0.0 && constraints.applyBolusConstraints(ConstraintObject(plannedInsulin, logger)).value() != plannedInsulin) ||
            (plannedCarbs > 0 && constraints.applyCarbsConstraints(ConstraintObject(plannedCarbs, logger)).value() != plannedCarbs)
        ) return null
        return plan
    }

    private fun invalid(): FailureReason {
        logger.warn(LTag.NSCLIENT, "ClientControl: invalid planned treatment request")
        return FailureReason.InvalidPlan
    }

    @OptIn(ExperimentalUuidApi::class)
    private fun validPlanId(planId: String): Boolean = Uuid.parseOrNull(planId)?.toString() == planId
}

internal fun PT.toPlanChangeMeal() = PlannedTreatmentChange.Meal(
    planId, mealTimestamp, utcOffset, plannedCarbs, plannedInsulin, insulinMinutesBefore, mealAlarm
)
