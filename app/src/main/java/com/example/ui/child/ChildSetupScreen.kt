package com.example.ui.child

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.model.ScheduleConfig
import com.example.data.model.StopDocument
import com.example.location.LocationHelper
import com.example.schedule.JourneyAlarmScheduler
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.roundToInt

private sealed interface MapPickerTarget {
    data object Home : MapPickerTarget
    data class Stop(val existingStopId: String?) : MapPickerTarget
}

private data class StopEditorState(
    val existingStopId: String? = null,
    val name: String = "",
    val latitude: Double? = null,
    val longitude: Double? = null,
    val radiusMeters: Double = 150.0,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ChildSetupScreen(
    viewModel: ChildSetupViewModel,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var hasForegroundLoc by remember { mutableStateOf(LocationHelper.hasForegroundLocationPermission(context)) }
    var hasBackgroundLoc by remember { mutableStateOf(LocationHelper.hasBackgroundLocationPermission(context)) }
    var hasNotifications by remember { mutableStateOf(LocationHelper.hasNotificationPermission(context)) }
    var canExactAlarm by remember { mutableStateOf(JourneyAlarmScheduler.canScheduleExactAlarms(context)) }

    var showDisclosureDialog by remember { mutableStateOf(false) }
    var mapPickerTarget by remember { mutableStateOf<MapPickerTarget?>(null) }
    var stopEditorState by remember { mutableStateOf<StopEditorState?>(null) }

    var homeRadiusMeters by remember { mutableDoubleStateOf(150.0) }
    var homeNameInput by remember { mutableStateOf("Home") }

    var scheduleEnabled by remember { mutableStateOf(false) }
    var selectedDays by remember { mutableStateOf(setOf(1, 2, 3, 4, 5)) }
    var startMinutes by remember { mutableIntStateOf(17 * 60) }
    var endMinutes by remember { mutableIntStateOf(20 * 60) }
    var scheduleInitialized by remember { mutableStateOf(false) }
    var pickingStartTime by remember { mutableStateOf(false) }
    var pickingEndTime by remember { mutableStateOf(false) }
    var isFetchingHomeGps by remember { mutableStateOf(false) }

    LaunchedEffect(uiState.pair) {
        val pair = uiState.pair ?: return@LaunchedEffect
        if (!pair.homeName.isNullOrBlank()) homeNameInput = pair.homeName
        pair.homeRadiusMeters?.let { homeRadiusMeters = it }
        if (!scheduleInitialized) {
            scheduleEnabled = pair.scheduleEnabled
            if (pair.activeDaysOfWeek.isNotEmpty()) selectedDays = pair.activeDaysOfWeek.toSet()
            pair.scheduleStartMinutes?.let { startMinutes = it.toInt() }
            pair.scheduleEndMinutes?.let { endMinutes = it.toInt() }
            scheduleInitialized = true
        }
    }

    LaunchedEffect(uiState.statusMessage, uiState.errorMessage) {
        val msg = uiState.statusMessage ?: uiState.errorMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearMessages()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasForegroundLoc = LocationHelper.hasForegroundLocationPermission(context)
                hasBackgroundLoc = LocationHelper.hasBackgroundLocationPermission(context)
                hasNotifications = LocationHelper.hasNotificationPermission(context)
                canExactAlarm = JourneyAlarmScheduler.canScheduleExactAlarms(context)
                viewModel.syncAlarmsNow(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val backgroundLocationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasBackgroundLoc = granted || LocationHelper.hasBackgroundLocationPermission(context)
    }

    val foregroundLocationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        hasForegroundLoc = results.values.any { it } || LocationHelper.hasForegroundLocationPermission(context)
        if (hasForegroundLoc && !hasBackgroundLoc && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            showDisclosureDialog = true
        }
    }

    val notificationsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasNotifications = granted || LocationHelper.hasNotificationPermission(context)
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(R.string.setup_title), style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("setup_back_button"),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.back),
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                ),
            )
        },
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                if (!hasForegroundLoc || !hasBackgroundLoc || !canExactAlarm || !hasNotifications) {
                    PermissionsSetupCard(
                        hasForegroundLoc = hasForegroundLoc,
                        hasBackgroundLoc = hasBackgroundLoc,
                        canExactAlarm = canExactAlarm,
                        hasNotifications = hasNotifications,
                        onGrantForegroundLocation = {
                            foregroundLocationLauncher.launch(
                                arrayOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION,
                                )
                            )
                        },
                        onGrantBackgroundLocation = { showDisclosureDialog = true },
                        onGrantExactAlarm = { JourneyAlarmScheduler.openExactAlarmSettings(context) },
                        onGrantNotifications = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                notificationsLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        },
                    )
                }

                // SECTION 1: Home Location
                ElevatedCard(
                    shape = MaterialTheme.shapes.large,
                    elevation = CardDefaults.elevatedCardElevation(defaultElevation = 2.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Filled.Home,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Spacer(modifier = Modifier.width(10.dp))
                            Text(
                                text = stringResource(R.string.setup_home_section),
                                style = MaterialTheme.typography.titleLarge,
                            )
                        }

                        val pair = uiState.pair
                        if (pair?.hasHomeConfigured == true) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(14.dp)) {
                                    Text(
                                        text = pair.homeName ?: "Home",
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                    Text(
                                        text = String.format(
                                            Locale.US,
                                            "Lat %.5f, Lng %.5f • %d m radius",
                                            pair.homeLatitude ?: 0.0,
                                            pair.homeLongitude ?: 0.0,
                                            (pair.homeRadiusMeters ?: 150.0).roundToInt(),
                                        ),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    )
                                }
                            }
                        } else {
                            Text(
                                text = "Set your Home location so ReachCall automatically ends tracking when you arrive.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        OutlinedTextField(
                            value = homeNameInput,
                            onValueChange = { homeNameInput = it.take(80) },
                            label = { Text("Home label") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        Text(
                            text = "Home geofence radius: ${homeRadiusMeters.roundToInt()} meters",
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Slider(
                            value = homeRadiusMeters.toFloat(),
                            onValueChange = { homeRadiusMeters = it.toDouble() },
                            valueRange = 50f..1000f,
                            steps = 18,
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            FilledTonalButton(
                                onClick = {
                                    if (!hasForegroundLoc) {
                                        foregroundLocationLauncher.launch(
                                            arrayOf(
                                                Manifest.permission.ACCESS_FINE_LOCATION,
                                                Manifest.permission.ACCESS_COARSE_LOCATION,
                                            )
                                        )
                                        return@FilledTonalButton
                                    }
                                    isFetchingHomeGps = true
                                    scope.launch {
                                        LocationHelper.fetchCurrentCoordinates(context).fold(
                                            onSuccess = { (lat, lng) ->
                                                isFetchingHomeGps = false
                                                viewModel.saveHomeLocation(
                                                    context = context,
                                                    name = homeNameInput,
                                                    latitude = lat,
                                                    longitude = lng,
                                                    radiusMeters = homeRadiusMeters,
                                                )
                                                if (LocationHelper.isProbablyEmulator() &&
                                                    lat in 37.35..37.50 &&
                                                    lng in -122.20..-121.95
                                                ) {
                                                    snackbarHostState.showSnackbar(
                                                        "Preview emulator GPS is locked to California. Use Open Map to search your real home address."
                                                    )
                                                }
                                            },
                                            onFailure = { err ->
                                                isFetchingHomeGps = false
                                                snackbarHostState.showSnackbar(err.message ?: "GPS failed")
                                            }
                                        )
                                    }
                                },
                                enabled = !isFetchingHomeGps && !uiState.isSaving,
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("home_use_gps_button"),
                            ) {
                                if (isFetchingHomeGps) {
                                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                } else {
                                    Icon(imageVector = Icons.Filled.MyLocation, contentDescription = null, modifier = Modifier.size(18.dp))
                                }
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Use GPS")
                            }

                            OutlinedButton(
                                onClick = { mapPickerTarget = MapPickerTarget.Home },
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("home_pick_map_button"),
                            ) {
                                Icon(imageVector = Icons.Filled.Map, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Open Map")
                            }
                        }
                    }
                }

                // SECTION 2: Commute Stops
                ElevatedCard(
                    shape = MaterialTheme.shapes.large,
                    elevation = CardDefaults.elevatedCardElevation(defaultElevation = 2.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Filled.LocationOn,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = stringResource(R.string.setup_stops_section),
                                    style = MaterialTheme.typography.titleLarge,
                                )
                            }

                            FilledTonalButton(
                                onClick = {
                                    stopEditorState = StopEditorState(
                                        latitude = uiState.pair?.homeLatitude,
                                        longitude = uiState.pair?.homeLongitude,
                                    )
                                },
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("add_stop_button"),
                            ) {
                                Icon(imageVector = Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(text = stringResource(R.string.setup_add_stop))
                            }
                        }

                        if (uiState.stops.isEmpty()) {
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = "No stops added yet. Tap Add Stop to pin a bus stop or landmark using GPS or the interactive map.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(16.dp),
                                )
                            }
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                uiState.stops.forEachIndexed { index, stop ->
                                    StopItemRow(
                                        index = index + 1,
                                        stop = stop,
                                        onEdit = {
                                            stopEditorState = StopEditorState(
                                                existingStopId = stop.id,
                                                name = stop.name,
                                                latitude = stop.latitude,
                                                longitude = stop.longitude,
                                                radiusMeters = stop.radiusMeters,
                                            )
                                        },
                                        onDelete = { viewModel.deleteStop(context, stop.id) },
                                    )
                                }
                            }
                        }
                    }
                }

                // SECTION 3: Weekly Journey Schedule
                ElevatedCard(
                    shape = MaterialTheme.shapes.large,
                    elevation = CardDefaults.elevatedCardElevation(defaultElevation = 2.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Filled.Schedule,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = stringResource(R.string.setup_schedule_section),
                                    style = MaterialTheme.typography.titleLarge,
                                )
                            }
                            Switch(
                                checked = scheduleEnabled,
                                onCheckedChange = { scheduleEnabled = it },
                                modifier = Modifier.testTag("schedule_enabled_switch"),
                            )
                        }

                        Text(
                            text = "Tracking only starts during these days and hours using exact system alarms.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        val dayLabels = listOf(
                            1 to "Mon",
                            2 to "Tue",
                            3 to "Wed",
                            4 to "Thu",
                            5 to "Fri",
                            6 to "Sat",
                            7 to "Sun",
                        )

                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            dayLabels.forEach { (dayNum, label) ->
                                val selected = dayNum in selectedDays
                                FilterChip(
                                    selected = selected,
                                    onClick = {
                                        selectedDays = if (selected) {
                                            selectedDays - dayNum
                                        } else {
                                            selectedDays + dayNum
                                        }
                                    },
                                    label = { Text(label) },
                                    modifier = Modifier.minimumInteractiveComponentSize(),
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            OutlinedButton(
                                onClick = { pickingStartTime = true },
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("pick_start_time_button"),
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("Start", style = MaterialTheme.typography.labelMedium)
                                    Text(
                                        text = JourneyAlarmScheduler.formatMinutes(startMinutes),
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                }
                            }

                            OutlinedButton(
                                onClick = { pickingEndTime = true },
                                modifier = Modifier
                                    .weight(1f)
                                    .minimumInteractiveComponentSize()
                                    .testTag("pick_end_time_button"),
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text("End", style = MaterialTheme.typography.labelMedium)
                                    Text(
                                        text = JourneyAlarmScheduler.formatMinutes(endMinutes),
                                        style = MaterialTheme.typography.titleMedium,
                                    )
                                }
                            }
                        }

                        Button(
                            onClick = {
                                if (scheduleEnabled && selectedDays.isEmpty()) {
                                    scope.launch {
                                        snackbarHostState.showSnackbar("Select at least one day of the week for scheduled tracking.")
                                    }
                                    return@Button
                                }
                                if (scheduleEnabled && startMinutes == endMinutes) {
                                    scope.launch {
                                        snackbarHostState.showSnackbar("Start time and end time must be different.")
                                    }
                                    return@Button
                                }
                                viewModel.saveSchedule(
                                    context = context,
                                    schedule = ScheduleConfig(
                                        enabled = scheduleEnabled,
                                        daysOfWeek = selectedDays.sorted(),
                                        startMinutes = startMinutes,
                                        endMinutes = endMinutes,
                                    ),
                                )
                            },
                            enabled = !uiState.isSaving,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(54.dp)
                                .minimumInteractiveComponentSize()
                                .testTag("save_schedule_button"),
                        ) {
                            Icon(imageVector = Icons.Filled.Alarm, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(text = stringResource(R.string.setup_save_schedule))
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }

    // Add / Edit Stop Dialog
    val currentStopEditor = stopEditorState
    if (currentStopEditor != null) {
        StopEditorDialog(
            state = currentStopEditor,
            hasLocationPermission = hasForegroundLoc,
            onRequestLocationPermission = {
                foregroundLocationLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                    )
                )
            },
            onStateChange = { stopEditorState = it },
            onOpenMap = {
                mapPickerTarget = MapPickerTarget.Stop(currentStopEditor.existingStopId)
            },
            onSave = { finalState ->
                val lat = finalState.latitude ?: return@StopEditorDialog
                val lng = finalState.longitude ?: return@StopEditorDialog
                viewModel.saveStop(
                    context = context,
                    existingStopId = finalState.existingStopId,
                    name = finalState.name,
                    latitude = lat,
                    longitude = lng,
                    radiusMeters = finalState.radiusMeters,
                )
                stopEditorState = null
            },
            onDismiss = { stopEditorState = null },
        )
    }

    // MapLibre + OpenFreeMap Picker Dialog
    val activeMapTarget = mapPickerTarget
    if (activeMapTarget != null) {
        val initLat = when (activeMapTarget) {
            is MapPickerTarget.Home -> uiState.pair?.homeLatitude
            is MapPickerTarget.Stop -> stopEditorState?.latitude ?: uiState.pair?.homeLatitude
        }
        val initLng = when (activeMapTarget) {
            is MapPickerTarget.Home -> uiState.pair?.homeLongitude
            is MapPickerTarget.Stop -> stopEditorState?.longitude ?: uiState.pair?.homeLongitude
        }
        val radius = when (activeMapTarget) {
            is MapPickerTarget.Home -> homeRadiusMeters
            is MapPickerTarget.Stop -> stopEditorState?.radiusMeters ?: 150.0
        }
        val homePin = uiState.pair?.let { pair ->
            val lat = pair.homeLatitude
            val lng = pair.homeLongitude
            if (lat != null && lng != null) {
                Triple(pair.homeName?.ifBlank { null } ?: "Home", lat, lng)
            } else {
                null
            }
        }
        LocationPickerDialog(
            title = if (activeMapTarget is MapPickerTarget.Home) "Pick Home on Map" else "Pick Stop on Map",
            initialLatitude = initLat,
            initialLongitude = initLng,
            radiusMeters = radius,
            existingStops = uiState.stops,
            homePin = homePin,
            onRequestLocationPermission = {
                foregroundLocationLauncher.launch(
                    arrayOf(
                        Manifest.permission.ACCESS_FINE_LOCATION,
                        Manifest.permission.ACCESS_COARSE_LOCATION,
                    )
                )
            },
            onConfirm = { lat, lng, suggestedPlaceName ->
                when (activeMapTarget) {
                    is MapPickerTarget.Home -> {
                        viewModel.saveHomeLocation(context, homeNameInput, lat, lng, homeRadiusMeters)
                    }
                    is MapPickerTarget.Stop -> {
                        val current = stopEditorState ?: StopEditorState()
                        val updatedName = if (current.name.isBlank() && !suggestedPlaceName.isNullOrBlank()) {
                            suggestedPlaceName.take(80)
                        } else {
                            current.name
                        }
                        stopEditorState = current.copy(
                            name = updatedName,
                            latitude = lat,
                            longitude = lng,
                        )
                    }
                }
                mapPickerTarget = null
            },
            onDismiss = { mapPickerTarget = null },
        )
    }

    // Background Location Disclosure Dialog
    if (showDisclosureDialog) {
        BackgroundLocationDisclosureDialog(
            onAcceptDisclosure = {
                showDisclosureDialog = false
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    backgroundLocationLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                }
            },
            onDismiss = { showDisclosureDialog = false },
        )
    }

    // Time Pickers
    if (pickingStartTime) {
        TimePickerModal(
            title = "Journey Start Time",
            initialMinutes = startMinutes,
            onConfirm = {
                startMinutes = it
                pickingStartTime = false
            },
            onDismiss = { pickingStartTime = false },
        )
    }
    if (pickingEndTime) {
        TimePickerModal(
            title = "Journey End Time",
            initialMinutes = endMinutes,
            onConfirm = {
                endMinutes = it
                pickingEndTime = false
            },
            onDismiss = { pickingEndTime = false },
        )
    }
}

