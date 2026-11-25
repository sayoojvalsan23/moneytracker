package com.moneytracker.app

import com.moneytracker.app.data.PaymentRail
import com.moneytracker.app.data.TransactionType
import com.moneytracker.app.parser.LocalSmsParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalSmsParserTest {

    @Test
    fun parsesIciciUpiDebitCorrectly() {
        val sms = "ICICI Bank Acct XX482 debited for Rs 640.00 on 25-Nov-26; SWIGGY credited. UPI:432910293847. Avl Bal: Rs 48,920.50"
        val tx = LocalSmsParser.parse("VM-ICICIB", sms, 1_764_000_000_000L)
        assertNotNull(tx)
        assertEquals(640.0, tx!!.amount, 0.01)
        assertEquals(TransactionType.DEBIT, tx.type)
        assertEquals("ICICI", tx.bank)
        assertEquals("482", tx.accountLast4)
        assertEquals("Swiggy", tx.merchant)
        assertEquals("Food & Dining", tx.category)
        assertEquals(PaymentRail.UPI, tx.paymentRail)
        assertEquals(48920.50, tx.balanceAfter!!, 0.01)
    }

    @Test
    fun parsesIciciCreditCardSpendAndIgnoresAvlLimit() {
        val sms = "INR 4,899.00 spent on ICICI Bank Card XX9012 on 23-Nov-26 at AMAZON INDIA. Avl Lmt: INR 8,00,000.00."
        val tx = LocalSmsParser.parse("AX-ICICIB", sms, 1_764_000_000_000L)
        assertNotNull(tx)
        assertEquals(4899.0, tx!!.amount, 0.01)
        assertEquals(TransactionType.DEBIT, tx.type)
        assertEquals("ICICI", tx.bank)
        assertEquals("9012", tx.accountLast4)
        assertEquals("Amazon", tx.merchant)
        assertEquals("Shopping", tx.category)
        assertEquals(PaymentRail.CARD, tx.paymentRail)
    }

    @Test
    fun convertsForeignVndToInrAndNeverReadsAvailLimitAsSpend() {
        val sms = "VND 4,46,000.00 spent on ICICI Bank Card XX9012 on 23-Nov-26 at GRAB VIETNAM. Avl Lmt: INR 8,00,000.00."
        val tx = LocalSmsParser.parse("AX-ICICIB", sms, 1_764_000_000_000L)
        assertNotNull(tx)
        // 446,000 VND * 0.0033 = 1471.80 INR (NOT 8,00,000!)
        assertEquals(1471.80, tx!!.amount, 1.0)
        assertEquals("INR", tx.currency)
        assertTrue(tx.merchant.contains("VND"))
        assertEquals("Travel & Fuel", tx.category)
    }

    @Test
    fun convertsForeignUsdToInrAndIgnoresAvailLimit() {
        val sms = "USD 20.00 spent on ICICI Bank Card XX1234 at OPENAI on 24-Nov-26. Avail Limit: INR 5,00,000.00"
        val tx = LocalSmsParser.parse("AX-ICICIB", sms, 1_764_000_000_000L)
        assertNotNull(tx)
        assertEquals(1690.0, tx!!.amount, 1.0)
        assertEquals("Subscriptions", tx.category)
    }

    @Test
    fun parsesIciciSalaryCredit() {
        val sms = "ICICI Bank Acct XX482 credited with Rs 95,000.00 on 01-Nov-26 Info: NEFT/SALARY. Avl Bal: Rs 1,12,400.00"
        val tx = LocalSmsParser.parse("VM-ICICIB", sms, 1_764_000_000_000L)
        assertNotNull(tx)
        assertEquals(95000.0, tx!!.amount, 0.01)
        assertEquals(TransactionType.CREDIT, tx.type)
        assertEquals("Income", tx.category)
    }

    @Test
    fun ignoresOtpMessages() {
        val sms = "123456 is your OTP for ICICI Bank transaction of Rs 2,500.00. Do not share with anyone."
        val tx = LocalSmsParser.parse("VM-ICICIB", sms, 1_764_000_000_000L)
        assertNull(tx)
    }

    @Test
    fun ignoresPromotionalSaleMessages() {
        val sms = "Flat 20% OFF on purchase of Rs 999! Mega Sale ends tonight. Use code SAVE20 at checkout."
        val tx = LocalSmsParser.parse("AD-MYNTRA", sms, 1_764_000_000_000L)
        assertNull(tx)
    }

    @Test
    fun categorizesHomeLoanAndAutoEmi() {
        val homeSms = "ICICI Bank Acct XX743 debited for Rs 48,500.00 on 05-Nov-26 towards ICICI HOME LOAN EMI."
        val homeTx = LocalSmsParser.parse("VM-ICICIB", homeSms, 1_764_000_000_000L)
        assertNotNull(homeTx)
        assertEquals("Home Loan & Rent", homeTx!!.category)

        val autoSms = "ICICI Bank Acct XX743 debited for Rs 18,200.00 on 10-Nov-26 Info: NACH/HDFC AUTO LOAN EMI."
        val autoTx = LocalSmsParser.parse("VM-ICICIB", autoSms, 1_764_000_000_000L)
        assertNotNull(autoTx)
        assertEquals("Auto & Loan EMI", autoTx!!.category)
    }

    @Test
    fun generatesDeterministicIdForDeduplication() {
        val sms = "ICICI Bank Acct XX482 debited for Rs 380.00 on 21-Nov-26; UBER INDIA credited. UPI:432510293344."
        val tx1 = LocalSmsParser.parse("VM-ICICIB", sms, 1_764_000_000_000L)
        val tx2 = LocalSmsParser.parse("VM-ICICIB", sms, 1_764_000_005_000L)
        assertNotNull(tx1)
        assertEquals(tx1!!.id, tx2!!.id)
    }
}
