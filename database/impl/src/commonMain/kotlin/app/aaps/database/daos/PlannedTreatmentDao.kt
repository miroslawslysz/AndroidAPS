package app.aaps.database.daos

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import app.aaps.database.entities.PlannedTreatment
import app.aaps.database.entities.TABLE_PLANNED_TREATMENTS

@Dao
internal interface PlannedTreatmentDao {

    @Insert
    suspend fun insert(plans: List<PlannedTreatment>): List<Long>

    @Update
    suspend fun update(plan: PlannedTreatment): Int

    @Query("SELECT * FROM $TABLE_PLANNED_TREATMENTS WHERE planId = :planId")
    suspend fun findByPlanId(planId: String): PlannedTreatment?

    @Query(
        """SELECT * FROM $TABLE_PLANNED_TREATMENTS
           WHERE isValid = 1 AND timestamp >= :from AND timestamp < :until
           AND (:status IS NULL OR status = :status) ORDER BY timestamp, id"""
    )
    suspend fun getBetween(from: Long, until: Long, status: PlannedTreatment.Status?): List<PlannedTreatment>
}
