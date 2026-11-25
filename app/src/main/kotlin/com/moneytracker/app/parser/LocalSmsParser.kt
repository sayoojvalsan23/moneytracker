package com.moneytracker.app.parser

import com.moneytracker.app.data.ParserSource
import com.moneytracker.app.data.PaymentRail
import com.moneytracker.app.data.Transaction
import com.moneytracker.app.data.TransactionType
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Offline FX-to-INR converter for international card & travel SMS alerts.
 */
object CurrencyConverter {
    // Approximate mid-market rates to INR
    private val ratesToInr: Map<String, Double> = mapOf(
        "INR" to 1.0,
        "RS" to 1.0,
        "₹" to 1.0,
        "USD" to 84.5,
        "EUR" to 91.0,
        "GBP" to 107.0,
        "AED" to 23.0,
        "SGD" to 63.0,
        "THB" to 2.45,
        "VND" to 0.0033,
        "JPY" to 0.55,
        "AUD" to 55.0,
        "CAD" to 61.0,
        "CHF" to 96.0,
        "MYR" to 19.0,
        "IDR" to 0.0053,
        "KRW" to 0.061,
        "HKD" to 10.9,
        "QAR" to 23.2,
        "SAR" to 22.5,
        "OMR" to 219.5,
        "KWD" to 275.0,
        "BHD" to 224.0,
        "NZD" to 50.0,
        "PHP" to 1.45,
        "LKR" to 0.28,
        "TRY" to 2.45,
        "ZAR" to 4.65,
        "CNY" to 11.7
    )

    fun normalizeCode(raw: String): String {
        val u = raw.uppercase(Locale.ROOT).trim().trimEnd('.')
        return when (u) {
            "RS", "₹", "INR" -> "INR"
            "$" -> "USD"
            "€" -> "EUR"
            "£" -> "GBP"
            else -> u
        }
    }

    fun toInr(amount: Double, currencyCode: String): Double {
        val code = normalizeCode(currencyCode)
        val rate = ratesToInr[code] ?: 1.0
        return ((amount * rate) * 100.0).roundToInt() / 100.0
    }

    fun isForeign(currencyCode: String): Boolean = normalizeCode(currencyCode) != "INR"
}

/**
 * Fast On-Device Pre-filter + Multi-Currency Indian Bank SMS Parser.
 *
 * Strictly separates transaction amounts from Available Limit / Available Balance fields
 * and converts foreign currencies (VND, USD, EUR, AED, SGD, THB, etc.) into INR.
 */
object LocalSmsParser {

    private val spamOrIgnorePatterns = listOf(
        Regex("""\botp\b|\bone time password\b|\bverification code\b|\bdo not share\b""", RegexOption.IGNORE_CASE),
        Regex("""\bdeclined\b|\bfailed\b|\brejected\b|\binsufficient\b|\bunsuccessful\b|\bcould not be processed\b""", RegexOption.IGNORE_CASE),
        Regex("""\bapply now\b|\bpre-?approved\b|\bloan offer\b|\bcashback offer\b|\bwin\b|\bcongratulations\b""", RegexOption.IGNORE_CASE),
        Regex("""\bstatement is generated\b|\btotal amount due\b|\bminimum amount due\b|\bpayment due\b|\breminder\b|\bcredit limit.*increased\b|\blimit has been\b""", RegexOption.IGNORE_CASE),
        Regex("""\brequested\b.*\bmoney\b|\bcollect request\b|\bhas requested\b""", RegexOption.IGNORE_CASE),
        Regex("""\b(flat\s+\d+%|up\s*to\s+\d+%|%\s*off\b|off\s+on\b|use\s+code\b|coupon|mega\s+sale|flash\s+sale|for\s+sale|on\s+sale|shop\s+now|hurry|valid\s+till|min(?:imum)?\s+purchase|starting\s+at|free\s+delivery|avail\s+offer|exclusive\s+offer|limited\s+period|unsubscribe|t&c\s+apply)""", RegexOption.IGNORE_CASE)
    )

    private val bankContextMarker = Regex(
        """\b(acct|a/c|account|card\s+xx|card\s+\*|credit\s+card|debit\s+card|upi|vpa|neft|imps|rtgs|atm|debited|credited|spent\s+on|withdrawn|avl\.?\s*bal|avl\.?\s*lmt|avail(?:able)?\s*limit)\b""",
        RegexOption.IGNORE_CASE
    )

