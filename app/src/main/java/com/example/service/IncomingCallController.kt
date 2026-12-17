package com.example.service

import android.Manifest
import android.app.ActivityOptions
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.Ringtone
import android.media.RingtoneManager
import android.media.ToneGenerator
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.model.JourneyEventDocument
import com.example.data.repository.JourneyRepository
import com.example.data.repository.UserPreferencesRepository
import com.example.location.LocationHelper
import com.example.receiver.IncomingCallActionReceiver
import com.example.ui.parent.IncomingCallActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Collections
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh

enum class CallPhase {
    RINGING,
    SPEAKING,
    ENDED,
}

data class IncomingCallUiState(
    val pairCode: String,
    val eventId: String,
    val childName: String,
    val stopName: String,
    val phase: CallPhase,
    val secondsRemaining: Int = 30,
    val spokenMessage: String,
    val audioStreamType: Int = AudioManager.STREAM_RING,
    val isDeviceAudioMuted: Boolean = false,
)

private data class CallAudioPlan(
    val audioUsage: Int,
    val streamType: Int,
    val isDeviceMuted: Boolean,
)

private data class QueuedCallEvent(
    val pairCode: String,
    val event: JourneyEventDocument,
)

object IncomingCallController {

    private const val TAG = "IncomingCallCtrl"
    private const val CALL_CHANNEL_ID = "reachcall_incoming_call_v5"
    private const val CALL_FALLBACK_CHANNEL_ID = "reachcall_incoming_call_bg_v2"
    private val LEGACY_CALL_CHANNEL_IDS = listOf(
        "reachcall_incoming_call",
        "reachcall_incoming_call_v2",
        "reachcall_incoming_call_v3",
        "reachcall_incoming_call_v4",
        "reachcall_incoming_call_bg_v1",
    )
    private const val CALL_NOTIFICATION_ID = 7102
    private const val STOP_CROSSING_CALL_DELAY_MILLIS = 5_000L
    private const val RING_TIMEOUT_SECONDS = 30
    private const val TTS_WATCHDOG_MILLIS = 18_000L
    private const val MAX_QUEUED_CALLS = 10

