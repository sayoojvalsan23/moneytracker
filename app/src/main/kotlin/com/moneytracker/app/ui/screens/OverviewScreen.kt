package com.moneytracker.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.moneytracker.app.data.AccountSummary
import com.moneytracker.app.data.CategorySummary
import com.moneytracker.app.data.SyncState
import com.moneytracker.app.data.Transaction
import com.moneytracker.app.data.formatInr
import com.moneytracker.app.parser.FeedbackLabel
import com.moneytracker.app.ui.MoneyTrackerUiState
import com.moneytracker.app.ui.theme.CoralDebit
import com.moneytracker.app.ui.theme.MintCredit

@Composable
fun OverviewScreen(
    state: MoneyTrackerUiState,
    hasSmsPermission: Boolean,
    onRequestScanSms: () -> Unit,
    onStartCalibration: () -> Unit,
    onAnswerCalibration: (Transaction, FeedbackLabel) -> Unit,
    onSkipCalibration: () -> Unit,
    onLoadSampleData: () -> Unit,
    onCategoryClick: (String) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Sync status pill
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("MoneyTracker", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        text = state.syncMessage,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Surface(
                    shape = CircleShape,
                    color = if (state.syncState == SyncState.CLOUD_SYNCED) {
                        MintCredit.copy(alpha = 0.16f)
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    }
                ) {
                    Icon(
                        imageVector = if (state.syncState == SyncState.CLOUD_SYNCED) Icons.Rounded.CloudDone else Icons.Rounded.CloudOff,
                        contentDescription = "Sync status",
                        tint = if (state.syncState == SyncState.CLOUD_SYNCED) MintCredit else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(10.dp).size(20.dp)
                    )
                }
            }
        }

        // Hero Monthly Spend Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Text(
                        text = "Spent This Month",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f)
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = formatInr(state.totalSpentThisMonth),
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Spacer(Modifier.height(14.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        MetricPill("Income (Month)", formatInr(state.totalIncomeThisMonth), MintCredit)
                        MetricPill("All-Time Spend", formatInr(state.totalSpentAllTime), CoralDebit)
                        MetricPill("Synced Txns", "${state.transactions.size}", MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                }
            }
        }

        // Scan SMS Action Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Sms,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("On-Device AI SMS Engine", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = state.localLlmStatus,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = if (hasSmsPermission) {
                                    "Scans ICICI, HDFC, SBI & UPI SMS locally and syncs to Firestore."
                                } else {
                                    "Grant SMS permission to automatically parse all past & live bank SMS."
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    if (state.scanProgress.isScanning) {
                        val progress = if (state.scanProgress.totalMessages > 0) {
                            state.scanProgress.scannedMessages.toFloat() / state.scanProgress.totalMessages
                        } else 0f
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp))
                        )
                        Text(
                            text = state.scanProgress.phaseLabel.ifBlank {
                                "Scanned ${state.scanProgress.scannedMessages}/${state.scanProgress.totalMessages} SMS • ${state.scanProgress.matchedTransactions} bank txns found"
                            },
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onRequestScanSms,
                            enabled = !state.scanProgress.isScanning,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(if (hasSmsPermission) "Scan All SMS" else "Allow & Scan")
                        }
                        if (hasSmsPermission) {
                            OutlinedButton(
                                onClick = onStartCalibration,
                                enabled = !state.scanProgress.isScanning
                            ) {
                                Text("Calibrate (5)")
                            }
                        } else if (state.transactions.isEmpty()) {
                            OutlinedButton(onClick = onLoadSampleData) {
                                Text("Sample ICICI")
                            }
                        }
                    }
                    if (state.learnedExamplesCount > 0) {
                        Text(
                            text = "✓ ${state.learnedExamplesCount} user-taught example(s) active in Gemini Nano prompt",
                            style = MaterialTheme.typography.labelMedium,
                            color = MintCredit
                        )
                    }
                }
            }
        }

        // Interactive 5-Question AI Calibration Card
        val currentCal = state.calibrationQueue.firstOrNull()
        if (currentCal != null) {
            item {
                val step = (state.calibrationTotal - state.calibrationQueue.size + 1).coerceAtLeast(1)
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Train AI ($step of ${state.calibrationTotal})", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "Skip",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clickable(onClick = onSkipCalibration)
                            )
                        }
                        Text(
                            text = if (currentCal.id.startsWith("skipped_")) {
                                "We SKIPPED this SMS — was it actually a transaction? (${currentCal.sender})"
                            } else {
                                "We COUNTED this as a transaction — is it real? (${currentCal.sender})"
                            },
                            style = MaterialTheme.typography.labelMedium
                        )
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surface
                        ) {
                            Text(
                                text = currentCal.rawSms.take(220),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(10.dp)
                            )
                        }
                        Text(
                            text = "Model guess: ${formatInr(currentCal.amount)} • ${currentCal.type} • ${currentCal.merchant} (${currentCal.category})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                onClick = { onAnswerCalibration(currentCal, FeedbackLabel.DEBIT) },
                                modifier = Modifier.weight(1f)
                            ) { Text("Debit") }
                            Button(
                                onClick = { onAnswerCalibration(currentCal, FeedbackLabel.CREDIT) },
                                modifier = Modifier.weight(1f)
                            ) { Text("Credit") }
                            OutlinedButton(
                                onClick = { onAnswerCalibration(currentCal, FeedbackLabel.IGNORE) },
                                modifier = Modifier.weight(1f)
                            ) { Text("Promo") }
                        }
                    }
                }
            }
        }

        // Accounts & Banks horizontal cards
        if (state.accountSummaries.isNotEmpty()) {
            item {
                Text("Accounts & Banks", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(state.accountSummaries) { account ->
                        AccountCard(account)
                    }
                }
            }
        }

        // Category Breakdown
        if (state.categorySummaries.isNotEmpty()) {
            item {
                Text("Where Your Money Goes", style = MaterialTheme.typography.titleLarge)
            }
            items(state.categorySummaries) { summary ->
                CategoryBarRow(summary = summary, onClick = { onCategoryClick(summary.category) })
            }
        }

        // Top Merchants
        if (state.topMerchants.isNotEmpty()) {
            item {
                Text("Top Merchants", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        state.topMerchants.forEach { m ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(m.merchant, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${m.category} • ${m.count} txn(s)", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Text(formatInr(m.totalAmount), style = MaterialTheme.typography.titleMedium, color = CoralDebit)
                            }
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun MetricPill(label: String, value: String, color: Color) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.7f))
        Text(value, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = color)
    }
}

