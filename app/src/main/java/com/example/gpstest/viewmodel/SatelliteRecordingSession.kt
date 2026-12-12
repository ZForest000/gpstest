package com.example.gpstest.viewmodel

import com.example.gpstest.data.local.RinexSessionRecorder
import com.example.gpstest.data.local.SettingsStore
import com.example.gpstest.domain.export.RinexEpoch
import com.example.gpstest.domain.model.AppSettings
import com.example.gpstest.domain.model.GnssMeasurementEpoch
import com.example.gpstest.domain.model.SatelliteHistorySnapshot
import com.example.gpstest.domain.repository.SatelliteHistoryRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import timber.log.Timber

/** Owns history subscription, monotonic autosave scheduling, and in-memory RINEX capture. */
internal class SatelliteRecordingSession(
    private val scope: CoroutineScope,
    private val historyRepository: SatelliteHistoryRepository?,
    settingsStore: SettingsStore?,
    private val elapsedRealtime: () -> Long,
) {
    private val writeMutex = Mutex()
    private val recorder = RinexSessionRecorder()
    private val _historySnapshots = MutableStateFlow<List<SatelliteHistorySnapshot>>(emptyList())
    val historySnapshots: StateFlow<List<SatelliteHistorySnapshot>> = _historySnapshots.asStateFlow()
    val rinexEpochCount: StateFlow<Int> = recorder.epochCount
    private val _historyError = MutableStateFlow(false)
    val historyError: StateFlow<Boolean> = _historyError.asStateFlow()

    private val historyReload = MutableStateFlow(0L)
    private var readFailed = false
    private var writeFailed = false
    private var writeErrorRevision = 0L
    private var retryPending = false

    private var settings: AppSettings? = if (settingsStore == null) AppSettings() else null
    private var lastAutoSavedAt: Long? = null

    init {
        if (settingsStore != null) {
            scope.launch {
                settingsStore.settings
                    .catch { Timber.w(it, "Could not observe history settings") }
                    .collect { settings = it }
            }
        }
        if (historyRepository != null) {
            scope.launch {
                // Restart only after an explicit retry. collectLatest cancels the former observer first.
                historyReload.collectLatest { revision ->
                    val writeErrorAtStart = writeErrorRevision
                    var firstEmission = true
                    try {
                        historyRepository.historySnapshots.collect { snapshots ->
                            _historySnapshots.value = snapshots.toList()
                            if (firstEmission) {
                                firstEmission = false
                                readFailed = false
                                if (revision > 0L && writeErrorAtStart == writeErrorRevision) writeFailed = false
                                retryPending = false
                                publishHistoryError()
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Timber.w(e, "Could not observe satellite history")
                        readFailed = true
                        retryPending = false
                        publishHistoryError()
                    }
                }
            }
        }
    }

    fun getRinexEpochs(): List<RinexEpoch> = recorder.epochs

    fun clearRinexSession() = recorder.clear()

    fun recordEpoch(epoch: GnssMeasurementEpoch) = recorder.record(epoch.data, epoch.timestampUtc, epoch.usedArrivalTime, epoch.clockReset)

    fun reset() {
        lastAutoSavedAt = null
    }

    fun maybeSave(
        state: SatelliteUiState.Success,
        ttffMs: Long?,
    ) {
        val current = settings ?: return
        if (!current.autoSaveEnabled || historyRepository == null) return
        val now = elapsedRealtime()
        val last = lastAutoSavedAt
        if (last != null && now >= last && now - last < current.snapshotIntervalMs) return

        lastAutoSavedAt = now
        save(state, ttffMs)
    }

    fun save(
        state: SatelliteUiState.Success,
        ttffMs: Long?,
    ) {
        val capture = state.usedInFix + state.visibleOnly + state.searching
        writeHistory { saveSnapshot(capture, state.location, state.dopInfo, ttffMs) }
    }

    fun deleteSnapshot(timestamp: Long) {
        writeHistory { this.deleteSnapshot(timestamp) }
    }

    fun clearHistory() {
        writeHistory {
            this.clearHistory()
            _historySnapshots.value = emptyList()
        }
    }

    /** Reload current durable history without replaying a mutation whose commit may be ambiguous. */
    fun retryHistory() {
        if (!_historyError.value || retryPending) return
        retryPending = true
        historyReload.value++
    }

    private fun publishHistoryError() {
        _historyError.value = readFailed || writeFailed
    }

    private fun writeHistory(write: suspend SatelliteHistoryRepository.() -> Unit) {
        val repository = historyRepository ?: return
        scope.launch {
            try {
                writeMutex.withLock { repository.write() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "Could not write satellite history")
                writeFailed = true
                writeErrorRevision++
                publishHistoryError()
            }
        }
    }
}
