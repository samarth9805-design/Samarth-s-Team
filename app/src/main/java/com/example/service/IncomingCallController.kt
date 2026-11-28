package com.example.service

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.R
import com.example.data.model.JourneyEventDocument
import com.example.data.repository.JourneyRepository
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
import kotlinx.coroutines.launch
import java.util.Collections
import java.util.Locale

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
)

object IncomingCallController {

    private const val TAG = "IncomingCallCtrl"
    private const val CALL_CHANNEL_ID = "reachcall_incoming_call"
    private const val CALL_NOTIFICATION_ID = 7102
    private const val RING_TIMEOUT_SECONDS = 30
    private const val TTS_WATCHDOG_MILLIS = 18_000L

    private val controllerScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val seenEventIds: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    private val _callState = MutableStateFlow<IncomingCallUiState?>(null)
    val callState: StateFlow<IncomingCallUiState?> = _callState.asStateFlow()

    private var mediaPlayer: MediaPlayer? = null
    private var vibrator: Vibrator? = null
    private var textToSpeech: TextToSpeech? = null
    private var ringTimeoutJob: Job? = null
    private var ttsWatchdogJob: Job? = null

    fun ensureCallNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            val existing = nm.getNotificationChannel(CALL_CHANNEL_ID)
            if (existing != null) return

            val channel = NotificationChannel(
                CALL_CHANNEL_ID,
                context.getString(R.string.incoming_call_channel_name),
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "High-priority incoming journey call alerts when your child crosses a stop."
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                // Controller handles looping ringtone & vibration cleanly for 30s or until answered
                setSound(null, null)
                enableVibration(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    fun startIncomingCall(
        context: Context,
        pairCode: String,
        event: JourneyEventDocument,
    ) {
        val appContext = context.applicationContext
        if (event.id.isBlank()) return
        val current = _callState.value
        if (current != null && current.phase != CallPhase.ENDED) {
            Log.i(TAG, "Ignoring event ${event.id} while another call (${current.eventId}) is active.")
            return
        }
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

        _callState.value = IncomingCallUiState(
            pairCode = pairCode,
            eventId = event.id,
            childName = childName,
            stopName = stopName,
            phase = CallPhase.RINGING,
            secondsRemaining = RING_TIMEOUT_SECONDS,
            spokenMessage = spokenMessage,
        )

        startRingtone(appContext)
        startVibration(appContext)
        startRingTimeout(appContext, pairCode, event.id)
        postIncomingCallNotification(appContext, pairCode, event.id, childName, stopName)
    }

    fun answerCall(
        context: Context,
        pairCode: String? = null,
        eventId: String? = null,
        childName: String? = null,
        stopName: String? = null,
    ) {
        val appContext = context.applicationContext
        val existing = _callState.value
        val activePairCode = existing?.pairCode ?: pairCode.orEmpty()
        val activeEventId = existing?.eventId ?: eventId.orEmpty()
        if (activePairCode.isBlank() || activeEventId.isBlank()) {
            return
        }
        if (existing?.phase == CallPhase.SPEAKING) {
            return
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

        _callState.value = IncomingCallUiState(
            pairCode = activePairCode,
            eventId = activeEventId,
            childName = resolvedChild,
            stopName = resolvedStop,
            phase = CallPhase.SPEAKING,
            secondsRemaining = 0,
            spokenMessage = message,
        )

        speakUpdateWithTts(appContext, activePairCode, activeEventId, message)
    }

    fun declineOrHangUp(
        context: Context,
        pairCodeOverride: String? = null,
        eventIdOverride: String? = null,
    ) {
        val appContext = context.applicationContext
        val current = _callState.value
        val pairCode = current?.pairCode ?: pairCodeOverride.orEmpty()
        val eventId = current?.eventId ?: eventIdOverride.orEmpty()

        ringTimeoutJob?.cancel()
        ringTimeoutJob = null
        ttsWatchdogJob?.cancel()
        ttsWatchdogJob = null
        stopRingtoneAndVibration()
        stopTts()
        cancelIncomingCallNotification(appContext)

        if (current != null && current.phase != CallPhase.ENDED) {
            _callState.value = current.copy(phase = CallPhase.ENDED)
        } else {
            _callState.value = null
        }

        if (pairCode.isNotBlank() && eventId.isNotBlank()) {
            seenEventIds.add(eventId)
            controllerScope.launch(Dispatchers.IO) {
                JourneyRepository(appContext).markEventHandledOnce(appContext, pairCode, eventId)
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
                Log.i(TAG, "Unanswered call timed out after 30s; marking event $eventId handled.")
                declineOrHangUp(context, pairCode, eventId)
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
        val fullScreenPendingIntent = PendingIntent.getActivity(
            context,
            7101,
            fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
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

        val builder = NotificationCompat.Builder(context, CALL_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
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
            .addAction(0, context.getString(R.string.incoming_call_answer), answerPendingIntent)
            .addAction(0, context.getString(R.string.incoming_call_decline), declinePendingIntent)

        // Android 14+ requires checking canUseFullScreenIntent(); fall back cleanly to heads-up Answer/Decline actions when false
        if (NotificationHelper.canUseFullScreenIntent(context)) {
            builder.setFullScreenIntent(fullScreenPendingIntent, true)
        }

        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.notify(CALL_NOTIFICATION_ID, builder.build())
    }

    private fun cancelIncomingCallNotification(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.cancel(CALL_NOTIFICATION_ID)
    }

    private fun startRingtone(context: Context) {
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
                ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                ?: return
            val player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build()
                )
                setDataSource(context, uri)
                isLooping = true
                prepare()
                start()
            }
            mediaPlayer = player
        } catch (e: Exception) {
            Log.w(TAG, "Unable to play ringtone audio", e)
        }
    }

    private fun startVibration(context: Context) {
        try {
            val vib = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(VibratorManager::class.java)
                vm?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
            if (vib?.hasVibrator() == true) {
                val pattern = longArrayOf(0L, 800L, 600L)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vib.vibrate(VibrationEffect.createWaveform(pattern, 0))
                } else {
                    @Suppress("DEPRECATION")
                    vib.vibrate(pattern, 0)
                }
                vibrator = vib
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to vibrate for incoming call", e)
        }
    }

    private fun stopRingtoneAndVibration() {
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
