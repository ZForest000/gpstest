package com.example.gpstest.viewmodel

import android.app.Application
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.gpstest.data.local.ExternalGpsEphemerisProvider
import com.example.gpstest.data.local.ExternalGpsEphemerisResult
import com.example.gpstest.data.local.RinexSessionRecorder
import com.example.gpstest.data.local.SettingsStore
import com.example.gpstest.data.source.DumpsysGnssData
import com.example.gpstest.domain.ephemeris.GpsLnavEphemerisStore
import com.example.gpstest.domain.ephemeris.GpsObservationBuildResult
import com.example.gpstest.domain.ephemeris.GpsPositionObservationBuilder
import com.example.gpstest.domain.export.RinexEpoch
import com.example.gpstest.domain.model.AntennaInfo
import com.example.gpstest.domain.model.AppSettings
import com.example.gpstest.domain.model.CapabilityEvidence
import com.example.gpstest.domain.model.CapabilityProbeRow
import com.example.gpstest.domain.model.DopInfo
import com.example.gpstest.domain.model.GnssCapabilitiesInfo
import com.example.gpstest.domain.model.GnssClockData
import com.example.gpstest.domain.model.GnssSatellite
import com.example.gpstest.domain.model.LocationInfo
import com.example.gpstest.domain.model.PositionSolution
import com.example.gpstest.domain.model.ProbeOutcome
import com.example.gpstest.domain.model.SatelliteGroup
import com.example.gpstest.domain.model.SatelliteHistorySnapshot
import com.example.gpstest.domain.repository.GnssRepository
import com.example.gpstest.domain.repository.SatelliteHistoryRepository
import com.example.gpstest.domain.util.CapabilityProbeEvaluator
import com.example.gpstest.domain.util.DopCalculator
import com.example.gpstest.domain.util.PositionSolver
import com.example.gpstest.domain.util.anyMeasurementEvidence
import com.example.gpstest.ui.components.SignalReading
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 卫星监控 ViewModel。管理 GNSS 数据收集、信号历史、TTFF 跟踪和快照自动保存。
 *
 * 数据流：GNSS 数据流 → 分组过滤 → UI State + DOP 计算 + 信号历史 + 快照存储。
 * 信号历史：每颗卫星维护一个 60 秒环形缓冲区（[maxSignalHistorySize]），用于信号图表。
 * 快照：按 [AppSettings] 配置的间隔自动保存卫星状态到 DataStore。
 */
