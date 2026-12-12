package com.example.gpstest.data.source

import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GnssPlatformSourceImplTest {
    @Test
    fun `unknown codes and malformed carrier frequencies do not identify a signal`() {
        assertEquals("C", normalizeGnssSignalCode(" c "))
        assertEquals("Q", normalizeGnssSignalCode("Q"))
        for (code in listOf(null, "", " ", "UNKNOWN", "C1", "?")) {
            assertNull(normalizeGnssSignalCode(code))
        }
        assertEquals(1_575_420_000f, normalizeGnssCarrierFrequency(1_575_420_000f))
        for (frequency in listOf(null, Float.NaN, Float.POSITIVE_INFINITY, 0f, -1f)) {
            assertNull(normalizeGnssCarrierFrequency(frequency))
        }
    }

    @Test
    fun `full callback buffer drains its prefix then fails instead of silently losing a measurement`() =
        runTest {
            val received = mutableListOf<Int>()
            var closed = false
            val flow =
                callbackFlow {
                    repeat(10) { trySendRequired(it, "GNSS measurements") }
                    awaitClose { closed = true }
                }.buffer(1)
            val error = runCatching { flow.collect { received += it } }.exceptionOrNull()

            assertTrue(error is IllegalStateException)
            assertTrue(error?.message.orEmpty().contains("GNSS measurements"))
            assertTrue(received.isNotEmpty())
            assertTrue(received.size < 10)
            assertEquals(received.indices.toList(), received)
            assertTrue(closed)
        }

    @Test
    fun `late callback after normal closure does not manufacture buffer failure`() =
        runTest {
            val received = mutableListOf<Int>()
            val flow =
                callbackFlow {
                    close()
                    trySendRequired(1, "GNSS navigation messages")
                    awaitClose()
                }
            flow.collect { received += it }
            assertTrue(received.isEmpty())
        }
}
