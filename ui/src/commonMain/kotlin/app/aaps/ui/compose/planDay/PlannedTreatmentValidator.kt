package app.aaps.ui.compose.planDay

import app.aaps.core.data.model.PT
import app.aaps.core.interfaces.constraints.ConstraintsChecker
import app.aaps.core.interfaces.logging.AAPSLogger
import app.aaps.core.objects.constraints.ConstraintObject

class PlannedTreatmentValidator(
    private val constrainInsulin: (Double) -> Double,
    private val constrainCarbs: (Int) -> Int
) {

    constructor(constraintsChecker: ConstraintsChecker, logger: AAPSLogger) : this(
        constrainInsulin = { constraintsChecker.applyBolusConstraints(ConstraintObject(it, logger)).value() },
        constrainCarbs = { constraintsChecker.applyCarbsConstraints(ConstraintObject(it, logger)).value() }
    )

    enum class Error { EMPTY_PLAN, BOLUS_TIME_NOT_FUTURE, INSULIN_NOT_ALLOWED, CARBS_NOT_ALLOWED }

    fun validate(plan: PT, now: Long): Error? = when {
        plan.bolusTimestamp <= now                                                              -> Error.BOLUS_TIME_NOT_FUTURE
        plan.plannedInsulin > 0.0 && constrainInsulin(plan.plannedInsulin) != plan.plannedInsulin -> Error.INSULIN_NOT_ALLOWED
        plan.plannedCarbs > 0 && constrainCarbs(plan.plannedCarbs) != plan.plannedCarbs           -> Error.CARBS_NOT_ALLOWED
        else                                                                                    -> null
    }
}
