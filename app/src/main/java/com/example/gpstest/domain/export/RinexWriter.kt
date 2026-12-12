package com.example.gpstest.domain.export

import com.example.gpstest.domain.model.Constellation
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

data class RinexHeader(
    val markerName: String = "GPS Test",
    val approximatePositionXyz: DoubleArray? = null,
    val antennaDeltaHen: DoubleArray? = null,
)

data class RinexEpoch(
    val timestamp: Instant,
    val observations: List<RinexObservation>,
    val usedArrivalTime: Boolean = false,
    val clockReset: Boolean = false,
)

data class RinexObservation(
    val constellation: Constellation,
    val svid: Int,
    val pseudorangeMeters: Double?,
    val carrierPhaseCycles: Double?,
    val dopplerHz: Double?,
    val carrierFrequencyHz: Float? = null,
    val signalCode: String? = null,
)

/** RINEX 3.04 observation export. Header records are fixed-width; SV records may exceed 80 columns. */
object RinexWriter {
    private data class Band(
        val number: Int,
        val mhz: Double,
        val attributes: String,
        val channelSpacingMhz: Double = 0.0,
    )

    private data class Signal(
        val band: Int,
        val attribute: Char,
    ) {
        val types: String get() = if (attribute == 'N') "LD" else "CLD"

        fun descriptor(type: Char): String = "$type$band$attribute"
    }

    private data class Satellite(
        val constellation: Constellation,
        val number: Int,
    )

    private data class IdentifiedObservation(
        val satellite: Satellite,
        val signal: Signal,
        val source: RinexObservation,
    )

    // IGS RINEX 3.04 tables 4–10: https://files.igs.org/pub/data/format/rinex304.pdf
    // Android's code type is the attribute only; it must be matched to the constellation AND band.
    private val bands =
        mapOf(
            Constellation.GPS to listOf(Band(1, 1575.42, "CSLXPWYMN"), Band(2, 1227.60, "CDSLXPWYMN"), Band(5, 1176.45, "IQX")),
            Constellation.GLONASS to
                listOf(
                    Band(1, 1602.0, "CP", 0.5625),
                    Band(2, 1246.0, "CP", 0.4375),
                    Band(3, 1202.025, "IQX"),
                    Band(4, 1600.995, "ABX"),
                    Band(6, 1248.06, "ABX"),
                ),
            Constellation.GALILEO to
                listOf(
                    Band(1, 1575.42, "ABCXZ"),
                    Band(5, 1176.45, "IQX"),
                    Band(7, 1207.14, "IQX"),
                    Band(8, 1191.795, "IQX"),
                    Band(6, 1278.75, "ABCXZ"),
                ),
            Constellation.SBAS to listOf(Band(1, 1575.42, "C"), Band(5, 1176.45, "IQX")),
            Constellation.QZSS to
                listOf(Band(1, 1575.42, "CSLXZ"), Band(2, 1227.60, "SLX"), Band(5, 1176.45, "IQXDPZ"), Band(6, 1278.75, "SLXEZ")),
            Constellation.BEIDOU to
                listOf(
                    Band(2, 1561.098, "IQX"),
                    Band(1, 1575.42, "DPXAN"),
                    Band(5, 1176.45, "DPX"),
                    Band(7, 1207.14, "IQXDPZ"),
                    Band(8, 1191.795, "DPX"),
                    Band(6, 1268.52, "IQXA"),
                ),
            Constellation.IRNSS to listOf(Band(5, 1176.45, "ABCX"), Band(9, 2492.028, "ABCX")),
        )

    private val signalOrder = compareBy<Signal> { it.band }.thenBy { it.attribute }
    private val satelliteOrder = compareBy<Satellite> { it.constellation.constellationType }.thenBy { it.number }

    internal fun hasSupportedObservations(epochs: List<RinexEpoch>): Boolean = epochs.any { epoch -> epoch.observations.any { identify(it) != null } }

    fun write(
        header: RinexHeader,
        epochs: List<RinexEpoch>,
    ): String = buildString { writeTo(this, header, epochs) }

