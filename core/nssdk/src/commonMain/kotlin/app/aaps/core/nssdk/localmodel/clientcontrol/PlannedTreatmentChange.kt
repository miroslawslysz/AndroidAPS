package app.aaps.core.nssdk.localmodel.clientcontrol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Client requests contain only editable fields, never execution status or links. */
@Serializable
sealed interface PlannedTreatmentChange {

    @Serializable
    @SerialName("create")
    data class Create(val plans: List<Meal>) : PlannedTreatmentChange

    @Serializable
    @SerialName("edit")
    data class Edit(val plan: Meal, val expectedRevision: Int) : PlannedTreatmentChange

    @Serializable
    @SerialName("delete")
    data class Delete(val planId: String, val expectedRevision: Int) : PlannedTreatmentChange

    @Serializable
    data class Meal(
        val planId: String,
        val mealTimestamp: Long,
        val utcOffset: Long,
        val plannedCarbs: Int,
        val plannedInsulin: Double,
        val insulinMinutesBefore: Int,
        val mealAlarm: Boolean
    )
}
