package com.example.ui.child

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.model.CallStatus
import com.example.data.model.ChildCallHistoryEntry
import com.example.data.model.PairDocument
import com.example.data.model.StopDocument
import com.example.data.model.UserRole
import com.example.data.repository.JourneyRepository
import com.example.data.repository.PairingRepository
import com.example.data.repository.UserPreferencesRepository
import com.example.location.ArrivalProcessor
import com.example.location.LocationHelper
import com.example.receiver.ParentWatchdogReceiver
import com.example.schedule.JourneyAlarmScheduler
import com.example.service.JourneyTrackingService
import com.example.service.NotificationHelper
import com.example.service.ParentListenerService
import com.example.service.TrackingTelemetry
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ChildPairingFormState(
    val codeInput: String = "",
    val nameInput: String = "",
    val isSubmitting: Boolean = false,
    val errorMessage: String? = null,
)

sealed interface ChildPairingUiState {
    data object Checking : ChildPairingUiState
    data class EnterCode(val form: ChildPairingFormState = ChildPairingFormState()) : ChildPairingUiState
    data class Paired(
        val pair: PairDocument,
        val stops: List<StopDocument> = emptyList(),
        val trackingActive: Boolean = false,
        val activeJourneyId: String = "",
        val completedJourneyId: String = "",
        val triggeredStopIds: Set<String> = emptySet(),
        val telemetry: TrackingTelemetry = TrackingTelemetry(),
        val isCheckingGps: Boolean = false,
        val callHistory: List<ChildCallHistoryEntry> = emptyList(),
    ) : ChildPairingUiState
}

