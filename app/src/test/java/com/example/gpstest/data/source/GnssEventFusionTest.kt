package com.example.gpstest.data.source

import com.example.gpstest.domain.model.Constellation
import com.example.gpstest.domain.model.DumpsysGnssData
import com.example.gpstest.domain.model.GnssClockData
import com.example.gpstest.domain.model.GnssSatellite
import com.example.gpstest.domain.model.LocationInfo
import com.example.gpstest.domain.model.PseudorangeStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

class GnssEventFusionTest {
    @Test
    fun `fusion module is available without Android runtime`() {
        val fusionClass = Class.forName("com.example.gpstest.data.source.GnssEventFusion")

        assertNotNull(fusionClass.getDeclaredConstructor().newInstance())
    }

    @Test
    fun `measurements enrich the latest matching satellite and clock`() {
        val fusion = GnssEventFusion()
        val satellite = makeSatellite()
        val clock = makeClock()

        fusion.onEvent(GnssAcquisitionEvent.SatelliteStatus(listOf(satellite)))
        val result =
            fusion.onEvent(
                GnssAcquisitionEvent.Measurements(
                    clock = clock,
                    extrasBySatellite =
                        mapOf(
                            GnssSatelliteKey(1, satellite.svid) to
                                GnssMeasurementExtras(carrierCycles = 42L, dopplerShiftHz = 12.5),
                        ),
                ),
            )

        assertEquals(clock, result?.clock)
        assertEquals(42L, result?.satellites?.single()?.carrierCycles)
        assertEquals(12.5, result?.satellites?.single()?.dopplerShiftHz)
    }

    @Test
    fun `new measurement batch replaces measurements absent from the latest batch`() {
        val fusion = GnssEventFusion()
        val satellite = makeSatellite()

        fusion.onEvent(
            GnssAcquisitionEvent.Measurements(
                clock = makeClock(),
                extrasBySatellite = mapOf(GnssSatelliteKey(1, satellite.svid) to GnssMeasurementExtras(dopplerShiftHz = 8.0)),
            ),
        )
        fusion.onEvent(GnssAcquisitionEvent.SatelliteStatus(listOf(satellite)))
        val result = fusion.onEvent(GnssAcquisitionEvent.Measurements(makeClock(), emptyMap()))

        assertNull(result?.satellites?.single()?.dopplerShiftHz)
    }

    @Test
    fun `pressure is retained for the next location but does not emit data by itself`() {
        val fusion = GnssEventFusion()
        val location = makeLocation()

        assertNull(fusion.onEvent(GnssAcquisitionEvent.Pressure(pressure = 1000f, barometricAltitude = 111.0)))
        val result = fusion.onEvent(GnssAcquisitionEvent.Location(location))

        assertEquals(1000f, result?.location?.pressure)
        assertEquals(111.0, result?.location?.barometricAltitude)
    }

    @Test
    fun `dumpsys update emits the latest data snapshot`() {
        val fusion = GnssEventFusion()
        val satellite = makeSatellite()
        val dumpsys = DumpsysGnssData(avgBasebandCn0 = 31f, measurementCount = 7, usedInFixConstellations = listOf("GPS"))

        fusion.onEvent(GnssAcquisitionEvent.SatelliteStatus(listOf(satellite)))
        val result = fusion.onEvent(GnssAcquisitionEvent.Dumpsys(dumpsys))

        assertEquals(listOf(satellite), result?.satellites)
        assertEquals(dumpsys, result?.dumpsysData)
    }

    @Test
    fun `a new fusion does not retain a previous sessions measurements`() {
        val satellite = makeSatellite()
        val firstSession = GnssEventFusion()

        firstSession.onEvent(
            GnssAcquisitionEvent.Measurements(
                clock = makeClock(),
                extrasBySatellite = mapOf(GnssSatelliteKey(1, satellite.svid) to GnssMeasurementExtras(carrierCycles = 42L)),
            ),
        )
        firstSession.onEvent(GnssAcquisitionEvent.SatelliteStatus(listOf(satellite)))

        val freshSession = GnssEventFusion()
        val result = freshSession.onEvent(GnssAcquisitionEvent.SatelliteStatus(listOf(satellite)))

        assertNull(result?.satellites?.single()?.carrierCycles)
    }

