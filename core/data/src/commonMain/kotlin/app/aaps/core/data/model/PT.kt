package app.aaps.core.data.model

import app.aaps.core.data.time.systemUtcOffsetAt
import kotlin.time.Duration.Companion.minutes
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** A plan only. The linked bolus and carb records, if any, are the actual treatment. */
@OptIn(ExperimentalUuidApi::class)
data class PT(
    val mealTimestamp: Long,
    val plannedCarbs: Int,
    val plannedInsulin: Double,
    val insulinMinutesBefore: Int = 10,
    val mealAlarm: Boolean = false,
    val planId: String = Uuid.random().toString(),
    val utcOffset: Long = systemUtcOffsetAt(mealTimestamp),
    val status: Status = Status.PLANNED,
    val executedBolusId: TreatmentLink? = null,
    val executedCarbsId: TreatmentLink? = null,
    val statusReason: String? = null,
    val executedAt: Long? = null,
    val revision: Int = 1,
    val isValid: Boolean = true,
    val ids: IDs = IDs()
) {

    init {
        require(Uuid.parse(planId).toString() == planId) { "Plan ID must be a canonical UUID" }
        require(plannedCarbs >= 0) { "Planned carbs must not be negative" }
        require(plannedInsulin.isFinite() && plannedInsulin >= 0.0) { "Planned insulin must be finite and not negative" }
        require(plannedCarbs > 0 || plannedInsulin > 0.0) { "A plan must contain carbs or insulin" }
        require(insulinMinutesBefore >= 0) { "Insulin lead time must not be negative" }
        require(mealTimestamp >= Long.MIN_VALUE + insulinMinutesBefore.minutes.inWholeMilliseconds) { "Bolus time is out of range" }
        require(revision > 0) { "Plan revision must be positive" }
    }

    val bolusTimestamp: Long get() = mealTimestamp - insulinMinutesBefore.minutes.inWholeMilliseconds

    enum class Status { PLANNED, EXECUTING, EXECUTED, PARTIAL, FAILED, SKIPPED, CANCELLED }

    data class TreatmentLink(val localId: Long? = null, val nightscoutId: String? = null) {

        init {
            require(localId != null || nightscoutId != null) { "A treatment link needs a local or Nightscout ID" }
        }
    }
}
