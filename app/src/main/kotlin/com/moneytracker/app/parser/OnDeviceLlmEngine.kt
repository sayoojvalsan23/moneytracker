package com.moneytracker.app.parser

import android.content.Context
import android.util.Log
import com.google.mediapipe.tasks.genai.llminference.LlmInference
import com.google.mlkit.genai.common.DownloadStatus
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.moneytracker.app.data.ParserSource
import com.moneytracker.app.data.SpendCategories
import com.moneytracker.app.data.Transaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

enum class LocalLlmBackend {
    GEMINI_NANO,
    MEDIAPIPE_GEMMA,
    RULES_ONLY
}

/**
 * Real On-Device Local AI Engine with automatic 2-tier neural fallback:
 *   1. Google Gemini Nano via ML Kit GenAI Prompt API (AICore — Pixel 8/9/10, S24/S25+, etc.)
 *   2. MediaPipe GenAI / LiteRT-LM (Gemma .task/.bin in /data/local/tmp/llm/ or app filesDir)
 *   3. Fast on-device deterministic + token classifier (always available on all devices)
 */
class OnDeviceLlmEngine(private val context: Context) {

    private var geminiNano: GenerativeModel? = null
    private var mediaPipeLlm: LlmInference? = null

    private val _backend = MutableStateFlow(LocalLlmBackend.RULES_ONLY)
    val backend: StateFlow<LocalLlmBackend> = _backend.asStateFlow()

    private val _statusLabel = MutableStateFlow("Checking Gemini Nano & local models...")
    val statusLabel: StateFlow<String> = _statusLabel.asStateFlow()

    suspend fun initialize(): LocalLlmBackend = withContext(Dispatchers.IO) {
        // Priority 1: Try Google Gemini Nano (ML Kit GenAI Prompt API)
        try {
            val client = Generation.getClient()
            when (client.checkStatus()) {
                FeatureStatus.AVAILABLE -> {
                    geminiNano = client
                    _backend.value = LocalLlmBackend.GEMINI_NANO
                    _statusLabel.value = "Gemini Nano (On-Device AICore Ready)"
                    return@withContext LocalLlmBackend.GEMINI_NANO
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
                        return@withContext LocalLlmBackend.GEMINI_NANO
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

        // Priority 2: Try MediaPipe GenAI / LiteRT-LM local Gemma .task/.bin model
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
                return@withContext LocalLlmBackend.MEDIAPIPE_GEMMA
            } catch (e: Exception) {
                Log.w(TAG, "MediaPipe model load failed: ${e.message}")
            }
        }

        // Fallback: Fast on-device rule + token classifier
        _backend.value = LocalLlmBackend.RULES_ONLY
        _statusLabel.value = "Local Parser Active (Gemini Nano unsupported on this device; push Gemma .task to /data/local/tmp/llm/)"
        return@withContext LocalLlmBackend.RULES_ONLY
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
     * Enriches ambiguous or low-confidence bank SMS transactions using Gemini Nano or MediaPipe Gemma.
     */
    suspend fun enrichTransaction(tx: Transaction): Transaction {
        if (_backend.value == LocalLlmBackend.RULES_ONLY) return tx
        val categories = SpendCategories.all.joinToString(", ")
        val prompt = """
            Extract clean merchant name and category from this Indian bank SMS.
            Categories: [$categories]
            SMS: "${tx.rawSms.take(280)}"
            Reply ONLY as compact JSON: {"merchant":"...","category":"..."}
        """.trimIndent()

        val raw = generate(prompt) ?: return tx
        return try {
            val start = raw.indexOf('{')
            val end = raw.lastIndexOf('}')
            if (start >= 0 && end > start) {
                val obj = JSONObject(raw.substring(start, end + 1))
                val merchant = obj.optString("merchant").trim().ifBlank { tx.merchant }
                val cat = obj.optString("category").trim().let { c ->
                    SpendCategories.all.firstOrNull { it.equals(c, ignoreCase = true) } ?: tx.category
                }
                tx.copy(
                    merchant = merchant.take(120),
                    category = cat,
                    parserSource = ParserSource.LOCAL_LLM,
                    confidence = 0.95
                )
            } else tx
        } catch (e: Exception) {
            tx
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

    fun close() {
        runCatching { geminiNano?.close() }
        runCatching { mediaPipeLlm?.close() }
        geminiNano = null
        mediaPipeLlm = null
    }

    companion object {
        private const val TAG = "OnDeviceLlmEngine"
    }
}
