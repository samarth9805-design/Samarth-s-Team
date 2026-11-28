package com.example.ui.child

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.model.PairDocument
import com.example.data.model.ScheduleConfig
import com.example.data.model.StopDocument
import com.example.data.repository.JourneyRepository
import com.example.data.repository.PairingRepository
import com.example.data.repository.UserPreferences
import com.example.data.repository.UserPreferencesRepository
import com.example.location.LocationHelper
import com.example.schedule.JourneyAlarmScheduler
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ChildSetupUiState(
    val isLoading: Boolean = true,
    val pair: PairDocument? = null,
    val stops: List<StopDocument> = emptyList(),
    val prefs: UserPreferences = UserPreferences(),
    val isSaving: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
)

class ChildSetupViewModel(
    private val pairingRepository: PairingRepository,
    private val journeyRepository: JourneyRepository,
    private val prefsRepository: UserPreferencesRepository,
    private val pairCode: String,
    private val currentUserId: String,
) : ViewModel() {

    private data class ActionStatus(
        val isSaving: Boolean = false,
        val statusMessage: String? = null,
        val errorMessage: String? = null,
    )

    private val actionStatus = MutableStateFlow(ActionStatus())

    private val pairFlow = pairingRepository.observePair(pairCode)
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing pair $pairCode", rootError)
            actionStatus.update { it.copy(errorMessage = rootError.message ?: "Failed to load pairing.") }
            emit(null)
        }

    private val stopsFlow = journeyRepository.observeStops(pairCode, isChild = true)
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing stops for $pairCode", rootError)
            actionStatus.update { it.copy(errorMessage = rootError.message ?: "Failed to load stops.") }
            emit(emptyList())
        }

    val uiState: StateFlow<ChildSetupUiState> = combine(
        pairFlow,
        stopsFlow,
        prefsRepository.preferences,
        actionStatus,
    ) { pair, stops, prefs, status ->
        ChildSetupUiState(
            isLoading = pair == null && status.errorMessage == null,
            pair = pair,
            stops = stops,
            prefs = prefs,
            isSaving = status.isSaving,
            statusMessage = status.statusMessage,
            errorMessage = status.errorMessage,
        )
    }
        .onEach { state ->
            val pair = state.pair
            if (pair != null && pair.childUserId == currentUserId) {
                prefsRepository.syncPairRouteSnapshot(pair, state.stops)
            }
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = ChildSetupUiState(),
        )

    fun saveHomeLocation(
        name: String,
        latitude: Double,
        longitude: Double,
        radiusMeters: Double,
    ) {
        viewModelScope.launch {
            actionStatus.update { it.copy(isSaving = true, errorMessage = null, statusMessage = null) }
            val result = journeyRepository.saveHomeLocation(
                pairCode = pairCode,
                homeName = name,
                latitude = latitude,
                longitude = longitude,
                radiusMeters = radiusMeters,
            )
            result.fold(
                onSuccess = {
                    actionStatus.update { it.copy(isSaving = false, statusMessage = "Home location saved.") }
                },
                onFailure = { error ->
                    actionStatus.update {
                        it.copy(isSaving = false, errorMessage = error.message ?: "Failed to save home location.")
                    }
                }
            )
        }
    }

    fun saveStop(
        existingStopId: String?,
        name: String,
        latitude: Double,
        longitude: Double,
        radiusMeters: Double,
    ) {
        val parentUserId = uiState.value.pair?.parentUserId.orEmpty()
        if (parentUserId.isBlank()) {
            actionStatus.update { it.copy(errorMessage = "Pairing info not loaded yet.") }
            return
        }
        val nextIndex = uiState.value.stops.size
        viewModelScope.launch {
            actionStatus.update { it.copy(isSaving = true, errorMessage = null, statusMessage = null) }
            val result = journeyRepository.saveStop(
                pairCode = pairCode,
                parentUserId = parentUserId,
                existingStopId = existingStopId,
                name = name,
                latitude = latitude,
                longitude = longitude,
                radiusMeters = radiusMeters,
                orderIndex = existingStopId?.let { id ->
                    uiState.value.stops.firstOrNull { it.id == id }?.orderIndex?.toInt()
                } ?: nextIndex,
            )
            result.fold(
                onSuccess = {
                    actionStatus.update { it.copy(isSaving = false, statusMessage = "Stop saved.") }
                },
                onFailure = { error ->
                    actionStatus.update {
                        it.copy(isSaving = false, errorMessage = error.message ?: "Failed to save stop.")
                    }
                }
            )
        }
    }

    fun deleteStop(stopId: String) {
        viewModelScope.launch {
            actionStatus.update { it.copy(isSaving = true, errorMessage = null, statusMessage = null) }
            journeyRepository.deleteStop(pairCode, stopId).fold(
                onSuccess = {
                    actionStatus.update { it.copy(isSaving = false, statusMessage = "Stop removed.") }
                },
                onFailure = { error ->
                    actionStatus.update {
                        it.copy(isSaving = false, errorMessage = error.message ?: "Failed to remove stop.")
                    }
                }
            )
        }
    }

    fun saveSchedule(context: Context, schedule: ScheduleConfig) {
        viewModelScope.launch {
            actionStatus.update { it.copy(isSaving = true, errorMessage = null, statusMessage = null) }
            journeyRepository.saveSchedule(pairCode, schedule).fold(
                onSuccess = {
                    val pair = uiState.value.pair
                    if (pair != null) {
                        prefsRepository.syncPairRouteSnapshot(
                            pair.copy(
                                scheduleEnabled = schedule.enabled,
                                scheduleDays = schedule.daysOfWeek.map { it.toLong() },
                                scheduleStartMinutes = schedule.startMinutes.toLong(),
                                scheduleEndMinutes = schedule.endMinutes.toLong(),
                            ),
                            uiState.value.stops,
                        )
                    }
                    JourneyAlarmScheduler.syncAlarmsAndCurrentWindow(
                        context = context.applicationContext,
                        schedule = schedule,
                        hasLocationPermission = LocationHelper.hasForegroundLocationPermission(context),
                        completedJourneyId = if (schedule.enabled) "" else uiState.value.prefs.completedJourneyId,
                    )
                    val msg = if (schedule.enabled) {
                        "Schedule saved & exact alarms armed."
                    } else {
                        "Schedule disabled & alarms cleared."
                    }
                    actionStatus.update { it.copy(isSaving = false, statusMessage = msg) }
                },
                onFailure = { error ->
                    actionStatus.update {
                        it.copy(isSaving = false, errorMessage = error.message ?: "Failed to save schedule.")
                    }
                }
            )
        }
    }

    fun syncAlarmsNow(context: Context) {
        val pair = uiState.value.pair ?: return
        val schedule = ScheduleConfig(
            enabled = pair.scheduleEnabled,
            daysOfWeek = pair.activeDaysOfWeek,
            startMinutes = (pair.scheduleStartMinutes ?: (17L * 60L)).toInt(),
            endMinutes = (pair.scheduleEndMinutes ?: (20L * 60L)).toInt(),
        )
        JourneyAlarmScheduler.syncAlarmsAndCurrentWindow(
            context = context.applicationContext,
            schedule = schedule,
            hasLocationPermission = LocationHelper.hasForegroundLocationPermission(context),
            completedJourneyId = uiState.value.prefs.completedJourneyId,
        )
    }

    fun clearMessages() {
        actionStatus.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    private companion object {
        const val TAG = "ChildSetupVM"
    }
}
