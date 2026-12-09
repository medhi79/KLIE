package com.karbi.llbot.modules

import com.karbi.llbot.model.BotReply
import com.karbi.llbot.model.ModuleTrace

enum class ProvenPos(val label: String) {
    VERB("verb"),
    PLACE_NOUN("place noun"),
    OBJECT_NOUN("noun"),
    ADJECTIVE("adjective"),
    UNPROVEN("unverified word")
}

data class KeptUnseenWord(
    val text: String,
    val pos: ProvenPos
)

data class GrammarFallbackOutput(
    val reply: BotReply,
    val keptWords: List<KeptUnseenWord>,
    val disclaimer: String?
)

class EnglishKarbiGrammarEngine {

    private val contractions = mapOf(
        "i'm" to "i am", "you're" to "you are", "he's" to "he is", "she's" to "she is",
        "it's" to "it is", "we're" to "we are", "they're" to "they are",
        "don't" to "do not", "doesn't" to "does not", "didn't" to "did not",
        "won't" to "will not", "can't" to "can not", "cannot" to "can not",
        "isn't" to "is not", "aren't" to "are not", "wasn't" to "was not", "weren't" to "were not",
        "i'll" to "i will", "you'll" to "you will", "we'll" to "we will", "they'll" to "they will",
        "he'll" to "he will", "she'll" to "she will", "let's" to "let us"
    )

    private val subjectPronouns = mapOf(
        "i" to "Ne", "you" to "Nang", "he" to "Alang", "she" to "Alang",
        "we" to "Netum", "they" to "Alangtum", "it" to "Labangso"
    )

    private val objectPronouns = mapOf(
        "me" to "ne aphan", "him" to "alang aphan", "her" to "alang aphan",
        "us" to "netum aphan", "them" to "alangtum aphan"
    )

    private val possessives = mapOf(
        "my" to "ne", "your" to "nang", "his" to "alang", "her" to "alang",
        "our" to "netum", "their" to "alangtum"
    )

    private val determiners = setOf("the", "a", "an", "this", "that", "these", "those", "some", "any")
    private val placePreps = mapOf(
        "to" to "", "into" to "along", "in" to "along", "at" to "along",
        "on" to "athak", "from" to "pen", "near" to "kung", "with" to "pen"
    )
    private val timeWords = mapOf(
        "now" to "non", "today" to "pini", "yesterday" to "tumi", "tomorrow" to "penap",
        "morning" to "adap", "evening" to "arnam", "night" to "ajo", "always" to "anita"
    )
    private val whWords = mapOf(
        "where" to "konat", "what" to "kopi", "who" to "komat",
        "when" to "konam", "why" to "kopi aphan", "how" to "kopisi"
    )
    private val auxSet = setOf("am", "is", "are", "was", "were", "do", "does", "did", "will", "shall", "can", "could", "must", "should", "have", "has", "had")

    private val irregularPast = mapOf(
        "went" to "go", "ate" to "eat", "came" to "come", "saw" to "see", "gave" to "give",
        "took" to "take", "bought" to "buy", "drank" to "drink", "slept" to "sleep",
        "wrote" to "write", "spoke" to "speak", "told" to "tell", "made" to "make",
        "sent" to "send", "found" to "find", "brought" to "bring", "sat" to "sit",
        "ran" to "run", "heard" to "hear", "knew" to "know", "met" to "meet"
    )

    private val coreVerbs = mapOf(
        "go" to "dam", "come" to "vang", "eat" to "cho", "drink" to "jun", "sleep" to "i",
        "see" to "thek", "look" to "lang", "know" to "thek", "remember" to "chemathadam",
        "give" to "pi", "take" to "en", "buy" to "nam", "read" to "pori", "write" to "tok",
        "speak" to "pu", "say" to "pu", "tell" to "pu", "do" to "klem", "make" to "klem",
        "work" to "kam klem", "study" to "karchu", "learn" to "karchu", "stay" to "do",
        "live" to "do", "want" to "ning hang", "like" to "ning dok", "love" to "inghon",
        "help" to "rap", "call" to "hang", "open" to "ingpu", "close" to "ingkhar",
        "send" to "toi", "sit" to "ingni", "walk" to "dam", "run" to "kat", "wait" to "hong",
        "find" to "long", "cook" to "tun", "bring" to "van", "have" to "do", "be" to "do"
    )

