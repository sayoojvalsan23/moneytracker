package com.moneytracker.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build
import com.google.firebase.Firebase
import com.google.firebase.firestore.firestore
import com.google.firebase.firestore.firestoreSettings
import com.google.firebase.firestore.persistentCacheSettings

class MoneyTrackerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        configureFirestore()
        createNotificationChannel()
    }

    private fun configureFirestore() {
        runCatching {
            val db = Firebase.firestore
            db.firestoreSettings = firestoreSettings {
                setLocalCacheSettings(persistentCacheSettings {})
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                ALERTS_CHANNEL_ID,
                "Spend Alerts & Insights",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Real-time transaction alerts and multi-agent spend insights"
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    companion object {
        const val ALERTS_CHANNEL_ID = "money_tracker_alerts"
    }
}
