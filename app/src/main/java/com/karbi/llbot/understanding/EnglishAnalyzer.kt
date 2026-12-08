package com.karbi.llbot.understanding

import com.karbi.llbot.data.KarbiRepository
import com.karbi.llbot.model.*

/**
 * Layer 1 — Pure Offline Classical English Parser (Zero LLM, <10ms).
 * Handles contractions, silent-e lemmatization, imperatives, questions, modals,
 * prepositional roles (from/for/by/with/at/in/inside), and dative recipients.
 */
class EnglishAnalyzer(private val repo: KarbiRepository) {

    private val contractions = mapOf(
        "didn't" to "did not", "don't" to "do not", "doesn't" to "does not",
        "won't" to "will not", "can't" to "can not", "cannot" to "can not",
        "isn't" to "is not", "aren't" to "are not", "i'm" to "i am",
        "you're" to "you are", "he's" to "he is", "she's" to "she is",
        "we're" to "we are", "they're" to "they are"
    )

    private val stopWords = setOf(
        "did","do","does","not","no","to","at","in","on","inside","from","for","of",
        "the","a","an","am","is","are","was","were","has","had","will","please",
        "can","must","should","by","with","some","under"
    )

    private val numberWords = mapOf(
        "one" to 1, "two" to 2, "three" to 3, "four" to 4, "five" to 5,
        "six" to 6, "seven" to 7, "eight" to 8, "nine" to 9, "ten" to 10
    )

    private val possessives = setOf("my","your","his","her","our","their")
    private val pronouns = setOf("i","you","he","she","we","they")
    private val objPronouns = setOf("me","him","her","us","them")
    private val places = setOf("market","school","home","house","office","hospital","village","town","diphu","guwahati","room","forest","hill","river","field","garden","road","path","city","world","bank")

    fun analyze(rawText: String, detectedLang: InputLanguage): MeaningFrame {
        val tables = repo.englishTables
        var normalized = rawText.trim().lowercase()
        contractions.forEach { (k, v) -> normalized = normalized.replace(k, v) }

        val rawTokens = normalized
            .replace(Regex("[^a-z0-9\\s']"), " ")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }

        val mapped = rawTokens.map { tok ->
            tables.synonyms[tok] ?: tables.irregPast[tok] ?: tables.ingFix[tok] ?: lemmatize(tok)
        }

        val whWord = mapped.firstOrNull { it in tables.whWords.keys }
        val isNegImperative = (rawTokens.size >= 2 && rawTokens[0] == "do" && rawTokens[1] == "not") ||
            rawTokens.firstOrNull() == "never"
        val isQuestion = !isNegImperative && (
            rawText.trim().endsWith("?") ||
                whWord != null ||
                rawTokens.firstOrNull() in setOf("did","do","does","is","are","was","were","has","have","had","will","can","should")
            )

        val mood = when {
            whWord != null -> Mood.WH_QUESTION
            isNegImperative -> Mood.IMPERATIVE
            isQuestion -> Mood.YES_NO_QUESTION
            else -> Mood.STATEMENT
        }

        val polarity = if ("not" in rawTokens || "no" in rawTokens || "never" in rawTokens) Polarity.NEGATIVE else Polarity.POSITIVE
        val modal = when {
            "can" in rawTokens -> ModalType.CAN
            "must" in rawTokens || "should" in rawTokens -> ModalType.MUST
            else -> ModalType.NONE
        }
        val hasRegularPastEd = rawTokens.any { tok ->
            tok.endsWith("ed") && tok.length > 3 && tok !in stopWords &&
                repo.findTier1VerbByEnglish(lemmatize(tok)) != null
        }
        val hasPastBe = "was" in rawTokens || "were" in rawTokens
        val hasAnyBe = hasPastBe || "am" in rawTokens || "is" in rawTokens || "are" in rawTokens || "be" in rawTokens
        val hasIng = rawTokens.any { it.endsWith("ing") }
        val hasHaveAux = ("have" in rawTokens || "has" in rawTokens || "had" in rawTokens) &&
            (hasRegularPastEd || rawTokens.any { it in tables.irregPast.keys && it != "had" })
        val isPassive = hasAnyBe && (hasRegularPastEd || rawTokens.any { it in tables.irregPast.keys })
        val aspect = when {
            hasHaveAux -> Aspect.PRESENT_PERFECT
            hasPastBe && hasIng -> Aspect.PAST_CONTINUOUS
            "will" in rawTokens || "shall" in rawTokens -> Aspect.FUTURE
            isPassive && !hasPastBe && hasIng -> Aspect.PROGRESSIVE
            isPassive && !hasPastBe -> Aspect.SIMPLE
            "did" in rawTokens || hasPastBe ||
                rawTokens.any { it in tables.irregPast.keys } || hasRegularPastEd -> Aspect.COMPLETED_PAST
            hasIng -> Aspect.PROGRESSIVE
            else -> Aspect.SIMPLE
        }

