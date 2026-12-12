package com.example.gpstest.domain.ephemeris

import com.example.gpstest.domain.model.Constellation
import com.example.gpstest.domain.model.GnssClockData
import com.example.gpstest.domain.model.GnssSatellite
import com.example.gpstest.domain.model.PseudorangeObservation
import com.example.gpstest.domain.model.PseudorangeStatus
import java.util.Collections
import kotlin.math.abs

data class GpsObservationBuildResult(
    val observations: List<PseudorangeObservation>,
    val gpsSatelliteCount: Int,
    val validPseudorangeCount: Int,
    val loadedEphemerisCount: Int,
    val missingEphemerisSvids: List<Int>,
)

/** 将 GPS L1 C/A 原始伪距和在该测量历元有效的广播星历转换为 PositionSolver 输入。 */
object GpsPositionObservationBuilder {
    private const val SPEED_OF_LIGHT = 299_792_458.0
    private const val WEEK_SECONDS = 604_800.0
    private const val DEFAULT_UNCERTAINTY_METERS = 10.0

    // Android 按 RINEX 跟踪码上报："C" 只有与 GPS L1 频点一起才标识 GPS L1 C/A。
    // https://developer.android.com/develop/sensors-and-location/sensors/gnss-analyze-raw
    private const val GPS_L1_FREQUENCY_HZ = 1_575_420_000.0
    private const val NOMINAL_FREQUENCY_TOLERANCE_HZ = 1_000.0
    private const val NANOS_PER_SECOND = 1_000_000_000L

    fun build(
        clock: GnssClockData?,
        satellites: List<GnssSatellite>,
        ephemerides: Map<Int, GpsBroadcastEphemeris>,
    ): List<PseudorangeObservation> = analyze(clock, satellites, ephemerides).observations

    fun analyze(
        clock: GnssClockData?,
        satellites: List<GnssSatellite>,
        ephemerides: Map<Int, GpsBroadcastEphemeris>,
    ): GpsObservationBuildResult = analyze(clock, satellites, emptyMap(), ephemerides.mapValues { listOf(it.value) })

    internal fun analyze(
        clock: GnssClockData?,
        satellites: List<GnssSatellite>,
        live: Map<Int, List<GpsBroadcastEphemeris>>,
        external: Map<Int, List<GpsBroadcastEphemeris>>,
    ): GpsObservationBuildResult {
        val gpsSatellites = satellites.filter { it.constellation == Constellation.GPS }
        val validPseudorangeSatellites =
            gpsSatellites
                .asSequence()
                .filter { satellite ->
                    val frequency = satellite.carrierFrequencyHz ?: return@filter false
                    val pseudorange = satellite.pseudorangeMeters ?: return@filter false
                    satellite.signalCode == "C" &&
                        abs(frequency.toDouble() - GPS_L1_FREQUENCY_HZ) <= NOMINAL_FREQUENCY_TOLERANCE_HZ &&
                        satellite.pseudorangeStatus == PseudorangeStatus.AVAILABLE &&
                        pseudorange.isFinite() &&
                        pseudorange > 0.0
                }.sortedWith(
                    compareBy<GnssSatellite> { it.svid }
                        .thenBy { uncertainty(it) ?: Double.POSITIVE_INFINITY }
                        .thenByDescending { it.measurementCn0DbHz?.takeIf(Double::isFinite) ?: it.cn0DbHz.toDouble() }
                        .thenBy { it.pseudorangeMeters },
                ).distinctBy { it.svid }
                .toList()

        val receiverGpsSeconds = receiverGpsSeconds(clock)

        fun select(
            svid: Int,
            gpsSeconds: Double,
        ) = GpsEphemerisSelection.select(gpsSeconds, live[svid].orEmpty(), external[svid].orEmpty())

        val missing = mutableListOf<Int>()
        val observations =
            validPseudorangeSatellites.mapNotNull { satellite ->
                if (receiverGpsSeconds == null) return@mapNotNull null
                val pseudorange = checkNotNull(satellite.pseudorangeMeters)
                val transmitGpsSeconds = receiverGpsSeconds - pseudorange / SPEED_OF_LIGHT
                val ephemeris = select(satellite.svid, transmitGpsSeconds)
                if (ephemeris == null) {
                    missing.add(satellite.svid)
                    return@mapNotNull null
                }
                val transmitTow = (transmitGpsSeconds % WEEK_SECONDS + WEEK_SECONDS) % WEEK_SECONDS
                val satelliteState = GpsSatellitePropagator.propagate(ephemeris, transmitTow)
                PseudorangeObservation(
                    satellitePosition = satelliteState.position,
                    pseudorangeMeters = pseudorange + SPEED_OF_LIGHT * satelliteState.clockBiasSeconds,
                    uncertaintyMeters = uncertainty(satellite) ?: DEFAULT_UNCERTAINTY_METERS,
                )
            }
        return GpsObservationBuildResult(
            observations = Collections.unmodifiableList(observations),
            gpsSatelliteCount = gpsSatellites.distinctBy { it.svid }.size,
            validPseudorangeCount = validPseudorangeSatellites.size,
            loadedEphemerisCount =
                if (receiverGpsSeconds == null) {
                    0
                } else {
                    (live.keys + external.keys).count { select(it, receiverGpsSeconds) != null }
                },
            missingEphemerisSvids = Collections.unmodifiableList(missing),
        )
    }

    private fun uncertainty(satellite: GnssSatellite): Double? = satellite.pseudorangeUncertaintyMeters?.takeIf { it.isFinite() && it > 0.0 }

    private fun receiverGpsSeconds(clock: GnssClockData?): Double? {
        val fullBias = clock?.fullBiasNanos ?: return null
        val bias = clock.biasNanos ?: 0.0
        if (!bias.isFinite()) return null
        val gpsNanos = runCatching { Math.subtractExact(clock.timeNanos, fullBias) }.getOrNull() ?: return null
        return (
            (gpsNanos / NANOS_PER_SECOND).toDouble() +
                (gpsNanos % NANOS_PER_SECOND - bias) / NANOS_PER_SECOND
        ).takeIf { it.isFinite() && it >= 0.0 }
    }
}
