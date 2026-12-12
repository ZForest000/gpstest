package com.example.gpstest.data.local

import com.example.gpstest.domain.model.SatelliteHistorySnapshot
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class SatelliteHistoryDataStoreTest {
    @Test
    fun `absent payload and valid empty array are distinguished from malformed arrays`() {
        assertEquals(LegacySatelliteHistory.Decoded(emptyList(), false), decodeLegacySatelliteHistory(null, false))
        assertEquals(LegacySatelliteHistory.Decoded(emptyList(), true), decodeLegacySatelliteHistory("[]", true))
        for (malformed in listOf("", "[", "{}", "null")) {
            assertSame(LegacySatelliteHistory.Corrupt, decodeLegacySatelliteHistory(malformed, true))
        }
    }

    @Test
    fun `valid envelope with corrupt embedded satellite data is not a successful decode`() {
        val invalidEntries = SatelliteHistorySnapshot.EMPTY.copy(entriesJson = "broken")
        val good = SatelliteHistorySnapshot.EMPTY.copy(timestamp = 100L)

        assertSame(LegacySatelliteHistory.Corrupt, decodeLegacySatelliteHistory(encode(good, invalidEntries), false))
        assertEquals(LegacySatelliteHistory.Decoded(listOf(good), false), decodeLegacySatelliteHistory(encode(good), false))
    }

    @Test
    fun `satellite entry for a different snapshot is rejected`() {
        val wrongTimestamp =
            SatelliteHistorySnapshot.EMPTY.copy(
                timestamp = 123L,
                entriesJson =
                    """[{"timestamp":12,"svid":7,"constellationName":"GPS","cn0DbHz":30,"usedInFix":true}]""",
            )

        assertSame(LegacySatelliteHistory.Corrupt, decodeLegacySatelliteHistory(encode(wrongTimestamp), false))
    }

    private fun encode(vararg snapshots: SatelliteHistorySnapshot): String = Json.encodeToString(ListSerializer(SatelliteHistorySnapshot.serializer()), snapshots.toList())
}
