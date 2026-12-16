package com.jyhklam.voi2tx.data

import android.database.sqlite.SQLiteDatabase
import com.jyhklam.voi2tx.data.db.Voi2TxDatabase
import org.json.JSONObject
import java.io.File

/** Recreates a database exactly as the given app version created it, from app/schemas. */
fun createFromSchema(file: File, version: Int, fill: (SQLiteDatabase) -> Unit) {
    val schema = File("schemas/${Voi2TxDatabase::class.java.name}/$version.json")
    val database = JSONObject(schema.readText()).getJSONObject("database")
    file.parentFile?.mkdirs()
    file.delete()
    SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
        val entities = database.getJSONArray("entities")
        for (i in 0 until entities.length()) {
            val entity = entities.getJSONObject(i)
            val table = entity.getString("tableName")
            db.execSQL(entity.getString("createSql").replace("\${TABLE_NAME}", table))
            val indices = entity.optJSONArray("indices") ?: continue
            for (j in 0 until indices.length()) {
                db.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", table))
            }
        }
        val setup = database.getJSONArray("setupQueries")
        for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
        db.version = version
        fill(db)
    }
}
