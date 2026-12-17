package com.example.receiver

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.data.model.UserRole
import com.example.data.repository.UserPreferencesRepository
import com.example.location.LocationHelper
import com.example.schedule.JourneyAlarmScheduler
import com.example.service.NotificationHelper
import com.example.service.ParentListenerService
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class BootRescheduleReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED &&
            action != Intent.ACTION_TIME_CHANGED &&
            action != Intent.ACTION_TIMEZONE_CHANGED &&
            action != AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        ) {
            return
        }

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                com.example.schedule.ReachCallWatchdogJobService.ensureScheduled(appContext)
                val prefs = UserPreferencesRepository(appContext).preferences.first()
                if (prefs.role == UserRole.CHILD && prefs.schedule.enabled) {
                    try {
                        JourneyAlarmScheduler.syncAlarmsAndCurrentWindow(
                            context = appContext,
                            schedule = prefs.schedule,
                            hasLocationPermission = LocationHelper.hasForegroundLocationPermission(appContext),
                            completedJourneyId = prefs.completedJourneyId,
                        )
                    } catch (e: IllegalStateException) {
                        Log.w(TAG, "Foreground tracking service blocked on boot; future alarms scheduled.", e)
                    }
                }
                val currentUid = Firebase.auth.currentUser?.uid
                val actsAsParent = prefs.role == UserRole.PARENT ||
                    (!currentUid.isNullOrBlank() && prefs.parentUserId == currentUid)
                if (
                    actsAsParent &&
                    prefs.parentListeningEnabled &&
                    !prefs.activePairCode.isNullOrBlank()
                ) {
                    ParentWatchdogReceiver.scheduleNext(appContext)
                    try {
                        ParentListenerService.start(appContext, prefs.activePairCode)
                    } catch (e: Exception) {
                        Log.w(TAG, "Unable to start ParentListenerService in background; posting resume notice.", e)
                        NotificationHelper.postResumeListeningNotification(appContext)
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private companion object {
        const val TAG = "BootRescheduleReceiver"
    }
}
