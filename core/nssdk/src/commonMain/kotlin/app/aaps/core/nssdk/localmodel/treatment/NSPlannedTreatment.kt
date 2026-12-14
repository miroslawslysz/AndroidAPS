package app.aaps.core.nssdk.localmodel.treatment

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
@SerialName("NSPlannedTreatment")
data class NSPlannedTreatment(
    override var date: Long?,
    override val identifier: String? = null,
    override var utcOffset: Long? = 0L,
    override val srvModified: Long? = null,
    override val srvCreated: Long? = null,
    override val subject: String? = null,
    override var isReadOnly: Boolean = false,
    override val isValid: Boolean = true,
    override var app: String? = null,
    val planId: String,
    val plannedCarbs: Int,
    val plannedInsulin: Double,
    val insulinMinutesBefore: Int,
    val mealAlarm: Boolean,
    val status: Status,
    val revision: Int,
    val executedBolusId: String? = null,
    val executedCarbsId: String? = null,
    val statusReason: String? = null,
    val executedAt: Long? = null,
    val mealTimestamp: Long? = null,
    val mealUtcOffset: Long? = null,
    val signature: String? = null
) : NSTreatment {

    override val eventType get() = EventType.PLANNED_TREATMENT
    override val device get() = null
    override val units get() = null
    override val notes get() = null
    override val pumpId get() = null
    override val endId get() = null
    override val pumpType get() = null
    override val pumpSerial get() = null

    @Serializable
    enum class Status { PLANNED, EXECUTING, EXECUTED, PARTIAL, FAILED, SKIPPED, CANCELLED }
}
