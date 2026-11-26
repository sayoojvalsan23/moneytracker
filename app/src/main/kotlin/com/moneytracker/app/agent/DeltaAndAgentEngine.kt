package com.moneytracker.app.agent

import com.moneytracker.app.data.AgentInsight
import com.moneytracker.app.data.DeltaKind
import com.moneytracker.app.data.DeltaSeverity
import com.moneytracker.app.data.SpendDelta
import com.moneytracker.app.data.Transaction
import com.moneytracker.app.data.TransactionType
import com.moneytracker.app.data.formatInr
import java.util.Calendar
import java.util.Locale
import kotlin.math.abs

/**
 * System 2: Delta Detector + Lean 3-Agent Holistic Engine (Analyst, Auditor, Advisor).
 *
 * Wakes up on ledger deltas to analyze the full transaction history holistically,
 * detect anomalies/subscriptions/spikes, and generate actionable insights.
 */
object DeltaAndAgentEngine {

    data class AnalysisResult(
        val deltas: List<SpendDelta>,
        val insights: List<AgentInsight>
    )

    /** Quick real-time delta check when a single new SMS arrives. */
    fun detectQuickDelta(tx: Transaction): List<SpendDelta> {
        val deltas = mutableListOf<SpendDelta>()
        if (tx.type == TransactionType.DEBIT && tx.amount >= 5000.0) {
            deltas.add(
                SpendDelta(
                    id = "large_${tx.id}",
                    txId = tx.id,
                    kind = DeltaKind.LARGE_SPEND,
                    severity = if (tx.amount >= 20000.0) DeltaSeverity.HIGH else DeltaSeverity.MEDIUM,
                    title = "Large Spend: ${formatInr(tx.amount)} at ${tx.merchant}",
                    summary = "${tx.bank} (${tx.paymentRail.label}) debited ${formatInr(tx.amount)} under ${tx.category}.",
                    amount = tx.amount,
                    category = tx.category,
                    merchant = tx.merchant,
                    timestamp = tx.timestamp
                )
            )
        }
        return deltas
    }

