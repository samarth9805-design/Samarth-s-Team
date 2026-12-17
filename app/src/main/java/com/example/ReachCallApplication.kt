package com.example

import android.app.Application
import android.util.Log
import com.example.data.model.UserRole
import com.example.data.repository.UserPreferencesRepository
import com.example.location.LocationHelper
import com.example.receiver.ParentWatchdogReceiver
import com.example.schedule.JourneyAlarmScheduler
import com.example.schedule.ReachCallWatchdogJobService
import com.example.service.IncomingCallController
import com.example.service.ParentListenerService
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class ReachCallApplication : Application() {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        val appContext = applicationContext
        IncomingCallController.ensureCallNotificationChannel(appContext)
        ReachCallWatchdogJobService.ensureScheduled(appContext)

        appScope.launch {
            try {
                val prefs = UserPreferencesRepository(appContext).preferences.first()
                if (prefs.role == UserRole.CHILD && prefs.schedule.enabled) {
                    runCatching {
                        JourneyAlarmScheduler.syncAlarmsAndCurrentWindow(
                            context = appContext,
                            schedule = prefs.schedule,
                            hasLocationPermission = LocationHelper.hasForegroundLocationPermission(appContext),
                            completedJourneyId = prefs.completedJourneyId,
                        )
                    }.onFailure { e ->
                        Log.d(TAG, "Deferred child schedule sync on app process start: ${e.message}")
                    }
                }
                val currentUid = Firebase.auth.currentUser?.uid
                val actsAsParent = prefs.role == UserRole.PARENT ||
                    (!currentUid.isNullOrBlank() && prefs.parentUserId == currentUid)
                if (actsAsParent && prefs.parentListeningEnabled && !prefs.activePairCode.isNullOrBlank()) {
                    ParentWatchdogReceiver.scheduleNext(appContext)
                    if (!ParentListenerService.isInForeground) {
                        runCatching { ParentListenerService.start(appContext, prefs.activePairCode) }
                            .onFailure { e ->
                                Log.d(TAG, "Deferred parent listener start on app process start: ${e.message}")
                            }
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed restoring background state in Application.onCreate", e)
            }
        }
    }

    private companion object {
        const val TAG = "ReachCallApp"
    }
}
