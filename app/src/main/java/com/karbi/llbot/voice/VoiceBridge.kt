package com.karbi.llbot.voice

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import android.speech.tts.TextToSpeech
import org.json.JSONObject
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * Offline Voice Layer for Native Karbi LL-Bot (KLIE).
 * - Karbi / English: Optional post-install Paradee-8M v1.3 (8.5 MB, Apache 2.0) or Android TTS.
 * - Assamese: Optional post-install Meta MMS-TTS asm INT8 ONNX (~38 MB, CC-BY-NC 4.0),
 *   else Android as-IN, else Assamese-phonology adaptation via hi-IN (never bn-IN).
 */
class VoiceBridge(context: Context) {
    private val appContext = context.applicationContext
    private val executor = Executors.newSingleThreadExecutor()

    private var ortEnv: OrtEnvironment? = null
    private var ortSession: OrtSession? = null
    private var vocab: Map<String, Long> = emptyMap()
    private var sampleRate: Int = 24000
    private var karbiFemaleIndex: Long = 4L // hf_alpha
    private var karbiMaleIndex: Long = 5L // hm_omega
    @Volatile private var paradeeReady = false
    private val indicTinyAs = IndicTinyTtsEngine(File(appContext.filesDir, "indic_tiny_as"))
    @Volatile var karbiSpeechSpeed: Float = 0.95f
    @Volatile var karbiIsMaleVoice: Boolean = false
    @Volatile var assameseSpeechSpeed: Float = 0.95f
    @Volatile var assameseIsMaleVoice: Boolean = false



    private var activeTrack: AudioTrack? = null
    private var fallbackTts: TextToSpeech? = null
    @Volatile private var fallbackReady = false