    /** 分享端直接写缓冲 Writer，不先构造全量文本的第二份副本。 */
    fun writeTo(
        output: Appendable,
        header: RinexHeader,
        epochs: List<RinexEpoch>,
    ) {
        with(output) {
            val signalsBySystem = mutableMapOf<Constellation, MutableMap<Signal, MutableSet<Char>>>()
            val glonassChannels = sortedMapOf<Int, MutableSet<Int>>()
            var firstTime: Instant? = null
            var arrivalFallbacks = 0
            var clockResets = 0
            for (epoch in epochs) {
                var represented = false
                for (observation in epoch.observations) {
                    val identified = identify(observation) ?: continue
                    if (!represented) {
                        represented = true
                        if (epoch.usedArrivalTime) arrivalFallbacks++
                        if (epoch.clockReset) clockResets++
                    }
                    val observed = signalsBySystem.getOrPut(identified.satellite.constellation) { sortedMapOf(signalOrder) }
                    val types = observed.getOrPut(identified.signal) { mutableSetOf() }
                    for (type in identified.signal.types) {
                        if (measure(observation, type) != null) types.add(type)
                    }
                    firstTime = firstTime?.let { minOf(it, epoch.timestamp) } ?: epoch.timestamp
                    glonassChannel(identified)?.let { channel ->
                        glonassChannels.getOrPut(identified.satellite.number) { mutableSetOf() }.add(channel)
                    }
                }
            }
            val firstObservation = requireNotNull(firstTime) { "No observations with a supported RINEX signal identity" }
            appendLine(record("     3.04           OBSERVATION DATA    M", "RINEX VERSION / TYPE"))
            appendLine(record("GpsTest              GPS Test            ", "PGM / RUN BY / DATE"))
            appendLine(record(header.markerName, "MARKER NAME"))
            header.approximatePositionXyz?.let { xyz ->
                appendLine(record(String.format(Locale.US, "%14.4f%14.4f%14.4f", xyz[0], xyz[1], xyz[2]), "APPROX POSITION XYZ"))
            }
            header.antennaDeltaHen?.let { hen ->
                appendLine(record(String.format(Locale.US, "%14.4f%14.4f%14.4f", hen[0], hen[1], hen[2]), "ANTENNA: DELTA H/E/N"))
            }
            for (system in signalsBySystem.keys.sortedBy { it.constellationType }) {
                val descriptors =
                    signalsBySystem.getValue(system).flatMap { (signal, types) ->
                        signal.types.filter { it in types }.map(signal::descriptor)
                    }
                descriptors.chunked(13).forEachIndexed { index, chunk ->
                    val prefix = if (index == 0) String.format(Locale.US, "%c  %3d", rinexSystem(system), descriptors.size) else "      "
                    appendLine(record(prefix + chunk.joinToString(separator = "", transform = { " $it" }), "SYS / # / OBS TYPES"))
                }
            }
            appendLine(record("Epoch timestamps are UTC (RINEX time-system code GLO).", "COMMENT"))
            if (arrivalFallbacks > 0) appendLine(record("UTC reception time fallback: $arrivalFallbacks epochs", "COMMENT"))
            if (clockResets > 0) appendLine(record("Receiver clock discontinuities: $clockResets", "COMMENT"))
            appendLine(record(formatTime(firstObservation), "TIME OF FIRST OBS"))
            if (Constellation.GLONASS in signalsBySystem) {
                val knownChannels = glonassChannels.mapNotNull { (slot, channels) -> channels.singleOrNull()?.let { slot to it } }
                knownChannels.chunked(8).forEachIndexed { i, chunk ->
                    val prefix = if (i == 0) String.format(Locale.US, "%3d ", knownChannels.size) else "    "
                    val entries = chunk.joinToString("") { (slot, channel) -> String.format(Locale.US, "R%02d %2d ", slot, channel) }
                    appendLine(record(prefix + entries, "GLONASS SLOT / FRQ #"))
                }
                if (knownChannels.isEmpty()) appendLine(record("  0", "GLONASS SLOT / FRQ #"))
                appendLine(record("", "GLONASS COD/PHS/BIS"))
            }
            appendLine(record("", "END OF HEADER"))
            for (epoch in epochs.sortedBy { it.timestamp }) {
                val satellites =
                    epoch.observations
                        .mapNotNull(::identify)
                        .groupBy { it.satellite }
                        .toSortedMap(satelliteOrder)
                if (satellites.isEmpty()) continue
                appendLine(formatEpoch(epoch.timestamp, satellites.size))
                for ((satellite, observations) in satellites) {
                    append(rinexSystem(satellite.constellation))
                    append(String.format(Locale.US, "%02d", satellite.number))
                    val bySignal = observations.groupBy { it.signal }
                    for ((signal, types) in signalsBySystem.getValue(satellite.constellation)) {
                        val matching = bySignal[signal].orEmpty()
                        for (type in signal.types) {
                            if (type !in types) continue
                            append(observationField(matching.firstNotNullOfOrNull { measure(it.source, type) }))
                        }
                    }
                    appendLine()
                }
            }
        }
    }

    private fun identify(observation: RinexObservation): IdentifiedObservation? {
        val signal = identifySignal(observation) ?: return null
        val number = satelliteNumber(observation.constellation, observation.svid, signal) ?: return null
        if (signal.types.none { measure(observation, it) != null }) return null
        return IdentifiedObservation(Satellite(observation.constellation, number), signal, observation)
    }

