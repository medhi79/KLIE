package com.karbi.llbot.voice

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import org.json.JSONObject
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.text.Normalizer
import java.util.Random
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

class IndicTinyTtsEngine(private val modelDir: File) {

    private val lock = ReentrantLock()
    private var initialized = false
    private var env: OrtEnvironment? = null
    private var textEncSession: OrtSession? = null
    private var flowDecSession: OrtSession? = null
    private var vocoderSession: OrtSession? = null

    private var vocabMap: Map<String, Long> = emptyMap()
    private var addBlank: Boolean = true
    private var langId: Long = 11L
    private var styleId: Long = 0L
    private var sampleRate: Int = 24000
    private var nTimesteps: Int = 4
    private var temperature: Float = 0.667f
    private var melMean: Float = -2.7744143f
    private var melStd: Float = 2.3505042f

    // voice key ("female", "male") -> (speakerId, lengthScale)
    private var voiceSpecs: Map<String, Pair<Long, Float>> = mapOf(
        "female" to (22L to 1.0331f),
        "male" to (23L to 1.0249f)
    )

    private val nFft = 1024
    private val hopLength = 256
    private val hannWindow = FloatArray(nFft) { n ->
        (0.5 * (1.0 - cos(2.0 * PI * n / nFft))).toFloat()
    }

    private fun ensureLoaded(): Boolean {
        if (initialized) return textEncSession != null && flowDecSession != null && vocoderSession != null
        synchronized(this) {
            if (initialized) return textEncSession != null && flowDecSession != null && vocoderSession != null
            initialized = true
            try {
                val cfgFile = File(modelDir, "config.json")
                val encFile = File(modelDir, "text_encoder.onnx")
                val flowFile = File(modelDir, "flow_decoder.onnx")
                val vocFile = File(modelDir, "vocoder.onnx")
                if (!cfgFile.exists() || !encFile.exists() || !flowFile.exists() || !vocFile.exists()) {
                    return false
                }

                val cfg = JSONObject(cfgFile.readText(Charsets.UTF_8))
                sampleRate = cfg.optInt("sample_rate", 24000)

                val melStats = cfg.optJSONArray("mel_stats")
                if (melStats != null && melStats.length() >= 2) {
                    melMean = melStats.getDouble(0).toFloat()
                    melStd = melStats.getDouble(1).toFloat()
                }

                val syn = cfg.optJSONObject("synthesis")
                if (syn != null) {
                    nTimesteps = syn.optInt("n_timesteps", 4)
                    temperature = syn.optDouble("temperature", 0.667).toFloat()
                }

                val ids = cfg.optJSONObject("ids")
                if (ids != null) {
                    langId = ids.optLong("language", 11L)
                    val stylesObj = ids.optJSONObject("styles")
                    val styleName = syn?.optString("style", "read") ?: "read"
                    styleId = stylesObj?.optLong(styleName, 0L) ?: 0L
                }

                val voicesObj = cfg.optJSONObject("voices")
                val spkIdsObj = ids?.optJSONObject("speakers")
                val lenScaleObj = syn?.optJSONObject("length_scale")
                if (voicesObj != null && spkIdsObj != null) {
                    val vMap = LinkedHashMap<String, Pair<Long, Float>>()
                    val vKeys = voicesObj.keys()
                    while (vKeys.hasNext()) {
                        val friendly = vKeys.next()
                        val internal = voicesObj.getString(friendly)
                        val spkId = spkIdsObj.optLong(internal, 22L)
                        val ls = lenScaleObj?.optDouble(internal, 1.0)?.toFloat() ?: 1.0f
                        vMap[friendly] = spkId to ls
                    }
                    if (vMap.isNotEmpty()) voiceSpecs = vMap
                }

                val vocabObj = cfg.getJSONObject("vocab")
                addBlank = vocabObj.optBoolean("add_blank", true)
                val symbols = vocabObj.getJSONArray("symbols")
                val vMap = HashMap<String, Long>(symbols.length())
                for (i in 0 until symbols.length()) {
                    val sym = symbols.getString(i)
                    if (sym.startsWith("c:")) {
                        vMap[sym.substring(2)] = i.toLong()
                    }
                }
                vocabMap = vMap

                val ortEnv = OrtEnvironment.getEnvironment()
                val opts = OrtSession.SessionOptions().apply {
                    setIntraOpNumThreads(2)
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                }
                env = ortEnv
                textEncSession = ortEnv.createSession(encFile.absolutePath, opts)
                flowDecSession = ortEnv.createSession(flowFile.absolutePath, opts)
                vocoderSession = ortEnv.createSession(vocFile.absolutePath, opts)
                return true
            } catch (_: Exception) {
                textEncSession = null
                flowDecSession = null
                vocoderSession = null
                return false
            }
        }
    }

