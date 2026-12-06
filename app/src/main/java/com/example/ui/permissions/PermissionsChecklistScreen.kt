package com.example.ui.permissions

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.PhoneInTalk
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.R
import com.example.data.model.UserRole
import com.example.data.repository.UserPreferencesRepository
import com.example.location.LocationHelper
import com.example.schedule.JourneyAlarmScheduler
import com.example.service.NotificationHelper
import com.example.ui.child.BackgroundLocationDisclosureDialog
import com.example.ui.components.CopyrightFooter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private data class PermissionChecklistItem(
    val id: String,
    val title: String,
    val description: String,
    val icon: ImageVector,
    val isGranted: Boolean,
    val actionLabel: String,
    val onAction: () -> Unit,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PermissionsChecklistScreen(
    role: UserRole,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasFineLocation by remember { mutableStateOf(LocationHelper.hasFineLocationPermission(context)) }
    var hasBackgroundLocation by remember { mutableStateOf(LocationHelper.hasBackgroundLocationPermission(context)) }
    var canExactAlarms by remember { mutableStateOf(JourneyAlarmScheduler.canScheduleExactAlarms(context)) }
    var hasNotifications by remember { mutableStateOf(LocationHelper.hasNotificationPermission(context)) }
    var canFullScreenIntent by remember { mutableStateOf(NotificationHelper.canUseFullScreenIntent(context)) }
    var isBatteryUnrestricted by remember { mutableStateOf(NotificationHelper.isIgnoringBatteryOptimizations(context)) }

    var showDisclosureDialog by remember { mutableStateOf(false) }

    fun refreshStates() {
        hasFineLocation = LocationHelper.hasFineLocationPermission(context)
        hasBackgroundLocation = LocationHelper.hasBackgroundLocationPermission(context)
        canExactAlarms = JourneyAlarmScheduler.canScheduleExactAlarms(context)
        hasNotifications = LocationHelper.hasNotificationPermission(context)
        canFullScreenIntent = NotificationHelper.canUseFullScreenIntent(context)
        isBatteryUnrestricted = NotificationHelper.isIgnoringBatteryOptimizations(context)
    }

    val scope = androidx.compose.runtime.rememberCoroutineScope()

    DisposableEffect(lifecycleOwner, role) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshStates()
                if (role == UserRole.CHILD) {
                    scope.launch {
                        val prefs = UserPreferencesRepository(context).preferences.first()
                        if (prefs.schedule.enabled) {
                            JourneyAlarmScheduler.syncAlarmsAndCurrentWindow(
                                context = context,
                                schedule = prefs.schedule,
                                hasLocationPermission = LocationHelper.hasForegroundLocationPermission(context),
                                completedJourneyId = prefs.completedJourneyId,
                            )
                        }
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val fineLocationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshStates()
    }

    val backgroundLocationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        refreshStates()
    }

    val notificationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        refreshStates()
    }

    val items = buildList {
        if (role != UserRole.PARENT) {
            add(
                PermissionChecklistItem(
                    id = "fine_location",
                    title = "Precise Location",
                    description = "Needed to pin stops with GPS and detect geofence crossings along the commute.",
                    icon = Icons.Filled.MyLocation,
                    isGranted = hasFineLocation,
                    actionLabel = "Grant Location",
                    onAction = {
                        fineLocationLauncher.launch(
                            arrayOf(
                                Manifest.permission.ACCESS_FINE_LOCATION,
                                Manifest.permission.ACCESS_COARSE_LOCATION,
                            )
                        )
                    },
                )
            )
            add(
                PermissionChecklistItem(
                    id = "background_location",
                    title = "Background Location (Allow all the time)",
                    description = "Lets scheduled geofences trigger even when the screen is off during journey hours.",
                    icon = Icons.Filled.LocationOn,
                    isGranted = hasBackgroundLocation,
                    actionLabel = "Review & Allow",
                    onAction = {
                        if (!hasFineLocation) {
                            fineLocationLauncher.launch(
                                arrayOf(
                                    Manifest.permission.ACCESS_FINE_LOCATION,
                                    Manifest.permission.ACCESS_COARSE_LOCATION,
                                )
                            )
                        } else {
                            showDisclosureDialog = true
                        }
                    },
                )
            )
        }

        add(
            PermissionChecklistItem(
                id = "exact_alarm",
                title = "Alarms & Reminders (Exact Alarms)",
                description = if (role == UserRole.PARENT) {
                    "Keeps background call-alert checks waking reliably when the app is closed or swiped away."
                } else {
                    "Starts and stops journey tracking strictly at your scheduled start and end times, even in Doze mode."
                },
                icon = Icons.Filled.Alarm,
                isGranted = canExactAlarms,
                actionLabel = "Open Alarm Settings",
                onAction = { JourneyAlarmScheduler.openExactAlarmSettings(context) },
            )
        )

        add(
            PermissionChecklistItem(
                id = "notifications",
                title = "Notifications",
                description = if (role == UserRole.PARENT) {
                    "Keeps ReachCall listening active and shows high-priority incoming call alerts."
                } else {
                    "Displays the persistent tracking notice whenever a scheduled journey is running."
                },
                icon = Icons.Filled.NotificationsActive,
                isGranted = hasNotifications,
                actionLabel = "Allow Notifications",
                onAction = {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !hasNotifications) {
                        notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    } else {
                        NotificationHelper.openAppNotificationSettings(context)
                    }
                },
            )
        )

        if (role != UserRole.CHILD) {
            add(
                PermissionChecklistItem(
                    id = "full_screen_intent",
                    title = "Full-Screen Lock-Screen Alerts",
                    description = "Opens the Answer/Decline call screen over the lock screen when your child crosses a stop.",
                    icon = Icons.Filled.PhoneInTalk,
                    isGranted = canFullScreenIntent,
                    actionLabel = "Allow Full-Screen",
                    onAction = { NotificationHelper.openFullScreenIntentSettings(context) },
                )
            )
        }

        add(
            PermissionChecklistItem(
                id = "battery_optimization",
                title = "Unrestricted Battery Usage",
                description = "Recommended so Android does not pause scheduled tracking or the parent listener service.",
                icon = Icons.Filled.BatteryChargingFull,
                isGranted = isBatteryUnrestricted,
                actionLabel = "Open Battery Settings",
                onAction = { NotificationHelper.openBatteryOptimizationSettings(context) },
            )
        )
    }

    val grantedCount = items.count { it.isGranted }
    val totalCount = items.size
    val allReady = grantedCount == totalCount

    Scaffold(
        modifier = modifier.fillMaxSize(),
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.permissions_title),
                        style = MaterialTheme.typography.titleLarge,
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("permissions_back_button"),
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
                    .widthIn(max = 620.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                // Readiness Summary Banner
                ElevatedCard(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.elevatedCardColors(
                        containerColor = if (allReady) {
                            MaterialTheme.colorScheme.tertiaryContainer
                        } else {
                            MaterialTheme.colorScheme.primaryContainer
                        },
                    ),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                imageVector = if (allReady) Icons.Filled.CheckCircle else Icons.Filled.VerifiedUser,
                                contentDescription = null,
                                tint = if (allReady) {
                                    MaterialTheme.colorScheme.onTertiaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                },
                                modifier = Modifier.size(30.dp),
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (allReady) {
                                        stringResource(R.string.permissions_all_ready)
                                    } else {
                                        "$grantedCount of $totalCount permissions ready"
                                    },
                                    style = MaterialTheme.typography.titleLarge,
                                    color = if (allReady) {
                                        MaterialTheme.colorScheme.onTertiaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    },
                                )
                                Text(
                                    text = stringResource(R.string.permissions_subtitle),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = (if (allReady) {
                                        MaterialTheme.colorScheme.onTertiaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    }).copy(alpha = 0.85f),
                                )
                            }
                        }

                        LinearProgressIndicator(
                            progress = { if (totalCount == 0) 1f else grantedCount.toFloat() / totalCount.toFloat() },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp),
                        )
                    }
                }

                // Individual Permission Rows
                items.forEach { item ->
                    PermissionChecklistCard(item = item)
                }

                // OEM Auto-Launch & Background Activity Helper Card
                val oemGuidance = remember { NotificationHelper.oemBackgroundGuidance() }
                ElevatedCard(
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.elevatedCardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("oem_background_helper_card"),
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.BatteryChargingFull,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.size(22.dp),
                            )
                            Text(
                                text = stringResource(R.string.permissions_oem_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                        Text(
                            text = oemGuidance,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.9f),
                        )
                        FilledTonalButton(
                            onClick = { NotificationHelper.openOemAutoStartSettings(context) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("open_oem_autostart_button"),
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Settings,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(stringResource(R.string.permissions_oem_button))
                        }
                    }
                }

                OutlinedButton(
                    onClick = { NotificationHelper.openAppDetailsSettings(context) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .minimumInteractiveComponentSize()
                        .testTag("open_app_settings_button"),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Settings,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(stringResource(R.string.permissions_open_app_settings))
                }

                CopyrightFooter()
                Spacer(modifier = Modifier.height(12.dp))
            }
        }
    }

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
}

