package app.aaps.ui.compose.planDay

import app.aaps.core.data.model.PT
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Instant

class PlannedTreatmentValidatorTest {

    private val validator = PlannedTreatmentValidator({ it.coerceAtMost(3.0) }, { it.coerceAtMost(60) })
    private val plan = PT(mealTimestamp = epoch("2026-03-26T00:05:00Z"), plannedCarbs = 60, plannedInsulin = 3.0)

    @Test
    fun subtractingMoreThanTheMinutesSinceMidnightUsesThePreviousDate() {
        assertEquals(epoch("2026-03-25T23:55:00Z"), plan.bolusTimestamp)
        assertNull(validator.validate(plan, plan.bolusTimestamp - 1))
        assertEquals(PlannedTreatmentValidator.Error.BOLUS_TIME_NOT_FUTURE, validator.validate(plan, plan.bolusTimestamp))
        assertEquals(PlannedTreatmentValidator.Error.BOLUS_TIME_NOT_FUTURE, validator.validate(plan, plan.bolusTimestamp + 1))
    }

    @Test
    fun leadTimeUsesElapsedMinutesWhenTheClockJumpsForward() {
        val springPlan = plan.copy(mealTimestamp = epoch("2026-03-29T01:05:00Z"), utcOffset = 7_200_000L)
        val bolusLocalTime = Instant.fromEpochMilliseconds(springPlan.bolusTimestamp).toLocalDateTime(TimeZone.of("Europe/Warsaw"))
        assertEquals(LocalDateTime(2026, 3, 29, 1, 55), bolusLocalTime)
    }

    @Test
    fun respectsDoseAndCarbLimitsAndAllowsEitherPartOnItsOwn() {
        val now = plan.bolusTimestamp - 1
        assertNull(validator.validate(plan.copy(plannedInsulin = 0.0), now))
        assertNull(validator.validate(plan.copy(plannedCarbs = 0), now))
        assertEquals(PlannedTreatmentValidator.Error.INSULIN_NOT_ALLOWED, validator.validate(plan.copy(plannedInsulin = 3.05), now))
        assertEquals(PlannedTreatmentValidator.Error.CARBS_NOT_ALLOWED, validator.validate(plan.copy(plannedCarbs = 61), now))
    }

    @Test
    fun rejectsInvalidAmountsAndLeadTimes() {
        assertEquals(plan.mealTimestamp, plan.copy(insulinMinutesBefore = 0).bolusTimestamp)
        assertFailsWith<IllegalArgumentException> { plan.copy(insulinMinutesBefore = -1) }
        assertFailsWith<IllegalArgumentException> { plan.copy(plannedCarbs = -1) }
        assertFailsWith<IllegalArgumentException> { plan.copy(plannedInsulin = Double.NaN) }
        assertFailsWith<IllegalArgumentException> { plan.copy(plannedCarbs = 0, plannedInsulin = 0.0) }
    }

    private fun epoch(isoTime: String): Long = Instant.parse(isoTime).toEpochMilliseconds()
}
