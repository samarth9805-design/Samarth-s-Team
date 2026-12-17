package com.example.schedule

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.example.MainActivity
import com.example.data.model.ScheduleConfig
import com.example.receiver.JourneyAlarmReceiver
import com.example.service.JourneyTrackingService
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

data class JourneyWindow(
    val journeyId: String,
    val startMillis: Long,
    val endMillis: Long,
    val isCurrentlyActive: Boolean,
)

object JourneyAlarmScheduler {

    private const val TAG = "JourneyAlarmScheduler"
    private const val REQ_START_ALARM = 4101
    private const val REQ_END_ALARM = 4102
    private const val REQ_RESTART_ALARM = 4103
    private const val REQ_SHOW_ALARM = 4104

    fun canScheduleExactAlarms(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return false
        return alarmManager.canScheduleExactAlarms()
    }

    fun openExactAlarmSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                data = "package:${context.packageName}".toUri()
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(intent)
            } catch (_: Exception) {
                com.example.service.NotificationHelper.openAppDetailsSettings(context)
            }
        }
    }

    fun syncAlarmsAndCurrentWindow(
        context: Context,
        schedule: ScheduleConfig,
        hasLocationPermission: Boolean,
        completedJourneyId: String = "",
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        val appContext = context.applicationContext
        cancelAlarms(appContext)

        if (!schedule.enabled || schedule.daysOfWeek.isEmpty() || schedule.startMinutes == schedule.endMinutes) {
            if (JourneyTrackingService.isInForeground) {
                JourneyTrackingService.stop(appContext)
            }
            return
        }

        ReachCallWatchdogJobService.ensureScheduled(appContext)

        val window = computeCurrentOrNextWindow(schedule, nowMillis) ?: run {
            if (JourneyTrackingService.isInForeground) {
                JourneyTrackingService.stop(appContext)
            }
            return
        }

        if (window.isCurrentlyActive) {
            if (window.journeyId != completedJourneyId) {
                if (hasLocationPermission && !JourneyTrackingService.isActivelyTrackingWindow(window.journeyId)) {
                    try {
                        ContextCompat.startForegroundService(
                            appContext,
                            JourneyTrackingService.startIntent(appContext, window.journeyId, window.endMillis)
                        )
                    } catch (e: Exception) {
                        Log.w(TAG, "Unable to start JourneyTrackingService in current state", e)
                        com.example.service.NotificationHelper.postStartJourneyNotification(appContext)
                    }
                }
                scheduleExactAlarm(
                    context = appContext,
                    action = JourneyAlarmReceiver.ACTION_END_JOURNEY,
                    requestCode = REQ_END_ALARM,
                    triggerAtMillis = window.endMillis,
                    journeyId = window.journeyId,
                    endMillis = window.endMillis,
                )
            } else if (JourneyTrackingService.isInForeground) {
                JourneyTrackingService.stop(appContext)
            }
            // Also schedule the following window after this one ends
            val following = computeCurrentOrNextWindow(schedule, window.endMillis + 60_000L)
            if (following != null) {
                scheduleExactAlarm(
                    context = appContext,
                    action = JourneyAlarmReceiver.ACTION_START_JOURNEY,
                    requestCode = REQ_START_ALARM,
                    triggerAtMillis = following.startMillis,
                    journeyId = following.journeyId,
                    endMillis = following.endMillis,
                )
            }
        } else {
            if (JourneyTrackingService.isInForeground) {
                JourneyTrackingService.stop(appContext)
            }
            scheduleExactAlarm(
                context = appContext,
                action = JourneyAlarmReceiver.ACTION_START_JOURNEY,
                requestCode = REQ_START_ALARM,
                triggerAtMillis = window.startMillis,
                journeyId = window.journeyId,
                endMillis = window.endMillis,
            )
            scheduleExactAlarm(
                context = appContext,
                action = JourneyAlarmReceiver.ACTION_END_JOURNEY,
                requestCode = REQ_END_ALARM,
                triggerAtMillis = window.endMillis,
                journeyId = window.journeyId,
                endMillis = window.endMillis,
            )
        }
    }

    fun computeCurrentOrNextWindow(
        schedule: ScheduleConfig,
        nowMillis: Long = System.currentTimeMillis(),
    ): JourneyWindow? {
        val validDays = schedule.daysOfWeek.filter { it in 1..7 }.toSet()
        if (validDays.isEmpty() || schedule.startMinutes == schedule.endMinutes) return null

        val dateFormat = SimpleDateFormat("yyyyMMdd", Locale.US)

        // Check yesterday (-1) through +7 days so overnight windows or today's window are caught cleanly
        for (dayOffset in -1..7) {
            val dayStartCal = Calendar.getInstance().apply {
                timeInMillis = nowMillis
                add(Calendar.DAY_OF_YEAR, dayOffset)
                set(Calendar.HOUR_OF_DAY, 0)
                set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val isoDay = calendarToIsoDay(dayStartCal.get(Calendar.DAY_OF_WEEK))
            if (isoDay !in validDays) continue

            val startCal = (dayStartCal.clone() as Calendar).apply {
                add(Calendar.MINUTE, schedule.startMinutes)
            }
            val endCal = (dayStartCal.clone() as Calendar).apply {
                if (schedule.endMinutes > schedule.startMinutes) {
                    add(Calendar.MINUTE, schedule.endMinutes)
                } else {
                    add(Calendar.DAY_OF_YEAR, 1)
                    add(Calendar.MINUTE, schedule.endMinutes)
                }
            }

            val startMs = startCal.timeInMillis
            val endMs = endCal.timeInMillis
            val journeyId = "j_${dateFormat.format(Date(startMs))}_${schedule.startMinutes}_${schedule.endMinutes}"

            if (nowMillis in startMs until endMs) {
                return JourneyWindow(
                    journeyId = journeyId,
                    startMillis = startMs,
                    endMillis = endMs,
                    isCurrentlyActive = true,
                )
            }
            if (startMs > nowMillis) {
                return JourneyWindow(
                    journeyId = journeyId,
                    startMillis = startMs,
                    endMillis = endMs,
                    isCurrentlyActive = false,
                )
            }
        }
        return null
    }

    fun formatMinutes(minutesFromMidnight: Int): String {
        val h24 = (minutesFromMidnight / 60) % 24
        val min = minutesFromMidnight % 60
        val amPm = if (h24 < 12) "AM" else "PM"
        val h12 = when {
            h24 == 0 -> 12
            h24 > 12 -> h24 - 12
            else -> h24
        }
        return String.format(Locale.US, "%d:%02d %s", h12, min, amPm)
    }

    private fun calendarToIsoDay(calendarDay: Int): Int {
        return when (calendarDay) {
            Calendar.MONDAY -> 1
            Calendar.TUESDAY -> 2
            Calendar.WEDNESDAY -> 3
            Calendar.THURSDAY -> 4
            Calendar.FRIDAY -> 5
            Calendar.SATURDAY -> 6
            Calendar.SUNDAY -> 7
            else -> 1
        }
    }

    private fun scheduleExactAlarm(
        context: Context,
        action: String,
        requestCode: Int,
        triggerAtMillis: Long,
        journeyId: String,
        endMillis: Long,
    ) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val intent = Intent(context, JourneyAlarmReceiver::class.java).apply {
            this.action = action
            putExtra(JourneyAlarmReceiver.EXTRA_JOURNEY_ID, journeyId)
            putExtra(JourneyAlarmReceiver.EXTRA_END_MILLIS, endMillis)
        }
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        try {
            if (canScheduleExactAlarms(context)) {
                if (action == JourneyAlarmReceiver.ACTION_START_JOURNEY) {
                    val showIntent = PendingIntent.getActivity(
                        context,
                        REQ_SHOW_ALARM,
                        Intent(context, MainActivity::class.java).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                        },
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                    alarmManager.setAlarmClock(
                        AlarmManager.AlarmClockInfo(triggerAtMillis, showIntent),
                        pendingIntent,
                    )
                    Log.i(TAG, "Scheduled AlarmClock start $action for $journeyId at ${Date(triggerAtMillis)}")
                } else {
                    alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
                    Log.i(TAG, "Scheduled exact alarm $action for $journeyId at ${Date(triggerAtMillis)}")
                }
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
                Log.w(TAG, "Exact alarm denied; scheduled inexact allowWhileIdle $action for $journeyId at ${Date(triggerAtMillis)}")
            }
        } catch (se: SecurityException) {
            Log.w(TAG, "SecurityException on exact alarm; falling back to setAndAllowWhileIdle", se)
            runCatching {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pendingIntent)
            }
        }
    }

    fun scheduleImmediateRestart(
        context: Context,
        journeyId: String,
        endMillis: Long,
        delayMillis: Long = 2_000L,
    ) {
        val appContext = context.applicationContext
        if (endMillis in 1L..System.currentTimeMillis()) return
        scheduleExactAlarm(
            context = appContext,
            action = JourneyAlarmReceiver.ACTION_START_JOURNEY,
            requestCode = REQ_RESTART_ALARM,
            triggerAtMillis = System.currentTimeMillis() + delayMillis,
            journeyId = journeyId,
            endMillis = endMillis,
        )
    }

    fun cancelAlarms(context: Context) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        listOf(
            REQ_START_ALARM to JourneyAlarmReceiver.ACTION_START_JOURNEY,
            REQ_END_ALARM to JourneyAlarmReceiver.ACTION_END_JOURNEY,
            REQ_RESTART_ALARM to JourneyAlarmReceiver.ACTION_START_JOURNEY,
        ).forEach { (reqCode, action) ->
            val intent = Intent(context, JourneyAlarmReceiver::class.java).apply { this.action = action }
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                reqCode,
                intent,
                PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
            )
            if (pendingIntent != null) {
                alarmManager.cancel(pendingIntent)
                pendingIntent.cancel()
            }
        }
    }
}