    private val debitKeywords = Regex(
        """\b(debited|spent|paid|withdrawn|deducted|charged|sent|dr\.?|txn of|transaction of|used at|used for)\b""",
        RegexOption.IGNORE_CASE
    )
    private val creditKeywords = Regex(
        """\b(credited|received|deposited|refund|reversed|cashback credited|cr\.?)\b""",
        RegexOption.IGNORE_CASE
    )

    // Captures Available Balance AND Available Limit / Credit Limit so they are NEVER misread as spend!
    private val limitOrBalanceRegex = Regex(
        """(?i)(?:avl\.?\s*(?:bal(?:ance)?|lmt|limit)|avail(?:able)?\s*(?:bal(?:ance)?|lmt|limit)|credit\s*limit|card\s*limit|total\s*limit|bal(?:ance)?|a/c\s*bal)\s*(?:is|:|-)?\s*(?:rs\.?|inr|₹|[A-Z]{3})?\s*([0-9]{1,3}(?:,[0-9]{2,3})*(?:\.[0-9]{1,2})?|[0-9]+(?:\.[0-9]{1,2})?)"""
    )

    private val balanceOnlyRegex = Regex(
        """(?i)(?:avl\.?\s*bal(?:ance)?|available\s*bal(?:ance)?|bal(?:ance)?|a/c\s*bal)\s*(?:is|:|-)?\s*(?:rs\.?|inr|₹)?\s*([0-9]{1,3}(?:,[0-9]{2,3})*(?:\.[0-9]{1,2})?|[0-9]+(?:\.[0-9]{1,2})?)"""
    )

    // Matches ANY currency + amount: Rs. 1,234.50 | INR 450 | VND 4,46,000.00 | USD 20.00 | AED 150
    private val currencyAmountRegex = Regex(
        """(?i)\b(rs\.?|inr|usd|eur|gbp|aed|sgd|thb|vnd|jpy|aud|cad|chf|myr|idr|krw|hkd|qar|sar|omr|kwd|bhd|nzd|php|lkr|try|zar|cny)\s*([0-9]{1,3}(?:,[0-9]{2,3})*(?:\.[0-9]{1,2})?|[0-9]+(?:\.[0-9]{1,2})?)|₹\s*([0-9]{1,3}(?:,[0-9]{2,3})*(?:\.[0-9]{1,2})?|[0-9]+(?:\.[0-9]{1,2})?)"""
    )

    private val accountRegex = Regex(
        """(?i)(?:acct|a/c|account|card)\s*(?:no\.?\s*)?(?:ending\s*(?:with\s*|in\s*)?)?(?:[xX*\-]*\s*)?(\d{3,4})\b"""
    )

    private val iciciUpiMerchantRegex = Regex(
        """(?i);\s*([A-Za-z0-9 &._@\-/]+?)\s+(?:credited|debited)\b"""
    )

    private val merchantPatterns = listOf(
        iciciUpiMerchantRegex,
        Regex("""(?i)\b(?:at|to|towards|for|merchant)\s+([A-Za-z0-9 &._@\-*]{2,45}?)(?:\s+(?:on|via|using|ref|upi|avl|avail|bal|lmt|limit|is|for|if|not|\.|,|;|$))"""),
        Regex("""(?i)\binfo[:\s]+(?:upi|imps|neft|pos|bil)?/?([A-Za-z0-9 &._\-]{2,40}?)(?:/|\.|,|;|$)"""),
        Regex("""(?i)\bfrom\s+([A-Za-z0-9 &._@\-]{2,40}?)(?:\s+(?:on|via|ref|upi|avl|avail|bal|lmt|\.|,|;|$))"""),
        Regex("""(?i)\bvpa\s+([A-Za-z0-9._\-]+@[A-Za-z0-9._\-]+)""")
    )