class ChildPairingViewModel(
    private val pairingRepository: PairingRepository,
    private val journeyRepository: JourneyRepository,
    private val prefsRepository: UserPreferencesRepository,
    private val currentUserId: String,
) : ViewModel() {

    private val _uiState = MutableStateFlow<ChildPairingUiState>(ChildPairingUiState.Checking)
    val uiState: StateFlow<ChildPairingUiState> = _uiState.asStateFlow()

    private val manualTelemetryFlow = MutableStateFlow<TrackingTelemetry?>(null)
    private val isCheckingGpsFlow = MutableStateFlow(false)
    private var observeJob: Job? = null
    private var eventsSyncJob: Job? = null

    init {
        restoreExistingPairing()
    }

    private fun restoreExistingPairing() {
        viewModelScope.launch {
            val prefs = prefsRepository.preferences.first()
            val savedCode = prefs.activePairCode
            if (!savedCode.isNullOrBlank() && PairingRepository.PAIR_CODE_REGEX.matches(savedCode)) {
                startObservingPair(savedCode)
                return@launch
            }

            val remoteExisting = pairingRepository.findExistingPairForUser(UserRole.CHILD).getOrNull()
            if (remoteExisting != null && remoteExisting.id.isNotBlank()) {
                prefsRepository.setActivePairCode(remoteExisting.id, remoteExisting.childName)
                startObservingPair(remoteExisting.id)
                return@launch
            }

            _uiState.value = ChildPairingUiState.EnterCode(
                ChildPairingFormState(nameInput = prefs.childName)
            )
        }
    }

    fun onCodeChanged(raw: String) {
        val digitsOnly = raw.filter { it.isDigit() }.take(6)
        updateForm { it.copy(codeInput = digitsOnly, errorMessage = null) }
    }

    fun onNameChanged(raw: String) {
        val clipped = raw.take(40)
        updateForm { it.copy(nameInput = clipped, errorMessage = null) }
    }

    fun submitPairing() {
        val current = (_uiState.value as? ChildPairingUiState.EnterCode)?.form ?: return
        val code = current.codeInput.trim()
        val name = current.nameInput.trim()

        if (!PairingRepository.PAIR_CODE_REGEX.matches(code)) {
            updateForm { it.copy(errorMessage = "Please enter the full 6-digit pairing code.") }
            return
        }
        if (name.isEmpty()) {
            updateForm { it.copy(errorMessage = "Please enter your name so the parent knows who is paired.") }
            return
        }

        updateForm { it.copy(isSubmitting = true, errorMessage = null) }
        viewModelScope.launch {
            val result = pairingRepository.claimPair(code, name)
            result.fold(
                onSuccess = { claimed ->
                    prefsRepository.syncPairRouteSnapshot(claimed)
                    startObservingPair(claimed.id)
                },
                onFailure = { error ->
                    updateForm {
                        it.copy(
                            isSubmitting = false,
                            errorMessage = error.message ?: "Could not claim pairing code.",
                        )
                    }
                }
            )
        }
    }

    fun leavePairing(context: Context) {
        val appContext = context.applicationContext
        observeJob?.cancel()
        eventsSyncJob?.cancel()
        JourneyAlarmScheduler.cancelAlarms(appContext)
        JourneyTrackingService.stop(appContext)
        ParentListenerService.stop(appContext)
        viewModelScope.launch {
            prefsRepository.clearTrackingState()
            prefsRepository.setActivePairCode(null, null)
            val savedName = prefsRepository.preferences.first().childName
            _uiState.value = ChildPairingUiState.EnterCode(
                ChildPairingFormState(nameInput = savedName)
            )
        }
    }

    fun switchRole(context: Context, onSwitched: () -> Unit) {
        val appContext = context.applicationContext
        observeJob?.cancel()
        eventsSyncJob?.cancel()
        JourneyAlarmScheduler.cancelAlarms(appContext)
        JourneyTrackingService.stop(appContext)
        ParentListenerService.stop(appContext)
        viewModelScope.launch {
            prefsRepository.clearAllRoleAndPairing()
            onSwitched()
        }
    }

    fun startSyncingCallHistory(context: Context, pairCode: String) {
        val appContext = context.applicationContext
        eventsSyncJob?.cancel()
        eventsSyncJob = viewModelScope.launch {
            journeyRepository.observeChildEvents(pairCode)
                .catch { Log.w(TAG, "Error observing child call outcomes for $pairCode", it) }
                .collect { events ->
                    if (events.isEmpty()) return@collect
                    val entries = events
                        .filter { it.id.isNotBlank() }
                        .map { ev ->
                            val createdMs = ev.createdAt?.toDate()?.time ?: System.currentTimeMillis()
                            val updatedMs = ev.updatedAt?.toDate()?.time ?: createdMs
                            ChildCallHistoryEntry(
                                eventId = ev.id,
                                stopName = ev.stopName.ifBlank { "Stop" },
                                journeyId = ev.journeyId,
                                status = CallStatus.fromStored(ev.callStatus, ev.handled),
                                eventTimestampMillis = createdMs,
                                updatedTimestampMillis = updatedMs,
                            )
                        }
                    prefsRepository.upsertChildCallHistory(entries)
                    val prefs = prefsRepository.preferences.first()
                    val now = System.currentTimeMillis()
                    entries
                        .filter { it.status != CallStatus.PENDING }
                        .forEach { entry ->
                            val key = "${entry.eventId}:${entry.status.name}"
                            if (key !in prefs.notifiedCallOutcomeIds) {
                                val isRecent = (now - entry.updatedTimestampMillis) <= 30 * 60_000L
                                if (isRecent) {
                                    NotificationHelper.postChildParentCallStatusNotification(
                                        context = appContext,
                                        eventId = entry.eventId,
                                        stopName = entry.stopName,
                                        status = entry.status,
                                    )
                                }
                                prefsRepository.markCallOutcomeNotified(key)
                            }
                        }
                }
        }
    }

    fun deleteCallHistoryEntry(eventId: String) {
        viewModelScope.launch {
            prefsRepository.deleteChildCallHistoryEntry(eventId)
        }
    }

    fun clearCallHistory() {
        viewModelScope.launch {
            prefsRepository.clearChildCallHistory()
        }
    }

    fun syncScheduleAlarmsIfReady(context: Context) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            val prefs = prefsRepository.preferences.first()
            if (prefs.role == UserRole.CHILD && prefs.schedule.enabled) {
                JourneyAlarmScheduler.syncAlarmsAndCurrentWindow(
                    context = appContext,
                    schedule = prefs.schedule,
                    hasLocationPermission = LocationHelper.hasForegroundLocationPermission(appContext),
                    completedJourneyId = prefs.completedJourneyId,
                )
            }
        }
    }

    private fun startObservingPair(pairCode: String) {
        observeJob?.cancel()
        observeJob = viewModelScope.launch {
            val pairFlow = pairingRepository.observePair(pairCode)
            val stopsFlow = journeyRepository.observeStops(pairCode, isChild = true)
                .catch { emit(emptyList()) }

            val remoteFlow = combine(pairFlow, stopsFlow) { pair, stops -> pair to stops }
                .onEach { (pair, stops) ->
                    if (pair != null && pair.childUserId == currentUserId) {
                        prefsRepository.syncPairRouteSnapshot(pair, stops)
                    }
                }

            val liveTelemetryFlow = combine(
                JourneyTrackingService.telemetry,
                manualTelemetryFlow,
                isCheckingGpsFlow,
            ) { serviceTelemetry, manualTelemetry, checkingGps ->
                val latestTelemetry = when {
                    manualTelemetry == null -> serviceTelemetry
                    manualTelemetry.lastFixTimestampMillis >= serviceTelemetry.lastFixTimestampMillis -> manualTelemetry
                    else -> serviceTelemetry
                }
                latestTelemetry to checkingGps
            }

            combine(
                remoteFlow,
                prefsRepository.preferences,
                liveTelemetryFlow,
            ) { (pair, stops), prefs, (telemetry, checkingGps) ->
                DataTuple(pair, stops, prefs, telemetry, checkingGps)
            }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val rootError = firestoreError ?: error
                    Log.w(TAG, "Error observing child pair $pairCode", rootError)
                    prefsRepository.setActivePairCode(null, null)
                    _uiState.value = ChildPairingUiState.EnterCode(
                        ChildPairingFormState(
                            errorMessage = rootError.message ?: "Unable to load pairing."
                        )
                    )
                }
                .collect { data ->
                    val pair = data.pair
                    if (pair != null && pair.childUserId == currentUserId) {
                        _uiState.value = ChildPairingUiState.Paired(
                            pair = pair,
                            stops = data.stops,
                            trackingActive = data.prefs.trackingActive,
                            activeJourneyId = data.prefs.activeJourneyId,
                            completedJourneyId = data.prefs.completedJourneyId,
                            triggeredStopIds = data.prefs.triggeredStopIds,
                            telemetry = data.telemetry,
                            isCheckingGps = data.isCheckingGps,
                            callHistory = data.prefs.childCallHistory,
                        )
                    } else {
                        prefsRepository.clearTrackingState()
                        prefsRepository.setActivePairCode(null, null)
                        val savedName = prefsRepository.preferences.first().childName
                        _uiState.value = ChildPairingUiState.EnterCode(
                            ChildPairingFormState(nameInput = savedName)
                        )
                    }
                }
        }
    }

    fun ensureSinglePhoneParentAlerts(context: Context, pair: PairDocument) {
        if (pair.parentUserId != currentUserId || pair.id.isBlank()) return
        val appContext = context.applicationContext
        viewModelScope.launch {
            val prefs = prefsRepository.preferences.first()
            if (prefs.parentListeningEnabled) {
                ParentWatchdogReceiver.scheduleNext(appContext)
                runCatching { ParentListenerService.start(appContext, pair.id) }
            }
        }
    }

    fun checkCurrentLocation(context: Context) {
        val appContext = context.applicationContext
        if (isCheckingGpsFlow.value) return
        viewModelScope.launch {
            isCheckingGpsFlow.value = true
            try {
                val locEnabled = LocationHelper.isLocationServicesEnabled(appContext)
                val result = LocationHelper.fetchCurrentCoordinates(appContext)
                val fix = result.getOrNull()
                if (fix != null) {
                    manualTelemetryFlow.value = TrackingTelemetry(
                        lastLatitude = fix.first,
                        lastLongitude = fix.second,
                        lastFixTimestampMillis = System.currentTimeMillis(),
                        locationServicesEnabled = locEnabled,
                        statusNote = null,
                    )
                    val prefs = prefsRepository.preferences.first()
                    val pairCode = prefs.activePairCode.orEmpty()
                    if (pairCode.isNotBlank() && prefs.trackingActive) {
                        journeyRepository.publishChildLiveLocation(
                            context = appContext,
                            pairCode = pairCode,
                            latitude = fix.first,
                            longitude = fix.second,
                            accuracyMeters = null,
                        )
                    }
                    if (prefs.trackingActive) {
                        ArrivalProcessor.processLocationOrGeofences(
                            context = appContext,
                            latitude = fix.first,
                            longitude = fix.second,
                        )
                    }
                } else {
                    val prev = manualTelemetryFlow.value ?: JourneyTrackingService.telemetry.value
                    manualTelemetryFlow.value = prev.copy(
                        lastFixTimestampMillis = System.currentTimeMillis(),
                        locationServicesEnabled = locEnabled,
                        statusNote = result.exceptionOrNull()?.message
                            ?: "Unable to obtain GPS fix.",
                    )
                }
            } finally {
                isCheckingGpsFlow.value = false
            }
        }
    }

    fun onForegroundLocationFix(
        context: Context,
        latitude: Double,
        longitude: Double,
        accuracyMeters: Float?,
    ) {
        val appContext = context.applicationContext
        manualTelemetryFlow.value = TrackingTelemetry(
            lastLatitude = latitude,
            lastLongitude = longitude,
            accuracyMeters = accuracyMeters,
            lastFixTimestampMillis = System.currentTimeMillis(),
            locationServicesEnabled = LocationHelper.isLocationServicesEnabled(appContext),
            statusNote = null,
        )
        viewModelScope.launch {
            val prefs = prefsRepository.preferences.first()
            val pairCode = prefs.activePairCode.orEmpty()
            if (pairCode.isNotBlank() && prefs.trackingActive) {
                journeyRepository.publishChildLiveLocation(
                    context = appContext,
                    pairCode = pairCode,
                    latitude = latitude,
                    longitude = longitude,
                    accuracyMeters = accuracyMeters,
                )
            }
            if (prefs.trackingActive) {
                ArrivalProcessor.processLocationOrGeofences(
                    context = appContext,
                    latitude = latitude,
                    longitude = longitude,
                )
            }
        }
    }

    private data class DataTuple(
        val pair: PairDocument?,
        val stops: List<StopDocument>,
        val prefs: com.example.data.repository.UserPreferences,
        val telemetry: TrackingTelemetry,
        val isCheckingGps: Boolean,
    )

    private inline fun updateForm(transform: (ChildPairingFormState) -> ChildPairingFormState) {
        _uiState.update { state ->
            if (state is ChildPairingUiState.EnterCode) {
                ChildPairingUiState.EnterCode(transform(state.form))
            } else {
                state
            }
        }
    }

    override fun onCleared() {
        observeJob?.cancel()
        eventsSyncJob?.cancel()
        super.onCleared()
    }

    private companion object {
        const val TAG = "ChildPairingVM"
    }
}
