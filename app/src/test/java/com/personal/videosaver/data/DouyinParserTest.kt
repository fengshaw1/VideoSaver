package com.personal.videosaver.data

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class DouyinParserTest {
    @Test
    fun parsesMultipleShareMessagesAndDeduplicates() {
        val text = """
            7.43 复制打开抖音，看看【测试作者的作品】海边日落 https://v.douyin.com/AbCdEf/ 复制此链接
            https://www.douyin.com/video/7412345678901234567?from=web
            https://v.douyin.com/AbCdEf/
        """.trimIndent()

        val parsed = DouyinParser.parseInputs(text)

        assertEquals(2, parsed.size)
        assertTrue(parsed[0] is DouyinParser.NormalizedUrl)
        assertEquals("https://v.douyin.com/AbCdEf/", (parsed[0] as DouyinParser.NormalizedUrl).url)
        assertTrue(parsed[1] is DouyinParser.NormalizedUrl)
    }

    @Test
    fun acceptsBareUrlNumericIdAndUpgradesHttp() {
        val parsed = DouyinParser.parseInputs(
            "v.douyin.com/XyZ123/\n7412345678901234567\nhttp://www.douyin.com/video/7412345678901234567",
        )

        assertEquals(3, parsed.size)
        assertEquals("https://v.douyin.com/XyZ123/", (parsed[0] as DouyinParser.NormalizedUrl).url)
        assertEquals("7412345678901234567", (parsed[1] as DouyinParser.NormalizedId).id)
        assertEquals(
            "https://www.douyin.com/video/7412345678901234567",
            (parsed[2] as DouyinParser.NormalizedUrl).url,
        )
    }

    @Test
    fun rejectsForeignHostsAndUnrecognizedText() {
        val foreign = DouyinParser.parseInputs("https://example.com/video/7412345678901234567").single()
        assertTrue(foreign is DouyinParser.Invalid)
        assertEquals("只支持抖音分享链接", (foreign as DouyinParser.Invalid).message)

        val text = DouyinParser.parseInputs("没有链接的一句话").single()
        assertTrue(text is DouyinParser.Invalid)
    }

    @Test
    fun stripsChinesePunctuationAroundLinks() {
        val parsed = DouyinParser.parseInputs("看看这个（https://v.douyin.com/abc/）。").single()
        assertEquals("https://v.douyin.com/abc/", (parsed as DouyinParser.NormalizedUrl).url)
    }

    @Test
    fun extractsIdsFromSupportedUrlForms() {
        assertEquals(
            "7412345678901234567",
            DouyinParser.videoIdFromUrl("https://www.douyin.com/video/7412345678901234567?x=1".toHttpUrl()),
        )
        assertEquals(
            "7412345678901234567",
            DouyinParser.videoIdFromUrl("https://www.douyin.com/?modal_id=7412345678901234567".toHttpUrl()),
        )
        assertEquals(
            "7412345678901234567",
            DouyinParser.videoIdFromUrl("https://www.iesdouyin.com/share/video/7412345678901234567/".toHttpUrl()),
        )
    }

    @Test
    fun extractsRouterJsonWithBracesAndQuotesInsideCaption() {
        val description = "标题里有 } 还有 { 和 \"引号\"，以及 </script>"
        val item = JSONObject()
            .put("aweme_id", "7412345678901234567")
            .put("desc", description)
            .put("author", JSONObject().put("nickname", "测试:作者"))
            .put(
                "video",
                JSONObject()
                    .put(
                        "play_addr",
                        JSONObject().put(
                            "url_list",
                            JSONArray().put("https://cdn.example.com/playwm/demo.mp4?token=abc"),
                        ),
                    )
                    .put(
                        "download_addr",
                        JSONObject().put(
                            "url_list",
                            JSONArray().put("https://cdn.example.com/watermark.mp4"),
                        ),
                    ),
            )
        val page = JSONObject().put("videoInfoRes", JSONObject().put("item_list", JSONArray().put(item)))
        val router = JSONObject().put(
            "loaderData",
            JSONObject().put("video_(7412345678901234567)/page", page),
        )
        val html = "<html><body><script>window._ROUTER_DATA = ${router};</script></body></html>"

        val parsedRouter = DouyinParser.extractRouterData(html)
        val info = DouyinParser.parsePostInfo(parsedRouter, "7412345678901234567") as VideoInfo

        assertEquals(description.replace(Regex("\\s+"), " "), info.title)
        assertEquals("测试:作者", info.author)
        assertEquals("7412345678901234567", info.videoId)
        assertEquals("测试_作者-7412345678901234567.mp4", info.outputName)
        assertEquals(2, info.sources.size)
        assertEquals("https://cdn.example.com/play/demo.mp4?token=abc", info.sources[0].url)
        assertFalse(info.sources[0].mayHaveWatermark)
        assertEquals("download_addr", info.sources[1].field)
        assertTrue(info.sources[1].mayHaveWatermark)
    }

    @Test
    fun parsesDirectItemListFallback() {
        val item = JSONObject()
            .put("desc", "兜底布局")
            .put(
                "video",
                JSONObject().put(
                    "play_addr_h264",
                    JSONObject().put("url_list", JSONArray().put("https://cdn.example.com/direct.mp4")),
                ),
            )
        val loader = JSONObject().put(
            "note_(123)/page",
            JSONObject().put("item_list", JSONArray().put(item)),
        )
        val info = DouyinParser.parsePostInfo(
            JSONObject().put("loaderData", loader),
            "7412345678901234567",
        ) as VideoInfo

        assertEquals("兜底布局", info.title)
        assertEquals("https://cdn.example.com/direct.mp4", info.sources.single().url)
    }

    @Test
    fun missingRouterDataIsReportedAsUserFacingError() {
        try {
            DouyinParser.extractRouterData("<html>risk control page</html>")
            fail("Expected UserFacingException")
        } catch (e: UserFacingException) {
            assertTrue(e.message.orEmpty().contains("没有作品数据"))
        }
    }

    @Test
    fun sanitizesAuthorForMediaStoreName() {
        val cleaned = DouyinParser.safeNamePart("  作者/测试:*?\"<>|\n  末尾.  ", "fallback")
        assertTrue(cleaned.isNotBlank())
        assertFalse(cleaned.any { it in "\\/:*?\"<>|\n" })
        assertFalse(cleaned.endsWith("."))
        assertTrue(cleaned.length <= 40)
        assertEquals("fallback", DouyinParser.safeNamePart("...   ", "fallback"))
    }

    @Test
    fun allowListRequiresRealDouyinDomainSuffix() {
        assertTrue(DouyinParser.isAllowedDouyinHost("v.douyin.com"))
        assertTrue(DouyinParser.isAllowedDouyinHost("www.iesdouyin.com"))
        assertFalse(DouyinParser.isAllowedDouyinHost("douyin.com.evil.example"))
        assertFalse(DouyinParser.isAllowedDouyinHost("notdouyin.com"))
    }

    @Test
    fun numericIdCanBeResolvedWithoutNetworkInPureParser() {
        val parsed = DouyinParser.parseInputs("7412345678901234567").single()
        assertNotNull(parsed)
        assertEquals("7412345678901234567", (parsed as DouyinParser.NormalizedId).id)
    }

    @Test
    fun parsesLegacyImageGalleryAndPreservesOrderAndDimensions() {
        val images = JSONArray()
            .put(
                JSONObject()
                    .put("url_list", JSONArray().put("https://cdn.example.com/a.webp"))
                    .put("width", 1200)
                    .put("height", 1600),
            )
            .put(JSONObject().put("url_list", JSONArray().put("https://cdn.example.com/b.jpg")))
            .put(JSONObject().put("url_list", JSONArray().put("https://cdn.example.com/c.png")))
        val item = JSONObject()
            .put("aweme_id", "7412345678901234567")
            .put("aweme_type", 2)
            .put("desc", "海边图集")
            .put("author", JSONObject().put("nickname", "摄影作者"))
            .put("images", images)
        val page = JSONObject().put(
            "videoInfoRes",
            JSONObject().put("item_list", JSONArray().put(item)),
        )
        val router = JSONObject().put(
            "loaderData",
            JSONObject().put("note_(7412345678901234567)/page", page),
        )

        val info = DouyinParser.parsePostInfo(router, "7412345678901234567")
        assertTrue(info is ImagePostInfo)
        info as ImagePostInfo
        assertEquals("海边图集", info.title)
        assertEquals("摄影作者", info.author)
        assertEquals(3, info.images.size)
        assertEquals(listOf(0, 1, 2), info.images.map { it.index })
        assertEquals("https://cdn.example.com/a.webp", info.images[0].previewUrl)
        assertEquals(1200, info.images[0].width)
        assertEquals(1600, info.images[0].height)
        assertEquals("摄影作者-7412345678901234567-2.jpg", info.imageFileName(1, "JPG"))
        assertEquals("摄影作者-7412345678901234567-3.png", info.imageFileName(2, ".png"))
    }

    @Test
    fun galleryTypeWithVideoObjectStillUsesImages() {
        val image = JSONObject()
            .put(
                "origin_image",
                JSONObject()
                    .put("url_list", JSONArray().put("https://cdn.example.com/origin.jpg"))
                    .put("width", 1440)
                    .put("height", 2560),
            )
            .put(
                "display_image",
                JSONObject().put("url_list", JSONArray().put("https://cdn.example.com/display.jpg")),
            )
            .put("url_list", JSONArray().put("https://cdn.example.com/preview.jpg"))
            .put(
                "owner_watermark_image",
                JSONObject().put("url_list", JSONArray().put("https://cdn.example.com/highres.jpg")),
            )
        val item = JSONObject()
            .put("aweme_id", "7412345678901234567")
            .put("aweme_type", 68)
            .put("desc", "看似视频的图集")
            .put(
                "image_post_info",
                JSONObject().put("images", JSONArray().put(image)),
            )
            .put(
                "video",
                JSONObject().put(
                    "play_addr",
                    JSONObject().put("url_list", JSONArray().put("https://cdn.example.com/music.mp4")),
                ),
            )
        val router = JSONObject().put(
            "loaderData",
            JSONObject().put(
                "video_(7412345678901234567)/page",
                JSONObject().put(
                    "videoInfoRes",
                    JSONObject().put("item_list", JSONArray().put(item)),
                ),
            ),
        )

        val info = DouyinParser.parsePostInfo(router, "7412345678901234567")
        assertTrue(info is ImagePostInfo)
        info as ImagePostInfo
        assertEquals(1, info.images.size)
        assertEquals(
            listOf(
                "https://cdn.example.com/origin.jpg",
                "https://cdn.example.com/display.jpg",
                "https://cdn.example.com/preview.jpg",
                "https://cdn.example.com/highres.jpg",
            ),
            info.images[0].candidates,
        )
        assertEquals(1440, info.images[0].width)

        // image_post_info itself is a strong gallery signal even when aweme_type is absent.
        item.put("aweme_type", -1)
        assertTrue(DouyinParser.parsePostInfo(router, "7412345678901234567") is ImagePostInfo)
    }

    @Test
    fun cleanImageSourceWinsOverTplvWatermarkedDisplayImage() {
        val image = JSONObject()
            .put(
                "url_list",
                JSONArray().put("https://cdn.example.com/clean-from-aweme.webp"),
            )
            .put(
                "display_image",
                JSONObject().put(
                    "url_list",
                    JSONArray().put("https://cdn.example.com/tplv-dy-water-v2/display.webp"),
                ),
            )
            .put(
                "download_url_list",
                JSONArray().put("https://cdn.example.com/tplv-dy-water-v2/download.webp"),
            )

        val candidates = DouyinParser.pickImageCandidates(image)

        assertEquals("https://cdn.example.com/clean-from-aweme.webp", candidates.first())
        assertEquals(3, candidates.size)
        assertTrue(candidates.last().contains("tplv-dy-water"))
    }

    @Test
    fun oldGalleryUrlListBeatsDownloadUrlListAndJpegBeatsWebpWithinGroup() {
        val oldFormat = JSONObject()
            .put("url_list", JSONArray().put("https://cdn.example.com/clean.webp"))
            .put(
                "download_url_list",
                JSONArray()
                    .put("https://cdn.example.com/image.webp")
                    .put("https://cdn.example.com/image.jpeg"),
            )
        assertEquals("https://cdn.example.com/clean.webp", DouyinParser.pickImageCandidates(oldFormat).first())

        val onlyDownloadList = JSONObject().put(
            "download_url_list",
            JSONArray()
                .put("https://cdn.example.com/image.webp")
                .put("https://cdn.example.com/image.jpeg"),
        )
        val ranked = DouyinParser.pickImageCandidates(onlyDownloadList)
        assertEquals("https://cdn.example.com/image.jpeg", ranked.first())
        assertEquals(2, ranked.size)
    }

    @Test
    fun normalVideoTypeStaysVideoWhenBothFieldsExistAndUnknownTypeUsesImageOnly() {
        val item = JSONObject()
            .put("aweme_id", "7412345678901234567")
            .put("aweme_type", 4)
            .put("desc", "普通视频")
            .put("images", JSONArray().put(JSONObject().put("url_list", JSONArray().put("https://cdn.example.com/sticker.webp"))))
            .put("video", JSONObject().put("play_addr", JSONObject().put("url_list", JSONArray().put("https://cdn.example.com/video.mp4"))))
        val router = JSONObject().put(
            "loaderData",
            JSONObject().put("video_(7412345678901234567)/page", JSONObject().put("item_list", JSONArray().put(item))),
        )
        assertTrue(DouyinParser.parsePostInfo(router, "7412345678901234567") is VideoInfo)

        item.put("aweme_type", -1).remove("video")
        assertTrue(DouyinParser.parsePostInfo(router, "7412345678901234567") is ImagePostInfo)
    }

    @Test
    fun shareKindHintDistinguishesNoteVideoAndModalUrls() {
        assertEquals(
            "note",
            DouyinParser.shareKindFromUrl("https://www.douyin.com/note/7412345678901234567".toHttpUrl()),
        )
        assertEquals(
            "video",
            DouyinParser.shareKindFromUrl("https://www.douyin.com/video/7412345678901234567".toHttpUrl()),
        )
        assertEquals(
            null,
            DouyinParser.shareKindFromUrl("https://www.douyin.com/?modal_id=7412345678901234567".toHttpUrl()),
        )
    }
}
