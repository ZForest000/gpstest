package com.example.gpstest.data.local

import android.content.Context
import com.example.gpstest.domain.model.NmeaSentence

object NmeaExportHelper {
    private val format = FileExportFormat("nmea", "nmea", "text/plain")

    suspend fun shareNmea(
        context: Context,
        sentences: List<NmeaSentence>,
        chooserTitle: String,
    ): FileShareResult =
        FileShareExporter.share(context, format, chooserTitle, { sentences.takeIf { it.isNotEmpty() } }) { data, writer ->
            data.forEachIndexed { index, sentence ->
                if (index != 0) writer.write("\n")
                writer.write(sentence.message)
            }
        }
}
