package com.karbi.llbot.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.Normalizer

data class UserCorrection(
    val sourceText: String,
    val correctedKarbi: String,
    val originalKarbi: String = "",
    val timestampMs: Long = System.currentTimeMillis()
)

class UserCorrectionStore(private val context: Context) {

    private val storeFile = File(context.filesDir, "user_corrections.json")

    fun normalize(text: String): String {
        val nfd = Normalizer.normalize(text.trim(), Normalizer.Form.NFD)
        val noAccents = nfd.replace(Regex("[\\u0300-\\u036f]"), "")
        return noAccents.lowercase()
            .replace(Regex("[.,?!;:\"()\\u2014\\u2013-]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun loadAll(): List<UserCorrection> {
        if (!storeFile.exists()) return emptyList()
        return runCatching {
            val arr = JSONArray(storeFile.readText(Charsets.UTF_8))
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val src = o.optString("sourceText", "").trim()
                    val karbi = o.optString("correctedKarbi", "").trim()
                    if (src.isNotEmpty() && karbi.isNotEmpty()) {
                        add(
                            UserCorrection(
                                sourceText = src,
                                correctedKarbi = karbi,
                                originalKarbi = o.optString("originalKarbi", ""),
                                timestampMs = o.optLong("timestampMs", System.currentTimeMillis())
                            )
                        )
                    }
                }
            }
        }.getOrElse { emptyList() }
    }

    fun findOverride(query: String): UserCorrection? {
        val key = normalize(query)
        if (key.isEmpty()) return null
        return loadAll().firstOrNull { normalize(it.sourceText) == key }
    }

    fun saveCorrection(sourceText: String, correctedKarbi: String, originalKarbi: String = ""): List<UserCorrection> {
        val cleanSrc = sourceText.trim()
        val cleanKarbi = correctedKarbi.trim()
        if (cleanSrc.isEmpty() || cleanKarbi.isEmpty()) return loadAll()
        val key = normalize(cleanSrc)
        val current = loadAll().filterNot { normalize(it.sourceText) == key }.toMutableList()
        current.add(
            0,
            UserCorrection(
                sourceText = cleanSrc,
                correctedKarbi = cleanKarbi,
                originalKarbi = originalKarbi.trim(),
                timestampMs = System.currentTimeMillis()
            )
        )
        persist(current)
        return current
    }

    fun deleteCorrection(sourceText: String): List<UserCorrection> {
        val key = normalize(sourceText)
        val updated = loadAll().filterNot { normalize(it.sourceText) == key }
        persist(updated)
        return updated
    }

    fun exportJsonFile(note: String = ""): File {
        val exportDir = File(context.cacheDir, "exports").apply { mkdirs() }
        val outFile = File(exportDir, "karbi_corrections_${System.currentTimeMillis()}.json")
        val items = loadAll()
        val arr = JSONArray()
        for (item in items) {
            arr.put(
                JSONObject().apply {
                    put("source_text", item.sourceText)
                    put("corrected_karbi", item.correctedKarbi)
                    put("original_karbi", item.originalKarbi)
                    put("timestamp_ms", item.timestampMs)
                }
            )
        }
        val payload = JSONObject().apply {
            put("app", "KLIE")
            put("feedback_note", note.trim())
            put("correction_count", items.size)
            put("corrections", arr)
        }
        outFile.writeText(payload.toString(2), Charsets.UTF_8)
        return outFile
    }

    private fun persist(list: List<UserCorrection>) {
        val arr = JSONArray()
        for (c in list) {
            arr.put(
                JSONObject().apply {
                    put("sourceText", c.sourceText)
                    put("correctedKarbi", c.correctedKarbi)
                    put("originalKarbi", c.originalKarbi)
                    put("timestampMs", c.timestampMs)
                }
            )
        }
        storeFile.writeText(arr.toString(2), Charsets.UTF_8)
    }
}