    fun reset() {
        lock.withLock {
            runCatching { textEncSession?.close() }
            runCatching { flowDecSession?.close() }
            runCatching { vocoderSession?.close() }
            textEncSession = null
            flowDecSession = null
            vocoderSession = null
            initialized = false
        }
    }

    fun synthesize(text: String, voiceKey: String, speed: Float): Pair<FloatArray, Int>? {
        if (!ensureLoaded()) return null
        val ortEnv = env ?: return null
        val encSess = textEncSession ?: return null
        val flowSess = flowDecSession ?: return null
        val vocSess = vocoderSession ?: return null

        val (spkId, baseLenScale) = voiceSpecs[voiceKey] ?: voiceSpecs.values.first()
        val effectiveLenScale = baseLenScale / speed.coerceIn(0.5f, 2.0f)

        return lock.withLock {
            runCatching {
                val tokenIds = tokenize(text)
                if (tokenIds.size < 3) return@runCatching null
                val tLen = tokenIds.size

                var muXFlat: FloatArray
                var logwFlat: FloatArray
                var condFlat: FloatArray

                val tokT = OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(tokenIds), longArrayOf(1L, tLen.toLong()))
                val lenT = OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(longArrayOf(tLen.toLong())), longArrayOf(1L))
                val langT = OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(longArrayOf(langId)), longArrayOf(1L))
                val spkT = OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(longArrayOf(spkId)), longArrayOf(1L))
                val styT = OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(longArrayOf(styleId)), longArrayOf(1L))

                tokT.use { t1 ->
                    lenT.use { t2 ->
                        langT.use { t3 ->
                            spkT.use { t4 ->
                                styT.use { t5 ->
                                    val res = encSess.run(
                                        mapOf(
                                            "tokens" to t1,
                                            "token_lengths" to t2,
                                            "language" to t3,
                                            "speaker" to t4,
                                            "style" to t5
                                        )
                                    )
                                    res.use { r ->
                                        muXFlat = toFloatArray((r[0] as OnnxTensor))
                                        logwFlat = toFloatArray((r[1] as OnnxTensor))
                                        condFlat = toFloatArray((r[2] as OnnxTensor))
                                    }
                                }
                            }
                        }
                    }
                }

                // Compute integer durations per token
                val durations = IntArray(tLen)
                var rawFrames = 0
                for (i in 0 until tLen) {
                    val d = max(1, ceil(exp(logwFlat[i].toDouble()) * effectiveLenScale).toInt())
                    durations[i] = d
                    rawFrames += d
                }
                if (rawFrames < 4) return@runCatching null
                val frames = if (rawFrames % 2 == 0) rawFrames else rawFrames + 1
                val nFeats = 100

                // Expand mu_x [1, 100, tLen] -> mu [1, 100, frames] (channel-major: c * frames + f)
                val mu = FloatArray(nFeats * frames)
                val mask = FloatArray(frames) { f -> if (f < rawFrames) 1f else 0f }
                var curF = 0
                for (tokIdx in 0 until tLen) {
                    val dur = durations[tokIdx]
                    for (d in 0 until dur) {
                        val f = curF + d
                        for (c in 0 until nFeats) {
                            mu[c * frames + f] = muXFlat[c * tLen + tokIdx]
                        }
                    }
                    curF += dur
                }

                // Matcha OT-CFM starts from pure Gaussian noise z ~ N(0, temperature^2 I), masked
                val rng = Random(42L)
                val x = FloatArray(nFeats * frames)
                for (c in 0 until nFeats) {
                    for (f in 0 until rawFrames) {
                        x[c * frames + f] = rng.nextGaussian().toFloat() * temperature
                    }
                }

                // Euler CFM ODE solver (n_timesteps = 4)
                val dt = 1.0f / nTimesteps
                val maskT = OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(mask), longArrayOf(1L, 1L, frames.toLong()))
                val muT = OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(mu), longArrayOf(1L, nFeats.toLong(), frames.toLong()))
                val condT = OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(condFlat), longArrayOf(1L, condFlat.size.toLong()))

                maskT.use { mT ->
                    muT.use { uT ->
                        condT.use { cT ->
                            for (step in 0 until nTimesteps) {
                                val tVal = step.toFloat() / nTimesteps
                                val xT = OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(x), longArrayOf(1L, nFeats.toLong(), frames.toLong()))
                                val tT = OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(floatArrayOf(tVal)), longArrayOf(1L))
                                var vFlat: FloatArray
                                xT.use { xt ->
                                    tT.use { tt ->
                                        val fRes = flowSess.run(
                                            mapOf(
                                                "x" to xt,
                                                "mask" to mT,
                                                "mu" to uT,
                                                "t" to tt,
                                                "cond" to cT
                                            )
                                        )
                                        fRes.use { fr ->
                                            vFlat = toFloatArray(fr[0] as OnnxTensor)
                                        }
                                    }
                                }
                                for (c in 0 until nFeats) {
                                    val base = c * frames
                                    for (f in 0 until rawFrames) {
                                        x[base + f] += dt * vFlat[base + f]
                                    }
                                    for (f in rawFrames until frames) {
                                        x[base + f] = 0f
                                    }
                                }
                            }
                        }
                    }
                }

                // Denormalize mel: mel = x * melStd + melMean (slice to rawFrames)
                val mel = FloatArray(nFeats * rawFrames)
                for (c in 0 until nFeats) {
                    for (f in 0 until rawFrames) {
                        mel[c * rawFrames + f] = x[c * frames + f] * melStd + melMean
                    }
                }

                // Run Vocos vocoder.onnx -> real [1, 513, rawFrames], imag [1, 513, rawFrames]
                var realFlat: FloatArray
                var imagFlat: FloatArray
                val melT = OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(mel), longArrayOf(1L, nFeats.toLong(), rawFrames.toLong()))
                melT.use { mt ->
                    val vRes = vocSess.run(mapOf("mel" to mt))
                    vRes.use { vr ->
                        realFlat = toFloatArray(vr[0] as OnnxTensor)
                        imagFlat = toFloatArray(vr[1] as OnnxTensor)
                    }
                }

                val wav = istftVocos(realFlat, imagFlat, rawFrames)
                wav to sampleRate
            }.getOrNull()
        }
    }

    private fun tokenize(text: String): LongArray {
        val norm = Normalizer.normalize(text.trim(), Normalizer.Form.NFC)
            .replace(Regex("\\s+"), " ")
        val raw = ArrayList<Long>(norm.length)
        for (ch in norm) {
            raw.add(vocabMap[ch.toString()] ?: 1L) // 1 = <unk>
        }
        if (!addBlank) return raw.toLongArray()
        return LongArray(raw.size * 2 + 1) { idx ->
            if (idx % 2 == 0) 0L else raw[idx / 2]
        }
    }

    private fun toFloatArray(tensor: OnnxTensor): FloatArray {
        val fb = tensor.floatBuffer
        val arr = FloatArray(fb.remaining())
        fb.get(arr)
        return arr
    }

    /**
     * Vocos center-padded ISTFT (n_fft=1024, hop=256, Hann window).
     */
    private fun istftVocos(realFlat: FloatArray, imagFlat: FloatArray, frames: Int): FloatArray {
        val nBins = nFft / 2 + 1 // 513
        val totalLen = (frames - 1) * hopLength + nFft
        val outBuf = FloatArray(totalLen)
        val winSum = FloatArray(totalLen)

        val re = FloatArray(nFft)
        val im = FloatArray(nFft)

        for (f in 0 until frames) {
            // Fill Hermitian-symmetric spectrum for IFFT
            for (k in 0 until nBins) {
                val idx = k * frames + f
                re[k] = realFlat[idx]
                im[k] = imagFlat[idx]
            }
            for (k in 1 until nFft / 2) {
                re[nFft - k] = re[k]
                im[nFft - k] = -im[k]
            }
            ifftRadix2(re, im)

            val offset = f * hopLength
            for (n in 0 until nFft) {
                val w = hannWindow[n]
                outBuf[offset + n] += re[n] * w
                winSum[offset + n] += w * w
            }
        }

        val pad = nFft / 2
        val trimmedLen = max(0, totalLen - 2 * pad)
        val wav = FloatArray(trimmedLen)
        for (i in 0 until trimmedLen) {
            val idx = i + pad
            val denom = winSum[idx]
            val s = if (denom > 1e-8f) outBuf[idx] / denom else outBuf[idx]
            wav[i] = min(1f, max(-1f, s))
        }
        return wav
    }

    private fun ifftRadix2(re: FloatArray, im: FloatArray) {
        val n = re.size
        // Bit-reversal permutation
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        // Cooley-Tukey butterflies (inverse: +sin)
        var len = 2
        while (len <= n) {
            val half = len shr 1
            val ang = 2.0 * PI / len
            val wStepRe = cos(ang).toFloat()
            val wStepIm = sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var wRe = 1f
                var wIm = 0f
                for (k in 0 until half) {
                    val uRe = re[i + k]
                    val uIm = im[i + k]
                    val tRe = re[i + k + half] * wRe - im[i + k + half] * wIm
                    val tIm = re[i + k + half] * wIm + im[i + k + half] * wRe
                    re[i + k] = uRe + tRe
                    im[i + k] = uIm + tIm
                    re[i + k + half] = uRe - tRe
                    im[i + k + half] = uIm - tIm
                    val nextWRe = wRe * wStepRe - wIm * wStepIm
                    wIm = wRe * wStepIm + wIm * wStepRe
                    wRe = nextWRe
                }
                i += len
            }
            len = len shl 1
        }
        val invN = 1f / n
        for (i in 0 until n) {
            re[i] *= invN
            im[i] *= invN
        }
    }
}
