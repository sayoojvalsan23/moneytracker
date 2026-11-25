package com.moneytracker.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.moneytracker.app.agent.DeltaAndAgentEngine
import com.moneytracker.app.data.AccountSummary
import com.moneytracker.app.data.AgentInsight
import com.moneytracker.app.data.CategorySummary
import com.moneytracker.app.data.FirestoreRepository
import com.moneytracker.app.data.MerchantSummary
import com.moneytracker.app.data.MonthBucket
import com.moneytracker.app.data.SpendCategories
import com.moneytracker.app.data.SpendDelta
import com.moneytracker.app.data.SyncState
import com.moneytracker.app.data.Transaction
import com.moneytracker.app.data.TransactionType
import com.moneytracker.app.parser.FeedbackLabel
import com.moneytracker.app.parser.LearnedExample
import com.moneytracker.app.parser.LocalLlmBackend
import com.moneytracker.app.parser.LocalSmsParser
import com.moneytracker.app.parser.OnDeviceLlmEngine
import com.moneytracker.app.sms.ScanProgress
import com.moneytracker.app.sms.SmsInboxScanner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.Locale

data class QaMessage(
    val question: String,
    val answer: String
)

data class MoneyTrackerUiState(
    val transactions: List<Transaction> = emptyList(),
    val filteredTransactions: List<Transaction> = emptyList(),
    val deltas: List<SpendDelta> = emptyList(),
    val insights: List<AgentInsight> = emptyList(),
    val totalSpentThisMonth: Double = 0.0,
    val totalIncomeThisMonth: Double = 0.0,
    val excludedCcBillPayments: Double = 0.0,
    val prevMonthSpent: Double = 0.0,
    val momChangePercent: Int? = null,
    val fixedSpent: Double = 0.0,
    val lifestyleSpent: Double = 0.0,
    val investmentsSpent: Double = 0.0,
    val totalSpentAllTime: Double = 0.0,
    val monthlyBuckets: List<MonthBucket> = emptyList(),
    val selectedMonthKey: String? = null, // null = All Time, "2026-10" = Nov 2026
    val selectedMonthLabel: String = "This Month",
    val categorySummaries: List<CategorySummary> = emptyList(),
    val accountSummaries: List<AccountSummary> = emptyList(),
    val topMerchants: List<MerchantSummary> = emptyList(),
    val availableBanks: List<String> = emptyList(),
    val selectedBankFilter: String? = null,
    val selectedTypeFilter: TransactionType? = null,
    val selectedCategoryFilter: String? = null,
    val searchQuery: String = "",
    val scanProgress: ScanProgress = ScanProgress(),
    val syncState: SyncState = SyncState.CONNECTING,
    val syncMessage: String = "Connecting to Firebase...",
    val localLlmBackend: LocalLlmBackend = LocalLlmBackend.RULES_ONLY,
    val localLlmStatus: String = "Checking Gemini Nano...",
    val isCheckingLocalModel: Boolean = true,
    val modelDownloadProgress: Float? = null,
    val learnedExamplesCount: Int = 0,
    val calibrationQueue: List<Transaction> = emptyList(),
    val calibrationTotal: Int = 0,
    val statusBanner: String? = null,
    val qaHistory: List<QaMessage> = emptyList()
)

class MoneyTrackerViewModel(application: Application) : AndroidViewModel(application) {

    private val repository = FirestoreRepository(application.applicationContext)
    private val scanner = SmsInboxScanner(application.applicationContext)
    private val localLlm = OnDeviceLlmEngine(application.applicationContext)

    private val transactionsFlow = MutableStateFlow<List<Transaction>>(emptyList())
    private val deltasFlow = MutableStateFlow<List<SpendDelta>>(emptyList())
    private val insightsFlow = MutableStateFlow<List<AgentInsight>>(emptyList())

    private val scanProgressFlow = MutableStateFlow(ScanProgress())
    private val searchQueryFlow = MutableStateFlow("")
    private val bankFilterFlow = MutableStateFlow<String?>(null)
    private val typeFilterFlow = MutableStateFlow<TransactionType?>(null)
    private val categoryFilterFlow = MutableStateFlow<String?>(null)
    private val statusBannerFlow = MutableStateFlow<String?>(null)
    private val qaHistoryFlow = MutableStateFlow<List<QaMessage>>(emptyList())
    private val calibrationQueueFlow = MutableStateFlow<List<Transaction>>(emptyList())
    private val calibrationTotalFlow = MutableStateFlow(0)
    private val learnedCountFlow = MutableStateFlow(localLlm.feedbackStore.getAll().size)
    private val selectedMonthKeyFlow = MutableStateFlow<String?>(currentMonthKey())