    fun translate(
        input: String,
        lexiconLookup: (String) -> String?
    ): GrammarFallbackOutput? {
        val rawTrim = input.trim()
        if (rawTrim.isEmpty()) return null
        val isQuestion = rawTrim.endsWith("?")
        val expanded = rawTrim
            .replace(Regex("[.,?!;:\"]"), "")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
            .flatMap { tok ->
                val low = tok.lowercase()
                contractions[low]?.split(" ") ?: listOf(tok)
            }
        if (expanded.isEmpty()) return null

        val lower = expanded.map { it.lowercase() }
        val rules = mutableListOf("Last-Option English→Karbi Grammar")
        val roots = mutableListOf<String>()
        val kept = mutableListOf<KeptUnseenWord>()

        var tense = "PRESENT" // PRESENT, PAST, FUTURE, CONTINUOUS, ABILITY, OBLIGATION
        var isNegative = false
        var isYesNoQ = isQuestion
        var whKarbi: String? = null
        var timeKarbi: String? = null
        var subjectKarbi: String? = null
        var verbLemma: String? = null
        var verbRaw: String? = null
        var verbProven = false

        val objectKarbiParts = mutableListOf<String>()
        val placeKarbiParts = mutableListOf<String>()

        var idx = 0
        // 1. Leading WH-word or Yes/No auxiliary
        whWords[lower[idx]]?.let {
            whKarbi = it; isYesNoQ = false; rules.add("WH-Question (${lower[idx]}→$it)"); idx++
        }
        if (idx < lower.size && lower[idx] in auxSet) {
            isYesNoQ = (whKarbi == null)
            applyAuxTense(lower[idx])?.let { tense = it }
            idx++
        }

        // 2. Subject extraction
        if (idx < lower.size) {
            val w = lower[idx]
            when {
                w in subjectPronouns -> {
                    subjectKarbi = subjectPronouns[w]
                    roots.add("$w→${subjectPronouns[w]}")
                    idx++
                }
                w in determiners || w in possessives -> {
                    val det = possessives[w]
                    idx++
                    if (idx < lower.size) {
                        val subjWord = expanded[idx]
                        val tr = lookupNoun(subjWord.lowercase(), lexiconLookup)
                        subjectKarbi = listOfNotNull(det, tr ?: subjWord).joinToString(" ")
                        if (tr == null) kept.add(KeptUnseenWord(subjWord, ProvenPos.OBJECT_NOUN))
                        else roots.add("${subjWord.lowercase()}→$tr")
                        idx++
                    }
                }
                expanded[idx].firstOrNull()?.isUpperCase() == true && idx == 0 && lower.size > 1 -> {
                    val tr = lookupNoun(w, lexiconLookup)
                    subjectKarbi = tr ?: expanded[idx]
                    if (tr == null) kept.add(KeptUnseenWord(expanded[idx], ProvenPos.OBJECT_NOUN))
                    idx++
                }
            }
        }

        // 3. Auxiliary chain & Negation (proves following content word is a VERB)
        var sawModalOrAux = false
        while (idx < lower.size) {
            val w = lower[idx]
            when {
                w == "not" || w == "never" -> { isNegative = true; rules.add("Negation"); idx++ }
                w in auxSet -> {
                    sawModalOrAux = true
                    applyAuxTense(w)?.let { tense = it }
                    idx++
                }
                else -> break
            }
        }

        // 4. Main Verb identification (English grammar proof)
        if (idx < lower.size) {
            val rawTok = expanded[idx]
            val lowTok = lower[idx]
            val (lemma, inferredTense) = lemmatizeEnglishVerb(lowTok)
            if (inferredTense != null && tense == "PRESENT") tense = inferredTense

            // Distinguish "going to <PLACE>" vs "going to <VERB>"
            if (lemma == "go" && lowTok == "going" && idx + 2 < lower.size && lower[idx + 1] == "to") {
                val afterTo = expanded[idx + 2]
                val afterToLow = lower[idx + 2]
                val looksLikePlace = afterTo.first().isUpperCase() || afterToLow in setOf("school", "market", "home", "house", "office", "village", "town", "hospital", "church", "field")
                if (!looksLikePlace && (afterToLow in coreVerbs || lexiconLookup(afterToLow) != null)) {
                    tense = "FUTURE"
                    idx += 2
                    verbRaw = expanded[idx]; verbLemma = lemmatizeEnglishVerb(lower[idx]).first; verbProven = true
                    idx++
                } else {
                    tense = "CONTINUOUS"
                    verbRaw = rawTok; verbLemma = "go"; verbProven = true
                    idx++
                }
            } else if (sawModalOrAux || subjectKarbi != null || lemma in coreVerbs || inferredTense != null) {
                if (lowTok !in timeWords && lowTok !in placePreps) {
                    verbRaw = rawTok; verbLemma = lemma; verbProven = true
                    idx++
                }
            }
        }

        // 5. Post-verb arguments: Prepositional Places, Determiner/Direct Objects, Time Adverbs
        while (idx < lower.size) {
            val rawTok = expanded[idx]
            val lowTok = lower[idx]
            when {
                lowTok in timeWords -> {
                    timeKarbi = timeWords[lowTok]
                    roots.add("$lowTok→$timeKarbi")
                    idx++
                }
                lowTok in placePreps -> {
                    val postp = placePreps[lowTok] ?: ""
                    idx++
                    if (idx < lower.size && (lower[idx] in determiners || lower[idx] in possessives)) {
                        val poss = possessives[lower[idx]]
                        idx++
                        if (idx < lower.size) {
                            val pRaw = expanded[idx]
                            val tr = lookupNoun(lower[idx], lexiconLookup)
                            val phrase = listOfNotNull(poss, tr ?: pRaw, postp.ifEmpty { null }).joinToString(" ")
                            placeKarbiParts.add(phrase)
                            if (tr == null) kept.add(KeptUnseenWord(pRaw, ProvenPos.PLACE_NOUN))
                            else roots.add("${lower[idx]}→$tr")
                            idx++
                        }
                    } else if (idx < lower.size) {
                        val pRaw = expanded[idx]
                        val tr = lookupNoun(lower[idx], lexiconLookup)
                        val phrase = listOfNotNull(tr ?: pRaw, postp.ifEmpty { null }).joinToString(" ")
                        placeKarbiParts.add(phrase)
                        if (tr == null) kept.add(KeptUnseenWord(pRaw, ProvenPos.PLACE_NOUN))
                        else roots.add("${lower[idx]}→$tr")
                        idx++
                    }
                }
                lowTok in objectPronouns -> {
                    objectKarbiParts.add(objectPronouns[lowTok]!!)
                    roots.add("$lowTok→${objectPronouns[lowTok]}")
                    idx++
                }
                lowTok in determiners || lowTok in possessives -> {
                    val poss = possessives[lowTok]
                    idx++
                    if (idx < lower.size) {
                        val nRaw = expanded[idx]
                        val nLow = lower[idx]
                        val tr = lookupNoun(nLow, lexiconLookup)
                        objectKarbiParts.add(listOfNotNull(poss, tr ?: nRaw).joinToString(" "))
                        if (tr == null) kept.add(KeptUnseenWord(nRaw, ProvenPos.OBJECT_NOUN))
                        else roots.add("$nLow→$tr")
                        idx++
                    }
                }
                else -> {
                    val tr = lookupNoun(lowTok, lexiconLookup)
                    if (tr != null) {
                        objectKarbiParts.add(tr)
                        roots.add("$lowTok→$tr")
                    } else if (verbProven) {
                        // Direct argument after a proven verb
                        val pos = if (rawTok.first().isUpperCase()) ProvenPos.PLACE_NOUN else ProvenPos.OBJECT_NOUN
                        objectKarbiParts.add(rawTok)
                        kept.add(KeptUnseenWord(rawTok, pos))
                    } else {
                        objectKarbiParts.add(rawTok)
                        kept.add(KeptUnseenWord(rawTok, ProvenPos.UNPROVEN))
                    }
                    idx++
                }
            }
        }

        if (subjectKarbi == null && verbLemma == null && objectKarbiParts.isEmpty() && placeKarbiParts.isEmpty()) {
            return null
        }

        // 6. Resolve Verb Root + Hills Karbi Tense/Aspect Morphology
        val verbKarbi: String? = verbLemma?.let { lemma ->
            val knownVerb = lexiconLookup(lemma) ?: coreVerbs[lemma]
            val base = if (knownVerb != null) {
                roots.add("$lemma→$knownVerb")
                knownVerb
            } else {
                val keptVerb = verbRaw ?: lemma
                kept.add(KeptUnseenWord(keptVerb, ProvenPos.VERB))
                rules.add("Loanword Verb + Light Verb (klem)")
                "$keptVerb klem"
            }
            applyKarbiMorphology(base, tense, isNegative, rules)
        }

        // 7. Assemble Hills Karbi SOV Clause
        rules.add("SOV Word Order")
        val parts = mutableListOf<String>()
        timeKarbi?.let { parts.add(it) }
        subjectKarbi?.let { parts.add(it) }
        if (placeKarbiParts.isNotEmpty()) parts.add(placeKarbiParts.joinToString(" "))
        if (objectKarbiParts.isNotEmpty()) parts.add(objectKarbiParts.joinToString(" "))
        whKarbi?.let { parts.add(it) }
        verbKarbi?.let { parts.add(it) }
        if (isYesNoQ) {
            parts.add("ma")
            rules.add("Yes/No Particle (ma?)")
        }

        val sentenceRaw = parts.joinToString(" ").replace(Regex("\\s+"), " ").trim()
        if (sentenceRaw.isBlank()) return null
        val capitalized = sentenceRaw.replaceFirstChar { it.uppercaseChar() }
        val finalKarbi = if (isQuestion || isYesNoQ || whKarbi != null) "$capitalized?" else "$capitalized."

        val disclaimer = if (kept.isNotEmpty()) {
            val summary = kept.distinctBy { it.text.lowercase() }
                .joinToString(", ") { "\"${it.text}\" (${it.pos.label})" }
            "Grammar fallback: kept unseen $summary in Karbi SOV order."
        } else null

        val trace = ModuleTrace(
            winningModule = "KLIE Grammar Fallback",
            confidence = if (kept.isEmpty()) 0.80f else 0.68f,
            rulesApplied = rules.distinct(),
            rootsUsed = roots.distinct(),
            missingTier1Words = kept.map { it.text }
        )
        return GrammarFallbackOutput(
            reply = BotReply(karbiText = finalKarbi, englishGloss = rawTrim, trace = trace),
            keptWords = kept,
            disclaimer = disclaimer
        )
    }

