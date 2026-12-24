package com.personal.videosaver.data

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.json.JSONObject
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
import java.io.File

class MediaDownloaderTest {
    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var server: MockWebServer
    private lateinit var dir: File
    private lateinit var client: OkHttpClient
    private val videoId = "7412345678901234567"

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        dir = temp.newFolder("downloads")
        client = OkHttpClient.Builder().build()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun sampleVideo(): ByteArray {
        val header = byteArrayOf(0, 0, 0, 24) + "ftypisom".toByteArray() + ByteArray(12) { it.toByte() }
        return header + ByteArray(256) { (it % 251).toByte() }
    }

    private fun info(url: String): VideoInfo = VideoInfo(
        videoId = videoId,
        title = "test",
        author = "tester",
        sources = listOf(VideoSource(url, "play_addr", mayHaveWatermark = false)),
    )

    private fun downloader(): MediaDownloader = MediaDownloader(dir, ActiveCallTracker(), client)

    private fun partFile() = File(dir, "$videoId.part")
    private fun metaFile() = File(dir, "$videoId.part.json")

    private fun seedPartial(bytes: ByteArray, url: String, total: Long, etag: String = "\"v1\"") {
        partFile().writeBytes(bytes)
        val meta = JSONObject()
            .put("url", url)
            .put("etag", etag)
            .put("lastModified", JSONObject.NULL)
            .put("total", total)
        metaFile().writeText(meta.toString())
    }

    @Test
    fun freshDownloadPersistsAndValidatesMp4() = runBlocking {
        val video = sampleVideo()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "video/mp4")
                .setBody(Buffer().write(video)),
        )
        var lastDone = 0L
        var lastTotal: Long? = null
        val file = downloader().download(info(server.url("/video.mp4").toString())) { done, total ->
            lastDone = done
            lastTotal = total
        }

        assertArrayEquals(video, file.readBytes())
        assertEquals(video.size.toLong(), lastDone)
        assertEquals(video.size.toLong(), lastTotal)
        assertTrue(MediaDownloader.isLikelyMp4(file))
        assertNull(server.takeRequest().getHeader("Range"))
    }

    @Test
    fun resumesOnlyAfterMatching206WithValidator() = runBlocking {
        val video = sampleVideo()
        val url = server.url("/video.mp4").toString()
        seedPartial(video.copyOfRange(0, 100), url, video.size.toLong())
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("Content-Type", "video/mp4")
                .setHeader("ETag", "\"v1\"")
                .setHeader("Content-Range", "bytes 100-${video.size - 1}/${video.size}")
                .setBody(Buffer().write(video.copyOfRange(100, video.size))),
        )

        val file = downloader().download(info(url)) { _, _ -> }

        assertArrayEquals(video, file.readBytes())
        val request = server.takeRequest()
        assertEquals("bytes=100-", request.getHeader("Range"))
        assertEquals("\"v1\"", request.getHeader("If-Range"))
    }

    @Test
    fun ignoredRangeWith200RestartsInsteadOfCorruptingFile() = runBlocking {
        val video = sampleVideo()
        val url = server.url("/video.mp4").toString()
        seedPartial(video.copyOfRange(0, 100), url, video.size.toLong())
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "video/mp4")
                .setHeader("ETag", "\"v1\"")
                .setBody(Buffer().write(video)),
        )

        val file = downloader().download(info(url)) { _, _ -> }

        assertEquals(video.size.toLong(), file.length())
        assertArrayEquals(video, file.readBytes())
        assertEquals("bytes=100-", server.takeRequest().getHeader("Range"))
    }

    @Test
    fun changedEtagFor206CausesFreshFullDownload() = runBlocking {
        val video = sampleVideo()
        val url = server.url("/video.mp4").toString()
        seedPartial(video.copyOfRange(0, 100), url, video.size.toLong(), etag = "\"old\"")
        server.enqueue(
            MockResponse()
                .setResponseCode(206)
                .setHeader("ETag", "\"new\"")
                .setHeader("Content-Range", "bytes 100-${video.size - 1}/${video.size}")
                .setBody(Buffer().write(video.copyOfRange(100, video.size))),
        )
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "video/mp4")
                .setHeader("ETag", "\"new\"")
                .setBody(Buffer().write(video)),
        )

        val file = downloader().download(info(url)) { _, _ -> }

        assertArrayEquals(video, file.readBytes())
        assertEquals("bytes=100-", server.takeRequest().getHeader("Range"))
        assertEquals(null, server.takeRequest().getHeader("Range"))
    }

    @Test
    fun htmlChallengeIsNeverSavedAsVideo() = runBlocking {
        val url = server.url("/video.mp4").toString()
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .setHeader("Content-Type", "text/html; charset=utf-8")
                .setBody("<html>blocked</html>"),
        )
        try {
            downloader().download(info(url)) { _, _ -> }
            fail("Expected UserFacingException")
        } catch (e: UserFacingException) {
            assertTrue(e.message.orEmpty().contains("网页"))
        }
        assertFalse(partFile().exists())
    }

    @Test
    fun contentRangeParserHandlesBothFormsAndRejectsGarbage() {
        val normal = MediaDownloader.parseContentRange("bytes 100-199/1000")
        assertNotNull(normal)
        assertEquals(100L, normal!!.start)
        assertEquals(199L, normal.end)
        assertEquals(1000L, normal.total)

        val unsatisfied = MediaDownloader.parseContentRange("bytes */1000")
        assertEquals(null, unsatisfied!!.start)
        assertEquals(1000L, unsatisfied.total)

        assertNull(MediaDownloader.parseContentRange("bytes 9-3/10"))
        assertNull(MediaDownloader.parseContentRange("items 0-10/20"))
        assertNull(MediaDownloader.parseContentRange(null))
    }

    @Test
    fun weakEtagFallsBackToLastModifiedAndMp4ProbeRejectsHtml() {
        assertEquals(
            "Mon, 01 Jan 2024 00:00:00 GMT",
            MediaDownloader.chooseValidator(
                DownloadMeta("https://example/v", "W/\"weak\"", "Mon, 01 Jan 2024 00:00:00 GMT", 10),
            ),
        )
        assertEquals(
            "\"strong\"",
            MediaDownloader.chooseValidator(DownloadMeta("https://example/v", "\"strong\"", null, 10)),
        )
        assertEquals("", MediaDownloader.chooseValidator(DownloadMeta("https://example/v", null, null, 10)))
        assertTrue(
            MediaDownloader.isLikelyMp4Header(
                byteArrayOf(0, 0, 0, 24, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte()),
            ),
        )
        assertFalse(MediaDownloader.isLikelyMp4Header("<html>bad</html>".toByteArray()))
    }
}
