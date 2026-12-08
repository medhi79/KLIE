package com.medhi79.klie.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class TranslationMatch(
    val english: String,
    val karbi: String,
    val sourceLabel: String,
    val latencyMs: Long,
    val isVerifiedDb: Boolean
)

data class LexiconEntry(
    val id: Int,
    val english: String,
    val karbi: String,
    val assamese: String,
    val pos: String,
    val source: String
)

class KlieDatabaseHelper(private val context: Context) :
    SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    companion object {
        const val DB_NAME = "klie_linguistic.db"
        const val DB_VERSION = 1
    }

    init {
        val dbFile = context.getDatabasePath(DB_NAME)
        if (!dbFile.exists() || dbFile.length() == 0L) {
            dbFile.parentFile?.mkdirs()
            context.assets.open(DB_NAME).use { input ->
                dbFile.outputStream().use { output -> input.copyTo(output) }
            }
        }
    }

    override fun onCreate(db: SQLiteDatabase) {}
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    fun lookupExactOrVerified(queryText: String, englishToKarbi: Boolean): TranslationMatch? {
        val start = System.nanoTime()
        val clean = queryText.trim().lowercase()
        if (clean.isEmpty()) return null
        val db = readableDatabase

        val corrCol = if (englishToKarbi) "LOWER(english) = ?" else "LOWER(karbi_verified) = ?"
        db.rawQuery("SELECT english, karbi_verified FROM user_corrections WHERE $corrCol LIMIT 1", arrayOf(clean)).use { c ->
            if (c.moveToFirst()) {
                return TranslationMatch(c.getString(0), c.getString(1), "User Verified Override", maxOf(1L, (System.nanoTime() - start) / 1_000_000L), true)
            }
        }

        val sentCol = if (englishToKarbi) "LOWER(english) = ?" else "LOWER(karbi) = ?"
        db.rawQuery("SELECT english, karbi, frame_tag FROM parallel_sentences WHERE $sentCol LIMIT 1", arrayOf(clean)).use { c ->
            if (c.moveToFirst()) {
                return TranslationMatch(c.getString(0), c.getString(1), "Verified DB (${c.getString(2)})", maxOf(1L, (System.nanoTime() - start) / 1_000_000L), true)
            }
        }

        val lexCol = if (englishToKarbi) "LOWER(english) = ?" else "LOWER(karbi) = ?"
        db.rawQuery("SELECT english, karbi, pos FROM lexicon WHERE $lexCol LIMIT 1", arrayOf(clean)).use { c ->
            if (c.moveToFirst()) {
                return TranslationMatch(c.getString(0), c.getString(1), "KLIE Lexicon [${c.getString(2)}]", maxOf(1L, (System.nanoTime() - start) / 1_000_000L), true)
            }
        }
        return null
    }

    fun searchLexicon(query: String, limit: Int = 80): List<LexiconEntry> {
        val results = mutableListOf<LexiconEntry>()
        val q = query.trim().lowercase()
        val cursor = if (q.isEmpty()) {
            readableDatabase.rawQuery("SELECT id, english, karbi, assamese, pos, source FROM lexicon ORDER BY english ASC LIMIT ?", arrayOf(limit.toString()))
        } else {
            readableDatabase.rawQuery(
                "SELECT id, english, karbi, assamese, pos, source FROM lexicon WHERE LOWER(english) LIKE ? OR LOWER(karbi) LIKE ? ORDER BY LENGTH(english) ASC LIMIT ?",
                arrayOf("%$q%", "%$q%", limit.toString())
            )
        }
        cursor.use { c ->
            while (c.moveToNext()) {
                results.add(LexiconEntry(c.getInt(0), c.getString(1), c.getString(2), c.getString(3) ?: "", c.getString(4) ?: "NOUN", c.getString(5) ?: "klie_repo"))
            }
        }
        return results
    }

    fun getRandomDrills(count: Int = 15): List<Pair<String, String>> {
        val list = mutableListOf<Pair<String, String>>()
        readableDatabase.rawQuery("SELECT english, karbi FROM parallel_sentences ORDER BY RANDOM() LIMIT ?", arrayOf(count.toString())).use { c ->
            while (c.moveToNext()) list.add(c.getString(0) to c.getString(1))
        }
        return list
    }

    fun saveUserCorrection(english: String, karbiVerified: String, rejectedOutput: String = "") {
        val values = ContentValues().apply {
            put("english", english.trim())
            put("karbi_verified", karbiVerified.trim())
            put("rejected_output", rejectedOutput.trim())
            put("error_tag", "manual_fix")
            put("updated_at", System.currentTimeMillis() / 1000L)
        }
        writableDatabase.insertWithOnConflict("user_corrections", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        exportCorrectionsJson()
    }

    fun exportCorrectionsJson(): File {
        val arr = JSONArray()
        readableDatabase.rawQuery("SELECT english, karbi_verified, rejected_output, updated_at FROM user_corrections ORDER BY updated_at DESC", null).use { c ->
            while (c.moveToNext()) {
                arr.put(JSONObject().apply {
                    put("english", c.getString(0))
                    put("karbi_verified", c.getString(1))
                    put("rejected_output", c.getString(2))
                    put("updated_at", c.getLong(3))
                })
            }
        }
        val outFile = File(context.filesDir, "karbi_corrections.json")
        outFile.writeText(arr.toString(2), Charsets.UTF_8)
        return outFile
    }
}