    private val controllerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val seenEventIds: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())
    private val scheduledEventIds: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())
    private val answeredEventIds: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())
    private val queueLock = Any()
    private val pendingCallQueue = ArrayDeque<QueuedCallEvent>()

    private val _callState = MutableStateFlow<IncomingCallUiState?>(null)
    val callState: StateFlow<IncomingCallUiState?> = _callState.asStateFlow()

    private var activeRingtone: Ringtone? = null
    private var ringtoneWatchJob: Job? = null
    private var mediaPlayer: MediaPlayer? = null
    @Volatile
    private var activeAudioTrack: AudioTrack? = null
    private var toneGenerator: ToneGenerator? = null
    private var backupToneJob: Job? = null
    private var vibrationJob: Job? = null
    private var vibrator: Vibrator? = null
    private var textToSpeech: TextToSpeech? = null
    private var ringTimeoutJob: Job? = null
    private var ttsWatchdogJob: Job? = null
    private var audioManager: AudioManager? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private const val WAKE_LOCK_TIMEOUT_MILLIS = 45_000L

    fun ensureCallNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            LEGACY_CALL_CHANNEL_IDS.forEach { oldId ->
                runCatching { nm.deleteNotificationChannel(oldId) }
            }
            if (nm.getNotificationChannel(CALL_CHANNEL_ID) == null) {
                val channel = NotificationChannel(
                    CALL_CHANNEL_ID,
                    context.getString(R.string.incoming_call_channel_name),
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = "High-priority incoming journey call alerts when your child crosses a stop."
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    setBypassDnd(true)
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0L, 500L, 180L, 500L)
                    // IncomingCallController drives continuous ringtone playback when foreground service is active
                    setSound(null, null)
                }
                nm.createNotificationChannel(channel)
            }
            if (nm.getNotificationChannel(CALL_FALLBACK_CHANNEL_ID) == null) {
                val ringtoneUri = resolveAlertAudioUri(context)
                    ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                val ringAttrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                val bgChannel = NotificationChannel(
                    CALL_FALLBACK_CHANNEL_ID,
                    context.getString(R.string.incoming_call_bg_channel_name),
                    NotificationManager.IMPORTANCE_HIGH,
                ).apply {
                    description = "System-rung call alerts when the parent app is closed in the background."
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    setBypassDnd(true)
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0L, 500L, 180L, 500L)
                    setSound(ringtoneUri, ringAttrs)
                }
                nm.createNotificationChannel(bgChannel)
            }
        }
    }

    fun startIncomingCall(
        context: Context,
        pairCode: String,
        event: JourneyEventDocument,
        delayMillis: Long = STOP_CROSSING_CALL_DELAY_MILLIS,
    ) {
        val appContext = context.applicationContext
        if (event.id.isBlank()) return
        controllerScope.launch {
            if (event.id in seenEventIds || !scheduledEventIds.add(event.id)) {
                Log.i(TAG, "Event ${event.id} already handled/scheduled in this session; skipping.")
                return@launch
            }
            if (delayMillis > 0L) {
                acquireWakeLock(appContext)
                delay(delayMillis)
            }
            scheduledEventIds.remove(event.id)
            if (event.id in seenEventIds) {
                Log.i(TAG, "Event ${event.id} already handled during delay; skipping.")
                return@launch
            }
            val current = _callState.value
            if (current != null && current.phase != CallPhase.ENDED) {
                val alreadyActive = current.eventId == event.id
                val alreadyQueued = synchronized(queueLock) {
                    if (alreadyActive || pendingCallQueue.any { it.event.id == event.id }) {
                        true
                    } else {
                        if (pendingCallQueue.size < MAX_QUEUED_CALLS) {
                            pendingCallQueue.addLast(QueuedCallEvent(pairCode, event))
                        }
                        false
                    }
                }
                if (!alreadyQueued) {
                    Log.i(TAG, "Queued incoming call ${event.id} behind active call ${current.eventId}.")
                }
                return@launch
            }
            beginCallOnMain(appContext, pairCode, event)
        }
    }

    /**
     * Suspends until the incoming call notification & ringing are posted on the main thread,
     * so a background BroadcastReceiver does not call pendingResult.finish() before delivery.
     */
    suspend fun triggerIncomingCallFromBackground(
        context: Context,
        pairCode: String,
        event: JourneyEventDocument,
        useSystemNotificationSound: Boolean,
    ) {
        val appContext = context.applicationContext
        if (event.id.isBlank()) return
        withContext(Dispatchers.Main.immediate) {
            if (event.id in seenEventIds) {
                Log.i(TAG, "Background event ${event.id} already seen in this session; skipping.")
                return@withContext
            }
            scheduledEventIds.remove(event.id)
            val current = _callState.value
            if (current != null && current.phase != CallPhase.ENDED) {
                synchronized(queueLock) {
                    if (current.eventId != event.id &&
                        pendingCallQueue.none { it.event.id == event.id } &&
                        pendingCallQueue.size < MAX_QUEUED_CALLS
                    ) {
                        pendingCallQueue.addLast(QueuedCallEvent(pairCode, event))
                    }
                }
                return@withContext
            }
            beginCallOnMain(
                appContext = appContext,
                pairCode = pairCode,
                event = event,
                useSystemNotificationSound = useSystemNotificationSound,
            )
        }
    }

    fun isEventSeenInSession(eventId: String): Boolean = eventId in seenEventIds

    private fun beginCallOnMain(
        appContext: Context,
        pairCode: String,
        event: JourneyEventDocument,
        useSystemNotificationSound: Boolean = false,
    ) {
        if (!seenEventIds.add(event.id)) {
            Log.i(TAG, "Event ${event.id} already handled/seen in this session; skipping.")
            return
        }

        val childName = event.childName.ifBlank { "Your child" }
        val stopName = event.stopName.ifBlank { "a stop" }
        val spokenMessage = appContext.getString(R.string.tts_arrival_message, childName, stopName)

        ensureCallNotificationChannel(appContext)
        stopRingtoneAndVibration()
        stopTts()
        acquireWakeLock(appContext)

        val audioPlan = resolveBestCallAudioPlan(appContext)
        _callState.value = IncomingCallUiState(
            pairCode = pairCode,
            eventId = event.id,
            childName = childName,
            stopName = stopName,
            phase = CallPhase.RINGING,
            secondsRemaining = RING_TIMEOUT_SECONDS,
            spokenMessage = spokenMessage,
            audioStreamType = audioPlan.streamType,
            isDeviceAudioMuted = audioPlan.isDeviceMuted,
        )

        if (!useSystemNotificationSound) {
            requestCallAudioFocus(appContext, isSpeech = false, ringAudioUsage = audioPlan.audioUsage)
            startRingtone(appContext, audioPlan)
        }
        startVibration(appContext)
        startRingTimeout(appContext, pairCode, event.id)
        postIncomingCallNotification(
            context = appContext,
            pairCode = pairCode,
            eventId = event.id,
            childName = childName,
            stopName = stopName,
            useSystemNotificationSound = useSystemNotificationSound,
        )
        tryLaunchIncomingCallActivity(appContext, pairCode, event.id, childName, stopName)
    }

    fun ensureRingingFeedbackOnForeground(context: Context) {
        val state = _callState.value ?: return
        if (state.phase != CallPhase.RINGING) return
        val appContext = context.applicationContext
        if (vibrationJob?.isActive != true) {
            startVibration(appContext)
        }
        val audioActive = (runCatching { mediaPlayer?.isPlaying == true }.getOrDefault(false)) ||
            (runCatching { activeRingtone?.isPlaying == true }.getOrDefault(false)) ||
            (backupToneJob?.isActive == true) ||
            (ringtoneWatchJob?.isActive == true)
        if (!audioActive) {
            val plan = resolveBestCallAudioPlan(appContext)
            startRingtone(appContext, plan)
        }
    }

    private fun tryLaunchIncomingCallActivity(
        appContext: Context,
        pairCode: String,
        eventId: String,
        childName: String,
        stopName: String,
    ) {
        runCatching {
            val intent = IncomingCallActivity.createIntent(
                context = appContext,
                pairCode = pairCode,
                eventId = eventId,
                childName = childName,
                stopName = stopName,
                autoAnswer = false,
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val options = ActivityOptions.makeBasic().apply {
                    pendingIntentBackgroundActivityStartMode =
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                }
                appContext.startActivity(intent, options.toBundle())
            } else {
                appContext.startActivity(intent)
            }
        }.onFailure { e ->
            Log.d(TAG, "Direct activity popup deferred to heads-up/full-screen notification: ${e.message}")
        }
    }

    fun answerCall(
        context: Context,
        pairCode: String? = null,
        eventId: String? = null,
        childName: String? = null,
        stopName: String? = null,
    ) {
        val appContext = context.applicationContext
        controllerScope.launch {
            val existing = _callState.value
            val activePairCode = existing?.pairCode ?: pairCode.orEmpty()
            val activeEventId = existing?.eventId ?: eventId.orEmpty()
            if (activePairCode.isBlank() || activeEventId.isBlank()) {
                return@launch
            }
            if (existing?.phase == CallPhase.SPEAKING) {
                return@launch
            }

            val resolvedChild = existing?.childName ?: childName?.ifBlank { null } ?: "Your child"
            val resolvedStop = existing?.stopName ?: stopName?.ifBlank { null } ?: "a stop"
            val message = existing?.spokenMessage ?: appContext.getString(
                R.string.tts_arrival_message,
                resolvedChild,
                resolvedStop,
            )

            ringTimeoutJob?.cancel()
            ringTimeoutJob = null
            stopRingtoneAndVibration()
            cancelIncomingCallNotification(appContext)
            acquireWakeLock(appContext)
            requestCallAudioFocus(appContext, isSpeech = true)

            val am = appContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            val mediaMuted = (am?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 1) == 0

            _callState.value = IncomingCallUiState(
                pairCode = activePairCode,
                eventId = activeEventId,
                childName = resolvedChild,
                stopName = resolvedStop,
                phase = CallPhase.SPEAKING,
                secondsRemaining = 0,
                spokenMessage = message,
                audioStreamType = AudioManager.STREAM_MUSIC,
                isDeviceAudioMuted = mediaMuted,
            )

            answeredEventIds.add(activeEventId)
            seenEventIds.add(activeEventId)
            controllerScope.launch(Dispatchers.IO) {
                val prefsRepo = UserPreferencesRepository(appContext)
                prefsRepo.markEventLocallyHandled(activeEventId)
                val result = JourneyRepository(appContext).markEventHandledOnce(
                    context = appContext,
                    pairCode = activePairCode,
                    eventId = activeEventId,
                    callStatus = "ANSWERED",
                )
                if (result.isFailure) {
                    prefsRepo.enqueuePendingHandledEvent(activePairCode, activeEventId, "ANSWERED")
                }
            }

            speakUpdateWithTts(appContext, activePairCode, activeEventId, message)
        }
    }

    fun declineOrHangUp(
        context: Context,
        pairCodeOverride: String? = null,
        eventIdOverride: String? = null,
        isTimeout: Boolean = false,
    ) {
        val appContext = context.applicationContext
        controllerScope.launch {
            val current = _callState.value
            val pairCode = current?.pairCode ?: pairCodeOverride.orEmpty()
            val eventId = current?.eventId ?: eventIdOverride.orEmpty()
            val wasAnswered = (eventId in answeredEventIds) || (current?.phase == CallPhase.SPEAKING)
            val outcomeStatus = when {
                wasAnswered -> "ANSWERED"
                isTimeout -> "MISSED"
                else -> "DECLINED"
            }

            ringTimeoutJob?.cancel()
            ringTimeoutJob = null
            ttsWatchdogJob?.cancel()
            ttsWatchdogJob = null
            stopRingtoneAndVibration()
            stopTts()
            abandonCallAudioFocus()
            releaseWakeLock()
            cancelIncomingCallNotification(appContext)

            if (pairCode.isNotBlank() && eventId.isNotBlank()) {
                seenEventIds.add(eventId)
                controllerScope.launch(Dispatchers.IO) {
                    val prefsRepo = UserPreferencesRepository(appContext)
                    prefsRepo.markEventLocallyHandled(eventId)
                    val result = JourneyRepository(appContext).markEventHandledOnce(
                        context = appContext,
                        pairCode = pairCode,
                        eventId = eventId,
                        callStatus = outcomeStatus,
                    )
                    if (result.isFailure) {
                        prefsRepo.enqueuePendingHandledEvent(pairCode, eventId, outcomeStatus)
                    }
                }
            }

            val nextQueued = synchronized(queueLock) {
                while (true) {
                    val candidate = pendingCallQueue.removeFirstOrNull() ?: return@synchronized null
                    if (candidate.event.id !in seenEventIds) {
                        return@synchronized candidate
                    }
                }
                @Suppress("UNREACHABLE_CODE")
                null
            }

            if (nextQueued != null) {
                beginCallOnMain(appContext, nextQueued.pairCode, nextQueued.event)
            } else if (current != null && current.phase != CallPhase.ENDED) {
                _callState.value = current.copy(phase = CallPhase.ENDED)
            } else {
                _callState.value = null
            }
        }
    }

    fun acknowledgeUiClosed() {
        if (_callState.value?.phase == CallPhase.ENDED) {
            _callState.value = null
        }
    }

    fun resetSessionHistory() {
        seenEventIds.clear()
        scheduledEventIds.clear()
        answeredEventIds.clear()
        synchronized(queueLock) {
            pendingCallQueue.clear()
        }
    }

    private fun startRingTimeout(context: Context, pairCode: String, eventId: String) {
        ringTimeoutJob?.cancel()
        ringTimeoutJob = controllerScope.launch {
            for (remaining in RING_TIMEOUT_SECONDS downTo 1) {
                val state = _callState.value
                if (state == null || state.eventId != eventId || state.phase != CallPhase.RINGING) {
                    return@launch
                }
                _callState.value = state.copy(secondsRemaining = remaining)
                delay(1_000L)
            }
            val current = _callState.value
            if (current != null && current.eventId == eventId && current.phase == CallPhase.RINGING) {
                Log.i(TAG, "Unanswered call timed out after 30s; marking event $eventId missed.")
                declineOrHangUp(context, pairCode, eventId, isTimeout = true)
            }
        }
    }

    private fun speakUpdateWithTts(
        context: Context,
        pairCode: String,
        eventId: String,
        message: String,
    ) {
        stopTts()
        ttsWatchdogJob?.cancel()
        ttsWatchdogJob = controllerScope.launch {
            delay(TTS_WATCHDOG_MILLIS)
            val current = _callState.value
            if (current != null && current.eventId == eventId && current.phase == CallPhase.SPEAKING) {
                Log.w(TAG, "TTS safety timeout reached for $eventId; finishing call.")
                declineOrHangUp(context, pairCode, eventId)
            }
        }

        var engine: TextToSpeech? = null
        engine = TextToSpeech(context) { status ->
            if (status != TextToSpeech.SUCCESS) {
                Log.w(TAG, "TextToSpeech init failed ($status); ending call.")
                controllerScope.launch { declineOrHangUp(context, pairCode, eventId) }
                return@TextToSpeech
            }
            val tts = engine ?: return@TextToSpeech
            val localeResult = tts.setLanguage(Locale.ENGLISH)
            if (localeResult == TextToSpeech.LANG_MISSING_DATA || localeResult == TextToSpeech.LANG_NOT_SUPPORTED) {
                tts.setLanguage(Locale.US)
            }
            tts.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            tts.setSpeechRate(0.95f)

            val utteranceId = "reachcall_$eventId"
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit

                override fun onDone(utteranceId: String?) {
                    controllerScope.launch {
                        delay(450L)
                        declineOrHangUp(context, pairCode, eventId)
                    }
                }

                @Deprecated("Deprecated in API 21")
                override fun onError(utteranceId: String?) {
                    controllerScope.launch {
                        declineOrHangUp(context, pairCode, eventId)
                    }
                }

                override fun onError(utteranceId: String?, errorCode: Int) {
                    controllerScope.launch {
                        declineOrHangUp(context, pairCode, eventId)
                    }
                }
            })

            val speakStatus = tts.speak(message, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
            if (speakStatus == TextToSpeech.ERROR) {
                controllerScope.launch {
                    declineOrHangUp(context, pairCode, eventId)
                }
            }
        }
        textToSpeech = engine
    }

    private fun postIncomingCallNotification(
        context: Context,
        pairCode: String,
        eventId: String,
        childName: String,
        stopName: String,
        useSystemNotificationSound: Boolean = false,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            Log.w(TAG, "POST_NOTIFICATIONS missing; cannot post incoming call notification.")
            return
        }

        val fullScreenIntent = IncomingCallActivity.createIntent(
            context = context,
            pairCode = pairCode,
            eventId = eventId,
            childName = childName,
            stopName = stopName,
            autoAnswer = false,
        )
        val activityOptionsBundle = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ActivityOptions.makeBasic().apply {
                setPendingIntentCreatorBackgroundActivityStartMode(
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                )
            }.toBundle()
        } else {
            null
        }
        val fullScreenPendingIntent = PendingIntent.getActivity(
            context,
            7101,
            fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            activityOptionsBundle,
        )

        val answerIntent = IncomingCallActivity.createIntent(
            context = context,
            pairCode = pairCode,
            eventId = eventId,
            childName = childName,
            stopName = stopName,
            autoAnswer = true,
        )
        val answerPendingIntent = PendingIntent.getActivity(
            context,
            7103,
            answerIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            activityOptionsBundle,
        )

        val declineIntent = Intent(context, IncomingCallActionReceiver::class.java).apply {
            action = IncomingCallActionReceiver.ACTION_DECLINE_CALL
            putExtra(IncomingCallActionReceiver.EXTRA_PAIR_CODE, pairCode)
            putExtra(IncomingCallActionReceiver.EXTRA_EVENT_ID, eventId)
        }
        val declinePendingIntent = PendingIntent.getBroadcast(
            context,
            7104,
            declineIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val callerPerson = Person.Builder()
            .setName(childName)
            .setImportant(true)
            .build()

        val channelId = if (useSystemNotificationSound) CALL_FALLBACK_CHANNEL_ID else CALL_CHANNEL_ID
        val builder = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(R.drawable.ic_stat_reachcall)
            .setContentTitle(context.getString(R.string.incoming_call_title))
            .setContentText("$childName crossed $stopName")
            .setSubText(childName)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setTimeoutAfter(RING_TIMEOUT_SECONDS * 1000L)
            .setContentIntent(fullScreenPendingIntent)
            .addPerson(callerPerson)
            .setStyle(
                NotificationCompat.CallStyle.forIncomingCall(
                    callerPerson,
                    declinePendingIntent,
                    answerPendingIntent,
                )
            )
            .setFullScreenIntent(fullScreenPendingIntent, true)

        val notification = builder.build().apply {
            if (useSystemNotificationSound) {
                flags = flags or Notification.FLAG_INSISTENT
            }
        }
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.notify(CALL_NOTIFICATION_ID, notification)
    }

    private fun cancelIncomingCallNotification(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.cancel(CALL_NOTIFICATION_ID)
    }

    private fun resolveBestCallAudioPlan(context: Context): CallAudioPlan {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val ringVol = am?.getStreamVolume(AudioManager.STREAM_RING) ?: 1
        val alarmVol = am?.getStreamVolume(AudioManager.STREAM_ALARM) ?: 1
        val musicVol = am?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 1
        val ringerNormal = am == null || am.ringerMode == AudioManager.RINGER_MODE_NORMAL
        val dndActive = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && nm != null &&
            nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL &&
            nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN
        val isEmulator = LocationHelper.isProbablyEmulator()

        val usage = when {
            isEmulator && musicVol > 0 -> AudioAttributes.USAGE_MEDIA
            isEmulator && alarmVol > 0 -> AudioAttributes.USAGE_ALARM
            isEmulator -> AudioAttributes.USAGE_MEDIA
            ringerNormal && ringVol > 0 && !dndActive -> AudioAttributes.USAGE_NOTIFICATION_RINGTONE
            alarmVol > 0 -> AudioAttributes.USAGE_ALARM
            musicVol > 0 -> AudioAttributes.USAGE_MEDIA
            else -> AudioAttributes.USAGE_MEDIA
        }
        val streamType = when (usage) {
            AudioAttributes.USAGE_MEDIA -> AudioManager.STREAM_MUSIC
            AudioAttributes.USAGE_ALARM -> AudioManager.STREAM_ALARM
            else -> AudioManager.STREAM_RING
        }
        val isMuted = if (isEmulator) {
            musicVol == 0 && alarmVol == 0
        } else {
            (!ringerNormal || dndActive || ringVol == 0) && alarmVol == 0 && musicVol == 0
        }
        Log.i(
            TAG,
            "Audio plan: emu=$isEmulator, usage=$usage, ringVol=$ringVol, alarmVol=$alarmVol, musicVol=$musicVol, ringerNormal=$ringerNormal, dnd=$dndActive",
        )
        return CallAudioPlan(
            audioUsage = usage,
            streamType = streamType,
            isDeviceMuted = isMuted,
        )
    }

    private fun resolveAlertAudioUri(context: Context): Uri? {
        val types = intArrayOf(
            RingtoneManager.TYPE_RINGTONE,
            RingtoneManager.TYPE_ALARM,
            RingtoneManager.TYPE_NOTIFICATION,
        )
        for (type in types) {
            val actual = runCatching {
                RingtoneManager.getActualDefaultRingtoneUri(context, type)
            }.getOrNull()
            if (actual != null) {
                return actual
            }
        }
        return null
    }

    private fun startRingtone(context: Context, audioPlan: CallAudioPlan) {
        val audioAttrs = AudioAttributes.Builder()
            .setUsage(audioPlan.audioUsage)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        ringtoneWatchJob?.cancel()
        ringtoneWatchJob = controllerScope.launch {
            var activePlayer = tryPrepareAndStartBundledMediaPlayer(context, audioAttrs)
            if (activePlayer == null) {
                val uri = resolveAlertAudioUri(context)
                if (uri != null) {
                    activePlayer = tryPrepareAndStartMediaPlayer(context, uri, audioAttrs)
                }
            }

            if (activePlayer != null) {
                while (isActive && _callState.value?.phase == CallPhase.RINGING && mediaPlayer === activePlayer) {
                    delay(1_000L)
                    val stillPlaying = runCatching { activePlayer.isPlaying }.getOrDefault(false)
                    if (!stillPlaying && _callState.value?.phase == CallPhase.RINGING) {
                        val resumed = runCatching {
                            activePlayer.start()
                            activePlayer.isPlaying
                        }.getOrDefault(false)
                        if (!resumed) {
                            Log.w(TAG, "MediaPlayer stopped during RINGING; switching to backup PCM ringer.")
                            runCatching { activePlayer.release() }
                            if (mediaPlayer === activePlayer) mediaPlayer = null
                            startBackupToneRinger(audioPlan.audioUsage)
                            return@launch
                        }
                    }
                }
                return@launch
            }

            val uri = resolveAlertAudioUri(context)
            val systemRingtoneStarted = if (uri != null) {
                tryStartSystemRingtone(context, uri, audioAttrs)
            } else {
                false
            }
            if (!systemRingtoneStarted && _callState.value?.phase == CallPhase.RINGING) {
                startBackupToneRinger(audioPlan.audioUsage)
            }
        }
    }

    private suspend fun tryPrepareAndStartBundledMediaPlayer(
        context: Context,
        audioAttrs: AudioAttributes,
    ): MediaPlayer? {
        val preparedPlayer = withContext(Dispatchers.IO) {
            runCatching {
                val mp = MediaPlayer()
                mp.setAudioAttributes(audioAttrs)
                context.resources.openRawResourceFd(R.raw.reachcall_ringtone).use { afd ->
                    mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                }
                mp.isLooping = true
                mp.setVolume(1.0f, 1.0f)
                mp.prepare()
                mp
            }.onFailure { e ->
                Log.w(TAG, "Unable to prepare bundled reachcall_ringtone: ${e.message}")
            }.getOrNull()
        } ?: return null

        return startPreparedMediaPlayer(preparedPlayer, audioAttrs)
    }

    private suspend fun tryPrepareAndStartMediaPlayer(
        context: Context,
        uri: Uri,
        audioAttrs: AudioAttributes,
    ): MediaPlayer? {
        val preparedPlayer = withContext(Dispatchers.IO) {
            runCatching {
                MediaPlayer().apply {
                    setAudioAttributes(audioAttrs)
                    setDataSource(context, uri)
                    isLooping = true
                    setVolume(1.0f, 1.0f)
                    prepare()
                }
            }.onFailure { e ->
                Log.w(TAG, "MediaPlayer unable to open ringtone URI ($uri): ${e.message}")
            }.getOrNull()
        } ?: return null

        return startPreparedMediaPlayer(preparedPlayer, audioAttrs)
    }

    private fun startPreparedMediaPlayer(
        preparedPlayer: MediaPlayer,
        audioAttrs: AudioAttributes,
    ): MediaPlayer? {
        if (_callState.value?.phase != CallPhase.RINGING) {
            runCatching { preparedPlayer.release() }
            return null
        }

        return runCatching {
            preparedPlayer.setOnErrorListener { mp, _, _ ->
                runCatching { mp.release() }
                if (mediaPlayer === mp) mediaPlayer = null
                startBackupToneRinger(audioAttrs.usage)
                true
            }
            mediaPlayer = preparedPlayer
            preparedPlayer.start()
            if (preparedPlayer.isPlaying) {
                preparedPlayer
            } else {
                runCatching { preparedPlayer.release() }
                if (mediaPlayer === preparedPlayer) mediaPlayer = null
                null
            }
        }.onFailure { e ->
            Log.w(TAG, "MediaPlayer start failed: ${e.message}")
            runCatching { preparedPlayer.release() }
            if (mediaPlayer === preparedPlayer) mediaPlayer = null
        }.getOrNull()
    }

    private suspend fun tryStartSystemRingtone(
        context: Context,
        uri: Uri,
        audioAttrs: AudioAttributes,
    ): Boolean {
        val ringtone = runCatching { RingtoneManager.getRingtone(context, uri) }.getOrNull()
            ?: return false
        val started = runCatching {
            ringtone.audioAttributes = audioAttrs
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                ringtone.isLooping = true
            }
            ringtone.play()
            true
        }.getOrDefault(false)

        if (!started || _callState.value?.phase != CallPhase.RINGING) {
            runCatching { ringtone.stop() }
            return false
        }

        activeRingtone = ringtone
        delay(800L)
        while (_callState.value?.phase == CallPhase.RINGING && activeRingtone === ringtone) {
            if (!ringtone.isPlaying) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
                    val replayed = runCatching { ringtone.play() }.isSuccess
                    if (!replayed) break
                } else {
                    Log.w(TAG, "System Ringtone stopped; falling back to backup ringer.")
                    runCatching { ringtone.stop() }
                    if (activeRingtone === ringtone) activeRingtone = null
                    startBackupToneRinger(audioAttrs.usage)
                    return true
                }
            }
            delay(1_200L)
        }
        return true
    }

    private fun startBackupToneRinger(audioUsage: Int = AudioAttributes.USAGE_MEDIA) {
        if (backupToneJob?.isActive == true) return
        val audioAttrs = AudioAttributes.Builder()
            .setUsage(audioUsage)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()
        val streamType = when (audioUsage) {
            AudioAttributes.USAGE_MEDIA -> AudioManager.STREAM_MUSIC
            AudioAttributes.USAGE_ALARM -> AudioManager.STREAM_ALARM
            else -> AudioManager.STREAM_RING
        }

        backupToneJob = controllerScope.launch {
            val playedAudioTrack = withContext(Dispatchers.IO) {
                runCatching {
                    val sampleRate = 22_050
                    val pcmLoop = buildRingtonePcmLoop(sampleRate)
                    val minBufBytes = AudioTrack.getMinBufferSize(
                        sampleRate,
                        AudioFormat.CHANNEL_OUT_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                    ).coerceAtLeast(4096)

                    val track = AudioTrack.Builder()
                        .setAudioAttributes(audioAttrs)
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(sampleRate)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build()
                        )
                        .setBufferSizeInBytes(minBufBytes)
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .build()

                    if (!isActive || _callState.value?.phase != CallPhase.RINGING) {
                        runCatching { track.release() }
                        return@withContext false
                    }

                    activeAudioTrack = track
                    track.play()
                    var offset = 0
                    val chunkSize = 2048
                    try {
                        while (isActive && _callState.value?.phase == CallPhase.RINGING) {
                            val remaining = pcmLoop.size - offset
                            val toWrite = minOf(chunkSize, remaining)
                            val written = track.write(pcmLoop, offset, toWrite, AudioTrack.WRITE_BLOCKING)
                            if (written < 0) {
                                break
                            }
                            offset += written
                            if (offset >= pcmLoop.size) {
                                offset = 0
                            }
                        }
                    } finally {
                        runCatching {
                            track.pause()
                            track.flush()
                            track.stop()
                            track.release()
                        }
                        if (activeAudioTrack === track) {
                            activeAudioTrack = null
                        }
                    }
                    true
                }.onFailure { e ->
                    Log.w(TAG, "AudioTrack backup ringer failed: ${e.message}")
                }.getOrDefault(false)
            }

            if (playedAudioTrack || _callState.value?.phase != CallPhase.RINGING) {
                return@launch
            }

            val generator = runCatching { ToneGenerator(streamType, 100) }.getOrNull()
                ?: runCatching { ToneGenerator(AudioManager.STREAM_MUSIC, 100) }.getOrNull()
                ?: return@launch
            toneGenerator = generator
            try {
                while (isActive && _callState.value?.phase == CallPhase.RINGING) {
                    runCatching { generator.startTone(ToneGenerator.TONE_SUP_RINGTONE, 1000) }
                    delay(1_600L)
                }
            } finally {
                runCatching {
                    generator.stopTone()
                    generator.release()
                }
                if (toneGenerator === generator) {
                    toneGenerator = null
                }
            }
        }
    }

    internal fun buildRingtonePcmLoop(sampleRate: Int): ShortArray =
        synthesizeReachCallRingtonePcm(sampleRate)

    private fun acquireWakeLock(context: Context) {
        try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            val existing = wakeLock
            if (existing != null && existing.isHeld) {
                existing.acquire(WAKE_LOCK_TIMEOUT_MILLIS)
                return
            }
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ReachCall:IncomingCallAlert").apply {
                setReferenceCounted(false)
                acquire(WAKE_LOCK_TIMEOUT_MILLIS)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to acquire partial wake lock", e)
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        } finally {
            wakeLock = null
        }
    }

    private fun requestCallAudioFocus(
        context: Context,
        isSpeech: Boolean,
        ringAudioUsage: Int = AudioAttributes.USAGE_NOTIFICATION_RINGTONE,
    ) {
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            audioManager = am
            abandonCallAudioFocus()
            val usage = if (isSpeech) AudioAttributes.USAGE_MEDIA else ringAudioUsage
            val attrs = AudioAttributes.Builder()
                .setUsage(usage)
                .setContentType(if (isSpeech) AudioAttributes.CONTENT_TYPE_SPEECH else AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(attrs)
                    .setAcceptsDelayedFocusGain(false)
                    .build()
                audioFocusRequest = request
                am.requestAudioFocus(request)
            } else {
                val stream = when (usage) {
                    AudioAttributes.USAGE_MEDIA -> AudioManager.STREAM_MUSIC
                    AudioAttributes.USAGE_ALARM -> AudioManager.STREAM_ALARM
                    else -> AudioManager.STREAM_RING
                }
                @Suppress("DEPRECATION")
                am.requestAudioFocus(null, stream, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to request audio focus", e)
        }
    }

    private fun abandonCallAudioFocus() {
        try {
            val am = audioManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { am.abandonAudioFocusRequest(it) }
                audioFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(null)
            }
        } catch (_: Exception) {
        }
    }

    private fun startVibration(context: Context) {
        val vib = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to access Vibrator", e)
            null
        }
        if (vib?.hasVibrator() != true) {
            Log.i(TAG, "Device reports no hardware vibrator.")
            return
        }
        vibrator = vib
        vibrationJob?.cancel()
        vibrationJob = controllerScope.launch {
            try {
                while (isActive && _callState.value?.phase == CallPhase.RINGING) {
                    vibrateSinglePulse(vib, 520L)
                    delay(700L)
                    if (!isActive || _callState.value?.phase != CallPhase.RINGING) break
                    vibrateSinglePulse(vib, 520L)
                    delay(1_980L)
                }
            } finally {
                runCatching { vib.cancel() }
            }
        }
    }

    private fun vibrateSinglePulse(vib: Vibrator, durationMillis: Long) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val amp = if (vib.hasAmplitudeControl()) 255 else VibrationEffect.DEFAULT_AMPLITUDE
                val effect = VibrationEffect.createOneShot(durationMillis, amp)
                // USAGE_ALARM ensures attentional haptics work reliably from background or when ring vibration is lowered
                val attrs = VibrationAttributes.Builder()
                    .setUsage(VibrationAttributes.USAGE_ALARM)
                    .build()
                vib.vibrate(effect, attrs)
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val amp = if (vib.hasAmplitudeControl()) 255 else VibrationEffect.DEFAULT_AMPLITUDE
                val effect = VibrationEffect.createOneShot(durationMillis, amp)
                val audioAttrs = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                @Suppress("DEPRECATION")
                vib.vibrate(effect, audioAttrs)
            } else {
                @Suppress("DEPRECATION")
                vib.vibrate(durationMillis)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to trigger incoming call vibration pulse", e)
        }
    }

    private fun stopRingtoneAndVibration() {
        ringtoneWatchJob?.cancel()
        ringtoneWatchJob = null
        backupToneJob?.cancel()
        backupToneJob = null
        vibrationJob?.cancel()
        vibrationJob = null
        runCatching { activeAudioTrack?.pause() }
        try {
            activeRingtone?.stop()
        } catch (_: Exception) {
        } finally {
            activeRingtone = null
        }
        try {
            toneGenerator?.let {
                it.stopTone()
                it.release()
            }
        } catch (_: Exception) {
        } finally {
            toneGenerator = null
        }
        try {
            mediaPlayer?.let {
                if (it.isPlaying) it.stop()
                it.release()
            }
        } catch (_: Exception) {
        } finally {
            mediaPlayer = null
        }
        try {
            vibrator?.cancel()
        } catch (_: Exception) {
        } finally {
            vibrator = null
        }
    }

    private fun stopTts() {
        try {
            textToSpeech?.stop()
            textToSpeech?.shutdown()
        } catch (_: Exception) {
        } finally {
            textToSpeech = null
        }
    }
}

