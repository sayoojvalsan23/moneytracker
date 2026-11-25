package com.moneytracker.app.parser

import com.moneytracker.app.data.ParserSource
import com.moneytracker.app.data.PaymentRail
import com.moneytracker.app.data.Transaction
import com.moneytracker.app.data.TransactionType
import java.security.MessageDigest
import java.util.Locale

/**
 * Tier-1 + Tier-2 On-Device Local Model for Indian Bank & UPI SMS parsing.
 *
 * Designed for ICICI, HDFC, SBI, Axis, Kotak, IDFC, IndusInd, Amex, and UPI alerts.
 * Runs 100% locally on-device with zero network calls and sub-millisecond latency.
 */
object LocalSmsParser {

    private val spamOrIgnorePatterns = listOf(
        Regex("""\botp\b|\bone time password\b|\bverification code\b|\bdo not share\b""", RegexOption.IGNORE_CASE),
        Regex("""\bdeclined\b|\bfailed\b|\brejected\b|\binsufficient\b|\bunsuccessful\b""", RegexOption.IGNORE_CASE),
        Regex("""\bapply now\b|\bpre-?approved\b|\bloan offer\b|\bcashback offer\b|\bwin\b|\bcongratulations\b""", RegexOption.IGNORE_CASE),
        Regex("""\bstatement is generated\b|\btotal amount due\b|\bminimum amount due\b|\bpayment due\b|\breminder\b""", RegexOption.IGNORE_CASE),
        Regex("""\brequested\b.*\bmoney\b|\bcollect request\b|\bhas requested\b""", RegexOption.IGNORE_CASE)
    )

    private val debitKeywords = Regex(
        """\b(debited|spent|paid|withdrawn|deducted|purchase|charged|sent|dr\.?|txn of|transaction of|used at)\b""",
        RegexOption.IGNORE_CASE
    )
    private val creditKeywords = Regex(
        """\b(credited|received|deposited|refund|reversed|cashback credited|cr\.?)\b""",
        RegexOption.IGNORE_CASE
    )

    // Matches Rs. 1,234.50 | INR 450 | Rs 2,000 | ₹500.00
    private val amountRegex = Regex(
        """(?i)(?:rs\.?|inr|₹)\s*([0-9]{1,3}(?:,[0-9]{2,3})*(?:\.[0-9]{1,2})?|[0-9]+(?:\.[0-9]{1,2})?)"""
    )

    // Matches Avl Bal: INR 45,230.50 | Bal Rs 1234.00 | Available Balance Rs. 9000
    private val balanceRegex = Regex(
        """(?i)(?:avl\.?\s*bal(?:ance)?|available\s*bal(?:ance)?|bal(?:ance)?|a/c\s*bal)\s*(?:is|:|-)?\s*(?:rs\.?|inr|₹)?\s*([0-9]{1,3}(?:,[0-9]{2,3})*(?:\.[0-9]{1,2})?|[0-9]+(?:\.[0-9]{1,2})?)"""
    )

    // Matches Acct XX1234 | A/c *1234 | Card XX5678 | ending 4321
    private val accountRegex = Regex(
        """(?i)(?:acct|a/c|account|card)\s*(?:no\.?\s*)?(?:ending\s*(?:with\s*)?)?[xX*]*(\d{3,4})\b"""
    )

    // ICICI UPI pattern: "ICICI Bank Acct XX123 debited for Rs 450.00 on 25-Nov-26; SWIGGY credited. UPI:123456"
    private val iciciUpiMerchantRegex = Regex(
        """(?i);\s*([A-Za-z0-9 &._@\-/]+?)\s+(?:credited|debited)\b"""
    )

