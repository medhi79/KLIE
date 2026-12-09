package com.karbi.llbot.modules

import android.content.Context
import com.karbi.llbot.data.UserCorrection
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ConsolidatedTemplate(
    val enPattern: String,
    val karbiPattern: String,
    val exampleSource: String
)

data class SleepConsolidationReport(
    val templatesCount: Int = 0,
    val wordsCount: Int = 0,
    val lastRun: String = "Never"
)

class SleepConsolidator(context: Context) {

    private val memoryFile = File(context.filesDir, "consolidated_memory.json")
    private val stopwords = setOf("i", "you", "he", "she", "we", "they", "am", "is", "are", "was", "were", "to", "in", "at", "on", "of", "the", "a", "an", "and", "or", "for", "my", "your", "do", "did", "will", "not")

    private val learnedWords = LinkedHashMap<String, String>()
    private val templates = mutableListOf<ConsolidatedTemplate>()
    private var lastRunTimestamp = "Never"

    init {
        loadFromDisk()
    }

    private fun cleanClause(s: String): String =
        s.trim().replace(Regex("[.,?!;:\"]+$"), "").replace(Regex("\\s+"), " ").trim()

    @Synchronized
    fun consolidate(
        corrections: List<UserCorrection>,
        frozenEnglishWords: Set<String>
    ): SleepConsolidationReport {
        val newWords = LinkedHashMap<String, String>()
        val templateMap = LinkedHashMap<String, ConsolidatedTemplate>()

        // Phase 1: Single-word fixes -> learned vocabulary (never overwriting frozen Tier-1)
        for (c in corrections) {
            val enClean = cleanClause(c.sourceText)
            val enToks = enClean.split(" ").filter { it.isNotBlank() }
            val kaClean = cleanClause(c.correctedKarbi)
            if (enToks.size == 1 && kaClean.isNotBlank()) {
                val key = enToks[0].lowercase(Locale.ROOT)
                if (key !in frozenEnglishWords && key !in stopwords) {
                    newWords.putIfAbsent(key, kaClean)
                }
            }
        }

        // Phase 2: Shared proper-noun / loanword slot induction (e.g., "I am going to Hamren" -> "Ne Hamren dam bom")
        for (c in corrections) {
            val enToks = cleanClause(c.sourceText).split(" ").filter { it.isNotBlank() }
            val kaToks = cleanClause(c.correctedKarbi).split(" ").filter { it.isNotBlank() }
            if (enToks.size < 2 || kaToks.size < 2) continue
            for (i in enToks.indices) {
                val et = enToks[i]
                val etLow = et.lowercase(Locale.ROOT)
                if (etLow.length < 3 || etLow in stopwords) continue
                val kaIdx = kaToks.indexOfFirst { it.equals(et, ignoreCase = true) }
                if (kaIdx != -1) {
                    val enPat = enToks.mapIndexed { idx, w -> if (idx == i) "{SLOT}" else w.lowercase(Locale.ROOT) }.joinToString(" ")
                    val kaPat = kaToks.mapIndexed { idx, w -> if (idx == kaIdx) "{SLOT}" else w }.joinToString(" ")
                    templateMap.putIfAbsent(enPat, ConsolidatedTemplate(enPat, kaPat, c.sourceText))
                }
            }
        }

        // Phase 3: Pairwise contrastive induction (two corrections differing by 1 slot -> general template + roots)
        val parsed = corrections.map { c ->
            Triple(
                c,
                cleanClause(c.sourceText).split(" ").filter { it.isNotBlank() },
                cleanClause(c.correctedKarbi).split(" ").filter { it.isNotBlank() }
            )
        }
        for (a in parsed.indices) {
            val (ca, enA, kaA) = parsed[a]
            if (enA.size < 2 || kaA.size < 2) continue
            for (b in a + 1 until parsed.size) {
                val (_, enB, kaB) = parsed[b]
                if (enA.size != enB.size || kaA.size != kaB.size) continue
                val enDiffs = enA.indices.filter { !enA[it].equals(enB[it], ignoreCase = true) }
                val kaDiffs = kaA.indices.filter { !kaA[it].equals(kaB[it], ignoreCase = true) }
                if (enDiffs.size == 1 && kaDiffs.size == 1) {
                    val ei = enDiffs[0]; val ki = kaDiffs[0]
                    val enPat = enA.mapIndexed { idx, w -> if (idx == ei) "{SLOT}" else w.lowercase(Locale.ROOT) }.joinToString(" ")
                    val kaPat = kaA.mapIndexed { idx, w -> if (idx == ki) "{SLOT}" else w }.joinToString(" ")
                    templateMap.putIfAbsent(enPat, ConsolidatedTemplate(enPat, kaPat, ca.sourceText))

                    val wA = enA[ei].lowercase(Locale.ROOT); val wB = enB[ei].lowercase(Locale.ROOT)
                    if (wA !in frozenEnglishWords && wA !in stopwords) newWords.putIfAbsent(wA, kaA[ki])
                    if (wB !in frozenEnglishWords && wB !in stopwords) newWords.putIfAbsent(wB, kaB[ki])
                }
            }
        }

        learnedWords.clear()
        learnedWords.putAll(newWords)
        templates.clear()
        templates.addAll(templateMap.values)
        lastRunTimestamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        saveToDisk()
        return getReport()
    }

