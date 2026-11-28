package com.example.service

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.R
import com.example.data.repository.UserPreferencesRepository
import com.example.location.LocationHelper
import com.example.receiver.GeofenceBroadcastReceiver
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingClient
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class JourneyTrackingService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var geofencingClient: GeofencingClient
    private lateinit var prefsRepository: UserPreferencesRepository

    override fun onCreate() {
        super.onCreate()
        geofencingClient = LocationServices.getGeofencingClient(this)
        prefsRepository = UserPreferencesRepository(applicationContext)
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_TRACKING) {
            stopTrackingAndSelf()
            return START_NOT_STICKY
        }

        if (!LocationHelper.hasForegroundLocationPermission(this)) {
            Log.w(TAG, "Cannot start location foreground service without location permission.")
            stopSelf()
            return START_NOT_STICKY
        }

        val notification = buildTrackingNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        val providedJourneyId = intent?.getStringExtra(EXTRA_JOURNEY_ID).orEmpty()
        val providedEndMillis = intent?.getLongExtra(EXTRA_END_MILLIS, 0L) ?: 0L

        serviceScope.launch {
            val prefs = prefsRepository.preferences.first()
            val journeyId = providedJourneyId.ifBlank {
                prefs.activeJourneyId.ifBlank { "j_${System.currentTimeMillis()}" }
            }
            prefsRepository.setTrackingStarted(journeyId, providedEndMillis)
            registerGeofences(prefs)
        }

        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun registerGeofences(prefs: com.example.data.repository.UserPreferences) {
        val geofences = buildList {
            prefs.cachedStops.forEach { stop ->
                add(
                    Geofence.Builder()
                        .setRequestId(stop.id)
                        .setCircularRegion(
                            stop.latitude,
                            stop.longitude,
                            stop.radiusMeters.toFloat().coerceIn(50f, 5000f),
                        )
                        .setExpirationDuration(Geofence.NEVER_EXPIRE)
                        .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER)
                        .setNotificationResponsiveness(10_000)
                        .build()
                )
            }
            if (prefs.homeLatitude != null && prefs.homeLongitude != null) {
                add(
                    Geofence.Builder()
                        .setRequestId(HOME_GEOFENCE_ID)
                        .setCircularRegion(
                            prefs.homeLatitude,
                            prefs.homeLongitude,
                            prefs.homeRadiusMeters.toFloat().coerceIn(50f, 5000f),
                        )
                        .setExpirationDuration(Geofence.NEVER_EXPIRE)
                        .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER)
                        .setNotificationResponsiveness(10_000)
                        .build()
                )
            }
        }

        val pendingIntent = geofencePendingIntent()
        geofencingClient.removeGeofences(pendingIntent).addOnCompleteListener {
            if (geofences.isEmpty()) {
                Log.i(TAG, "No stops or home configured yet; service active without geofences.")
                return@addOnCompleteListener
            }
            val request = GeofencingRequest.Builder()
                .setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER)
                .addGeofences(geofences)
                .build()

            geofencingClient.addGeofences(request, pendingIntent)
                .addOnSuccessListener {
                    Log.i(TAG, "Registered ${geofences.size} ReachCall geofences.")
                }
                .addOnFailureListener { e ->
                    Log.e(TAG, "Failed to register ReachCall geofences", e)
                }
        }
    }

    private fun stopTrackingAndSelf() {
        geofencingClient.removeGeofences(geofencePendingIntent())
        serviceScope.launch {
            prefsRepository.clearTrackingState()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun geofencePendingIntent(): PendingIntent {
        val intent = Intent(this, GeofenceBroadcastReceiver::class.java)
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        return PendingIntent.getBroadcast(this, 4201, intent, flags)
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                "ReachCall Journey Tracking",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Shown while ReachCall monitors your scheduled commute stops."
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildTrackingNotification(): Notification {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val contentPendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.tracking_notification_title))
            .setContentText(getString(R.string.tracking_notification_text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentPendingIntent)
            .build()
    }

    override fun onDestroy() {
        geofencingClient.removeGeofences(geofencePendingIntent())
        serviceScope.launch {
            prefsRepository.clearTrackingState()
            serviceScope.cancel()
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val TAG = "JourneyTrackingSvc"
        private const val CHANNEL_ID = "reachcall_tracking"
        private const val NOTIFICATION_ID = 7001

        const val HOME_GEOFENCE_ID = "__home__"
        const val ACTION_START_TRACKING = "com.example.action.START_TRACKING"
        const val ACTION_STOP_TRACKING = "com.example.action.STOP_TRACKING"
        const val EXTRA_JOURNEY_ID = "extra_journey_id"
        const val EXTRA_END_MILLIS = "extra_end_millis"

        fun startIntent(context: Context, journeyId: String, endMillis: Long): Intent {
            return Intent(context, JourneyTrackingService::class.java).apply {
                action = ACTION_START_TRACKING
                putExtra(EXTRA_JOURNEY_ID, journeyId)
                putExtra(EXTRA_END_MILLIS, endMillis)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, JourneyTrackingService::class.java).apply {
                action = ACTION_STOP_TRACKING
            }
            context.stopService(intent)
        }
    }
}
