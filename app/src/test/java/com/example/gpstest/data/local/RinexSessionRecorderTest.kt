package com.example.gpstest.data.local

import com.example.gpstest.domain.model.Constellation
import com.example.gpstest.domain.model.GnssData
import com.example.gpstest.domain.model.GnssSatellite
import com.example.gpstest.domain.model.MultipathIndicator
import com.example.gpstest.domain.model.PseudorangeStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class RinexSessionRecorderTest {
    @Test
    fun `records available pseudorange ADR and doppler as one epoch`() {
        val recorder = RinexSessionRecorder()
        recorder.record(
            GnssData(
                satellites =
                    listOf(
                        GnssSatellite(
                            svid = 3,
                            constellation = Constellation.GPS,
                            rawConstellationType = 1,
                            cn0DbHz = 40f,
                            azimuthDegrees = 10f,
                            elevationDegrees = 45f,
                            hasAlmanac = true,
                            hasEphemeris = true,
                            usedInFix = true,
                            carrierFrequencyHz = 1_575_420_000f,
                            carrierCycles = null,
                            dopplerShiftHz = -1234.5,
                            signalCode = "C",
                            timeNanos = 0L,
                            multipathIndicator = MultipathIndicator.NOT_DETECTED,
                            accumulatedDeltaRangeMeters = 19.029367,
                            accumulatedDeltaRangeState = 1,
                            pseudorangeMeters = 20_000_000.0,
                            pseudorangeStatus = PseudorangeStatus.AVAILABLE,
                        ),
                    ),
            ),
            Instant.parse("2026-07-18T01:02:03Z"),
        )

        assertEquals(1, recorder.epochCount.value)
        val observation =
            recorder.epochs
                .single()
                .observations
                .single()
        assertEquals(20_000_000.0, observation.pseudorangeMeters!!, 0.0)
        assertNotNull(observation.carrierPhaseCycles)
        assertEquals(-1234.5, observation.dopplerHz!!, 0.0)
        assertEquals(1_575_420_000f, observation.carrierFrequencyHz!!, 0f)
        assertEquals("C", observation.signalCode)
    }

    @Test
    fun `export snapshots are isolated and count observes eviction and clear`() {
        val recorder = RinexSessionRecorder(maxEpochs = 2)
        val data =
            GnssData(
                satellites =
                    listOf(
                        GnssSatellite(
                            svid = 3,
                            constellation = Constellation.GPS,
                            rawConstellationType = 1,
                            cn0DbHz = 40f,
                            azimuthDegrees = 10f,
                            elevationDegrees = 45f,
                            hasAlmanac = true,
                            hasEphemeris = true,
                            usedInFix = true,
                            carrierFrequencyHz = 1_575_420_000f,
                            carrierCycles = null,
                            dopplerShiftHz = -1234.5,
                            timeNanos = 0L,
                        ),
                    ),
            )
        assertEquals(0, recorder.epochCount.value)
        recorder.record(data, Instant.ofEpochSecond(1))
        recorder.record(data, Instant.ofEpochSecond(2))
        val export = recorder.epochs
        assertEquals(2, recorder.epochCount.value)

        recorder.record(data, Instant.ofEpochSecond(3))
        assertEquals(2, recorder.epochCount.value)
        assertEquals(listOf(1L, 2L), export.map { it.timestamp.epochSecond })
        assertEquals(listOf(2L, 3L), recorder.epochs.map { it.timestamp.epochSecond })
        recorder.clear()
        assertEquals(0, recorder.epochCount.value)
        assertTrue(recorder.epochs.isEmpty())
        assertEquals(2, export.size)
    }
}