    init {
        fallbackTts = TextToSpeech(appContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val res = fallbackTts?.setLanguage(Locale("en", "IN"))
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    fallbackTts?.language = Locale.US
                }
                fallbackReady = true
            }
        }
        executor.execute {
            initParadee()
        }
    }

    fun reloadParadee() {
        executor.execute {
            unloadParadeeInternal()
            initParadee()
        }
    }

    fun unloadParadee() {
        executor.execute { unloadParadeeInternal() }
    }

    fun reloadIndicTinyAs() {
        executor.execute { indicTinyAs.reset() }
    }

    fun unloadIndicTinyAs() {
        executor.execute { indicTinyAs.reset() }
    }



    private fun unloadParadeeInternal() {
        paradeeReady = false
        runCatching { ortSession?.close() }
        indicTinyAs.reset()
        ortSession = null
    }



    private fun initParadee() {
        runCatching {
            val dlDir = File(appContext.filesDir, "paradee")
            val dlOnnx = File(dlDir, "paradee_int8.onnx")
            val dlCfg = File(dlDir, "config.json")

            val configText: String
            val modelFile: File
            if (dlOnnx.exists() && dlOnnx.length() > 100_000L && dlCfg.exists()) {
                configText = dlCfg.readText(Charsets.UTF_8)
                modelFile = dlOnnx
            } else {
                configText = appContext.assets.open("paradee/config.json")
                    .bufferedReader()
                    .use { it.readText() }
                modelFile = File(appContext.filesDir, "paradee_int8.onnx")
                if (!modelFile.exists() || modelFile.length() < 100_000L) {
                    appContext.assets.open("paradee/paradee_int8.onnx").use { input ->
                        modelFile.outputStream().use { output -> input.copyTo(output) }
                    }
                }
            }

            val cfg = JSONObject(configText)
            sampleRate = cfg.optInt("sample_rate", 24000)

            val vocabObj = cfg.optJSONObject("vocab")
                ?: cfg.optJSONObject("model")?.optJSONObject("vocab")
            if (vocabObj != null) {
                val map = HashMap<String, Long>()
                val keys = vocabObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    map[k] = vocabObj.getLong(k)
                }
                vocab = map
            }

            val voicesArr = cfg.optJSONArray("voices")
            if (voicesArr != null) {
                for (i in 0 until voicesArr.length()) {
                    when (voicesArr.optString(i)) {
                        "hf_alpha" -> karbiFemaleIndex = i.toLong()
                        "hm_omega" -> karbiMaleIndex = i.toLong()
                    }
                }
            }

            val env = ortEnv ?: OrtEnvironment.getEnvironment().also { ortEnv = it }
            val opts = OrtSession.SessionOptions()
            opts.setIntraOpNumThreads(2)
            try {
                ortSession = env.createSession(modelFile.absolutePath, opts)
                paradeeReady = vocab.isNotEmpty()
            } finally {
                opts.close()
            }
        }
    }

    fun speakEnglish(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        executor.execute {
            if (paradeeReady && speakWithParadee(clean)) return@execute
            if (fallbackReady) {
                fallbackTts?.setLanguage(Locale("en", "IN"))
                fallbackTts?.setSpeechRate(karbiSpeechSpeed)
                fallbackTts?.setPitch(if (karbiIsMaleVoice) 0.85f else 1.18f)
                fallbackTts?.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "karbi_llbot_tts")
            }
        }
    }

    fun speakIndic(text: String, langLabel: String?) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        executor.execute {
            val label = langLabel ?: ""
            if ("asm_Beng" in label) {
                val voiceKey = if (assameseIsMaleVoice) "male" else "female"
                val synth = indicTinyAs.synthesize(clean, voiceKey, assameseSpeechSpeed)
                if (synth != null && synth.first.isNotEmpty()) {
                    playPcm(synth.first, synth.second, applyPlaybackSpeed = false)
                    return@execute
                }
                if (!fallbackReady) return@execute
                val tts = fallbackTts ?: return@execute
                val asRes = tts.setLanguage(Locale("as", "IN"))
                if (asRes != TextToSpeech.LANG_MISSING_DATA && asRes != TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts.setSpeechRate(assameseSpeechSpeed)
                    tts.setPitch(if (assameseIsMaleVoice) 0.82f else 1.30f)
                    tts.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "indic_sidecar_tts")
                } else {
                    tts.setLanguage(Locale("hi", "IN"))
                    tts.setSpeechRate(assameseSpeechSpeed)
                    tts.setPitch(if (assameseIsMaleVoice) 0.82f else 1.30f)
                    tts.speak(assameseToPhoneticDevanagari(clean), TextToSpeech.QUEUE_FLUSH, null, "indic_sidecar_tts")
                }
                return@execute
            }
            if (!fallbackReady) return@execute
            val tts = fallbackTts ?: return@execute
            val candidates = when {
                "brx_Deva" in label -> listOf(Locale("brx", "IN"), Locale("hi", "IN"))
                "hin_Deva" in label -> listOf(Locale("hi", "IN"))
                "ben_Beng" in label -> listOf(Locale("bn", "IN"))
                "mni_Mtei" in label -> listOf(Locale("mni", "IN"), Locale("hi", "IN"))
                "npi_Deva" in label -> listOf(Locale("ne", "NP"), Locale("hi", "IN"))
                "san_Deva" in label -> listOf(Locale("sa", "IN"), Locale("hi", "IN"))
                "mar_Deva" in label -> listOf(Locale("mr", "IN"), Locale("hi", "IN"))
                "tam_Taml" in label -> listOf(Locale("ta", "IN"))
                else -> listOf(Locale("hi", "IN"))
            }
            for (loc in candidates) {
                val res = tts.setLanguage(loc)
                if (res != TextToSpeech.LANG_MISSING_DATA && res != TextToSpeech.LANG_NOT_SUPPORTED) {
                    break
                }
            }
            tts.setSpeechRate(assameseSpeechSpeed)
            tts.setPitch(if (assameseIsMaleVoice) 0.85f else 1.20f)
            tts.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "indic_sidecar_tts")
        }
    }

    private fun assameseToPhoneticDevanagari(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text) {
            when (ch) {
                '\u0985' -> sb.append('\u0913')
                '\u099A', '\u099B' -> sb.append('\u0938')
                '\u099C', '\u099D', '\u09AF' -> sb.append("\u091C\u093C")
                '\u09B6', '\u09B7', '\u09B8' -> sb.append("\u0916\u093C")
                '\u09F0' -> sb.append('\u0930')
                '\u09F1' -> sb.append('\u0935')
                '\u09DF' -> sb.append('\u092F')
                '\u09DC' -> sb.append("\u0921\u093C")
                '\u09DD' -> sb.append("\u0922\u093C")
                in '\u0981'..'\u09E3' -> sb.append((ch.code - 0x80).toChar())
                in '\u09E6'..'\u09EF' -> sb.append((ch.code - 0x80).toChar())
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    private fun speakWithParadee(text: String): Boolean {
        val env = ortEnv ?: return false
        val session = ortSession ?: return false
        val tokenIds = karbiTextToPhonemeIds(text)
        if (tokenIds.size <= 2) return false

        var idsTensor: OnnxTensor? = null
        var speedTensor: OnnxTensor? = null
        var voiceTensor: OnnxTensor? = null
        var result: OrtSession.Result? = null
        return try {
            idsTensor = OnnxTensor.createTensor(
                env,
                LongBuffer.wrap(tokenIds),
                longArrayOf(1L, tokenIds.size.toLong())
            )
            speedTensor = OnnxTensor.createTensor(
                env,
                FloatBuffer.wrap(floatArrayOf(karbiSpeechSpeed)),
                longArrayOf(1L)
            )
            voiceTensor = OnnxTensor.createTensor(
                env,
                LongBuffer.wrap(longArrayOf(if (karbiIsMaleVoice) karbiMaleIndex else karbiFemaleIndex)),
                longArrayOf(1L)
            )
            val inputs = mapOf(
                "input_ids" to idsTensor,
                "speed" to speedTensor,
                "voice" to voiceTensor
            )
            result = session.run(inputs)
            val raw = result.get(0).value
            val samples: FloatArray = when (raw) {
                is FloatArray -> raw
                is Array<*> -> (raw.firstOrNull() as? FloatArray) ?: FloatArray(0)
                else -> FloatArray(0)
            }
            if (samples.isEmpty()) {
                false
            } else {
                playPcm(samples, sampleRate, applyPlaybackSpeed = false)
                true
            }
        } catch (_: Throwable) {
            false
        } finally {
            runCatching { result?.close() }
            runCatching { idsTensor?.close() }
            runCatching { speedTensor?.close() }
            runCatching { voiceTensor?.close() }
        }
    }

    private fun karbiTextToPhonemeIds(text: String): LongArray {
        val stripped = Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("""\p{InCombiningDiacriticalMarks}+"""), "")
            .replace("\u2019", "'")
            .replace("\u2018", "'")

        val ipa = StringBuilder()
        var i = 0
        while (i < stripped.length) {
            val ch = stripped[i]
            val next = if (i + 1 < stripped.length) stripped[i + 1] else ' '
            when {
                ch == 'n' && next == 'g' -> { ipa.append("ŋ"); i += 2 }
                ch == 'c' && next == 'h' -> { ipa.append("tʃ"); i += 2 }
                ch == 's' && next == 'h' -> { ipa.append("ʃ"); i += 2 }
                ch == 'p' && next == 'h' -> { ipa.append("pʰ"); i += 2 }
                ch == 't' && next == 'h' -> { ipa.append("tʰ"); i += 2 }
                ch == 'k' && next == 'h' -> { ipa.append("kʰ"); i += 2 }
                ch == 'b' && next == 'h' -> { ipa.append("bʰ"); i += 2 }
                ch == 'd' && next == 'h' -> { ipa.append("dʰ"); i += 2 }
                ch == 'g' && next == 'h' -> { ipa.append("ɡʰ"); i += 2 }
                ch == 'g' -> { ipa.append("ɡ"); i++ }
                ch == 'r' -> { ipa.append("ɾ"); i++ }
                ch == 'y' -> { ipa.append("j"); i++ }
                ch == 'j' -> { ipa.append("dʒ"); i++ }
                ch == 'a' -> { ipa.append("a"); i++ }
                ch == 'e' -> { ipa.append("e"); i++ }
                ch == 'i' -> { ipa.append("i"); i++ }
                ch == 'o' -> { ipa.append("o"); i++ }
                ch == 'u' -> { ipa.append("u"); i++ }
                ch == 39.toChar() || ch == '-' -> { ipa.append(" "); i++ }
                ch == '.' || ch == ',' || ch == '?' || ch == '!' || ch == ' ' -> { ipa.append(ch); i++ }
                ch in 'a'..'z' -> { ipa.append(ch); i++ }
                else -> { i++ }
            }
        }

        val ids = ArrayList<Long>(ipa.length + 2)
        ids.add(0L)
        for (c in ipa.toString()) {
            val s = c.toString()
            val id = vocab[s]
                ?: when (s) {
                    "a" -> vocab["ɑ"] ?: vocab["ə"]
                    "ɾ" -> vocab["r"]
                    "ɡ" -> vocab["g"]
                    "ʰ" -> vocab["h"]
                    else -> null
                }
            if (id != null && ids.size < 510) {
                ids.add(id)
            }
        }
        ids.add(0L)
        return ids.toLongArray()
    }

    private fun playPcm(samples: FloatArray, rateHz: Int, applyPlaybackSpeed: Boolean = false) {
        stopActiveTrack()
        val pcm = ShortArray(samples.size) { idx ->
            val clamped = samples[idx].coerceIn(-1f, 1f)
            (clamped * 32767f).roundToInt().toShort()
        }
        val minBuf = AudioTrack.getMinBufferSize(
            rateHz,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        val byteLen = maxOf(minBuf, pcm.size * 2)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rateHz)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(byteLen)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()

        track.write(pcm, 0, pcm.size)
        if (applyPlaybackSpeed) {
            runCatching {
                val targetPitch = if (assameseIsMaleVoice) 0.86f else 1.35f
                track.playbackParams = PlaybackParams()
                    .setSpeed(assameseSpeechSpeed.coerceIn(0.5f, 2.0f))
                    .setPitch(targetPitch)
            }
        }
        activeTrack = track
        track.play()
    }

    private fun stopActiveTrack() {
        runCatching {
            activeTrack?.stop()
            activeTrack?.release()
        }
        activeTrack = null
    }

    fun shutdown() {
        stopActiveTrack()
        runCatching { ortSession?.close() }
        indicTinyAs.reset()
        runCatching { ortEnv?.close() }
        fallbackTts?.stop()
        fallbackTts?.shutdown()
        executor.shutdownNow()
    }
}
