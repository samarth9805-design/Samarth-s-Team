package com.example.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.data.model.UserRole
import com.example.data.repository.UserPreferencesRepository
import com.example.location.LocationHelper
import com.example.schedule.JourneyAlarmScheduler
import com.example.service.JourneyTrackingService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class JourneyAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val appContext = context.applicationContext
        val journeyId = intent.getStringExtra(EXTRA_JOURNEY_ID).orEmpty()
        val endMillis = intent.getLongExtra(EXTRA_END_MILLIS, 0L)

        when (action) {
            ACTION_START_JOURNEY -> {
                if (endMillis in 1L..System.currentTimeMillis()) {
                    Log.i(TAG, "Skipping expired journey start alarm for $journeyId")
                    return
                }
                com.example.schedule.ReachCallWatchdogJobService.ensureScheduled(appContext)
                if (LocationHelper.hasForegroundLocationPermission(appContext)) {
                    Log.i(TAG, "Alarm starting journey $journeyId")
                    val startedFgs = try {
                        ContextCompat.startForegroundService(
                            appContext,
                            JourneyTrackingService.startIntent(appContext, journeyId, endMillis),
                        )
                        true
                    } catch (e: Exception) {
                        Log.w(TAG, "OS blocked background JourneyTrackingService start; running goAsync GPS check & posting notice.", e)
                        com.example.service.NotificationHelper.postStartJourneyNotification(appContext)
                        false
                    }
                    if (!startedFgs) {
                        val pendingResult = goAsync()
                        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                            try {
                                val prefsRepo = UserPreferencesRepository(appContext)
                                val journeyRepo = com.example.data.repository.JourneyRepository(appContext)
                                val resolvedId = journeyId.ifBlank { "j_${System.currentTimeMillis()}" }
                                prefsRepo.setTrackingStarted(resolvedId, endMillis, startedInsideHome = false)
                                val fix = LocationHelper.fetchCurrentCoordinates(appContext).getOrNull()
                                if (fix != null) {
                                    com.example.location.ArrivalProcessor.processLocationOrGeofences(
                                        context = appContext,
                                        latitude = fix.first,
                                        longitude = fix.second,
                                    )
                                }
                                journeyRepo.flushPendingArrivalEvents(appContext, prefsRepo)
                            } finally {
                                pendingResult.finish()
                            }
                        }
                    }
                } else {
                    Log.w(TAG, "Location permission missing at scheduled start.")
                    com.example.service.NotificationHelper.postStartJourneyNotification(appContext)
                }
            }

            ACTION_END_JOURNEY -> {
                Log.i(TAG, "Exact alarm stopping journey $journeyId")
                val pendingResult = goAsync()
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    try {
                        val prefsRepo = UserPreferencesRepository(appContext)
                        if (journeyId.isNotBlank()) {
                            prefsRepo.markJourneyCompleted(journeyId)
                        } else {
                            prefsRepo.clearTrackingState()
                        }
                        JourneyTrackingService.stop(appContext)
                        val prefs = prefsRepo.preferences.first()
                        if (prefs.role == UserRole.CHILD && prefs.schedule.enabled) {
                            val effectiveNow = maxOf(
                                System.currentTimeMillis() + 1_000L,
                                if (endMillis > 0L) endMillis + 60_000L else 0L,
                            )
                            JourneyAlarmScheduler.syncAlarmsAndCurrentWindow(
                                context = appContext,
                                schedule = prefs.schedule,
                                hasLocationPermission = LocationHelper.hasForegroundLocationPermission(appContext),
                                completedJourneyId = journeyId.ifBlank { prefs.completedJourneyId },
                                nowMillis = effectiveNow,
                            )
                        }
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
        }
    }

    companion object {
        private const val TAG = "JourneyAlarmReceiver"
        const val ACTION_START_JOURNEY = "com.example.action.ALARM_START_JOURNEY"
        const val ACTION_END_JOURNEY = "com.example.action.ALARM_END_JOURNEY"
        const val EXTRA_JOURNEY_ID = "extra_journey_id"
        const val EXTRA_END_MILLIS = "extra_end_millis"
    }
}
