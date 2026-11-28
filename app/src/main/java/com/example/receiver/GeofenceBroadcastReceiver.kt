package com.example.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.data.repository.JourneyRepository
import com.example.data.repository.UserPreferencesRepository
import com.example.service.JourneyTrackingService
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class GeofenceBroadcastReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val geofencingEvent = GeofencingEvent.fromIntent(intent)
        if (geofencingEvent == null || geofencingEvent.hasError()) {
            Log.w(TAG, "GeofencingEvent error: ${geofencingEvent?.errorCode}")
            return
        }
        if (geofencingEvent.geofenceTransition != Geofence.GEOFENCE_TRANSITION_ENTER) {
            return
        }

        val triggeringIds = geofencingEvent.triggeringGeofences
            ?.map { it.requestId }
            .orEmpty()
        if (triggeringIds.isEmpty()) return

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val prefsRepo = UserPreferencesRepository(appContext)
                val prefs = prefsRepo.preferences.first()
                if (!prefs.trackingActive || prefs.activeJourneyId.isBlank()) {
                    return@launch
                }

                if (triggeringIds.contains(JourneyTrackingService.HOME_GEOFENCE_ID)) {
                    Log.i(TAG, "Home geofence entered; ending journey ${prefs.activeJourneyId}")
                    prefsRepo.markJourneyCompleted(prefs.activeJourneyId)
                    JourneyTrackingService.stop(appContext)
                    return@launch
                }

                val pairCode = prefs.activePairCode ?: return@launch
                val parentUserId = prefs.parentUserId
                if (parentUserId.isBlank()) return@launch

                val journeyRepo = JourneyRepository(appContext)
                for (stopId in triggeringIds) {
                    if (stopId in prefs.triggeredStopIds) continue
                    val stop = prefs.cachedStops.firstOrNull { it.id == stopId } ?: continue
                    prefsRepo.markStopTriggered(stopId)
                    // Single non-retried write with deterministic {journeyId}_{stopId} document ID
                    journeyRepo.createArrivalEventOnce(
                        context = appContext,
                        pairCode = pairCode,
                        parentUserId = parentUserId,
                        childName = prefs.childName.ifBlank { "Your child" },
                        journeyId = prefs.activeJourneyId,
                        stopId = stop.id,
                        stopName = stop.name,
                    )
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error handling geofence transition", e)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private companion object {
        const val TAG = "GeofenceReceiver"
    }
}
