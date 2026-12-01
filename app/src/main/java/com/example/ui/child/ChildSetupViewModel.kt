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
import com.example.service.JourneyTrackingService
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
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

    private val remoteFlow = combine(pairFlow, stopsFlow) { pair, stops -> pair to stops }
        .onEach { (pair, stops) ->
            if (pair != null && pair.childUserId == currentUserId) {
                prefsRepository.syncPairRouteSnapshot(pair, stops)
            }
        }

    val uiState: StateFlow<ChildSetupUiState> = combine(
        remoteFlow,
        prefsRepository.preferences,
        actionStatus,
    ) { (pair, stops), prefs, status ->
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
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000L),
            initialValue = ChildSetupUiState(),
        )

    fun saveHomeLocation(
        context: Context,
        name: String,
        latitude: Double,
        longitude: Double,
        radiusMeters: Double,
    ) {
        val appContext = context.applicationContext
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
                    uiState.value.pair?.let { pair ->
                        prefsRepository.syncPairRouteSnapshot(
                            pair.copy(
                                homeName = name.trim().ifBlank { "Home" }.take(80),
                                homeLatitude = latitude,
                                homeLongitude = longitude,
                                homeRadiusMeters = radiusMeters.coerceIn(50.0, 5000.0),
                            ),
                            uiState.value.stops,
                        )
                    }
                    JourneyTrackingService.refreshIfRunning(appContext)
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
        context: Context,
        existingStopId: String?,
        name: String,
        latitude: Double,
        longitude: Double,
        radiusMeters: Double,
    ) {
        val appContext = context.applicationContext
        val parentUserId = uiState.value.pair?.parentUserId.orEmpty()
        if (parentUserId.isBlank()) {
            actionStatus.update { it.copy(errorMessage = "Pairing info not loaded yet.") }
            return
        }
        val currentStops = uiState.value.stops
        val targetOrder = existingStopId?.let { id ->
            currentStops.firstOrNull { it.id == id }?.orderIndex?.toInt()
        } ?: currentStops.size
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
                orderIndex = targetOrder,
            )
            result.fold(
                onSuccess = { savedId ->
                    val updatedStop = StopDocument(
                        id = savedId,
                        parentUserId = parentUserId,
                        childUserId = currentUserId,
                        name = name.trim().take(80),
                        latitude = latitude,
                        longitude = longitude,
                        radiusMeters = radiusMeters.coerceIn(50.0, 5000.0),
                        orderIndex = targetOrder.toLong(),
                    )
                    val mergedStops = if (existingStopId.isNullOrBlank()) {
                        currentStops.filterNot { it.id == savedId } + updatedStop
                    } else {
                        currentStops.map { if (it.id == savedId) updatedStop else it }
                    }
                    prefsRepository.setCachedStops(mergedStops)
                    JourneyTrackingService.refreshIfRunning(appContext)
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

    fun deleteStop(context: Context, stopId: String) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            actionStatus.update { it.copy(isSaving = true, errorMessage = null, statusMessage = null) }
            journeyRepository.deleteStop(pairCode, stopId).fold(
                onSuccess = {
                    val remaining = uiState.value.stops.filterNot { it.id == stopId }
                    prefsRepository.setCachedStops(remaining)
                    JourneyTrackingService.refreshIfRunning(appContext)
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
        val appContext = context.applicationContext
        viewModelScope.launch {
            actionStatus.update { it.copy(isSaving = true, errorMessage = null, statusMessage = null) }
            journeyRepository.saveSchedule(pairCode, schedule).fold(
                onSuccess = {
                    val prevPrefs = prefsRepository.preferences.first()
                    if (schedule.enabled) {
                        prefsRepository.clearCompletedJourneyId()
                    }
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
                    val hasLoc = LocationHelper.hasForegroundLocationPermission(appContext)
                    val window = JourneyAlarmScheduler.computeCurrentOrNextWindow(schedule)
                    val needsFreshSession = schedule.enabled &&
                        window?.isCurrentlyActive == true &&
                        (prevPrefs.completedJourneyId.isNotBlank() || prevPrefs.triggeredStopIds.isNotEmpty())
                    val completedId = if (schedule.enabled) "" else prevPrefs.completedJourneyId
                    if (needsFreshSession && hasLoc && window != null) {
                        val freshId = "${window.journeyId}_r${System.currentTimeMillis() / 1000L}"
                        androidx.core.content.ContextCompat.startForegroundService(
                            appContext,
                            JourneyTrackingService.startIntent(appContext, freshId, window.endMillis),
                        )
                        JourneyAlarmScheduler.syncAlarmsAndCurrentWindow(
                            context = appContext,
                            schedule = schedule,
                            hasLocationPermission = false, // Service already launched with freshId above
                            completedJourneyId = completedId,
                        )
                    } else {
                        JourneyAlarmScheduler.syncAlarmsAndCurrentWindow(
                            context = appContext,
                            schedule = schedule,
                            hasLocationPermission = hasLoc,
                            completedJourneyId = completedId,
                        )
                    }
                    val msg = when {
                        !schedule.enabled -> "Schedule disabled & tracking stopped."
                        window?.isCurrentlyActive == true && !hasLoc ->
                            "Schedule saved — allow Location permission above to start tracking now."
                        window?.isCurrentlyActive == true && !LocationHelper.isLocationServicesEnabled(appContext) ->
                            "Schedule saved & Tracking ON — turn on device Location (GPS) to detect stops."
                        window?.isCurrentlyActive == true ->
                            "Schedule saved — Tracking is ON now!"
                        window != null ->
                            "Schedule saved — Tracking starts at ${JourneyAlarmScheduler.formatMinutes(schedule.startMinutes)}."
                        else -> "Schedule saved."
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
        val appContext = context.applicationContext
        val pair = uiState.value.pair ?: return
        val schedule = ScheduleConfig(
            enabled = pair.scheduleEnabled,
            daysOfWeek = pair.activeDaysOfWeek,
            startMinutes = (pair.scheduleStartMinutes ?: (17L * 60L)).toInt(),
            endMinutes = (pair.scheduleEndMinutes ?: (20L * 60L)).toInt(),
        )
        viewModelScope.launch {
            val latestCompleted = prefsRepository.preferences.first().completedJourneyId
            JourneyAlarmScheduler.syncAlarmsAndCurrentWindow(
                context = appContext,
                schedule = schedule,
                hasLocationPermission = LocationHelper.hasForegroundLocationPermission(appContext),
                completedJourneyId = latestCompleted,
            )
        }
    }

    fun clearMessages() {
        actionStatus.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    private companion object {
        const val TAG = "ChildSetupVM"
    }
}
