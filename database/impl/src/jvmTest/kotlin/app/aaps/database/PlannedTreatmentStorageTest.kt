package app.aaps.database

import androidx.sqlite.SQLiteException
import androidx.sqlite.execSQL
import app.aaps.database.di.JvmAppDatabaseBuilder
import app.aaps.database.di.createCustomIndexes
import app.aaps.database.entities.PlannedTreatment
import app.aaps.database.entities.TABLE_BOLUSES
import app.aaps.database.entities.embedments.InterfaceIDs
import app.aaps.database.plannedtreatment.getPlannedTreatment
import app.aaps.database.plannedtreatment.getPlannedTreatments
import app.aaps.database.plannedtreatment.getPlannedTreatmentsForUpload
import app.aaps.database.plannedtreatment.insertNewPlannedTreatments
import app.aaps.database.plannedtreatment.insertPlannedTreatments
import app.aaps.database.plannedtreatment.invalidatePlannedTreatment
import app.aaps.database.plannedtreatment.markPlannedTreatmentPublished
import app.aaps.database.plannedtreatment.storePlannedTreatmentSnapshot
import app.aaps.database.plannedtreatment.updatePlannedTreatment
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlannedTreatmentStorageTest {

    private val directory = createTempDirectory("aaps-planned-treatment-test")
    private val path = directory.resolve("aaps.db").toString()
    private val repository = JvmAppDatabaseBuilder().provideAppRepository(path)

    @AfterTest
    fun tearDown() {
        repository.close()
        directory.toFile().deleteRecursively()
    }

    @Test
    fun migrationFrom36KeepsTheExistingBolusAndCreatesAnEmptyPlanTable() = runTest {
        createDatabaseFromSchema(path, version = 36) {
            execSQL(
                "INSERT INTO `$TABLE_BOLUSES` (version, dateCreated, isValid, timestamp, utcOffset, amount, type, isBasalInsulin, nightscoutId, " +
                    "insulinLabel, insulinEndTime, insulinPeakTime, concentration) " +
                    "VALUES (1, 0, 1, $MEAL_TIME, 0, 1.5, 'NORMAL', 0, 'old-bolus', 'Test', 18000000, 4500000, 1.0)"
            )
            createCustomIndexes(this)
        }

        val actual = repository.database.bolusDao.getAllBoluses().single()
        assertEquals("old-bolus", actual.interfaceIDs.nightscoutId)
        assertEquals(1.5, actual.amount)
        assertTrue(repository.getPlannedTreatments(0, Long.MAX_VALUE, null).isEmpty())
        assertEquals(1, repository.insertPlannedTreatments(listOf(plan())).size)
    }

    @Test
    fun bulkInsertEmitsOneChangeAndDoesNotCreateActualTreatments() = runTest {
        val pending = plan()
        val completed = plan("b", MEAL_TIME + 1).copy(status = PlannedTreatment.Status.PARTIAL)
        val change = async(start = CoroutineStart.UNDISPATCHED) { repository.changesOfType<PlannedTreatment>().first() }

        val saved = repository.insertPlannedTreatments(listOf(completed, pending))

        assertEquals(saved, change.await())
        assertEquals(listOf(pending.planId, completed.planId), repository.getPlannedTreatments(MEAL_TIME, MEAL_TIME + 2, null).map { it.planId })
        assertEquals(listOf(pending.planId), repository.getPlannedTreatments(MEAL_TIME, MEAL_TIME + 2, PlannedTreatment.Status.PLANNED).map { it.planId })
        assertEquals(listOf(pending.planId), repository.getPlannedTreatments(MEAL_TIME, MEAL_TIME + 1, null).map { it.planId })
        assertTrue(repository.database.bolusDao.getAllBoluses().isEmpty())
        assertTrue(repository.database.carbsDao.getCarbsFromTime(0).isEmpty())
    }

    @Test
    fun duplicatePlanIdRollsBackTheWholeBatch() = runTest {
        val existing = plan()
        val fresh = plan("b")
        repository.insertPlannedTreatments(listOf(existing))

        assertFailsWith<SQLiteException> { repository.insertPlannedTreatments(listOf(fresh, existing)) }
        assertNull(repository.getPlannedTreatment(fresh.planId))
        assertNotNull(repository.getPlannedTreatment(existing.planId))
    }

    @Test
    fun identicalClientBatchIsIdempotentButConflictingBatchDoesNotInsertAnything() = runTest {
        val existing = plan()
        val another = plan("b")
        val fresh = plan("c")
        assertTrue(repository.insertNewPlannedTreatments(listOf(existing, another)))
        assertTrue(repository.insertNewPlannedTreatments(listOf(existing, another)))
        assertFalse(repository.insertNewPlannedTreatments(listOf(existing.copy(plannedCarbs = 30), fresh)))
        assertNull(repository.getPlannedTreatment(fresh.planId))
        assertEquals(2, repository.getPlannedTreatments(0, Long.MAX_VALUE, null).size)
    }

    @Test
    fun anUploadThatFinishesAfterAnEditCannotClearTheNewRevision() = runTest {
        val saved = repository.insertPlannedTreatments(listOf(plan())).single()
        assertTrue(repository.updatePlannedTreatment(saved.copy(plannedCarbs = 30)))
        repository.markPlannedTreatmentPublished(saved.planId, saved.revision)
        val changed = repository.getPlannedTreatmentsForUpload(10).single()
        assertEquals(2, changed.revision)
        repository.markPlannedTreatmentPublished(changed.planId, changed.revision)
        assertTrue(repository.getPlannedTreatmentsForUpload(10).isEmpty())
    }

    @Test
    fun signedPlanSnapshotsDeduplicateAndAnOlderPlanCannotUndoDeletion() = runTest {
        val original = plan()
        val edited = original.copy(revision = 2, plannedInsulin = 2.0)
        val deleted = edited.copy(revision = 3, isValid = false)
        assertTrue(repository.storePlannedTreatmentSnapshot(original))
        assertFalse(repository.storePlannedTreatmentSnapshot(original))
        assertTrue(repository.storePlannedTreatmentSnapshot(edited))
        assertTrue(repository.storePlannedTreatmentSnapshot(deleted))
        assertFalse(repository.storePlannedTreatmentSnapshot(edited))
        assertFalse(assertNotNull(repository.getPlannedTreatment(original.planId)).isValid)
        assertTrue(repository.getPlannedTreatmentsForUpload(10).isEmpty())
    }

    @Test
    fun staleEditsCannotOverwriteOrDeleteAndSoftDeleteRemainsVisibleById() = runTest {
        val saved = repository.insertPlannedTreatments(listOf(plan())).single()
        val firstEdit = async { repository.updatePlannedTreatment(saved.copy(plannedCarbs = 30)) }
        val secondEdit = async { repository.updatePlannedTreatment(saved.copy(plannedCarbs = 40)) }
        assertEquals(1, listOf(firstEdit.await(), secondEdit.await()).count { it })
        val current = assertNotNull(repository.getPlannedTreatment(saved.planId))
        assertEquals(saved.revision + 1, current.revision)
        assertFalse(repository.invalidatePlannedTreatment(saved.planId, saved.revision))

        val change = async(start = CoroutineStart.UNDISPATCHED) { repository.changesOfType<PlannedTreatment>().first() }
        assertTrue(repository.invalidatePlannedTreatment(saved.planId, current.revision))
        val deleted = assertNotNull(repository.getPlannedTreatment(saved.planId))
        assertFalse(deleted.isValid)
        assertEquals(current.revision + 1, deleted.revision)
        assertEquals(deleted, change.await().single())
        assertTrue(repository.getPlannedTreatments(0, Long.MAX_VALUE, null).isEmpty())
        assertFalse(repository.updatePlannedTreatment(current.copy(revision = deleted.revision)))
    }

    private fun plan(id: String = "a", timestamp: Long = MEAL_TIME) = PlannedTreatment(
        planId = "00000000-0000-4000-8000-00000000000$id",
        mealTimestamp = timestamp,
        utcOffset = 0L,
        plannedCarbs = 20,
        plannedInsulin = 1.0,
        insulinMinutesBefore = 10,
        mealAlarm = false,
        status = PlannedTreatment.Status.PLANNED,
        executedBolusLocalId = null,
        executedBolusNsId = null,
        executedCarbsLocalId = null,
        executedCarbsNsId = null,
        statusReason = null,
        executedAt = null,
        revision = 1,
        isValid = true,
        interfaceIDs = InterfaceIDs(nightscoutId = "ns-$id")
    )

    private companion object {

        const val MEAL_TIME = 1_800_000_000_000L
    }
}