    // General merchant patterns: "at SWIGGY on", "to ZOMATO via", "Info: UPI/SWIGGY/123", "VPA swiggy@icici"
    private val merchantPatterns = listOf(
        iciciUpiMerchantRegex,
        Regex("""(?i)\b(?:at|to|towards|for|merchant)\s+([A-Za-z0-9 &._@\-*]{2,45}?)(?:\s+(?:on|via|using|ref|upi|avl|bal|is|for|if|not|\.|,|;|$))"""),
        Regex("""(?i)\binfo[:\s]+(?:upi|imps|neft|pos|bil)?/?([A-Za-z0-9 &._\-]{2,40}?)(?:/|\.|,|;|$)"""),
        Regex("""(?i)\bfrom\s+([A-Za-z0-9 &._@\-]{2,40}?)(?:\s+(?:on|via|ref|upi|avl|bal|\.|,|;|$))"""),
        Regex("""(?i)\bvpa\s+([A-Za-z0-9._\-]+@[A-Za-z0-9._\-]+)""")
    )

    fun parse(sender: String, body: String, timestamp: Long): Transaction? {
        val cleanBody = body.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
        if (cleanBody.length < 15) return null

        // Filter out OTPs, promos, failed txns, bill due reminders
        if (spamOrIgnorePatterns.any { it.containsMatchIn(cleanBody) }) return null

        // Must look like a financial transaction
        val hasDebit = debitKeywords.containsMatchIn(cleanBody)
        val hasCredit = creditKeywords.containsMatchIn(cleanBody)
        if (!hasDebit && !hasCredit) return null

        // Extract amount (skip balance amount if balance appears first)
        val balanceMatch = balanceRegex.find(cleanBody)
        val balanceAfter = balanceMatch?.groupValues?.getOrNull(1)?.replace(",", "")?.toDoubleOrNull()

        val amountMatches = amountRegex.findAll(cleanBody).toList()
        val txAmountMatch = amountMatches.firstOrNull { m ->
            balanceMatch == null || m.range.first !in balanceMatch.range
        } ?: return null

        val amount = txAmountMatch.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
        if (amount <= 0.0 || amount > 100_000_000.0) return null

        // Determine DEBIT vs CREDIT accurately (ICICI UPI says "Acct XX123 debited ...; MERCHANT credited")
        val type = resolveTransactionType(cleanBody, hasDebit, hasCredit)

        val bank = detectBank(sender, cleanBody)
        val accountLast4 = accountRegex.find(cleanBody)?.groupValues?.getOrNull(1) ?: ""
        val rail = detectPaymentRail(cleanBody)
        val rawMerchant = extractRawMerchant(cleanBody)
        val normalizedMerchant = normalizeMerchant(rawMerchant, rail, type)

        // Tier-2 On-Device Local Category Model
        val (category, confidence) = OnDeviceCategoryModel.classify(
            merchant = normalizedMerchant,
            rawBody = cleanBody,
            type = type,
            rail = rail
        )

        val txId = generateStableId(sender, amount, type.name, timestamp, cleanBody)

        return Transaction(
            id = txId,
            amount = amount,
            currency = "INR",
            type = type,
            merchant = normalizedMerchant,
            rawMerchant = rawMerchant,
            category = category,
            bank = bank,
            accountLast4 = accountLast4,
            paymentRail = rail,
            balanceAfter = balanceAfter,
            timestamp = timestamp,
            sender = sender,
            rawSms = cleanBody.take(1000),
            parserSource = ParserSource.LOCAL_RULES,
            confidence = confidence,
            createdAt = timestamp
        )
    }

    private fun resolveTransactionType(body: String, hasDebit: Boolean, hasCredit: Boolean): TransactionType {
        val lower = body.lowercase(Locale.ROOT)
        // ICICI UPI format: "Acct XX123 debited for Rs ...; MERCHANT credited" -> it's a DEBIT
        if (lower.contains("acct") && lower.contains("debited") && lower.indexOf("debited") < (lower.indexOf("credited").takeIf { it >= 0 } ?: Int.MAX_VALUE)) {
            return TransactionType.DEBIT
        }
        // "credited to your" / "credited with" -> CREDIT
        if (Regex("""(?i)credited\s+(to|with|in)\s+(your|a/c|acct|account)""").containsMatchIn(body) ||
            Regex("""(?i)(acct|a/c|account)\s*[xX*\d]+\s*(is\s*)?credited""").containsMatchIn(body)
        ) {
            return TransactionType.CREDIT
        }
        if (lower.contains("spent on") || lower.contains("debited") || lower.contains("withdrawn") || lower.contains("paid")) {
            return TransactionType.DEBIT
        }
        return if (hasCredit && !hasDebit) TransactionType.CREDIT else TransactionType.DEBIT
    }

