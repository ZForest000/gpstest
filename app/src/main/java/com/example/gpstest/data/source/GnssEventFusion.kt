package com.example.gpstest.data.source

import com.example.gpstest.domain.model.Constellation
import com.example.gpstest.domain.model.DumpsysGnssData
import com.example.gpstest.domain.model.GnssClockData
import com.example.gpstest.domain.model.GnssData
import com.example.gpstest.domain.model.GnssMeasurementEpoch
import com.example.gpstest.domain.model.GnssSatellite
import com.example.gpstest.domain.model.LocationInfo
import com.example.gpstest.domain.model.SignalId
import java.time.Instant
import kotlin.math.roundToLong

/**
 * 在 acquisition session 内合并 GNSS 平台事件。
 *
 * 该类不依赖 Android runtime，因此事件配对和 freshness 规则可通过 JVM 单测覆盖。
 */
class GnssEventFusion {
    private var baseSatellites: List<GnssSatellite> = emptyList()
    private var currentLocation: LocationInfo? = null
    private var currentClock: GnssClockData? = null
    private var currentDumpsysData: DumpsysGnssData? = null
    private var currentPressure: Float? = null
    private var currentBarometricAltitude: Double? = null
    private var measurements = emptyMap<SignalId, GnssMeasurementExtras>()
    private var mergedSatellites: List<GnssSatellite> = emptyList()

    /** 一次处理一次回调：测量先独立建历元，再更新 UI 融合缓存。 */
    internal fun accept(event: GnssAcquisitionEvent): AcquisitionUpdate {
        val epoch = (event as? GnssAcquisitionEvent.Measurements)?.let(::rawEpoch)
        return AcquisitionUpdate(onEvent(event), epoch)
    }

    /** 处理一个平台事件；气压更新仅缓存，其他更新返回可发射的最新快照。 */
    fun onEvent(event: GnssAcquisitionEvent): GnssData? =
        when (event) {
            is GnssAcquisitionEvent.SatelliteStatus -> {
                baseSatellites = event.satellites.toList()
                mergeSignals()
                snapshot()
            }

            is GnssAcquisitionEvent.Measurements -> {
                currentClock = event.clock
                measurements = event.extrasBySatellite.toMap()
                mergeSignals()
                if (baseSatellites.isEmpty()) null else snapshot()
            }

            is GnssAcquisitionEvent.Location -> {
                currentLocation =
                    event.location.copy(
                        pressure = currentPressure,
                        barometricAltitude = currentBarometricAltitude,
                    )
                snapshot()
            }

            is GnssAcquisitionEvent.Pressure -> {
                currentPressure = event.pressure
                currentBarometricAltitude = event.barometricAltitude
                null
            }

            is GnssAcquisitionEvent.Dumpsys -> {
                currentDumpsysData = event.data
                snapshot()
            }
        }

    private fun snapshot(): GnssData =
        GnssData(
            satellites = mergedSatellites,
            location = currentLocation,
            clock = currentClock,
            dumpsysData = currentDumpsysData,
        )

    private fun mergeSignals() {
        val statuses = baseSatellites.groupBy { it.satelliteId }
        val ids = measurements.keys.groupBy(SignalId::satellite)
        mergedSatellites =
            baseSatellites.map { satellite ->
                val statusId = satellite.signalId
                val signals = ids[statusId.satellite].orEmpty()
                val peers = statuses.getValue(statusId.satellite)
                // 频率或码未知时，仅允许双向唯一的匹配，绝不把一份测量填到两个状态。
                val key = signals.singleOrNull { statusId.matches(it) }
                if (key == null || peers.count { it.signalId.matches(key) } != 1) {
                    satellite
                } else {
                    satellite
                        .copy(
                            carrierFrequencyHz = key.carrierFrequencyHz ?: satellite.carrierFrequencyHz,
                            signalCode = key.signalCode ?: satellite.signalCode,
                        ).withMeasurement(measurements.getValue(key))
                }
            }
    }

    private fun SignalId.matches(other: SignalId): Boolean =
        (carrierFrequencyHz == null || other.carrierFrequencyHz == null || carrierFrequencyHz == other.carrierFrequencyHz) &&
            (signalCode == null || other.signalCode == null || signalCode == other.signalCode)

