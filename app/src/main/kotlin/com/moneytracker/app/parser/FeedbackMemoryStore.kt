package com.moneytracker.app.parser

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

enum class FeedbackLabel { DEBIT, CREDIT, IGNORE }

data class LearnedExample(
    val sender: String,
    val smsSnippet: String,
    val label: FeedbackLabel,
    val merchant: String = "",
    val category: String = "",
    val timestamp: Long = System.currentTimeMillis()
)

/**
 * On-device Few-Shot & Rule Memory Store.
 *
 * Persists:
 *  1. Few-shot examples injected into Gemini Nano / MediaPipe Gemma prompts.
 *  2. Learned Merchant -> Category overrides (fixing 1 txn fixes ALL past & future txns for that merchant!).
 *  3. Ignored SMS fingerprints (so promos you mark as Ignore NEVER come back on rescan!).
 */
class FeedbackMemoryStore(context: Context) {

    private val prefs = context.getSharedPreferences("money_tracker_feedback", Context.MODE_PRIVATE)

    fun getAll(): List<LearnedExample> {
        val raw = prefs.getString(KEY_EXAMPLES, "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                LearnedExample(
                    sender = obj.optString("sender"),
                    smsSnippet = obj.optString("smsSnippet"),
                    label = runCatching { FeedbackLabel.valueOf(obj.optString("label", "DEBIT")) }
                        .getOrDefault(FeedbackLabel.DEBIT),
                    merchant = obj.optString("merchant"),
                    category = obj.optString("category"),
                    timestamp = obj.optLong("timestamp", 0L)
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun record(example: LearnedExample) {
        val existing = getAll().filterNot {
            it.smsSnippet.equals(example.smsSnippet, ignoreCase = true)
        }
        val updated = (listOf(example) + existing).take(16)
        val arr = JSONArray()
        updated.forEach { ex ->
            arr.put(
                JSONObject().apply {
                    put("sender", ex.sender)
                    put("smsSnippet", ex.smsSnippet.take(160))
                    put("label", ex.label.name)
                    put("merchant", ex.merchant.take(60))
                    put("category", ex.category.take(40))
                    put("timestamp", ex.timestamp)
                }
            )
        }
        prefs.edit().putString(KEY_EXAMPLES, arr.toString()).apply()

        // Persist durable merchant-category & ignore rules so rescans never lose user edits!
        if (example.label == FeedbackLabel.IGNORE) {
            addIgnoredFingerprint(example.smsSnippet)
        } else if (example.merchant.isNotBlank() && example.category.isNotBlank()) {
            saveMerchantCategoryRule(example.merchant, example.category)
        }
    }

    fun saveMerchantCategoryRule(merchant: String, category: String) {
        val key = normalizeMerchantKey(merchant)
        if (key.length < 2) return
        val map = getMerchantCategoryRules().toMutableMap()
        map[key] = category
        val obj = JSONObject()
        map.forEach { (k, v) -> obj.put(k, v) }
        prefs.edit().putString(KEY_MERCHANT_RULES, obj.toString()).apply()
    }

    fun getMerchantCategoryRules(): Map<String, String> {
        val raw = prefs.getString(KEY_MERCHANT_RULES, "{}") ?: "{}"
        return try {
            val obj = JSONObject(raw)
            val result = mutableMapOf<String, String>()
            obj.keys().forEach { k -> result[k] = obj.optString(k) }
            result
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun lookupLearnedCategory(merchant: String): String? {
        val key = normalizeMerchantKey(merchant)
        return getMerchantCategoryRules()[key]
    }

    fun addIgnoredFingerprint(smsSnippet: String) {
        val fp = fingerprint(smsSnippet)
        if (fp.isBlank()) return
        val set = getIgnoredFingerprints().toMutableSet()
        set.add(fp)
        prefs.edit().putStringSet(KEY_IGNORED_SMS, set).apply()
    }

    fun getIgnoredFingerprints(): Set<String> =
        prefs.getStringSet(KEY_IGNORED_SMS, emptySet()).orEmpty()

    fun isIgnoredSms(rawSms: String): Boolean =
        fingerprint(rawSms) in getIgnoredFingerprints()

    /** Formats learned user feedback into compact few-shot prompt examples, prioritizing same-sender matches. */
    fun buildFewShotPromptBlock(sender: String = ""): String {
        val all = getAll()
        if (all.isEmpty()) return ""
        val prioritized = if (sender.isNotBlank()) {
            val sameSender = all.filter { it.sender.equals(sender, ignoreCase = true) }
            val others = all.filterNot { it.sender.equals(sender, ignoreCase = true) }
            (sameSender + others).take(6)
        } else {
            all.take(6)
        }
        return buildString {
            append("\nUSER-TAUGHT EXAMPLES (follow these strictly):\n")
            prioritized.forEach { ex ->
                val expected = when (ex.label) {
                    FeedbackLabel.IGNORE -> """{"is_tx":false}"""
                    FeedbackLabel.DEBIT -> """{"is_tx":true,"type":"DEBIT","merchant":"${ex.merchant}","category":"${ex.category}"}"""
                    FeedbackLabel.CREDIT -> """{"is_tx":true,"type":"CREDIT","merchant":"${ex.merchant}","category":"${ex.category}"}"""
                }
                append("- SMS: \"${ex.smsSnippet.take(120)}\" -> $expected\n")
            }
        }
    }

    private fun normalizeMerchantKey(merchant: String): String =
        merchant.replace(Regex("""\([^)]*\)"""), "")
            .trim()
            .lowercase(Locale.ROOT)

    private fun fingerprint(sms: String): String =
        sms.replace(Regex("""\d+"""), "#")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .lowercase(Locale.ROOT)
            .take(80)

    companion object {
        private const val KEY_EXAMPLES = "learned_examples_v1"
        private const val KEY_MERCHANT_RULES = "merchant_category_rules_v1"
        private const val KEY_IGNORED_SMS = "ignored_sms_fingerprints_v1"
    }
}
