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
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.repository.JourneyRepository
import com.example.data.repository.UserPreferences
import com.example.data.repository.UserPreferencesRepository
import com.example.location.ArrivalProcessor
import com.example.location.LocationHelper
import com.example.receiver.GeofenceBroadcastReceiver
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingClient
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

data class TrackingTelemetry(
    val lastLatitude: Double? = null,
    val lastLongitude: Double? = null,
    val accuracyMeters: Float? = null,
    val lastFixTimestampMillis: Long = 0L,
    val locationServicesEnabled: Boolean = true,
    val statusNote: String? = null,
)

class JourneyTrackingService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var geofencingClient: GeofencingClient
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var prefsRepository: UserPreferencesRepository
    private lateinit var journeyRepository: JourneyRepository

    @Volatile
    private var instanceSessionToken: Long = 0L
    @Volatile
    private var explicitStopRequested: Boolean = false
    @Volatile
    private var activeJourneyId: String = ""
    @Volatile
    private var activeEndMillis: Long = 0L
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var activeLocationCallback: LocationCallback? = null
    private var eventAckJob: kotlinx.coroutines.Job? = null
    private var trackingWakeLock: PowerManager.WakeLock? = null
    @Volatile
    private var activePairCode: String = ""
    @Volatile
    private var lastSegmentLat: Double? = null
    @Volatile
    private var lastSegmentLng: Double? = null
    @Volatile
    private var lastSegmentTimestampMs: Long = 0L

    override fun onCreate() {
        super.onCreate()
        geofencingClient = LocationServices.getGeofencingClient(this)
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        prefsRepository = UserPreferencesRepository(applicationContext)
        journeyRepository = JourneyRepository(applicationContext)
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (action == ACTION_STOP_TRACKING) {
            stopTrackingAndSelf()
            return START_NOT_STICKY
        }

        if (!LocationHelper.hasForegroundLocationPermission(this)) {
            Log.w(TAG, "Cannot start location foreground service without location permission.")
            stopSelf()
            return START_NOT_STICKY
        }

        if (action == ACTION_REFRESH_GEOFENCES && activeSessionToken != 0L && instanceSessionToken == activeSessionToken) {
            val refreshToken = instanceSessionToken
            serviceScope.launch {
                val prefs = prefsRepository.preferences.first()
                if (activeSessionToken == refreshToken) {
                    registerGeofences(prefs)
                    evaluateImmediateFix()
                }
            }
            return START_STICKY
        }

        val providedJourneyId = intent?.getStringExtra(EXTRA_JOURNEY_ID).orEmpty()
        val providedEndMillis = intent?.getLongExtra(EXTRA_END_MILLIS, 0L) ?: 0L

        if (isInForeground &&
            activeSessionToken != 0L &&
            instanceSessionToken == activeSessionToken &&
            providedJourneyId.isNotBlank() &&
            isActivelyTrackingWindow(providedJourneyId)
        ) {
            if (providedEndMillis > 0L) {
                activeEndMillis = providedEndMillis
            }
            acquireTrackingWakeLock(activeEndMillis)
            startBackupLocationUpdates()
            return START_STICKY
        }

        explicitStopRequested = false
        explicitStopFlag = false

        val myToken = sessionCounter.incrementAndGet()
        activeSessionToken = myToken
        instanceSessionToken = myToken

        val notification = buildTrackingNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            isInForeground = true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to enter foreground mode for location tracking", e)
            isInForeground = false
            if (activeSessionToken == myToken) activeSessionToken = 0L
            NotificationHelper.postStartJourneyNotification(applicationContext)
            stopSelf()
            return START_NOT_STICKY
        }

        com.example.schedule.ReachCallWatchdogJobService.ensureScheduled(applicationContext)
        registerConnectivityCallback()
        startBackupLocationUpdates()

        serviceScope.launch {
            val prefs = prefsRepository.preferences.first()
            val resolvedEndMillis = if (providedEndMillis > 0L) providedEndMillis else prefs.activeJourneyEndMillis
            val journeyId = providedJourneyId.ifBlank {
                prefs.activeJourneyId.ifBlank { "j_${System.currentTimeMillis()}" }
            }
            if (resolvedEndMillis in 1L..System.currentTimeMillis()) {
                Log.i(TAG, "Journey $journeyId already ended; stopping restored service.")
                stopTrackingAndSelf()
                return@launch
            }
            activeJourneyId = journeyId
            activeWindowJourneyId = journeyId
            activeEndMillis = resolvedEndMillis
            activePairCode = prefs.activePairCode.orEmpty()
            acquireTrackingWakeLock(resolvedEndMillis)

            // Persist trackingActive IMMEDIATELY so incoming GPS/geofence fixes during the first seconds are processed.
            prefsMutex.withLock {
                if (activeSessionToken == myToken) {
                    prefsRepository.setTrackingStarted(journeyId, resolvedEndMillis, startedInsideHome = prefs.startedInsideHome)
                }
            }
            if (activeSessionToken == myToken && activePairCode.isNotBlank()) {
                startObservingParentCallResponses(activePairCode)
            }
            if (activeSessionToken == myToken) {
                registerGeofences(prefs)
                journeyRepository.flushPendingArrivalEvents(applicationContext, prefsRepository)
            }

            // Check initial GPS fix so we know if the child started while already at Home
            val locEnabled = LocationHelper.isLocationServicesEnabled(applicationContext)
            val initialFixResult = LocationHelper.fetchCurrentCoordinates(applicationContext)
            val initialFix = initialFixResult.getOrNull()
            _telemetry.value = TrackingTelemetry(
                lastLatitude = initialFix?.first,
                lastLongitude = initialFix?.second,
                lastFixTimestampMillis = if (initialFix != null) System.currentTimeMillis() else 0L,
                locationServicesEnabled = locEnabled,
                statusNote = initialFixResult.exceptionOrNull()?.message,
            )
            val startedInsideHome = if (initialFix != null && prefs.homeLatitude != null && prefs.homeLongitude != null) {
                val dist = ArrivalProcessor.distanceMeters(
                    initialFix.first,
                    initialFix.second,
                    prefs.homeLatitude,
                    prefs.homeLongitude,
                )
                dist <= prefs.homeRadiusMeters.coerceIn(50.0, 5000.0)
            } else {
                false
            }
            if (startedInsideHome && activeSessionToken == myToken) {
                prefsMutex.withLock {
                    if (activeSessionToken == myToken) {
                        prefsRepository.setStartedInsideHome(true)
                    }
                }
            }

            if (activeSessionToken == myToken && initialFix != null) {
                lastSegmentLat = initialFix.first
                lastSegmentLng = initialFix.second
                lastSegmentTimestampMs = System.currentTimeMillis()
                val updatedPrefs = prefsRepository.preferences.first()
                activePairCode = updatedPrefs.activePairCode.orEmpty()
                if (activePairCode.isNotBlank()) {
                    journeyRepository.publishChildLiveLocation(
                        context = applicationContext,
                        pairCode = activePairCode,
                        latitude = initialFix.first,
                        longitude = initialFix.second,
                        accuracyMeters = null,
                    )
                }
                ArrivalProcessor.processLocationOrGeofences(
                    context = applicationContext,
                    latitude = initialFix.first,
                    longitude = initialFix.second,
                )
                journeyRepository.flushPendingArrivalEvents(applicationContext, prefsRepository)
            }
        }

        return START_STICKY
    }

    private suspend fun evaluateImmediateFix() {
        val locEnabled = LocationHelper.isLocationServicesEnabled(applicationContext)
        val result = LocationHelper.fetchCurrentCoordinates(applicationContext)
        val fix = result.getOrNull()
        if (fix != null) {
            _telemetry.value = TrackingTelemetry(
                lastLatitude = fix.first,
                lastLongitude = fix.second,
                lastFixTimestampMillis = System.currentTimeMillis(),
                locationServicesEnabled = locEnabled,
            )
            ArrivalProcessor.processLocationOrGeofences(
                context = applicationContext,
                latitude = fix.first,
                longitude = fix.second,
            )
        } else {
            _telemetry.value = _telemetry.value.copy(
                locationServicesEnabled = locEnabled,
                statusNote = result.exceptionOrNull()?.message,
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun startBackupLocationUpdates() {
        if (activeLocationCallback != null) return
        if (!LocationHelper.hasForegroundLocationPermission(this)) return

        val request = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 5_000L)
            .setMinUpdateIntervalMillis(2_500L)
            .setMaxUpdateDelayMillis(0L)
            .setMinUpdateDistanceMeters(5f)
            .build()

        val callback = object : LocationCallback() {
            override fun onLocationResult(result: LocationResult) {
                val location = result.lastLocation ?: return
                val now = System.currentTimeMillis()
                if (activeEndMillis in 1L..now) {
                    Log.i(TAG, "Scheduled end time reached during GPS update; stopping tracking.")
                    stopTrackingAndSelf()
                    return
                }
                _telemetry.value = TrackingTelemetry(
                    lastLatitude = location.latitude,
                    lastLongitude = location.longitude,
                    accuracyMeters = if (location.hasAccuracy()) location.accuracy else null,
                    lastFixTimestampMillis = now,
                    locationServicesEnabled = LocationHelper.isLocationServicesEnabled(applicationContext),
                )
                serviceScope.launch {
                    val code = activePairCode.ifBlank {
                        prefsRepository.preferences.first().activePairCode.orEmpty().also { activePairCode = it }
                    }
                    if (code.isNotBlank()) {
                        journeyRepository.publishChildLiveLocation(
                            context = applicationContext,
                            pairCode = code,
                            latitude = location.latitude,
                            longitude = location.longitude,
                            accuracyMeters = if (location.hasAccuracy()) location.accuracy else null,
                        )
                    }
                    val prevLat = lastSegmentLat
                    val prevLng = lastSegmentLng
                    val useSegment = prevLat != null &&
                        prevLng != null &&
                        (now - lastSegmentTimestampMs) in 1L..45_000L
                    ArrivalProcessor.processLocationOrGeofences(
                        context = applicationContext,
                        latitude = location.latitude,
                        longitude = location.longitude,
                        previousLatitude = if (useSegment) prevLat else null,
                        previousLongitude = if (useSegment) prevLng else null,
                    )
                    lastSegmentLat = location.latitude
                    lastSegmentLng = location.longitude
                    lastSegmentTimestampMs = now
                    journeyRepository.flushPendingArrivalEvents(applicationContext, prefsRepository)
                }
            }
        }

        try {
            fusedLocationClient.requestLocationUpdates(request, callback, Looper.getMainLooper())
            activeLocationCallback = callback
        } catch (e: Exception) {
            Log.w(TAG, "Unable to start backup fused location updates", e)
        }
    }

    private fun stopBackupLocationUpdates() {
        val callback = activeLocationCallback ?: return
        activeLocationCallback = null
        try {
            fusedLocationClient.removeLocationUpdates(callback)
        } catch (_: Exception) {
        }
    }

    private fun registerConnectivityCallback() {
        if (networkCallback != null) return
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                serviceScope.launch {
                    journeyRepository.flushPendingArrivalEvents(applicationContext, prefsRepository)
                }
            }
        }
        try {
            cm.registerDefaultNetworkCallback(callback)
            networkCallback = callback
        } catch (e: Exception) {
            Log.w(TAG, "Unable to register network callback in tracking service", e)
        }
    }

    private fun unregisterConnectivityCallback() {
        val callback = networkCallback ?: return
        networkCallback = null
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        try {
            cm.unregisterNetworkCallback(callback)
        } catch (_: Exception) {
        }
    }

    @SuppressLint("MissingPermission")
    private fun registerGeofences(prefs: UserPreferences) {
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
                        .setNotificationResponsiveness(0)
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
                        .setNotificationResponsiveness(0)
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

    private fun startObservingParentCallResponses(pairCode: String) {
        eventAckJob?.cancel()
        eventAckJob = serviceScope.launch {
            try {
                journeyRepository.observeChildEvents(pairCode).collect { events ->
                    if (events.isEmpty()) return@collect
                    val historyEntries = events
                        .filter { it.id.isNotBlank() }
                        .map { ev ->
                            val createdMs = ev.createdAt?.toDate()?.time ?: System.currentTimeMillis()
                            val updatedMs = ev.updatedAt?.toDate()?.time ?: createdMs
                            com.example.data.model.ChildCallHistoryEntry(
                                eventId = ev.id,
                                stopName = ev.stopName.ifBlank { "Stop" },
                                journeyId = ev.journeyId,
                                status = com.example.data.model.CallStatus.fromStored(ev.callStatus, ev.handled),
                                eventTimestampMillis = createdMs,
                                updatedTimestampMillis = updatedMs,
                            )
                        }
                    prefsRepository.upsertChildCallHistory(historyEntries)
                    val prefs = prefsRepository.preferences.first()
                    val now = System.currentTimeMillis()
                    historyEntries
                        .filter { it.status != com.example.data.model.CallStatus.PENDING }
                        .forEach { entry ->
                            val key = "${entry.eventId}:${entry.status.name}"
                            if (key !in prefs.notifiedCallOutcomeIds) {
                                val isRecent = (now - entry.updatedTimestampMillis) <= 30 * 60_000L
                                if (isRecent) {
                                    NotificationHelper.postChildParentCallStatusNotification(
                                        context = applicationContext,
                                        eventId = entry.eventId,
                                        stopName = entry.stopName,
                                        status = entry.status,
                                    )
                                }
                                prefsRepository.markCallOutcomeNotified(key)
                            }
                        }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Unable to observe parent call outcomes in tracking service", e)
            }
        }
    }

    private fun acquireTrackingWakeLock(endMillis: Long) {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            val remainingMs = if (endMillis > 0L) {
                (endMillis - System.currentTimeMillis() + 60_000L).coerceIn(10 * 60_000L, 4 * 60 * 60_000L)
            } else {
                2 * 60 * 60_000L
            }
            val existing = trackingWakeLock
            if (existing != null && existing.isHeld) {
                existing.acquire(remainingMs)
                return
            }
            trackingWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ReachCall:JourneyTracking").apply {
                setReferenceCounted(false)
                acquire(remainingMs)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to acquire tracking wake lock", e)
        }
    }

    private fun releaseTrackingWakeLock() {
        try {
            trackingWakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        } finally {
            trackingWakeLock = null
        }
    }

    private fun stopTrackingAndSelf() {
        explicitStopRequested = true
        explicitStopFlag = true
        isInForeground = false
        activeWindowJourneyId = ""
        eventAckJob?.cancel()
        eventAckJob = null
        val stoppingToken = instanceSessionToken
        if (activeSessionToken == stoppingToken) {
            activeSessionToken = 0L
        }
        releaseTrackingWakeLock()
        unregisterConnectivityCallback()
        stopBackupLocationUpdates()
        geofencingClient.removeGeofences(geofencePendingIntent())
        serviceScope.launch {
            prefsMutex.withLock {
                if (activeSessionToken == 0L || activeSessionToken == stoppingToken) {
                    prefsRepository.clearTrackingState()
                }
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        val shouldStop = explicitStopRequested || explicitStopFlag
        val endMs = activeEndMillis
        if (!shouldStop && (endMs == 0L || endMs > System.currentTimeMillis())) {
            Log.i(TAG, "App removed from recents during active journey; scheduling tracking restart check.")
            com.example.schedule.JourneyAlarmScheduler.scheduleImmediateRestart(
                context = applicationContext,
                journeyId = activeJourneyId,
                endMillis = endMs,
            )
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
            .setSmallIcon(R.drawable.ic_stat_reachcall)
            .setContentTitle(getString(R.string.tracking_notification_title))
            .setContentText(getString(R.string.tracking_notification_text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentPendingIntent)
            .build()
    }

    override fun onDestroy() {
        val destroyedToken = instanceSessionToken
        val shouldClearState = explicitStopRequested || explicitStopFlag
        isInForeground = false
        eventAckJob?.cancel()
        eventAckJob = null
        releaseTrackingWakeLock()
        unregisterConnectivityCallback()
        stopBackupLocationUpdates()
        if (shouldClearState && (activeSessionToken == 0L || activeSessionToken == destroyedToken)) {
            activeWindowJourneyId = ""
            geofencingClient.removeGeofences(geofencePendingIntent())
        } else if (!shouldClearState && (activeEndMillis == 0L || activeEndMillis > System.currentTimeMillis())) {
            com.example.schedule.JourneyAlarmScheduler.scheduleImmediateRestart(
                context = applicationContext,
                journeyId = activeJourneyId,
                endMillis = activeEndMillis,
            )
        }
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            withContext(NonCancellable) {
                prefsMutex.withLock {
                    if (activeSessionToken == 0L || activeSessionToken == destroyedToken) {
                        activeSessionToken = 0L
                        if (shouldClearState) {
                            prefsRepository.clearTrackingState()
                        }
                    }
                }
            }
        }
        serviceScope.cancel()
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
        const val ACTION_REFRESH_GEOFENCES = "com.example.action.REFRESH_GEOFENCES"
        const val EXTRA_JOURNEY_ID = "extra_journey_id"
        const val EXTRA_END_MILLIS = "extra_end_millis"

        private val sessionCounter = AtomicLong(0L)
        private val prefsMutex = Mutex()
        private val _telemetry = MutableStateFlow(TrackingTelemetry())
        val telemetry: StateFlow<TrackingTelemetry> = _telemetry.asStateFlow()

        @Volatile
        private var activeSessionToken: Long = 0L
        @Volatile
        private var explicitStopFlag: Boolean = false
        @Volatile
        var isInForeground: Boolean = false
            private set
        @Volatile
        private var activeWindowJourneyId: String = ""

        fun isActivelyTrackingWindow(windowJourneyId: String): Boolean {
            if (!isInForeground || activeSessionToken == 0L || windowJourneyId.isBlank()) return false
            val current = activeWindowJourneyId
            return current == windowJourneyId || current.startsWith("${windowJourneyId}_")
        }

        fun startIntent(context: Context, journeyId: String, endMillis: Long): Intent {
            explicitStopFlag = false
            return Intent(context, JourneyTrackingService::class.java).apply {
                action = ACTION_START_TRACKING
                putExtra(EXTRA_JOURNEY_ID, journeyId)
                putExtra(EXTRA_END_MILLIS, endMillis)
            }
        }

        fun refreshIfRunning(context: Context) {
            if (activeSessionToken == 0L || !isInForeground) return
            val appContext = context.applicationContext
            val intent = Intent(appContext, JourneyTrackingService::class.java).apply {
                action = ACTION_REFRESH_GEOFENCES
            }
            try {
                ContextCompat.startForegroundService(appContext, intent)
            } catch (e: Exception) {
                Log.w(TAG, "Unable to refresh running tracking service geofences", e)
            }
        }

        fun stop(context: Context) {
            val appContext = context.applicationContext
            explicitStopFlag = true
            isInForeground = false
            activeSessionToken = 0L
            activeWindowJourneyId = ""
            val intent = Intent(appContext, JourneyTrackingService::class.java).apply {
                action = ACTION_STOP_TRACKING
            }
            appContext.stopService(intent)
        }
    }
}
