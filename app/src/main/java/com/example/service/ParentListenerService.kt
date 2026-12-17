package com.example.service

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
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.repository.JourneyRepository
import com.example.data.repository.UserPreferencesRepository
import com.example.receiver.ParentWatchdogReceiver
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

class ParentListenerService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var prefsRepository: UserPreferencesRepository
    private lateinit var journeyRepository: JourneyRepository

    private var listenerJob: Job? = null
    private var activePairCode: String? = null
    @Volatile
    private var instanceSessionToken: Long = 0L
    @Volatile
    private var explicitStopRequested: Boolean = false
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override fun onCreate() {
        super.onCreate()
        prefsRepository = UserPreferencesRepository(applicationContext)
        journeyRepository = JourneyRepository(applicationContext)
        ensureListenerNotificationChannel()
        IncomingCallController.ensureCallNotificationChannel(applicationContext)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_LISTENING) {
            stopListeningAndSelf()
            return START_NOT_STICKY
        }

        val providedPairCode = intent?.getStringExtra(EXTRA_PAIR_CODE).orEmpty()
        if (isInForeground &&
            activeSessionToken != 0L &&
            instanceSessionToken == activeSessionToken &&
            listenerJob?.isActive == true &&
            (providedPairCode.isBlank() || providedPairCode == activePairCode)
        ) {
            ParentWatchdogReceiver.scheduleNext(applicationContext)
            com.example.schedule.ReachCallWatchdogJobService.ensureScheduled(applicationContext)
            return START_STICKY
        }

        explicitStopRequested = false
        explicitStopFlag = false
        val myToken = sessionCounter.incrementAndGet()
        activeSessionToken = myToken
        instanceSessionToken = myToken

        val notification = buildListeningNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING,
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            isInForeground = true
        } catch (e: Exception) {
            Log.e(TAG, "Unable to enter foreground mode for ParentListenerService", e)
            isInForeground = false
            if (activeSessionToken == myToken) activeSessionToken = 0L
            stopSelf()
            return START_NOT_STICKY
        }

        registerConnectivityCallback()
        ParentWatchdogReceiver.scheduleNext(applicationContext)
        com.example.schedule.ReachCallWatchdogJobService.ensureScheduled(applicationContext)

        serviceScope.launch {
            val prefs = prefsRepository.preferences.first()
            val pairCode = providedPairCode.ifBlank { prefs.activePairCode.orEmpty() }
            if (pairCode.isBlank() || !prefs.parentListeningEnabled) {
                Log.w(TAG, "Parent listening disabled or pair code missing; stopping.")
                stopListeningAndSelf()
                return@launch
            }
            prefsMutex.withLock {
                if (activeSessionToken == myToken) {
                    prefsRepository.setParentListeningActive(true)
                }
            }
            if (activeSessionToken == myToken) {
                attachEventsListener(pairCode, myToken)
            }
        }

        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        if (!explicitStopRequested && !explicitStopFlag) {
            Log.i(TAG, "App removed from recents; scheduling immediate ParentWatchdog check/restart.")
            ParentWatchdogReceiver.scheduleImmediateRestart(applicationContext)
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "Parent FGS timeout reached (startId=$startId, type=$fgsType); scheduling watchdog & stopping.")
        isInForeground = false
        if (!explicitStopRequested) {
            ParentWatchdogReceiver.scheduleImmediateRestart(applicationContext)
        }
        stopSelf()
    }

    private fun registerConnectivityCallback() {
        if (networkCallback != null) return
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                serviceScope.launch {
                    journeyRepository.flushPendingHandledEvents(applicationContext, prefsRepository)
                }
            }
        }
        try {
            cm.registerDefaultNetworkCallback(callback)
            networkCallback = callback
        } catch (e: Exception) {
            Log.w(TAG, "Unable to register network callback in parent listener", e)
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

    private fun attachEventsListener(pairCode: String, sessionToken: Long) {
        if (activePairCode == pairCode && listenerJob?.isActive == true) {
            return
        }
        activePairCode = pairCode
        listenerJob?.cancel()
        listenerJob = serviceScope.launch {
            var uid = Firebase.auth.currentUser?.uid
            var authAttempts = 0
            while (uid.isNullOrBlank() && authAttempts < 10 && isActive && activeSessionToken == sessionToken) {
                delay(500L)
                uid = Firebase.auth.currentUser?.uid
                authAttempts++
            }
            if (uid.isNullOrBlank()) {
                Log.w(TAG, "User not signed in; cannot attach parent events listener.")
                stopListeningAndSelf()
                return@launch
            }

            val backoffDelaysMs = longArrayOf(2_000L, 5_000L, 15_000L, 30_000L, 60_000L)
            var failureAttempt = 0
            while (isActive && activeSessionToken == sessionToken) {
                try {
                    journeyRepository.flushPendingHandledEvents(applicationContext, prefsRepository)
                    dispatchUnhandledEvents(
                        pairCode = pairCode,
                        unhandledEvents = journeyRepository.fetchUnhandledParentEventsOnce(pairCode),
                    )
                    journeyRepository.observeUnhandledParentEvents(pairCode)
                        .collect { unhandledEvents ->
                            failureAttempt = 0
                            dispatchUnhandledEvents(pairCode, unhandledEvents)
                        }
                } catch (e: CancellationException) {
                    throw e
                } catch (error: Exception) {
                    if (Firebase.auth.currentUser == null) {
                        Log.w(TAG, "Firebase user signed out while listening; stopping listener.")
                        stopListeningAndSelf()
                        break
                    }
                    val delayMs = backoffDelaysMs[failureAttempt.coerceAtMost(backoffDelaysMs.lastIndex)]
                    failureAttempt++
                    Log.e(
                        TAG,
                        "Listener stream interrupted for $pairCode; retrying in ${delayMs}ms",
                        error,
                    )
                    delay(delayMs)
                }
            }
        }
    }

    private suspend fun dispatchUnhandledEvents(
        pairCode: String,
        unhandledEvents: List<com.example.data.model.JourneyEventDocument>,
    ) {
        if (unhandledEvents.isEmpty()) return
        val unseenInSession = unhandledEvents.filter {
            it.id.isNotBlank() && !IncomingCallController.isEventSeenInSession(it.id)
        }
        if (unseenInSession.isEmpty()) return
        val locallyHandled = prefsRepository.preferences.first().locallyHandledEventIds
        unseenInSession
            .filter { it.id !in locallyHandled }
            .forEach { event ->
                IncomingCallController.startIncomingCall(
                    context = applicationContext,
                    pairCode = pairCode,
                    event = event,
                )
            }
    }

    private fun stopListeningAndSelf() {
        explicitStopRequested = true
        explicitStopFlag = true
        isInForeground = false
        val stoppingToken = instanceSessionToken
        if (activeSessionToken == stoppingToken) {
            activeSessionToken = 0L
        }
        listenerJob?.cancel()
        listenerJob = null
        activePairCode = null
        unregisterConnectivityCallback()
        ParentWatchdogReceiver.cancel(applicationContext)
        serviceScope.launch {
            prefsMutex.withLock {
                if (activeSessionToken == 0L || activeSessionToken == stoppingToken) {
                    prefsRepository.setParentListeningActive(false)
                }
            }
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun ensureListenerNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "ReachCall Parent Listener",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Keeps ReachCall listening for your child's stop-crossing alerts."
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildListeningNotification(): Notification {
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
            .setContentTitle(getString(R.string.parent_listening_notification_title))
            .setContentText(getString(R.string.parent_listening_notification_text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentPendingIntent)
            .build()
    }

    override fun onDestroy() {
        val destroyedToken = instanceSessionToken
        val shouldClearActiveFlag = explicitStopRequested || explicitStopFlag
        isInForeground = false
        listenerJob?.cancel()
        unregisterConnectivityCallback()
        if (!shouldClearActiveFlag) {
            ParentWatchdogReceiver.scheduleImmediateRestart(applicationContext)
        }
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            withContext(NonCancellable) {
                prefsMutex.withLock {
                    if (activeSessionToken == 0L || activeSessionToken == destroyedToken) {
                        activeSessionToken = 0L
                        if (shouldClearActiveFlag) {
                            prefsRepository.setParentListeningActive(false)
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
        private const val TAG = "ParentListenerSvc"
        private const val CHANNEL_ID = "reachcall_parent_listener"
        private const val NOTIFICATION_ID = 7101

        const val ACTION_START_LISTENING = "com.example.action.START_PARENT_LISTENING"
        const val ACTION_STOP_LISTENING = "com.example.action.STOP_PARENT_LISTENING"
        const val EXTRA_PAIR_CODE = "extra_pair_code"

        private val sessionCounter = AtomicLong(0L)
        private val prefsMutex = Mutex()

        @Volatile
        private var activeSessionToken: Long = 0L
        @Volatile
        private var explicitStopFlag: Boolean = false
        @Volatile
        var isInForeground: Boolean = false
            private set

        val isRunning: Boolean
            get() = isInForeground && activeSessionToken != 0L

        fun start(context: Context, pairCode: String) {
            val appContext = context.applicationContext
            explicitStopFlag = false
            val intent = Intent(appContext, ParentListenerService::class.java).apply {
                action = ACTION_START_LISTENING
                putExtra(EXTRA_PAIR_CODE, pairCode)
            }
            ContextCompat.startForegroundService(appContext, intent)
        }

        fun stop(context: Context) {
            val appContext = context.applicationContext
            explicitStopFlag = true
            isInForeground = false
            activeSessionToken = 0L
            ParentWatchdogReceiver.cancel(appContext)
            val intent = Intent(appContext, ParentListenerService::class.java).apply {
                action = ACTION_STOP_LISTENING
            }
            appContext.stopService(intent)
        }
    }
}
