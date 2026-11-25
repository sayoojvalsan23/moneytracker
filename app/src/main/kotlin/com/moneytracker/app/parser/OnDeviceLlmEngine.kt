package com.moneytracker.app.parser

import android.content.Context
import android.util.Log
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.moneytracker.app.data.ParserSource
import com.moneytracker.app.data.PaymentRail
import com.moneytracker.app.data.SpendCategories
import com.moneytracker.app.data.Transaction
import com.moneytracker.app.data.TransactionType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.abs

enum class LocalLlmBackend {
    GEMINI_NANO,
    MEDIAPIPE_GEMMA,
    RULES_ONLY
}

/**
 * Real On-Device Local AI Engine with automatic 2-tier neural fallback:
 *   1. Google Gemini Nano via ML Kit GenAI Prompt API (AICore — Pixel 8/9/10, S24/S25+, etc.)
 *   2. MediaPipe GenAI / LiteRT-LM (Gemma .task/.bin in /data/local/tmp/llm/ or app filesDir)
 *   3. Fast multi-currency deterministic parser fallback
 */
class OnDeviceLlmEngine(private val context: Context) {

    private var geminiNano: GenerativeModel? = null
    private var mediaPipeLlm: LlmInference? = null
    val feedbackStore = FeedbackMemoryStore(context)

    private val _backend = MutableStateFlow(LocalLlmBackend.RULES_ONLY)
    val backend: StateFlow<LocalLlmBackend> = _backend.asStateFlow()

    private val _statusLabel = MutableStateFlow("Checking Gemini Nano & local models...")
    val statusLabel: StateFlow<String> = _statusLabel.asStateFlow()

    private val _downloadProgress = MutableStateFlow<Float?>(null)
    val downloadProgress: StateFlow<Float?> = _downloadProgress.asStateFlow()

    private val _isInitializing = MutableStateFlow(true)
    val isInitializing: StateFlow<Boolean> = _isInitializing.asStateFlow()

    suspend fun initialize(): LocalLlmBackend = withContext(Dispatchers.IO) {
        _isInitializing.value = true
        try {
            return@withContext initializeInternal()
        } finally {
            _isInitializing.value = false
        }
    }

    private suspend fun initializeInternal(): LocalLlmBackend {
        try {
            val client = Generation.getClient()
            when (client.checkStatus()) {
                FeatureStatus.AVAILABLE -> {
                    geminiNano = client
                    _backend.value = LocalLlmBackend.GEMINI_NANO
                    _statusLabel.value = "Gemini Nano (On-Device AICore Ready)"
                    return LocalLlmBackend.GEMINI_NANO
                }
                FeatureStatus.DOWNLOADABLE -> {
                    _statusLabel.value = "Downloading Gemini Nano on-device..."
                    var completed = false
                    client.download().collect { dl ->
                        when (dl) {
                            is DownloadStatus.DownloadProgress -> {
                                val mb = dl.totalBytesDownloaded / (1024 * 1024)
                                _statusLabel.value = "Downloading Gemini Nano (${mb}MB)..."
                            }
                            DownloadStatus.DownloadCompleted -> {
                                completed = true
                            }
                            else -> Unit
                        }
                    }
                    if (completed) {
                        geminiNano = client
                        _backend.value = LocalLlmBackend.GEMINI_NANO
                        _statusLabel.value = "Gemini Nano (On-Device Ready)"
                        return LocalLlmBackend.GEMINI_NANO
                    }
                }
                else -> {
                    Log.i(TAG, "Gemini Nano unavailable on this device, checking MediaPipe Gemma...")
                    runCatching { client.close() }
                }
            }
        } catch (e: Exception) {
            Log.i(TAG, "Gemini Nano check skipped: ${e.message}")
        }

        val modelFile = findMediaPipeModelFile()
        if (modelFile != null) {
            try {
                _statusLabel.value = "Loading ${modelFile.name}..."
                val options = LlmInference.LlmInferenceOptions.builder()
                    .setModelPath(modelFile.absolutePath)
                    .setMaxTokens(256)
                    .build()
                mediaPipeLlm = LlmInference.createFromOptions(context, options)
                _backend.value = LocalLlmBackend.MEDIAPIPE_GEMMA
                _statusLabel.value = "${modelFile.name} (On-Device Ready)"
                return LocalLlmBackend.MEDIAPIPE_GEMMA
            } catch (e: Exception) {
                Log.w(TAG, "MediaPipe model load failed: ${e.message}")
            }
        }

        _backend.value = LocalLlmBackend.RULES_ONLY
        _statusLabel.value = "On-Device AI model required — tap Download to continue"
        return LocalLlmBackend.RULES_ONLY
    }

