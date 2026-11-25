package com.moneytracker.app.data

import android.content.Context
import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.firestore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext

enum class SyncState { CONNECTING, CLOUD_SYNCED, LOCAL_ONLY }

/**
 * Offline-First Repository:
 *  - Persistent Local SQLite (`LocalLedgerDb`) is ALWAYS the instant source of truth (survives restarts/reboots).
 *  - Cloud Firestore automatically syncs in the background whenever Firebase Auth is connected.
 */
class FirestoreRepository(context: Context) {

    private val localDb = LocalLedgerDb(context.applicationContext)
    private val auth = Firebase.auth
    private val db = Firebase.firestore

    private val _syncState = MutableStateFlow(SyncState.CONNECTING)
    val syncState: StateFlow<SyncState> = _syncState.asStateFlow()

    private val _syncMessage = MutableStateFlow("Loaded from local SQLite • connecting to Firestore...")
    val syncMessage: StateFlow<String> = _syncMessage.asStateFlow()

    // Loaded asynchronously on Dispatchers.IO via preloadLocalDb() to prevent Main Thread disk I/O jank
    private val localTransactions = MutableStateFlow<List<Transaction>>(emptyList())
    private val localDeltas = MutableStateFlow<List<SpendDelta>>(emptyList())
    private val localInsights = MutableStateFlow<List<AgentInsight>>(emptyList())

    suspend fun preloadLocalDb() = withContext(Dispatchers.IO) {
        val txs = localDb.getAllTransactions()
        val deltas = localDb.getAllDeltas()
        val insights = localDb.getAllInsights()
        localTransactions.value = txs
        localDeltas.value = deltas
        localInsights.value = insights
        if (_syncState.value != SyncState.CLOUD_SYNCED) {
            _syncMessage.value = "Local SQLite (${txs.size} txns)"
        }
    }

    suspend fun ensureSignedIn(): String? {
        val current = auth.currentUser
        if (current != null) {
            _syncState.value = SyncState.CLOUD_SYNCED
            _syncMessage.value = "Local SQLite + Cloud Firestore (${current.uid.take(6)})"
            return current.uid
        }
        return try {
            val result = auth.signInAnonymously().await()
            val uid = result.user?.uid
            if (uid != null) {
                _syncState.value = SyncState.CLOUD_SYNCED
                _syncMessage.value = "Local SQLite + Cloud Firestore (${uid.take(6)})"
            }
            uid
        } catch (e: Exception) {
            Log.w(TAG, "Anonymous auth failed, using persistent local SQLite: ${e.message}")
            _syncState.value = SyncState.LOCAL_ONLY
            _syncMessage.value = "Local SQLite Saved (${localTransactions.value.size} txns) • Enable Anonymous Auth for cloud sync"
            null
        }
    }

