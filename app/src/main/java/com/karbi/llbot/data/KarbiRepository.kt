package com.karbi.llbot.data

import android.content.Context
import com.karbi.llbot.model.*
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer

class KarbiRepository(private val context: Context) {

    val tier1Lexicon: List<LexiconEntry> by lazy { loadTier1Lexicon() }
    val tier2Historical: List<LexiconEntry> by lazy { loadTier2Archive() }
    val verifiedSentences: List<VerifiedSentence> by lazy { loadVerifiedSentences() }
    val grammarRules: List<GrammarRule> by lazy { loadGrammarRules() }
    val englishTables: EnglishGrammarTables by lazy { loadEnglishTables() }
    val klieTemplates: List<KlieTemplate> by lazy { loadKlieTemplates() }

    private fun extractEnglishKeys(english: String): List<String> {
        val keys = LinkedHashSet<String>()
        val k = normalize(english)
        if (k.isNotEmpty()) keys.add(k)
        val noParenRaw = english.replace(Regex("\\([^)]*\\)"), "")
        val noParen = normalize(noParenRaw)
        if (noParen.isNotEmpty()) keys.add(noParen)
        for (part in noParenRaw.split("/", ",", ";")) {
            val pk = normalize(part)
            if (pk.isNotEmpty()) keys.add(pk)
        }
        return keys.toList()
    }

    private val enIndex: Map<String, LexiconEntry> by lazy {
        val map = LinkedHashMap<String, LexiconEntry>()
        for (entry in tier1Lexicon) {
            for (key in extractEnglishKeys(entry.english)) {
                if (!map.containsKey(key)) map[key] = entry
            }
        }
        map
    }

    private val enVerbIndex: Map<String, LexiconEntry> by lazy {
        val map = LinkedHashMap<String, LexiconEntry>()
        for (entry in tier1Lexicon) {
            if (entry.pos == PartOfSpeech.VERB) {
                for (key in extractEnglishKeys(entry.english)) {
                    if (!map.containsKey(key)) map[key] = entry
                }
            }
        }
        map
    }

    private val enAdjIndex: Map<String, LexiconEntry> by lazy {
        val map = LinkedHashMap<String, LexiconEntry>()
        for (entry in tier1Lexicon) {
            if (entry.pos == PartOfSpeech.ADJ) {
                for (key in extractEnglishKeys(entry.english)) {
                    if (!map.containsKey(key)) map[key] = entry
                }
            }
        }
        map
    }

    private val karbiIndex: Map<String, LexiconEntry> by lazy {
        val map = LinkedHashMap<String, LexiconEntry>()
        for (entry in tier1Lexicon) {
            val k = normalize(entry.karbi)
            if (k.isNotEmpty() && !map.containsKey(k)) map[k] = entry
        }
        map
    }

    private val tier1WordTokens: Set<String> by lazy {
        buildSet {
            for (entry in tier1Lexicon) {
                val norm = normalize(entry.karbi)
                if (norm.isNotBlank()) add(norm)
                for (tok in norm.split(" ")) {
                    if (tok.isNotBlank()) add(tok)
                }
            }
        }
    }

    private val verifiedEnIndex: Map<String, VerifiedSentence> by lazy {
        val map = LinkedHashMap<String, VerifiedSentence>()
        for (s in verifiedSentences) {
            val k = normalize(s.english)
            if (k.isNotEmpty() && !map.containsKey(k)) map[k] = s
        }
        map
    }

    private val verifiedKarbiIndex: Map<String, VerifiedSentence> by lazy {
        val map = LinkedHashMap<String, VerifiedSentence>()
        for (s in verifiedSentences) {
            val k = normalize(s.karbi)
            if (k.isNotEmpty() && !map.containsKey(k)) map[k] = s
        }
        map
    }

    private val grammarSafeTokens = setOf(
        "ne","nang","alang","netum","itum","ilitum","alangtum","nephan","nangphan","laphan","lo","si","bom","bomlo","ji","po","ma",
        "along","arlo","athak","arum","tha","aphan","pensi","pen","un","nangji","nangne","do",
        "ave","kali","anke","bonta","lasi","sita","ansi","pe","pa","che",
        "ke","ka","etlo","ri","ong","keding","angtan","lapen","achar"
    )

    private val quarantinedWords: Set<String> by lazy {
        tier2Historical.map { normalize(it.karbi) }.toSet() - tier1WordTokens - grammarSafeTokens
    }

    fun hasEnglishKey(word: String): Boolean = enIndex.containsKey(normalize(word))

    fun findTier1ByEnglish(englishWord: String): LexiconEntry? {
        val norm = normalize(englishWord)
        val mapped = englishTables.synonyms[norm] ?: norm
        return enIndex[mapped] ?: enIndex[norm]
    }

