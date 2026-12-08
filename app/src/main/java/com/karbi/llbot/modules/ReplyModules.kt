package com.karbi.llbot.modules

import com.karbi.llbot.data.KarbiRepository
import com.karbi.llbot.memory.SessionMemory
import com.karbi.llbot.model.*
import kotlin.math.sqrt

interface ReplyModule {
    val name: String
    fun generate(frame: MeaningFrame, memory: SessionMemory): BotCandidate?
}

class VerifiedDialogueModule(private val repo: KarbiRepository) : ReplyModule {
    override val name = "VerifiedDialogueModule"

    override fun generate(frame: MeaningFrame, memory: SessionMemory): BotCandidate? {
        val exact = repo.findExactVerifiedSentence(frame.rawText)
        if (exact != null) {
            return BotCandidate(
                moduleName = name,
                karbiText = exact.karbi,
                englishGloss = exact.english,
                score = 1.0f,
                trace = ModuleTrace(name, 1.0f, listOf("Exact Verified Match (${exact.source.ifBlank { exact.id }})"), listOf(exact.karbi))
            )
        }

        val t1Hit = repo.findTier1ByEnglish(frame.rawText) ?: repo.findTier1ByKarbi(frame.rawText)
        if (t1Hit != null) {
            return BotCandidate(
                moduleName = "Tier1LexiconLookup",
                karbiText = t1Hit.karbi,
                englishGloss = t1Hit.english,
                score = 0.96f,
                trace = ModuleTrace("Tier1LexiconLookup", 0.96f, listOf("Direct Tier-1 Word Match (${t1Hit.pos})"), listOf("${t1Hit.english} -> ${t1Hit.karbi}"))
            )
        }

        val qTokens = repo.normalize(frame.rawText).split(" ").filter { it.isNotBlank() }.toSet()
        if (qTokens.size < 2) return null

        var bestScore = 0.0
        var bestSentence: VerifiedSentence? = null
        for (s in repo.verifiedSentences) {
            val sTokens = repo.normalize(s.english).split(" ").filter { it.isNotBlank() }.toSet()
            if (sTokens.isEmpty()) continue
            val cos = qTokens.intersect(sTokens).size / sqrt((qTokens.size * sTokens.size).toDouble())
            if (cos > bestScore) { bestScore = cos; bestSentence = s }
        }

        if (bestSentence != null && bestScore >= 0.88) {
            return BotCandidate(
                moduleName = name,
                karbiText = bestSentence.karbi,
                englishGloss = "Closest verified match (${(bestScore * 100).toInt()}%): ${bestSentence.english}",
                score = bestScore.toFloat(),
                trace = ModuleTrace(name, bestScore.toFloat(), listOf("Verified Similarity Match"), listOf(bestSentence.karbi))
            )
        }
        return null
    }
}

class KlieTemplateModule(private val repo: KarbiRepository) : ReplyModule {
    override val name = "KlieTemplateModule"
    private val pronounMap = mapOf("i" to "Ne", "you" to "Nang", "he" to "Alang", "she" to "Alang", "we" to "Netum")

    override fun generate(frame: MeaningFrame, memory: SessionMemory): BotCandidate? {
        val norm = repo.normalize(frame.rawText)
        for (tpl in repo.klieTemplates) {
            val rx = Regex.escape(tpl.enPattern)
                .replace(Regex.escape("{SUBJ}"), "(i|you|he|she|we)")
                .replace(Regex.escape("{PLACE}"), "([a-z]+)")
                .replace(Regex.escape("{FOOD}"), "([a-z]+)")
            val match = Regex("^${rx.trimEnd('?', '.', '!')}$").find(norm) ?: continue
            var out = tpl.karbiPattern
            val roots = mutableListOf<String>()
            var gIdx = 1
            for (slot in tpl.slots) {
                if (gIdx >= match.groupValues.size) break
                val valEn = match.groupValues[gIdx++]
                val valKa = if (slot == "SUBJ") pronounMap[valEn] ?: valEn else repo.findTier1ByEnglish(valEn)?.karbi ?: return null
                out = out.replace("{$slot}", valKa)
                roots += "$valEn -> $valKa"
            }
            if (!out.contains("{")) {
                return BotCandidate(
                    moduleName = name,
                    karbiText = out.replaceFirstChar { it.uppercase() },
                    englishGloss = frame.rawText,
                    score = 0.90f,
                    trace = ModuleTrace(name, 0.90f, listOf("KLIE Induced Template (${tpl.id})"), roots)
                )
            }
        }
        return null
    }
}

