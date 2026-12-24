package com.personal.videosaver.data

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Static request and response helpers. This file is kept free of Android framework calls. */
object DouyinParser {
    private const val ROUTER_MARKER = "window._ROUTER_DATA"
    private val generalUrl = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
    private val bareDouyinUrl = Regex(
        """(?i)(?<![@\w.-])(?:(?:[a-z0-9-]+\.)*(?:douyin\.com|iesdouyin\.com))/[^\s<>"']+""",
    )
    private val videoIdPattern = Regex("""\d{10,}""")
    private val videoPath = Regex("""/(?:video|note|slides)/(\d+)""")
    private val modalId = Regex("""[?&]modal_id=(\d+)""")
    private val numericPath = Regex("""/(\d{15,})(?:/|$)""")
    private val galleryAwemeTypes = setOf(2, 68, 150)

    sealed interface ParsedInput {
        val raw: String
    }

    data class NormalizedUrl(override val raw: String, val url: String) : ParsedInput
    data class NormalizedId(override val raw: String, val id: String) : ParsedInput
    data class Invalid(override val raw: String, val message: String) : ParsedInput

    fun isAllowedDouyinHost(host: String): Boolean {
        val lower = host.lowercase().trimEnd('.')
        return lower == "douyin.com" ||
            lower == "iesdouyin.com" ||
            lower.endsWith(".douyin.com") ||
            lower.endsWith(".iesdouyin.com")
    }

    /**
     * Parses clipboard text line by line. A line can contain a full share message, a bare
     * Douyin URL, or a numeric video ID. URLs are extracted from arbitrary surrounding text.
     */
    fun parseInputs(text: String): List<ParsedInput> {
        val result = LinkedHashMap<String, ParsedInput>()
        for ((lineIndex, originalLine) in text.lines().withIndex()) {
            val line = originalLine.trim().trim('\uFEFF')
            if (line.isEmpty()) continue

            val candidates = generalUrl.findAll(line).map { it.value }.toList()
                .ifEmpty { bareDouyinUrl.findAll(line).map { it.value }.toList() }

            if (candidates.isNotEmpty()) {
                for (candidate in candidates) {
                    val cleaned = cleanUrlText(candidate)
                    val key = "url:${cleaned.lowercase()}"
                    if (key in result) continue
                    result[key] = normalizeUrl(cleaned)
                }
            } else if (videoIdPattern.matches(line)) {
                val key = "id:$line"
                if (key !in result) result[key] = NormalizedId(line, line)
            } else {
                val key = "invalid:${lineIndex}:$line"
                result[key] = Invalid(
                    line.take(120),
                    "没有找到抖音分享链接或视频 ID",
                )
            }
        }
        return result.values.toList()
    }

    private fun cleanUrlText(value: String): String {
        var end = value.length
        val trailing = "，。；！？、）】》”’.,;!?)]}"
        while (end > 0 && value[end - 1] in trailing) end--
        return value.substring(0, end)
    }

    private fun normalizeUrl(raw: String): ParsedInput {
        val withScheme = if (raw.startsWith("http://", true) || raw.startsWith("https://", true)) {
            raw
        } else {
            "https://$raw"
        }
        val parsed = withScheme.toHttpUrlOrNull()
            ?: return Invalid(raw.take(120), "链接格式不正确")
        if (!isAllowedDouyinHost(parsed.host)) {
            return Invalid(raw.take(120), "只支持抖音分享链接")
        }
        if (parsed.scheme != "https") {
            val upgraded = parsed.newBuilder().scheme("https").build()
            return NormalizedUrl(raw, upgraded.toString())
        }
        return NormalizedUrl(raw, parsed.toString())
    }

    fun videoIdFromUrl(url: HttpUrl): String? {
        val text = url.toString()
        videoPath.find(text)?.let { return it.groupValues[1] }
        modalId.find(text)?.let { return it.groupValues[1] }
        numericPath.find(url.encodedPath)?.let { return it.groupValues[1] }
        return null
    }

    /** Returns the share-page path hint without performing any network request. */
    fun shareKindFromUrl(url: HttpUrl): String? {
        val path = url.encodedPath.lowercase()
        return when {
            path.contains("/note/") || path.contains("/slides/") -> "note"
            path.contains("/video/") -> "video"
            else -> null
        }
    }

    /**
     * Extracts the object assigned to window._ROUTER_DATA with a string-aware balanced-brace
     * scan. A plain non-greedy regex breaks as soon as a caption contains a closing brace.
     */
    fun extractRouterData(html: String): JSONObject {
        val marker = html.indexOf(ROUTER_MARKER)
        if (marker < 0) {
            throw UserFacingException("分享页里没有作品数据，可能已失效、设为私密或访问受限")
        }
        val equals = html.indexOf('=', marker + ROUTER_MARKER.length)
        if (equals < 0) throw UserFacingException("分享页结构不完整，请稍后重试")
        var start = equals + 1
        while (start < html.length && html[start].isWhitespace()) start++
        if (start >= html.length || html[start] != '{') {
            throw UserFacingException("分享页结构发生变化，暂时无法解析")
        }
        val json = extractBalancedObject(html, start)
            ?: throw UserFacingException("分享页数据不完整，暂时无法解析")
        return try {
            JSONObject(json)
        } catch (e: JSONException) {
            throw UserFacingException("分享页数据格式变化，暂时无法解析", e)
        }
    }

