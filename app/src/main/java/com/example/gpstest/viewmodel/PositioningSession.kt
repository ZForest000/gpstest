package com.example.gpstest.viewmodel

import com.example.gpstest.data.local.ExternalEphemerisSource
import com.example.gpstest.data.local.ExternalGpsEphemerisProvider
import com.example.gpstest.data.local.ExternalGpsEphemerisResult
import com.example.gpstest.domain.ephemeris.GpsBroadcastEphemeris
import com.example.gpstest.domain.ephemeris.GpsLnavEphemerisStore
import com.example.gpstest.domain.ephemeris.GpsObservationBuildResult
import com.example.gpstest.domain.ephemeris.GpsPositionObservationBuilder
import com.example.gpstest.domain.model.GnssData
import com.example.gpstest.domain.model.NavigationMessageFrame
import com.example.gpstest.domain.model.PositionSolution
import com.example.gpstest.domain.util.PositionSolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.util.Collections

/**
 * 一个监控会话的本地定位。入口在同一个调度器调用，测量按历元顺序交付；
 * 重计算及下载在后台执行，不阻塞界面，后台任务仅使用输入快照。
 */
internal class PositioningSession(
    private val externalEphemerisProvider: ExternalGpsEphemerisProvider?,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private val liveDecoder = GpsLnavEphemerisStore()
    private val liveEphemerides = mutableMapOf<Int, List<GpsBroadcastEphemeris>>()
    private var externalEphemerides: Map<Int, List<GpsBroadcastEphemeris>> = emptyMap()
    private var generation = 0L

    private val _localPositionSolution = MutableStateFlow<PositionSolution?>(null)
    val localPositionSolution = _localPositionSolution.asStateFlow()

    private val _localPositionDiagnostics = MutableStateFlow<GpsObservationBuildResult?>(null)
    val localPositionDiagnostics = _localPositionDiagnostics.asStateFlow()

    private val _externalEphemerisResult = MutableStateFlow<ExternalGpsEphemerisResult?>(null)
    val externalEphemerisResult = _externalEphemerisResult.asStateFlow()

    private val _processedEpochCount = MutableStateFlow(0L)
    val processedEpochCount = _processedEpochCount.asStateFlow()

    fun reset() {
        generation++
        liveDecoder.clear()
        liveEphemerides.clear()
        externalEphemerides = emptyMap()
        _localPositionSolution.value = null
        _localPositionDiagnostics.value = null
        _externalEphemerisResult.value = null
        _processedEpochCount.value = 0L
    }

    fun onNavigationMessage(frame: NavigationMessageFrame) {
        val ephemeris = liveDecoder.add(frame) ?: return
        val previous = liveEphemerides[ephemeris.svid].orEmpty()
        if (ephemeris !in previous) {
            liveEphemerides[ephemeris.svid] = (previous + ephemeris).takeLast(MAX_LIVE_EPHEMERIDES_PER_SATELLITE)
        }
    }

    suspend fun refreshExternalEphemerides() {
        val provider = externalEphemerisProvider ?: return
        val sessionGeneration = generation
        while (sessionGeneration == generation) {
            val (result, indexed) =
                withContext(ioDispatcher) {
                    val loaded =
                        try {
                            provider.load()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            ExternalGpsEphemerisResult(emptyList(), ExternalEphemerisSource.UNAVAILABLE)
                        }
                    val ephemerides = Collections.unmodifiableList(loaded.ephemerides.toList())
                    loaded.copy(ephemerides = ephemerides) to ephemerides.groupBy { it.svid }
                }
            if (sessionGeneration != generation) return
            if (indexed.isNotEmpty()) externalEphemerides = indexed
            _externalEphemerisResult.value = result
            delay(EXTERNAL_REFRESH_INTERVAL_MS)
        }
    }

    suspend fun onEpoch(data: GnssData) {
        val sessionGeneration = generation
        val live = liveEphemerides.toMap()
        val external = externalEphemerides
        val (diagnostics, solution) =
            withContext(dispatcher) {
                val diagnostics = GpsPositionObservationBuilder.analyze(data.clock, data.satellites, live, external)
                diagnostics to PositionSolver.solve(diagnostics.observations)
            }
        if (sessionGeneration != generation) return
        _localPositionDiagnostics.value = diagnostics
        _localPositionSolution.value = solution
        _processedEpochCount.value++
    }

    private companion object {
        const val MAX_LIVE_EPHEMERIDES_PER_SATELLITE = 8
        const val EXTERNAL_REFRESH_INTERVAL_MS = 6 * 60 * 60 * 1000L
    }
}