    private fun identifySignal(observation: RinexObservation): Signal? {
        val attribute =
            observation.signalCode
                ?.trim()
                ?.uppercase(Locale.US)
                ?.singleOrNull() ?: return null
        val mhz = observation.carrierFrequencyHz?.toDouble()?.div(1_000_000) ?: return null
        if (!mhz.isFinite()) return null
        val band =
            bands[observation.constellation].orEmpty().firstOrNull {
                if (it.channelSpacingMhz == 0.0) abs(it.mhz - mhz) <= FREQUENCY_TOLERANCE_MHZ else fdmaChannel(it, mhz) != null
            } ?: return null
        return Signal(band.number, attribute).takeIf { attribute in band.attributes }
    }

    private fun fdmaChannel(
        band: Band,
        mhz: Double,
    ): Int? {
        val offset = (mhz - band.mhz) / band.channelSpacingMhz
        val channel = offset.roundToInt()
        return channel.takeIf { it in -7..6 && abs(band.mhz + channel * band.channelSpacingMhz - mhz) <= FREQUENCY_TOLERANCE_MHZ }
    }

    private fun glonassChannel(observation: IdentifiedObservation): Int? {
        if (observation.satellite.constellation != Constellation.GLONASS) return null
        val band = bands.getValue(Constellation.GLONASS).first { it.number == observation.signal.band }
        if (band.channelSpacingMhz == 0.0) return null
        val mhz =
            observation.source.carrierFrequencyHz
                ?.toDouble()
                ?.div(1_000_000) ?: return null
        return fdmaChannel(band, mhz)
    }

    private fun satelliteNumber(
        system: Constellation,
        svid: Int,
        signal: Signal,
    ): Int? =
        when (system) {
            Constellation.GLONASS -> svid.takeIf { it in 1..24 } // An Android channel number alone is not a slot ID.
            Constellation.QZSS -> qzssNumber(svid, signal)
            Constellation.SBAS ->
                when (svid) {
                    in 120..158 -> svid - 100
                    in 20..58 -> svid
                    else -> null
                }
            Constellation.UNKNOWN -> null
            else -> svid.takeIf { it in 1..99 }
        }

    // RINEX 3.04 Table 31: these augmentation PRNs depend on the actual signal.
    // In particular, PRN 196 is J04 on standard L5 but J02 on L5S.
    private fun qzssNumber(
        svid: Int,
        signal: Signal,
    ): Int? =
        when {
            svid in 1..9 -> svid
            signal.band == 1 && signal.attribute == 'Z' -> (svid - 182).takeIf { it in 1..9 }
            signal.band == 5 && signal.attribute in "DPZ" ->
                when (svid) {
                    196 -> 2
                    200 -> 3
                    197 -> 7
                    else -> null
                }
            signal.band == 6 && signal.attribute in "EZ" -> (svid - 202).takeIf { it in 2..9 }
            else -> (svid - 192).takeIf { it in 1..9 }
        }

    private fun measure(
        observation: RinexObservation,
        type: Char,
    ): Double? =
        when (type) {
            'C' -> observation.pseudorangeMeters
            'L' -> observation.carrierPhaseCycles
            'D' -> observation.dopplerHz
            else -> null
        }?.takeIf { it.isFinite() }

    private fun record(
        content: String,
        label: String,
    ): String = content.take(60).padEnd(60) + label.padEnd(20)

    private fun formatTime(timestamp: Instant): String {
        val time = timestamp.atOffset(ZoneOffset.UTC)
        return String.format(Locale.US, "%6d%6d%6d%6d%6d%13.7f     GLO", time.year, time.monthValue, time.dayOfMonth, time.hour, time.minute, time.second + time.nano / 1e9)
    }

    private fun formatEpoch(
        timestamp: Instant,
        satelliteCount: Int,
    ): String {
        val time = timestamp.atOffset(ZoneOffset.UTC)
        return String.format(Locale.US, "> %04d %02d %02d %02d %02d %10.7f  0%3d", time.year, time.monthValue, time.dayOfMonth, time.hour, time.minute, time.second + time.nano / 1e9, satelliteCount)
    }

    private fun observationField(value: Double?): String = value?.let { String.format(Locale.US, "%14.3f", it).takeIf { formatted -> formatted.length == 14 }?.plus("  ") } ?: "                "

    private fun rinexSystem(constellation: Constellation): Char =
        when (constellation) {
            Constellation.GPS -> 'G'
            Constellation.GLONASS -> 'R'
            Constellation.GALILEO -> 'E'
            Constellation.BEIDOU -> 'C'
            Constellation.QZSS -> 'J'
            Constellation.SBAS -> 'S'
            Constellation.IRNSS -> 'I'
            Constellation.UNKNOWN -> error("Unknown constellation has no RINEX system code")
        }

    private const val FREQUENCY_TOLERANCE_MHZ = 0.05
}