    /**
     * Fast pre-filter to decide whether an SMS is a financial transaction candidate
     * worth sending to the on-device Gemini Nano / MediaPipe LLM.
     */
    fun isCandidateBankSms(sender: String, body: String): Boolean {
        val cleanBody = body.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
        if (cleanBody.length < 18) return false
        if (spamOrIgnorePatterns.any { it.containsMatchIn(cleanBody) }) return false
        if (!bankContextMarker.containsMatchIn(cleanBody)) return false
        val hasTxKeyword = debitKeywords.containsMatchIn(cleanBody) || creditKeywords.containsMatchIn(cleanBody)
        if (!hasTxKeyword) return false
        // Strip Avl Lmt / Avl Bal before checking if a real transaction amount exists
        val bodyWithoutLimits = limitOrBalanceRegex.replace(cleanBody, " ")
        return currencyAmountRegex.containsMatchIn(bodyWithoutLimits)
    }

    /**
     * Identifies borderline/skipped SMS that had a currency amount or bank sender
     * so 2-way Calibration can ask the user if any of these were false negatives.
     */
    fun isSkippedBorderlineSms(sender: String, body: String): Boolean {
        if (isCandidateBankSms(sender, body)) return false
        val clean = body.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
        if (clean.length < 18) return false
        if (Regex("""\botp\b|\bone time password\b|\bverification code\b""", RegexOption.IGNORE_CASE).containsMatchIn(clean)) {
            return false
        }
        val bodyWithoutLimits = limitOrBalanceRegex.replace(clean, " ")
        return currencyAmountRegex.containsMatchIn(bodyWithoutLimits)
    }

    /** Extracts all Avl Lmt / Avl Bal numeric values in an SMS (used as a safety guard for LLM outputs). */
    fun extractLimitAndBalanceValues(body: String): Set<Double> {
        val clean = body.replace('\n', ' ').replace(Regex("\\s+"), " ")
        return limitOrBalanceRegex.findAll(clean)
            .mapNotNull { it.groupValues.getOrNull(1)?.replace(",", "")?.toDoubleOrNull() }
            .toSet()
    }

