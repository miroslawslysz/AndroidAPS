package app.aaps.database.plannedtreatment

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

internal fun createPlannedTreatmentsTable(connection: SQLiteConnection) {
    connection.execSQL(
        """CREATE TABLE `plannedTreatments` (
            `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
            `planId` TEXT NOT NULL,
            `timestamp` INTEGER NOT NULL,
            `utcOffset` INTEGER NOT NULL,
            `plannedCarbs` INTEGER NOT NULL,
            `plannedInsulin` REAL NOT NULL,
            `insulinMinutesBefore` INTEGER NOT NULL,
            `mealAlarm` INTEGER NOT NULL,
            `status` TEXT NOT NULL,
            `executedBolusLocalId` INTEGER,
            `executedBolusNsId` TEXT,
            `executedCarbsLocalId` INTEGER,
            `executedCarbsNsId` TEXT,
            `statusReason` TEXT,
            `executedAt` INTEGER,
            `revision` INTEGER NOT NULL,
            `isValid` INTEGER NOT NULL,
            `nightscoutSystemId` TEXT,
            `nightscoutId` TEXT,
            `pumpType` TEXT,
            `pumpSerial` TEXT,
            `temporaryId` INTEGER,
            `pumpId` INTEGER,
            `startId` INTEGER,
            `endId` INTEGER
        )""".trimIndent()
    )
    connection.execSQL("CREATE UNIQUE INDEX `index_plannedTreatments_planId` ON `plannedTreatments` (`planId`)")
    connection.execSQL("CREATE INDEX `index_plannedTreatments_timestamp` ON `plannedTreatments` (`timestamp`)")
}
