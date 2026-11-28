package com.example.ui.child

import android.content.Context
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.model.PairDocument
import com.example.data.model.StopDocument
import com.example.data.model.UserRole
import com.example.data.repository.JourneyRepository
import com.example.data.repository.PairingRepository
import com.example.data.repository.UserPreferences
import com.example.data.repository.UserPreferencesRepository
import com.example.schedule.JourneyAlarmScheduler
import com.example.service.JourneyTrackingService
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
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

    private var observeJob: Job? = null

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
        observeJob?.cancel()
        JourneyAlarmScheduler.cancelAlarms(context.applicationContext)
        JourneyTrackingService.stop(context.applicationContext)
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
        observeJob?.cancel()
        JourneyAlarmScheduler.cancelAlarms(context.applicationContext)
        JourneyTrackingService.stop(context.applicationContext)
        viewModelScope.launch {
            prefsRepository.clearAllRoleAndPairing()
            onSwitched()
        }
    }

    private fun startObservingPair(pairCode: String) {
        observeJob?.cancel()
        observeJob = viewModelScope.launch {
            val pairFlow = pairingRepository.observePair(pairCode)
            val stopsFlow = journeyRepository.observeStops(pairCode, isChild = true)
                .catch { emit(emptyList()) }

            combine(pairFlow, stopsFlow, prefsRepository.preferences) { pair, stops, prefs ->
                Triple(pair, stops, prefs)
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
                .collect { (pair, stops, prefs) ->
                    if (pair != null && pair.childUserId == currentUserId) {
                        prefsRepository.syncPairRouteSnapshot(pair, stops)
                        _uiState.value = ChildPairingUiState.Paired(
                            pair = pair,
                            stops = stops,
                            trackingActive = prefs.trackingActive,
                            activeJourneyId = prefs.activeJourneyId,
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
        super.onCleared()
    }

    private companion object {
        const val TAG = "ChildPairingVM"
    }
}