@Composable
private fun PermissionChecklistCard(item: PermissionChecklistItem) {
    ElevatedCard(
        shape = MaterialTheme.shapes.medium,
        elevation = CardDefaults.elevatedCardElevation(defaultElevation = 2.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("permission_item_${item.id}"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    color = if (item.isGranted) {
                        MaterialTheme.colorScheme.tertiaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.size(44.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(
                            imageVector = item.icon,
                            contentDescription = null,
                            tint = if (item.isGranted) {
                                MaterialTheme.colorScheme.onTertiaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.size(22.dp),
                        )
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = item.description,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                Icon(
                    imageVector = if (item.isGranted) Icons.Filled.CheckCircle else Icons.Filled.RadioButtonUnchecked,
                    contentDescription = if (item.isGranted) {
                        stringResource(R.string.permissions_granted)
                    } else {
                        stringResource(R.string.permissions_action_needed)
                    },
                    tint = if (item.isGranted) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.outline
                    },
                    modifier = Modifier.size(26.dp),
                )
            }

            if (!item.isGranted) {
                Button(
                    onClick = item.onAction,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .minimumInteractiveComponentSize()
                        .testTag("grant_${item.id}_button"),
                ) {
                    Text(text = item.actionLabel)
                }
            } else {
                FilledTonalButton(
                    onClick = item.onAction,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .minimumInteractiveComponentSize(),
                ) {
                    Text(text = "${stringResource(R.string.permissions_granted)} • Review")
                }
            }
        }
    }
}
