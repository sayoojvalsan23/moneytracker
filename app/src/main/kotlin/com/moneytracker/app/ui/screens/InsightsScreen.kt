package com.moneytracker.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.moneytracker.app.data.DeltaSeverity
import com.moneytracker.app.data.SpendDelta
import com.moneytracker.app.ui.MoneyTrackerUiState
import com.moneytracker.app.ui.theme.AmberWarn
import com.moneytracker.app.ui.theme.CoralDebit
import com.moneytracker.app.ui.theme.MintCredit

@Composable
fun InsightsScreen(
    state: MoneyTrackerUiState,
    onRerunAgents: () -> Unit,
    onResolveDelta: (SpendDelta) -> Unit,
    onAskQuestion: (String) -> Unit
) {
    var question by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Agentic Insights", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "Delta-triggered Analyst, Auditor & Advisor",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onRerunAgents) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh analysis")
                }
            }
        }

        // Ask Your Ledger interactive card
        item {
            Card(
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.AutoAwesome, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(8.dp))
                        Text("Ask Your Ledger", style = MaterialTheme.typography.titleMedium)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = question,
                            onValueChange = { question = it },
                            modifier = Modifier.weight(1f),
                            placeholder = { Text("e.g. Where is my money going?") },
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        IconButton(onClick = {
                            if (question.isNotBlank()) {
                                onAskQuestion(question)
                                question = ""
                            }
                        }) {
                            Icon(Icons.AutoMirrored.Rounded.Send, contentDescription = "Ask", tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("Where is my money going?", "ICICI spend", "Food spend").forEach { prompt ->
                            AssistChip(
                                onClick = { onAskQuestion(prompt) },
                                label = { Text(prompt, style = MaterialTheme.typography.labelMedium) }
                            )
                        }
                    }
                }
            }
        }

        // Q&A Answers
        items(state.qaHistory) { qa ->
            Card(
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f))
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Q: ${qa.question}", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    Text(qa.answer, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }

        // Holistic Multi-Agent Briefs
        if (state.insights.isNotEmpty()) {
            item {
                Text("Holistic Multi-Agent Brief", style = MaterialTheme.typography.titleLarge)
            }
            items(state.insights, key = { it.id }) { insight ->
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(insight.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                        AgentRoleBlock("Analyst Agent", insight.analystFinding)
                        AgentRoleBlock("Auditor Agent", insight.auditorFinding)
                        AgentRoleBlock("Advisor Agent", insight.advisorAction)
                    }
                }
            }
        }

        // Active Deltas
        val activeDeltas = state.deltas.filter { !it.resolved }
        if (activeDeltas.isNotEmpty()) {
            item {
                Text("Detected Deltas (${activeDeltas.size})", style = MaterialTheme.typography.titleLarge)
            }
            items(activeDeltas, key = { it.id }) { delta ->
                val accent = when (delta.severity) {
                    DeltaSeverity.HIGH -> CoralDebit
                    DeltaSeverity.MEDIUM -> AmberWarn
                    DeltaSeverity.LOW -> MintCredit
                }
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Warning, contentDescription = null, tint = accent, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(delta.kind.label, style = MaterialTheme.typography.labelMedium, color = accent, fontWeight = FontWeight.Bold)
                        }
                        Text(delta.title, style = MaterialTheme.typography.titleMedium)
                        Text(delta.summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = { onResolveDelta(delta) }) {
                                Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Acknowledge")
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
private fun AgentRoleBlock(role: String, text: String) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(role, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.secondary)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}
