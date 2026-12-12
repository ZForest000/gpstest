package com.example.gpstest.viewmodel

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.gpstest.data.local.ExternalGpsEphemerisProvider
import com.example.gpstest.data.local.SettingsStore
import com.example.gpstest.domain.export.RinexEpoch
import com.example.gpstest.domain.model.DopInfo
import com.example.gpstest.domain.model.DumpsysGnssData
import com.example.gpstest.domain.model.GnssClockData
import com.example.gpstest.domain.model.GnssSatellite
import com.example.gpstest.domain.model.LocationInfo
import com.example.gpstest.domain.model.SignalReading
import com.example.gpstest.domain.repository.GnssRepository
import com.example.gpstest.domain.repository.SatelliteHistoryRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow

/** 组合监控、定位和记录会话。状态从各自唯一的持有者透传给界面。 */
class SatelliteViewModel(
    application: Application,
    repository: GnssRepository,
    historyRepository: SatelliteHistoryRepository? = null,
    settingsStore: SettingsStore? = null,
    externalEphemerisProvider: ExternalGpsEphemerisProvider? = null,
    elapsedRealtime: () -> Long = SystemClock::elapsedRealtime,
    positioningDispatcher: CoroutineDispatcher = Dispatchers.Default,
) : AndroidViewModel(application) {
    private val recording = SatelliteRecordingSession(viewModelScope, historyRepository, settingsStore, elapsedRealtime)
    private val positioning = PositioningSession(externalEphemerisProvider, positioningDispatcher)
    private val monitor = SatelliteMonitor(viewModelScope, repository, recording, positioning, elapsedRealtime)

    val uiState = monitor.uiState
    val signalHistory = monitor.signalHistory
    val dopHistory = monitor.dopHistory
    val ttffState = monitor.ttffState
    val gnssCapabilities = monitor.gnssCapabilities
    val capabilityProbes = monitor.capabilityProbes
    val antennaInfos = monitor.antennaInfos
    val epochTiming = monitor.epochTiming
    val localPositionSolution = positioning.localPositionSolution
    val localPositionDiagnostics = positioning.localPositionDiagnostics
    val externalEphemerisResult = positioning.externalEphemerisResult
    val processedEpochCount = positioning.processedEpochCount
    val historySnapshots = recording.historySnapshots
    val historyError = recording.historyError
    val rinexEpochCount: StateFlow<Int> = recording.rinexEpochCount

    fun onPermissionChanged(granted: Boolean) = monitor.onPermissionChanged(granted)

    /** 显式重试；生命周期回调仅通过 onPermissionChanged 更新授权。 */
    fun startListening() = monitor.restart()

    fun setPermissionDenied() = monitor.onPermissionChanged(false)

    fun resetTtff() = monitor.resetTtff()

    fun getSignalHistoryForSatellite(satellite: GnssSatellite): List<SignalReading> = monitor.readingsFor(satellite)

    fun getRinexEpochs(): List<RinexEpoch> = recording.getRinexEpochs()

    fun clearRinexSession() = recording.clearRinexSession()

    fun saveSnapshotNow() {
        val state = uiState.value as? SatelliteUiState.Success ?: return
        recording.save(state, monitor.completedTtffMs)
    }

    fun deleteSnapshot(timestamp: Long) = recording.deleteSnapshot(timestamp)

    fun clearHistory() = recording.clearHistory()

    fun retryHistory() = recording.retryHistory()
}

/**
 * 卫星列表界面状态。
 * - Loading：初始加载中
 * - PermissionRequired：缺少定位权限
 * - Success：数据正常，包含分组后的卫星列表、位置、时钟、DOP 信息
 * - Error：GNSS 数据流异常中断
 */
sealed interface SatelliteUiState {
    data object Loading : SatelliteUiState

    data object PermissionRequired : SatelliteUiState

    data class Success(
        val usedInFix: List<GnssSatellite>,
        val visibleOnly: List<GnssSatellite>,
        val searching: List<GnssSatellite>,
        val totalCount: Int,
        val location: LocationInfo? = null,
        val clock: GnssClockData? = null,
        val dumpsysData: DumpsysGnssData? = null,
        val dopInfo: DopInfo? = null,
    ) : SatelliteUiState

    data class Error(
        val message: String,
    ) : SatelliteUiState
}

/** 首次定位时间（Time To First Fix）状态：Measuring 测量中 / Completed 已完成。 */
sealed interface TtffState {
    data class Measuring(
        val startTime: Long,
    ) : TtffState

    data class Completed(
        val ttffMs: Long,
    ) : TtffState
}
