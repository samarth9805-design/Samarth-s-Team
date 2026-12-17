package com.example.schedule

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log
import com.example.data.model.CallStatus
import com.example.data.model.ChildCallHistoryEntry
import com.example.data.model.UserRole
import com.example.data.repository.JourneyRepository
import com.example.data.repository.UserPreferencesRepository
import com.example.location.ArrivalProcessor
import com.example.location.LocationHelper
import com.example.receiver.ParentWatchdogReceiver
import com.example.service.IncomingCallController
import com.example.service.JourneyTrackingService
import com.example.service.NotificationHelper
import com.example.service.ParentListenerService
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * OS-persisted periodic JobService (survives app swipe-away and device reboots) that recovers
 * scheduled child journey tracking, flushes deferred arrival events, checks live GPS if FGS start
 * was deferred, and heals parent listener/alert delivery.
 */
class ReachCallWatchdogJobService : JobService() {

    private var activeJob: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val appContext = applicationContext
        activeJob?.cancel()
        activeJob = CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val prefsRepo = UserPreferencesRepository(appContext)
                val journeyRepo = JourneyRepository(appContext)
                val prefs = prefsRepo.preferences.first()
                val currentUid = Firebase.auth.currentUser?.uid
                val pairCode = prefs.activePairCode.orEmpty()

                if (prefs.role == UserRole.CHILD && pairCode.isNotBlank()) {
                    journeyRepo.flushPendingArrivalEvents(appContext, prefsRepo)

                    // Sync parent call status notifications & history even while main UI is closed
                    withTimeoutOrNull(8_000L) {
                        val events = journeyRepo.fetchChildEventsOnce(pairCode)
                        if (events.isNotEmpty()) {
                            val historyEntries = events
                                .filter { it.id.isNotBlank() }
                                .map { ev ->
                                    val createdMs = ev.createdAt?.toDate()?.time ?: System.currentTimeMillis()
                                    val updatedMs = ev.updatedAt?.toDate()?.time ?: createdMs
                                    ChildCallHistoryEntry(
                                        eventId = ev.id,
                                        stopName = ev.stopName.ifBlank { "Stop" },
                                        journeyId = ev.journeyId,
                                        status = CallStatus.fromStored(ev.callStatus, ev.handled),
                                        eventTimestampMillis = createdMs,
                                        updatedTimestampMillis = updatedMs,
                                    )
                                }
                            prefsRepo.upsertChildCallHistory(historyEntries)
                            val latestPrefs = prefsRepo.preferences.first()
                            val now = System.currentTimeMillis()
                            historyEntries
                                .filter { it.status != CallStatus.PENDING }
                                .forEach { entry ->
                                    val key = "${entry.eventId}:${entry.status.name}"
                                    if (key !in latestPrefs.notifiedCallOutcomeIds) {
                                        if ((now - entry.updatedTimestampMillis) <= 30 * 60_000L) {
                                            NotificationHelper.postChildParentCallStatusNotification(
                                                context = appContext,
                                                eventId = entry.eventId,
                                                stopName = entry.stopName,
                                                status = entry.status,
                                            )
                                        }
                                        prefsRepo.markCallOutcomeNotified(key)
                                    }
                                }
                        }
                    }

                    if (prefs.schedule.enabled) {
                        val hasLocPerm = LocationHelper.hasForegroundLocationPermission(appContext)
                        JourneyAlarmScheduler.syncAlarmsAndCurrentWindow(
                            context = appContext,
                            schedule = prefs.schedule,
                            hasLocationPermission = hasLocPerm,
                            completedJourneyId = prefs.completedJourneyId,
                        )
                        val window = JourneyAlarmScheduler.computeCurrentOrNextWindow(prefs.schedule)
                        if (window != null && window.isCurrentlyActive && window.journeyId != prefs.completedJourneyId && hasLocPerm) {
                            // Even if OEM restricted FGS background start, evaluate one GPS fix right now inside JobService
                            if (!JourneyTrackingService.isInForeground) {
                                prefsRepo.setTrackingStarted(window.journeyId, window.endMillis, startedInsideHome = prefs.startedInsideHome)
                                val fix = withTimeoutOrNull(8_000L) {
                                    LocationHelper.fetchCurrentCoordinates(appContext).getOrNull()
                                }
                                if (fix != null) {
                                    journeyRepo.publishChildLiveLocation(
                                        context = appContext,
                                        pairCode = pairCode,
                                        latitude = fix.first,
                                        longitude = fix.second,
                                        accuracyMeters = null,
                                    )
                                    ArrivalProcessor.processLocationOrGeofences(
                                        context = appContext,
                                        latitude = fix.first,
                                        longitude = fix.second,
                                    )
                                    journeyRepo.flushPendingArrivalEvents(appContext, prefsRepo)
                                }
                            }
                        }
                    }
                }

                val actsAsParent = prefs.role == UserRole.PARENT ||
                    (!currentUid.isNullOrBlank() && prefs.parentUserId == currentUid)
                if (actsAsParent && prefs.parentListeningEnabled && pairCode.isNotBlank()) {
                    ParentWatchdogReceiver.scheduleNext(appContext)
                    if (!ParentListenerService.isInForeground) {
                        runCatching { ParentListenerService.start(appContext, pairCode) }
                            .onFailure { e ->
                                Log.d(TAG, "Watchdog job deferred ParentListenerService start: ${e.message}")
                            }
                    }
                    withTimeoutOrNull(8_000L) {
                        journeyRepo.flushPendingHandledEvents(appContext, prefsRepo)
                        val unhandled = journeyRepo.fetchUnhandledParentEventsOnce(pairCode)
                        if (unhandled.isNotEmpty()) {
                            val locallyHandled = prefsRepo.preferences.first().locallyHandledEventIds
                            val useSystemSound = !ParentListenerService.isInForeground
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
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Watchdog JobService run encountered an error", e)
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        activeJob?.cancel()
        activeJob = null
        return false
    }

    companion object {
        private const val TAG = "ReachCallJobWatchdog"
        private const val JOB_ID = 7301
        private const val PERIOD_MILLIS = 15 * 60_000L

        fun ensureScheduled(context: Context) {
            val appContext = context.applicationContext
            val scheduler = appContext.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
            if (scheduler.allPendingJobs.any { it.id == JOB_ID }) {
                return
            }
            val component = ComponentName(appContext, ReachCallWatchdogJobService::class.java)
            val info = JobInfo.Builder(JOB_ID, component)
                .setPeriodic(PERIOD_MILLIS)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build()
            val result = scheduler.schedule(info)
            Log.i(TAG, "Scheduled persisted ReachCall watchdog job (result=$result).")
        }

        fun cancel(context: Context) {
            val scheduler = context.applicationContext.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
            scheduler.cancel(JOB_ID)
        }
    }
}
