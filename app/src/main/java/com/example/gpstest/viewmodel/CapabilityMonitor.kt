package com.example.gpstest.viewmodel

import com.example.gpstest.domain.model.CapabilityEvidence
import com.example.gpstest.domain.model.CapabilityProbeRow
import com.example.gpstest.domain.model.GnssCapabilitiesInfo
import com.example.gpstest.domain.model.ProbeOutcome
import com.example.gpstest.domain.repository.GnssRepository
import com.example.gpstest.domain.util.CapabilityProbeEvaluator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 声明能力与本次会话实际证据分开；禁止把上轮回调视为本轮实测。 */
internal class CapabilityMonitor(
    private val scope: CoroutineScope,
    private val repository: GnssRepository,
    private val elapsedRealtime: () -> Long,
) {
    private val _gnssCapabilities = MutableStateFlow<GnssCapabilitiesInfo?>(null)
    val gnssCapabilities: StateFlow<GnssCapabilitiesInfo?> = _gnssCapabilities.asStateFlow()

    private val _capabilityProbes = MutableStateFlow<List<CapabilityProbeRow>>(emptyList())
    val capabilityProbes: StateFlow<List<CapabilityProbeRow>> = _capabilityProbes.asStateFlow()

    private var probeListeningStarted = false
    private var probeStartElapsedRealtimeMs = 0L
    private var measurementsSeen = false
    private var navigationMessagesSeen = false
    private var antennaInfoSeen = false

    fun stop() {
        probeListeningStarted = false
        measurementsSeen = false
        navigationMessagesSeen = false
        antennaInfoSeen = false
        recomputeCapabilityProbes()
    }

    fun measurement() {
        if (measurementsSeen) return
        measurementsSeen = true
        recomputeCapabilityProbes()
    }

    fun navigation() {
        if (navigationMessagesSeen) return
        navigationMessagesSeen = true
        recomputeCapabilityProbes()
    }

    fun antenna() {
        if (antennaInfoSeen) return
        antennaInfoSeen = true
        recomputeCapabilityProbes()
    }

    // GNSS 能力查询不依赖定位权限，在 init 中执行，权限拒绝时也能展示
    fun loadCapabilities() {
        scope.launch {
            try {
                _gnssCapabilities.value = repository.getGnssCapabilities()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _gnssCapabilities.value = null
            }
            recomputeCapabilityProbes()
        }
    }

    // --- 能力实测证据（声明 vs 实测对照）---

    fun reset() {
        probeListeningStarted = true
        probeStartElapsedRealtimeMs = elapsedRealtime()
        measurementsSeen = false
        navigationMessagesSeen = false
        antennaInfoSeen = false
        recomputeCapabilityProbes()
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
    suspend fun tick() {
        repeat(PROBE_TICK_LIMIT) {
            recomputeCapabilityProbes()
            if (_capabilityProbes.value.none { it.observed == ProbeOutcome.OBSERVING }) return
            delay(PROBE_TICK_INTERVAL_MS)
        }
        recomputeCapabilityProbes()
    }

    private companion object {
        const val PROBE_TICK_INTERVAL_MS = 1_000L
        const val PROBE_TICK_LIMIT = 31
    }
}