class GrammarComposerModule(private val repo: KarbiRepository) : ReplyModule {
    override val name = "GrammarComposerModule"

    private val pronounMap = mapOf(
        "i" to "Ne", "me" to "ne", "you" to "Nang", "he" to "Alang", "him" to "alang",
        "she" to "Alang", "her" to "alang", "we" to "Netum", "us" to "netum", "they" to "Alangtum", "them" to "alangtum"
    )
    private val possPrefixMap = mapOf(
        "my" to "ne-", "your" to "nang-", "his" to "a-", "her" to "a-", "our" to "netum a-", "their" to "alangtum a-"
    )
    private val numSuffix = mapOf(
        1 to "e-", 2 to "ni", 3 to "thom", 4 to "phli", 5 to "pho", 6 to "rok", 7 to "nirkep", 8 to "nirkep-isi", 9 to "sirkep", 10 to "kep"
    )
    private val humanTags = setOf("people", "kinship", "human", "family")
    private val properNouns = setOf("diphu", "assam", "karbi", "guwahati", "india", "dokmoka", "hamren", "bokajan", "howraghat")

    override fun generate(frame: MeaningFrame, memory: SessionMemory): BotCandidate? {
        // Weather clause ("Is it raining?" / "It is heavy raining outside")
        if (Regex("\\brain(ing)?\\b", RegexOption.IGNORE_CASE).containsMatchIn(frame.rawText)) {
            val subjW = if (Regex("\\bheavy\\b", RegexOption.IGNORE_CASE).containsMatchIn(frame.rawText)) "Arve keding" else "Arve"
            val outW = if (Regex("\\boutside\\b", RegexOption.IGNORE_CASE).containsMatchIn(frame.rawText)) "angtan " else ""
            val asp = when (frame.aspect) { Aspect.COMPLETED_PAST -> "lo"; Aspect.FUTURE -> "ji"; else -> "bom" }
            val ka = if (frame.polarity == Polarity.NEGATIVE) "$subjW ${outW}jang-je." else "$subjW ${outW}jang $asp${if (frame.mood == Mood.YES_NO_QUESTION) " ma?" else "."}"
            return BotCandidate(name, ka, frame.rawText, 0.91f, ModuleTrace(name, 0.91f, listOf(frame.parserLayer, "Weather Clause (arve + jang)"), listOf("rain -> arve", "fall -> jang")))
        }

        // Existential clause ("Is there school tomorrow?")
        if (frame.mainVerb == null && frame.predicateAdj == null && Regex("\\bthere\\b", RegexOption.IGNORE_CASE).containsMatchIn(frame.rawText)) {
            val stop = setOf("is","are","was","were","there","no","not","a","an","the")
            val itemEn = repo.normalize(frame.rawText).split(" ").firstOrNull { it.isNotBlank() && it !in stop && it != frame.timeAdverb }
            val itemE = itemEn?.let { repo.findTier1ByEnglish(it) }
            if (itemE != null) {
                val timeKa = frame.timeAdverb?.let { repo.englishTables.timeAdverbs[it] }?.let { "$it " } ?: ""
                val vKa = if (frame.polarity == Polarity.NEGATIVE) "ave" else "do"
                val punct = if (frame.mood == Mood.YES_NO_QUESTION) " ma?" else "."
                val out = "$timeKa${itemE.karbi} $vKa$punct".replaceFirstChar { it.uppercase() }
                return BotCandidate(name, out, frame.rawText, 0.88f, ModuleTrace(name, 0.88f, listOf(frame.parserLayer, "Existential ($vKa)"), listOf("${itemE.english} -> ${itemE.karbi}")))
            }
        }

        if (frame.mainVerb == null && frame.predicateAdj == null) {
            if (frame.location != null && frame.locPostposition != null && frame.subjectNoun == null && frame.subjectPronoun == null) {
                val locE = repo.findTier1ByEnglish(frame.location) ?: return null
                val phrase = "${locE.karbi.replaceFirstChar { it.uppercase() }} ${frame.locPostposition}."
                return BotCandidate(
                    name, phrase, frame.rawText, 0.88f,
                    ModuleTrace(name, 0.88f, listOf(frame.parserLayer, "Postposition (${frame.locPostposition})"), listOf("${locE.english} -> ${locE.karbi}"))
                )
            }
            return null
        }

        val verbEntry = frame.mainVerb?.let { repo.findTier1VerbByEnglish(it) ?: repo.findTier1ByEnglish(it) }
        val adjEntry = frame.predicateAdj?.let { repo.findTier1AdjByEnglish(it) ?: repo.findTier1ByEnglish(it) }
        val subjNounEntry = frame.subjectNoun?.let { repo.findTier1ByEnglish(it) }
        val locEntry = frame.location?.let { loc ->
            repo.findTier1ByEnglish(loc) ?: if (loc in properNouns) LexiconEntry("pn_$loc", loc, loc.replaceFirstChar { it.uppercase() }, pos = PartOfSpeech.NOUN) else null
        }
        val instrEntry = frame.instrument?.let { ins ->
            repo.findTier1ByEnglish(ins) ?: pronounMap[ins]?.let { LexiconEntry("pr_$ins", ins, it, pos = PartOfSpeech.PRON) }
        }
        val forEntry = frame.forBeneficiary?.let { repo.findTier1ByEnglish(it) }
        val objEntry = frame.obj?.let { repo.findTier1ByEnglish(it) }

        val missing = buildList {
            if (frame.mainVerb != null && verbEntry == null) add(frame.mainVerb)
            if (frame.predicateAdj != null && adjEntry == null) add(frame.predicateAdj)
            if (frame.subjectNoun != null && subjNounEntry == null) add(frame.subjectNoun)
            if (frame.location != null && locEntry == null) add(frame.location)
            if (frame.instrument != null && instrEntry == null) add(frame.instrument)
            if (frame.forBeneficiary != null && forEntry == null) add(frame.forBeneficiary)
            if (frame.obj != null && objEntry == null) add(frame.obj)
        }

        if (missing.isNotEmpty()) {
            return BotCandidate(
                name,
                "Tier-1 word missing: ${missing.joinToString(", ")}",
                "Add these verified words to Tier-1 Lexicon before composing.",
                0.25f,
                ModuleTrace(name, 0.25f, listOf(frame.parserLayer, "Gap Detected"), emptyList(), missing)
            )
        }

        val parts = mutableListOf<String>()
        val rules = mutableListOf(frame.parserLayer, "SOV Word Order")
        val roots = mutableListOf<String>()

        val passivePronounMap = mapOf(
            "i" to "Nephan", "you" to "Nangphan", "he" to "Laphan",
            "she" to "Laphan", "we" to "Netum aphan", "they" to "Alangtum aphan"
        )
        if (subjNounEntry != null) {
            val pref = frame.subjectPossessive?.let { possPrefixMap[it] } ?: ""
            parts += formatPossessive(pref, subjNounEntry.karbi)
            if (frame.isPassive) { parts += "aphan"; rules += "Passive Patient (aphan)" }
            if (pref.isNotEmpty()) rules += "Subject Possessive ($pref)"
            roots += "${subjNounEntry.english} -> ${subjNounEntry.karbi}"
        } else if (frame.mood != Mood.IMPERATIVE) {
            val isInclusiveWe = frame.subjectPronoun == "we" &&
                (frame.mood == Mood.WH_QUESTION || frame.mood == Mood.YES_NO_QUESTION)
            val sk = when {
                frame.isPassive -> passivePronounMap[frame.subjectPronoun ?: "i"] ?: "Nephan"
                isInclusiveWe -> "Itum"
                else -> pronounMap[frame.subjectPronoun ?: "i"] ?: "Ne"
            }
            parts += sk; roots += sk
            if (frame.isPassive) rules += "Passive Patient ($sk)"
            else if (isInclusiveWe) rules += "Inclusive We (Itum)"
        }

        frame.timeAdverb?.let { adv ->
            repo.englishTables.timeAdverbs[adv]?.let { kAdv -> parts += kAdv; roots += "$adv -> $kAdv"; rules += "Time Adverb" }
        }
        frame.whWord?.let { wh ->
            repo.englishTables.whWords[wh]?.let { kWh ->
                val baseWh = kWh.lowercase()
                val framedWh = if (wh in setOf("where", "who")) "$baseWh si" else baseWh
                parts += framedWh
                roots += "$wh -> $kWh"
                rules += if (wh in setOf("where", "who")) "WH-Question Focus ($framedWh)" else "WH-Question"
            }
        }
        if (instrEntry != null) {
            val mark = if (instrEntry.pos == PartOfSpeech.PRON) "pen" else "pensi"
            parts += "${instrEntry.karbi} $mark"
            rules += if (mark == "pen") "Comitative (pen)" else "Instrumental (pensi)"
            roots += "${instrEntry.english} -> ${instrEntry.karbi}"
        }
        frame.fromLocation?.let { fl ->
            val fE = repo.findTier1ByEnglish(fl) ?: if (fl in properNouns) LexiconEntry("pn_$fl", fl, fl.replaceFirstChar { it.uppercase() }) else null
            if (fE != null) { parts += "${fE.karbi} pen"; rules += "Ablative From (pen)"; roots += "${fE.english} -> ${fE.karbi}" }
        }
        if (forEntry != null) {
            val pref = frame.forBeneficiaryPoss?.let { possPrefixMap[it] } ?: ""
            parts += "${formatPossessive(pref, forEntry.karbi)} aphan"
            rules += "Benefactive For (aphan)"; roots += "${forEntry.english} -> ${forEntry.karbi}"
        }
        frame.recipient?.let { rec ->
            pronounMap[rec]?.lowercase()?.let { rk -> parts += "$rk aphan"; rules += "Dative Recipient (aphan)"; roots += "$rec -> $rk" }
        }
        if (locEntry != null && locEntry.english != frame.fromLocation) {
            parts += locEntry.karbi
            if (frame.locPostposition != null) {
                parts += frame.locPostposition
                rules += "Spatial Postposition (${frame.locPostposition})"
            } else if (frame.isInsideLocation) {
                parts += "arlo"; rules += "Locative Inside (arlo)"
            } else if (frame.hasStaticLocPrep && (verbEntry == null || verbEntry.english !in setOf("go", "come"))) {
                parts += "along"; rules += "Static Locative (along)"
            }
            roots += "${locEntry.english} -> ${locEntry.karbi}"
        }
        if (objEntry != null) {
            val pref = frame.objPossessive?.let { possPrefixMap[it] } ?: ""
            parts += formatPossessive(pref, objEntry.karbi)
            frame.objCount?.let { count ->
                val tags = objEntry.semanticTags.map { it.lowercase() }.toSet()
                val clf = when { "animal" in tags -> "jon"; tags.any { it in humanTags } -> "nut"; else -> "pum" }
                parts += if (count == 1) "e-$clf" else "$clf${numSuffix[count] ?: count}"
                rules += "Numeral Classifier ($clf)"
            }
            if (objEntry.semanticTags.any { it.lowercase() in humanTags }) { parts += "aphan"; rules += "Object Case Marker (aphan)" }
            if (pref.isNotEmpty()) rules += "Object Possessive ($pref)"
            roots += "${objEntry.english} -> ${objEntry.karbi}"
        }
        frame.degreeModifier?.let { parts += it; rules += "Degree Modifier ($it)" }

        if (verbEntry != null) {
            val vRoot = verbEntry.karbi
            roots += "${verbEntry.english} -> $vRoot"
            when (frame.modal) {
                ModalType.CAN -> {
                    parts += vRoot; parts += if (frame.polarity == Polarity.NEGATIVE) "un-ne" else "un"
                    rules += if (frame.polarity == Polarity.NEGATIVE) "Modal Cannot (un-ne)" else "Modal Can (un)"
                }
                ModalType.MUST -> {
                    parts += vRoot; parts += if (frame.polarity == Polarity.NEGATIVE) "nangne" else "nangji"
                    rules += if (frame.polarity == Polarity.NEGATIVE) "Prohibitive (nangne)" else "Obligation (nangji)"
                }
                ModalType.NONE -> {
                    if (frame.mood == Mood.IMPERATIVE && frame.polarity == Polarity.NEGATIVE) {
                        parts += if (frame.isPolite) "${vRoot}ikri" else "${vRoot}ri"; rules += if (frame.isPolite) "Polite Prohibitive (-ikri)" else "Prohibitive Imperative (-ri)"
                    } else if (frame.polarity == Polarity.NEGATIVE && frame.aspect == Aspect.PROGRESSIVE) {
                        val vParts = vRoot.split(" ")
                        val lastV = vParts.last()
                        val nomLast = if (lastV.lowercase().startsWith("ke") || lastV.lowercase().startsWith("ka")) lastV else "ke$lastV"
                        val nomFull = if (vParts.size > 1) "${vParts.dropLast(1).joinToString(" ")} $nomLast" else nomLast
                        parts += "$nomFull kali"
                        rules += "Negative Progressive (ke-... kali)"
                    } else if (frame.polarity == Polarity.NEGATIVE) {
                        val negS = if (verbEntry.english == "have") "ave" else verbEntry.negForm.ifBlank { reduplicateNegation(vRoot) }
                        parts += negS; rules += "Hills Karbi Negation ($negS)"
                    } else if (frame.mood == Mood.WH_QUESTION && frame.aspect in setOf(Aspect.SIMPLE, Aspect.FUTURE)) {
                        val nom = if (vRoot.lowercase().startsWith("ke") || vRoot.lowercase().startsWith("ka")) vRoot else "ke$vRoot"
                        if (frame.aspect == Aspect.FUTURE) {
                            parts += "${nom}ji"
                            rules += "WH Nominalized Future (ke-...-ji)"
                        } else {
                            parts += nom
                            rules += "WH Nominalized Verb (ke-)"
                        }
                    } else {
                        parts += vRoot
                        when (frame.aspect) {
                            Aspect.COMPLETED_PAST -> { parts += "lo"; rules += "Completed (-lo)" }
                            Aspect.PRESENT_PERFECT -> {
                                parts[parts.lastIndex] = "${vRoot}'etlo"
                                rules += "Present Perfect (-etlo)"
                            }
                            Aspect.PAST_CONTINUOUS -> { parts += "bomlo"; rules += "Past Continuous (-bomlo)" }
                            Aspect.PROGRESSIVE -> { parts += "bom"; rules += "Progressive (-bom)" }
                            Aspect.FUTURE -> { parts += "ji"; rules += "Future (-ji)" }
                            Aspect.SIMPLE -> if (frame.mood == Mood.IMPERATIVE && frame.isPolite) {
                                parts += "tha"; rules += "Polite Imperative (tha)"
                            }
                        }
                    }
                }
            }
        } else if (adjEntry != null) {
            val ak = adjEntry.karbi
            parts += if (ak.lowercase().startsWith("ke") || ak.lowercase().startsWith("ka")) ak else "ke-$ak"
            parts += if (frame.polarity == Polarity.NEGATIVE) "ave" else "do"
            rules += "Adjective Predicate"; roots += "${adjEntry.english} -> $ak"
        }

        val sentence = buildString {
            append(parts.joinToString(" ").replaceFirstChar { it.uppercase() })
            when (frame.mood) {
                Mood.YES_NO_QUESTION -> { append(" ma?"); rules += "Yes/No Question (ma?)" }
                Mood.WH_QUESTION -> append("?")
                else -> append(".")
            }
        }

        return BotCandidate(name, sentence, frame.rawText, 0.88f, ModuleTrace(name, 0.88f, rules, roots))
    }

