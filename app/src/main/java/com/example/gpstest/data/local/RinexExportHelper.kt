package com.example.gpstest.data.local

import android.content.Context
import com.example.gpstest.domain.export.RinexEpoch
import com.example.gpstest.domain.export.RinexHeader
import com.example.gpstest.domain.export.RinexWriter
import com.example.gpstest.domain.model.LocationInfo
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

object RinexExportHelper {
    private val format = FileExportFormat("gnss", "obs", "application/octet-stream", Charsets.US_ASCII)

    suspend fun share(
        context: Context,
        getEpochs: () -> List<RinexEpoch>,
        location: LocationInfo?,
        chooserTitle: String,
    ): FileShareResult =
        FileShareExporter.share(context, format, chooserTitle, { getEpochs().takeIf(RinexWriter::hasSupportedObservations) }) { epochs, writer ->
            RinexWriter.writeTo(
                output = writer,
                header = RinexHeader(approximatePositionXyz = location?.toEcef()),
                epochs = epochs,
            )
        }

    private fun LocationInfo.toEcef(): DoubleArray {
        val a = 6_378_137.0
        val e2 = 6.69437999014e-3
        val lat = Math.toRadians(latitude)
        val lon = Math.toRadians(longitude)
        val n = a / sqrt(1 - e2 * sin(lat) * sin(lat))
        return doubleArrayOf(
            (n + altitude) * cos(lat) * cos(lon),
            (n + altitude) * cos(lat) * sin(lon),
            (n * (1 - e2) + altitude) * sin(lat),
        )
    }
}