    @Test
    fun frequencyAndCodeArePreservedRegardlessOfDeliveryOrder() {
        val l1 = makeSatellite().copy(carrierFrequencyHz = 1_575_420_000f)
        val l5 = l1.copy(carrierFrequencyHz = 1_176_450_000f)
        val pairs =
            listOf(
                GnssSatelliteKey(1, 3, l1.carrierFrequencyHz, "C") to GnssMeasurementExtras(dopplerShiftHz = 7.0),
                GnssSatelliteKey(1, 3, l5.carrierFrequencyHz, "Q") to GnssMeasurementExtras(dopplerShiftHz = 11.0),
            )
        for (ordered in listOf(pairs, pairs.reversed())) {
            val fusion = GnssEventFusion()
            fusion.onEvent(GnssAcquisitionEvent.SatelliteStatus(listOf(l1, l5)))
            val update = fusion.accept(GnssAcquisitionEvent.Measurements(makeClock(), ordered.toMap()))
            val signals = requireNotNull(update.snapshot).satellites
            assertEquals(listOf(7.0, 11.0), signals.map { it.dopplerShiftHz })
            assertEquals(listOf("C", "Q"), signals.map { it.signalCode })
            assertEquals(
                2,
                update.epoch
                    ?.data
                    ?.satellites
                    ?.size,
            )
            val one = fusion.accept(GnssAcquisitionEvent.Measurements(makeClock(), mapOf(pairs.first())))
            assertEquals(listOf(7.0, null), one.snapshot?.satellites?.map { it.dopplerShiftHz })
            val unknown =
                fusion.accept(
                    GnssAcquisitionEvent.Measurements(makeClock(), mapOf(GnssSatelliteKey(1, 3) to pairs.first().second)),
                )
            assertEquals(listOf(null, null), unknown.snapshot?.satellites?.map { it.dopplerShiftHz })
            assertNull(
                unknown.epoch
                    ?.data
                    ?.satellites
                    ?.single()
                    ?.carrierFrequencyHz,
            )
        }
    }

    @Test
    fun multipleCodesOnOneBandAreNotArbitrarilyMergedIntoStatus() {
        val fusion = GnssEventFusion()
        val sat = makeSatellite().copy(carrierFrequencyHz = 1_575_420_000f)
        fusion.onEvent(GnssAcquisitionEvent.SatelliteStatus(listOf(sat)))
        val batch =
            GnssAcquisitionEvent.Measurements(
                makeClock(),
                mapOf(
                    sat.signalId.copy(signalCode = "C") to GnssMeasurementExtras(dopplerShiftHz = 4.0),
                    sat.signalId.copy(signalCode = "L") to GnssMeasurementExtras(dopplerShiftHz = 6.0),
                ),
            )
        val result = fusion.accept(batch)
        assertNull(
            result.snapshot
                ?.satellites
                ?.single()
                ?.dopplerShiftHz,
        )
        assertEquals(
            listOf(4.0, 6.0),
            result.epoch
                ?.data
                ?.satellites
                ?.map { it.dopplerShiftHz },
        )
    }

    @Test
    fun receiverTimeUsesIntegerPrecisionAndNeverExtrapolatesAcrossClockReset() {
        val fusion = GnssEventFusion()
        val clock =
            makeClock().copy(
                timeNanos = 20_000_000_123L,
                fullBiasNanos = -1_400_000_000_000_000_000L,
                leapSecond = 18,
                biasNanos = 3.0,
            )
        val receipt = Instant.parse("2026-01-02T03:04:05Z")
        val event = GnssAcquisitionEvent.Measurements(clock, emptyMap(), receipt)
        val first = requireNotNull(fusion.accept(event).epoch)
        assertEquals(Instant.ofEpochSecond(315_964_800L + 1_400_000_002L, 120L), first.timestampUtc)
        assertEquals(false, first.usedArrivalTime)
        assertEquals(false, first.clockReset)
        val reset = clock.copy(timeNanos = 1L, hardwareClockDiscontinuityCount = 1, leapSecond = null)
        val after = requireNotNull(fusion.accept(event.copy(clock = reset)).epoch)
        assertEquals(receipt, after.timestampUtc)
        assertEquals(true, after.usedArrivalTime)
        assertEquals(true, after.clockReset)
        assertNull(fusion.accept(GnssAcquisitionEvent.Location(makeLocation())).epoch)
    }

    private fun makeSatellite() =
        GnssSatellite(
            svid = 3,
            constellation = Constellation.GPS,
            rawConstellationType = 1,
            cn0DbHz = 30f,
            azimuthDegrees = 90f,
            elevationDegrees = 40f,
            hasAlmanac = true,
            hasEphemeris = true,
            usedInFix = true,
            carrierFrequencyHz = null,
            carrierCycles = null,
            dopplerShiftHz = null,
            timeNanos = 1L,
            pseudorangeStatus = PseudorangeStatus.MISSING_MEASUREMENT,
        )

    private fun makeClock() =
        GnssClockData(
            timeNanos = 10L,
            biasNanos = null,
            fullBiasNanos = null,
            driftNanosPerSecond = null,
            biasUncertaintyNanos = null,
            driftUncertaintyNanosPerSecond = null,
            hardwareClockDiscontinuityCount = 0,
        )

    private fun makeLocation() =
        LocationInfo(
            latitude = 1.0,
            longitude = 2.0,
            altitude = 3.0,
            accuracy = 4f,
            speed = 5f,
            bearing = 6f,
            timestamp = 7L,
        )
}