    private fun applyAuxTense(aux: String): String? = when (aux) {
        "will", "shall" -> "FUTURE"
        "did", "was", "were", "had" -> "PAST"
        "can", "could" -> "ABILITY"
        "must", "should" -> "OBLIGATION"
        else -> null
    }

    private fun lemmatizeEnglishVerb(token: String): Pair<String, String?> {
        irregularPast[token]?.let { return it to "PAST" }
        if (token.endsWith("ing") && token.length > 4) {
            val stem = token.removeSuffix("ing")
            val candidate = if (stem in coreVerbs) stem else if ("${stem}e" in coreVerbs) "${stem}e" else stem
            return candidate to "CONTINUOUS"
        }
        if (token.endsWith("ed") && token.length > 4) {
            val stem = token.removeSuffix("ed")
            val candidate = if (stem in coreVerbs) stem else if ("${stem}e" in coreVerbs) "${stem}e" else stem
            return candidate to "PAST"
        }
        if (token.endsWith("s") && token.length > 3 && !token.endsWith("ss")) {
            val stem = token.removeSuffix("s")
            if (stem in coreVerbs) return stem to null
        }
        return token to null
    }

    private fun applyKarbiMorphology(base: String, tense: String, neg: Boolean, rules: MutableList<String>): String {
        return when (tense) {
            "FUTURE" -> {
                rules.add(if (neg) "Future Negative (pe)" else "Future Tense (po)")
                if (neg) "$base pe" else "$base po"
            }
            "PAST" -> {
                rules.add(if (neg) "Past Negative (le)" else "Completed Past (-lo)")
                if (neg) "$base le" else if (base.contains(" ")) "$base lo" else "${base}lo"
            }
            "CONTINUOUS" -> {
                rules.add(if (neg) "Continuous Negative (bom-e)" else "Ongoing Aspect (bom)")
                if (neg) "$base bom-e" else "$base bom"
            }
            "ABILITY" -> {
                rules.add(if (neg) "Inability (thekthe)" else "Ability (thek)")
                if (neg) "$base thekthe" else "$base thek"
            }
            "OBLIGATION" -> {
                rules.add(if (neg) "No Obligation (nangne)" else "Obligation (nangji)")
                if (neg) "$base nangne" else "$base nangji"
            }
            else -> {
                if (neg) {
                    rules.add("Present Negative (-e)")
                    "$base-e"
                } else base
            }
        }
    }

    private fun lookupNoun(word: String, lexiconLookup: (String) -> String?): String? {
        lexiconLookup(word)?.let { return it }
        if (word.endsWith("s") && word.length > 3) {
            lexiconLookup(word.removeSuffix("s"))?.let { return it }
        }
        return null
    }
}