    private fun findMediaPipeModelFile(): File? {
        val dirs = listOf(
            File(context.filesDir, "models"),
            context.getExternalFilesDir("models"),
            File("/data/local/tmp/llm")
        )
        for (dir in dirs) {
            if (dir != null && dir.exists() && dir.isDirectory) {
                val file = dir.listFiles()?.firstOrNull { f ->
                    f.isFile && (f.name.endsWith(".task") || f.name.endsWith(".bin") || f.name.endsWith(".litertlm"))
                }
                if (file != null) return file
            }
        }
        return null
    }

    private suspend fun generate(prompt: String): String? = withContext(Dispatchers.IO) {
        geminiNano?.let { nano ->
            return@withContext runCatching {
                nano.generateContent(prompt).candidates.firstOrNull()?.text?.trim()
            }.getOrNull()
        }
        mediaPipeLlm?.let { mp ->
            return@withContext runCatching { mp.generateResponse(prompt).trim() }.getOrNull()
        }
        return@withContext null
    }

    /**
     * Full on-device LLM extraction for a bank/card/UPI SMS.
     *
     * Instructs Gemini Nano to:
     *  - Extract ONLY the actual spent/credited transaction amount + its currency code (INR, VND, USD, etc.)
     *  - NEVER extract Avl Lmt / Available Limit / Avl Bal / Credit Limit as the transaction amount
     *  - Reject non-transaction SMS (OTPs, promos, bill reminders)
     *  - Convert foreign currency cleanly to INR using [CurrencyConverter]
     */
    suspend fun parseBankSmsWithLlm(sender: String, body: String, timestamp: Long): Transaction? {
        val baseline = LocalSmsParser.parse(sender, body, timestamp)
        if (_backend.value == LocalLlmBackend.RULES_ONLY) return baseline

        val cleanBody = body.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
        val categories = SpendCategories.all.joinToString(", ")
        val learnedBlock = feedbackStore.buildFewShotPromptBlock(sender)
        val prompt = """
            You extract Indian bank SMS transactions.
            CRITICAL RULES:
            1. Extract ONLY the actual spent/debited/credited transaction amount and its 3-letter currency (INR, VND, USD, EUR, GBP, AED, SGD, THB, JPY, etc.).
            2. NEVER use "Avl Lmt", "Avail Limit", "Available Limit", "Avl Bal", "Available Balance", or "Credit Limit" as the amount!
            3. If this SMS is NOT a completed money debit/credit — including ANY marketing promo, sale, discount, coupon, minimum purchase offer, OTP, bill reminder, limit update, or failed txn — reply ONLY: {"is_tx":false}
            4. Categories: [$categories]$learnedBlock
            SMS: "${cleanBody.take(360)}"
            Reply ONLY valid JSON:
            {"is_tx":true,"amount":446000,"currency":"VND","type":"DEBIT","merchant":"Grab","category":"Travel & Fuel","bank":"ICICI"}
        """.trimIndent()

        val raw = generate(prompt) ?: return baseline
        return try {
            val start = raw.indexOf('{')
            val end = raw.lastIndexOf('}')
            if (start < 0 || end <= start) return baseline

            val obj = JSONObject(raw.substring(start, end + 1))
            if (!obj.optBoolean("is_tx", true)) return null

            val rawAmt = obj.optDouble("amount", Double.NaN)
            val rawCurr = CurrencyConverter.normalizeCode(obj.optString("currency", "INR"))

            // Safety guard: if the LLM accidentally returned an Avl Limit / Avl Balance value, fall back to baseline!
            val limitOrBalanceVals = LocalSmsParser.extractLimitAndBalanceValues(cleanBody)
            val llmGrabbedLimit = !rawAmt.isNaN() && limitOrBalanceVals.any { abs(it - rawAmt) < 0.01 }

            val finalAmountInr = if (!rawAmt.isNaN() && rawAmt > 0.0 && !llmGrabbedLimit) {
                CurrencyConverter.toInr(rawAmt, rawCurr)
            } else {
                baseline?.amount ?: return null
            }
            if (finalAmountInr <= 0.0 || finalAmountInr > 100_000_000.0) return baseline

            val typeStr = obj.optString("type", baseline?.type?.name ?: "DEBIT").uppercase(Locale.ROOT)
            val type = if (typeStr == "CREDIT") TransactionType.CREDIT else TransactionType.DEBIT

            val llmMerchant = obj.optString("merchant").trim().ifBlank { baseline?.merchant ?: "Bank Transaction" }
            val displayMerchant = if (!llmGrabbedLimit && CurrencyConverter.isForeign(rawCurr) && !llmMerchant.contains(rawCurr)) {
                val formattedRaw = if (rawAmt == rawAmt.toLong().toDouble()) "%,d".format(Locale.US, rawAmt.toLong()) else "%,.2f".format(Locale.US, rawAmt)
                "$llmMerchant ($rawCurr $formattedRaw)"
            } else {
                llmMerchant
            }

            val llmCategory = obj.optString("category").trim().let { c ->
                SpendCategories.all.firstOrNull { it.equals(c, ignoreCase = true) } ?: baseline?.category ?: "Other"
            }
            val bank = obj.optString("bank").trim().ifBlank { baseline?.bank ?: LocalSmsParser.detectBank(sender, cleanBody) }
            val rail = baseline?.paymentRail ?: LocalSmsParser.detectPaymentRail(cleanBody)

            Transaction(
                id = LocalSmsParser.generateStableId(sender, finalAmountInr, type.name, timestamp, cleanBody),
                amount = finalAmountInr,
                currency = "INR",
                type = type,
                merchant = displayMerchant.take(120),
                rawMerchant = baseline?.rawMerchant ?: llmMerchant.take(200),
                category = llmCategory,
                bank = bank.take(40),
                accountLast4 = baseline?.accountLast4 ?: "",
                paymentRail = rail,
                balanceAfter = baseline?.balanceAfter,
                timestamp = timestamp,
                sender = sender,
                rawSms = cleanBody.take(1000),
                parserSource = ParserSource.LOCAL_LLM,
                confidence = 0.96,
                createdAt = timestamp
            )
        } catch (e: Exception) {
            Log.w(TAG, "Gemini Nano parse fallback to rules: ${e.message}")
            baseline
        }
    }

