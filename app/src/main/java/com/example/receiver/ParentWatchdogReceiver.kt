package com.example.receiver

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.data.model.UserRole
import com.example.data.repository.JourneyRepository
import com.example.data.repository.UserPreferencesRepository
import com.example.schedule.JourneyAlarmScheduler
import com.example.service.IncomingCallController
import com.example.service.ParentListenerService
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class ParentWatchdogReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val appContext = context.applicationContext
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            var shouldKeepWatching = false
            try {
                val prefsRepo = UserPreferencesRepository(appContext)
                val prefs = prefsRepo.preferences.first()
                val pairCode = prefs.activePairCode
                val currentUid = Firebase.auth.currentUser?.uid
                val actsAsParent = prefs.role == UserRole.PARENT ||
                    (!currentUid.isNullOrBlank() && prefs.parentUserId == currentUid)
                if (!actsAsParent || !prefs.parentListeningEnabled || pairCode.isNullOrBlank()) {
                    cancel(appContext)
                    return@launch
                }
                shouldKeepWatching = true
                com.example.schedule.ReachCallWatchdogJobService.ensureScheduled(appContext)

                // 1. Check whether ParentListenerService is genuinely in foreground right now
                val wasAlreadyInForeground = ParentListenerService.isInForeground
                if (!wasAlreadyInForeground) {
                    try {
                        ParentListenerService.start(appContext, pairCode)
                    } catch (e: Exception) {
                        Log.d(TAG, "Background ParentListenerService restart deferred: ${e.message}")
                    }
                }

                // 2. Directly check Firestore for any unhandled arrival events within safe goAsync() timeout
                val unhandled = withTimeoutOrNull(FIRESTORE_FETCH_TIMEOUT_MILLIS) {
                    val journeyRepo = JourneyRepository(appContext)
                    journeyRepo.flushPendingHandledEvents(appContext, prefsRepo)
                    journeyRepo.fetchUnhandledParentEventsOnce(pairCode)
                }.orEmpty()

                if (unhandled.isNotEmpty()) {
                    val locallyHandled = prefsRepo.preferences.first().locallyHandledEventIds
                    val useSystemSound = !wasAlreadyInForeground
                    unhandled
                        .filter {
                            it.id.isNotBlank() &&
                                it.id !in locallyHandled &&
                                !IncomingCallController.isEventSeenInSession(it.id)
                        }
                        .forEach { event ->
                            IncomingCallController.triggerIncomingCallFromBackground(
                                context = appContext,
                                pairCode = pairCode,
                                event = event,
                                useSystemNotificationSound = useSystemSound,
                            )
                        }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Error in parent watchdog cycle", e)
            } finally {
                if (shouldKeepWatching) {
                    val interval = if (JourneyAlarmScheduler.canScheduleExactAlarms(appContext)) {
                        EXACT_WATCHDOG_INTERVAL_MILLIS
                    } else {
                        INEXACT_WATCHDOG_INTERVAL_MILLIS
                    }
                    scheduleNext(appContext, interval)
                }
                pendingResult.finish()
            }
        }
    }

    companion object {
        private const val TAG = "ParentWatchdogRcv"
        private const val ACTION_WATCHDOG = "com.example.action.PARENT_WATCHDOG"
        private const val REQUEST_CODE = 7209
        private const val RESTART_DELAY_MILLIS = 1_500L
        private const val EXACT_WATCHDOG_INTERVAL_MILLIS = 60_000L
        private const val INEXACT_WATCHDOG_INTERVAL_MILLIS = 120_000L
        private const val FIRESTORE_FETCH_TIMEOUT_MILLIS = 7_000L

        fun scheduleImmediateRestart(context: Context) {
            scheduleNext(context, RESTART_DELAY_MILLIS)
        }

        fun scheduleNext(context: Context, delayMillis: Long = EXACT_WATCHDOG_INTERVAL_MILLIS) {
            val appContext = context.applicationContext
            val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val triggerAt = System.currentTimeMillis() + delayMillis
            val pendingIntent = buildPendingIntent(appContext, createIfMissing = true) ?: return
            try {
                if (JourneyAlarmScheduler.canScheduleExactAlarms(appContext)) {
                    alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
                } else {
                    alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
                }
            } catch (e: SecurityException) {
                runCatching {
                    alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pendingIntent)
                }
            }
        }

        fun cancel(context: Context) {
            val appContext = context.applicationContext
            val alarmManager = appContext.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val pendingIntent = buildPendingIntent(appContext, createIfMissing = false) ?: return
            alarmManager.cancel(pendingIntent)
            pendingIntent.cancel()
        }

        private fun buildPendingIntent(context: Context, createIfMissing: Boolean): PendingIntent? {
            val intent = Intent(context, ParentWatchdogReceiver::class.java).apply {
                action = ACTION_WATCHDOG
            }
            val flags = if (createIfMissing) {
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            } else {
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            }
            return PendingIntent.getBroadcast(context, REQUEST_CODE, intent, flags)
        }
    }
}