    private fun formatPossessive(prefix: String, noun: String): String {
        val clean = when {
            noun.startsWith("a-") -> noun.removePrefix("a-")
            prefix.endsWith("-") && noun.startsWith("a") && noun.length > 3 && !noun.startsWith("an") -> noun.drop(1)
            else -> noun
        }
        return when {
            prefix.isEmpty() -> noun
            prefix.endsWith("-") -> "$prefix$clean"
            else -> "$prefix $clean"
        }
    }

    private fun reduplicateNegation(stem: String): String {
        val last = stem.lowercase().split("-", " ").last()
        val onset = Regex("^([bcdfghjklmnpqrstvwxyz']+)").find(last)?.value ?: "d"
        return "$stem-${onset}e"
    }
}

class ScenarioTutorModule : ReplyModule {
    override val name = "ScenarioTutorModule"
    override fun generate(frame: MeaningFrame, memory: SessionMemory): BotCandidate? {
        if (memory.activeScenario == "Market") {
            return BotCandidate(name, "Nang hithi kopi kenamji?", "[Market Tutor] What will you buy at the market?", 0.65f, ModuleTrace(name, 0.65f, listOf("Scenario: Market")))
        }
        return null
    }
}

class FallbackModule : ReplyModule {
    override val name = "FallbackModule"
    override fun generate(frame: MeaningFrame, memory: SessionMemory): BotCandidate =
        BotCandidate(
            name,
            "Labangso aning a-phan Tier-1 rule ave.",
            "I don't have a verified Tier-1 rule or sentence for that yet—try enabling Smart English Mode or add the missing words.",
            0.1f,
            ModuleTrace(name, 0.1f, listOf("Honest Fallback (Zero Guessing)"))
        )
}
