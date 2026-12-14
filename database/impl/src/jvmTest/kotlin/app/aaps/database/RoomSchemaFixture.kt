package app.aaps.database

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/** Rebuild a Room export as a real database file at [version], with the supplied [rows] in it. */
internal fun createDatabaseFromSchema(path: String, version: Int, rows: SQLiteConnection.() -> Unit) {
    val schema = File("src/androidDeviceTest/assets/app.aaps.database.AppDatabase/$version.json")
    check(schema.exists()) { "No exported schema at ${schema.absolutePath}" }
    val database = Json.parseToJsonElement(schema.readText()).jsonObject.getValue("database").jsonObject
    check(database.getValue("version").jsonPrimitive.content == version.toString())
    BundledSQLiteDriver().open(path).use { connection ->
        database.getValue("entities").jsonArray.forEach { entity ->
            val table = entity.jsonObject.getValue("tableName").jsonPrimitive.content
            fun sql(statement: String) = statement.replace("\${TABLE_NAME}", table)
            connection.execSQL(sql(entity.jsonObject.getValue("createSql").jsonPrimitive.content))
            entity.jsonObject["indices"]?.jsonArray?.forEach { index ->
                connection.execSQL(sql(index.jsonObject.getValue("createSql").jsonPrimitive.content))
            }
        }
        database.getValue("setupQueries").jsonArray.forEach { connection.execSQL(it.jsonPrimitive.content) }
        connection.rows()
        connection.execSQL("PRAGMA user_version = $version")
    }
}
