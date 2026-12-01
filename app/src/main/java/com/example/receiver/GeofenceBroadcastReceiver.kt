package com.example.receiver

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.location.ArrivalProcessor
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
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
            ?.toSet()
            .orEmpty()
        if (triggeringIds.isEmpty()) return

        val pendingResult = goAsync()
        val appContext = context.applicationContext
        val triggeringLoc = geofencingEvent.triggeringLocation
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                ArrivalProcessor.processLocationOrGeofences(
                    context = appContext,
                    latitude = triggeringLoc?.latitude,
                    longitude = triggeringLoc?.longitude,
                    triggeringIds = triggeringIds,
                )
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
