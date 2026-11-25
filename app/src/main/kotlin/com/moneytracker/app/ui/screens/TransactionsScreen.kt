package com.moneytracker.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.moneytracker.app.data.SpendCategories
import com.moneytracker.app.data.Transaction
import com.moneytracker.app.data.TransactionType
import com.moneytracker.app.data.formatInr
import com.moneytracker.app.parser.FeedbackLabel
import com.moneytracker.app.ui.MoneyTrackerUiState
import com.moneytracker.app.ui.theme.CoralDebit
import com.moneytracker.app.ui.theme.MintCredit
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TransactionsScreen(
    state: MoneyTrackerUiState,
    onSearchChange: (String) -> Unit,
    onBankFilter: (String?) -> Unit,
    onTypeFilter: (TransactionType?) -> Unit,
    onCategoryFilter: (String?) -> Unit,
    onClearMonthFilter: () -> Unit,
    onUpdateCategory: (Transaction, String) -> Unit,
    onTeachModel: (Transaction, FeedbackLabel) -> Unit
) {
    var selectedTx by remember { mutableStateOf<Transaction?>(null) }
    val dateFormatter = remember { SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()) }

    Column(modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        Spacer(Modifier.height(12.dp))
        Text("Ledger (${state.filteredTransactions.size})", style = MaterialTheme.typography.headlineMedium)
        Spacer(Modifier.height(10.dp))

        OutlinedTextField(
            value = state.searchQuery,
            onValueChange = onSearchChange,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Search merchant, ICICI, UPI, category...") },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp)
        )

        Spacer(Modifier.height(8.dp))

        // Filter Chips row
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.selectedMonthKey != null) {
                item {
                    FilterChip(
                        selected = true,
                        onClick = onClearMonthFilter,
                        label = { Text("${state.selectedMonthLabel} ✕") }
                    )
                }
            }
            item {
                FilterChip(
                    selected = state.selectedTypeFilter == TransactionType.DEBIT,
                    onClick = { onTypeFilter(TransactionType.DEBIT) },
                    label = { Text("Debits") }
                )
            }
            item {
                FilterChip(
                    selected = state.selectedTypeFilter == TransactionType.CREDIT,
                    onClick = { onTypeFilter(TransactionType.CREDIT) },
                    label = { Text("Credits") }
                )
            }
            if (state.selectedCategoryFilter != null) {
                item {
                    FilterChip(
                        selected = true,
                        onClick = { onCategoryFilter(null) },
                        label = { Text("${state.selectedCategoryFilter} ✕") }
                    )
                }
            }
            items(state.availableBanks) { bank ->
                FilterChip(
                    selected = state.selectedBankFilter == bank,
                    onClick = { onBankFilter(bank) },
                    label = { Text(bank) }
                )
            }
        }

        Spacer(Modifier.height(8.dp))

        if (state.filteredTransactions.isEmpty()) {
            Column(
                modifier = Modifier.fillMaxSize().padding(32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Text("No matching transactions", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Scan your SMS inbox on the Overview tab to populate your Firestore ledger.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(state.filteredTransactions, key = { it.id }) { tx ->
                    val isCredit = tx.type == TransactionType.CREDIT
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { selectedTx = tx },
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(14.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = tx.merchant,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${tx.category} • ${tx.bank} ${tx.paymentRail.label}",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = dateFormatter.format(Date(tx.timestamp)),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f)
                                )
                            }
                            Text(
                                text = formatInr(tx.amount, showSign = true, isCredit = isCredit),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = if (isCredit) MintCredit else CoralDebit
                            )
                        }
                    }
                }
            }
        }
    }

    // Detail & Category Edit Bottom Sheet
    selectedTx?.let { tx ->
        ModalBottomSheet(onDismissRequest = { selectedTx = null }) {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(tx.merchant, style = MaterialTheme.typography.titleLarge)
                Text(
                    text = "${formatInr(tx.amount, showSign = true, isCredit = tx.type == TransactionType.CREDIT)} • ${tx.bank} ${if (tx.accountLast4.isNotBlank()) "••${tx.accountLast4}" else ""} (${tx.paymentRail.label})",
                    style = MaterialTheme.typography.titleMedium,
                    color = if (tx.type == TransactionType.CREDIT) MintCredit else CoralDebit
                )
                if (tx.balanceAfter != null) {
                    Text("Balance after: ${formatInr(tx.balanceAfter)}", style = MaterialTheme.typography.bodyMedium)
                }

                Text("Teach On-Device AI (saved to Gemini Nano prompt)", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = tx.type == TransactionType.DEBIT,
                        onClick = {
                            onTeachModel(tx, FeedbackLabel.DEBIT)
                            selectedTx = tx.copy(type = TransactionType.DEBIT, confidence = 1.0)
                        },
                        label = { Text("✓ Valid Debit") }
                    )
                    FilterChip(
                        selected = tx.type == TransactionType.CREDIT,
                        onClick = {
                            onTeachModel(tx, FeedbackLabel.CREDIT)
                            selectedTx = tx.copy(type = TransactionType.CREDIT, confidence = 1.0)
                        },
                        label = { Text("✓ Valid Credit") }
                    )
                    FilterChip(
                        selected = false,
                        onClick = {
                            onTeachModel(tx, FeedbackLabel.IGNORE)
                            selectedTx = null
                        },
                        label = { Text("✕ Promo / Ignore") }
                    )
                }

                Text("Change Category (syncs to Firestore)", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    SpendCategories.all.forEach { cat ->
                        FilterChip(
                            selected = tx.category == cat,
                            onClick = {
                                onUpdateCategory(tx, cat)
                                selectedTx = tx.copy(category = cat)
                            },
                            label = { Text(cat) }
                        )
                    }
                }

                Text("Original SMS (${tx.sender})", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        text = tx.rawSms,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(12.dp)
                    )
                }
                Spacer(Modifier.height(16.dp))
            }
        }
    }
}