    fun findTier1VerbByEnglish(englishWord: String): LexiconEntry? {
        val norm = normalize(englishWord)
        val mapped = englishTables.synonyms[norm] ?: norm
        return enVerbIndex[mapped] ?: enVerbIndex[norm]
    }

    fun findTier1AdjByEnglish(englishWord: String): LexiconEntry? {
        val norm = normalize(englishWord)
        val mapped = englishTables.synonyms[norm] ?: norm
        return enAdjIndex[mapped] ?: enAdjIndex[norm]
    }

    fun findTier1ByKarbi(karbiWord: String): LexiconEntry? = karbiIndex[normalize(karbiWord)]

    fun findExactVerifiedSentence(query: String): VerifiedSentence? {
        val norm = normalize(query)
        return verifiedEnIndex[norm] ?: verifiedKarbiIndex[norm]
    }

    fun isQuarantinedHistorical(karbiWord: String): Boolean =
        normalize(karbiWord) in quarantinedWords

    fun normalize(text: String): String {
        val nfd = Normalizer.normalize(text.trim(), Normalizer.Form.NFD)
        val noAccents = nfd.replace(Regex("[\\u0300-\\u036f]"), "")
        return noAccents.lowercase()
            .replace(Regex("[.,?!;:\"()\\u2014\\u2013-]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun readAsset(filename: String): String =
        context.assets.open(filename).bufferedReader().use { it.readText() }

    private fun loadTier1Lexicon(): List<LexiconEntry> {
        val arr = JSONArray(readAsset("tier1_karbi_lexicon.json"))
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val tagsJson = o.optJSONArray("semanticTags")
                val tags = buildList {
                    if (tagsJson != null) for (j in 0 until tagsJson.length()) add(tagsJson.getString(j))
                }
                add(
                    LexiconEntry(
                        id = o.getString("id"),
                        english = o.getString("english"),
                        karbi = o.getString("karbi"),
                        assamese = o.optString("assamese", ""),
                        pos = runCatching { PartOfSpeech.valueOf(o.optString("pos", "UNKNOWN")) }.getOrDefault(PartOfSpeech.UNKNOWN),
                        transitivity = runCatching { Transitivity.valueOf(o.optString("transitivity", "NONE")) }.getOrDefault(Transitivity.NONE),
                        negForm = o.optString("negForm", ""),
                        semanticTags = tags,
                        tier = 1
                    )
                )
            }
        }
    }

    private fun loadTier2Archive(): List<LexiconEntry> {
        val arr = JSONArray(readAsset("tier2_historical_archive.json"))
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                add(LexiconEntry(id = o.getString("id"), english = o.getString("english"), karbi = o.getString("karbi"), tier = 2))
            }
        }
    }

    private fun loadVerifiedSentences(): List<VerifiedSentence> {
        val arr = JSONArray(readAsset("verified_sentences.json"))
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                add(VerifiedSentence(id = o.getString("id"), english = o.getString("english"), karbi = o.getString("karbi"), assamese = o.optString("assamese", ""), intent = o.optString("intent", "statement"), source = o.optString("source", "")))
            }
        }
    }

    private fun loadGrammarRules(): List<GrammarRule> {
        val arr = JSONArray(readAsset("approved_grammar_rules.json"))
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                add(GrammarRule(id = o.getString("id"), category = o.getString("category"), name = o.getString("name"), pattern = o.getString("pattern"), note = o.getString("note")))
            }
        }
    }

    private fun loadKlieTemplates(): List<KlieTemplate> {
        val arr = JSONArray(readAsset("klie_induced_templates.json"))
        return buildList(arr.length()) {
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val slotsJson = o.optJSONArray("slots")
                val slots = buildList {
                    if (slotsJson != null) for (j in 0 until slotsJson.length()) add(slotsJson.getString(j))
                }
                add(KlieTemplate(id = o.getString("id"), enPattern = o.getString("enPattern"), karbiPattern = o.getString("karbiPattern"), slots = slots, source = o.optString("source", "")))
            }
        }
    }

    private fun loadEnglishTables(): EnglishGrammarTables {
        val root = JSONObject(readAsset("english_grammar_tables.json"))
        fun toMap(key: String): Map<String, String> {
            val obj = root.optJSONObject(key) ?: return emptyMap()
            return buildMap { obj.keys().forEach { k -> put(k, obj.getString(k)) } }
        }
        return EnglishGrammarTables(
            irregPast = toMap("irregPast"),
            ingFix = toMap("ingFix"),
            whWords = toMap("whWords"),
            timeAdverbs = toMap("timeAdverbs"),
            synonyms = toMap("synonyms")
        )
    }
}
