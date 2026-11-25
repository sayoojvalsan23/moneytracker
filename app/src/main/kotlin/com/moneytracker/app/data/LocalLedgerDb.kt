package com.moneytracker.app.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Persistent On-Device SQLite Database (`money_tracker_local.db`).
 *
 * Guarantees all parsed transactions, deltas, and multi-agent insights survive
 * app restarts, phone reboots, and offline/local-only mode instantly.
 */
class LocalLedgerDb(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS transactions (
                id TEXT PRIMARY KEY,
                amount REAL NOT NULL,
                currency TEXT NOT NULL,
                type TEXT NOT NULL,
                merchant TEXT NOT NULL,
                rawMerchant TEXT NOT NULL,
                category TEXT NOT NULL,
                bank TEXT NOT NULL,
                accountLast4 TEXT NOT NULL,
                paymentRail TEXT NOT NULL,
                balanceAfter REAL,
                timestamp INTEGER NOT NULL,
                sender TEXT NOT NULL,
                rawSms TEXT NOT NULL,
                parserSource TEXT NOT NULL,
                confidence REAL NOT NULL,
                createdAt INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tx_ts ON transactions(timestamp DESC)")

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS deltas (
                id TEXT PRIMARY KEY,
                txId TEXT NOT NULL,
                kind TEXT NOT NULL,
                severity TEXT NOT NULL,
                title TEXT NOT NULL,
                summary TEXT NOT NULL,
                amount REAL NOT NULL,
                category TEXT NOT NULL,
                merchant TEXT NOT NULL,
                timestamp INTEGER NOT NULL,
                resolved INTEGER NOT NULL
            )
            """.trimIndent()
        )

        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS insights (
                id TEXT PRIMARY KEY,
                deltaId TEXT,
                title TEXT NOT NULL,
                analystFinding TEXT NOT NULL,
                auditorFinding TEXT NOT NULL,
                advisorAction TEXT NOT NULL,
                severity TEXT NOT NULL,
                timestamp INTEGER NOT NULL,
                read INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Future migrations go here
    }

    fun getAllTransactions(): List<Transaction> {
        val list = mutableListOf<Transaction>()
        readableDatabase.rawQuery("SELECT * FROM transactions ORDER BY timestamp DESC", null).use { c ->
            val idIdx = c.getColumnIndexOrThrow("id")
            val amtIdx = c.getColumnIndexOrThrow("amount")
            val curIdx = c.getColumnIndexOrThrow("currency")
            val typIdx = c.getColumnIndexOrThrow("type")
            val merIdx = c.getColumnIndexOrThrow("merchant")
            val rmeIdx = c.getColumnIndexOrThrow("rawMerchant")
            val catIdx = c.getColumnIndexOrThrow("category")
            val bnkIdx = c.getColumnIndexOrThrow("bank")
            val accIdx = c.getColumnIndexOrThrow("accountLast4")
            val raiIdx = c.getColumnIndexOrThrow("paymentRail")
            val balIdx = c.getColumnIndexOrThrow("balanceAfter")
            val tmsIdx = c.getColumnIndexOrThrow("timestamp")
            val sndIdx = c.getColumnIndexOrThrow("sender")
            val rawIdx = c.getColumnIndexOrThrow("rawSms")
            val srcIdx = c.getColumnIndexOrThrow("parserSource")
            val cnfIdx = c.getColumnIndexOrThrow("confidence")
            val creIdx = c.getColumnIndexOrThrow("createdAt")
            while (c.moveToNext()) {
                list.add(
                    Transaction(
                        id = c.getString(idIdx),
                        amount = c.getDouble(amtIdx),
                        currency = c.getString(curIdx),
                        type = runCatching { TransactionType.valueOf(c.getString(typIdx)) }.getOrDefault(TransactionType.DEBIT),
                        merchant = c.getString(merIdx),
                        rawMerchant = c.getString(rmeIdx),
                        category = c.getString(catIdx),
                        bank = c.getString(bnkIdx),
                        accountLast4 = c.getString(accIdx),
                        paymentRail = runCatching { PaymentRail.valueOf(c.getString(raiIdx)) }.getOrDefault(PaymentRail.OTHER),
                        balanceAfter = if (c.isNull(balIdx)) null else c.getDouble(balIdx),
                        timestamp = c.getLong(tmsIdx),
                        sender = c.getString(sndIdx),
                        rawSms = c.getString(rawIdx),
                        parserSource = runCatching { ParserSource.valueOf(c.getString(srcIdx)) }.getOrDefault(ParserSource.LOCAL_RULES),
                        confidence = c.getDouble(cnfIdx),
                        createdAt = c.getLong(creIdx)
                    )
                )
            }
        }
        return list
    }

    fun upsertTransactions(items: List<Transaction>) {
        if (items.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            items.forEach { tx ->
                val cv = ContentValues().apply {
                    put("id", tx.id)
                    put("amount", tx.amount)
                    put("currency", tx.currency)
                    put("type", tx.type.name)
                    put("merchant", tx.merchant)
                    put("rawMerchant", tx.rawMerchant)
                    put("category", tx.category)
                    put("bank", tx.bank)
                    put("accountLast4", tx.accountLast4)
                    put("paymentRail", tx.paymentRail.name)
                    if (tx.balanceAfter != null) put("balanceAfter", tx.balanceAfter) else putNull("balanceAfter")
                    put("timestamp", tx.timestamp)
                    put("sender", tx.sender)
                    put("rawSms", tx.rawSms)
                    put("parserSource", tx.parserSource.name)
                    put("confidence", tx.confidence)
                    put("createdAt", tx.createdAt)
                }
                db.insertWithOnConflict("transactions", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun deleteTransaction(txId: String) {
        writableDatabase.delete("transactions", "id = ?", arrayOf(txId))
    }

    fun clearTransactionsAndDeltas() {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("transactions", null, null)
            db.delete("deltas", null, null)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getAllDeltas(): List<SpendDelta> {
        val list = mutableListOf<SpendDelta>()
        readableDatabase.rawQuery("SELECT * FROM deltas ORDER BY timestamp DESC LIMIT 50", null).use { c ->
            while (c.moveToNext()) {
                list.add(
                    SpendDelta(
                        id = c.getString(c.getColumnIndexOrThrow("id")),
                        txId = c.getString(c.getColumnIndexOrThrow("txId")),
                        kind = runCatching { DeltaKind.valueOf(c.getString(c.getColumnIndexOrThrow("kind"))) }
                            .getOrDefault(DeltaKind.LARGE_SPEND),
                        severity = runCatching { DeltaSeverity.valueOf(c.getString(c.getColumnIndexOrThrow("severity"))) }
                            .getOrDefault(DeltaSeverity.MEDIUM),
                        title = c.getString(c.getColumnIndexOrThrow("title")),
                        summary = c.getString(c.getColumnIndexOrThrow("summary")),
                        amount = c.getDouble(c.getColumnIndexOrThrow("amount")),
                        category = c.getString(c.getColumnIndexOrThrow("category")),
                        merchant = c.getString(c.getColumnIndexOrThrow("merchant")),
                        timestamp = c.getLong(c.getColumnIndexOrThrow("timestamp")),
                        resolved = c.getInt(c.getColumnIndexOrThrow("resolved")) != 0
                    )
                )
            }
        }
        return list
    }

    fun upsertDeltas(items: List<SpendDelta>) {
        if (items.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            items.forEach { d ->
                val cv = ContentValues().apply {
                    put("id", d.id)
                    put("txId", d.txId)
                    put("kind", d.kind.name)
                    put("severity", d.severity.name)
                    put("title", d.title)
                    put("summary", d.summary)
                    put("amount", d.amount)
                    put("category", d.category)
                    put("merchant", d.merchant)
                    put("timestamp", d.timestamp)
                    put("resolved", if (d.resolved) 1 else 0)
                }
                db.insertWithOnConflict("deltas", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getAllInsights(): List<AgentInsight> {
        val list = mutableListOf<AgentInsight>()
        readableDatabase.rawQuery("SELECT * FROM insights ORDER BY timestamp DESC LIMIT 30", null).use { c ->
            while (c.moveToNext()) {
                val deltaIdx = c.getColumnIndexOrThrow("deltaId")
                list.add(
                    AgentInsight(
                        id = c.getString(c.getColumnIndexOrThrow("id")),
                        deltaId = if (c.isNull(deltaIdx)) null else c.getString(deltaIdx),
                        title = c.getString(c.getColumnIndexOrThrow("title")),
                        analystFinding = c.getString(c.getColumnIndexOrThrow("analystFinding")),
                        auditorFinding = c.getString(c.getColumnIndexOrThrow("auditorFinding")),
                        advisorAction = c.getString(c.getColumnIndexOrThrow("advisorAction")),
                        severity = runCatching { DeltaSeverity.valueOf(c.getString(c.getColumnIndexOrThrow("severity"))) }
                            .getOrDefault(DeltaSeverity.LOW),
                        timestamp = c.getLong(c.getColumnIndexOrThrow("timestamp")),
                        read = c.getInt(c.getColumnIndexOrThrow("read")) != 0
                    )
                )
            }
        }
        return list
    }

    fun upsertInsights(items: List<AgentInsight>) {
        if (items.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            items.forEach { i ->
                val cv = ContentValues().apply {
                    put("id", i.id)
                    if (i.deltaId != null) put("deltaId", i.deltaId) else putNull("deltaId")
                    put("title", i.title)
                    put("analystFinding", i.analystFinding)
                    put("auditorFinding", i.auditorFinding)
                    put("advisorAction", i.advisorAction)
                    put("severity", i.severity.name)
                    put("timestamp", i.timestamp)
                    put("read", if (i.read) 1 else 0)
                }
                db.insertWithOnConflict("insights", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    companion object {
        private const val DB_NAME = "money_tracker_local.db"
        private const val DB_VERSION = 1
    }
}
