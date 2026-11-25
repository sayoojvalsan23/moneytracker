package com.moneytracker.app.data

import android.util.Log
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.firestore
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

enum class SyncState { CONNECTING, CLOUD_SYNCED, LOCAL_ONLY }

class FirestoreRepository {

    private val auth = Firebase.auth
    private val db = Firebase.firestore

    private val _syncState = MutableStateFlow(SyncState.CONNECTING)
    val syncState: StateFlow<SyncState> = _syncState.asStateFlow()

    private val _syncMessage = MutableStateFlow("Connecting to Firebase...")
    val syncMessage: StateFlow<String> = _syncMessage.asStateFlow()

    // Local fallback flows in case Anonymous Auth is not yet enabled in Firebase Console
    private val localTransactions = MutableStateFlow<List<Transaction>>(emptyList())
    private val localDeltas = MutableStateFlow<List<SpendDelta>>(emptyList())
    private val localInsights = MutableStateFlow<List<AgentInsight>>(emptyList())

    suspend fun ensureSignedIn(): String? {
        val current = auth.currentUser
        if (current != null) {
            _syncState.value = SyncState.CLOUD_SYNCED
            _syncMessage.value = "Synced to Firestore (${current.uid.take(6)})"
            return current.uid
        }
        return try {
            val result = auth.signInAnonymously().await()
            val uid = result.user?.uid
            if (uid != null) {
                _syncState.value = SyncState.CLOUD_SYNCED
                _syncMessage.value = "Synced to Firestore (${uid.take(6)})"
            }
            uid
        } catch (e: Exception) {
            Log.w(TAG, "Anonymous auth failed, using local mode: ${e.message}")
            _syncState.value = SyncState.LOCAL_ONLY
            _syncMessage.value = "Local Mode — enable Anonymous Auth in Firebase Console for cloud sync"
            null
        }
    }

    fun observeTransactions(uid: String?): Flow<List<Transaction>> {
        if (uid == null) return localTransactions
        return callbackFlow {
            val listener = db.collection("users")
                .document(uid)
                .collection("transactions")
                .orderBy("timestamp", Query.Direction.DESCENDING)
                .addSnapshotListener { snapshot, error ->
                    if (error != null) {
                        Log.w(TAG, "Transactions listener error: ${error.message}")
                        _syncState.value = SyncState.LOCAL_ONLY
                        _syncMessage.value = "Firestore sync paused: ${error.message?.take(60)}"
                        trySend(localTransactions.value)
                        return@addSnapshotListener
                    }
                    val list = snapshot?.documents?.mapNotNull { doc ->
                        doc.data?.let { Transaction.fromFirestoreMap(it) }
                    }.orEmpty()
                    localTransactions.value = list
                    _syncState.value = SyncState.CLOUD_SYNCED
                    trySend(list)
                }
            awaitClose { listener.remove() }
        }
    }

    fun observeDeltas(uid: String?): Flow<List<SpendDelta>> {
        if (uid == null) return localDeltas
        return callbackFlow {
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
                    val list = snapshot?.documents?.mapNotNull { doc ->
                        doc.data?.let { SpendDelta.fromFirestoreMap(it) }
                    }.orEmpty()
                    localDeltas.value = list
                    trySend(list)
                }
            awaitClose { listener.remove() }
        }
    }

    fun observeInsights(uid: String?): Flow<List<AgentInsight>> {
        if (uid == null) return localInsights
        return callbackFlow {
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
                    val list = snapshot?.documents?.mapNotNull { doc ->
                        doc.data?.let { AgentInsight.fromFirestoreMap(it) }
                    }.orEmpty()
                    localInsights.value = list
                    trySend(list)
                }
            awaitClose { listener.remove() }
        }
    }

    suspend fun clearAllTransactionsAndDeltas(uid: String?) {
        localTransactions.value = emptyList()
        localDeltas.value = emptyList()
        if (uid == null) return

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

    suspend fun upsertTransactions(uid: String?, items: List<Transaction>): Int {
        if (items.isEmpty()) return 0

        // Always update local state immediately for snappy UX
        val mergedMap = LinkedHashMap<String, Transaction>()
        localTransactions.value.forEach { mergedMap[it.id] = it }
        val existingIds = mergedMap.keys.toSet()
        val newItems = items.filter { it.id !in existingIds }
        items.forEach { mergedMap[it.id] = it }
        localTransactions.value = mergedMap.values.sortedByDescending { it.timestamp }

        if (uid == null) return newItems.size

        // Batch write in chunks of 400 (Firestore batch limit is 500)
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
        return newItems.size
    }

    suspend fun updateTransaction(uid: String?, updated: Transaction) {
        localTransactions.value = localTransactions.value.map {
            if (it.id == updated.id) updated else it
        }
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

    suspend fun deleteTransaction(uid: String?, txId: String) {
        localTransactions.value = localTransactions.value.filterNot { it.id == txId }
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
        val updated = tx.copy(category = newCategory)
        localTransactions.value = localTransactions.value.map {
            if (it.id == tx.id) updated else it
        }
        if (uid != null) {
            runCatching {
                db.collection("users")
                    .document(uid)
                    .collection("transactions")
                    .document(tx.id)
                    .set(updated.toFirestoreMap(), SetOptions.merge())
                    .await()
            }
        }
    }

    suspend fun saveDeltasAndInsights(
        uid: String?,
        deltas: List<SpendDelta>,
        insights: List<AgentInsight>
    ) {
        if (deltas.isNotEmpty()) {
            val map = LinkedHashMap<String, SpendDelta>()
            localDeltas.value.forEach { map[it.id] = it }
            deltas.forEach { map[it.id] = it }
            localDeltas.value = map.values.sortedByDescending { it.timestamp }
        }
        if (insights.isNotEmpty()) {
            val map = LinkedHashMap<String, AgentInsight>()
            localInsights.value.forEach { map[it.id] = it }
            insights.forEach { map[it.id] = it }
            localInsights.value = map.values.sortedByDescending { it.timestamp }
        }

        if (uid == null) return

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

    suspend fun markDeltaResolved(uid: String?, delta: SpendDelta) {
        val updated = delta.copy(resolved = true)
        localDeltas.value = localDeltas.value.map { if (it.id == delta.id) updated else it }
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