    private fun detectBank(sender: String, body: String): String {
        val combined = "$sender $body".uppercase(Locale.ROOT)
        return when {
            combined.contains("ICICI") -> "ICICI"
            combined.contains("HDFC") -> "HDFC"
            combined.contains("SBI") || combined.contains("STATE BANK") -> "SBI"
            combined.contains("AXIS") -> "Axis"
            combined.contains("KOTAK") -> "Kotak"
            combined.contains("IDFC") -> "IDFC First"
            combined.contains("INDUSIND") -> "IndusInd"
            combined.contains("YESBNK") || combined.contains("YES BANK") -> "Yes Bank"
            combined.contains("AMEX") || combined.contains("AMERICAN EXPRESS") -> "Amex"
            combined.contains("FEDBNK") || combined.contains("FEDERAL") -> "Federal"
            combined.contains("PAYTM") -> "Paytm"
            combined.contains("GPAY") || combined.contains("PHONEPE") -> "UPI"
            else -> "Other"
        }
    }

    private fun detectPaymentRail(body: String): PaymentRail {
        val lower = body.lowercase(Locale.ROOT)
        return when {
            lower.contains("upi") || lower.contains("vpa") || lower.contains("@") -> PaymentRail.UPI
            lower.contains("atm") || lower.contains("cash withdrawal") -> PaymentRail.ATM
            lower.contains("credit card") || lower.contains("debit card") || lower.contains("card xx") || lower.contains("pos ") || lower.contains("spent on") -> PaymentRail.CARD
            lower.contains("imps") || lower.contains("neft") || lower.contains("rtgs") -> PaymentRail.NEFT_IMPS
            lower.contains("netbanking") || lower.contains("internet banking") -> PaymentRail.NETBANKING
            else -> PaymentRail.OTHER
        }
    }

    private fun extractRawMerchant(body: String): String {
        for (pattern in merchantPatterns) {
            val match = pattern.find(body)
            val candidate = match?.groupValues?.getOrNull(1)?.trim()
                ?.trimEnd('.', ',', ';', '-', ':')
                ?.trim()
            if (!candidate.isNullOrBlank() &&
                candidate.length >= 2 &&
                !candidate.lowercase(Locale.ROOT).startsWith("rs") &&
                !candidate.lowercase(Locale.ROOT).startsWith("inr") &&
                !candidate.lowercase(Locale.ROOT).startsWith("your")
            ) {
                return candidate
            }
        }
        return ""
    }