    private fun rawEpoch(batch: GnssAcquisitionEvent.Measurements): GnssMeasurementEpoch {
        val clock = batch.clock
        val previous = currentClock
        val reset =
            previous != null &&
                (
                    clock.hardwareClockDiscontinuityCount != previous.hardwareClockDiscontinuityCount ||
                        clock.timeNanos < previous.timeNanos
                )
        val signals =
            batch.extrasBySatellite.map { (id, extras) ->
                // 测量可先于状态到达；原始历元不从展示层借用几何或猜测缺失频点。
                GnssSatellite(
                    svid = id.svid,
                    constellation = Constellation.fromConstellationType(id.constellationType),
                    rawConstellationType = id.constellationType,
                    cn0DbHz = extras.measurementCn0DbHz?.toFloat() ?: 0f,
                    azimuthDegrees = Float.NaN,
                    elevationDegrees = Float.NaN,
                    hasAlmanac = false,
                    hasEphemeris = false,
                    usedInFix = false,
                    carrierFrequencyHz = id.carrierFrequencyHz,
                    signalCode = id.signalCode,
                    carrierCycles = null,
                    dopplerShiftHz = null,
                    timeNanos = clock.timeNanos,
                ).withMeasurement(extras)
            }
        val receiverUtc = clock.receiverUtc()
        return GnssMeasurementEpoch(
            data = GnssData(signals, clock = clock),
            timestampUtc = receiverUtc ?: batch.receivedAtUtc,
            usedArrivalTime = receiverUtc == null,
            clockReset = reset,
        )
    }

    // 每批按 GPS 纪元和本批闰秒独立换算；不用 Double 表示整段纳秒，也不跨跳变外推。
    private fun GnssClockData.receiverUtc(): Instant? {
        val fullBias = fullBiasNanos ?: return null
        val leap = leapSecond?.takeIf { it in 0..127 } ?: return null
        val bias = biasNanos ?: 0.0
        if (!bias.isFinite()) return null
        return GPS_EPOCH
            .plusNanos(timeNanos)
            .minusNanos(fullBias)
            .minusNanos(bias.roundToLong())
            .minusSeconds(leap.toLong())
            .takeIf { it >= GPS_EPOCH }
    }

    private fun GnssSatellite.withMeasurement(extras: GnssMeasurementExtras): GnssSatellite =
        copy(
            carrierCycles = extras.carrierCycles ?: this.carrierCycles,
            dopplerShiftHz = extras.dopplerShiftHz ?: this.dopplerShiftHz,
            agcLevelDb = extras.agcLevelDb ?: this.agcLevelDb,
            multipathIndicator = extras.multipathIndicator ?: this.multipathIndicator,
            accumulatedDeltaRangeMeters =
                extras.accumulatedDeltaRangeMeters ?: this.accumulatedDeltaRangeMeters,
            accumulatedDeltaRangeState = extras.accumulatedDeltaRangeState ?: this.accumulatedDeltaRangeState,
            accumulatedDeltaRangeUncertaintyMeters =
                extras.accumulatedDeltaRangeUncertaintyMeters
                    ?: this.accumulatedDeltaRangeUncertaintyMeters,
            receivedSvTimeNanos = extras.receivedSvTimeNanos ?: this.receivedSvTimeNanos,
            receivedSvTimeUncertaintyNanos =
                extras.receivedSvTimeUncertaintyNanos ?: this.receivedSvTimeUncertaintyNanos,
            pseudorangeRateMetersPerSecond =
                extras.pseudorangeRateMetersPerSecond ?: this.pseudorangeRateMetersPerSecond,
            measurementState = extras.measurementState ?: this.measurementState,
            measurementCn0DbHz = extras.measurementCn0DbHz ?: this.measurementCn0DbHz,
            fullCarrierPhaseCycleCount =
                extras.fullCarrierPhaseCycleCount ?: this.fullCarrierPhaseCycleCount,
            pseudorangeMeters = extras.pseudorangeResult.meters ?: this.pseudorangeMeters,
            pseudorangeUncertaintyMeters =
                extras.pseudorangeResult.uncertaintyMeters ?: this.pseudorangeUncertaintyMeters,
            pseudorangeStatus = extras.pseudorangeResult.status,
        )

    private companion object {
        val GPS_EPOCH: Instant = Instant.ofEpochSecond(315_964_800L)
    }
}

internal data class AcquisitionUpdate(
    val snapshot: GnssData?,
    val epoch: GnssMeasurementEpoch?,
)
