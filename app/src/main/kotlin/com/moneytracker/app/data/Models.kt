package com.moneytracker.app.data

import java.text.DecimalFormat

enum class TransactionType { DEBIT, CREDIT }

enum class PaymentRail(val label: String) {
    UPI("UPI"),
    CARD("Card"),
    ATM("ATM"),
    NEFT_IMPS("Bank Transfer"),
    NETBANKING("NetBanking"),
    OTHER("Other")
}

enum class ParserSource { LOCAL_RULES, LOCAL_LLM }

enum class DeltaSeverity { LOW, MEDIUM, HIGH }

enum class DeltaKind(val label: String) {
    DUPLICATE_CHARGE("Possible Duplicate"),
    LARGE_SPEND("Large Spend"),
    SPEND_SPIKE("Category Spike"),
    NEW_RECURRING("Recurring Charge"),
    BUDGET_ALERT("Budget Alert")
}

data class Transaction(
    val id: String = "",
    val amount: Double = 0.0,
    val currency: String = "INR",
    val type: TransactionType = TransactionType.DEBIT,
    val merchant: String = "Unknown",
    val rawMerchant: String = "",
    val category: String = "Other",
    val bank: String = "Other",
    val accountLast4: String = "",
    val paymentRail: PaymentRail = PaymentRail.OTHER,
    val balanceAfter: Double? = null,
    val timestamp: Long = System.currentTimeMillis(),
    val sender: String = "",
    val rawSms: String = "",
    val parserSource: ParserSource = ParserSource.LOCAL_RULES,
    val confidence: Double = 0.9,
    val createdAt: Long = System.currentTimeMillis()
) {
    fun toFirestoreMap(): Map<String, Any?> = mapOf(
        "id" to id,
        "amount" to amount,
        "currency" to currency,
        "type" to type.name,
        "merchant" to merchant.take(120),
        "rawMerchant" to rawMerchant.take(200),
        "category" to category.take(50),
        "bank" to bank.take(40),
        "accountLast4" to accountLast4.take(10),
        "paymentRail" to paymentRail.name,
        "balanceAfter" to balanceAfter,
        "timestamp" to timestamp,
        "sender" to sender.take(60),
        "rawSms" to rawSms.take(1000),
        "parserSource" to parserSource.name,
        "confidence" to confidence.coerceIn(0.0, 1.0),
        "createdAt" to createdAt
    )

    companion object {
        fun fromFirestoreMap(map: Map<String, Any?>): Transaction = Transaction(
            id = map["id"] as? String ?: "",
            amount = (map["amount"] as? Number)?.toDouble() ?: 0.0,
            currency = map["currency"] as? String ?: "INR",
            type = runCatching { TransactionType.valueOf(map["type"] as? String ?: "DEBIT") }
                .getOrDefault(TransactionType.DEBIT),
            merchant = map["merchant"] as? String ?: "Unknown",
            rawMerchant = map["rawMerchant"] as? String ?: "",
            category = map["category"] as? String ?: "Other",
            bank = map["bank"] as? String ?: "Other",
            accountLast4 = map["accountLast4"] as? String ?: "",
            paymentRail = runCatching { PaymentRail.valueOf(map["paymentRail"] as? String ?: "OTHER") }
                .getOrDefault(PaymentRail.OTHER),
            balanceAfter = (map["balanceAfter"] as? Number)?.toDouble(),
            timestamp = (map["timestamp"] as? Number)?.toLong() ?: 0L,
            sender = map["sender"] as? String ?: "",
            rawSms = map["rawSms"] as? String ?: "",
            parserSource = runCatching { ParserSource.valueOf(map["parserSource"] as? String ?: "LOCAL_RULES") }
                .getOrDefault(ParserSource.LOCAL_RULES),
            confidence = (map["confidence"] as? Number)?.toDouble() ?: 0.9,
            createdAt = (map["createdAt"] as? Number)?.toLong() ?: 0L
        )
    }
}

data class SpendDelta(
    val id: String = "",
    val txId: String = "",
    val kind: DeltaKind = DeltaKind.LARGE_SPEND,
    val severity: DeltaSeverity = DeltaSeverity.MEDIUM,
    val title: String = "",
    val summary: String = "",
    val amount: Double = 0.0,
    val category: String = "",
    val merchant: String = "",
    val timestamp: Long = System.currentTimeMillis(),
    val resolved: Boolean = false
) {
    fun toFirestoreMap(): Map<String, Any?> = mapOf(
        "id" to id,
        "txId" to txId,
        "kind" to kind.name,
        "severity" to severity.name,
        "title" to title.take(140),
        "summary" to summary.take(500),
        "amount" to amount,
        "category" to category.take(50),
        "merchant" to merchant.take(120),
        "timestamp" to timestamp,
        "resolved" to resolved
    )

    companion object {
        fun fromFirestoreMap(map: Map<String, Any?>): SpendDelta = SpendDelta(
            id = map["id"] as? String ?: "",
            txId = map["txId"] as? String ?: "",
            kind = runCatching { DeltaKind.valueOf(map["kind"] as? String ?: "LARGE_SPEND") }
                .getOrDefault(DeltaKind.LARGE_SPEND),
            severity = runCatching { DeltaSeverity.valueOf(map["severity"] as? String ?: "MEDIUM") }
                .getOrDefault(DeltaSeverity.MEDIUM),
            title = map["title"] as? String ?: "",
            summary = map["summary"] as? String ?: "",
            amount = (map["amount"] as? Number)?.toDouble() ?: 0.0,
            category = map["category"] as? String ?: "",
            merchant = map["merchant"] as? String ?: "",
            timestamp = (map["timestamp"] as? Number)?.toLong() ?: 0L,
            resolved = map["resolved"] as? Boolean ?: false
        )
    }
}