    private fun normalizeMerchant(raw: String, rail: PaymentRail, type: TransactionType): String {
        if (raw.isBlank()) {
            return when {
                rail == PaymentRail.ATM -> "ATM Cash Withdrawal"
                type == TransactionType.CREDIT -> "Incoming Transfer"
                rail == PaymentRail.UPI -> "UPI Payment"
                else -> "Bank Transaction"
            }
        }
        val cleaned = raw
            .replace(Regex("""(?i)^(upi|pos|bil|vps|ips|payu|rzp|razorpay)[*/\-_\s]+"""), "")
            .replace(Regex("""@\w+$"""), "")
            .replace(Regex("""[*_]+"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()

        val upper = cleaned.uppercase(Locale.ROOT)
        val knownBrands = mapOf(
            "SWIGGYINSTA" to "Swiggy Instamart",
            "INSTAMART" to "Swiggy Instamart",
            "SWIGGY" to "Swiggy",
            "ZOMATO" to "Zomato",
            "BLINKIT" to "Blinkit",
            "ZEPTO" to "Zepto",
            "BIGBASKET" to "BigBasket",
            "AMAZON" to "Amazon",
            "AMZN" to "Amazon",
            "FLIPKART" to "Flipkart",
            "MYNTRA" to "Myntra",
            "UBER" to "Uber",
            "OLA" to "Ola",
            "RAPIDO" to "Rapido",
            "IRCTC" to "IRCTC",
            "MAKEMYTRIP" to "MakeMyTrip",
            "INDIGO" to "IndiGo",
            "NETFLIX" to "Netflix",
            "SPOTIFY" to "Spotify",
            "YOUTUBE" to "YouTube",
            "GOOGLE" to "Google",
            "APPLE" to "Apple",
            "AIRTEL" to "Airtel",
            "JIO" to "Jio",
            "CRED" to "CRED",
            "ZERODHA" to "Zerodha",
            "GROWW" to "Groww",
            "BOOKMYSHOW" to "BookMyShow",
            "STARBUCKS" to "Starbucks",
            "DOMINOS" to "Domino's",
            "MCDONALDS" to "McDonald's",
            "APOLLO" to "Apollo Pharmacy",
            "1MG" to "Tata 1mg",
            "PHARMEASY" to "PharmEasy",
            "HPCL" to "HP Petrol",
            "BPCL" to "Bharat Petroleum",
            "IOCL" to "Indian Oil",
            "BESCOM" to "BESCOM Electricity"
        )
        for ((key, brand) in knownBrands) {
            if (upper.contains(key)) return brand
        }

        // Title-case nicely
        return cleaned.split(" ")
            .filter { it.isNotBlank() }
            .take(4)
            .joinToString(" ") { word ->
                word.lowercase(Locale.ROOT).replaceFirstChar { it.titlecase(Locale.ROOT) }
            }
            .ifBlank { "Bank Transaction" }
    }

    private fun generateStableId(
        sender: String,
        amount: Double,
        type: String,
        timestamp: Long,
        body: String
    ): String {
        // Bucket timestamp to nearest minute so slightly shifted timestamps still dedup cleanly
        val minuteBucket = timestamp / 60_000L
        val seed = "${sender.uppercase(Locale.ROOT)}|$amount|$type|$minuteBucket|${body.take(80)}"
        val digest = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray())
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }
}

/**
 * Lightweight On-Device Local Classifier (weighted semantic token scorer).
 * Runs locally on any Android device (including older hardware) in <0.5ms.
 */
object OnDeviceCategoryModel {

    private val categoryLexicon: Map<String, List<Pair<String, Double>>> = mapOf(
        "Food & Dining" to listOf(
            "swiggy" to 1.0, "zomato" to 1.0, "dominos" to 0.95, "domino" to 0.95,
            "mcdonald" to 0.95, "kfc" to 0.95, "starbucks" to 0.95, "cafe" to 0.85,
            "restaurant" to 0.9, "bakery" to 0.85, "biryani" to 0.9, "pizza" to 0.9,
            "coffee" to 0.8, "chai" to 0.8, "eats" to 0.8, "dine" to 0.85, "food" to 0.85,
            "burger" to 0.85, "subway" to 0.85, "haldiram" to 0.85, "third wave" to 0.9
        ),
        "Groceries" to listOf(
            "instamart" to 1.0, "blinkit" to 1.0, "zepto" to 1.0, "bigbasket" to 1.0,
            "dmart" to 0.95, "supermarket" to 0.9, "grocery" to 0.9, "grocer" to 0.9,
            "fresh" to 0.7, "milk" to 0.8, "jiomart" to 0.95, "reliance smart" to 0.95,
            "nature's basket" to 0.95, "spar" to 0.8, "more retail" to 0.85
        ),
        "Shopping" to listOf(
            "amazon" to 0.95, "flipkart" to 0.95, "myntra" to 0.95, "ajio" to 0.95,
            "nykaa" to 0.95, "meesho" to 0.9, "decathlon" to 0.9, "croma" to 0.9,
            "reliance digital" to 0.9, "ikea" to 0.9, "zara" to 0.9, "h&m" to 0.9,
            "uniqlo" to 0.9, "westside" to 0.85, "mall" to 0.75, "store" to 0.65
        ),
        "Travel & Fuel" to listOf(
            "uber" to 0.95, "ola" to 0.95, "rapido" to 0.95, "irctc" to 0.95,
            "indigo" to 0.95, "air india" to 0.95, "vistara" to 0.95, "makemytrip" to 0.95,
            "goibibo" to 0.95, "cleartrip" to 0.95, "redbus" to 0.95, "fastag" to 0.95,
            "petrol" to 0.95, "fuel" to 0.95, "hpcl" to 0.95, "bpcl" to 0.95, "iocl" to 0.95,
            "indian oil" to 0.95, "bharat petroleum" to 0.95, "shell" to 0.9, "metro" to 0.85,
            "hotel" to 0.85, "airbnb" to 0.95, "oyo" to 0.9
        ),
        "Bills & Utilities" to listOf(
            "airtel" to 0.95, "jio" to 0.9, "vodafone" to 0.9, "vi " to 0.8,
            "bescom" to 0.95, "electricity" to 0.95, "power" to 0.8, "broadband" to 0.95,
            "act fibernet" to 0.95, "tata play" to 0.95, "gas" to 0.85, "water" to 0.8,
            "recharge" to 0.9, "billdesk" to 0.85, "bbps" to 0.9, "cred" to 0.9,
            "rent" to 0.9, "nobroker" to 0.9, "maintenance" to 0.85
        ),
        "Subscriptions" to listOf(
            "netflix" to 1.0, "spotify" to 1.0, "youtube" to 0.95, "prime" to 0.85,
            "hotstar" to 0.95, "disney" to 0.95, "apple" to 0.85, "google one" to 0.95,
            "icloud" to 0.95, "chatgpt" to 0.95, "openai" to 0.95, "claude" to 0.95,
            "github" to 0.95, "notion" to 0.9, "linkedin" to 0.9, "autopay" to 0.85,
            "mandate" to 0.85, "subscription" to 0.95
        ),
        "Entertainment" to listOf(
            "bookmyshow" to 1.0, "pvr" to 0.95, "inox" to 0.95, "cinema" to 0.9,
            "movie" to 0.9, "steam" to 0.9, "playstation" to 0.9, "xbox" to 0.9,
            "concert" to 0.9, "event" to 0.75
        ),
        "Health" to listOf(
            "apollo" to 0.95, "1mg" to 0.95, "pharmeasy" to 0.95, "medplus" to 0.95,
            "pharmacy" to 0.95, "hospital" to 0.95, "clinic" to 0.9, "doctor" to 0.9,
            "practo" to 0.95, "cult" to 0.9, "gym" to 0.9, "diagnostic" to 0.9,
            "lab" to 0.75, "medical" to 0.9
        ),
        "Investments" to listOf(
            "zerodha" to 1.0, "groww" to 1.0, "upstox" to 1.0, "kite" to 0.9,
            "coin" to 0.8, "mutual fund" to 0.95, "sip" to 0.9, "kuvera" to 0.95,
            "smallcase" to 0.95, "ppf" to 0.9, "nps" to 0.9, "angel one" to 0.95
        )
    )

    fun classify(
        merchant: String,
        rawBody: String,
        type: TransactionType,
        rail: PaymentRail
    ): Pair<String, Double> {
        if (type == TransactionType.CREDIT) {
            val lower = "$merchant $rawBody".lowercase(Locale.ROOT)
            return if (lower.contains("refund") || lower.contains("reversal")) {
                "Shopping" to 0.82
            } else {
                "Income" to 0.92
            }
        }

        val haystack = "${merchant.lowercase(Locale.ROOT)} ${rawBody.lowercase(Locale.ROOT)}"
        var bestCategory = "Other"
        var bestScore = 0.0

        for ((category, keywords) in categoryLexicon) {
            var score = 0.0
            for ((token, weight) in keywords) {
                if (haystack.contains(token)) {
                    score = maxOf(score, weight)
                }
            }
            if (score > bestScore) {
                bestScore = score
                bestCategory = category
            }
        }

        if (bestScore >= 0.7) {
            return bestCategory to bestScore
        }

        return when (rail) {
            PaymentRail.NEFT_IMPS, PaymentRail.UPI -> "Transfers" to 0.65
            PaymentRail.ATM -> "Other" to 0.75
            else -> "Other" to 0.55
        }
    }
}
