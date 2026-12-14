package app.aaps.database.persistence.converters

import app.aaps.core.data.model.IDs
import app.aaps.core.data.model.PT
import kotlin.test.Test
import kotlin.test.assertEquals

class PlannedTreatmentExtensionTest {

    @Test
    fun roundTripKeepsMealDetailsAndEachKindOfTreatmentLink() {
        val plan = PT(
            mealTimestamp = 1_800_000_000_000L,
            utcOffset = -18_000_000,
            plannedCarbs = 60,
            plannedInsulin = 3.25,
            insulinMinutesBefore = 15,
            mealAlarm = true,
            status = PT.Status.PARTIAL,
            executedBolusId = PT.TreatmentLink(localId = 12L),
            executedCarbsId = PT.TreatmentLink(nightscoutId = "ns-carbs"),
            statusReason = "Test reason",
            executedAt = 1_799_999_100_000L,
            revision = 4,
            isValid = false,
            ids = IDs(nightscoutSystemId = "ns-system", nightscoutId = "ns-plan")
        )

        assertEquals(plan, plan.toDb().fromDb())
    }

    @Test
    fun roundTripKeepsUnlinkedPlansUnlinked() {
        val plan = PT(mealTimestamp = 1_800_000_000_000L, plannedCarbs = 0, plannedInsulin = 3.25)
        assertEquals(plan, plan.toDb().fromDb())
    }
}
