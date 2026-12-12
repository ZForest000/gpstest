package com.example.gpstest.data.local

import android.content.Context
import android.net.Uri
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.Date

class ExportFileCacheTest {
    @get:Rule val temp = TemporaryFolder()

    private val csvFormat = FileExportFormat("gps_history", "csv", "text/csv")

    @Test
    fun `identical timestamps keep shares isolated and preserve UTF8`() {
        val cache = ExportFileCache(File(temp.root, "exports")) { Date(0L) }

        val first = requireNotNull(cache.write(csvFormat, { "经度" }) { data, writer -> writer.write(data) })
        val second = requireNotNull(cache.write(csvFormat, { "纬度" }) { data, writer -> writer.write(data) })

        assertNotEquals(first, second)
        assertTrue(first.name.startsWith("gps_history_"))
        assertEquals("csv", first.extension)
        assertEquals("经度", first.readText(Charsets.UTF_8))
        assertEquals("纬度", second.readText(Charsets.UTF_8))
    }

    @Test
    fun `no data avoids writing even an export directory`() {
        val dir = File(temp.root, "exports")
        assertNull(ExportFileCache(dir).write<String>(csvFormat, { null }) { _, _ -> error("Encoded absent data") })
        assertTrue(!dir.exists())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun missingShareTargetCleansPreparedFileAndDoesNotEncodeOnMain() =
        runTest {
            val context = mockk<Context>()
            every { context.cacheDir } returns temp.root
            val uri = mockk<Uri>()
            val main = Thread.currentThread()
            Dispatchers.setMain(StandardTestDispatcher(testScheduler))
            try {
                val outcome =
                    FileShareExporter.share(
                        context = context,
                        format = csvFormat,
                        chooserTitle = "Share",
                        load = { "row" },
                        prepareUri = { file ->
                            assertNotEquals(main, Thread.currentThread())
                            assertEquals("row", file.readText())
                            uri
                        },
                        launchChooser = { _, _ ->
                            assertEquals(main, Thread.currentThread())
                            throw IllegalStateException("No share target")
                        },
                    ) { row, writer ->
                        assertNotEquals(main, Thread.currentThread())
                        writer.write(row)
                    }
                assertEquals(FileShareResult.LAUNCH_FAILED, outcome)
                assertEquals(0, File(temp.root, "exports").listFiles().orEmpty().size)
            } finally {
                Dispatchers.resetMain()
            }
        }

    @Test
    fun `encoding exception removes partly written file`() {
        val dir = temp.newFolder("exports")
        val cache = ExportFileCache(dir)

        assertThrows(IOException::class.java) {
            cache.write(csvFormat, { "first row" }) { data, writer ->
                writer.write(data)
                throw IOException("Synthetic encoding failure")
            }
        }
        assertEquals(0, dir.listFiles().orEmpty().size)
    }
}
