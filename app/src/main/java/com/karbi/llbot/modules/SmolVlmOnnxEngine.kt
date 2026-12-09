package com.karbi.llbot.modules

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.TensorInfo
import java.nio.IntBuffer
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Locale

class SmolVlmOnnxEngine(
    private val context: Context,
    private val modelManager: SmolVlmModelManager
) {
    private val ortEnv: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }
    private var visionSession: OrtSession? = null
    private var embedSession: OrtSession? = null
    private var decoderSession: OrtSession? = null
    private var tokenizer: SmolVlmTokenizer? = null
    private var loadedDirPath: String? = null

    private val imgSize = 512
    private val maxNewTokens = 64

    @Synchronized
    private fun ensureLoaded(): Boolean {
        val dir: File = modelManager.modelDir
        if (!modelManager.isReady()) return false
        if (loadedDirPath == dir.absolutePath &&
            visionSession != null && embedSession != null &&
            decoderSession != null && tokenizer != null
        ) {
            return true
        }

        close()
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(4)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.BASIC_OPT)
        }

        return runCatching {
            visionSession = ortEnv.createSession(File(dir, "vision_encoder_q4.onnx").absolutePath, opts)
            embedSession = ortEnv.createSession(File(dir, "embed_tokens_int8.onnx").absolutePath, opts)
            decoderSession = ortEnv.createSession(File(dir, "decoder_model_merged_q4.onnx").absolutePath, opts)
            tokenizer = SmolVlmTokenizer(File(dir, "tokenizer.json"))
            loadedDirPath = dir.absolutePath
            true
        }.getOrElse {
            close()
            false
        }
    }

    suspend fun analyzeImage(imageUri: Uri, customPrompt: String? = null): VisionScanResult =
        withContext(Dispatchers.Default) {
            if (!ensureLoaded()) {
                return@withContext VisionScanResult.Failure(
                    "SmolVLM-256M model files are not ready. Download them in Menu (≡) -> Languages, Models & Voices."
                )
            }

            val vSess = visionSession ?: return@withContext VisionScanResult.Failure("Vision encoder unavailable.")
            val eSess = embedSession ?: return@withContext VisionScanResult.Failure("Token embedding unavailable.")
            val dSess = decoderSession ?: return@withContext VisionScanResult.Failure("Language decoder unavailable.")
            val tok = tokenizer ?: return@withContext VisionScanResult.Failure("Tokenizer unavailable.")

            val pixelValues = loadAspectPaddedChw(imageUri)
                ?: return@withContext VisionScanResult.Failure("Unable to decode image for SmolVLM-256M.")

            val question = customPrompt?.trim()?.takeIf { it.isNotEmpty() }
                ?: "Describe what you see in detail, including objects, text, and scene."

            val rawAnswer = runCatching {
                generateFullVlmReply(vSess, eSess, dSess, tok, pixelValues, question)
            }.getOrElse { ex ->
                return@withContext VisionScanResult.Failure("SmolVLM-256M inference error: ${ex.message ?: "unknown"}")
            }

            val cleaned = cleanRawVlmOutput(rawAnswer)
            if (cleaned.isBlank()) {
                return@withContext VisionScanResult.Failure("SmolVLM-256M returned an empty description.")
            }

            val detailLabel = if (customPrompt.isNullOrBlank()) {
                "SmolVLM-256M Raw VLM"
            } else {
                "SmolVLM-256M VQA"
            }
            VisionScanResult.Success(
                scanType = "SmolVLM-256M",
                detectedEnglish = cleaned,
                detail = detailLabel
            )
        }

    private fun generateFullVlmReply(
        vSess: OrtSession,
        eSess: OrtSession,
        dSess: OrtSession,
        tok: SmolVlmTokenizer,
        pixelValues: FloatArray,
        question: String
    ): String {
        val imgTokenId = tok.tokenId("<image>") ?: 49190L
        val imageSeqLen = 64

        val imgInputName = vSess.inputNames.firstOrNull() ?: "pixel_values"
        val imgTensor = OnnxTensor.createTensor(
            ortEnv,
            FloatBuffer.wrap(pixelValues),
            longArrayOf(1L, 1L, 3L, imgSize.toLong(), imgSize.toLong())
        )

        val visionEmbeds: FloatArray = imgTensor.use { t ->
            val maskTensor = buildPixelAttentionMaskTensor(ortEnv, vSess, imgSize, imgSize)
            try {
                val vInputs = LinkedHashMap<String, OnnxTensor>().apply {
                    put(imgInputName, t)
                    if (maskTensor != null) {
                        val mName = vSess.inputNames.firstOrNull { it.contains("attention_mask", ignoreCase = true) }
                        if (mName != null) put(mName, maskTensor)
                    }
                }
                vSess.run(vInputs).use { res ->
                    val outVal = res.firstOrNull()?.value
                    extractFlatFloats(outVal, imageSeqLen)
                }
            } finally {
                maskTensor?.close()
            }
        }

        val hiddenDim = (visionEmbeds.size / imageSeqLen).coerceAtLeast(1)
        val promptText = "<|im_start|>user\n<image>$question<|im_end|>\n<|im_start|>assistant\n"
        val promptIds = tok.encode(promptText)
        val inputIdsList = ArrayList<Long>(promptIds.size + imageSeqLen + maxNewTokens)
        var replacedImagePlaceholder = false
        for (id in promptIds) {
            if (id == imgTokenId && !replacedImagePlaceholder) {
                repeat(imageSeqLen) { inputIdsList.add(imgTokenId) }
                replacedImagePlaceholder = true
            } else {
                inputIdsList.add(id)
            }
        }
        if (!replacedImagePlaceholder) {
            val prefix = ArrayList<Long>(imageSeqLen + promptIds.size)
            repeat(imageSeqLen) { prefix.add(imgTokenId) }
            promptIds.forEach { prefix.add(it) }
            inputIdsList.clear()
            inputIdsList.addAll(prefix)
        }

        val generatedIds = ArrayList<Long>(maxNewTokens)
        val eosIds = tok.eosTokenIds()
        val recentCounts = HashMap<Long, Int>()

        val embedInName = eSess.inputNames.firstOrNull() ?: "input_ids"
        val decInputsEmbedName = dSess.inputNames.firstOrNull { it.contains("embeds", ignoreCase = true) } ?: "inputs_embeds"
        val decMaskName = dSess.inputNames.firstOrNull { it.contains("mask", ignoreCase = true) }
        val decPosName = dSess.inputNames.firstOrNull { it.contains("position", ignoreCase = true) }

                val existingImgSlots = inputIdsList.count { it == imgTokenId }
        val targetImgSlots = if (visionEmbeds.isNotEmpty() && imageSeqLen > 1) imageSeqLen else existingImgSlots
        if (imgTokenId != null && visionEmbeds.isNotEmpty() && targetImgSlots > existingImgSlots) {
            val firstIdx = inputIdsList.indexOf(imgTokenId)
            val neededExtra = targetImgSlots - existingImgSlots
            if (firstIdx >= 0) {
                repeat(neededExtra) { inputIdsList.add(firstIdx, imgTokenId) }
            } else {
                val insertAt = if (inputIdsList.size > 2) 2 else inputIdsList.size
                repeat(targetImgSlots) { idx -> inputIdsList.add(insertAt + idx, imgTokenId) }
            }
        }
        var currentIds = inputIdsList.toLongArray()
        var step = 0
        while (step < maxNewTokens) {
            val seqLen = currentIds.size
            val idsTensor = OnnxTensor.createTensor(
                ortEnv,
                LongBuffer.wrap(currentIds),
                longArrayOf(1L, seqLen.toLong())
            )
            val tokenEmbeds = idsTensor.use { itId ->
                eSess.run(mapOf(embedInName to itId)).use { eRes ->
                    extractFlatFloats(eRes.firstOrNull()?.value, seqLen)
                }
            }

            val fusedEmbeds = FloatArray(seqLen * hiddenDim)
            val vSliceLen = minOf(visionEmbeds.size, imageSeqLen * hiddenDim)
            System.arraycopy(tokenEmbeds, 0, fusedEmbeds, 0, minOf(fusedEmbeds.size, tokenEmbeds.size))
            if (step == 0) {
                val imgPositions = currentIds.indices.filter { currentIds[it] == imgTokenId }
                val count = minOf(imgPositions.size, vSliceLen / hiddenDim)
                for (i in 0 until count) {
                    val dstStart = imgPositions[i] * hiddenDim
                    val srcStart = i * hiddenDim
                    if (dstStart + hiddenDim <= fusedEmbeds.size && srcStart + hiddenDim <= visionEmbeds.size) {
                        System.arraycopy(visionEmbeds, srcStart, fusedEmbeds, dstStart, hiddenDim)
                    }
                }
            }

            val feed = LinkedHashMap<String, OnnxTensor>()
            val embedsTensor = OnnxTensor.createTensor(
                ortEnv,
                FloatBuffer.wrap(fusedEmbeds),
                longArrayOf(1L, currentIds.size.toLong(), hiddenDim.toLong())
            )
            feed[decInputsEmbedName] = embedsTensor

            val maskTensor = if (decMaskName != null) {
                OnnxTensor.createTensor(
                    ortEnv,
                    LongBuffer.wrap(LongArray(seqLen) { 1L }),
                    longArrayOf(1L, seqLen.toLong())
                ).also { feed[decMaskName] = it }
            } else null

            val posTensor = if (decPosName != null) {
                val startPos = if (step == 0) 0L else (inputIdsList.size - seqLen).toLong()
                OnnxTensor.createTensor(
                    ortEnv,
                    LongBuffer.wrap(LongArray(seqLen) { idx -> startPos + idx }),
                    longArrayOf(1L, seqLen.toLong())
                ).also { feed[decPosName] = it }
            } else null

            var nextToken = -1L
            try {
                dSess.run(feed).use { dRes ->
                    val logitsVal = dRes.get("logits").orElse(null)?.value ?: dRes.firstOrNull()?.value
                    val logitsArr = extractLastStepLogits(logitsVal, seqLen)
                    nextToken = selectNextTokenWithPenalty(logitsArr, recentCounts, eosIds)
                }
            } finally {
                embedsTensor.close()
                maskTensor?.close()
                posTensor?.close()
            }

            if (nextToken < 0L || nextToken in eosIds) break
            generatedIds.add(nextToken)
            recentCounts[nextToken] = (recentCounts[nextToken] ?: 0) + 1
            currentIds = longArrayOf(nextToken)
            step++
        }

        return tok.decode(generatedIds)
    }

    private fun selectNextTokenWithPenalty(
        logits: FloatArray,
        counts: Map<Long, Int>,
        eosIds: Set<Long>
    ): Long {
        if (logits.isEmpty()) return -1L
        var bestIdx = -1
        var bestScore = Float.NEGATIVE_INFINITY
        for (i in logits.indices) {
            val id = i.toLong()
            if (id in eosIds && counts.isEmpty()) continue
            var score = logits[i]
            val c = counts[id] ?: 0
            if (c > 0) {
                score -= (0.85f * c)
            }
            if (score > bestScore) {
                bestScore = score
                bestIdx = i
            }
        }
        return bestIdx.toLong()
    }

    private fun extractFlatFloats(value: Any?, expectedSeqLen: Int): FloatArray = when (value) {
        is Array<*> -> {
            val out = ArrayList<Float>(expectedSeqLen * 576)
            fun flatten(node: Any?) {
                when (node) {
                    is FloatArray -> for (v in node) out.add(v)
                    is Array<*> -> for (child in node) flatten(child)
                }
            }
            flatten(value)
            out.toFloatArray()
        }
        is FloatBuffer -> {
            val copy = FloatArray(value.remaining())
            value.duplicate().get(copy)
            copy
        }
        else -> FloatArray(0)
    }

    private fun extractLastStepLogits(value: Any?, seqLen: Int): FloatArray = when (value) {
        is Array<*> -> {
            val batch0 = value.firstOrNull() as? Array<*>
            val lastIdx = ((batch0?.size ?: 1) - 1).coerceAtLeast(0)
            (batch0?.getOrNull(lastIdx) as? FloatArray) ?: FloatArray(0)
        }
        else -> FloatArray(0)
    }

    private fun loadAspectPaddedChw(uri: Uri): FloatArray? {
        val rawBitmap = context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream)
        } ?: return null

        val rotDeg = readExifRotation(uri)
        val oriented = if (rotDeg != 0) {
            val m = Matrix().apply { postRotate(rotDeg.toFloat()) }
            Bitmap.createBitmap(rawBitmap, 0, 0, rawBitmap.width, rawBitmap.height, m, true).also {
                if (it != rawBitmap) rawBitmap.recycle()
            }
        } else rawBitmap

        val srcW = oriented.width.coerceAtLeast(1)
        val srcH = oriented.height.coerceAtLeast(1)
        val scale = minOf(imgSize.toFloat() / srcW, imgSize.toFloat() / srcH)
        val scaledW = (srcW * scale).toInt().coerceIn(1, imgSize)
        val scaledH = (srcH * scale).toInt().coerceIn(1, imgSize)

        val resized = Bitmap.createScaledBitmap(oriented, scaledW, scaledH, true)
        if (resized != oriented) oriented.recycle()

        val canvasBitmap = Bitmap.createBitmap(imgSize, imgSize, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(canvasBitmap)
        canvas.drawColor(Color.rgb(128, 128, 128))
        val dx = ((imgSize - scaledW) / 2f)
        val dy = ((imgSize - scaledH) / 2f)
        canvas.drawBitmap(resized, dx, dy, null)
        resized.recycle()

        return try {
            val totalPixels = imgSize * imgSize
            val pixels = IntArray(totalPixels)
            canvasBitmap.getPixels(pixels, 0, imgSize, 0, 0, imgSize, imgSize)
            val chw = FloatArray(3 * totalPixels)
            for (i in 0 until totalPixels) {
                val px = pixels[i]
                val r = ((px shr 16) and 0xFF) / 255.0f
                val g = ((px shr 8) and 0xFF) / 255.0f
                val b = (px and 0xFF) / 255.0f
                chw[i] = (r - 0.5f) / 0.5f
                chw[totalPixels + i] = (g - 0.5f) / 0.5f
                chw[2 * totalPixels + i] = (b - 0.5f) / 0.5f
            }
            chw
        } finally {
            canvasBitmap.recycle()
        }
    }

    private fun readExifRotation(uri: Uri): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return 0
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { s ->
                when (ExifInterface(s).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270
                    else -> 0
                }
            } ?: 0
        }.getOrDefault(0)
    }

    private fun cleanRawVlmOutput(raw: String): String = raw
        .replace(Regex("<\\|im_start\\|>|<\\|im_end\\|>|<image>|<end_of_utterance>"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
        .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.ROOT) else it.toString() }


    private fun buildPixelAttentionMaskTensor(
        env: OrtEnvironment,
        session: OrtSession,
        height: Int,
        width: Int
    ): OnnxTensor? {
        val maskName = session.inputNames.firstOrNull { it.contains("attention_mask", ignoreCase = true) }
            ?: return null
        val info = session.inputInfo[maskName]?.info as? TensorInfo
        val shape = info?.shape
        val dims: LongArray = if (shape != null && shape.isNotEmpty()) {
            LongArray(shape.size) { idx ->
                val d = shape[idx]
                when {
                    d > 0L -> d
                    idx == 0 -> 1L
                    idx == shape.size - 1 -> width.toLong()
                    idx == shape.size - 2 -> height.toLong()
                    else -> 1L
                }
            }
        } else {
            longArrayOf(1L, 1L, height.toLong(), width.toLong())
        }
        val total = dims.fold(1L) { acc, v -> acc * v }.toInt().coerceAtLeast(1)
        return when (info?.type) {
            OnnxJavaType.FLOAT -> {
                val arr = FloatArray(total) { 1.0f }
                OnnxTensor.createTensor(env, java.nio.FloatBuffer.wrap(arr), dims)
            }
            OnnxJavaType.INT32 -> {
                val arr = IntArray(total) { 1 }
                OnnxTensor.createTensor(env, java.nio.IntBuffer.wrap(arr), dims)
            }
            OnnxJavaType.BOOL -> {
                val arr = BooleanArray(total) { true }
                OnnxTensor.createTensor(env, ByteBuffer.allocateDirect(total).apply { repeat(total) { put(1.toByte()) }; rewind() }, dims, OnnxJavaType.BOOL)
            }
            else -> {
                val arr = LongArray(total) { 1L }
                OnnxTensor.createTensor(env, java.nio.LongBuffer.wrap(arr), dims)
            }
        }
    }

    fun close() {
        runCatching { visionSession?.close() }
        runCatching { embedSession?.close() }
        runCatching { decoderSession?.close() }
        visionSession = null
        embedSession = null
        decoderSession = null
        tokenizer = null
        loadedDirPath = null
    }
}