    suspend fun answerWithContext(question: String, ledgerSummary: String): String? {
        if (_backend.value == LocalLlmBackend.RULES_ONLY) return null
        val prompt = """
            You are MoneyTracker's private on-device AI advisor.
            Ledger summary:
            $ledgerSummary

            Question: $question
            Answer concisely in 2-3 sentences using Indian Rupees (₹).
        """.trimIndent()
        return generate(prompt)
    }

    /**
     * Production 1-tap in-app downloader with HTTP Range resume support.
     *
     * Never deletes partial `.tmp` files on screen-off or network hiccups — resumes
     * seamlessly from the exact byte offset where it left off!
     */
    suspend fun downloadAndActivateLocalModel(): Boolean = withContext(Dispatchers.IO) {
        if (_downloadProgress.value != null) return@withContext false
        val targetDir = context.getExternalFilesDir("models") ?: File(context.filesDir, "models")
        if (!targetDir.exists()) targetDir.mkdirs()

        val finalFile = File(targetDir, DEFAULT_MODEL_FILENAME)
        if (finalFile.exists() && finalFile.length() > 100L * 1024 * 1024) {
            return@withContext initialize() != LocalLlmBackend.RULES_ONLY
        }

        val tmpFile = File(targetDir, "$DEFAULT_MODEL_FILENAME.tmp")
        var existingBytes = if (tmpFile.exists()) tmpFile.length() else 0L
        _downloadProgress.value = if (existingBytes > 0L) 0.01f else 0f
        _statusLabel.value = if (existingBytes > 0L) {
            "Resuming download from ${existingBytes / (1024 * 1024)}MB..."
        } else {
            "Starting On-Device AI download..."
        }

        return@withContext try {
            var url = URL(DEFAULT_MODEL_URL)
            var conn: HttpURLConnection
            var redirects = 0
            while (true) {
                conn = (url.openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 20_000
                    readTimeout = 60_000
                    setRequestProperty("User-Agent", "MoneyTracker-Android/1.0")
                    if (existingBytes > 0L) {
                        setRequestProperty("Range", "bytes=$existingBytes-")
                    }
                }
                val code = conn.responseCode
                if (code in 301..308 && redirects < 5) {
                    val loc = conn.getHeaderField("Location") ?: break
                    conn.disconnect()
                    url = URL(url, loc)
                    redirects++
                } else {
                    break
                }
            }

            val code = conn.responseCode
            val isResumed = code == 206
            if (code !in 200..299 && code != 206) {
                // If server rejected Range (416), start fresh
                if (code == 416) {
                    runCatching { tmpFile.delete() }
                }
                throw IllegalStateException("HTTP $code")
            }

            if (!isResumed) {
                existingBytes = 0L
            }
            val remainingBytes = conn.contentLengthLong.coerceAtLeast(1L)
            val totalBytes = existingBytes + remainingBytes
            var downloaded = existingBytes

            conn.inputStream.use { input ->
                FileOutputStream(tmpFile, isResumed).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var read: Int
                    while (input.read(buffer).also { read = it } != -1) {
                        output.write(buffer, 0, read)
                        downloaded += read
                        val frac = (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                        _downloadProgress.value = frac
                        val mb = downloaded / (1024 * 1024)
                        val totalMb = totalBytes / (1024 * 1024)
                        _statusLabel.value = "Downloading On-Device AI (${mb}MB / ${totalMb}MB)..."
                    }
                }
            }
            conn.disconnect()
            if (finalFile.exists()) finalFile.delete()
            tmpFile.renameTo(finalFile)
            _downloadProgress.value = null
            initialize() != LocalLlmBackend.RULES_ONLY
        } catch (e: Exception) {
            Log.e(TAG, "Model download interrupted (partial file kept for resume): ${e.message}", e)
            // Keep tmpFile on disk so next tap resumes from the exact byte offset!
            _downloadProgress.value = null
            val savedMb = if (tmpFile.exists()) tmpFile.length() / (1024 * 1024) else 0L
            _statusLabel.value = if (savedMb > 0L) {
                "Paused at ${savedMb}MB — tap Download to resume"
            } else {
                "AI download interrupted: ${e.message?.take(40)}"
            }
            false
        }
    }

    fun close() {
        runCatching { geminiNano?.close() }
        runCatching { mediaPipeLlm?.close() }
        geminiNano = null
        mediaPipeLlm = null
    }

    companion object {
        private const val TAG = "OnDeviceLlmEngine"
        private const val DEFAULT_MODEL_FILENAME = "Qwen2.5-0.5B-Instruct_q8.task"
        private const val DEFAULT_MODEL_URL =
            "https://huggingface.co/litert-community/Qwen2.5-0.5B-Instruct/resolve/main/Qwen2.5-0.5B-Instruct_multi-prefill-seq_q8_ekv1280.task"
    }
}
