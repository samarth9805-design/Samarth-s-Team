package com.example.ui.child

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.EditLocationAlt
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Pin
import androidx.compose.material.icons.filled.Route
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.example.R
import com.example.data.model.ChildCallHistoryEntry
import com.example.data.model.PairDocument
import com.example.data.model.StopDocument
import com.example.location.LocationHelper
import com.example.schedule.JourneyAlarmScheduler
import com.example.service.NotificationHelper
import com.example.service.TrackingTelemetry
import com.example.ui.components.CopyrightFooter

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChildPairingScreen(
    viewModel: ChildPairingViewModel,
    onOpenSetup: (pairCode: String) -> Unit,
    onOpenPermissions: () -> Unit,
    onSwitchRole: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.child_topbar_title),
                        style = MaterialTheme.typography.titleLarge,
                    )
                },
                actions = {
                    IconButton(
                        onClick = onOpenPermissions,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("child_permissions_icon_button"),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.VerifiedUser,
                            contentDescription = stringResource(R.string.cd_permissions_checklist),
                        )
                    }
                    TextButton(
                        onClick = {
                            focusManager.clearFocus(force = true)
                            keyboardController?.hide()
                            viewModel.switchRole(context, onSwitchRole)
                        },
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
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            Box(
                modifier = Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxSize(),
            ) {
                when (val state = uiState) {
                    is ChildPairingUiState.Checking -> {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            CircularProgressIndicator()
                        }
                    }

                    is ChildPairingUiState.EnterCode -> {
                        ChildEnterCodeContent(
                            form = state.form,
                            onCodeChanged = viewModel::onCodeChanged,
                            onNameChanged = viewModel::onNameChanged,
                            onSubmit = viewModel::submitPairing,
                        )
                    }

                    is ChildPairingUiState.Paired -> {
                        val lifecycleOwner = LocalLifecycleOwner.current
                        LaunchedEffect(state.pair.id, state.pair.parentUserId) {
                            viewModel.ensureSinglePhoneParentAlerts(context, state.pair)
                            viewModel.startSyncingCallHistory(context, state.pair.id)
                        }
                        LaunchedEffect(
                            state.pair.id,
                            state.pair.scheduleEnabled,
                            state.pair.scheduleStartMinutes,
                            state.pair.scheduleEndMinutes,
                            state.pair.scheduleDays,
                        ) {
                            viewModel.syncScheduleAlarmsIfReady(context)
                        }
                        LaunchedEffect(lifecycleOwner, state.pair.id) {
                            lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                                LocationHelper.foregroundLocationFlow(context).collect { location ->
                                    viewModel.onForegroundLocationFix(
                                        context = context,
                                        latitude = location.latitude,
                                        longitude = location.longitude,
                                        accuracyMeters = if (location.hasAccuracy()) location.accuracy else null,
                                    )
                                }
                            }
                        }
                        ChildPairedHomeContent(
                            pair = state.pair,
                            stops = state.stops,
                            trackingActive = state.trackingActive,
                            completedJourneyId = state.completedJourneyId,
                            triggeredStopIds = state.triggeredStopIds,
                            telemetry = state.telemetry,
                            isCheckingGps = state.isCheckingGps,
                            callHistory = state.callHistory,
                            onDeleteCallHistory = viewModel::deleteCallHistoryEntry,
                            onClearCallHistory = viewModel::clearCallHistory,
                            onCheckCurrentLocation = { viewModel.checkCurrentLocation(context) },
                            onSyncSchedule = { viewModel.syncScheduleAlarmsIfReady(context) },
                            onOpenSetup = { onOpenSetup(state.pair.id) },
                            onOpenPermissions = onOpenPermissions,
                            onLeavePairing = { viewModel.leavePairing(context) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ChildEnterCodeContent(
    form: ChildPairingFormState,
    onCodeChanged: (String) -> Unit,
    onNameChanged: (String) -> Unit,
    onSubmit: () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val nameFocusRequester = remember { FocusRequester() }
    val submitAndClearFocus = {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        onSubmit()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(R.string.child_pairing_title),
                style = MaterialTheme.typography.headlineLarge,
                color = MaterialTheme.colorScheme.onBackground,
            )
            Text(
                text = stringResource(R.string.child_pairing_subtitle),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        ElevatedCard(
            shape = MaterialTheme.shapes.large,
            elevation = CardDefaults.elevatedCardElevation(defaultElevation = 3.dp),
            colors = CardDefaults.elevatedCardColors(
                containerColor = MaterialTheme.colorScheme.surface,
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                OutlinedTextField(
                    value = form.codeInput,
                    onValueChange = onCodeChanged,
                    label = { Text(stringResource(R.string.child_code_label)) },
                    placeholder = { Text(stringResource(R.string.child_code_placeholder)) },
                    leadingIcon = {
                        Icon(imageVector = Icons.Filled.Pin, contentDescription = null)
                    },
                    singleLine = true,
                    textStyle = MaterialTheme.typography.headlineMedium,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number,
                        imeAction = ImeAction.Next,
                    ),
                    keyboardActions = KeyboardActions(
                        onNext = { nameFocusRequester.requestFocus() }
                    ),
                    enabled = !form.isSubmitting,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("child_code_input"),
                )

                OutlinedTextField(
                    value = form.nameInput,
                    onValueChange = onNameChanged,
                    label = { Text(stringResource(R.string.child_name_label)) },
                    placeholder = { Text(stringResource(R.string.child_name_placeholder)) },
                    leadingIcon = {
                        Icon(imageVector = Icons.Filled.Person, contentDescription = null)
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Words,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { submitAndClearFocus() }),
                    enabled = !form.isSubmitting,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(nameFocusRequester)
                        .testTag("child_name_input"),
                )

                AnimatedVisibility(visible = form.errorMessage != null) {
                    Surface(
                        color = MaterialTheme.colorScheme.errorContainer,
                        shape = MaterialTheme.shapes.small,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = form.errorMessage.orEmpty(),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(14.dp),
                        )
                    }
                }

                Button(
                    onClick = submitAndClearFocus,
                    enabled = !form.isSubmitting,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(56.dp)
                        .minimumInteractiveComponentSize()
                        .testTag("pair_with_parent_button"),
                ) {
                    if (form.isSubmitting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            color = MaterialTheme.colorScheme.onPrimary,
                            strokeWidth = 2.dp,
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(text = stringResource(R.string.child_pairing_in_progress))
                    } else {
                        Text(text = stringResource(R.string.child_pair_button))
                    }
                }
            }
        }

        CopyrightFooter()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChildPairedHomeContent(
    pair: PairDocument,
    stops: List<StopDocument>,
    trackingActive: Boolean,
    completedJourneyId: String,
    triggeredStopIds: Set<String>,
    telemetry: TrackingTelemetry,
    isCheckingGps: Boolean,
    callHistory: List<ChildCallHistoryEntry>,
    onDeleteCallHistory: (String) -> Unit,
    onClearCallHistory: () -> Unit,
    onCheckCurrentLocation: () -> Unit,
    onSyncSchedule: () -> Unit,
    onOpenSetup: () -> Unit,
    onOpenPermissions: () -> Unit,
    onLeavePairing: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var hasFineLoc by remember { mutableStateOf(LocationHelper.hasFineLocationPermission(context)) }
    var hasBgLoc by remember { mutableStateOf(LocationHelper.hasBackgroundLocationPermission(context)) }
    var canExactAlarms by remember { mutableStateOf(JourneyAlarmScheduler.canScheduleExactAlarms(context)) }
    var hasNotifications by remember { mutableStateOf(LocationHelper.hasNotificationPermission(context)) }
    var isBatteryUnrestricted by remember { mutableStateOf(NotificationHelper.isIgnoringBatteryOptimizations(context)) }
    var showBgDisclosure by remember { mutableStateOf(false) }

    fun refreshReadiness() {
        hasFineLoc = LocationHelper.hasFineLocationPermission(context)
        hasBgLoc = LocationHelper.hasBackgroundLocationPermission(context)
        canExactAlarms = JourneyAlarmScheduler.canScheduleExactAlarms(context)
        hasNotifications = LocationHelper.hasNotificationPermission(context)
        isBatteryUnrestricted = NotificationHelper.isIgnoringBatteryOptimizations(context)
    }

    val fineLocLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshReadiness()
        onSyncSchedule()
    }
    val bgLocLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        refreshReadiness()
        onSyncSchedule()
    }
    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        refreshReadiness()
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshReadiness()
                onSyncSchedule()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val trackingSubtitle = remember(pair, stops, trackingActive, completedJourneyId, hasFineLoc) {
        if (trackingActive) {
            "ReachCall is monitoring ${stops.size} stop(s) until you reach Home or the window ends."
        } else if (!pair.scheduleEnabled) {
            "Turn on Weekly Schedule in Setup to start automatic journey tracking."
        } else {
            val schedule = com.example.data.model.ScheduleConfig(
                enabled = true,
                daysOfWeek = pair.activeDaysOfWeek,
                startMinutes = (pair.scheduleStartMinutes ?: (17L * 60L)).toInt(),
                endMinutes = (pair.scheduleEndMinutes ?: (20L * 60L)).toInt(),
            )
            val window = JourneyAlarmScheduler.computeCurrentOrNextWindow(schedule)
            when {
                window?.isCurrentlyActive == true && window.journeyId == completedJourneyId ->
                    "Home arrival already completed for this journey window."
                window?.isCurrentlyActive == true && !hasFineLoc ->
                    "Scheduled window is active, but Location permission is required to start tracking."
                window?.isCurrentlyActive == true ->
                    "Scheduled window is active — grant background permissions below so tracking runs automatically."
                window != null ->
                    "Outside scheduled hours. Next tracking starts at ${
                        JourneyAlarmScheduler.formatMinutes(schedule.startMinutes)
                    }."
                else -> "Your location is not being monitored outside scheduled hours."
            }
        }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        if (!hasFineLoc || !hasBgLoc || !canExactAlarms || !isBatteryUnrestricted || !hasNotifications) {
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
                            text = stringResource(R.string.child_bg_setup_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                    if (!hasFineLoc) {
                        FilledTonalButton(
                            onClick = {
                                fineLocLauncher.launch(
                                    arrayOf(
                                        Manifest.permission.ACCESS_FINE_LOCATION,
                                        Manifest.permission.ACCESS_COARSE_LOCATION,
                                    )
                                )
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize(),
                        ) {
                            Icon(imageVector = Icons.Filled.MyLocation, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.child_allow_fine_location))
                        }
                    } else if (!hasBgLoc) {
                        FilledTonalButton(
                            onClick = { showBgDisclosure = true },
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize(),
                        ) {
                            Icon(imageVector = Icons.Filled.LocationOn, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.child_allow_bg_location))
                        }
                    }
                    if (!canExactAlarms) {
                        FilledTonalButton(
                            onClick = { JourneyAlarmScheduler.openExactAlarmSettings(context) },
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
                            onClick = { NotificationHelper.openBatteryOptimizationSettings(context) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize(),
                        ) {
                            Icon(imageVector = Icons.Filled.BatteryChargingFull, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.allow_unrestricted_battery))
                        }
                    }
                    if (!hasNotifications && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        FilledTonalButton(
                            onClick = { notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize(),
                        ) {
                            Icon(imageVector = Icons.Filled.NotificationsActive, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.child_allow_notifications))
                        }
                    }
                }
            }
        }

        // Live Tracking Status Banner (ON / OFF)
        Surface(
            color = if (trackingActive) {
                MaterialTheme.colorScheme.tertiaryContainer
            } else {
                MaterialTheme.colorScheme.secondaryContainer
            },
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("tracking_status_banner"),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(
                    imageVector = if (trackingActive) Icons.Filled.MyLocation else Icons.Filled.LocationOff,
                    contentDescription = null,
                    tint = if (trackingActive) {
                        MaterialTheme.colorScheme.onTertiaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    },
                    modifier = Modifier.size(28.dp),
                )
                Column {
                    Text(
                        text = if (trackingActive) {
                            stringResource(R.string.child_tracking_on)
                        } else {
                            stringResource(R.string.child_tracking_off)
                        },
                        style = MaterialTheme.typography.titleLarge,
                        color = if (trackingActive) {
                            MaterialTheme.colorScheme.onTertiaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        },
                    )
                    Text(
                        text = trackingSubtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = (if (trackingActive) {
                            MaterialTheme.colorScheme.onTertiaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        }).copy(alpha = 0.85f),
                    )
                }
            }
        }

        // Connected Header Card
        ElevatedCard(
            shape = MaterialTheme.shapes.large,
            elevation = CardDefaults.elevatedCardElevation(defaultElevation = 3.dp),
            colors = CardDefaults.elevatedCardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer,
            ),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.CheckCircle,
                    contentDescription = stringResource(R.string.cd_paired_badge),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(40.dp),
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.child_paired_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Text(
                        text = "${pair.childName} • Code ${pair.id}",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
                    )
                }
            }
        }

        // Route & Schedule Summary Card
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = MaterialTheme.shapes.large,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Home, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = if (pair.hasHomeConfigured) {
                            "Home: ${pair.homeName}"
                        } else {
                            "Home: Not set yet"
                        },
                        style = MaterialTheme.typography.titleMedium,
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Route, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = if (stops.isEmpty()) {
                            "Stops: None added yet"
                        } else {
                            "Stops: ${stops.size} configured (${stops.joinToString { it.name }})"
                        },
                        style = MaterialTheme.typography.titleMedium,
                    )
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Schedule, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.width(10.dp))
                    val scheduleSummary = if (pair.scheduleEnabled && pair.scheduleStartMinutes != null && pair.scheduleEndMinutes != null) {
                        val startStr = JourneyAlarmScheduler.formatMinutes(pair.scheduleStartMinutes.toInt())
                        val endStr = JourneyAlarmScheduler.formatMinutes(pair.scheduleEndMinutes.toInt())
                        "Schedule: Active ($startStr – $endStr)"
                    } else {
                        "Schedule: Off"
                    }
                    Text(text = scheduleSummary, style = MaterialTheme.typography.titleMedium)
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    ChildStatusPill(label = "Home", ready = pair.hasHomeConfigured)
                    ChildStatusPill(label = "Stops (${stops.size})", ready = stops.isNotEmpty())
                    ChildStatusPill(label = "Schedule", ready = pair.scheduleEnabled)
                    ChildStatusPill(label = "Background Loc", ready = hasBgLoc)
                    ChildStatusPill(label = "Exact Alarms", ready = canExactAlarms)
                    ChildStatusPill(label = "Battery Unrestricted", ready = isBatteryUnrestricted)
                    if (pair.parentUserId == pair.childUserId && pair.parentUserId.isNotBlank()) {
                        ChildStatusPill(label = "Single-Phone Alerts", ready = true)
                    }
                }
            }
        }

        // Live Route Mini-Map & Distances Card
        LiveRouteMiniMapCard(
            pair = pair,
            stops = stops,
            triggeredStopIds = triggeredStopIds,
            telemetry = telemetry,
            isCheckingGps = isCheckingGps,
            onRecenterGps = onCheckCurrentLocation,
        )

        // Persistent, Deletable Parent Call Status History Card
        ChildCallHistoryCard(
            entries = callHistory,
            onDeleteEntry = onDeleteCallHistory,
            onClearAll = onClearCallHistory,
        )

        Button(
            onClick = onOpenSetup,
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .minimumInteractiveComponentSize()
                .testTag("open_child_setup_button"),
        ) {
            Icon(imageVector = Icons.Filled.EditLocationAlt, contentDescription = null)
            Spacer(modifier = Modifier.width(8.dp))
            Text(text = stringResource(R.string.child_manage_route), textAlign = TextAlign.Center)
        }

        FilledTonalButton(
            onClick = onOpenPermissions,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .minimumInteractiveComponentSize()
                .testTag("child_open_permissions_button"),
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
            onClick = onLeavePairing,
            modifier = Modifier
                .fillMaxWidth()
                .height(52.dp)
                .minimumInteractiveComponentSize()
                .testTag("change_pairing_button"),
        ) {
            Text(text = stringResource(R.string.child_leave_pairing))
        }

        CopyrightFooter()
    }

    if (showBgDisclosure) {
        BackgroundLocationDisclosureDialog(
            onAcceptDisclosure = {
                showBgDisclosure = false
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    bgLocLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                }
            },
            onDismiss = { showBgDisclosure = false },
        )
    }
}

@Composable
private fun ChildStatusPill(label: String, ready: Boolean) {
    Surface(
        color = if (ready) {
            MaterialTheme.colorScheme.tertiaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
        shape = RoundedCornerShape(50),
    ) {
        Text(
            text = if (ready) "✓ $label" else "• $label",
            style = MaterialTheme.typography.labelMedium,
            color = if (ready) {
                MaterialTheme.colorScheme.onTertiaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}
