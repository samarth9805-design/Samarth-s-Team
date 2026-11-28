package com.example.ui.child

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.EditLocationAlt
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LocationOff
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Pin
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.VerifiedUser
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
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.model.PairDocument
import com.example.data.model.StopDocument
import com.example.schedule.JourneyAlarmScheduler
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
                        text = "ReachCall • Child",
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
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            AnimatedContent(
                targetState = uiState,
                label = "child_pairing_state",
                modifier = Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxSize(),
            ) { state ->
                when (state) {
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
                        ChildPairedHomeContent(
                            pair = state.pair,
                            stops = state.stops,
                            trackingActive = state.trackingActive,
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
    val submitAndClearFocus = {
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        onSubmit()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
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

@Composable
private fun ChildPairedHomeContent(
    pair: PairDocument,
    stops: List<StopDocument>,
    trackingActive: Boolean,
    onOpenSetup: () -> Unit,
    onOpenPermissions: () -> Unit,
    onLeavePairing: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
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
                        text = if (trackingActive) {
                            "ReachCall is monitoring your configured stops until you reach Home or the window ends."
                        } else {
                            "Your location is not being monitored outside scheduled hours."
                        },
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
            }
        }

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
}