data class AgentInsight(
    val id: String = "",
    val deltaId: String? = null,
    val title: String = "",
    val analystFinding: String = "",
    val auditorFinding: String = "",
    val advisorAction: String = "",
    val severity: DeltaSeverity = DeltaSeverity.LOW,
    val timestamp: Long = System.currentTimeMillis(),
    val read: Boolean = false
) {
    fun toFirestoreMap(): Map<String, Any?> = mapOf(
        "id" to id,
        "deltaId" to deltaId,
        "title" to title.take(140),
        "analystFinding" to analystFinding.take(600),
        "auditorFinding" to auditorFinding.take(600),
        "advisorAction" to advisorAction.take(600),
        "severity" to severity.name,
        "timestamp" to timestamp,
        "read" to read
    )

    companion object {
        fun fromFirestoreMap(map: Map<String, Any?>): AgentInsight = AgentInsight(
            id = map["id"] as? String ?: "",
            deltaId = map["deltaId"] as? String,
            title = map["title"] as? String ?: "",
            analystFinding = map["analystFinding"] as? String ?: "",
            auditorFinding = map["auditorFinding"] as? String ?: "",
            advisorAction = map["advisorAction"] as? String ?: "",
            severity = runCatching { DeltaSeverity.valueOf(map["severity"] as? String ?: "LOW") }
                .getOrDefault(DeltaSeverity.LOW),
            timestamp = (map["timestamp"] as? Number)?.toLong() ?: 0L,
            read = map["read"] as? Boolean ?: false
        )
    }
}

data class CategorySummary(
    val category: String,
    val totalAmount: Double,
    val transactionCount: Int,
    val sharePercent: Float
)

data class AccountSummary(
    val bank: String,
    val accountLast4: String,
    val totalSpent: Double,
    val totalReceived: Double,
    val latestBalance: Double?,
    val estimatedBalance: Double? = null,
    val latestBalanceTimestamp: Long? = null,
    val transactionCount: Int
)

data class MerchantSummary(
    val merchant: String,
    val category: String,
    val totalAmount: Double,
    val count: Int
)

data class MonthBucket(
    val year: Int,
    val month: Int, // 0..11 (Calendar.MONTH)
    val shortLabel: String, // e.g. "Nov"
    val fullLabel: String,  // e.g. "Nov 2026"
    val totalSpent: Double,
    val totalIncome: Double
) {
    val key: String get() = "$year-${month.toString().padStart(2, '0')}"
}

object SpendCategories {
    // Credit Card Bill payments are excluded from total spend to prevent double-counting card swipes!
    val excludedFromSpendTotals = setOf("Credit Card Bill")

    val fixedCategories = setOf(
        "Home Loan & Rent",
        "Auto & Loan EMI",
        "Insurance",
        "Bills & Utilities",
        "Kids & Education",
        "Domestic & Services",
        "Subscriptions",
        "Taxes & Govt"
    )

    val all = listOf(
        "Home Loan & Rent",
        "Auto & Loan EMI",
        "Insurance",
        "Credit Card Bill",
        "Bills & Utilities",
        "Food & Dining",
        "Groceries",
        "Shopping",
        "Travel & Fuel",
        "Subscriptions",
        "Investments",
        "Health",
        "Kids & Education",
        "Domestic & Services",
        "Parents & Family",
        "Donations & Charity",
        "Entertainment",
        "Taxes & Govt",
        "Cash & ATM",
        "Transfers",
        "Income",
        "Other"
    )
}

fun formatInr(amount: Double, showSign: Boolean = false, isCredit: Boolean = false): String {
    val absVal = kotlin.math.abs(amount)
    val formatted = if (absVal >= 1000.0) {
        val whole = absVal.toLong()
        val frac = ((absVal - whole) * 100).toInt()
        val str = whole.toString()
        val last3 = str.takeLast(3)
        val rest = str.dropLast(3)
        val grouped = if (rest.isEmpty()) {
            last3
        } else {
            rest.reversed().chunked(2).joinToString(",").reversed() + "," + last3
        }
        if (frac > 0) "$grouped.${frac.toString().padStart(2, '0')}" else grouped
    } else {
        DecimalFormat("0.##").format(absVal)
    }
    val prefix = when {
        showSign && isCredit -> "+₹"
        showSign -> "-₹"
        else -> "₹"
    }
    return "$prefix$formatted"
}
