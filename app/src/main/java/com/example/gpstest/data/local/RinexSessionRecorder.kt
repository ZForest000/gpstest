package com.example.gpstest.data.local

import com.example.gpstest.domain.export.RinexEpoch
import com.example.gpstest.domain.export.RinexObservation
import com.example.gpstest.domain.model.GnssData
import com.example.gpstest.domain.model.PseudorangeStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Instant

/** 将实时测量快照累积为可导出的 RINEX 观测历元。 */
class RinexSessionRecorder(
    private val maxEpochs: Int = MAX_EPOCHS,
) {
    init {
        require(maxEpochs > 0) { "A RINEX session needs room for at least one epoch" }
    }

    private val lock = Any()
    private val recordedEpochs = ArrayDeque<RinexEpoch>(maxEpochs)
    private val _epochCount = MutableStateFlow(0)
    val epochCount: StateFlow<Int> = _epochCount.asStateFlow()

    // Read only at export time; UI observes the O(1) count instead.
    val epochs: List<RinexEpoch>
        get() = synchronized(lock) { recordedEpochs.toList() }

    fun record(
        data: GnssData,
        timestamp: Instant = Instant.now(),
        usedArrivalTime: Boolean = false,
        clockReset: Boolean = false,
    ) {
        val observations =
            data.satellites.mapNotNull { satellite ->
                val pseudorange =
                    satellite.pseudorangeMeters.takeIf {
                        satellite.pseudorangeStatus == PseudorangeStatus.AVAILABLE
                    }
                val carrierPhase = satellite.effectiveCarrierPhaseCycles
                val doppler = satellite.dopplerShiftHz
                if (pseudorange == null && carrierPhase == null && doppler == null) {
                    null
                } else {
                    RinexObservation(
                        constellation = satellite.constellation,
                        svid = satellite.svid,
                        pseudorangeMeters = pseudorange,
                        carrierPhaseCycles = carrierPhase,
                        dopplerHz = doppler,
                        carrierFrequencyHz = satellite.carrierFrequencyHz,
                        signalCode = satellite.signalCode,
                    )
                }
            }
        if (observations.isEmpty()) return
        synchronized(lock) {
            if (recordedEpochs.size >= maxEpochs) recordedEpochs.removeFirst()
            recordedEpochs.addLast(RinexEpoch(timestamp, observations, usedArrivalTime, clockReset))
            _epochCount.value = recordedEpochs.size
        }
    }

    fun clear() {
        synchronized(lock) {
            recordedEpochs.clear()
            _epochCount.value = 0
        }
    }

    private companion object {
        const val MAX_EPOCHS = 7_200
    }
}
