package com.personal.videosaver.data

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ImageDownloaderTest {
    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var downloader: ImageDownloader
    private lateinit var dir: java.io.File

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        dir = temp.newFolder("images")
        downloader = ImageDownloader(dir, ActiveCallTracker(), OkHttpClient.Builder().build())
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun jpegBytes(): ByteArray =
        byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 16) +
            "JFIF".toByteArray() + ByteArray(64) { it.toByte() }

    private fun pngBytes(): ByteArray =
        byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        ) + ByteArray(48) { it.toByte() }

    @Test
    fun downloadsImageAndSniffsRealFormat() = runBlocking {
        val bytes = jpegBytes()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "image/webp") // Wrong header: bytes decide the real suffix.
                .setBody(Buffer().write(bytes)),
        )
        val item = ImageItem(3, listOf(server.url("/gallery").toString()))

        val result = downloader.download("task-1", item)

        assertArrayEquals(bytes, result.file.readBytes())
        assertEquals("image/jpeg", result.mimeType)
        assertEquals("jpg", result.extension)
        val request = server.takeRequest()
        assertEquals("https://www.douyin.com/", request.getHeader("Referer"))
        assertTrue(request.getHeader("Accept").orEmpty().contains("image/"))
    }

    @Test
    fun htmlChallengeFallsBackToNextCleanCandidate() = runBlocking {
        val bytes = pngBytes()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/html")
                .setBody("<html>challenge</html>"),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "image/png")
                .setBody(Buffer().write(bytes)),
        )
        val item = ImageItem(
            0,
            listOf(server.url("/blocked").toString(), server.url("/good.png").toString()),
        )

        val result = downloader.download("task-2", item)

        assertEquals("image/png", result.mimeType)
        assertEquals("png", result.extension)
        assertArrayEquals(bytes, result.file.readBytes())
        assertEquals(2, server.requestCount)
    }

    @Test
    fun unknownBytesAreRejectedAndTempFilesCleaned() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "application/octet-stream")
                .setBody("not an image at all"),
        )
        val item = ImageItem(0, listOf(server.url("/not-image").toString()))
        try {
            downloader.download("task-3", item)
            fail("Expected UserFacingException")
        } catch (e: UserFacingException) {
            assertTrue(e.message.orEmpty().contains("可识别"))
        }
        downloader.cleanupTask("task-3")
        assertTrue(dir.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun sniffRecognizesCommonGalleryFormats() {
        assertEquals("jpg", ImageDownloader.sniffImageFormat(jpegBytes(), jpegBytes().size)?.extension)
        assertEquals("png", ImageDownloader.sniffImageFormat(pngBytes(), pngBytes().size)?.extension)
        val webp = "RIFF1234WEBPVP8 ".toByteArray()
        assertEquals("image/webp", ImageDownloader.sniffImageFormat(webp, webp.size)?.mimeType)
        val gif = "GIF89a....".toByteArray()
        assertEquals("image/gif", ImageDownloader.sniffImageFormat(gif, gif.size)?.mimeType)
        val avif = byteArrayOf(0, 0, 0, 24) + "ftypavif".toByteArray()
        assertEquals("image/avif", ImageDownloader.sniffImageFormat(avif, avif.size)?.mimeType)
        val heic = byteArrayOf(0, 0, 0, 24) + "ftypheic".toByteArray()
        assertEquals("image/heic", ImageDownloader.sniffImageFormat(heic, heic.size)?.mimeType)
        assertNull(ImageDownloader.sniffImageFormat("<html>no</html>".toByteArray(), 15))
        assertNull(ImageDownloader.sniffImageFormat(ByteArray(0), 0))
        assertNotNull(ImageDownloader.sniffImageFormat(jpegBytes(), jpegBytes().size))
    }

    @Test
    fun cleanupOnlyRemovesFilesBelongingToThatTask() {
        val a = java.io.File(dir, "task-a-0.download").apply { writeText("a") }
        val b = java.io.File(dir, "task-b-0.download").apply { writeText("b") }
        downloader.cleanup("task-a", 0)
        assertFalse(a.exists())
        assertTrue(b.exists())
        downloader.cleanupTask("task-b")
        assertFalse(b.exists())
    }
}
