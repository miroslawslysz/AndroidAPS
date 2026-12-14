package app.aaps.database.entities

import androidx.room.ColumnInfo
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import app.aaps.database.entities.embedments.InterfaceIDs
import app.aaps.database.entities.interfaces.DBEntry

internal const val TABLE_PLANNED_TREATMENTS = "plannedTreatments"

@Entity(
    tableName = TABLE_PLANNED_TREATMENTS,
    indices = [Index("planId", unique = true), Index("timestamp")]
)
data class PlannedTreatment(
    @PrimaryKey(autoGenerate = true) override var id: Long = 0,
    val planId: String,
    @ColumnInfo(name = "timestamp") val mealTimestamp: Long,
    val utcOffset: Long,
    val plannedCarbs: Int,
    val plannedInsulin: Double,
    val insulinMinutesBefore: Int,
    val mealAlarm: Boolean,
    val status: Status,
    val executedBolusLocalId: Long?,
    val executedBolusNsId: String?,
    val executedCarbsLocalId: Long?,
    val executedCarbsNsId: String?,
    val statusReason: String?,
    val executedAt: Long?,
    val revision: Int,
    val isValid: Boolean,
    @Embedded val interfaceIDs: InterfaceIDs?,
    @ColumnInfo(defaultValue = "0") val publishedRevision: Int = 0
) : DBEntry {

    enum class Status { PLANNED, EXECUTING, EXECUTED, PARTIAL, FAILED, SKIPPED, CANCELLED }
}