    /** Full holistic delta + 3-agent run across the entire Firestore ledger. */
    fun runHolisticAnalysis(
        transactions: List<Transaction>,
        monthlyBudget: Double = 50_000.0
    ): AnalysisResult {
        if (transactions.isEmpty()) return AnalysisResult(emptyList(), emptyList())

        val now = System.currentTimeMillis()
        val startOfMonth = startOfCurrentMonth(now)
        val startOfPrevMonth = startOfPreviousMonth(now)

        val debits = transactions.filter { it.type == TransactionType.DEBIT }
        val thisMonthDebits = debits.filter { it.timestamp >= startOfMonth }
        val prevMonthDebits = debits.filter { it.timestamp in startOfPrevMonth until startOfMonth }

        val deltas = mutableListOf<SpendDelta>()

        // 1. Duplicate charge detection (same merchant + same amount within 15 min)
        val sortedDebits = debits.sortedByDescending { it.timestamp }
        for (i in 0 until sortedDebits.size - 1) {
            val a = sortedDebits[i]
            val b = sortedDebits[i + 1]
            if (a.merchant.equals(b.merchant, ignoreCase = true) &&
                abs(a.amount - b.amount) < 0.01 &&
                abs(a.timestamp - b.timestamp) <= 15 * 60 * 1000L
            ) {
                deltas.add(
                    SpendDelta(
                        id = "dup_${a.id.take(10)}",
                        txId = a.id,
                        kind = DeltaKind.DUPLICATE_CHARGE,
                        severity = DeltaSeverity.HIGH,
                        title = "Possible Duplicate: ${formatInr(a.amount)} at ${a.merchant}",
                        summary = "Charged twice within 15 minutes on ${a.bank}. Check if one needs reversal.",
                        amount = a.amount,
                        category = a.category,
                        merchant = a.merchant,
                        timestamp = a.timestamp
                    )
                )
            }
        }

        // 2. Large spend outliers (> 2.5x average debit and >= ₹3,000)
        val avgDebit = if (debits.isNotEmpty()) debits.map { it.amount }.average() else 0.0
        val outlierThreshold = maxOf(3000.0, avgDebit * 2.5)
        thisMonthDebits
            .filter { it.amount >= outlierThreshold }
            .take(5)
            .forEach { tx ->
                deltas.add(
                    SpendDelta(
                        id = "large_${tx.id.take(10)}",
                        txId = tx.id,
                        kind = DeltaKind.LARGE_SPEND,
                        severity = if (tx.amount >= outlierThreshold * 2) DeltaSeverity.HIGH else DeltaSeverity.MEDIUM,
                        title = "Unusual Spend: ${formatInr(tx.amount)} at ${tx.merchant}",
                        summary = "This is ${"%.1f".format(tx.amount / maxOf(1.0, avgDebit))}x your typical debit (${formatInr(avgDebit)}).",
                        amount = tx.amount,
                        category = tx.category,
                        merchant = tx.merchant,
                        timestamp = tx.timestamp
                    )
                )
            }

        // 3. Recurring subscription detection (same merchant, 2+ charges across different days with similar amount)
        val recurringMerchants = debits
            .groupBy { it.merchant.lowercase(Locale.ROOT) }
            .filter { (name, list) ->
                name !in setOf("upi payment", "bank transaction", "atm cash withdrawal") && list.size >= 2
            }
            .mapNotNull { (_, list) ->
                val sorted = list.sortedByDescending { it.timestamp }
                val spanDays = (sorted.first().timestamp - sorted.last().timestamp) / (24 * 60 * 60 * 1000L)
                val avg = sorted.map { it.amount }.average()
                val consistent = sorted.all { abs(it.amount - avg) <= maxOf(50.0, avg * 0.15) }
                if (spanDays >= 10 && consistent) sorted.first() to sorted.size else null
            }

        recurringMerchants.take(5).forEach { (latest, count) ->
            deltas.add(
                SpendDelta(
                    id = "rec_${latest.merchant.lowercase(Locale.ROOT).hashCode().toUInt()}",
                    txId = latest.id,
                    kind = DeltaKind.NEW_RECURRING,
                    severity = DeltaSeverity.LOW,
                    title = "Recurring: ${latest.merchant} (${formatInr(latest.amount)})",
                    summary = "Detected $count consistent charges (~${formatInr(latest.amount)} each) under ${latest.category}.",
                    amount = latest.amount,
                    category = latest.category,
                    merchant = latest.merchant,
                    timestamp = latest.timestamp
                )
            )
        }

        // 4. Budget threshold alert
        val thisMonthTotal = thisMonthDebits.sumOf { it.amount }
        if (thisMonthTotal >= monthlyBudget * 0.8) {
            val pct = ((thisMonthTotal / monthlyBudget) * 100).toInt()
            deltas.add(
                SpendDelta(
                    id = "budget_${startOfMonth}",
                    txId = thisMonthDebits.firstOrNull()?.id ?: "budget",
                    kind = DeltaKind.BUDGET_ALERT,
                    severity = if (pct >= 100) DeltaSeverity.HIGH else DeltaSeverity.MEDIUM,
                    title = "Monthly Budget at $pct% (${formatInr(thisMonthTotal)})",
                    summary = "You've spent ${formatInr(thisMonthTotal)} against your ${formatInr(monthlyBudget)} monthly target.",
                    amount = thisMonthTotal,
                    category = "Overall",
                    merchant = "Monthly Budget",
                    timestamp = now
                )
            )
        }

        // 5. Synthesize Multi-Agent Holistic Insight (Analyst -> Auditor -> Advisor)
        val insights = buildMultiAgentInsights(
            allTransactions = transactions,
            thisMonthDebits = thisMonthDebits,
            prevMonthDebits = prevMonthDebits,
            deltas = deltas,
            recurringCount = recurringMerchants.size,
            now = now
        )

        return AnalysisResult(
            deltas = deltas.distinctBy { it.id }.sortedByDescending { it.timestamp },
            insights = insights
        )
    }

