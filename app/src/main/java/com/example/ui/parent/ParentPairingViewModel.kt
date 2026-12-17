package com.example.ui.parent

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.model.PairDocument
import com.example.data.model.StopDocument
import com.example.data.model.UserRole
import com.example.data.repository.JourneyRepository
import com.example.data.repository.PairingRepository
import com.example.data.repository.UserPreferencesRepository
import com.example.service.IncomingCallController
import com.example.service.ParentListenerService
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

sealed interface ParentPairingUiState {
    data object Generating : ParentPairingUiState
    data class WaitingForChild(val pairCode: String) : ParentPairingUiState
    data class Paired(
        val pair: PairDocument,
        val stops: List<StopDocument> = emptyList(),
        val crossedStopIds: Set<String> = emptySet(),
        val isListeningActive: Boolean,
        val isListeningEnabled: Boolean,
    ) : ParentPairingUiState

    data class Error(val message: String) : ParentPairingUiState
}

class ParentPairingViewModel(
    private val pairingRepository: PairingRepository,
    private val journeyRepository: JourneyRepository,
    private val prefsRepository: UserPreferencesRepository,
    private val currentUserId: String,
) : ViewModel() {

    private val _uiState = MutableStateFlow<ParentPairingUiState>(ParentPairingUiState.Generating)
    val uiState: StateFlow<ParentPairingUiState> = _uiState.asStateFlow()

    private var observeJob: Job? = null
    private var activeCode: String? = null

    init {
        initializePairing()
    }

    fun initializePairing() {
        observeJob?.cancel()
        viewModelScope.launch {
            _uiState.value = ParentPairingUiState.Generating
            val savedCode = prefsRepository.preferences.first().activePairCode
            if (!savedCode.isNullOrBlank() && PairingRepository.PAIR_CODE_REGEX.matches(savedCode)) {
                startObservingCode(savedCode, fallbackCreateIfMissing = true)
                return@launch
            }

            val existingResult = pairingRepository.findExistingPairForUser(UserRole.PARENT)
            val existingPair = existingResult.getOrNull()
            if (existingPair != null && existingPair.id.isNotBlank()) {
                prefsRepository.setActivePairCode(existingPair.id, existingPair.childName)
                startObservingCode(existingPair.id, fallbackCreateIfMissing = true)
                return@launch
            }

            createFreshPairing()
        }
    }

    fun regenerateCode(context: Context) {
        val previousCode = activeCode
        observeJob?.cancel()
        ParentListenerService.stop(context)
        IncomingCallController.resetSessionHistory()
        viewModelScope.launch {
            _uiState.value = ParentPairingUiState.Generating
            prefsRepository.setParentListeningActive(false)
            if (!previousCode.isNullOrBlank()) {
                pairingRepository.deletePair(previousCode)
            }
            prefsRepository.setActivePairCode(null, "")
            createFreshPairing()
        }
    }

    fun switchRole(context: Context, onSwitched: () -> Unit) {
        observeJob?.cancel()
        ParentListenerService.stop(context)
        IncomingCallController.resetSessionHistory()
        viewModelScope.launch {
            prefsRepository.clearAllRoleAndPairing()
            onSwitched()
        }
    }

    fun ensureListenerSynced(context: Context, pairCode: String) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            val prefs = prefsRepository.preferences.first()
            if (prefs.parentListeningEnabled) {
                com.example.receiver.ParentWatchdogReceiver.scheduleNext(appContext)
                com.example.schedule.ReachCallWatchdogJobService.ensureScheduled(appContext)
                runCatching { ParentListenerService.start(appContext, pairCode) }
            }
        }
    }

    fun toggleListening(context: Context, pairCode: String, enable: Boolean) {
        val appContext = context.applicationContext
        viewModelScope.launch {
            prefsRepository.setParentListeningEnabled(enable)
            if (enable) {
                com.example.receiver.ParentWatchdogReceiver.scheduleNext(appContext)
                com.example.schedule.ReachCallWatchdogJobService.ensureScheduled(appContext)
                runCatching { ParentListenerService.start(appContext, pairCode) }
            } else {
                prefsRepository.setParentListeningActive(false)
                com.example.receiver.ParentWatchdogReceiver.cancel(appContext)
                ParentListenerService.stop(appContext)
            }
        }
    }

    private suspend fun createFreshPairing() {
        val result = pairingRepository.generateAndCreatePair()
        result.fold(
            onSuccess = { code ->
                prefsRepository.setActivePairCode(code, "")
                startObservingCode(code, fallbackCreateIfMissing = false)
            },
            onFailure = { error ->
                _uiState.value = ParentPairingUiState.Error(
                    error.message ?: "Unable to create pairing code. Check your internet connection."
                )
            }
        )
    }

    private fun startObservingCode(pairCode: String, fallbackCreateIfMissing: Boolean) {
        activeCode = pairCode
        observeJob?.cancel()
        observeJob = viewModelScope.launch {
            val stopsFlow = journeyRepository.observeStops(pairCode, isChild = false)
                .catch { emit(emptyList()) }
            val eventsFlow = journeyRepository.observeParentEventsForMap(pairCode)
                .catch { emit(emptyList()) }

            combine(
                pairingRepository.observePair(pairCode),
                stopsFlow,
                eventsFlow,
                prefsRepository.preferences,
            ) { pair, stops, events, prefs ->
                val latestJourneyId = events.firstOrNull()?.journeyId.orEmpty()
                val crossedIds = if (latestJourneyId.isNotBlank()) {
                    events.filter { it.journeyId == latestJourneyId }.map { it.stopId }.toSet()
                } else {
                    emptySet()
                }
                ParentPairTuple(pair, stops, crossedIds, prefs)
            }
                .catch { error ->
                    val firestoreError = generateSequence(error) { it.cause }
                        .filterIsInstance<FirebaseFirestoreException>()
                        .firstOrNull()
                    if (firestoreError == null && error is CancellationException) throw error
                    val rootError = firestoreError ?: error
                    Log.w(TAG, "Failed observing pair $pairCode for $currentUserId", rootError)
                    _uiState.value = ParentPairingUiState.Error(
                        rootError.message ?: "Failed to sync pairing status."
                    )
                }
                .collect { (pair, stops, crossedIds, prefs) ->
                    if (pair == null) {
                        if (fallbackCreateIfMissing) {
                            prefsRepository.setActivePairCode(null, "")
                            createFreshPairing()
                        } else {
                            _uiState.value = ParentPairingUiState.WaitingForChild(pairCode)
                        }
                    } else if (pair.parentUserId != currentUserId) {
                        prefsRepository.setActivePairCode(null, "")
                        createFreshPairing()
                    } else if (pair.hasChildPaired) {
                        _uiState.value = ParentPairingUiState.Paired(
                            pair = pair,
                            stops = stops,
                            crossedStopIds = crossedIds,
                            isListeningActive = prefs.parentListeningActive,
                            isListeningEnabled = prefs.parentListeningEnabled,
                        )
                    } else {
                        _uiState.value = ParentPairingUiState.WaitingForChild(pair.id.ifBlank { pairCode })
                    }
                }
        }
    }

    private data class ParentPairTuple(
        val pair: PairDocument?,
        val stops: List<StopDocument>,
        val crossedStopIds: Set<String>,
        val prefs: com.example.data.repository.UserPreferences,
    )

    override fun onCleared() {
        observeJob?.cancel()
        super.onCleared()
    }

    private companion object {
        const val TAG = "ParentPairingVM"
    }
}
