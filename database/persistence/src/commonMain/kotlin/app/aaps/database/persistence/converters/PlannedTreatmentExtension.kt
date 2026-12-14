package app.aaps.database.persistence.converters

import app.aaps.core.data.model.IDs
import app.aaps.core.data.model.PT
import app.aaps.database.entities.PlannedTreatment

internal fun PlannedTreatment.fromDb(): PT =
    PT(
        planId = planId,
        mealTimestamp = mealTimestamp,
        utcOffset = utcOffset,
        plannedCarbs = plannedCarbs,
        plannedInsulin = plannedInsulin,
        insulinMinutesBefore = insulinMinutesBefore,
        mealAlarm = mealAlarm,
        status = PT.Status.valueOf(status.name),
        executedBolusId = treatmentLink(executedBolusLocalId, executedBolusNsId),
        executedCarbsId = treatmentLink(executedCarbsLocalId, executedCarbsNsId),
        statusReason = statusReason,
        executedAt = executedAt,
        revision = revision,
        isValid = isValid,
        ids = interfaceIDs?.fromDb() ?: IDs()
    )

internal fun PT.toDb(): PlannedTreatment =
    PlannedTreatment(
        planId = planId,
        mealTimestamp = mealTimestamp,
        utcOffset = utcOffset,
        plannedCarbs = plannedCarbs,
        plannedInsulin = plannedInsulin,
        insulinMinutesBefore = insulinMinutesBefore,
        mealAlarm = mealAlarm,
        status = status.toDb(),
        executedBolusLocalId = executedBolusId?.localId,
        executedBolusNsId = executedBolusId?.nightscoutId,
        executedCarbsLocalId = executedCarbsId?.localId,
        executedCarbsNsId = executedCarbsId?.nightscoutId,
        statusReason = statusReason,
        executedAt = executedAt,
        revision = revision,
        isValid = isValid,
        interfaceIDs = ids.toDb()
    )

internal fun PT.Status.toDb(): PlannedTreatment.Status = PlannedTreatment.Status.valueOf(name)

private fun treatmentLink(localId: Long?, nightscoutId: String?): PT.TreatmentLink? =
    if (localId == null && nightscoutId == null) null else PT.TreatmentLink(localId, nightscoutId)
