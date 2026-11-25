package com.moneytracker.app.sms

import android.content.Context
import android.provider.Telephony
import com.moneytracker.app.data.Transaction
import com.moneytracker.app.parser.LocalLlmBackend
import com.moneytracker.app.parser.LocalSmsParser
import com.moneytracker.app.parser.OnDeviceLlmEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ScanProgress(
    val isScanning: Boolean = false,
    val scannedMessages: Int = 0,
    val totalMessages: Int = 0,
    val matchedTransactions: Int = 0,
    val phaseLabel: String = ""
)

data class RawSms(
    val sender: String,
    val body: String,
    val timestamp: Long
)

class SmsInboxScanner(private val context: Context) {

    /**
     * Scans all existing SMS messages in the Android inbox, filters financial candidates,
     * and routes EVERY candidate bank SMS through [OnDeviceLlmEngine] (Gemini Nano / MediaPipe)
     * when available, with multi-currency FX conversion and Avl-Limit protection.
     */
    suspend fun scanAllInbox(
        llmEngine: OnDeviceLlmEngine? = null,
        onProgress: (ScanProgress) -> Unit = {}
    ): List<Transaction> = withContext(Dispatchers.IO) {
        val candidates = mutableListOf<RawSms>()

        val projection = arrayOf(
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE
        )

        context.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            projection,
            null,
            null,
            "${Telephony.Sms.DATE} DESC"
        )?.use { cursor ->
            val total = cursor.count
            val addressIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
            val bodyIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.BODY)
            val dateIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.DATE)

            var scanned = 0
            while (cursor.moveToNext()) {
                val sender = cursor.getString(addressIdx) ?: ""
                val body = cursor.getString(bodyIdx) ?: ""
                val date = cursor.getLong(dateIdx)

                if (LocalSmsParser.isCandidateBankSms(sender, body)) {
                    candidates.add(RawSms(sender, body, date))
                }

                scanned++
                if (scanned % 80 == 0 || scanned == total) {
                    onProgress(
                        ScanProgress(
                            isScanning = true,
                            scannedMessages = scanned,
                            totalMessages = total,
                            matchedTransactions = candidates.size,
                            phaseLabel = "Filtering bank SMS ($scanned/$total)..."
                        )
                    )
                }
            }
        }

        val useLlm = llmEngine != null && llmEngine.backend.value != LocalLlmBackend.RULES_ONLY
        val feedback = llmEngine?.feedbackStore
        val parsed = mutableListOf<Transaction>()
        val seenIds = HashSet<String>()

        candidates.forEachIndexed { idx, sms ->
            // Respect user-taught Ignore rules so marked promos NEVER reappear on rescan!
            if (feedback != null && feedback.isIgnoredSms(sms.body)) return@forEachIndexed

            val rawTx = if (useLlm) {
                llmEngine.parseBankSmsWithLlm(sms.sender, sms.body, sms.timestamp)
            } else {
                LocalSmsParser.parse(sms.sender, sms.body, sms.timestamp)
            }
            // Apply user-taught Merchant -> Category memory automatically!
            val tx = rawTx?.let { t ->
                val learnedCat = feedback?.lookupLearnedCategory(t.merchant)
                if (learnedCat != null) t.copy(category = learnedCat, confidence = 1.0) else t
            }
            if (tx != null && seenIds.add(tx.id)) {
                parsed.add(tx)
            }
            if (useLlm || idx % 10 == 0 || idx == candidates.lastIndex) {
                onProgress(
                    ScanProgress(
                        isScanning = idx < candidates.lastIndex,
                        scannedMessages = idx + 1,
                        totalMessages = candidates.size,
                        matchedTransactions = parsed.size,
                        phaseLabel = if (useLlm) {
                            "Gemini Nano extracting ${idx + 1}/${candidates.size} bank SMS..."
                        } else {
                            "Parsing ${idx + 1}/${candidates.size} bank SMS..."
                        }
                    )
                )
            }
        }

        parsed
    }

    /**
     * Samples up to [limit] skipped borderline SMS (that had an amount but were filtered out)
     * so 2-way Calibration can catch false negatives as well as false positives.
     */
    suspend fun sampleSkippedBorderlineSms(limit: Int = 2): List<Transaction> = withContext(Dispatchers.IO) {
        val results = mutableListOf<Transaction>()
        val seenSenders = HashSet<String>()
        val projection = arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE)

        context.contentResolver.query(
            Telephony.Sms.Inbox.CONTENT_URI,
            projection,
            null,
            null,
            "${Telephony.Sms.DATE} DESC"
        )?.use { cursor ->
            val addressIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
            val bodyIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.BODY)
            val dateIdx = cursor.getColumnIndexOrThrow(Telephony.Sms.DATE)

            while (cursor.moveToNext() && results.size < limit) {
                val sender = cursor.getString(addressIdx) ?: ""
                val body = cursor.getString(bodyIdx) ?: ""
                val date = cursor.getLong(dateIdx)
                if (LocalSmsParser.isSkippedBorderlineSms(sender, body) && seenSenders.add(sender)) {
                    results.add(
                        Transaction(
                            id = "skipped_${date}",
                            amount = 0.0,
                            merchant = "Skipped SMS (Promo/Other)",
                            category = "Other",
                            bank = LocalSmsParser.detectBank(sender, body),
                            timestamp = date,
                            sender = sender,
                            rawSms = body.replace('\n', ' ').take(300),
                            confidence = 0.2
                        )
                    )
                }
            }
        }
        results
    }
}
