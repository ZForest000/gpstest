package com.example.gpstest.domain.util

import com.example.gpstest.domain.model.CapabilityEvidence
import com.example.gpstest.domain.model.CapabilityKey
import com.example.gpstest.domain.model.CapabilityState
import com.example.gpstest.domain.model.Constellation
import com.example.gpstest.domain.model.GnssCapabilitiesInfo
import com.example.gpstest.domain.model.GnssSatellite
import com.example.gpstest.domain.model.ProbeDiagnostic
import com.example.gpstest.domain.model.ProbeOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CapabilityProbeEvaluatorTest {
    private fun caps(
        measurements: Int? = 1,
        nav: Int? = 1,
        antenna: Int? = 1,
    ) =
        GnssCapabilitiesInfo(
            hardwareModelName = "Test",
            yearOfHardware = "2024",
            hasMeasurements = measurements,
            hasNavigationMessages = nav,
            hasAntennaInfo = antenna,
            hasAccumulatedDeltaRange = null,
            hasMeasurementCorrections = null,
            hasMeasurementCorrelationVectors = null,
        )

    private fun evidence(
        listening: Boolean = true,
        elapsedMs: Long = 0L,
        measurementsSeen: Boolean = false,
        navSeen: Boolean = false,
        antennaSeen: Boolean = false,
    ) =
        CapabilityEvidence(
            listeningStarted = listening,
            elapsedMs = elapsedMs,
            measurementsSeen = measurementsSeen,
            navigationMessagesSeen = navSeen,
            antennaInfoSeen = antennaSeen,
        )

    private fun row(
        rows: List<com.example.gpstest.domain.model.CapabilityProbeRow>,
        key: CapabilityKey,
    ) = rows.first { it.key == key }

    private fun makeSatellite(
        measurementState: Int? = null,
        measurementCn0DbHz: Double? = null,
        pseudorangeRateMetersPerSecond: Double? = null,
        accumulatedDeltaRangeMeters: Double? = null,
    ) =
        GnssSatellite(
            svid = 1,
            constellation = Constellation.GPS,
            rawConstellationType = 1,
            cn0DbHz = 30f,
            azimuthDegrees = 45f,
            elevationDegrees = 30f,
            hasAlmanac = true,
            hasEphemeris = true,
            usedInFix = false,
            carrierFrequencyHz = null,
            carrierCycles = null,
            dopplerShiftHz = null,
            timeNanos = 0L,
            measurementState = measurementState,
            measurementCn0DbHz = measurementCn0DbHz,
            pseudorangeRateMetersPerSecond = pseudorangeRateMetersPerSecond,
            accumulatedDeltaRangeMeters = accumulatedDeltaRangeMeters,
        )

    @Test
    fun `not listening yields NOT_LISTENING for all keys`() {
        val rows =
            CapabilityProbeEvaluator.evaluate(
                capabilities = caps(),
                evidence = evidence(listening = false),
            )
        assertEquals(3, rows.size)
        rows.forEach { r ->
            assertEquals(ProbeOutcome.UNKNOWN, r.observed)
            assertEquals(ProbeDiagnostic.NOT_LISTENING, r.diagnostic)
            assertNull(r.remainingMs)
        }
    }

    @Test
    fun `supported and seen is OBSERVED`() {
        val r =
            row(
                CapabilityProbeEvaluator.evaluate(
                    caps(measurements = 1),
                    evidence(measurementsSeen = true, elapsedMs = 5_000),
                ),
                CapabilityKey.MEASUREMENTS,
            )
        assertEquals(CapabilityState.SUPPORTED, r.declared)
        assertEquals(ProbeOutcome.OBSERVED, r.observed)
        assertEquals(ProbeDiagnostic.DECLARED_SUPPORTED_OBSERVED, r.diagnostic)
        assertNull(r.remainingMs)
    }

    @Test
    fun `supported not seen within window is OBSERVING with remaining`() {
        val r =
            row(
                CapabilityProbeEvaluator.evaluate(
                    caps(measurements = 1),
                    evidence(elapsedMs = 10_000),
                ),
                CapabilityKey.MEASUREMENTS,
            )
        assertEquals(ProbeOutcome.OBSERVING, r.observed)
        assertEquals(ProbeDiagnostic.DECLARED_SUPPORTED_OBSERVING, r.diagnostic)
        assertEquals(20_000L, r.remainingMs)
    }

    @Test
    fun `supported not seen after window is NOT_OBSERVED`() {
        val r =
            row(
                CapabilityProbeEvaluator.evaluate(
                    caps(measurements = 1),
                    evidence(elapsedMs = 30_000),
                ),
                CapabilityKey.MEASUREMENTS,
            )
        assertEquals(ProbeOutcome.NOT_OBSERVED, r.observed)
        assertEquals(ProbeDiagnostic.DECLARED_SUPPORTED_NOT_OBSERVED, r.diagnostic)
        assertNull(r.remainingMs)
    }

    @Test
    fun `unsupported without seen is NOT_APPLICABLE before and after window`() {
        listOf(0L, 30_000L).forEach { elapsed ->
            val r =
                row(
                    CapabilityProbeEvaluator.evaluate(
                        caps(measurements = 0),
                        evidence(elapsedMs = elapsed),
                    ),
                    CapabilityKey.MEASUREMENTS,
                )
            assertEquals(CapabilityState.UNSUPPORTED, r.declared)
            assertEquals(ProbeOutcome.NOT_APPLICABLE, r.observed)
            assertEquals(ProbeDiagnostic.DECLARED_UNSUPPORTED, r.diagnostic)
        }
    }

    @Test
    fun `unsupported but seen is OBSERVED with unknown-observed diagnostic`() {
        val r =
            row(
                CapabilityProbeEvaluator.evaluate(
                    caps(measurements = 0),
                    evidence(measurementsSeen = true),
                ),
                CapabilityKey.MEASUREMENTS,
            )
        assertEquals(ProbeOutcome.OBSERVED, r.observed)
        assertEquals(ProbeDiagnostic.DECLARED_UNKNOWN_OBSERVED, r.diagnostic)
    }

    @Test
    fun `null capabilities treat declared as UNKNOWN`() {
        val r =
            row(
                CapabilityProbeEvaluator.evaluate(
                    capabilities = null,
                    evidence = evidence(measurementsSeen = true),
                ),
                CapabilityKey.MEASUREMENTS,
            )
        assertEquals(CapabilityState.UNKNOWN, r.declared)
        assertEquals(ProbeOutcome.OBSERVED, r.observed)
        assertEquals(ProbeDiagnostic.DECLARED_UNKNOWN_OBSERVED, r.diagnostic)
    }

    @Test
    fun `unknown declared observing and not observed`() {
        val observing =
            row(
                CapabilityProbeEvaluator.evaluate(
                    caps(measurements = null),
                    evidence(elapsedMs = 1_000),
                ),
                CapabilityKey.MEASUREMENTS,
            )
        assertEquals(ProbeOutcome.OBSERVING, observing.observed)
        assertEquals(ProbeDiagnostic.DECLARED_UNKNOWN_OBSERVING, observing.diagnostic)

        val notObs =
            row(
                CapabilityProbeEvaluator.evaluate(
                    caps(measurements = -1),
                    evidence(elapsedMs = 30_000),
                ),
                CapabilityKey.MEASUREMENTS,
            )
        assertEquals(ProbeOutcome.NOT_OBSERVED, notObs.observed)
        assertEquals(ProbeDiagnostic.DECLARED_UNKNOWN_NOT_OBSERVED, notObs.diagnostic)
    }

    @Test
    fun `nav and antenna keys use their own seen flags`() {
        val rows =
            CapabilityProbeEvaluator.evaluate(
                caps(),
                evidence(navSeen = true, antennaSeen = false, elapsedMs = 30_000),
            )
        assertEquals(ProbeOutcome.OBSERVED, row(rows, CapabilityKey.NAVIGATION_MESSAGES).observed)
        assertEquals(ProbeOutcome.NOT_OBSERVED, row(rows, CapabilityKey.ANTENNA_INFO).observed)
    }

    @Test
    fun `hasMeasurementEvidence true when any measurement field present`() {
        assertTrue(makeSatellite(measurementState = 1).hasMeasurementEvidence())
        assertTrue(makeSatellite(measurementCn0DbHz = 35.0).hasMeasurementEvidence())
        assertTrue(makeSatellite(pseudorangeRateMetersPerSecond = 100.0).hasMeasurementEvidence())
        assertTrue(makeSatellite(accumulatedDeltaRangeMeters = 1.0).hasMeasurementEvidence())
    }

    @Test
    fun `hasMeasurementEvidence false when only status cn0 present`() {
        assertFalse(makeSatellite().hasMeasurementEvidence())
        assertFalse(listOf(makeSatellite()).anyMeasurementEvidence())
        assertTrue(listOf(makeSatellite(), makeSatellite(measurementState = 1)).anyMeasurementEvidence())
    }
}
