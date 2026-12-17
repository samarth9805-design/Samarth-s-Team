package com.example.ui.parent

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material.icons.filled.HearingDisabled
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.model.PairDocument
import com.example.data.model.StopDocument
import com.example.location.LocationHelper
import com.example.schedule.JourneyAlarmScheduler
import com.example.service.NotificationHelper
import com.example.service.TrackingTelemetry
import com.example.ui.child.LiveRouteMiniMapCard
import com.example.ui.components.CopyrightFooter
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ParentPairingScreen(
    viewModel: ParentPairingViewModel,
    onOpenPermissions: () -> Unit,
    onSwitchRole: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val copiedMessage = stringResource(R.string.parent_code_copied)

    var hasNotifications by remember { mutableStateOf(LocationHelper.hasNotificationPermission(context)) }
    var canFullScreenIntent by remember { mutableStateOf(NotificationHelper.canUseFullScreenIntent(context)) }
    var canExactAlarms by remember { mutableStateOf(JourneyAlarmScheduler.canScheduleExactAlarms(context)) }
    var isBatteryUnrestricted by remember { mutableStateOf(NotificationHelper.isIgnoringBatteryOptimizations(context)) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotifications = granted || LocationHelper.hasNotificationPermission(context)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasNotifications = LocationHelper.hasNotificationPermission(context)
                canFullScreenIntent = NotificationHelper.canUseFullScreenIntent(context)
                canExactAlarms = JourneyAlarmScheduler.canScheduleExactAlarms(context)
                isBatteryUnrestricted = NotificationHelper.isIgnoringBatteryOptimizations(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val pairedState = uiState as? ParentPairingUiState.Paired
    LaunchedEffect(pairedState?.pair?.id, pairedState?.isListeningEnabled) {
        if (pairedState != null && pairedState.isListeningEnabled) {
            viewModel.ensureListenerSynced(context, pairedState.pair.id)
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.parent_topbar_title),
                        style = MaterialTheme.typography.titleLarge,
                    )
                },
                actions = {
                    IconButton(
                        onClick = onOpenPermissions,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("parent_permissions_icon_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.VerifiedUser,
                            contentDescription = stringResource(R.string.cd_permissions_checklist),
                        )
                    }
                    TextButton(
                        onClick = { viewModel.switchRole(context, onSwitchRole) },
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("switch_role_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.SwapHoriz,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(text = stringResource(R.string.role_switch))
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            AnimatedContent(
                targetState = uiState,
                contentKey = { it::class },
                label = "parent_pairing_state",
                modifier = Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxSize(),
            ) { state ->
                when (state) {
                    is ParentPairingUiState.Generating -> {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                CircularProgressIndicator()
                                Text(
                                    text = stringResource(R.string.parent_generating_code),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    is ParentPairingUiState.WaitingForChild -> {
                        WaitingForChildContent(
                            pairCode = state.pairCode,
                            onCopyCode = {
                                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("ReachCall Code", state.pairCode))
                                scope.launch { snackbarHostState.showSnackbar(copiedMessage) }
                            },
                            onRegenerate = { viewModel.regenerateCode(context) },
                        )
                    }

                    is ParentPairingUiState.Paired -> {
                        PairedParentContent(
                            pair = state.pair,
                            stops = state.stops,
                            crossedStopIds = state.crossedStopIds,
                            isListeningActive = state.isListeningActive,
                            isListeningEnabled = state.isListeningEnabled,
                            hasNotifications = hasNotifications,
                            canFullScreenIntent = canFullScreenIntent,
                            canExactAlarms = canExactAlarms,
                            isBatteryUnrestricted = isBatteryUnrestricted,
                            onGrantNotifications = {
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            },
                            onGrantFullScreenIntent = {
                                NotificationHelper.openFullScreenIntentSettings(context)
                            },
                            onGrantExactAlarms = {
                                JourneyAlarmScheduler.openExactAlarmSettings(context)
                            },
                            onGrantBatteryUnrestricted = {
                                NotificationHelper.openBatteryOptimizationSettings(context)
                            },
                            onToggleListening = { enable ->
                                viewModel.toggleListening(context, state.pair.id, enable)
                            },
                            onOpenPermissions = onOpenPermissions,
                            onUnpair = { viewModel.regenerateCode(context) },
                        )
                    }

                    is ParentPairingUiState.Error -> {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(24.dp),
                            verticalArrangement = Arrangement.Center,
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer,
                                shape = MaterialTheme.shapes.large,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    modifier = Modifier.padding(24.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(
                                        text = stringResource(R.string.parent_connection_issue),
                                        style = MaterialTheme.typography.titleLarge,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                    )
                                    Text(
                                        text = state.message,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        textAlign = TextAlign.Center,
                                    )
                                    Button(
                                        onClick = { viewModel.initializePairing() },
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("retry_parent_pairing_button"),
                                    ) {
                                        Text(text = stringResource(R.string.retry))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WaitingForChildContent(
    pairCode: String,
    onCopyCode: () -> Unit,
    onRegenerate: () -> Unit,
) {
    val infiniteTransition = rememberInfiniteTransition(label = "waiting_pulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(900),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulse_alpha",
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.parent_pairing_title),
                style = MaterialTheme.typography.headlineLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = stringResource(R.string.parent_pairing_subtitle),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        ElevatedCard(
            shape = MaterialTheme.shapes.extraLarge,
            elevation = CardDefaults.elevatedCardElevation(defaultElevation = 4.dp),
            colors = CardDefaults.elevatedCardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 24.dp, vertical = 32.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    text = stringResource(R.string.parent_code_label),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.75f),
                )

                val formattedCode = if (pairCode.length == 6) {
                    "${pairCode.substring(0, 3)} ${pairCode.substring(3, 6)}"
                } else {
                    pairCode
                }

                Text(
                    text = formattedCode,
                    style = MaterialTheme.typography.displayLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.testTag("parent_pairing_code_text"),
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .alpha(pulseAlpha)
                            .background(MaterialTheme.colorScheme.primary, CircleShape)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.parent_waiting_for_child),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }

                FilledTonalButton(
                    onClick = onCopyCode,
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("copy_code_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.ContentCopy,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(text = stringResource(R.string.parent_copy_code))
                }
            }
        }

        OutlinedButton(
            onClick = onRegenerate,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .minimumInteractiveComponentSize()
                .testTag("regenerate_code_button"),
        ) {
            Icon(
                imageVector = Icons.Filled.Refresh,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(text = stringResource(R.string.parent_new_code))
        }

        CopyrightFooter()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PairedParentContent(
    pair: PairDocument,
    stops: List<StopDocument>,
    crossedStopIds: Set<String>,
    isListeningActive: Boolean,
    isListeningEnabled: Boolean,
    hasNotifications: Boolean,
    canFullScreenIntent: Boolean,
    canExactAlarms: Boolean,
    isBatteryUnrestricted: Boolean,
    onGrantNotifications: () -> Unit,
    onGrantFullScreenIntent: () -> Unit,
    onGrantExactAlarms: () -> Unit,
    onGrantBatteryUnrestricted: () -> Unit,
    onToggleListening: (Boolean) -> Unit,
    onOpenPermissions: () -> Unit,
    onUnpair: () -> Unit,
) {
    val active = isListeningActive || isListeningEnabled
    val childTelemetry = remember(
        pair.lastLatitude,
        pair.lastLongitude,
        pair.lastLocationAccuracy,
        pair.lastLocationAt,
    ) {
        TrackingTelemetry(
            lastLatitude = pair.lastLatitude,
            lastLongitude = pair.lastLongitude,
            accuracyMeters = pair.lastLocationAccuracy?.toFloat(),
            lastFixTimestampMillis = pair.lastLocationAt?.toDate()?.time ?: 0L,
            locationServicesEnabled = true,
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        if (!hasNotifications || !canFullScreenIntent || !canExactAlarms || !isBatteryUnrestricted) {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier.padding(18.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Filled.Warning,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.parent_alert_setup_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                    if (!hasNotifications) {
                        FilledTonalButton(
                            onClick = onGrantNotifications,
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize(),
                        ) {
                            Icon(imageVector = Icons.Filled.NotificationsActive, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.parent_allow_notifications))
                        }
                    }
                    if (!canFullScreenIntent) {
                        FilledTonalButton(
                            onClick = onGrantFullScreenIntent,
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize(),
                        ) {
                            Icon(imageVector = Icons.Filled.PhoneInTalk, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.parent_allow_fullscreen))
                        }
                    }
                    if (!canExactAlarms) {
                        FilledTonalButton(
                            onClick = onGrantExactAlarms,
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize(),
                        ) {
                            Icon(imageVector = Icons.Filled.Alarm, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.allow_exact_alarms))
                        }
                    }
                    if (!isBatteryUnrestricted) {
                        FilledTonalButton(
                            onClick = onGrantBatteryUnrestricted,
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize(),
                        ) {
                            Icon(imageVector = Icons.Filled.BatteryChargingFull, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.allow_unrestricted_battery))
                        }
                    }
                }
            }
        }

        // Live Listening Status Card
        Surface(
            color = if (active) {
                MaterialTheme.colorScheme.tertiaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("parent_listening_status_card"),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    Icon(
                        imageVector = if (active) Icons.Filled.Hearing else Icons.Filled.HearingDisabled,
                        contentDescription = null,
                        tint = if (active) {
                            MaterialTheme.colorScheme.onTertiaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(30.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (active) {
                                stringResource(R.string.parent_listening_on)
                            } else {
                                stringResource(R.string.parent_listening_off)
                            },
                            style = MaterialTheme.typography.titleLarge,
                            color = if (active) {
                                MaterialTheme.colorScheme.onTertiaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                        )
                        Text(
                            text = if (active) {
                                stringResource(R.string.parent_listening_notification_text)
                            } else {
                                stringResource(R.string.parent_paired_subtitle)
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = (if (active) {
                                MaterialTheme.colorScheme.onTertiaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }).copy(alpha = 0.85f),
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ParentStatusPill(label = "Alerts", ready = hasNotifications)
                    ParentStatusPill(label = "Lock-Screen Pop-Up", ready = canFullScreenIntent)
                    ParentStatusPill(label = "Exact Alarms", ready = canExactAlarms)
                    ParentStatusPill(label = "Background Unrestricted", ready = isBatteryUnrestricted)
                }

                Button(
                    onClick = { onToggleListening(!active) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .minimumInteractiveComponentSize()
                        .testTag("parent_listening_toggle_button"),
                ) {
                    Text(
                        text = if (active) {
                            stringResource(R.string.parent_stop_listening)
                        } else {
                            stringResource(R.string.parent_start_listening)
                        }
                    )
                }
            }
        }

        // Connected Child Header & Route Summary Card
        ElevatedCard(
            shape = MaterialTheme.shapes.extraLarge,
            elevation = CardDefaults.elevatedCardElevation(defaultElevation = 3.dp),
            colors = CardDefaults.elevatedCardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(22.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = stringResource(R.string.cd_paired_badge),
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(44.dp),
                    )

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "${stringResource(R.string.parent_paired_prefix)} ${pair.childName}",
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.testTag("paired_with_child_text"),
                        )
                        Text(
                            text = "Pair Code • ${pair.id}",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.78f),
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Home,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        text = if (pair.hasHomeConfigured) {
                            "Home: ${pair.homeName ?: "Set"}"
                        } else {
                            "Home: Waiting for child setup"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Schedule,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.size(18.dp),
                    )
                    val schedText = if (pair.scheduleEnabled && pair.scheduleStartMinutes != null && pair.scheduleEndMinutes != null) {
                        "Schedule: ${JourneyAlarmScheduler.formatMinutes(pair.scheduleStartMinutes.toInt())} – ${JourneyAlarmScheduler.formatMinutes(pair.scheduleEndMinutes.toInt())}"
                    } else {
                        "Schedule: Off on child phone"
                    }
                    Text(
                        text = schedText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
        }

        // Child's Live Route Mini-Map Card
        LiveRouteMiniMapCard(
            pair = pair,
            stops = stops,
            triggeredStopIds = crossedStopIds,
            telemetry = childTelemetry,
            isCheckingGps = false,
            onRecenterGps = {},
            isParentView = true,
        )

        FilledTonalButton(
            onClick = onOpenPermissions,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .minimumInteractiveComponentSize()
                .testTag("parent_open_permissions_button"),
        ) {
            Icon(
                imageVector = Icons.Filled.VerifiedUser,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(text = stringResource(R.string.permissions_button))
        }

        OutlinedButton(
            onClick = onUnpair,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .minimumInteractiveComponentSize()
                .testTag("unpair_button"),
        ) {
            Icon(
                imageVector = Icons.Filled.LinkOff,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(text = stringResource(R.string.parent_unpair))
        }

        CopyrightFooter()
    }
}

@Composable
private fun ParentStatusPill(label: String, ready: Boolean) {
    Surface(
        color = if (ready) {
            MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)
        } else {
            MaterialTheme.colorScheme.errorContainer
        },
        shape = RoundedCornerShape(50),
    ) {
        Text(
            text = if (ready) "✓ $label" else "• $label",
            style = MaterialTheme.typography.labelMedium,
            color = if (ready) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onErrorContainer
            },
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}
