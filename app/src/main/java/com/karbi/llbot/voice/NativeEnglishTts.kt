package com.karbi.llbot.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import java.util.Locale

class NativeEnglishTts(context: Context) : TextToSpeech.OnInitListener {
    private var tts: TextToSpeech? = TextToSpeech(context.applicationContext, this)

    @Volatile
    private var ready = false

    override fun onInit(status: Int) {
        if (status != TextToSpeech.SUCCESS) return
        val engine = tts ?: return
        val preferred = listOf(Locale("en", "IN"), Locale.US, Locale.UK, Locale.ENGLISH)
        var chosen: Locale? = null
        for (loc in preferred) {
            if (engine.isLanguageAvailable(loc) >= TextToSpeech.LANG_AVAILABLE) {
                engine.language = loc
                chosen = loc
                break
            }
        }
        runCatching {
            val voices = engine.voices.orEmpty()
            val enVoice = voices.firstOrNull { v ->
                !v.isNetworkConnectionRequired &&
                    v.locale?.language.equals("en", ignoreCase = true) &&
                    (chosen == null || v.locale?.country.equals(chosen.country, ignoreCase = true))
            } ?: voices.firstOrNull { v ->
                v.locale?.language.equals("en", ignoreCase = true)
            }
            if (enVoice != null) engine.voice = enVoice
        }
        engine.setPitch(1.0f)
        engine.setSpeechRate(0.95f)
        ready = true
    }

    fun speak(text: String) {
        val clean = text.trim()
        if (clean.isEmpty() || !ready) return
        tts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "klie_en_${System.currentTimeMillis()}")
    }

    fun shutdown() {
        runCatching { tts?.stop(); tts?.shutdown() }
        tts = null
        ready = false
    }
}
