package com.karbi.llbot.understanding

import com.karbi.llbot.model.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Layer 2 — Optional Hybrid Smart English Parser.
 * STRICT RULE: Never generates or outputs Karbi words.
 * Only parses messy, typo-heavy, or idiomatic English into a clean English MeaningFrame JSON
 * so Layer 3 (Deterministic KLIE Karbi Realizer) builds 100% verified Hills Karbi.
 */
class HybridLlmFrameParser {

    suspend fun parseToMeaningFrame(
        rawEnglish: String,
        apiKey: String
    ): MeaningFrame? = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) return@withContext null

        val systemPrompt = """
            You are an English-only semantic parser. NEVER output Karbi words.
            Convert the user's English sentence (fixing typos, broken English, or idioms into plain literal English roots)
            into a single strict JSON object with these keys:
            {
              "mood": "STATEMENT" | "YES_NO_QUESTION" | "WH_QUESTION" | "IMPERATIVE",
              "polarity": "POSITIVE" | "NEGATIVE",
              "aspect": "SIMPLE" | "COMPLETED_PAST" | "PROGRESSIVE" | "FUTURE",
              "modal": "NONE" | "CAN" | "MUST",
              "whWord": null | "what" | "where" | "when" | "who" | "why" | "how",
              "timeAdverb": null | "today" | "yesterday" | "tomorrow" | "now" | "tonight",
              "subjectPronoun": null | "i" | "you" | "he" | "she" | "we" | "they",
              "subjectPossessive": null | "my" | "your" | "his" | "her" | "our" | "their",
              "subjectNoun": null | "<plain singular English noun>",
              "objPossessive": null | "my" | "your" | "his" | "her" | "our" | "their",
              "obj": null | "<plain singular English noun>",
              "recipient": null | "me" | "him" | "her" | "us" | "them",
              "location": null | "<plain English place>",
              "fromLocation": null | "<plain English place>",
              "forBeneficiary": null | "<plain English noun>",
              "instrument": null | "<plain English noun or pronoun>",
              "mainVerb": null | "<plain base English verb>",
              "predicateAdj": null | "<plain English adjective>"
            }
            Return ONLY valid JSON with no markdown fences.
        """.trimIndent()

        runCatching {
            val endpoint = URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.0-flash:generateContent?key=$apiKey")
            val conn = (endpoint.openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8000
                readTimeout = 10000
                setRequestProperty("Content-Type", "application/json")
                doOutput = true
            }

            val body = JSONObject().apply {
                put("contents", JSONArray().put(
                    JSONObject().put("parts", JSONArray().put(
                        JSONObject().put("text", "$systemPrompt\n\nSentence: $rawEnglish")
                    ))
                ))
            }

            conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return@withContext null

            val respText = conn.inputStream.bufferedReader().use { it.readText() }
            val textOut = JSONObject(respText)
                .getJSONArray("candidates").getJSONObject(0)
                .getJSONObject("content").getJSONArray("parts")
                .getJSONObject(0).getString("text")
                .trim()
                .removePrefix("```json").removePrefix("```").removeSuffix("```").trim()

            val o = JSONObject(textOut)
            fun optStr(k: String): String? = if (o.isNull(k)) null else o.optString(k).takeIf { it.isNotBlank() && it != "null" }?.lowercase()

            MeaningFrame(
                rawText = rawEnglish,
                detectedLanguage = InputLanguage.ENGLISH,
                parserLayer = "Layer2-HybridSmartEnglish",
                mood = runCatching { Mood.valueOf(o.optString("mood", "STATEMENT")) }.getOrDefault(Mood.STATEMENT),
                polarity = runCatching { Polarity.valueOf(o.optString("polarity", "POSITIVE")) }.getOrDefault(Polarity.POSITIVE),
                aspect = runCatching { Aspect.valueOf(o.optString("aspect", "SIMPLE")) }.getOrDefault(Aspect.SIMPLE),
                modal = runCatching { ModalType.valueOf(o.optString("modal", "NONE")) }.getOrDefault(ModalType.NONE),
                whWord = optStr("whWord"),
                timeAdverb = optStr("timeAdverb"),
                subjectPronoun = optStr("subjectPronoun"),
                subjectPossessive = optStr("subjectPossessive"),
                subjectNoun = optStr("subjectNoun"),
                objPossessive = optStr("objPossessive"),
                obj = optStr("obj"),
                recipient = optStr("recipient"),
                location = optStr("location"),
                fromLocation = optStr("fromLocation"),
                forBeneficiary = optStr("forBeneficiary"),
                instrument = optStr("instrument"),
                mainVerb = optStr("mainVerb"),
                predicateAdj = optStr("predicateAdj")
            )
        }.getOrNull()
    }
}