    private var currentUid: String? = null

    val uiState: StateFlow<MoneyTrackerUiState> = combine(
        combine(transactionsFlow, deltasFlow, insightsFlow, scanProgressFlow) { t, d, i, s ->
            Quad(t, d, i, s)
        },
        combine(searchQueryFlow, bankFilterFlow, typeFilterFlow, categoryFilterFlow) { q, b, ty, c ->
            Quad(q, b, ty, c)
        },
        combine(repository.syncState, repository.syncMessage, statusBannerFlow, qaHistoryFlow) { st, msg, banner, qa ->
            Quad(st, msg, banner, qa)
        },
        combine(localLlm.backend, localLlm.statusLabel, calibrationQueueFlow, calibrationTotalFlow) { b, l, q, t ->
            Quad(b, l, q, t)
        },
        combine(learnedCountFlow, selectedMonthKeyFlow, localLlm.downloadProgress, localLlm.isInitializing) { lc, mk, dp, init ->
            Quad(lc, mk, dp, init)
        }
    ) { (transactions, deltas, insights, scan), (query, bankFilter, typeFilter, catFilter), (syncState, syncMsg, banner, qa), (llmBackend, llmLabel, calQueue, calTotal), (learnedCount, selectedMonthKey, dlProgress, isCheckingModel) ->
        val monthFmtShort = java.text.SimpleDateFormat("MMM", Locale.getDefault())
        val monthFmtFull = java.text.SimpleDateFormat("MMM yyyy", Locale.getDefault())

        // Build last 6 months buckets for Mint-style trend chart
        val buckets = (5 downTo 0).map { offset ->
            val cal = Calendar.getInstance().apply {
                set(Calendar.DAY_OF_MONTH, 1)
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
                add(Calendar.MONTH, -offset)
            }
            val start = cal.timeInMillis
            val end = (cal.clone() as Calendar).apply { add(Calendar.MONTH, 1) }.timeInMillis
            val monthTxs = transactions.filter { it.timestamp in start until end }
            MonthBucket(
                year = cal.get(Calendar.YEAR),
                month = cal.get(Calendar.MONTH),
                shortLabel = monthFmtShort.format(cal.time),
                fullLabel = monthFmtFull.format(cal.time),
                totalSpent = monthTxs
                    .filter { it.type == TransactionType.DEBIT && it.category !in SpendCategories.excludedFromSpendTotals }
                    .sumOf { it.amount },
                totalIncome = monthTxs.filter { it.type == TransactionType.CREDIT }.sumOf { it.amount }
            )
        }

        val activeBucketIdx = selectedMonthKey?.let { key -> buckets.indexOfFirst { it.key == key } } ?: -1
        val activeBucket = buckets.getOrNull(activeBucketIdx)
        val prevBucket = if (activeBucketIdx > 0) buckets.getOrNull(activeBucketIdx - 1) else null

        val scopedTransactions = if (activeBucket != null) {
            val cal = Calendar.getInstance().apply {
                set(Calendar.YEAR, activeBucket.year)
                set(Calendar.MONTH, activeBucket.month)
                set(Calendar.DAY_OF_MONTH, 1)
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val start = cal.timeInMillis
            val end = (cal.clone() as Calendar).apply { add(Calendar.MONTH, 1) }.timeInMillis
            transactions.filter { it.timestamp in start until end }
        } else {
            transactions
        }

        val allScopeDebits = scopedTransactions.filter { it.type == TransactionType.DEBIT }
        val excludedCcBills = allScopeDebits
            .filter { it.category in SpendCategories.excludedFromSpendTotals }
            .sumOf { it.amount }
        val debitsScope = allScopeDebits.filter { it.category !in SpendCategories.excludedFromSpendTotals }
        val totalSpentSelected = debitsScope.sumOf { it.amount }
        val totalIncomeSelected = scopedTransactions.filter { it.type == TransactionType.CREDIT }.sumOf { it.amount }
        val totalSpentAll = transactions
            .filter { it.type == TransactionType.DEBIT && it.category !in SpendCategories.excludedFromSpendTotals }
            .sumOf { it.amount }

        val prevSpent = prevBucket?.totalSpent ?: 0.0
        val momPct = if (activeBucket != null && prevSpent > 0.0) {
            (((totalSpentSelected - prevSpent) / prevSpent) * 100.0).toInt()
        } else null

        val fixedSpent = debitsScope.filter { it.category in SpendCategories.fixedCategories }.sumOf { it.amount }
        val investmentsSpent = debitsScope.filter { it.category == "Investments" }.sumOf { it.amount }
        val lifestyleSpent = (totalSpentSelected - fixedSpent - investmentsSpent).coerceAtLeast(0.0)

        val scopeTotal = debitsScope.sumOf { it.amount }.coerceAtLeast(1.0)
        val categories = debitsScope
            .groupBy { it.category }
            .map { (cat, list) ->
                val sum = list.sumOf { it.amount }
                CategorySummary(
                    category = cat,
                    totalAmount = sum,
                    transactionCount = list.size,
                    sharePercent = ((sum / scopeTotal) * 100.0).toFloat()
                )
            }
            .sortedByDescending { it.totalAmount }

        // Only merge blank-last4 into an account if that bank has exactly ONE known account number
        val singleLast4ByBank = transactions
            .filter { it.accountLast4.isNotBlank() }
            .groupBy { it.bank }
            .mapValues { (_, list) ->
                val distinct = list.map { it.accountLast4 }.distinct()
                if (distinct.size == 1) distinct.first() else ""
            }

        // Compute account spend for the selected month while keeping latest balance from full history
        val scopedByAccount = scopedTransactions.groupBy { tx ->
            val resolvedLast4 = tx.accountLast4.ifBlank { singleLast4ByBank[tx.bank].orEmpty() }
            "${tx.bank}|$resolvedLast4"
        }

        val accounts = transactions
            .groupBy { tx ->
                val resolvedLast4 = tx.accountLast4.ifBlank { singleLast4ByBank[tx.bank].orEmpty() }
                "${tx.bank}|$resolvedLast4"
            }
            .map { (key, allList) ->
                val (bank, resolvedLast4) = key.split("|", limit = 2)
                val sortedAll = allList.sortedByDescending { it.timestamp }
                val latestBalTx = sortedAll.firstOrNull { it.balanceAfter != null }
                val monthList = scopedByAccount[key].orEmpty()
                AccountSummary(
                    bank = bank,
                    accountLast4 = resolvedLast4,
                    totalSpent = monthList
                        .filter { it.type == TransactionType.DEBIT && it.category !in SpendCategories.excludedFromSpendTotals }
                        .sumOf { it.amount },
                    totalReceived = monthList.filter { it.type == TransactionType.CREDIT }.sumOf { it.amount },
                    latestBalance = latestBalTx?.balanceAfter,
                    latestBalanceTimestamp = latestBalTx?.timestamp,
                    transactionCount = monthList.size
                )
            }
            .sortedByDescending { it.totalSpent }

        val topMerchants = debitsScope
            .groupBy { it.merchant }
            .map { (merchant, list) ->
                MerchantSummary(
                    merchant = merchant,
                    category = list.first().category,
                    totalAmount = list.sumOf { it.amount },
                    count = list.size
                )
            }
            .sortedByDescending { it.totalAmount }
            .take(6)

        // Ledger respects the active month selection so drilling down from Overview matches exact rupee totals!
        val filtered = scopedTransactions.filter { tx ->
            (bankFilter == null || tx.bank == bankFilter) &&
                (typeFilter == null || tx.type == typeFilter) &&
                (catFilter == null || tx.category == catFilter) &&
                (query.isBlank() ||
                    tx.merchant.contains(query, ignoreCase = true) ||
                    tx.category.contains(query, ignoreCase = true) ||
                    tx.bank.contains(query, ignoreCase = true) ||
                    tx.rawSms.contains(query, ignoreCase = true))
        }

        MoneyTrackerUiState(
            transactions = transactions,
            filteredTransactions = filtered,
            deltas = deltas,
            insights = insights,
            totalSpentThisMonth = totalSpentSelected,
            totalIncomeThisMonth = totalIncomeSelected,
            excludedCcBillPayments = excludedCcBills,
            prevMonthSpent = prevSpent,
            momChangePercent = momPct,
            fixedSpent = fixedSpent,
            lifestyleSpent = lifestyleSpent,
            investmentsSpent = investmentsSpent,
            totalSpentAllTime = totalSpentAll,
            monthlyBuckets = buckets,
            selectedMonthKey = selectedMonthKey,
            selectedMonthLabel = activeBucket?.fullLabel ?: "All Time",
            categorySummaries = categories,
            accountSummaries = accounts,
            topMerchants = topMerchants,
            availableBanks = transactions.map { it.bank }.distinct().sorted(),
            selectedBankFilter = bankFilter,
            selectedTypeFilter = typeFilter,
            selectedCategoryFilter = catFilter,
            searchQuery = query,
            scanProgress = scan,
            syncState = syncState,
            syncMessage = syncMsg,
            localLlmBackend = llmBackend,
            localLlmStatus = llmLabel,
            isCheckingLocalModel = isCheckingModel,
            modelDownloadProgress = dlProgress,
            learnedExamplesCount = learnedCount,
            calibrationQueue = calQueue,
            calibrationTotal = calTotal,
            statusBanner = banner,
            qaHistory = qa
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = MoneyTrackerUiState()
    )

    init {
        viewModelScope.launch {
            // Load persistent local SQLite off the Main Thread immediately for smooth cold start
            repository.preloadLocalDb()
            launch { localLlm.initialize() }
            val uid = repository.ensureSignedIn()
            currentUid = uid
            launch { repository.observeTransactions(uid).collect { transactionsFlow.value = it } }
            launch { repository.observeDeltas(uid).collect { deltasFlow.value = it } }
            launch { repository.observeInsights(uid).collect { insightsFlow.value = it } }
        }
    }

    override fun onCleared() {
        localLlm.close()
        super.onCleared()
    }

    fun scanAllSmsInbox() {
        if (scanProgressFlow.value.isScanning) return
        viewModelScope.launch {
            statusBannerFlow.value = "Running on-device AI scan on all bank SMS..."
            scanProgressFlow.value = ScanProgress(isScanning = true, phaseLabel = "Preparing on-device AI...")
            try {
                // Ensure Gemini Nano / local LLM is initialized before scanning
                if (localLlm.backend.value == LocalLlmBackend.RULES_ONLY) {
                    localLlm.initialize()
                }
                val parsed = scanner.scanAllInbox(llmEngine = localLlm) { progress ->
                    scanProgressFlow.value = progress
                }
                // Replace old records so any previously misparsed Avl Limit entries are wiped cleanly
                repository.clearAllTransactionsAndDeltas(currentUid)
                repository.upsertTransactions(currentUid, parsed)
                val allNow = transactionsFlow.value.ifEmpty { parsed }
                val analysis = DeltaAndAgentEngine.runHolisticAnalysis(allNow)
                repository.saveDeltasAndInsights(currentUid, analysis.deltas, analysis.insights)

                val engineName = when (localLlm.backend.value) {
                    LocalLlmBackend.GEMINI_NANO -> "Gemini Nano"
                    LocalLlmBackend.MEDIAPIPE_GEMMA -> "MediaPipe Gemma"
                    LocalLlmBackend.RULES_ONLY -> "Local Parser"
                }
                statusBannerFlow.value = if (parsed.isEmpty()) {
                    "Scan complete — no bank transactions found."
                } else {
                    "$engineName extracted ${parsed.size} txns (INR converted) & updated Firestore."
                }
            } catch (e: Exception) {
                statusBannerFlow.value = "SMS scan failed: ${e.message}"
            } finally {
                scanProgressFlow.value = scanProgressFlow.value.copy(isScanning = false)
            }
        }
    }

    fun loadSampleIciciData() {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val day = 24L * 60 * 60 * 1000
            val samples = listOf(
                Triple("VM-ICICIB", "ICICI Bank Acct XX482 debited for Rs 640.00 on 25-Nov-26; SWIGGY credited. UPI:432910293847. Avl Bal: Rs 48,920.50", now - 2 * 60 * 60 * 1000),
                Triple("VM-ICICIB", "ICICI Bank Acct XX482 debited for Rs 1,285.00 on 24-Nov-26; BLINKIT credited. UPI:432810293811. Avl Bal: Rs 49,560.50", now - 1 * day),
                Triple("AX-ICICIB", "INR 4,899.00 spent on ICICI Bank Card XX9012 on 23-Nov-26 at AMAZON INDIA. Avl Lmt: INR 1,45,101.00.", now - 2 * day),
                Triple("VM-ICICIB", "ICICI Bank Acct XX482 debited for Rs 649.00 on 22-Nov-26; NETFLIX credited. UPI:432610291122.", now - 3 * day),
                Triple("VM-ICICIB", "ICICI Bank Acct XX482 debited for Rs 649.00 on 22-Oct-26; NETFLIX credited. UPI:429610291100.", now - 33 * day),
                Triple("VM-ICICIB", "ICICI Bank Acct XX482 debited for Rs 380.00 on 21-Nov-26; UBER INDIA credited. UPI:432510293344.", now - 4 * day),
                Triple("VM-ICICIB", "ICICI Bank Acct XX482 debited for Rs 8,500.00 on 20-Nov-26; INDIGO AIRLINES credited. UPI:432410294455.", now - 5 * day),
                Triple("VM-ICICIB", "ICICI Bank Acct XX482 credited with Rs 95,000.00 on 01-Nov-26 Info: NEFT/SALARY. Avl Bal: Rs 1,12,400.00", now - 24 * day)
            )
            val parsed = samples.mapNotNull { (sender, body, ts) -> LocalSmsParser.parse(sender, body, ts) }
            repository.upsertTransactions(currentUid, parsed)
            val analysis = DeltaAndAgentEngine.runHolisticAnalysis(transactionsFlow.value.ifEmpty { parsed })
            repository.saveDeltasAndInsights(currentUid, analysis.deltas, analysis.insights)
            statusBannerFlow.value = "Loaded ${parsed.size} sample ICICI transactions & ran agents."
        }
    }

    fun downloadOnDeviceModel() {
        viewModelScope.launch {
            val ok = localLlm.downloadAndActivateLocalModel()
            statusBannerFlow.value = if (ok) {
                "On-Device AI downloaded & ready! Tap Sync to run it on your SMS."
            } else {
                "Could not download On-Device AI. Check Wi-Fi and try again."
            }
        }
    }

    fun rerunAgentAnalysis() {
        viewModelScope.launch {
            val all = transactionsFlow.value
            val analysis = DeltaAndAgentEngine.runHolisticAnalysis(all)
            repository.saveDeltasAndInsights(currentUid, analysis.deltas, analysis.insights)
            statusBannerFlow.value = "Multi-agent analysis refreshed (${analysis.deltas.size} deltas)."
        }
    }

    fun updateCategory(tx: Transaction, newCategory: String) {
        viewModelScope.launch {
            // 1. Learn Merchant -> Category rule and retroactively update ALL matching transactions!
            localLlm.feedbackStore.record(
                LearnedExample(
                    sender = tx.sender,
                    smsSnippet = tx.rawSms.take(160),
                    label = if (tx.type == TransactionType.CREDIT) FeedbackLabel.CREDIT else FeedbackLabel.DEBIT,
                    merchant = tx.merchant,
                    category = newCategory
                )
            )
            learnedCountFlow.value = localLlm.feedbackStore.getAll().size

            val matching = transactionsFlow.value.filter {
                it.merchant.equals(tx.merchant, ignoreCase = true) && it.category != newCategory
            }
            if (matching.size > 1) {
                repository.upsertTransactions(currentUid, matching.map { it.copy(category = newCategory, confidence = 1.0) })
                statusBannerFlow.value = "Updated ${matching.size} '${tx.merchant}' txns to $newCategory & learned rule!"
            } else {
                repository.updateTransactionCategory(currentUid, tx, newCategory)
                statusBannerFlow.value = "Learned '${tx.merchant}' → $newCategory for future SMS!"
            }
        }
    }

    /**
     * Human-in-the-loop Active Learning: user confirms Debit / Credit or marks SMS as Promo/Ignore.
     * Saved to [FeedbackMemoryStore] and injected into Gemini Nano's few-shot prompt on future runs.
     */
    /**
     * Picks up to 5 representative / low-confidence SMS from the inbox so the user can
     * quickly confirm Debit / Credit / Promo before running the full Gemini Nano scan.
     */
    fun startFiveSmsCalibration() {
        viewModelScope.launch {
            statusBannerFlow.value = "Picking 3 detected + 2 skipped SMS for 2-way calibration..."
            val quickSample = scanner.scanAllInbox(llmEngine = null)
            val detected = quickSample
                .sortedBy { it.confidence }
                .distinctBy { "${it.sender}|${it.bank}|${it.type}" }
                .take(3)
            val skipped = scanner.sampleSkippedBorderlineSms(limit = 2)
            val combined = (detected + skipped).ifEmpty { quickSample.take(5) }
            if (combined.isEmpty()) {
                statusBannerFlow.value = "No SMS found to calibrate."
            } else {
                calibrationQueueFlow.value = combined
                calibrationTotalFlow.value = combined.size
            }
        }
    }

    fun answerCalibration(tx: Transaction, label: FeedbackLabel) {
        viewModelScope.launch {
            localLlm.feedbackStore.record(
                LearnedExample(
                    sender = tx.sender,
                    smsSnippet = tx.rawSms.take(160),
                    label = label,
                    merchant = tx.merchant,
                    category = tx.category
                )
            )
            learnedCountFlow.value = localLlm.feedbackStore.getAll().size
            val remaining = calibrationQueueFlow.value.drop(1)
            calibrationQueueFlow.value = remaining
            if (remaining.isEmpty()) {
                calibrationTotalFlow.value = 0
                statusBannerFlow.value = "Calibration complete! Running full Gemini Nano scan with your examples..."
                scanAllSmsInbox()
            }
        }
    }

    fun skipCalibration() {
        calibrationQueueFlow.value = emptyList()
        calibrationTotalFlow.value = 0
    }

    fun teachModelFeedback(tx: Transaction, label: FeedbackLabel) {
        viewModelScope.launch {
            localLlm.feedbackStore.record(
                LearnedExample(
                    sender = tx.sender,
                    smsSnippet = tx.rawSms.take(160),
                    label = label,
                    merchant = tx.merchant,
                    category = tx.category
                )
            )
            learnedCountFlow.value = localLlm.feedbackStore.getAll().size
            when (label) {
                FeedbackLabel.IGNORE -> {
                    repository.deleteTransaction(currentUid, tx.id)
                    statusBannerFlow.value = "Removed & taught model to ignore similar promo/non-tx SMS."
                }
                FeedbackLabel.DEBIT -> {
                    repository.updateTransaction(currentUid, tx.copy(type = TransactionType.DEBIT, confidence = 1.0))
                    statusBannerFlow.value = "Confirmed DEBIT & saved as few-shot example for Gemini Nano."
                }
                FeedbackLabel.CREDIT -> {
                    repository.updateTransaction(currentUid, tx.copy(type = TransactionType.CREDIT, confidence = 1.0))
                    statusBannerFlow.value = "Confirmed CREDIT & saved as few-shot example for Gemini Nano."
                }
            }
        }
    }

    fun resolveDelta(delta: SpendDelta) {
        viewModelScope.launch {
            repository.markDeltaResolved(currentUid, delta)
        }
    }

    fun askLedger(question: String) {
        val trimmed = question.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            val deterministic = DeltaAndAgentEngine.answerQuestion(trimmed, transactionsFlow.value)
            val llmAnswer = localLlm.answerWithContext(trimmed, deterministic)
            val finalAnswer = llmAnswer ?: deterministic
            qaHistoryFlow.value = listOf(QaMessage(trimmed, finalAnswer)) + qaHistoryFlow.value.take(15)
        }
    }

    fun selectMonth(monthKey: String?) { selectedMonthKeyFlow.value = monthKey }
    fun setSearchQuery(q: String) { searchQueryFlow.value = q }
    fun setBankFilter(bank: String?) { bankFilterFlow.value = if (bankFilterFlow.value == bank) null else bank }
    fun setTypeFilter(type: TransactionType?) { typeFilterFlow.value = if (typeFilterFlow.value == type) null else type }
    fun setCategoryFilter(cat: String?) { categoryFilterFlow.value = if (categoryFilterFlow.value == cat) null else cat }
    fun dismissBanner() { statusBannerFlow.value = null }

    private fun currentMonthKey(): String {
        val cal = Calendar.getInstance()
        return "${cal.get(Calendar.YEAR)}-${cal.get(Calendar.MONTH).toString().padStart(2, '0')}"
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)
}