    @Synchronized
    fun lookupWord(englishWord: String): String? = learnedWords[englishWord.trim().lowercase(Locale.ROOT)]

    @Synchronized
    fun matchTemplate(
        rawInput: String,
        slotTranslator: (String) -> String?
    ): Pair<String, ConsolidatedTemplate>? {
        val cleaned = cleanClause(rawInput)
        val lowered = cleaned.lowercase(Locale.ROOT)
        if (lowered.isEmpty()) return null

        for (tpl in templates) {
            val parts = tpl.enPattern.split("{SLOT}")
            if (parts.size != 2) continue
            val prefix = parts[0]
            val suffix = parts[1]
            if (lowered.startsWith(prefix) && lowered.endsWith(suffix) && lowered.length > prefix.length + suffix.length) {
                val rawSlot = cleaned.substring(prefix.length, cleaned.length - suffix.length).trim()
                if (rawSlot.isEmpty() || rawSlot.split(" ").size > 3) continue
                val resolvedSlot = if (rawSlot.first().isUpperCase()) {
                    slotTranslator(rawSlot.lowercase(Locale.ROOT)) ?: rawSlot
                } else {
                    slotTranslator(rawSlot.lowercase(Locale.ROOT)) ?: lookupWord(rawSlot) ?: rawSlot
                }
                val out = tpl.karbiPattern.replace("{SLOT}", resolvedSlot).replace(Regex("\\s+"), " ").trim()
                val punctuated = if (rawInput.trim().endsWith("?")) "${out.trimEnd('.', '?')}?" else "${out.trimEnd('.', '?')}."
                return punctuated to tpl
            }
        }
        return null
    }

    @Synchronized
    fun getReport(): SleepConsolidationReport =
        SleepConsolidationReport(templates.size, learnedWords.size, lastRunTimestamp)

    private fun saveToDisk() {
        val root = JSONObject().apply {
            put("last_run", lastRunTimestamp)
            val wObj = JSONObject()
            for ((k, v) in learnedWords) wObj.put(k, v)
            put("learned_words", wObj)
            val tArr = JSONArray()
            for (t in templates) {
                tArr.put(JSONObject().apply {
                    put("en_pattern", t.enPattern)
                    put("karbi_pattern", t.karbiPattern)
                    put("example_source", t.exampleSource)
                })
            }
            put("templates", tArr)
        }
        memoryFile.writeText(root.toString(2), Charsets.UTF_8)
    }

    private fun loadFromDisk() {
        if (!memoryFile.exists()) return
        runCatching {
            val root = JSONObject(memoryFile.readText(Charsets.UTF_8))
            lastRunTimestamp = root.optString("last_run", "Never")
            root.optJSONObject("learned_words")?.let { wObj ->
                for (k in wObj.keys()) learnedWords[k] = wObj.getString(k)
            }
            root.optJSONArray("templates")?.let { tArr ->
                for (i in 0 until tArr.length()) {
                    val o = tArr.getJSONObject(i)
                    templates.add(
                        ConsolidatedTemplate(
                            o.getString("en_pattern"),
                            o.getString("karbi_pattern"),
                            o.optString("example_source", "")
                        )
                    )
                }
            }
        }
    }
}