    internal fun extractBalancedObject(text: String, start: Int): String? {
        if (start !in text.indices || text[start] != '{') return null
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until text.length) {
            val c = text[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
            } else {
                when (c) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return text.substring(start, i + 1)
                    }
                }
            }
        }
        return null
    }

    fun parsePostInfo(router: JSONObject, requestedId: String): PostInfo {
        val loader = router.optJSONObject("loaderData")
            ?: throw UserFacingException("分享页未返回作品信息，可能已失效或访问受限")
        val keys = loader.keys().asSequence().toList()
            .sortedBy {
                if (it.contains("video_", ignoreCase = true) ||
                    it.contains("note_", ignoreCase = true) ||
                    it.contains("slides_", ignoreCase = true)
                ) {
                    0
                } else {
                    1
                }
            }
        for (key in keys) {
            val page = loader.optJSONObject(key) ?: continue
            val lists = buildList {
                page.optJSONArray("item_list")?.let(::add)
                page.optJSONObject("videoInfoRes")?.optJSONArray("item_list")?.let(::add)
            }
            for (list in lists) {
                for (i in 0 until list.length()) {
                    val item = list.optJSONObject(i) ?: continue
                    val cleanId = item.nonBlankString("aweme_id")
                        ?.takeIf { it.all(Char::isDigit) }
                        ?: requestedId
                    val desc = item.nonBlankString("desc")
                        ?: item.nonBlankString("preview_title")
                        ?: cleanId
                    val nickname = item.optJSONObject("author")?.nonBlankString("nickname")
                        ?.trim()
                        .orEmpty()
                    val title = desc.replace(Regex("""\s+"""), " ").trim().take(120).ifBlank { cleanId }
                    val sources = item.optJSONObject("video")?.let(::pickSources).orEmpty()
                    val images = extractImageItems(item)
                    val awemeType = if (item.has("aweme_type")) item.optInt("aweme_type", -1) else -1
                    val galleryType = awemeType in galleryAwemeTypes
                    val hasImagePostInfo = item.optJSONObject("image_post_info") != null

                    // Gallery posts with a music/live-photo video object still belong to the
                    // image flow. A note-style item with only a playable video stays a video.
                    if (images.isNotEmpty() && (galleryType || hasImagePostInfo || sources.isEmpty())) {
                        return ImagePostInfo(
                            videoId = cleanId,
                            title = title,
                            author = nickname,
                            images = images,
                        )
                    }
                    if (sources.isNotEmpty()) {
                        return VideoInfo(
                            videoId = cleanId,
                            title = title,
                            author = nickname,
                            sources = sources,
                        )
                    }
                    if (images.isNotEmpty()) {
                        return ImagePostInfo(
                            videoId = cleanId,
                            title = title,
                            author = nickname,
                            images = images,
                        )
                    }
                }
            }
        }
        throw UserFacingException("没有找到可下载的视频或图片，作品可能是纯文字、已删除或无权访问")
    }

    /**
     * Finds gallery image lists in the formats used by public share pages:
     * image_post_info.images[].display_image, older images[].url_list, and image_list aliases.
     */
    fun extractImageItems(item: JSONObject): List<ImageItem> {
        val post = item.optJSONObject("image_post_info")
        val arrays = listOfNotNull(
            post?.optJSONArray("images"),
            post?.optJSONArray("image_list"),
            item.optJSONArray("images"),
            item.optJSONArray("image_list"),
        )
        for (array in arrays) {
            val images = mutableListOf<ImageItem>()
            for (i in 0 until array.length()) {
                val image = array.optJSONObject(i) ?: continue
                val candidates = pickImageCandidates(image)
                if (candidates.isEmpty()) continue
                val (width, height) = pickImageDimensions(image)
                images += ImageItem(
                    index = i,
                    candidates = candidates,
                    width = width,
                    height = height,
                )
            }
            if (images.isNotEmpty()) return images
        }
        return emptyList()
    }

    /**
     * Ranks original/clean image sources first, falls back to other CDN mirrors and puts
     * watermarked/owner-watermark assets last. JPEG is preferred only within the same group.
     */
    fun pickImageCandidates(image: JSONObject): List<String> {
        data class Ranked(val url: String, val group: Int, val risky: Boolean, val format: Int)

        val found = LinkedHashMap<String, Ranked>()
        fun addArray(array: JSONArray?, group: Int, forcedRisk: Boolean = false) {
            if (array == null) return
            for (i in 0 until array.length()) {
                val raw = if (array.isNull(i)) "" else array.optString(i)
                val url = normalizeRemoteUrl(raw) ?: continue
                val risky = forcedRisk || looksWatermarked(url)
                val candidate = Ranked(url, group, risky, imageFormatPreference(url))
                val old = found[url]
                if (old == null ||
                    candidate.risky && !old.risky ||
                    candidate.risky == old.risky && candidate.group < old.group
                ) {
                    found[url] = candidate
                }
            }
        }
        fun addSingle(node: JSONObject?, group: Int, forcedRisk: Boolean = false) {
            if (node == null) return
            addArray(node.optJSONArray("url_list"), group, forcedRisk)
            addArray(node.optJSONArray("url_list_webp"), group, forcedRisk)
        }

        // Original and display nodes carry their own resolution/watermark metadata.
        addSingle(image.optJSONObject("origin_image"), 0)
        addSingle(image.optJSONObject("display_image"), 1)
        addArray(image.optJSONArray("watermark_free_download_url_list"), 2)
        addArray(image.optJSONArray("url_list"), 3)
        addArray(image.optJSONArray("url_list_webp"), 3)
        addArray(image.optJSONArray("download_url_list"), 4)
        addSingle(image.optJSONObject("download_url"), 5)
        addSingle(image.optJSONObject("image"), 6)
        addSingle(image.optJSONObject("owner_watermark_image"), 7, forcedRisk = true)
        val single = normalizeRemoteUrl(image.nonBlankString("url").orEmpty())
        if (single != null && single !in found) {
            found[single] = Ranked(single, 6, looksWatermarked(single), imageFormatPreference(single))
        }

        return found.values
            .sortedWith(compareBy<Ranked> { it.risky }.thenBy { it.group }.thenBy { it.format })
            .map { it.url }
    }

    private fun pickImageDimensions(image: JSONObject): Pair<Int?, Int?> {
        val nodes = listOf(
            image.optJSONObject("origin_image"),
            image.optJSONObject("display_image"),
            image,
        )
        for (node in nodes) {
            if (node == null) continue
            val width = node.optInt("width", -1)
            val height = node.optInt("height", -1)
            if (width > 0 && height > 0) return width to height
        }
        return null to null
    }

    private fun normalizeRemoteUrl(raw: String): String? {
        var value = raw.trim()
            .replace("\\u002F", "/", ignoreCase = true)
            .replace("\\u0026", "&", ignoreCase = true)
        if (value.startsWith("//")) value = "https:$value"
        if (value.startsWith("http://", ignoreCase = true)) {
            value = "https://" + value.substring("http://".length)
        }
        if (!value.startsWith("https://", ignoreCase = true)) return null
        return value
    }

    private fun looksWatermarked(url: String): Boolean {
        val lower = url.lowercase()
        return lower.contains("tplv-dy-water") ||
            lower.contains("owner_watermark") ||
            lower.contains("watermark=1") ||
            lower.contains("/watermark/")
    }

    private fun imageFormatPreference(url: String): Int {
        val path = url.lowercase().substringBefore('?').substringBefore('~')
        return when {
            path.endsWith(".jpg") || path.endsWith(".jpeg") -> 0
            path.endsWith(".png") -> 1
            path.endsWith(".heic") || path.endsWith(".heif") || path.endsWith(".avif") -> 2
            path.endsWith(".webp") -> 4
            else -> 3
        }
    }

    fun pickSources(video: JSONObject): List<VideoSource> {
        val sources = LinkedHashMap<String, VideoSource>()
        val orderedFields = listOf(
            "play_addr" to true,
            "play_addr_lowbr" to true,
            "play_addr_h264" to true,
            "download_addr" to false,
        )
        for ((field, replaceWatermarkPath) in orderedFields) {
            val address = video.optJSONObject(field) ?: continue
            val urls = address.optJSONArray("url_list") ?: continue
            for (i in 0 until urls.length()) {
                val raw = urls.optString(i).trim()
                if (!raw.startsWith("https://", true) && !raw.startsWith("http://", true)) continue
                var url = if (raw.startsWith("http://", true)) {
                    "https://" + raw.substring("http://".length)
                } else {
                    raw
                }
                if (replaceWatermarkPath) url = url.replace("/playwm/", "/play/")
                if (url !in sources) {
                    sources[url] = VideoSource(
                        url = url,
                        field = field,
                        mayHaveWatermark = !replaceWatermarkPath,
                    )
                }
            }
        }
        return sources.values.toList()
    }

    private fun JSONObject.nonBlankString(key: String): String? {
        if (isNull(key)) return null
        return optString(key).takeIf { it.isNotBlank() }
    }

    fun safeNamePart(value: String, fallback: String): String {
        val out = StringBuilder()
        var previousSpace = false
        for (original in value.trim().take(180)) {
            val c = if (original.code < 32 || original in "\\/:*?\"<>|") '_' else original
            if (c.isWhitespace()) {
                if (!previousSpace) out.append(' ')
                previousSpace = true
            } else {
                out.append(c)
                previousSpace = false
            }
        }
        val clean = out.toString().trim().trimEnd('.', ' ').take(40).trimEnd('.', ' ')
        return clean.ifBlank { fallback }
    }
}
