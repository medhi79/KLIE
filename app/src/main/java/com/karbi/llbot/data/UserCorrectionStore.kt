package com.karbi.llbot.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class UserCorrection(
    val sourceText: String,
    val correctedKarbi: String,
    val originalKarbi: String,
    val timestamp: String
)

class UserCorrectionStore(private val context: Context) {

    private val storeFile = File(context.filesDir, "user_corrections.json")

    private fun normalizeKey(text: String): String =
        text.trim()
            .lowercase(Locale.ROOT)
            .replace(Regex("[.,?!;:\"]+"), "")
            .replace(Regex("\\s+"), " ")
            .trim()

    @Synchronized
    fun loadAll(): List<UserCorrection> {
        if (!storeFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(storeFile.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val src = o.optString("source", "").trim()
                    val fixed = o.optString("corrected_karbi", "").trim()
                    if (src.isNotEmpty() && fixed.isNotEmpty()) {
                        add(
                            UserCorrection(
                                sourceText = src,
                                correctedKarbi = fixed,
                                originalKarbi = o.optString("original_karbi", ""),
                                timestamp = o.optString("timestamp", "")
                            )
                        )
                    }
                }
            }
        }.getOrElse { emptyList() }
    }

    @Synchronized
    fun findOverride(input: String): UserCorrection? {
        val key = normalizeKey(input)
        if (key.isEmpty()) return null
        return loadAll().firstOrNull { normalizeKey(it.sourceText) == key }
    }

    @Synchronized
    fun saveCorrection(sourceText: String, correctedKarbi: String, originalKarbi: String = ""): List<UserCorrection> {
        val cleanSource = sourceText.trim()
        val cleanKarbi = correctedKarbi.trim()
        if (cleanSource.isEmpty() || cleanKarbi.isEmpty()) return loadAll()

        val key = normalizeKey(cleanSource)
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        val updated = loadAll().filterNot { normalizeKey(it.sourceText) == key }.toMutableList()
        updated.add(0, UserCorrection(cleanSource, cleanKarbi, originalKarbi.trim(), now))
        writeAll(updated)
        return updated
    }

    @Synchronized
    fun deleteCorrection(sourceText: String): List<UserCorrection> {
        val key = normalizeKey(sourceText)
        val updated = loadAll().filterNot { normalizeKey(it.sourceText) == key }
        writeAll(updated)
        return updated
    }

    @Synchronized
    fun toJsonString(note: String = ""): String {
        val list = loadAll()
        val root = JSONObject().apply {
            put("app", "KLIE")
            put("format_version", 2)
            put("exported_at", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(Date()))
            put("feedback_email", "klie.app.feedback@zohomail.in")
            if (note.isNotBlank()) put("user_note", note.trim())
            put("total_corrections", list.size)
            val arr = JSONArray()
            for (c in list) {
                arr.put(JSONObject().apply {
                    put("source", c.sourceText)
                    put("corrected_karbi", c.correctedKarbi)
                    put("original_karbi", c.originalKarbi)
                    put("timestamp", c.timestamp)
                })
            }
            put("corrections", arr)
        }
        return root.toString(2)
    }

    @Synchronized
    fun importFromJsonString(rawJson: String): Int {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) return 0
        val arr: JSONArray = when {
            trimmed.startsWith("[") -> JSONArray(trimmed)
            else -> JSONObject(trimmed).optJSONArray("corrections") ?: return 0
        }
        val current = loadAll().toMutableList()
        var imported = 0
        val now = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val src = o.optString("source", "").trim()
            val fixed = o.optString("corrected_karbi", "").trim()
            if (src.isEmpty() || fixed.isEmpty()) continue
            val key = normalizeKey(src)
            current.removeAll { normalizeKey(it.sourceText) == key }
            current.add(
                0,
                UserCorrection(
                    sourceText = src,
                    correctedKarbi = fixed,
                    originalKarbi = o.optString("original_karbi", ""),
                    timestamp = o.optString("timestamp", now).ifBlank { now }
                )
            )
            imported++
        }
        if (imported > 0) writeAll(current)
        return imported
    }

    @Synchronized
    fun exportJsonFile(note: String = ""): File {
        val dir = File(context.cacheDir, "feedback").apply { mkdirs() }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val outFile = File(dir, "karbi_corrections_$stamp.json")
        outFile.writeText(toJsonString(note), Charsets.UTF_8)
        return outFile
    }

    private fun writeAll(list: List<UserCorrection>) {
        val arr = JSONArray()
        for (c in list) {
            arr.put(JSONObject().apply {
                put("source", c.sourceText)
                put("corrected_karbi", c.correctedKarbi)
                put("original_karbi", c.originalKarbi)
                put("timestamp", c.timestamp)
            })
        }
        storeFile.writeText(arr.toString(2), Charsets.UTF_8)
    }
}