    fun observeTransactions(uid: String?): Flow<List<Transaction>> {
        if (uid == null) return localTransactions
        return callbackFlow {
            // Emit local SQLite immediately before waiting for network
            trySend(localTransactions.value)
            val listener = db.collection("users")
                .document(uid)
                .collection("transactions")
                .orderBy("timestamp", Query.Direction.DESCENDING)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        Log.w(TAG, "Transactions listener error: ${error.message}")
                        _syncState.value = SyncState.LOCAL_ONLY
                        _syncMessage.value = "Local SQLite Saved • Cloud sync paused"
                        trySend(localTransactions.value)
                        return@addSnapshotListener
                    }
                    val cloudList = snapshot?.documents?.mapNotNull { doc ->
                        doc.data?.let { Transaction.fromFirestoreMap(it) }
                    }.orEmpty()
                    if (cloudList.isNotEmpty()) {
                        launch(Dispatchers.IO) {
                            localDb.upsertTransactions(cloudList)
                            localTransactions.value = localDb.getAllTransactions()
                        }
                    }
                    _syncState.value = SyncState.CLOUD_SYNCED
                    trySend(localTransactions.value)
                }
            awaitClose { listener.remove() }
        }
    }

    fun observeDeltas(uid: String?): Flow<List<SpendDelta>> {
        if (uid == null) return localDeltas
        return callbackFlow {
            trySend(localDeltas.value)
            val listener = db.collection("users")
                .document(uid)
                .collection("deltas")
                .orderBy("timestamp", Query.Direction.DESCENDING)
                .limit(50)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        trySend(localDeltas.value)
                        return@addSnapshotListener
                    }
                    val cloudList = snapshot?.documents?.mapNotNull { doc ->
                        doc.data?.let { SpendDelta.fromFirestoreMap(it) }
                    }.orEmpty()
                    if (cloudList.isNotEmpty()) {
                        localDb.upsertDeltas(cloudList)
                        localDeltas.value = localDb.getAllDeltas()
                    }
                    trySend(localDeltas.value)
                }
            awaitClose { listener.remove() }
        }
    }

    fun observeInsights(uid: String?): Flow<List<AgentInsight>> {
        if (uid == null) return localInsights
        return callbackFlow {
            trySend(localInsights.value)
            val listener = db.collection("users")
                .document(uid)
                .collection("insights")
                .orderBy("timestamp", Query.Direction.DESCENDING)
                .limit(30)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        trySend(localInsights.value)
                        return@addSnapshotListener
                    }
                    val cloudList = snapshot?.documents?.mapNotNull { doc ->
                        doc.data?.let { AgentInsight.fromFirestoreMap(it) }
                    }.orEmpty()
                    if (cloudList.isNotEmpty()) {
                        localDb.upsertInsights(cloudList)
                        localInsights.value = localDb.getAllInsights()
                    }
                    trySend(localInsights.value)
                }
            awaitClose { listener.remove() }
        }
    }

    suspend fun clearAllTransactionsAndDeltas(uid: String?) = withContext(Dispatchers.IO) {
        localDb.clearTransactionsAndDeltas()
        localTransactions.value = emptyList()
        localDeltas.value = emptyList()
        if (uid == null) return@withContext

        val userDoc = db.collection("users").document(uid)
        runCatching {
            val oldTxs = userDoc.collection("transactions").get().await()
            oldTxs.documents.chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { batch.delete(it.reference) }
                batch.commit().await()
            }
            val oldDeltas = userDoc.collection("deltas").get().await()
            oldDeltas.documents.chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { batch.delete(it.reference) }
                batch.commit().await()
            }
        }.onFailure {
            Log.w(TAG, "Clear old records failed: ${it.message}")
        }
    }

    suspend fun upsertTransactions(uid: String?, items: List<Transaction>): Int = withContext(Dispatchers.IO) {
        if (items.isEmpty()) return@withContext 0

        val existingIds = localTransactions.value.map { it.id }.toSet()
        val newItems = items.filter { it.id !in existingIds }

        // 1. Persist to local SQLite FIRST (always survives restarts!)
        localDb.upsertTransactions(items)
        localTransactions.value = localDb.getAllTransactions()
        if (_syncState.value == SyncState.LOCAL_ONLY) {
            _syncMessage.value = "Local SQLite Saved (${localTransactions.value.size} txns)"
        }

        if (uid == null) return@withContext newItems.size

        // 2. Sync to Cloud Firestore in chunks of 400
        val col = db.collection("users").document(uid).collection("transactions")
        val toWrite = if (newItems.isNotEmpty()) newItems else items
        toWrite.chunked(400).forEach { chunk ->
            try {
                val batch = db.batch()
                chunk.forEach { tx ->
                    batch.set(col.document(tx.id), tx.toFirestoreMap(), SetOptions.merge())
                }
                batch.commit().await()
            } catch (e: Exception) {
                Log.w(TAG, "Batch write failed: ${e.message}")
            }
        }
        newItems.size
    }

    suspend fun updateTransaction(uid: String?, updated: Transaction) = withContext(Dispatchers.IO) {
        localDb.upsertTransactions(listOf(updated))
        localTransactions.value = localDb.getAllTransactions()
        if (uid != null) {
            runCatching {
                db.collection("users")
                    .document(uid)
                    .collection("transactions")
                    .document(updated.id)
                    .set(updated.toFirestoreMap(), SetOptions.merge())
                    .await()
            }
        }
    }

    suspend fun deleteTransaction(uid: String?, txId: String) = withContext(Dispatchers.IO) {
        localDb.deleteTransaction(txId)
        localTransactions.value = localDb.getAllTransactions()
        if (uid != null) {
            runCatching {
                db.collection("users")
                    .document(uid)
                    .collection("transactions")
                    .document(txId)
                    .delete()
                    .await()
            }
        }
    }

    suspend fun updateTransactionCategory(uid: String?, tx: Transaction, newCategory: String) {
        updateTransaction(uid, tx.copy(category = newCategory))
    }

    suspend fun saveDeltasAndInsights(
        uid: String?,
        deltas: List<SpendDelta>,
        insights: List<AgentInsight>
    ) = withContext(Dispatchers.IO) {
        if (deltas.isNotEmpty()) {
            localDb.upsertDeltas(deltas)
            localDeltas.value = localDb.getAllDeltas()
        }
        if (insights.isNotEmpty()) {
            localDb.upsertInsights(insights)
            localInsights.value = localDb.getAllInsights()
        }

        if (uid == null) return@withContext

        val userDoc = db.collection("users").document(uid)
        runCatching {
            val batch = db.batch()
            deltas.take(150).forEach { delta ->
                batch.set(userDoc.collection("deltas").document(delta.id), delta.toFirestoreMap(), SetOptions.merge())
            }
            insights.take(50).forEach { insight ->
                batch.set(userDoc.collection("insights").document(insight.id), insight.toFirestoreMap(), SetOptions.merge())
            }
            batch.commit().await()
        }.onFailure {
            Log.w(TAG, "Saving deltas/insights failed: ${it.message}")
        }
    }

    suspend fun markDeltaResolved(uid: String?, delta: SpendDelta) = withContext(Dispatchers.IO) {
        val updated = delta.copy(resolved = true)
        localDb.upsertDeltas(listOf(updated))
        localDeltas.value = localDb.getAllDeltas()
        if (uid != null) {
            runCatching {
                db.collection("users").document(uid).collection("deltas")
                    .document(delta.id)
                    .set(updated.toFirestoreMap(), SetOptions.merge())
                    .await()
            }
        }
    }

    companion object {
        private const val TAG = "FirestoreRepository"
    }
}