    fun parse(sender: String, body: String, timestamp: Long): Transaction? {
        val cleanBody = body.replace('\n', ' ').replace(Regex("\\s+"), " ").trim()
        if (cleanBody.length < 18) return null
        if (spamOrIgnorePatterns.any { it.containsMatchIn(cleanBody) }) return null
        if (!bankContextMarker.containsMatchIn(cleanBody)) return null

        val hasDebit = debitKeywords.containsMatchIn(cleanBody)
        val hasCredit = creditKeywords.containsMatchIn(cleanBody)
        if (!hasDebit && !hasCredit) return null

        val balanceAfter = balanceOnlyRegex.find(cleanBody)
            ?.groupValues?.getOrNull(1)?.replace(",", "")?.toDoubleOrNull()

        // CRITICAL: Strip all "Avl Lmt / Available Limit / Avl Bal" segments BEFORE extracting tx amount!
        val bodyWithoutLimits = limitOrBalanceRegex.replace(cleanBody, " ")
        val txAmountMatch = currencyAmountRegex.find(bodyWithoutLimits) ?: return null

        val rawCurrency = txAmountMatch.groupValues[1].ifBlank { "INR" }
        val rawAmountStr = txAmountMatch.groupValues[2].ifBlank { txAmountMatch.groupValues[3] }
        val rawAmount = rawAmountStr.replace(",", "").toDoubleOrNull() ?: return null
        if (rawAmount <= 0.0) return null

        val normalizedCurrency = CurrencyConverter.normalizeCode(rawCurrency)
        val amountInr = CurrencyConverter.toInr(rawAmount, normalizedCurrency)
        if (amountInr <= 0.0 || amountInr > 100_000_000.0) return null

        val type = resolveTransactionType(cleanBody, hasDebit, hasCredit)
        val bank = detectBank(sender, cleanBody)
        val accountLast4 = accountRegex.find(cleanBody)?.groupValues?.getOrNull(1) ?: ""
        val rail = detectPaymentRail(cleanBody)
        val rawMerchant = extractRawMerchant(bodyWithoutLimits)
        val baseMerchant = normalizeMerchant(rawMerchant, rail, type)
        val displayMerchant = if (CurrencyConverter.isForeign(normalizedCurrency)) {
            "$baseMerchant ($normalizedCurrency ${formatRawAmount(rawAmount)})"
        } else {
            baseMerchant
        }

        val (category, confidence) = OnDeviceCategoryModel.classify(
            merchant = baseMerchant,
            rawBody = cleanBody,
            type = type,
            rail = rail
        )

        val txId = generateStableId(sender, amountInr, type.name, timestamp, cleanBody)

        return Transaction(
            id = txId,
            amount = amountInr,
            currency = "INR",
            type = type,
            merchant = displayMerchant.take(120),
            rawMerchant = rawMerchant.take(200),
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

    private fun formatRawAmount(v: Double): String {
        return if (v == v.toLong().toDouble()) "%,d".format(Locale.US, v.toLong())
        else "%,.2f".format(Locale.US, v)
    }

    private fun resolveTransactionType(body: String, hasDebit: Boolean, hasCredit: Boolean): TransactionType {
        val lower = body.lowercase(Locale.ROOT)
        if (lower.contains("acct") && lower.contains("debited") &&
            lower.indexOf("debited") < (lower.indexOf("credited").takeIf { it >= 0 } ?: Int.MAX_VALUE)
        ) {
            return TransactionType.DEBIT
        }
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

    fun detectBank(sender: String, body: String): String {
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

    fun detectPaymentRail(body: String): PaymentRail {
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
            "GRAB" to "Grab",
            "IRCTC" to "IRCTC",
            "MAKEMYTRIP" to "MakeMyTrip",
            "INDIGO" to "IndiGo",
            "NETFLIX" to "Netflix",
            "SPOTIFY" to "Spotify",
            "YOUTUBE" to "YouTube",
            "GOOGLE" to "Google",
            "APPLE" to "Apple",
            "OPENAI" to "OpenAI",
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

        return cleaned.split(" ")
            .filter { it.isNotBlank() }
            .take(4)
            .joinToString(" ") { word ->
                word.lowercase(Locale.ROOT).replaceFirstChar { it.titlecase(Locale.ROOT) }
            }
            .ifBlank { "Bank Transaction" }
    }

    fun generateStableId(
        sender: String,
        amount: Double,
        type: String,
        timestamp: Long,
        body: String
    ): String {
        val minuteBucket = timestamp / 60_000L
        val seed = "${sender.uppercase(Locale.ROOT)}|$amount|$type|$minuteBucket|${body.take(80)}"
        val digest = MessageDigest.getInstance("SHA-256").digest(seed.toByteArray())
        return digest.take(12).joinToString("") { "%02x".format(it) }
    }
}

object OnDeviceCategoryModel {

    private val categoryLexicon: Map<String, List<Pair<String, Double>>> = mapOf(
        "Home Loan & Rent" to listOf(
            "home loan" to 1.0, "housing loan" to 1.0, "housing finance" to 1.0, "lichfl" to 1.0,
            "hdfc ltd" to 0.95, "bajaj housing" to 1.0, "pnb housing" to 1.0, "icici home" to 1.0,
            "sbi home" to 1.0, "rent" to 0.95, "nobroker" to 0.95, "mygate" to 0.95,
            "adda" to 0.9, "society" to 0.85, "maintenance" to 0.85, "mortgage" to 1.0
        ),
        "Auto & Loan EMI" to listOf(
            "auto loan" to 1.0, "car loan" to 1.0, "vehicle loan" to 1.0, "bike loan" to 1.0,
            "two wheeler" to 0.95, "personal loan" to 1.0, "loan emi" to 1.0, "emi" to 0.92,
            "nach" to 0.88, "ecs" to 0.85, "bajaj finserv" to 0.95, "tata capital" to 0.95,
            "hdb financial" to 0.95, "mahindra finance" to 0.95, "chola" to 0.9,
            "loan" to 0.88, "instalment" to 0.9, "installment" to 0.9
        ),
        "Insurance" to listOf(
            "insurance" to 1.0, "lic" to 0.95, "icici lombard" to 1.0, "icici prudential" to 1.0,
            "hdfc ergo" to 1.0, "hdfc life" to 1.0, "sbi life" to 1.0, "max life" to 1.0,
            "star health" to 1.0, "niva bupa" to 1.0, "care health" to 1.0, "acko" to 1.0,
            "digit insurance" to 1.0, "policybazaar" to 1.0, "premium" to 0.85, "bajaj allianz" to 1.0
        ),
        "Credit Card Bill" to listOf(
            "cred" to 0.95, "credit card payment" to 1.0, "card bill" to 0.95, "cc payment" to 1.0,
            "credit card bill" to 1.0, "amex payment" to 0.95, "autopay card" to 0.95
        ),
        "Kids & Education" to listOf(
            "school" to 0.95, "college" to 0.95, "university" to 0.95, "tuition" to 1.0,
            "tution" to 1.0, "coaching" to 0.95, "daycare" to 0.95, "preschool" to 0.95,
            "kindergarten" to 0.95, "academy" to 0.9, "swimming" to 0.9, "karate" to 0.95,
            "taekwondo" to 0.95, "dance class" to 0.95, "music class" to 0.95, "chess" to 0.85,
            "skating" to 0.9, "firstcry" to 1.0, "hamleys" to 0.95, "toy" to 0.85,
            "kids" to 0.9, "children" to 0.9, "udemy" to 0.95, "coursera" to 0.95,
            "unacademy" to 0.95, "byju" to 0.95, "vedantu" to 0.95, "education" to 0.95,
            "school fees" to 1.0, "allen" to 0.9, "kumon" to 0.95
        ),
        "Domestic & Services" to listOf(
            "urban company" to 1.0, "urbanclap" to 1.0, "maid" to 0.95, "cook" to 0.85,
            "driver" to 0.9, "laundry" to 0.95, "dry clean" to 0.95, "plumber" to 0.95,
            "electrician" to 0.95, "carpenter" to 0.95, "pest control" to 0.95,
            "housekeeping" to 0.95, "salon" to 0.9, "barber" to 0.9, "tailor" to 0.9
        ),
        "Parents & Family" to listOf(
            "parents" to 1.0, "mom" to 0.9, "dad" to 0.9, "mother" to 0.9, "father" to 0.9,
            "family" to 0.85, "fnp" to 0.95, "ferns n petals" to 1.0, "igp" to 0.9, "gift" to 0.85
        ),
        "Donations & Charity" to listOf(
            "charity" to 1.0, "donation" to 1.0, "donate" to 1.0, "temple" to 0.95,
            "church" to 0.95, "mosque" to 0.95, "gurudwara" to 0.95, "trust" to 0.85,
            "foundation" to 0.85, "ketto" to 0.95, "milaap" to 0.95, "giveindia" to 1.0
        ),
        "Taxes & Govt" to listOf(
            "income tax" to 1.0, "nsdl" to 0.95, "cbdt" to 1.0, "gst" to 0.9, "challan" to 0.95,
            "rto" to 0.95, "property tax" to 1.0, "municipal" to 0.9, "passport" to 0.95,
            "parivahan" to 0.95, "vahan" to 0.95, "govt" to 0.85
        ),
        "Cash & ATM" to listOf(
            "atm" to 1.0, "cash withdrawal" to 1.0, "nfs/cash" to 1.0
        ),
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
            "uber" to 0.95, "ola" to 0.95, "rapido" to 0.95, "grab" to 0.95, "irctc" to 0.95,
            "indigo" to 0.95, "air india" to 0.95, "vistara" to 0.95, "makemytrip" to 0.95,
            "goibibo" to 0.95, "cleartrip" to 0.95, "redbus" to 0.95, "fastag" to 0.95,
            "petrol" to 0.95, "fuel" to 0.95, "hpcl" to 0.95, "bpcl" to 0.95, "iocl" to 0.95,
            "indian oil" to 0.95, "bharat petroleum" to 0.95, "shell" to 0.9, "metro" to 0.85,
            "hotel" to 0.85, "airbnb" to 0.95, "oyo" to 0.9, "vietjet" to 0.95
        ),
        "Bills & Utilities" to listOf(
            "airtel" to 0.95, "jio" to 0.9, "vodafone" to 0.9, "vi " to 0.8,
            "bescom" to 0.95, "electricity" to 0.95, "power" to 0.8, "broadband" to 0.95,
            "act fibernet" to 0.95, "tata play" to 0.95, "gas" to 0.85, "water" to 0.8,
            "recharge" to 0.9, "billdesk" to 0.85, "bbps" to 0.9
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
            PaymentRail.ATM -> "Cash & ATM" to 0.92
            else -> "Other" to 0.55
        }
    }
}
