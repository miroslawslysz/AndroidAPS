package app.aaps.core.nssdk.mapper

import app.aaps.core.nssdk.localmodel.treatment.NSBolus
import app.aaps.core.nssdk.localmodel.treatment.NSPlannedTreatment
import app.aaps.core.nssdk.nsSdkJson
import app.aaps.core.nssdk.remotemodel.RemoteTreatment
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class PlannedTreatmentMapperTest {

    @Test
    fun roundTripUsesOnlyPlanFieldsAndKeepsBothLinks() {
        val plan = assertIs<NSPlannedTreatment>(wirePlan.toNSTreatment())
        val wire = nsSdkJson.encodeToString(RemoteTreatment.serializer(), assertNotNull(plan.toRemoteTreatment()))
        val fields = nsSdkJson.parseToJsonElement(wire).jsonObject

        assertEquals(JsonPrimitive("planned_treatment"), fields["eventType"])
        assertEquals(JsonPrimitive(2.5), fields["planned_insulin"])
        assertEquals(JsonPrimitive(45), fields["planned_carbs"])
        assertEquals(JsonPrimitive("bs-1"), fields["executed_bolus_id"])
        assertEquals(JsonPrimitive("ca-1"), fields["executed_carbs_id"])
        assertFalse("insulin" in fields)
        assertFalse("carbs" in fields)
        assertEquals(plan, wire.toNSTreatment())
    }

    @Test
    fun invalidPlansAreNotReadAsActualTreatments() {
        for ((key, value) in listOf(
            "plan_id" to JsonPrimitive("not-a-uuid"),
            "planned_carbs" to JsonPrimitive(-1),
            "planned_insulin" to JsonPrimitive(-1.0),
            "insulin_minutes_before" to JsonPrimitive(-1),
            "status" to JsonPrimitive("UNKNOWN"),
            "revision" to JsonPrimitive(0),
            "date" to JsonPrimitive(0),
            "insulin" to JsonPrimitive(2.0),
            "carbs" to JsonPrimitive(45)
        )) {
            val fields = nsSdkJson.parseToJsonElement(wirePlan).jsonObject.toMutableMap()
            fields[key] = value
            assertNull(JsonObject(fields).toString().toNSTreatment(), key)
        }
    }

    @Test
    fun unrelatedStatusAndRevisionFieldsDoNotBreakOrdinaryBoluses() {
        assertIs<NSBolus>(
            """{"date":1800000000000,"eventType":"Correction Bolus","insulin":1.25,"status":{"state":"ok"},"revision":"custom"}""".toNSTreatment()
        )
    }

    private val wirePlan =
        """{"identifier":"plan-ns-id","date":1800000000000,"utcOffset":60,"eventType":"planned_treatment",
           "plan_id":"00000000-0000-4000-8000-000000000001","planned_carbs":45,"planned_insulin":2.5,
           "insulin_minutes_before":10,"meal_alarm":true,"status":"PARTIAL","revision":4,
           "isValid":false,"executed_bolus_id":"bs-1","executed_carbs_id":"ca-1",
           "status_reason":"Test reason","executed_at":1799999400000}"""
}