@Composable
private fun AccountCard(account: AccountSummary) {
    Card(
        modifier = Modifier.width(185.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.AccountBalance, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (account.accountLast4.isNotBlank()) "${account.bank} ••${account.accountLast4}" else account.bank,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text("Spent: ${formatInr(account.totalSpent)}", style = MaterialTheme.typography.bodyMedium, color = CoralDebit)
            if (account.estimatedBalance != null) {
                val dateLabel = account.latestBalanceTimestamp?.let { ts ->
                    java.text.SimpleDateFormat("dd MMM", java.util.Locale.getDefault()).format(java.util.Date(ts))
                }
                Text(
                    text = "Est. Bal: ${formatInr(account.estimatedBalance)}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MintCredit
                )
                if (account.latestBalance != null && kotlin.math.abs(account.estimatedBalance - account.latestBalance) >= 1.0) {
                    Text(
                        text = "SMS Bal (${dateLabel ?: ""}): ${formatInr(account.latestBalance)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                Text("${account.transactionCount} transactions", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun CategoryBarRow(summary: CategorySummary, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(summary.category, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "${formatInr(summary.totalAmount)} (${summary.sharePercent.toInt()}%)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(fraction = (summary.sharePercent / 100f).coerceIn(0.03f, 1f))
                        .height(8.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(MaterialTheme.colorScheme.primary)
                )
            }
            Text(
                text = "${summary.transactionCount} transaction(s) • Tap to filter",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