@Composable
private fun PermissionsSetupCard(
    hasForegroundLoc: Boolean,
    hasBackgroundLoc: Boolean,
    canExactAlarm: Boolean,
    hasNotifications: Boolean,
    onGrantForegroundLocation: () -> Unit,
    onGrantBackgroundLocation: () -> Unit,
    onGrantExactAlarm: () -> Unit,
    onGrantNotifications: () -> Unit,
) {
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
                    text = "Required for Scheduled Tracking",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
            if (!hasForegroundLoc) {
                FilledTonalButton(onClick = onGrantForegroundLocation, modifier = Modifier.fillMaxWidth()) {
                    Text("Allow Precise Location")
                }
            } else if (!hasBackgroundLoc) {
                FilledTonalButton(onClick = onGrantBackgroundLocation, modifier = Modifier.fillMaxWidth()) {
                    Text("Allow Background Location (\"All the time\")")
                }
            }
            if (!canExactAlarm) {
                FilledTonalButton(onClick = onGrantExactAlarm, modifier = Modifier.fillMaxWidth()) {
                    Text("Allow Exact Alarms (Schedule Start/End)")
                }
            }
            if (!hasNotifications) {
                FilledTonalButton(onClick = onGrantNotifications, modifier = Modifier.fillMaxWidth()) {
                    Text("Allow Tracking Notification")
                }
            }
        }
    }
}