class SatelliteViewModel(
    application: Application,
    private val repository: GnssRepository,
    private val historyRepository: SatelliteHistoryRepository? = null,
    private val settingsStore: SettingsStore? = null,
    private val externalEphemerisProvider: ExternalGpsEphemerisProvider? = null,
    private val elapsedRealtime: () -> Long = SystemClock::elapsedRealtime,
) : AndroidViewModel(application) {
    private val _uiState = MutableStateFlow<SatelliteUiState>(SatelliteUiState.Loading)
    val uiState: StateFlow<SatelliteUiState> = _uiState.asStateFlow()

    private val _historySnapshots = MutableStateFlow<List<SatelliteHistorySnapshot>>(emptyList())
    val historySnapshots: StateFlow<List<SatelliteHistorySnapshot>> = _historySnapshots.asStateFlow()

    private val _signalHistory = MutableStateFlow<Map<String, MutableList<SignalReading>>>(emptyMap())
    val signalHistory: StateFlow<Map<String, List<SignalReading>>> = _signalHistory.asStateFlow()

    private val _dopHistory = MutableStateFlow<List<DopInfo>>(emptyList())

    /** 最近 60 次有效 DOP 解算结果，供实时趋势图使用。 */
    val dopHistory: StateFlow<List<DopInfo>> = _dopHistory.asStateFlow()

    private val _ttffState = MutableStateFlow<TtffState>(TtffState.Measuring(System.currentTimeMillis()))
    val ttffState: StateFlow<TtffState> = _ttffState.asStateFlow()

    private val _gnssCapabilities = MutableStateFlow<GnssCapabilitiesInfo?>(null)
    val gnssCapabilities: StateFlow<GnssCapabilitiesInfo?> = _gnssCapabilities.asStateFlow()

    private val _capabilityProbes = MutableStateFlow<List<CapabilityProbeRow>>(emptyList())
    val capabilityProbes: StateFlow<List<CapabilityProbeRow>> = _capabilityProbes.asStateFlow()

    private var probeListeningStarted = false
    private var probeStartElapsedRealtimeMs = 0L
    private var measurementsSeen = false
    private var navigationMessagesSeen = false
    private var antennaInfoSeen = false
    private var probeTickerJob: Job? = null

    private val _antennaInfos = MutableStateFlow<List<AntennaInfo>>(emptyList())
    val antennaInfos: StateFlow<List<AntennaInfo>> = _antennaInfos.asStateFlow()

    private val _localPositionSolution = MutableStateFlow<PositionSolution?>(null)
    val localPositionSolution: StateFlow<PositionSolution?> = _localPositionSolution.asStateFlow()

    private val _localPositionDiagnostics = MutableStateFlow<GpsObservationBuildResult?>(null)
    val localPositionDiagnostics: StateFlow<GpsObservationBuildResult?> = _localPositionDiagnostics.asStateFlow()

    private val _externalEphemerisResult = MutableStateFlow<ExternalGpsEphemerisResult?>(null)
    val externalEphemerisResult: StateFlow<ExternalGpsEphemerisResult?> = _externalEphemerisResult.asStateFlow()

    private var lastSnapshotTime = 0L
    private var autoSaveEnabled = true
    private var snapshotIntervalMs = AppSettings.DEFAULT_SNAPSHOT_INTERVAL_MS
    private var collectionJob: Job? = null
    private var antennaJob: Job? = null
    private var navigationJob: Job? = null
    private var externalEphemerisJob: Job? = null
    private val rinexRecorder = RinexSessionRecorder()
    private val ephemerisStore = GpsLnavEphemerisStore()
    private val ephemerides = mutableMapOf<Int, com.example.gpstest.domain.ephemeris.GpsBroadcastEphemeris>()

    private val maxSignalHistorySize = 60 // 每颗卫星保留 60 秒历史数据
    private val maxDopHistorySize = 60
    private val externalEphemerisRefreshIntervalMs = 6 * 60 * 60 * 1000L

    private companion object {
        const val PROBE_TICK_INTERVAL_MS = 1_000L
        const val PROBE_TICK_LIMIT = 31
    }

    init {
        loadHistory()
        loadCapabilities()
        observeSettings()
    }

    private fun observeSettings() {
        val store = settingsStore ?: return
        viewModelScope.launch {
            store.settings.collect { settings ->
                autoSaveEnabled = settings.autoSaveEnabled
                snapshotIntervalMs = settings.snapshotIntervalMs
            }
        }
    }

    // GNSS 能力查询不依赖定位权限，在 init 中执行，权限拒绝时也能展示
    private fun loadCapabilities() {
        viewModelScope.launch {
            try {
                _gnssCapabilities.value = repository.getGnssCapabilities()
            } catch (e: Exception) {
                _gnssCapabilities.value = null
            }
            recomputeCapabilityProbes()
        }
    }

    // --- 能力实测证据（声明 vs 实测对照）---

    private fun resetCapabilityProbeSession() {
        probeListeningStarted = true
        probeStartElapsedRealtimeMs = elapsedRealtime()
        measurementsSeen = false
        navigationMessagesSeen = false
        antennaInfoSeen = false
        recomputeCapabilityProbes()
        startProbeTicker()
    }

    private fun recomputeCapabilityProbes() {
        val elapsed =
            if (probeListeningStarted) {
                (elapsedRealtime() - probeStartElapsedRealtimeMs).coerceAtLeast(0L)
            } else {
                0L
            }
        _capabilityProbes.value =
            CapabilityProbeEvaluator.evaluate(
                capabilities = _gnssCapabilities.value,
                evidence =
                    CapabilityEvidence(
                        listeningStarted = probeListeningStarted,
                        elapsedMs = elapsed,
                        measurementsSeen = measurementsSeen,
                        navigationMessagesSeen = navigationMessagesSeen,
                        antennaInfoSeen = antennaInfoSeen,
                    ),
            )
    }

    // 有界 ticker：最多 31 拍（30 秒 + 1 次结算），保证测试的 advanceUntilIdle 必然终止；
    // 生产环境中所有行离开 OBSERVING 时提前退出。
    private fun startProbeTicker() {
        probeTickerJob?.cancel()
        probeTickerJob =
            viewModelScope.launch {
                var ticks = 0
                while (isActive && probeListeningStarted && ticks < PROBE_TICK_LIMIT) {
                    recomputeCapabilityProbes()
                    if (_capabilityProbes.value.none { it.observed == ProbeOutcome.OBSERVING }) break
                    delay(PROBE_TICK_INTERVAL_MS)
                    ticks++
                }
                recomputeCapabilityProbes()
            }
    }

    fun startListening() {
        collectionJob?.cancel()
        antennaJob?.cancel()
        navigationJob?.cancel()
        externalEphemerisJob?.cancel()
        _antennaInfos.value = emptyList()
        _localPositionSolution.value = null
        _localPositionDiagnostics.value = null
        ephemerisStore.clear()
        ephemerides.clear()
        resetCapabilityProbeSession()

        externalEphemerisProvider?.let { provider ->
            externalEphemerisJob =
                viewModelScope.launch {
                    while (isActive) {
                        val result = withContext(Dispatchers.IO) { provider.load() }
                        if (result.ephemerides.isNotEmpty()) {
                            ephemerides.putAll(result.ephemerides.associateBy { ephemeris -> ephemeris.svid })
                        }
                        _externalEphemerisResult.value = result

                        delay(externalEphemerisRefreshIntervalMs)
                    }
                }
        }

        navigationJob =
            viewModelScope.launch {
                try {
                    repository.getNavigationMessages().collect { frame ->
                        if (!navigationMessagesSeen) {
                            navigationMessagesSeen = true
                            recomputeCapabilityProbes()
                        }
                        ephemerisStore.add(frame)?.let { ephemeris -> ephemerides[ephemeris.svid] = ephemeris }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // 导航电文不受支持时保留无本地解状态，主 GNSS 流继续运行。
                }
            }

        antennaJob =
            viewModelScope.launch {
                try {
                    repository.getAntennaInfos().collect { list ->
                        _antennaInfos.value = list
                        if (!antennaInfoSeen && list.isNotEmpty()) {
                            antennaInfoSeen = true
                            recomputeCapabilityProbes()
                        }
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    _antennaInfos.value = emptyList()
                }
            }

        collectionJob =
            viewModelScope.launch {
                try {
                    repository.getGnssData().collect { gnssData ->
                        val satellites = gnssData.satellites
                        if (!measurementsSeen && satellites.anyMeasurementEvidence()) {
                            measurementsSeen = true
                            recomputeCapabilityProbes()
                        }
                        val grouped = satellites.groupBy { it.group }
                        val usedInFixList = grouped[SatelliteGroup.USED_IN_FIX].orEmpty()
                        val dopInfo = DopCalculator.calculate(usedInFixList)
                        _uiState.value =
                            SatelliteUiState.Success(
                                usedInFix = usedInFixList,
                                visibleOnly = grouped[SatelliteGroup.VISIBLE_ONLY].orEmpty(),
                                searching = grouped[SatelliteGroup.SEARCHING].orEmpty(),
                                totalCount = satellites.size,
                                location = gnssData.location,
                                clock = gnssData.clock,
                                dumpsysData = gnssData.dumpsysData,
                                dopInfo = dopInfo,
                            )

                        updateTtffState(gnssData.location)
                        updateSignalHistory(satellites)
                        updateDopHistory(dopInfo)
                        rinexRecorder.record(gnssData)
                        val observationResult =
                            GpsPositionObservationBuilder.analyze(
                                clock = gnssData.clock,
                                satellites = satellites,
                                ephemerides = ephemerides,
                            )
                        _localPositionDiagnostics.value = observationResult
                        _localPositionSolution.value = PositionSolver.solve(observationResult.observations)
                        maybeSaveSnapshot(
                            satellites = satellites,
                            location = gnssData.location,
                            dopInfo = dopInfo,
                        )
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    _uiState.value = SatelliteUiState.Error(e.message ?: "Unknown error")
                }
            }
    }

    // TTFF（Time To First Fix）：从 startListening 到首次有效位置的时间差
    private fun updateTtffState(location: LocationInfo?) {
        val currentState = _ttffState.value
        if (location != null && currentState is TtffState.Measuring) {
            val ttffMs = System.currentTimeMillis() - currentState.startTime
            _ttffState.value = TtffState.Completed(ttffMs)
        }
    }

    fun resetTtff() {
        _ttffState.value = TtffState.Measuring(System.currentTimeMillis())
    }

    // 按"星座名称_SVID"为键，为每颗卫星维护信号历史环形缓冲区
    // 超过 maxSignalHistorySize 的旧数据从头部移除
    private fun updateSignalHistory(satellites: List<GnssSatellite>) {
        val now = System.currentTimeMillis()
        val currentHistory = _signalHistory.value.toMutableMap()

        satellites.forEach { satellite ->
            val key = "${satellite.constellation.name}_${satellite.svid}"
            val readings = currentHistory.getOrPut(key) { mutableListOf() }

            readings.add(SignalReading(timestamp = now, cn0DbHz = satellite.cn0DbHz))

            while (readings.size > maxSignalHistorySize) {
                readings.removeAt(0)
            }
        }

        _signalHistory.value = currentHistory
    }

    fun getSignalHistoryForSatellite(satellite: GnssSatellite): List<SignalReading> {
        val key = "${satellite.constellation.name}_${satellite.svid}"
        return _signalHistory.value[key] ?: emptyList()
    }

    fun getRinexEpochs(): List<RinexEpoch> = rinexRecorder.epochs

    fun clearRinexSession() = rinexRecorder.clear()

    private fun updateDopHistory(dopInfo: DopInfo?) {
        if (dopInfo == null) return
        _dopHistory.value = (_dopHistory.value + dopInfo).takeLast(maxDopHistorySize)
    }

    // 自动保存开启且距离上次快照超过 snapshotIntervalMs 时异步保存
    private fun maybeSaveSnapshot(
        satellites: List<GnssSatellite>,
        location: LocationInfo?,
        dopInfo: DopInfo?,
    ) {
        if (!autoSaveEnabled) return
        val now = System.currentTimeMillis()
        if (now - lastSnapshotTime >= snapshotIntervalMs) {
            lastSnapshotTime = now
            viewModelScope.launch {
                historyRepository?.saveSnapshot(
                    satellites = satellites,
                    location = location,
                    dopInfo = dopInfo,
                    ttffMs = completedTtffMs(),
                )
            }
        }
    }

    fun saveSnapshotNow() {
        val state = _uiState.value
        if (state is SatelliteUiState.Success) {
            val allSatellites = state.usedInFix + state.visibleOnly + state.searching
            viewModelScope.launch {
                historyRepository?.saveSnapshot(
                    satellites = allSatellites,
                    location = state.location,
                    dopInfo = state.dopInfo,
                    ttffMs = completedTtffMs(),
                )
                loadHistory()
            }
        }
    }

    private fun completedTtffMs(): Long? =
        when (val ttff = _ttffState.value) {
            is TtffState.Completed -> ttff.ttffMs
            is TtffState.Measuring -> null
        }

    private fun loadHistory() {
        viewModelScope.launch {
            historyRepository?.historySnapshots?.collect { snapshots ->
                _historySnapshots.value = snapshots
            }
        }
    }

    fun deleteSnapshot(timestamp: Long) {
        viewModelScope.launch {
            historyRepository?.deleteSnapshot(timestamp)
        }
    }

    fun clearHistory() {
        viewModelScope.launch {
            historyRepository?.clearHistory()
            _historySnapshots.value = emptyList()
        }
    }

    fun setPermissionDenied() {
        _uiState.value = SatelliteUiState.PermissionRequired
    }

    // 取消收集 Job 防止 ViewModel 销毁后仍在发射值
    override fun onCleared() {
        collectionJob?.cancel()
        antennaJob?.cancel()
        navigationJob?.cancel()
        externalEphemerisJob?.cancel()
        probeTickerJob?.cancel()
        probeListeningStarted = false
        _antennaInfos.value = emptyList()
        super.onCleared()
    }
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