    private fun buildMultiAgentInsights(
        allTransactions: List<Transaction>,
        thisMonthDebits: List<Transaction>,
        prevMonthDebits: List<Transaction>,
        deltas: List<SpendDelta>,
        recurringCount: Int,
        now: Long
    ): List<AgentInsight> {
        val insights = mutableListOf<AgentInsight>()
        val scopeDebits = if (thisMonthDebits.isNotEmpty()) thisMonthDebits else allTransactions.filter { it.type == TransactionType.DEBIT }
        val totalSpent = scopeDebits.sumOf { it.amount }
        val prevSpent = prevMonthDebits.sumOf { it.amount }

        val categories = scopeDebits.groupBy { it.category }
            .mapValues { (_, list) -> list.sumOf { it.amount } }
        val topCat = categories.filterKeys { it != "Other" }.maxByOrNull { it.value }
            ?: categories.maxByOrNull { it.value }

        val topMerchant = scopeDebits.groupBy { it.merchant }
            .mapValues { (_, list) -> list.sumOf { it.amount } to list.size }
            .maxByOrNull { it.value.first }

        val upiShare = if (totalSpent > 0) {
            (scopeDebits.filter { it.paymentRail.name == "UPI" }.sumOf { it.amount } / totalSpent * 100).toInt()
        } else 0

        val periodLabel = if (thisMonthDebits.isNotEmpty()) "this month" else "across your synced SMS"
        val momDeltaText = if (prevSpent > 0 && thisMonthDebits.isNotEmpty()) {
            val diffPct = (((totalSpent - prevSpent) / prevSpent) * 100).toInt()
            if (diffPct >= 0) "up $diffPct% vs last month (${formatInr(prevSpent)})"
            else "down ${abs(diffPct)}% vs last month (${formatInr(prevSpent)})"
        } else {
            "across ${scopeDebits.size} debit transactions"
        }

        val analystFinding = buildString {
            append("Total outflow $periodLabel is ${formatInr(totalSpent)} ($momDeltaText). ")
            if (topCat != null && totalSpent > 0) {
                val share = ((topCat.value / totalSpent) * 100).toInt()
                if (topCat.key == "Other" && share > 30) {
                    append("Warning: $share% of spend is uncategorized (Other). ")
                } else {
                    append("${topCat.key} leads at ${formatInr(topCat.value)} ($share% of spend). ")
                }
            }
            append("UPI accounts for $upiShare% of spend volume.")
        }

        val smallFrequentLeaks = scopeDebits
            .filter { it.amount <= 600.0 }
            .groupBy { it.category }
            .mapValues { (_, list) -> list.size to list.sumOf { it.amount } }
            .filter { it.value.first >= 4 }
            .maxByOrNull { it.value.second }

        val auditorFinding = buildString {
            val highCount = deltas.count { it.severity == DeltaSeverity.HIGH }
            if (highCount > 0) {
                append("Flagged $highCount high-priority delta(s) requiring review. ")
            }
            if (recurringCount > 0) {
                append("Detected $recurringCount recurring charge pattern(s). ")
            }
            if (smallFrequentLeaks != null) {
                append("Micro-spend leak: ${smallFrequentLeaks.value.first} small ${smallFrequentLeaks.key} txns added up to ${formatInr(smallFrequentLeaks.value.second)}. ")
            }
            if (topMerchant != null) {
                append("Top merchant is ${topMerchant.key} (${formatInr(topMerchant.value.first)} across ${topMerchant.value.second} txns).")
            }
        }.ifBlank { "No anomalies or duplicate charges detected in your recent transactions." }

        val advisorAction = when {
            deltas.any { it.kind == DeltaKind.DUPLICATE_CHARGE } ->
                "Review the possible duplicate charge immediately and raise a bank dispute if both settled."
            smallFrequentLeaks != null ->
                "Setting a weekly cap on ${smallFrequentLeaks.key} could save ~${formatInr(smallFrequentLeaks.value.second * 0.25)}/month without hurting essentials."
            topCat != null ->
                "Keep an eye on ${topCat.key} (${formatInr(topCat.value)}) and review your $recurringCount recurring charges for any unused subscriptions."
            else ->
                "Your spending looks steady. Keep SMS auto-sync enabled to catch real-time spikes automatically."
        }

        val overallSeverity = when {
            deltas.any { it.severity == DeltaSeverity.HIGH } -> DeltaSeverity.HIGH
            deltas.any { it.severity == DeltaSeverity.MEDIUM } -> DeltaSeverity.MEDIUM
            else -> DeltaSeverity.LOW
        }

        insights.add(
            AgentInsight(
                id = "holistic_brief_latest",
                deltaId = deltas.firstOrNull()?.id,
                title = "Holistic Spend Brief",
                analystFinding = analystFinding,
                auditorFinding = auditorFinding,
                advisorAction = advisorAction,
                severity = overallSeverity,
                timestamp = now,
                read = false
            )
        )

        return insights
    }