        val timeAdverb = mapped.firstOrNull { it in tables.timeAdverbs.keys && it != "there" && it != "here" }
            ?: mapped.firstOrNull { it in tables.timeAdverbs.keys }
        val isInside = "inside" in rawTokens
        val hasStaticLocPrep = rawTokens.any { it == "at" || it == "in" }

        var instrument: String? = null
        var fromLoc: String? = null
        var forBen: String? = null
        var forBenPoss: String? = null
        var spatialLoc: String? = null
        var locPostposition: String? = null

        for (i in 0 until mapped.size - 1) {
            if (rawTokens[i] in setOf("by", "with") && instrument == null) {
                val rest = mapped.drop(i + 1).filter { it !in setOf("a","an","the") }
                if (rest.isNotEmpty()) {
                    val bi = if (rest.size > 1) "${rest[0]} ${rest[1]}" else null
                    instrument = if (bi != null && repo.hasEnglishKey(bi)) bi else rest[0]
                }
            }
            if (rawTokens[i] in setOf("on", "under", "inside") && spatialLoc == null) {
                val rest = mapped.drop(i + 1).filter { it !in setOf("a","an","the") }
                if (rest.isNotEmpty()) {
                    spatialLoc = rest[0]
                    locPostposition = when (rawTokens[i]) {
                        "on" -> "athak"
                        "under" -> "arum"
                        else -> "arlo"
                    }
                }
            }
            if (rawTokens[i] == "from" && fromLoc == null) {
                val rest = mapped.drop(i + 1).filter { it !in setOf("a","an","the") }
                if (rest.isNotEmpty()) {
                    val bi = if (rest.size > 1) "${rest[0]} ${rest[1]}" else null
                    fromLoc = if (bi != null && repo.hasEnglishKey(bi)) bi else rest[0]
                }
            }
            if (rawTokens[i] == "for" && forBen == null) {
                val rest = mapped.drop(i + 1).filter { it !in setOf("a","an","the") }
                if (rest.isNotEmpty()) {
                    if (rest[0] in possessives && rest.size > 1) {
                        forBenPoss = rest[0]
                        val bi = if (rest.size > 2) "${rest[1]} ${rest[2]}" else null
                        forBen = if (bi != null && repo.hasEnglishKey(bi)) bi else rest[1]
                    } else {
                        val bi = if (rest.size > 1) "${rest[0]} ${rest[1]}" else null
                        forBen = if (bi != null && repo.hasEnglishKey(bi)) bi else rest[0]
                    }
                }
            }
        }

        val verbIdx = mapped.indexOfFirst { tok ->
            tok !in stopWords && tok !in pronouns && tok !in possessives &&
                !(hasHaveAux && tok == "have") &&
                tok != whWord && tok != timeAdverb && tok !in places && tok != instrument &&
                repo.findTier1VerbByEnglish(tok) != null
        }
        var mainVerb = if (verbIdx >= 0) mapped[verbIdx] else null

        val adjIdx = if (mainVerb == null || mainVerb == "feel") {
            mapped.indexOfFirst { tok ->
                tok !in stopWords && tok !in pronouns && tok !in possessives &&
                    repo.findTier1AdjByEnglish(tok) != null
            }
        } else -1
        val predicateAdj = if (adjIdx >= 0) mapped[adjIdx] else null
        if (mainVerb == "feel" && predicateAdj != null) mainVerb = null

        val subjPronoun = mapped.firstOrNull { it in pronouns }
        var subjPossessive: String? = null
        var subjNoun: String? = null
        val bnd = when {
            verbIdx >= 0 -> verbIdx
            adjIdx >= 0 -> adjIdx
            else -> mapped.size
        }
        if (subjPronoun == null) {
            var i = 0
            while (i < bnd) {
                val t = mapped[i]
                if (t in possessives && subjPossessive == null) {
                    subjPossessive = t
                } else if (t !in stopWords && t != whWord && t != timeAdverb && t != spatialLoc && subjNoun == null) {
                    val bi = if (i + 1 < bnd) "$t ${mapped[i + 1]}" else null
                    if (bi != null && repo.hasEnglishKey(bi)) {
                        subjNoun = bi
                        i++
                    } else {
                        subjNoun = t
                    }
                }
                i++
            }
        }

