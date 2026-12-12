package com.example.gpstest.domain.export

import com.example.gpstest.domain.model.Constellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class RinexWriterTest {
    private val t0 = Instant.parse("2026-07-18T01:02:03Z")

    private fun gps(
        frequency: Float? = 1_575_420_000f,
        code: String? = "C",
        pseudorange: Double = 20_000_000.0,
        doppler: Double = -1234.5,
    ): RinexObservation =
        RinexObservation(
            constellation = Constellation.GPS,
            svid = 3,
            pseudorangeMeters = pseudorange,
            carrierPhaseCycles = 100.0,
            dopplerHz = doppler,
            carrierFrequencyHz = frequency,
            signalCode = code,
        )

    @Test
    fun `writes a RINEX 3 header and GPS observation epoch in UTC`() {
        val output =
            RinexWriter.write(
                header = RinexHeader(markerName = "GpsTest", approximatePositionXyz = doubleArrayOf(1.0, 2.0, 3.0)),
                epochs = listOf(RinexEpoch(t0, listOf(gps()))),
            )

        assertTrue(output.contains("     3.04           OBSERVATION DATA    M"))
        assertTrue(output.contains("GpsTest"))
        assertTrue(output.contains("G    3 C1C L1C D1C"))
        val first = output.lineSequence().single { it.endsWith("TIME OF FIRST OBS   ") }
        assertEquals("GLO", first.substring(48, 51))
        assertTrue(output.contains("> 2026 07 18 01 02  3.0000000  0  1"))
        assertTrue(output.contains("G03"))
    }

    @Test
    fun `dual band and same band different codes use distinct columns for the same satellite`() {
        val l1 = gps()
        val l5Q = gps(1_176_450_000f, "Q", 25_000_000.0, -876.0)
        val l5I = gps(1_176_450_000f, "I", 22_000_000.0, -432.0)
        val output =
            RinexWriter.write(
                RinexHeader(),
                listOf(RinexEpoch(t0, listOf(l5Q, l5I, l1)), RinexEpoch(t0.plusSeconds(1), listOf(l5Q))),
            )

        assertTrue(output.contains("G    9 C1C L1C D1C C5I L5I D5I C5Q L5Q D5Q"))
        assertEquals(listOf("  1", "  1"), output.lines().filter { it.startsWith(">") }.map { it.takeLast(3) })
        val (full, partial) = output.lines().filter { it.startsWith("G03") }.map(::observationColumns)
        assertEquals(
            listOf("20000000.000", "100.000", "-1234.500", "22000000.000", "100.000", "-432.000", "25000000.000", "100.000", "-876.000"),
            full,
        )
        assertEquals(listOf("", "", "", "", "", "", "25000000.000", "100.000", "-876.000"), partial)
    }

    @Test
    fun `unknown or unsupported signals never get relabelled and cannot create an empty export`() {
        val unknown =
            RinexEpoch(
                t0,
                listOf(
                    gps(frequency = null, code = null),
                    gps(1_176_450_000f, null),
                    gps(1_176_450_000f, "C"),
                    gps(code = "UNKNOWN"),
                ),
            )

        assertFalse(RinexWriter.hasSupportedObservations(listOf(unknown)))
        val error = assertThrows(IllegalArgumentException::class.java) { RinexWriter.write(RinexHeader(), listOf(unknown)) }
        assertTrue(error.message.orEmpty().contains("supported RINEX signal identity"))

        val good = RinexEpoch(t0.plusSeconds(1), listOf(gps(1_176_450_000f, "Q")))
        val output = RinexWriter.write(RinexHeader(), listOf(unknown, good))
        assertFalse(output.contains("C1C"))
        assertTrue(output.contains("G    3 C5Q L5Q D5Q"))
        assertEquals(1, output.lines().count { it.startsWith(">") })
    }

    @Test
    fun `formats observation descriptor continuations and keeps all data columns`() {
        val signals =
            listOf(
                gps(code = "C"),
                gps(code = "L"),
                gps(code = "X"),
                gps(1_227_600_000f, "L"),
                gps(1_176_450_000f, "Q"),
            )
        val output = RinexWriter.write(RinexHeader(), listOf(RinexEpoch(t0, signals)))
        val descriptorRows = output.lines().filter { it.drop(60).trim() == "SYS / # / OBS TYPES" }

        assertEquals(2, descriptorRows.size)
        assertTrue(descriptorRows.all { it.length == 80 })
        assertEquals("G   15", descriptorRows.first().take(6))
        assertEquals("      ", descriptorRows.last().take(6))
        assertEquals(
            listOf("L5Q", "D5Q"),
            descriptorRows
                .last()
                .substring(6, 60)
                .trim()
                .split(Regex("\\s+")),
        )
        assertEquals(15, observationColumns(output.lines().single { it.startsWith("G03") }).size)
    }

    @Test
    fun `identifies constellation-specific bands rather than reusing GPS numbering`() {
        val beidou =
            gps(1_561_098_000f, "I").copy(
                constellation = Constellation.BEIDOU,
                svid = 12,
            )
        val glonass =
            gps(1_600_875_000f, "C").copy(
                constellation = Constellation.GLONASS,
                svid = 9,
            )
        val output = RinexWriter.write(RinexHeader(), listOf(RinexEpoch(t0, listOf(beidou, glonass))))

        assertTrue(output.contains("C    3 C2I L2I D2I"))
        assertTrue(output.contains("R    3 C1C L1C D1C"))
        assertTrue(output.contains("  1 R09 -2"))
        assertTrue(output.contains("GLONASS SLOT / FRQ #"))
        assertTrue(output.lines().any { it.startsWith("C12") })
        assertTrue(output.lines().any { it.startsWith("R09") })
    }

    @Test
    fun `QZSS augmentation PRN uses its corresponding signal-specific satellite ID`() {
        val standardL5 = gps(1_176_450_000f, "Q").copy(constellation = Constellation.QZSS, svid = 196)
        val augmentationL5S = standardL5.copy(signalCode = "D", pseudorangeMeters = 21_000_000.0)
        val output = RinexWriter.write(RinexHeader(), listOf(RinexEpoch(t0, listOf(standardL5, augmentationL5S))))

        assertTrue(output.contains("J    6 C5D L5D D5D C5Q L5Q D5Q"))
        assertEquals("21000000.000", observationColumns(output.lines().single { it.startsWith("J02") })[0])
        assertEquals("20000000.000", observationColumns(output.lines().single { it.startsWith("J04") })[3])
    }

    @Test
    fun fullSessionStreamsOnlyActuallyObservedFieldsAndWarnsOnClockFallback() {
        val doppler = gps().copy(pseudorangeMeters = null, carrierPhaseCycles = null)
        val epochs =
            List(7_200) { index ->
                RinexEpoch(t0.plusSeconds(index.toLong()), listOf(doppler), usedArrivalTime = index == 0, clockReset = index == 77)
            }
        val output = StringBuilder()
        RinexWriter.writeTo(output, RinexHeader(), epochs)
        assertTrue(output.contains("G    1 D1C"))
        assertFalse(output.contains("C1C"))
        assertFalse(output.contains("L1C"))
        assertTrue(output.contains("UTC reception time fallback: 1"))
        assertTrue(output.contains("Receiver clock discontinuities: 1"))
        assertEquals(7_200, output.lineSequence().count { it.startsWith(">") })
        assertEquals(7_200, output.lineSequence().count { it.startsWith("G03") })
    }

    private fun observationColumns(record: String): List<String> = record.drop(3).chunked(16).map { it.trim() }
}
