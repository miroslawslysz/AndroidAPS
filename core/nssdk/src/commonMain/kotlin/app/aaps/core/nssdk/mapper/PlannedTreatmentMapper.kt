package app.aaps.core.nssdk.mapper

import app.aaps.core.nssdk.localmodel.treatment.NSPlannedTreatment
import app.aaps.core.nssdk.remotemodel.RemoteTreatment
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlin.time.Duration.Companion.minutes
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

internal fun RemoteTreatment.toPlannedTreatment(): NSPlannedTreatment? {
    val planId = planId ?: return null
    val recordTime = date ?: return null
    val mealTime = planMealTimestamp ?: recordTime
    val carbs = plannedCarbs ?: return null
    val insulin = plannedInsulin ?: return null
    val minutesBefore = insulinMinutesBefore ?: return null
    val alarm = mealAlarm ?: return null
    val statusText = (planStatus as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
    val status = NSPlannedTreatment.Status.entries.firstOrNull { it.name == statusText } ?: return null
    val revision = (planRevision as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull ?: return null
    if (this.insulin != null || this.carbs != null || enteredinsulin != null) return null
    if (!isValidPlan(planId, mealTime, carbs, insulin, minutesBefore, revision)) return null

    return NSPlannedTreatment(
        date = recordTime,
        identifier = identifier,
        utcOffset = utcOffset ?: 0L,
        srvModified = srvModified,
        srvCreated = srvCreated,
        subject = subject,
        isReadOnly = isReadOnly == true,
        isValid = isValid != false && planDeleted != true,
        app = app,
        planId = planId,
        plannedCarbs = carbs,
        plannedInsulin = insulin,
        insulinMinutesBefore = minutesBefore,
        mealAlarm = alarm,
        status = status,
        revision = revision,
        executedBolusId = executedBolusId,
        executedCarbsId = executedCarbsId,
        statusReason = planStatusReason,
        executedAt = planExecutedAt,
        mealTimestamp = planMealTimestamp,
        mealUtcOffset = planMealUtcOffset,
        signature = planSignature
    )
}

internal fun NSPlannedTreatment.toRemotePlan(): RemoteTreatment? {
    val recordTime = date ?: return null
    if (!isValidPlan(planId, mealTimestamp ?: recordTime, plannedCarbs, plannedInsulin, insulinMinutesBefore, revision)) return null

    return RemoteTreatment(
        date = recordTime,
        identifier = identifier,
        utcOffset = utcOffset,
        isReadOnly = isReadOnly,
        isValid = if (signature == null) isValid else null,
        eventType = eventType,
        planId = planId,
        plannedCarbs = plannedCarbs,
        plannedInsulin = plannedInsulin,
        insulinMinutesBefore = insulinMinutesBefore,
        mealAlarm = mealAlarm,
        planStatus = JsonPrimitive(status.name),
        planRevision = JsonPrimitive(revision),
        executedBolusId = executedBolusId,
        executedCarbsId = executedCarbsId,
        planStatusReason = statusReason,
        planExecutedAt = executedAt,
        planMealTimestamp = mealTimestamp,
        planMealUtcOffset = mealUtcOffset,
        planSignature = signature,
        planDeleted = if (signature != null) !isValid else null
    )
}

@OptIn(ExperimentalUuidApi::class)
private fun isValidPlan(planId: String, mealTime: Long, carbs: Int, insulin: Double, minutesBefore: Int, revision: Int): Boolean =
    Uuid.parseOrNull(planId)?.toString() == planId &&
        mealTime > minutesBefore.minutes.inWholeMilliseconds &&
        carbs >= 0 && insulin.isFinite() && insulin >= 0.0 && (carbs > 0 || insulin > 0.0) &&
        minutesBefore >= 0 && revision > 0
