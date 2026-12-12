package com.example.gpstest.viewmodel

import com.example.gpstest.data.local.ExternalEphemerisSource
import com.example.gpstest.data.local.ExternalGpsEphemerisProvider
import com.example.gpstest.data.local.ExternalGpsEphemerisResult
import com.example.gpstest.domain.ephemeris.GpsLnavEphemerisParser
import com.example.gpstest.domain.model.Constellation
import com.example.gpstest.domain.model.GnssClockData
import com.example.gpstest.domain.model.GnssData
import com.example.gpstest.domain.model.GnssSatellite
import com.example.gpstest.domain.model.NavigationMessageFrame
import com.example.gpstest.domain.model.PositionSolutionStatus
import com.example.gpstest.domain.model.PseudorangeStatus
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import kotlin.coroutines.CoroutineContext

@OptIn(ExperimentalCoroutinesApi::class)
class PositioningSessionTest {
    @Test
    fun `once per epoch and resets all published positioning state`() =
        runTest {
            val session = PositioningSession(null, dispatcher = StandardTestDispatcher(testScheduler))

            repeat(3) { session.onEpoch(GnssData(emptyList())) }

            assertEquals(3L, session.processedEpochCount.value)
            assertEquals(PositionSolutionStatus.INSUFFICIENT_OBSERVATIONS, session.localPositionSolution.value?.status)

            session.reset()

            assertEquals(0L, session.processedEpochCount.value)
            assertNull(session.localPositionSolution.value)
            assertNull(session.localPositionDiagnostics.value)
        }

    @Test
    fun `an in-flight old epoch does not publish after session reset`() =
        runTest {
            val computeDispatcher = QueuedDispatcher()
            val session = PositioningSession(null, dispatcher = computeDispatcher)
            val pending = launch { session.onEpoch(GnssData(emptyList())) }
            runCurrent()

            session.reset()
            computeDispatcher.runNext()
            runCurrent()
            pending.join()

            assertEquals(0L, session.processedEpochCount.value)
            assertNull(session.localPositionSolution.value)
        }

    @Test
    fun `a provider failure is observable and retried without failing the session`() =
        runTest {
            var loads = 0
            val provider =
                object : ExternalGpsEphemerisProvider {
                    override fun load(now: Instant): ExternalGpsEphemerisResult {
                        loads++
                        error("temporarily unavailable")
                    }
                }
            val session = PositioningSession(provider, ioDispatcher = StandardTestDispatcher(testScheduler))
            backgroundScope.launch { session.refreshExternalEphemerides() }
            runCurrent()
            assertEquals(1, loads)
            assertEquals(ExternalEphemerisSource.UNAVAILABLE, session.externalEphemerisResult.value?.source)

            advanceTimeBy(6 * 60 * 60 * 1000L)
            runCurrent()

            assertEquals(2, loads)
        }

    @Test
    fun `a late external refresh cannot overwrite live LNAV for an observed epoch`() =
        runTest {
            val ioDispatcher = QueuedDispatcher()
            val week = 2_300
            val subframe1 = encodeFields(61 to (10 to (week % 1024)), 219 to (16 to 6_250))
            val sqrtABits = 2_702_073_740L
            val subframe2 =
                encodeFields(
                    227 to (8 to (sqrtABits ushr 24).toInt()),
                    241 to (24 to (sqrtABits and 0xFF_FFFF).toInt()),
                    271 to (16 to 6_250),
                )
            val subframe3 = ByteArray(40)
            val live = checkNotNull(GpsLnavEphemerisParser.parse(1, subframe1, subframe2, subframe3))
            val old = live.copy(weekNumber = week - 1, af0Seconds = 0.01)
            val provider =
                object : ExternalGpsEphemerisProvider {
                    override fun load(now: Instant): ExternalGpsEphemerisResult = ExternalGpsEphemerisResult(listOf(old), ExternalEphemerisSource.CACHE)
                }
            val session =
                PositioningSession(provider, dispatcher = StandardTestDispatcher(testScheduler), ioDispatcher = ioDispatcher)
            backgroundScope.launch { session.refreshExternalEphemerides() }
            runCurrent()

            listOf(subframe1, subframe2, subframe3).forEachIndexed { index, bits ->
                session.onNavigationMessage(
                    NavigationMessageFrame(Constellation.GPS, 1, 0x0101, 1, -1, index + 1, bits, index.toLong()),
                )
            }
            val satellite =
                GnssSatellite(
                    1,
                    Constellation.GPS,
                    1,
                    32f,
                    0f,
                    0f,
                    false,
                    false,
                    false,
                    1_575_420_000f,
                    null,
                    null,
                    0L,
                    pseudorangeMeters = 20_000_000.0,
                    pseudorangeStatus = PseudorangeStatus.AVAILABLE,
                    signalCode = "C",
                )
            val timeNanos = (week * 604_800L + 100_000L) * 1_000_000_000L
            val clock = GnssClockData(timeNanos, 0.0, 0L, null, null, null, 0)
            val epoch = GnssData(listOf(satellite), clock = clock)

            session.onEpoch(epoch)
            val before =
                session.localPositionDiagnostics.value
                    ?.observations
                    ?.single()
            checkNotNull(before)
            ioDispatcher.runNext()
            runCurrent()
            assertEquals(ExternalEphemerisSource.CACHE, session.externalEphemerisResult.value?.source)

            session.onEpoch(epoch)
            assertEquals(
                before,
                session.localPositionDiagnostics.value
                    ?.observations
                    ?.single(),
            )
        }

    private fun encodeFields(vararg fields: Pair<Int, Pair<Int, Int>>): ByteArray =
        ByteArray(40).apply {
            fields.forEach { (bit, field) ->
                val (length, value) = field
                repeat(length) { index ->
                    val logical = bit + index - 1
                    val physical = logical / 30 * 32 + 2 + logical % 30
                    val mask = (value ushr (length - 1 - index) and 1) shl (7 - physical % 8)
                    this[physical / 8] = (this[physical / 8].toInt() or mask).toByte()
                }
            }
        }

    private class QueuedDispatcher : CoroutineDispatcher() {
        private val queue = ArrayDeque<Runnable>()

        override fun dispatch(
            context: CoroutineContext,
            block: Runnable,
        ) {
            queue.addLast(block)
        }

        fun runNext() = queue.removeFirst().run()
    }
}
