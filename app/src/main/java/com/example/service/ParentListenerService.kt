package com.example.service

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
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.data.repository.JourneyRepository
import com.example.data.repository.UserPreferencesRepository
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class ParentListenerService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var prefsRepository: UserPreferencesRepository
    private lateinit var journeyRepository: JourneyRepository

    private var listenerJob: Job? = null
    private var activePairCode: String? = null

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

        val notification = buildListeningNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        val providedPairCode = intent?.getStringExtra(EXTRA_PAIR_CODE).orEmpty()
        serviceScope.launch {
            val prefs = prefsRepository.preferences.first()
            val pairCode = providedPairCode.ifBlank { prefs.activePairCode.orEmpty() }
            if (pairCode.isBlank()) {
                Log.w(TAG, "No pair code found for ParentListenerService; stopping.")
                stopListeningAndSelf()
                return@launch
            }
            prefsRepository.setParentListeningActive(true)
            attachEventsListener(pairCode)
        }

        return START_STICKY
    }

    private fun attachEventsListener(pairCode: String) {
        if (activePairCode == pairCode && listenerJob?.isActive == true) {
            return
        }
        activePairCode = pairCode
        listenerJob?.cancel()
        listenerJob = serviceScope.launch {
            val uid = Firebase.auth.currentUser?.uid
            if (uid.isNullOrBlank()) {
                Log.w(TAG, "User not signed in; cannot attach parent events listener.")
                stopListeningAndSelf()
                return@launch
            }
            journeyRepository.observeUnhandledParentEvents(pairCode)
                .catch { error ->
                    Log.e(TAG, "Error listening to unhandled events for $pairCode", error)
                }
                .collect { unhandledEvents ->
                    val nextEvent = unhandledEvents.firstOrNull()
                    if (nextEvent != null) {
                        IncomingCallController.startIncomingCall(
                            context = applicationContext,
                            pairCode = pairCode,
                            event = nextEvent,
                        )
                    }
                }
        }
    }

    private fun stopListeningAndSelf() {
        listenerJob?.cancel()
        listenerJob = null
        activePairCode = null
        serviceScope.launch {
            prefsRepository.setParentListeningActive(false)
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
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.parent_listening_notification_title))
            .setContentText(getString(R.string.parent_listening_notification_text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(contentPendingIntent)
            .build()
    }

    override fun onDestroy() {
        listenerJob?.cancel()
        serviceScope.launch {
            prefsRepository.setParentListeningActive(false)
            serviceScope.cancel()
        }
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

        fun start(context: Context, pairCode: String) {
            val appContext = context.applicationContext
            val intent = Intent(appContext, ParentListenerService::class.java).apply {
                action = ACTION_START_LISTENING
                putExtra(EXTRA_PAIR_CODE, pairCode)
            }
            ContextCompat.startForegroundService(appContext, intent)
        }

        fun stop(context: Context) {
            val appContext = context.applicationContext
            val intent = Intent(appContext, ParentListenerService::class.java).apply {
                action = ACTION_STOP_LISTENING
            }
            appContext.stopService(intent)
        }
    }
}