@Composable
private fun StopItemRow(
    index: Int,
    stop: StopDocument,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.size(34.dp),
            ) {
                Column(
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = index.toString(),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
            Spacer(modifier = Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stop.name,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = String.format(
                        Locale.US,
                        "%.5f, %.5f • %d m",
                        stop.latitude,
                        stop.longitude,
                        stop.radiusMeters.roundToInt(),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onEdit, modifier = Modifier.minimumInteractiveComponentSize()) {
                Icon(imageVector = Icons.Filled.Edit, contentDescription = "Edit ${stop.name}")
            }
            IconButton(onClick = onDelete, modifier = Modifier.minimumInteractiveComponentSize()) {
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = "Delete ${stop.name}",
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun StopEditorDialog(
    state: StopEditorState,
    hasLocationPermission: Boolean,
    onRequestLocationPermission: () -> Unit,
    onStateChange: (StopEditorState) -> Unit,
    onOpenMap: () -> Unit,
    onSave: (StopEditorState) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isFetchingGps by remember { mutableStateOf(false) }
    var localError by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(text = if (state.existingStopId == null) "Add Commute Stop" else "Edit Stop")
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = state.name,
                    onValueChange = {
                        localError = null
                        onStateChange(state.copy(name = it.take(80)))
                    },
                    label = { Text("Stop name") },
                    placeholder = { Text("e.g. Jangalpalya bus stop") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("stop_name_input"),
                )

                Text(
                    text = "Trigger radius: ${state.radiusMeters.roundToInt()} meters",
                    style = MaterialTheme.typography.labelLarge,
                )
                Slider(
                    value = state.radiusMeters.toFloat(),
                    onValueChange = { onStateChange(state.copy(radiusMeters = it.toDouble())) },
                    valueRange = 50f..1000f,
                    steps = 18,
                )

                if (state.latitude != null && state.longitude != null) {
                    Text(
                        text = String.format(Locale.US, "Selected: %.5f, %.5f", state.latitude, state.longitude),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                } else {
                    Text(
                        text = "Choose coordinates using your current GPS or the interactive map:",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledTonalButton(
                        onClick = {
                            if (!hasLocationPermission) {
                                onRequestLocationPermission()
                                return@FilledTonalButton
                            }
                            isFetchingGps = true
                            localError = null
                            scope.launch {
                                LocationHelper.fetchCurrentCoordinates(context).fold(
                                    onSuccess = { (lat, lng) ->
                                        isFetchingGps = false
                                        onStateChange(state.copy(latitude = lat, longitude = lng))
                                        if (LocationHelper.isProbablyEmulator() &&
                                            lat in 37.35..37.50 &&
                                            lng in -122.20..-121.95
                                        ) {
                                            localError = "Emulator GPS is locked to California. Use Open Map to search your real stop."
                                        }
                                    },
                                    onFailure = { err ->
                                        isFetchingGps = false
                                        localError = err.message
                                    }
                                )
                            }
                        },
                        enabled = !isFetchingGps,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(if (isFetchingGps) "Getting GPS…" else "My Location")
                    }

                    OutlinedButton(
                        onClick = onOpenMap,
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("Open Map")
                    }
                }

                AnimatedVisibility(visible = localError != null) {
                    Text(
                        text = localError.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    when {
                        state.name.isBlank() -> localError = "Enter a stop name."
                        state.latitude == null || state.longitude == null ->
                            localError = "Pick a location via GPS or the interactive map."
                        else -> onSave(state)
                    }
                },
                modifier = Modifier.testTag("save_stop_confirm_button"),
            ) {
                Text("Save Stop")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimePickerModal(
    title: String,
    initialMinutes: Int,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val pickerState = rememberTimePickerState(
        initialHour = (initialMinutes / 60).coerceIn(0, 23),
        initialMinute = (initialMinutes % 60).coerceIn(0, 59),
        is24Hour = false,
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            TimePicker(state = pickerState)
        },
        confirmButton = {
            Button(onClick = { onConfirm(pickerState.hour * 60 + pickerState.minute) }) {
                Text("Set Time")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
