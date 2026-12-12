package com.example.gpstest.data.local

import android.content.Context
import com.example.gpstest.domain.model.SatelliteHistorySnapshot
import com.example.gpstest.domain.util.HistoryCsvExporter

object HistoryExportHelper {
    private val format = FileExportFormat("gps_history", "csv", "text/csv")

    suspend fun shareCsv(
        context: Context,
        snapshots: List<SatelliteHistorySnapshot>,
        chooserTitle: String,
    ): FileShareResult =
        FileShareExporter.share(context, format, chooserTitle, { snapshots.takeIf { it.isNotEmpty() } }) { data, writer ->
            writer.write(HistoryCsvExporter.toCsv(data))
        }
}