        val location = spatialLoc ?: mapped.firstOrNull { it in places && it != subjNoun }
        val hasCopula = rawTokens.any { it in setOf("am", "is", "are", "was", "were") }
        val hasLocTarget = whWord == "where" || location != null || timeAdverb in setOf("here", "there", "outside")
        if (mainVerb == null && predicateAdj == null && hasCopula && hasLocTarget && (subjPronoun != null || subjNoun != null)) {
            mainVerb = "stay"
        }
        val isPolite = "please" in rawTokens
        val finalMood = if (mood == Mood.STATEMENT && mainVerb != null && subjPronoun == null && subjNoun == null &&
            (isPolite || verbIdx == 0)
        ) Mood.IMPERATIVE else mood
        if (mainVerb == "rain" && subjPronoun == null && subjNoun == null) {
            subjNoun = "rain"
        }
        var recipient: String? = null
        var objPossessive: String? = null
        var objCount: Int? = null
        var objNoun: String? = null

        val startObj = if (verbIdx >= 0) verbIdx + 1 else 0
        var oi = startObj
        while (oi < mapped.size) {
            val t = mapped[oi]
            val num = t.toIntOrNull() ?: numberWords[t]
            if (num != null && objCount == null) objCount = num
            else if (t in objPronouns && recipient == null && t != instrument) recipient = t
            else if (t in possessives && objPossessive == null && t != forBenPoss) objPossessive = t
            else if (t !in stopWords && t !in pronouns && t != whWord && t != timeAdverb &&
                t != location && t != fromLoc && t != forBen && t != instrument &&
                t != mainVerb && t != predicateAdj && t != subjNoun && objNoun == null
            ) {
                val next = if (oi + 1 < mapped.size) mapped[oi + 1] else null
                val bi = if (next != null && next !in stopWords && next !in pronouns && next != timeAdverb && next != location) "$t $next" else null
                if (bi != null && repo.hasEnglishKey(bi)) {
                    objNoun = bi
                    oi++
                } else {
                    objNoun = t
                }
            }
            oi++
        }

        val degree = if (Regex("\\b(too much|very much|a lot)\\b", RegexOption.IGNORE_CASE).containsMatchIn(rawText)) "ong" else null

        return MeaningFrame(
            rawText = rawText,
            detectedLanguage = detectedLang,
            parserLayer = "Layer1-OfflineClassical",
            mood = finalMood,
            polarity = polarity,
            aspect = aspect,
            modal = modal,
            whWord = whWord,
            timeAdverb = timeAdverb,
            subjectPronoun = subjPronoun,
            subjectPossessive = subjPossessive,
            subjectNoun = subjNoun,
            objPossessive = objPossessive,
            objCount = objCount,
            obj = objNoun,
            recipient = recipient,
            location = location,
            isInsideLocation = isInside,
            hasStaticLocPrep = hasStaticLocPrep,
            fromLocation = fromLoc,
            forBeneficiary = forBen,
            forBeneficiaryPoss = forBenPoss,
            instrument = instrument,
            mainVerb = mainVerb,
            predicateAdj = predicateAdj,
            degreeModifier = degree,
            isPassive = isPassive,
            locPostposition = locPostposition,
            isPolite = isPolite,
            tokens = mapped
        )
    }

    private fun lemmatize(t: String): String {
        if (repo.hasEnglishKey(t)) return t
        if (t.endsWith("ing") && t.length > 5) {
            val s1 = t.dropLast(3)
            if (repo.hasEnglishKey(s1)) return s1
            if (repo.hasEnglishKey(s1 + "e")) return s1 + "e"
            if (s1.length > 2 && s1.last() == s1[s1.length - 2]) {
                val s3 = s1.dropLast(1)
                if (repo.hasEnglishKey(s3)) return s3
            }
            return s1
        }
        if (t.endsWith("ied") && t.length > 4) {
            val sy = t.dropLast(3) + "y"
            if (repo.hasEnglishKey(sy)) return sy
        }
        if (t.endsWith("ed") && t.length > 4) {
            val s1 = t.dropLast(2)
            if (repo.hasEnglishKey(s1)) return s1
            val s2 = t.dropLast(1)
            if (repo.hasEnglishKey(s2)) return s2
            if (s1.length > 2 && s1.last() == s1[s1.length - 2]) {
                val s3 = s1.dropLast(1)
                if (repo.hasEnglishKey(s3)) return s3
            }
            return s1
        }
        if (t.endsWith("ies") && t.length > 4) {
            val sy = t.dropLast(3) + "y"
            if (repo.hasEnglishKey(sy)) return sy
        }
        if (t.endsWith("es") && t.length > 4 && repo.hasEnglishKey(t.dropLast(2))) return t.dropLast(2)
        if (t.endsWith("s") && t.length > 3 && !t.endsWith("ss")) return t.dropLast(1)
        return t
    }
}
