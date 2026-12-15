package app.aaps.ui.compose.planDay

import app.aaps.core.data.format.NumberFormatPlatform
import app.aaps.ui.compose.applyPickerDate
import app.aaps.ui.compose.pickerDateMillis
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class PlanDayPresentationTest {

    @Test
    fun datePickerUsesTheCalendarDateWithoutShiftingTheMealToThePreviousDay() {
        val zone = TimeZone.of("America/Los_Angeles")
        val meal = epoch("2026-12-16T04:15:00Z") // December 15 at 20:15 local.
        assertEquals(epoch("2026-12-15T00:00:00Z"), pickerDateMillis(meal, zone))
        assertEquals(epoch("2026-12-17T04:15:00Z"), applyPickerDate(meal, epoch("2026-12-16T00:00:00Z"), zone))
    }

    @Test
    fun reselectingTheSameDatePreservesTheLaterTimeDuringAClockChange() {
        val zone = TimeZone.of("Europe/Warsaw")
        val meal = epoch("2026-10-25T01:30:00Z")
        assertEquals(meal, applyPickerDate(meal, pickerDateMillis(meal, zone), zone))
    }

    @Test
    fun formAndSummaryDisplaySmallPumpDosesIncludingDilutedInsulin() {
        assertEquals("0.025", plannedInsulinFormat.format(0.025, NumberFormatPlatform.SEPARATOR_DOT))
        assertEquals("0.0025", plannedInsulinFormat.format(0.0025, NumberFormatPlatform.SEPARATOR_DOT))
    }

    private fun epoch(isoTime: String): Long = Instant.parse(isoTime).toEpochMilliseconds()
}
