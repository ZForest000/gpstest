package com.example.gpstest.viewmodel

import com.example.gpstest.domain.model.AntennaInfo
import com.example.gpstest.domain.model.DopInfo
import com.example.gpstest.domain.model.GnssData
import com.example.gpstest.domain.model.GnssMeasurementEpoch
import com.example.gpstest.domain.model.GnssSatellite
import com.example.gpstest.domain.model.LocationInfo
import com.example.gpstest.domain.model.SatelliteGroup
import com.example.gpstest.domain.model.SignalReading
import com.example.gpstest.domain.model.onePerSatellite
import com.example.gpstest.domain.model.signalKey
import com.example.gpstest.domain.repository.GnssRepository
import com.example.gpstest.domain.util.DopCalculator
import com.example.gpstest.domain.util.anyMeasurementEvidence
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.Collections

data class EpochTiming(
    val arrivalFallbacks: Long = 0,
    val clockResets: Long = 0,
)

/** 采集的唯一启停入口。所有活跃任务均为同一个会话作业的子任务。 */
internal class SatelliteMonitor(
    private val scope: CoroutineScope,
    private val repository: GnssRepository,
    private val recording: SatelliteRecordingSession,
    private val positioning: PositioningSession,
    private val elapsedRealtime: () -> Long,
) {
    private var session: Job? = null
    private val probes = CapabilityMonitor(scope, repository, elapsedRealtime)
    private val trends = SignalTrends()
    private var lastFixTimestamp: Long? = null
    private var lastFixElapsedNanos: Long? = null
    private val _uiState = MutableStateFlow<SatelliteUiState>(SatelliteUiState.Loading)
    private val _ttffState = MutableStateFlow<TtffState>(TtffState.Measuring(elapsedRealtime()))
    private val _antennaInfos = MutableStateFlow<List<AntennaInfo>>(emptyList())
    private val _epochTiming = MutableStateFlow(EpochTiming())

    val uiState = _uiState.asStateFlow()
    val ttffState = _ttffState.asStateFlow()
    val antennaInfos = _antennaInfos.asStateFlow()
    val epochTiming = _epochTiming.asStateFlow()
    val gnssCapabilities = probes.gnssCapabilities
    val capabilityProbes = probes.capabilityProbes
    val signalHistory = trends.signalHistory
    val dopHistory = trends.dopHistory
    val completedTtffMs: Long? get() = (_ttffState.value as? TtffState.Completed)?.ttffMs

    init {
        probes.loadCapabilities()
    }

    fun onPermissionChanged(granted: Boolean) {
        if (!granted) {
            session?.cancel()
            session = null
            probes.stop()
            positioning.reset()
            _antennaInfos.value = emptyList()
            _uiState.value = SatelliteUiState.PermissionRequired
        } else if (session?.isActive != true) {
            restart()
        }
    }

    fun restart() {
        session?.cancel()
        _uiState.value = SatelliteUiState.Loading
        _antennaInfos.value = emptyList()
        _epochTiming.value = EpochTiming()
        resetTtff()
        trends.reset()
        recording.reset()
        positioning.reset()
        probes.reset()
        session =
            scope.launch {
                try {
                    coroutineScope {
                        // 先订阅无重放的原始流，绝不能从采样快照反推历元。
                        launch { repository.getMeasurementEpochs().collect(::onEpoch) }
                        launch { repository.getGnssData().collect(::onSnapshot) }
                        launch { positioning.refreshExternalEphemerides() }
                        launch { probes.tick() }
                        launch { observeNavigation() }
                        launch { observeAntennas() }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: SecurityException) {
                    onPermissionChanged(false)
                } catch (e: Exception) {
                    probes.stop()
                    _uiState.value = SatelliteUiState.Error(e.message ?: "GNSS")
                }
            }
    }

    fun resetTtff() {
        _ttffState.value = TtffState.Measuring(elapsedRealtime())
    }

    fun readingsFor(satellite: GnssSatellite) = trends.readingsFor(satellite)

    private suspend fun onEpoch(epoch: GnssMeasurementEpoch) {
        if (epoch.data.satellites.isNotEmpty()) probes.measurement()
        if (epoch.clockReset || epoch.usedArrivalTime) {
            val timing = _epochTiming.value
            _epochTiming.value =
                EpochTiming(
                    arrivalFallbacks = timing.arrivalFallbacks + if (epoch.usedArrivalTime) 1 else 0,
                    clockResets = timing.clockResets + if (epoch.clockReset) 1 else 0,
                )
        }
        recording.recordEpoch(epoch)
        positioning.onEpoch(epoch.data)
    }

    private fun onSnapshot(data: GnssData) {
        val satellites = data.satellites
        if (satellites.anyMeasurementEvidence()) probes.measurement()
        val groups = satellites.groupBy { it.group }
        val unique = satellites.onePerSatellite()
        val state =
            SatelliteUiState.Success(
                usedInFix = groups[SatelliteGroup.USED_IN_FIX].orEmpty(),
                visibleOnly = groups[SatelliteGroup.VISIBLE_ONLY].orEmpty(),
                searching = groups[SatelliteGroup.SEARCHING].orEmpty(),
                totalCount = unique.size,
                location = data.location,
                clock = data.clock,
                dumpsysData = data.dumpsysData,
                dopInfo = DopCalculator.calculate(unique.filter { it.usedInFix }),
            )
        data.location?.let(::observeFix)
        trends.append(satellites, state.dopInfo, elapsedRealtime())
        _uiState.value = state
        recording.maybeSave(state, completedTtffMs)
    }

    private fun observeFix(location: LocationInfo) {
        val fixTime = location.elapsedRealtimeNanos
        val newFix = if (fixTime != null) fixTime != lastFixElapsedNanos else location.timestamp != lastFixTimestamp
        lastFixTimestamp = location.timestamp
        lastFixElapsedNanos = fixTime
        val measuring = _ttffState.value as? TtffState.Measuring ?: return
        // Android 位置时间与会话计时同源；非平台输入没有单调时钟时排除重复的缓存位置。
        if (fixTime != null && fixTime / 1_000_000 < measuring.startTime) return
        if (!newFix) return
        val end = fixTime?.div(1_000_000L) ?: elapsedRealtime()
        _ttffState.value = TtffState.Completed((end - measuring.startTime).coerceAtLeast(0L))
    }

    private suspend fun observeNavigation() {
        try {
            repository.getNavigationMessages().collect { frame ->
                probes.navigation()
                positioning.onNavigationMessage(frame)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Navigation messages unavailable")
        }
    }

    private suspend fun observeAntennas() {
        try {
            repository.getAntennaInfos().collect { list ->
                _antennaInfos.value = list.toList()
                if (list.isNotEmpty()) probes.antenna()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Antenna information unavailable")
        }
    }
}

/** 用单调时间裁剪 60 秒窗口。每次发布全新快照，不在已发布的 List 上追加。 */
internal class SignalTrends {
    private val _signalHistory = MutableStateFlow<Map<String, List<SignalReading>>>(emptyMap())
    private val _dopHistory = MutableStateFlow<List<DopInfo>>(emptyList())
    val signalHistory = _signalHistory.asStateFlow()
    val dopHistory = _dopHistory.asStateFlow()

    fun reset() {
        _signalHistory.value = emptyMap()
        _dopHistory.value = emptyList()
    }

    fun readingsFor(satellite: GnssSatellite) = signalHistory.value[satellite.trendKey()].orEmpty()

    fun append(
        satellites: List<GnssSatellite>,
        dop: DopInfo?,
        now: Long,
    ) {
        val next = mutableMapOf<String, List<SignalReading>>()
        for ((key, readings) in signalHistory.value) {
            val retained = readings.dropWhile { now - it.timestamp >= WINDOW_MS }
            if (retained.isNotEmpty()) next[key] = Collections.unmodifiableList(retained)
        }
        for (satellite in satellites) {
            val key = satellite.trendKey()
            val recent = next[key].orEmpty() + SignalReading(now, satellite.cn0DbHz)
            next[key] = Collections.unmodifiableList(recent.takeLast(MAX_SIGNAL_SAMPLES))
        }
        _signalHistory.value = Collections.unmodifiableMap(next)
        if (dop != null) _dopHistory.value = Collections.unmodifiableList((dopHistory.value + dop).takeLast(60))
    }

    private fun GnssSatellite.trendKey(): String = signalKey(constellation.name, svid, carrierFrequencyHz, signalCode)

    private companion object {
        const val WINDOW_MS = 60_000L
        const val MAX_SIGNAL_SAMPLES = 240 // 4 Hz × 60 s；异常输入也有界
    }
}