    /**
     * Interactive on-device Q&A over your entire Firestore transaction ledger.
     */
    fun answerQuestion(question: String, transactions: List<Transaction>): String {
        if (transactions.isEmpty()) {
            return "No transactions synced yet. Tap 'Scan Past SMS' on the Overview tab to build your ledger first."
        }
        val q = question.lowercase(Locale.ROOT)
        val debits = transactions.filter { it.type == TransactionType.DEBIT }
        val credits = transactions.filter { it.type == TransactionType.CREDIT }

        // Filter by time window if mentioned
        val now = System.currentTimeMillis()
        val scopedDebits = when {
            q.contains("this month") -> debits.filter { it.timestamp >= startOfCurrentMonth(now) }
            q.contains("last month") -> debits.filter { it.timestamp in startOfPreviousMonth(now) until startOfCurrentMonth(now) }
            q.contains("week") || q.contains("7 day") -> debits.filter { it.timestamp >= now - 7L * 24 * 60 * 60 * 1000 }
            else -> debits
        }

        // Check if asking about a specific bank
        val bankMatch = listOf("icici", "hdfc", "sbi", "axis", "kotak").firstOrNull { q.contains(it) }
        if (bankMatch != null) {
            val bankTx = scopedDebits.filter { it.bank.lowercase(Locale.ROOT).contains(bankMatch) }
            val total = bankTx.sumOf { it.amount }
            val top = bankTx.groupBy { it.merchant }.maxByOrNull { it.value.sumOf { t -> t.amount } }
            return "${bankMatch.uppercase(Locale.ROOT)} total outflow: ${formatInr(total)} across ${bankTx.size} transactions." +
                (top?.let { " Top merchant: ${it.key} (${formatInr(it.value.sumOf { t -> t.amount })})." } ?: "")
        }

        // Check if asking about a specific merchant
        val merchantMatches = scopedDebits.filter {
            it.merchant.length >= 3 && q.contains(it.merchant.lowercase(Locale.ROOT))
        }
        if (merchantMatches.isNotEmpty()) {
            val total = merchantMatches.sumOf { it.amount }
            val name = merchantMatches.first().merchant
            return "You spent ${formatInr(total)} at $name across ${merchantMatches.size} transaction(s) (avg ${formatInr(total / merchantMatches.size)})."
        }

        // Check if asking about a specific category
        val catKeywords = mapOf(
            "home loan" to "Home Loan & Rent", "rent" to "Home Loan & Rent", "mortgage" to "Home Loan & Rent",
            "emi" to "Auto & Loan EMI", "loan" to "Auto & Loan EMI", "auto" to "Auto & Loan EMI",
            "insurance" to "Insurance", "lic" to "Insurance", "credit card" to "Credit Card Bill", "cred" to "Credit Card Bill",
            "education" to "Kids & Education", "school" to "Kids & Education", "tuition" to "Kids & Education", "kids" to "Kids & Education", "children" to "Kids & Education",
            "maid" to "Domestic & Services", "service" to "Domestic & Services", "gift" to "Family & Gifts", "family" to "Family & Gifts",
            "tax" to "Taxes & Govt", "atm" to "Cash & ATM", "cash" to "Cash & ATM",
            "home loan" to "Home Loan & Rent", "rent" to "Home Loan & Rent", "mortgage" to "Home Loan & Rent",
            "emi" to "Auto & Loan EMI", "loan" to "Auto & Loan EMI", "auto" to "Auto & Loan EMI",
            "insurance" to "Insurance", "lic" to "Insurance", "credit card" to "Credit Card Bill", "cred" to "Credit Card Bill",
            "education" to "Kids & Education", "school" to "Kids & Education", "tuition" to "Kids & Education", "kids" to "Kids & Education", "children" to "Kids & Education",
            "maid" to "Domestic & Services", "service" to "Domestic & Services", "gift" to "Family & Gifts", "family" to "Family & Gifts",
            "tax" to "Taxes & Govt", "atm" to "Cash & ATM", "cash" to "Cash & ATM",
            "food" to "Food & Dining", "dining" to "Food & Dining", "swiggy" to "Food & Dining", "zomato" to "Food & Dining",
            "grocer" to "Groceries", "shop" to "Shopping", "travel" to "Travel & Fuel", "fuel" to "Travel & Fuel",
            "bill" to "Bills & Utilities", "subscri" to "Subscriptions", "health" to "Health", "invest" to "Investments",
            "transfer" to "Transfers"
        )
        val matchedCat = catKeywords.entries.firstOrNull { q.contains(it.key) }?.value
        if (matchedCat != null) {
            val catTx = scopedDebits.filter { it.category == matchedCat }
            val total = catTx.sumOf { it.amount }
            val topMerchants = catTx.groupBy { it.merchant }
                .mapValues { it.value.sumOf { t -> t.amount } }
                .entries.sortedByDescending { it.value }.take(3)
                .joinToString(", ") { "${it.key} (${formatInr(it.value)})" }
            return "$matchedCat total: ${formatInr(total)} across ${catTx.size} txns." +
                if (topMerchants.isNotBlank()) " Top: $topMerchants." else ""
        }

        // Check if asking about income / credits
        if (q.contains("income") || q.contains("credit") || q.contains("salary") || q.contains("received")) {
            val totalIn = credits.sumOf { it.amount }
            return "Total credits recorded: ${formatInr(totalIn)} across ${credits.size} transactions."
        }

        // Default holistic breakdown ("where is my money going?")
        val total = scopedDebits.sumOf { it.amount }
        val top3 = scopedDebits.groupBy { it.category }
            .mapValues { it.value.sumOf { t -> t.amount } }
            .entries.sortedByDescending { it.value }.take(4)
            .joinToString("\n") { (cat, amt) ->
                val pct = if (total > 0) ((amt / total) * 100).toInt() else 0
                "• $cat: ${formatInr(amt)} ($pct%)"
            }
        return "Total spend: ${formatInr(total)} across ${scopedDebits.size} debits.\n\nTop destinations:\n$top3"
    }

    private fun startOfCurrentMonth(now: Long): Long = Calendar.getInstance().apply {
        timeInMillis = now
        set(Calendar.DAY_OF_MONTH, 1)
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    private fun startOfPreviousMonth(now: Long): Long = Calendar.getInstance().apply {
        timeInMillis = startOfCurrentMonth(now)
        add(Calendar.MONTH, -1)
    }.timeInMillis
}
