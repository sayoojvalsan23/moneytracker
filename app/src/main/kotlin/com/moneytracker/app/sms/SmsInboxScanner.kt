package com.moneytracker.app.sms

import android.content.Context
import android.provider.Telephony
import com.moneytracker.app.data.Transaction
import com.moneytracker.app.parser.LocalSmsParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ScanProgress(
    val isScanning: Boolean = false,
    val scannedMessages: Int = 0,
    val totalMessages: Int = 0,
    val matchedTransactions: Int = 0
)

class SmsInboxScanner(private val context: Context) {

    /**
     * Scans all existing SMS messages in the Android inbox locally on-device
     * and parses bank/UPI/card transactions via [LocalSmsParser].
     */
    suspend fun scanAllInbox(
        onProgress: (ScanProgress) -> Unit = {}
    ): List<Transaction> = withContext(Dispatchers.IO) {
        val parsed = mutableListOf<Transaction>()
        val seenIds = HashSet<String>()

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

                val tx = LocalSmsParser.parse(sender, body, date)
                if (tx != null && seenIds.add(tx.id)) {
                    parsed.add(tx)
                }

                scanned++
                if (scanned % 40 == 0 || scanned == total) {
                    onProgress(
                        ScanProgress(
                            isScanning = scanned < total,
                            scannedMessages = scanned,
                            totalMessages = total,
                            matchedTransactions = parsed.size
                        )
                    )
                }
            }
        }

        parsed
    }
}
