package com.moneytracker.app.sms

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Telephony
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.moneytracker.app.MoneyTrackerApp
import com.moneytracker.app.R
import com.moneytracker.app.agent.DeltaAndAgentEngine
import com.moneytracker.app.data.FirestoreRepository
import com.moneytracker.app.data.TransactionType
import com.moneytracker.app.data.formatInr
import com.moneytracker.app.parser.FeedbackMemoryStore
import com.moneytracker.app.parser.LocalSmsParser
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Real-time System 1 trigger: intercepts incoming bank SMS, parses locally on-device,
 * writes to Firestore, and fires the Delta + Multi-Agent check.
 */
class SmsBroadcastReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (messages.isEmpty()) return

        // Reassemble multi-part SMS from the same sender
        val grouped = messages.groupBy { it.originatingAddress ?: "UNKNOWN" }
        val pendingResult = goAsync()

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val repo = FirestoreRepository(context.applicationContext)
                val feedback = FeedbackMemoryStore(context.applicationContext)
                val uid = repo.ensureSignedIn()

                for ((sender, parts) in grouped) {
                    val fullBody = parts.joinToString("") { it.messageBody ?: "" }
                    if (feedback.isIgnoredSms(fullBody)) continue
                    val timestamp = parts.firstOrNull()?.timestampMillis ?: System.currentTimeMillis()
                    val rawTx = LocalSmsParser.parse(sender, fullBody, timestamp) ?: continue
                    val learnedCat = feedback.lookupLearnedCategory(rawTx.merchant)
                    val tx = if (learnedCat != null) rawTx.copy(category = learnedCat, confidence = 1.0) else rawTx

                    repo.upsertTransactions(uid, listOf(tx))

                    // Run single-transaction delta check & notify user
                    val quickDeltas = DeltaAndAgentEngine.detectQuickDelta(tx)
                    if (quickDeltas.isNotEmpty()) {
                        repo.saveDeltasAndInsights(uid, quickDeltas, emptyList())
                        postNotification(
                            context = context,
                            title = quickDeltas.first().title,
                            body = quickDeltas.first().summary,
                            notificationId = tx.id.hashCode()
                        )
                    } else {
                        val sign = tx.type == TransactionType.CREDIT
                        postNotification(
                            context = context,
                            title = "${tx.bank} • ${formatInr(tx.amount, showSign = true, isCredit = sign)}",
                            body = "${tx.merchant} (${tx.category}) logged to Firestore",
                            notificationId = tx.id.hashCode()
                        )
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun postNotification(context: Context, title: String, body: String, notificationId: Int) {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED && android.os.Build.VERSION.SDK_INT >= 33
        ) {
            return
        }
        val notification = NotificationCompat.Builder(context, MoneyTrackerApp.ALERTS_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .build()

        runCatching {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        }
    }
}
