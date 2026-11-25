package com.moneytracker.app.parser

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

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
 * On-device Few-Shot Memory Store.
 *
 * Persists user corrections (Valid Debit / Valid Credit / Ignore Promo) locally
 * and formats them as dynamic few-shot examples injected into Gemini Nano's prompt.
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
        // Keep the 12 most recent user-taught examples so prompt stays concise & fast for Gemini Nano
        val updated = (listOf(example) + existing).take(12)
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
    }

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

    companion object {
        private const val KEY_EXAMPLES = "learned_examples_v1"
    }
}
