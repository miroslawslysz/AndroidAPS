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

    @Query("SELECT * FROM $TABLE_PLANNED_TREATMENTS WHERE publishedRevision < revision ORDER BY id LIMIT :limit")
    suspend fun forUpload(limit: Int): List<PlannedTreatment>

    @Query(
        """UPDATE $TABLE_PLANNED_TREATMENTS SET publishedRevision = :revision, nightscoutId = :planId
           WHERE planId = :planId AND revision = :revision AND publishedRevision < :revision"""
    )
    suspend fun markPublished(planId: String, revision: Int)

    @Query("UPDATE $TABLE_PLANNED_TREATMENTS SET publishedRevision = 0")
    suspend fun resetPublished()

    @Query("UPDATE $TABLE_PLANNED_TREATMENTS SET publishedRevision = 0 WHERE planId = :planId")
    suspend fun resetPublished(planId: String)
}
