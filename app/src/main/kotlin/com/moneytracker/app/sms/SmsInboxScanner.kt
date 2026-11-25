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
        val parsed = mutableListOf<Transaction>()
        val seenIds = HashSet<String>()

        candidates.forEachIndexed { idx, sms ->
            val tx = if (useLlm) {
                llmEngine!!.parseBankSmsWithLlm(sms.sender, sms.body, sms.timestamp)
            } else {
                LocalSmsParser.parse(sms.sender, sms.body, sms.timestamp)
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
}
