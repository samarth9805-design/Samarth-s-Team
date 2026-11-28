package com.example.receiver

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.data.model.UserRole
import com.example.data.repository.UserPreferencesRepository
import com.example.location.LocationHelper
import com.example.schedule.JourneyAlarmScheduler
import com.example.service.ParentListenerService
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
            action != AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        ) {
            return
        }

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val prefs = UserPreferencesRepository(appContext).preferences.first()
                if (prefs.role == UserRole.CHILD && prefs.schedule.enabled) {
                    JourneyAlarmScheduler.syncAlarmsAndCurrentWindow(
                        context = appContext,
                        schedule = prefs.schedule,
                        hasLocationPermission = LocationHelper.hasForegroundLocationPermission(appContext),
                        completedJourneyId = prefs.completedJourneyId,
                    )
                } else if (
                    prefs.role == UserRole.PARENT &&
                    prefs.parentListeningEnabled &&
                    !prefs.activePairCode.isNullOrBlank()
                ) {
                    ParentListenerService.start(appContext, prefs.activePairCode)
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
