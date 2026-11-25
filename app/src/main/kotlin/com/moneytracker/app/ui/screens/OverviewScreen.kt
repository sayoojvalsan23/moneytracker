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
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import com.moneytracker.app.data.MonthBucket
import com.moneytracker.app.data.Transaction
import com.moneytracker.app.data.formatInr
import com.moneytracker.app.parser.FeedbackLabel
import com.moneytracker.app.parser.LocalLlmBackend
import com.moneytracker.app.ui.MoneyTrackerUiState
import com.moneytracker.app.ui.theme.AmberWarn
import com.moneytracker.app.ui.theme.CoralDebit
import com.moneytracker.app.ui.theme.MintCredit

private val CategoryPalette = listOf(
    Color(0xFF0F9D7A),
    Color(0xFF3B82F6),
    Color(0xFFF59E0B),
    Color(0xFFEC4899),
    Color(0xFF8B5CF6),
    Color(0xFF14B8A6),
    Color(0xFFEF4444),
    Color(0xFF06B6D4)
)

@Composable
fun OverviewScreen(
    state: MoneyTrackerUiState,
    hasSmsPermission: Boolean,
    onRequestScanSms: () -> Unit,
    onStartCalibration: () -> Unit,
    onAnswerCalibration: (Transaction, FeedbackLabel) -> Unit,
    onSkipCalibration: () -> Unit,
    onSelectMonth: (String?) -> Unit,
    onDownloadLocalModel: () -> Unit,
    onLoadSampleData: () -> Unit,
    onCategoryClick: (String) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Mint-style clean top bar with Sync & Calibrate icons
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("MoneyTracker", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        text = state.localLlmStatus,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (hasSmsPermission) {
                        IconButton(onClick = onStartCalibration, enabled = !state.scanProgress.isScanning) {
                            Icon(Icons.Rounded.Tune, contentDescription = "Calibrate AI", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    IconButton(onClick = onRequestScanSms, enabled = !state.scanProgress.isScanning) {
                        Icon(Icons.Rounded.Sync, contentDescription = "Scan SMS", tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }

        // Live Scan Progress Strip (only visible while scanning)
        if (state.scanProgress.isScanning) {
            item {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val progress = if (state.scanProgress.totalMessages > 0) {
                            state.scanProgress.scannedMessages.toFloat() / state.scanProgress.totalMessages
                        } else 0f
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp))
                        )
                        Text(
                            text = state.scanProgress.phaseLabel.ifBlank {
                                "Scanning ${state.scanProgress.scannedMessages}/${state.scanProgress.totalMessages}..."
                            },
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }
        }

        // 1-Tap In-App On-Device AI Downloader (shown only on non-Nano phones without a local model yet)
        if (state.localLlmBackend == LocalLlmBackend.RULES_ONLY || state.modelDownloadProgress != null) {
            item {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val dl = state.modelDownloadProgress
                        if (dl != null) {
                            Text("Downloading Private On-Device AI (${(dl * 100).toInt()}%)", style = MaterialTheme.typography.titleMedium)
                            LinearProgressIndicator(
                                progress = { dl },
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp))
                            )
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text("Enable Private On-Device AI", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "Downloads Qwen 2.5 (520 MB, Wi-Fi) — works offline with zero cloud.",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Spacer(Modifier.width(8.dp))
                                OutlinedButton(onClick = onDownloadLocalModel) {
                                    Text("Download")
                                }
                            }
                        }
                    }
                }
            }
        }

        // First-time Onboarding CTA (only when no transactions yet)
        if (state.transactions.isEmpty() && !state.scanProgress.isScanning) {
            item {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Import Your Bank SMS", style = MaterialTheme.typography.titleLarge)
                        Text(
                            "Scan your ICICI, HDFC, SBI & UPI SMS locally on-device to see your monthly cashflow and category breakdown.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(onClick = onRequestScanSms, modifier = Modifier.weight(1f)) {
                                Text(if (hasSmsPermission) "Scan All SMS" else "Allow & Scan SMS")
                            }
                            OutlinedButton(onClick = onLoadSampleData) {
                                Text("Sample")
                            }
                        }
                    }
                }
            }
        }

        // Interactive 5-SMS Calibration Card (when active)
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
                            Text("Calibrate AI ($step of ${state.calibrationTotal})", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "Skip",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clickable(onClick = onSkipCalibration)
                            )
                        }
                        Text(
                            text = if (currentCal.id.startsWith("skipped_")) {
                                "Skipped SMS — was this actually a transaction? (${currentCal.sender})"
                            } else {
                                "Counted as transaction — is this real? (${currentCal.sender})"
                            },
                            style = MaterialTheme.typography.labelMedium
                        )
                        Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface) {
                            Text(currentCal.rawSms.take(220), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(10.dp))
                        }
                        Text(
                            text = "Guess: ${formatInr(currentCal.amount)} • ${currentCal.type} • ${currentCal.merchant} (${currentCal.category})",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { onAnswerCalibration(currentCal, FeedbackLabel.DEBIT) }, modifier = Modifier.weight(1f)) { Text("Debit") }
                            Button(onClick = { onAnswerCalibration(currentCal, FeedbackLabel.CREDIT) }, modifier = Modifier.weight(1f)) { Text("Credit") }
                            OutlinedButton(onClick = { onAnswerCalibration(currentCal, FeedbackLabel.IGNORE) }, modifier = Modifier.weight(1f)) { Text("Promo") }
                        }
                    }
                }
            }
        }

        // Mint-style Month Selector Pills
        if (state.monthlyBuckets.isNotEmpty()) {
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(state.monthlyBuckets.reversed()) { bucket ->
                        FilterChip(
                            selected = state.selectedMonthKey == bucket.key,
                            onClick = { onSelectMonth(bucket.key) },
                            label = { Text(bucket.fullLabel) }
                        )
                    }
                    item {
                        FilterChip(
                            selected = state.selectedMonthKey == null,
                            onClick = { onSelectMonth(null) },
                            label = { Text("All Time") }
                        )
                    }
                }
            }
        }

        // Mint Cashflow Hero Card (Spent vs Income + MoM Delta + Net Cashflow)
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "Spent • ${state.selectedMonthLabel}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = formatInr(state.totalSpentThisMonth),
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        state.momChangePercent?.let { pct ->
                            val isUp = pct > 0
                            Surface(
                                shape = RoundedCornerShape(999.dp),
                                color = (if (isUp) CoralDebit else MintCredit).copy(alpha = 0.14f)
                            ) {
                                Text(
                                    text = if (isUp) "▲ $pct% vs prev" else "▼ ${kotlin.math.abs(pct)}% vs prev",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isUp) CoralDebit else MintCredit,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }

                    // Mint-style Income vs Spending Cashflow Bars
                    val maxFlow = maxOf(state.totalIncomeThisMonth, state.totalSpentThisMonth, 1.0)
                    CashflowBar("Income", state.totalIncomeThisMonth, (state.totalIncomeThisMonth / maxFlow).toFloat(), MintCredit)
                    CashflowBar("Spending", state.totalSpentThisMonth, (state.totalSpentThisMonth / maxFlow).toFloat(), CoralDebit)

                    val net = state.totalIncomeThisMonth - state.totalSpentThisMonth
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Net Cashflow", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            text = formatInr(net, showSign = true, isCredit = net >= 0),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = if (net >= 0) MintCredit else CoralDebit
                        )
                    }
                    if (state.excludedCcBillPayments > 0.0) {
                        Text(
                            text = "Excludes ${formatInr(state.excludedCcBillPayments)} CC bill payment(s) to avoid double-counting card swipes.",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Mint 6-Month Spending Trend Bar Chart (Tap any bar to switch month!)
        if (state.monthlyBuckets.any { it.totalSpent > 0.0 }) {
            item {
                MonthlyTrendChartCard(
                    buckets = state.monthlyBuckets,
                    selectedKey = state.selectedMonthKey,
                    onSelectMonth = onSelectMonth
                )
            }
        }

        // Fixed vs Lifestyle vs Investments Split Card
        if (state.totalSpentThisMonth > 0.0) {
            item {
                FixedVsLifestyleCard(
                    fixed = state.fixedSpent,
                    lifestyle = state.lifestyleSpent,
                    investments = state.investmentsSpent,
                    total = state.totalSpentThisMonth
                )
            }
        }

        // Accounts & Banks Row
        if (state.accountSummaries.isNotEmpty()) {
            item {
                Text("Accounts", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(8.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(state.accountSummaries) { account ->
                        AccountCard(account)
                    }
                }
            }
        }

        // Mint-style Color-Coded Category Breakdown
        if (state.categorySummaries.isNotEmpty()) {
            item {
                Text("Spending by Category • ${state.selectedMonthLabel}", style = MaterialTheme.typography.titleLarge)
            }
            items(state.categorySummaries.indices.toList()) { idx ->
                val summary = state.categorySummaries[idx]
                val color = CategoryPalette[idx % CategoryPalette.size]
                CategoryBarRow(summary = summary, barColor = color, onClick = { onCategoryClick(summary.category) })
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
private fun CashflowBar(label: String, amount: Double, fraction: Float, color: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(formatInr(amount), style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = color)
        }
        Box(
            modifier = Modifier.fillMaxWidth().height(7.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceVariant)
        ) {
            Box(
                modifier = Modifier.fillMaxWidth(fraction.coerceIn(0.02f, 1f)).height(7.dp).clip(RoundedCornerShape(4.dp)).background(color)
            )
        }
    }
}

@Composable
private fun MonthlyTrendChartCard(
    buckets: List<MonthBucket>,
    selectedKey: String?,
    onSelectMonth: (String?) -> Unit
) {
    val maxVal = buckets.maxOfOrNull { it.totalSpent }?.coerceAtLeast(1.0) ?: 1.0
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("6-Month Spending Trend", style = MaterialTheme.typography.titleMedium)
            Row(
                modifier = Modifier.fillMaxWidth().height(120.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.Bottom
            ) {
                buckets.forEach { bucket ->
                    val isSelected = selectedKey == bucket.key
                    val ratio = (bucket.totalSpent / maxVal).toFloat().coerceIn(0.06f, 1f)
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onSelectMonth(bucket.key) }
                            .padding(horizontal = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Bottom
                    ) {
                        Text(
                            text = if (bucket.totalSpent >= 1000) "${(bucket.totalSpent / 1000).toInt()}k" else "${bucket.totalSpent.toInt()}",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(4.dp))
                        Box(
                            modifier = Modifier
                                .width(24.dp)
                                .height((72 * ratio).dp)
                                .clip(RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp))
                                .background(
                                    if (isSelected) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.primary.copy(alpha = 0.30f)
                                )
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = bucket.shortLabel,
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                            color = if (isSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FixedVsLifestyleCard(fixed: Double, lifestyle: Double, investments: Double, total: Double) {
    val safeTotal = total.coerceAtLeast(1.0)
    val fixedPct = (fixed / safeTotal).toFloat().coerceIn(0f, 1f)
    val lifePct = (lifestyle / safeTotal).toFloat().coerceIn(0f, 1f)
    val invPct = (investments / safeTotal).toFloat().coerceIn(0f, 1f)

    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Fixed vs. Lifestyle Split", style = MaterialTheme.typography.titleMedium)
            Row(modifier = Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp))) {
                if (fixedPct > 0.01f) Box(Modifier.weight(fixedPct).height(10.dp).background(Color(0xFF3B82F6)))
                if (lifePct > 0.01f) Box(Modifier.weight(lifePct).height(10.dp).background(AmberWarn))
                if (invPct > 0.01f) Box(Modifier.weight(invPct).height(10.dp).background(MintCredit))
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                SplitLegend("Fixed / EMIs", fixed, Color(0xFF3B82F6))
                SplitLegend("Lifestyle", lifestyle, AmberWarn)
                SplitLegend("Invested", investments, MintCredit)
            }
        }
    }
}

@Composable
private fun SplitLegend(label: String, amount: Double, color: Color) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(5.dp))
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(formatInr(amount), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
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
            val isBalanceFresh = account.latestBalance != null &&
                account.latestBalanceTimestamp != null &&
                (System.currentTimeMillis() - account.latestBalanceTimestamp) <= 48L * 60 * 60 * 1000
            if (isBalanceFresh) {
                val dateLabel = java.text.SimpleDateFormat("dd MMM", java.util.Locale.getDefault())
                    .format(java.util.Date(account.latestBalanceTimestamp))
                Text(
                    text = "Bal ($dateLabel): ${formatInr(account.latestBalance)}",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = MintCredit
                )
            } else {
                Text(
                    text = "${account.transactionCount} tracked txns",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun CategoryBarRow(summary: CategorySummary, barColor: Color, onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(barColor))
                    Spacer(Modifier.width(8.dp))
                    Text(summary.category, style = MaterialTheme.typography.titleMedium)
                }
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
                        .background(barColor)
                )
            }
            Text(
                text = "${summary.transactionCount} transaction(s) • Tap to drill down",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
