package com.example.gpstest.domain.ephemeris

import com.example.gpstest.domain.model.Constellation
import com.example.gpstest.domain.model.GnssClockData
import com.example.gpstest.domain.model.GnssSatellite
import com.example.gpstest.domain.model.PseudorangeStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class GpsPositionObservationBuilderTest {
    @Test
    fun `builds corrected GPS observation from valid pseudorange and ephemeris`() {
        val ephemeris = testEphemeris()
        val clock = GnssClockData(100_000_000_000_000L, 0.0, 0L, null, null, null, 0)
        val satellite = testSatellite().copy(pseudorangeMeters = 20_000_000.0, pseudorangeUncertaintyMeters = 3.0)

        val observation = GpsPositionObservationBuilder.build(clock, listOf(satellite), mapOf(1 to ephemeris)).single()

        assertEquals(20_000_000.0, observation.pseudorangeMeters, 10.0)
        assertEquals(3.0, observation.uncertaintyMeters, 0.0)
        assertNotNull(observation.satellitePosition)
    }

    @Test
    fun `reports missing ephemeris SVIDs separately from valid pseudoranges`() {
        val clock = GnssClockData(100_000_000_000_000L, 0.0, 0L, null, null, null, 0)
        val satellite = testSatellite().copy(pseudorangeMeters = 20_000_000.0, pseudorangeUncertaintyMeters = 3.0)

        val result = GpsPositionObservationBuilder.analyze(clock, listOf(satellite), emptyMap())

        assertEquals(1, result.gpsSatelliteCount)
        assertEquals(1, result.validPseudorangeCount)
        assertEquals(listOf(1), result.missingEphemerisSvids)
        assertEquals(0, result.observations.size)
    }

    @Test
    fun `not every GPS frequency or L1 code is C A`() {
        val clock = GnssClockData(100_000_000_000_000L, 0.0, 0L, null, null, null, 0)
        val ca = testSatellite().copy(pseudorangeMeters = 20_000_000.0, pseudorangeUncertaintyMeters = 4.0)
        val observations =
            listOf(
                ca.copy(carrierFrequencyHz = 1_176_450_000f, signalCode = "X", pseudorangeUncertaintyMeters = 0.5),
                ca.copy(signalCode = null, pseudorangeUncertaintyMeters = 1.0),
                ca.copy(carrierFrequencyHz = null, pseudorangeUncertaintyMeters = 1.5),
                ca.copy(signalCode = "M", pseudorangeUncertaintyMeters = 2.0),
                ca,
                ca.copy(pseudorangeMeters = 20_000_001.0, pseudorangeUncertaintyMeters = 3.0),
            )
        val ephemerides = mapOf(1 to testEphemeris())
        val result = GpsPositionObservationBuilder.analyze(clock, observations, ephemerides)

        assertEquals(1, result.gpsSatelliteCount)
        assertEquals(1, result.validPseudorangeCount)
        assertEquals(3.0, result.observations.single().uncertaintyMeters, 0.0)
        assertEquals(result, GpsPositionObservationBuilder.analyze(clock, observations.reversed(), ephemerides))
    }

    @Test
    fun `an old cache arriving after LNAV cannot replace current live ephemeris`() {
        val week = 2_300
        val gpsSeconds = week * 604_800.0 + 100_000.0
        val live = testEphemeris().copy(weekNumber = week % 1024)
        val stale = live.copy(weekNumber = week - 1, af0Seconds = 0.03)
        val olderButStillValid = stale.copy(weekNumber = week, toeSeconds = 96_000.0, tocSeconds = 96_000.0)
        val sameEpochFromExternal = live.copy(weekNumber = week, af0Seconds = 0.01)

        assertEquals(live, GpsEphemerisSelection.select(gpsSeconds, listOf(live), listOf(stale, olderButStillValid)))
        assertEquals(live, GpsEphemerisSelection.select(gpsSeconds, listOf(live), listOf(sameEpochFromExternal)))
        assertNull(GpsEphemerisSelection.select(gpsSeconds, emptyList(), listOf(stale)))
        assertEquals(olderButStillValid, GpsEphemerisSelection.select(gpsSeconds, emptyList(), listOf(stale, olderButStillValid)))
    }

    @Test
    fun `ephemeris spans GPS week rollover without accepting the wrong week`() {
        val week = 2_048
        val gpsSeconds = week * 604_800.0 + 10.0
        val live = testEphemeris().copy(weekNumber = 1_023, toeSeconds = 604_780.0, tocSeconds = 5.0)
        val external = live.copy(weekNumber = week - 1)
        val invalidClockReference = external.copy(tocSeconds = 7_300.0)

        assertEquals(live, GpsEphemerisSelection.select(gpsSeconds, listOf(live), listOf(external)))
        assertEquals(external, GpsEphemerisSelection.select(gpsSeconds, emptyList(), listOf(external)))
        assertNull(GpsEphemerisSelection.select(gpsSeconds, emptyList(), listOf(invalidClockReference)))
    }

    @Test
    fun `does not solve with expired orbit even when clock reference is current`() {
        val clock = GnssClockData(100_000_000_000_000L, 0.0, 0L, null, null, null, 0)
        val satellite = testSatellite().copy(pseudorangeMeters = 20_000_000.0)
        val expired = testEphemeris().copy(toeSeconds = 90_000.0)
        val result = GpsPositionObservationBuilder.analyze(clock, listOf(satellite), mapOf(1 to expired))

        assertEquals(1, result.validPseudorangeCount)
        assertEquals(0, result.loadedEphemerisCount)
        assertEquals(listOf(1), result.missingEphemerisSvids)
        assertEquals(emptyList<Any>(), result.observations)
    }

    private fun testEphemeris() = GpsBroadcastEphemeris(1, 0, 100_000.0, 100_000.0, 5153.7954775, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, GpsSatellitePropagator.EARTH_ROTATION_RATE, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)

    private fun testSatellite() = GnssSatellite(1, Constellation.GPS, 1, 40f, 0f, 45f, true, true, true, 1_575_420_000f, null, null, 0L, pseudorangeStatus = PseudorangeStatus.AVAILABLE, signalCode = "C")
}
