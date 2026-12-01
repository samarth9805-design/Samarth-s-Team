package com.example.ui.parent

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.service.CallPhase
import com.example.service.IncomingCallController
import com.example.service.IncomingCallUiState
import com.example.ui.theme.ReachCallTheme

class IncomingCallActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        configureLockScreenBehavior()
        handleIncomingIntent(intent)

        setContent {
            ReachCallTheme(darkTheme = true) {
                val callState by IncomingCallController.callState.collectAsStateWithLifecycle()

                LaunchedEffect(callState?.audioStreamType) {
                    callState?.audioStreamType?.let { stream ->
                        volumeControlStream = stream
                    }
                }

                LaunchedEffect(callState?.phase) {
                    if (callState == null || callState?.phase == CallPhase.ENDED) {
                        IncomingCallController.acknowledgeUiClosed()
                        finish()
                    }
                }

                val activeState = callState
                if (activeState != null && activeState.phase != CallPhase.ENDED) {
                    BackHandler {
                        IncomingCallController.declineOrHangUp(
                            context = this,
                            pairCodeOverride = activeState.pairCode,
                            eventIdOverride = activeState.eventId,
                        )
                    }
                    IncomingCallScreen(
                        state = activeState,
                        onAnswer = {
                            IncomingCallController.answerCall(
                                context = this,
                                pairCode = activeState.pairCode,
                                eventId = activeState.eventId,
                                childName = activeState.childName,
                                stopName = activeState.stopName,
                            )
                        },
                        onDeclineOrHangUp = {
                            IncomingCallController.declineOrHangUp(
                                context = this,
                                pairCodeOverride = activeState.pairCode,
                                eventIdOverride = activeState.eventId,
                            )
                        },
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        IncomingCallController.ensureRingingFeedbackOnForeground(this)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val autoAnswer = intent.getBooleanExtra(EXTRA_AUTO_ANSWER, false)
        val pairCode = intent.getStringExtra(EXTRA_PAIR_CODE)
        val eventId = intent.getStringExtra(EXTRA_EVENT_ID)
        val childName = intent.getStringExtra(EXTRA_CHILD_NAME)
        val stopName = intent.getStringExtra(EXTRA_STOP_NAME)
        if (autoAnswer) {
            IncomingCallController.answerCall(
                context = this,
                pairCode = pairCode,
                eventId = eventId,
                childName = childName,
                stopName = stopName,
            )
        } else if (IncomingCallController.callState.value == null &&
            !pairCode.isNullOrBlank() &&
            !eventId.isNullOrBlank() &&
            !IncomingCallController.isEventSeenInSession(eventId)
        ) {
            IncomingCallController.startIncomingCall(
                context = this,
                pairCode = pairCode,
                event = com.example.data.model.JourneyEventDocument(
                    id = eventId,
                    childName = childName.orEmpty(),
                    stopName = stopName.orEmpty(),
                    handled = false,
                ),
                delayMillis = 0L,
            )
        }
    }

    private fun configureLockScreenBehavior() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            @Suppress("DEPRECATION")
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                    WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON or
                    WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    companion object {
        private const val EXTRA_PAIR_CODE = "extra_pair_code"
        private const val EXTRA_EVENT_ID = "extra_event_id"
        private const val EXTRA_CHILD_NAME = "extra_child_name"
        private const val EXTRA_STOP_NAME = "extra_stop_name"
        private const val EXTRA_AUTO_ANSWER = "extra_auto_answer"

        fun createIntent(
            context: Context,
            pairCode: String,
            eventId: String,
            childName: String,
            stopName: String,
            autoAnswer: Boolean,
        ): Intent {
            return Intent(context, IncomingCallActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra(EXTRA_PAIR_CODE, pairCode)
                putExtra(EXTRA_EVENT_ID, eventId)
                putExtra(EXTRA_CHILD_NAME, childName)
                putExtra(EXTRA_STOP_NAME, stopName)
                putExtra(EXTRA_AUTO_ANSWER, autoAnswer)
            }
        }
    }
}

@Composable
private fun IncomingCallScreen(
    state: IncomingCallUiState,
    onAnswer: () -> Unit,
    onDeclineOrHangUp: () -> Unit,
) {
    val infiniteTransition = rememberInfiniteTransition(label = "call_pulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.12f,
        animationSpec = infiniteRepeatable(
            animation = tween(850),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulse_scale",
    )

    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = 24.dp, vertical = 32.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxSize(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                // Top branding & live call state badge
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(50),
                    ) {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 8.dp),
                        )
                    }
                    Text(
                        text = if (state.phase == CallPhase.RINGING) {
                            "${stringResource(R.string.incoming_call_ringing)} (${state.secondsRemaining}s)"
                        } else {
                            stringResource(R.string.incoming_call_speaking)
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                // Center Caller Card: Avatar with concentric pulse halo, Child Name, Stop Crossed, and Spoken Prompt
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    Box(
                        modifier = Modifier.size(164.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(156.dp)
                                .scale(if (state.phase == CallPhase.RINGING || state.phase == CallPhase.SPEAKING) pulseScale else 1f)
                                .background(
                                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                                    CircleShape,
                                ),
                        )
                        Box(
                            modifier = Modifier
                                .size(124.dp)
                                .scale(if (state.phase == CallPhase.RINGING || state.phase == CallPhase.SPEAKING) pulseScale else 1f)
                                .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (state.phase == CallPhase.SPEAKING) {
                                    Icons.Filled.GraphicEq
                                } else {
                                    Icons.Filled.Person
                                },
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(58.dp),
                            )
                        }
                    }

                    Text(
                        text = state.childName,
                        style = MaterialTheme.typography.displayMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.testTag("incoming_call_child_name"),
                    )

                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer,
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.LocationOn,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                            Text(
                                text = "Crossed ${state.stopName}",
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.testTag("incoming_call_stop_name"),
                            )
                        }
                    }

                    if (state.phase == CallPhase.SPEAKING) {
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(18.dp),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = state.spokenMessage,
                                style = MaterialTheme.typography.bodyLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.padding(18.dp),
                            )
                        }
                    } else {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.incoming_call_answer_hint),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                            if (state.isDeviceAudioMuted) {
                                Surface(
                                    color = MaterialTheme.colorScheme.errorContainer,
                                    shape = RoundedCornerShape(12.dp),
                                ) {
                                    Text(
                                        text = stringResource(R.string.incoming_call_volume_muted_hint),
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                                    )
                                }
                            }
                        }
                    }
                }

                // Bottom Call Controls: Answer & Decline OR Hang Up
                if (state.phase == CallPhase.RINGING) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            FilledIconButton(
                                onClick = onDeclineOrHangUp,
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.error,
                                    contentColor = MaterialTheme.colorScheme.onError,
                                ),
                                modifier = Modifier
                                    .size(76.dp)
                                    .minimumInteractiveComponentSize()
                                    .testTag("decline_call_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.CallEnd,
                                    contentDescription = stringResource(R.string.incoming_call_decline),
                                    modifier = Modifier.size(34.dp),
                                )
                            }
                            Text(
                                text = stringResource(R.string.incoming_call_decline),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            FilledIconButton(
                                onClick = onAnswer,
                                colors = IconButtonDefaults.filledIconButtonColors(
                                    containerColor = MaterialTheme.colorScheme.primary,
                                    contentColor = MaterialTheme.colorScheme.onPrimary,
                                ),
                                modifier = Modifier
                                    .size(76.dp)
                                    .minimumInteractiveComponentSize()
                                    .testTag("answer_call_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Call,
                                    contentDescription = stringResource(R.string.incoming_call_answer),
                                    modifier = Modifier.size(34.dp),
                                )
                            }
                            Text(
                                text = stringResource(R.string.incoming_call_answer),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                } else {
                    Button(
                        onClick = onDeclineOrHangUp,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(60.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("hang_up_call_button"),
                    ) {
                        Icon(imageVector = Icons.Filled.CallEnd, contentDescription = null)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = stringResource(R.string.incoming_call_hang_up),
                            style = MaterialTheme.typography.titleMedium,
                        )
                    }
                }
            }
        }
    }
}
