package com.example.gpstest.data.local

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.Writer
import java.nio.charset.Charset
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class FileShareResult {
    SHARED,
    NO_DATA,
    PREPARATION_FAILED,
    LAUNCH_FAILED,
}

internal data class FileExportFormat(
    val prefix: String,
    val extension: String,
    val mimeType: String,
    val charset: Charset = Charsets.UTF_8,
)

/** Owns file creation and cleanup for the shared cache/provider directory. */
internal class ExportFileCache(
    private val directory: File,
    private val now: () -> Date = { Date() },
) {
    fun <T : Any> write(
        format: FileExportFormat,
        load: () -> T?,
        encode: (T, Writer) -> Unit,
    ): File? {
        val payload = load() ?: return null
        if (!directory.mkdirs() && !directory.isDirectory) {
            throw IOException("Export cache directory is unavailable")
        }
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(now())
        // Distinct files prevent a later share from changing an earlier recipient's content.
        val file = File.createTempFile("${format.prefix}_${stamp}_", ".${format.extension}", directory)
        var complete = false
        try {
            file.bufferedWriter(format.charset).use { writer -> encode(payload, writer) }
            complete = true
            return file
        } finally {
            if (!complete) file.delete()
        }
    }
}

/** Runs encoding, cache writes and URI preparation off Main, then opens Android's chooser. */
internal object FileShareExporter {
    suspend fun <T : Any> share(
        context: Context,
        format: FileExportFormat,
        chooserTitle: String,
        load: () -> T?,
        prepareUri: (File) -> Uri = { file -> FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file) },
        launchChooser: (Uri, String) -> Unit = { uri, fileName ->
            context.startActivity(createChooser(uri, format.mimeType, fileName, chooserTitle))
        },
        encode: (T, Writer) -> Unit,
    ): FileShareResult {
        var preparedFile: File? = null
        var shared = false
        try {
            val uri =
                try {
                    withContext(Dispatchers.IO) {
                        val file =
                            ExportFileCache(File(context.cacheDir, "exports")).write(format, load, encode)
                                ?: return@withContext null
                        preparedFile = file
                        prepareUri(file)
                    } ?: return FileShareResult.NO_DATA
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    return FileShareResult.PREPARATION_FAILED
                }

            return try {
                withContext(Dispatchers.Main.immediate) {
                    val file = checkNotNull(preparedFile)
                    launchChooser(uri, file.name)
                    shared = true
                    FileShareResult.SHARED
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                FileShareResult.LAUNCH_FAILED
            }
        } finally {
            val file = preparedFile
            if (!shared && file != null) {
                withContext(NonCancellable + Dispatchers.IO) {
                    // Cleanup must never hide cancellation or the original share failure.
                    runCatching { file.delete() }
                }
            }
        }
    }

    private fun createChooser(
        uri: Uri,
        mimeType: String,
        fileName: String,
        title: String,
    ): Intent {
        val target =
            Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, fileName)
                clipData = ClipData.newRawUri(fileName, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        return Intent.createChooser(target, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