internal fun synthesizeReachCallRingtonePcm(sampleRate: Int): ShortArray {
    val totalSamples = (sampleRate * 3.2).toInt()
    val mix = DoubleArray(totalSamples)
    val notes = arrayOf(
        // (startSec, durSec, freqHz, gain, decayRate)
        doubleArrayOf(0.00, 1.05, 293.66, 0.16, 2.2),
        doubleArrayOf(0.00, 1.05, 440.00, 0.12, 2.4),
        doubleArrayOf(1.15, 1.35, 369.99, 0.14, 2.0),
        doubleArrayOf(1.15, 1.35, 440.00, 0.12, 2.0),
        doubleArrayOf(0.00, 0.55, 587.33, 0.48, 5.5),
        doubleArrayOf(0.16, 0.55, 739.99, 0.48, 5.5),
        doubleArrayOf(0.32, 0.60, 880.00, 0.52, 5.0),
        doubleArrayOf(0.48, 0.78, 1318.51, 0.56, 3.8),
        doubleArrayOf(0.70, 0.65, 1174.66, 0.44, 4.5),
        doubleArrayOf(1.15, 0.50, 880.00, 0.48, 5.5),
        doubleArrayOf(1.31, 0.50, 987.77, 0.48, 5.5),
        doubleArrayOf(1.47, 0.60, 1174.66, 0.54, 4.8),
        doubleArrayOf(1.63, 0.95, 1479.98, 0.58, 3.1),
    )
    val fadeTailSamples = (0.025 * sampleRate).toInt().coerceAtLeast(1)
    for (note in notes) {
        val start = note[0]
        val ndur = note[1]
        val freq = note[2]
        val gain = note[3]
        val decay = note[4]
        val i0 = (start * sampleRate).toInt()
        val i1 = minOf(totalSamples, ((start + ndur) * sampleRate).toInt())
        for (i in i0 until i1) {
            val dt = (i - i0).toDouble() / sampleRate
            val attack = if (dt >= 0.005) 1.0 else (dt / 0.005)
            val rem = i1 - i
            val tailFade = if (rem >= fadeTailSamples) 1.0 else (rem.toDouble() / fadeTailSamples)
            val env = attack * tailFade * exp(-decay * dt)
            val s = 0.58 * sin(2.0 * PI * freq * dt) +
                0.14 * sin(2.0 * PI * (freq * 1.0025) * dt) +
                0.20 * exp(-decay * 0.8 * dt) * sin(2.0 * PI * (freq * 2.0) * dt) +
                0.08 * exp(-decay * 2.2 * dt) * sin(2.0 * PI * (freq * 3.0) * dt)
            mix[i] += gain * env * s
        }
    }
    val peak = mix.maxOfOrNull { abs(it) }?.takeIf { it > 0.0 } ?: 1.0
    val scale = 0.90 / peak
    val samples = ShortArray(totalSamples)
    for (i in 0 until totalSamples) {
        val v = tanh(mix[i] * scale * 1.15).coerceIn(-0.95, 0.95)
        samples[i] = (v * Short.MAX_VALUE).toInt().toShort()
    }
    return samples
}
