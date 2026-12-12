package com.example.gpstest.viewmodel

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.gpstest.R
import com.example.gpstest.domain.model.AGpsInjectionRecord
import com.example.gpstest.domain.model.AGpsSettings
import com.example.gpstest.domain.model.AGpsStatus
import com.example.gpstest.domain.repository.AGpsRepository
import com.example.gpstest.domain.repository.FileValidationResult
import com.example.gpstest.domain.repository.GnssRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class AGpsViewModel(
    application: Application,
    private val repository: AGpsRepository,
    private val gnssRepository: GnssRepository? = null,
    private val nanoTime: () -> Long = System::nanoTime,
) : AndroidViewModel(application) {
    private val _uiState = MutableStateFlow<AGpsUiState>(AGpsUiState.Idle)
    val uiState: StateFlow<AGpsUiState> = _uiState.asStateFlow()
    private val _hasPreciseLocation = MutableStateFlow(false)
    val hasPreciseLocation: StateFlow<Boolean> = _hasPreciseLocation.asStateFlow()
    private val messageChannel = Channel<AGpsMessage>(Channel.BUFFERED)
    val messages = messageChannel.receiveAsFlow()

    val status: StateFlow<AGpsStatus> by lazy {
        combine(repository.status, hasPreciseLocation) { receiverStatus, granted ->
            if (granted) receiverStatus else receiverStatus.withoutReceiverObservation()
        }.stateIn(viewModelScope, SharingStarted.Eagerly, AGpsStatus())
    }

    val settings: StateFlow<AGpsSettings> by lazy {
        repository.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AGpsSettings())
    }

    val injectionHistory: StateFlow<List<AGpsInjectionRecord>> by lazy {
        repository.injectionHistory.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    }

    private val _validationResult = MutableStateFlow<FileValidationResult?>(null)
    val validationResult: StateFlow<FileValidationResult?> = _validationResult.asStateFlow()

    fun downloadAndInject() =
        submitCommand(AGpsUiState.Downloading, R.string.agps_xtra_submitted, R.string.agps_download_fail) {
            repository.downloadAndInject()
        }

    fun injectTime() =
        submitCommand(AGpsUiState.Injecting, R.string.agps_time_submitted, R.string.agps_time_sync_fail) {
            repository.injectTime()
        }

    fun clearApsData() =
        submitCommand(AGpsUiState.Injecting, R.string.agps_clear_submitted, R.string.agps_clear_fail) {
            repository.clearApsData()
        }

    fun importAndInject(uri: Uri) =
        submitCommand(AGpsUiState.Injecting, R.string.agps_import_submitted, R.string.agps_import_fail) {
            repository.importAndInject(uri.toString())
        }

    fun updateSettings(settings: AGpsSettings) {
        viewModelScope.launch {
            reportFailure(R.string.agps_settings_update_failed) { repository.updateSettings(settings) }
        }
    }

    fun refreshStatus() {
        viewModelScope.launch { repository.refreshStatus() }
    }

    private var observationJob: Job? = null

    fun onLocationPermissionChanged(granted: Boolean) {
        if (_hasPreciseLocation.value == granted) return
        _hasPreciseLocation.value = granted
        if (!granted) {
            stopObservingReceiver()
            viewModelScope.launch { repository.clearReceiverObservation() }
        }
    }

    fun observeReceiverData() {
        if (!hasPreciseLocation.value) return
        if (observationJob?.isActive == true) return
        observationJob =
            runOperation(AGpsUiState.Observing, R.string.agps_receiver_no_observation) {
                repository.refreshStatus()
                if (!hasPreciseLocation.value) return@runOperation
                val startedAt = nanoTime()
                val gnss = gnssRepository
                val sample =
                    withTimeoutOrNull(5_000L) {
                        gnss?.getGnssData()?.firstOrNull { data ->
                            data.satellites.isNotEmpty() && data.satellites.all { it.timeNanos - startedAt > 0L }
                        }
                    }
                if (!hasPreciseLocation.value) return@runOperation
                val observed =
                    sample != null &&
                        repository.observeReceiverData(
                            sample.satellites,
                            sample.satellites.minOf { it.timeNanos },
                        )
                showMessage(
                    if (observed) R.string.agps_receiver_observed else R.string.agps_receiver_no_observation,
                    isError = !observed,
                )
            }
    }

    fun stopObservingReceiver() {
        observationJob?.cancel()
    }

    fun validateFile(uri: Uri) = validate(AGpsUiState.Injecting, R.string.agps_file_validate_success) { repository.validateFile(uri.toString()) }

    fun validateCurrentSource() = validate(AGpsUiState.Downloading, R.string.agps_source_validate_success) { repository.validateCurrentSource() }

    fun clearValidationResult() {
        _validationResult.value = null
    }

    fun clearInjectionHistory() {
        viewModelScope.launch {
            reportFailure(R.string.agps_history_clear_failed) { repository.clearInjectionHistory() }
        }
    }

    private fun submitCommand(
        state: AGpsUiState,
        submittedText: Int,
        failureText: Int,
        command: suspend () -> Result<Unit>,
    ) = runOperation(state, failureText) {
        command().getOrThrow()
        showMessage(submittedText)
    }

    private fun validate(
        state: AGpsUiState,
        successText: Int,
        operation: suspend () -> FileValidationResult,
    ) = runOperation(state, R.string.agps_validation_fail) {
        val result = operation()
        _validationResult.value = result
        showMessage(
            if (result.isValid) successText else R.string.agps_validation_fail,
            isError = !result.isValid,
            detail = result.errorMessage,
        )
    }

    private fun runOperation(
        state: AGpsUiState,
        failureText: Int,
        operation: suspend () -> Unit,
    ): Job =
        viewModelScope.launch {
            if (!_uiState.compareAndSet(AGpsUiState.Idle, state)) return@launch
            try {
                reportFailure(failureText, operation)
            } finally {
                _uiState.value = AGpsUiState.Idle
            }
        }

    private suspend fun reportFailure(
        failureText: Int,
        operation: suspend () -> Unit,
    ) {
        try {
            operation()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            showMessage(failureText, isError = true, detail = failure.message)
        }
    }

    private fun showMessage(
        resource: Int,
        isError: Boolean = false,
        detail: String? = null,
    ) {
        messageChannel.trySend(AGpsMessage(detail ?: getApplication<Application>().getString(resource), isError))
    }
}

sealed interface AGpsUiState {
    data object Idle : AGpsUiState

    data object Downloading : AGpsUiState

    data object Injecting : AGpsUiState

    data object Observing : AGpsUiState
}

data class AGpsMessage(
    val text: String,
    val isError: Boolean,
)
