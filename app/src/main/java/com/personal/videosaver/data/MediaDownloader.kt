package com.personal.videosaver.data

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

internal data class DownloadMeta(
    val url: String,
    val etag: String?,
    val lastModified: String?,
    val total: Long?,
)

internal data class ContentRange(
    val start: Long?,
    val end: Long?,
    val total: Long?,
)

internal class RestartDownloadException : Exception()

/**
 * Downloads to app-private storage. A partial file is only appended after the server proves
 * that it accepted a Range request for the same resource (206 + matching validator/offset).
 */
class MediaDownloader(
    private val downloadDir: File,
    private val tracker: ActiveCallTracker,
    private val client: OkHttpClient,
) {
    suspend fun download(info: VideoInfo, onProgress: (Long, Long?) -> Unit): File {
        currentCoroutineContext().ensureActive()
        if (!downloadDir.exists() && !downloadDir.mkdirs()) {
            throw UserFacingException("无法创建下载缓存目录")
        }
        val part = File(downloadDir, "${info.videoId}.part")
        val metaFile = metaFile(info.videoId)

        // The process may have died after the bytes were complete but before publishing.
        if (part.exists() && part.length() > 0) {
            val existingMeta = readMeta(metaFile)
            if (existingMeta?.total != null &&
                existingMeta.total == part.length() &&
                isLikelyMp4(part)
            ) {
                onProgress(part.length(), part.length())
                return part
            }
        }

        var lastError: Exception? = null
        for (source in info.sources.take(MAX_SOURCE_COUNT)) {
            currentCoroutineContext().ensureActive()
            try {
                downloadFromSource(info.videoId, source.url, part, metaFile, onProgress)
                if (!isLikelyMp4(part)) {
                    deletePair(part, metaFile)
                    lastError = UserFacingException("下载到的内容不是有效的视频文件，请稍后重试")
                    continue
                }
                onProgress(part.length(), part.length())
                return part
            } catch (e: IOException) {
                lastError = e
            } catch (e: UserFacingException) {
                lastError = e
                // HTTP rejection or an HTML challenge is specific to this address. Trying another
                // CDN address can help; a partial file from this address is not reusable.
                deletePair(part, metaFile)
            }
        }

        if (part.exists() && part.length() == 0L) deletePair(part, metaFile)
        val friendly = lastError as? UserFacingException
        throw friendly ?: UserFacingException("下载失败，请检查网络和剩余存储空间后重试", lastError)
    }

    private suspend fun downloadFromSource(
        videoId: String,
        url: String,
        part: File,
        metaFile: File,
        onProgress: (Long, Long?) -> Unit,
    ) {
        var last: IOException? = null
        for (attempt in 1..MAX_ATTEMPTS_PER_SOURCE) {
            currentCoroutineContext().ensureActive()
            try {
                downloadOnce(videoId, url, part, metaFile, onProgress)
                return
            } catch (restart: RestartDownloadException) {
                deletePair(part, metaFile)
                last = IOException("服务器要求从头下载", restart)
            } catch (e: IOException) {
                last = e
            }
            if (attempt < MAX_ATTEMPTS_PER_SOURCE) {
                delay(700L * attempt)
            }
        }
        throw last ?: IOException("下载失败")
    }

    private suspend fun downloadOnce(
        videoId: String,
        url: String,
        part: File,
        metaFile: File,
        onProgress: (Long, Long?) -> Unit,
    ) {
        currentCoroutineContext().ensureActive()
        var meta = readMeta(metaFile)
        var existing = if (part.exists()) part.length() else 0L

        val canConsiderResume = existing > 0 &&
            meta != null &&
            meta.url == url &&
            chooseValidator(meta).isNotEmpty() &&
            (meta.total == null || existing < meta.total)
        if (existing > 0 && !canConsiderResume) {
            deletePair(part, metaFile)
            meta = null
            existing = 0
        } else if (meta != null && meta.total != null && existing >= meta.total) {
            deletePair(part, metaFile)
            meta = null
            existing = 0
        }
        val resuming = existing > 0 && meta != null

        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", DouyinRepository.USER_AGENT)
            .header("Accept", "video/mp4,video/*;q=0.9,application/octet-stream;q=0.8,*/*;q=0.5")
            .header("Accept-Encoding", "identity")
        if (resuming) {
            builder.header("Range", "bytes=$existing-")
            builder.header("If-Range", chooseValidator(meta!!))
        }

        val response = tracker.execute(client, builder.build())
        response.use { resp ->
            if (resp.code == 416) throw RestartDownloadException()
            if (resp.code != 200 && resp.code != 206) {
                throw UserFacingException(downloadHttpMessage(resp.code))
            }
            val contentType = resp.header("Content-Type").orEmpty().lowercase()
            if (contentType.startsWith("text/") ||
                contentType.contains("html") ||
                contentType.contains("json") ||
                contentType.contains("xml")
            ) {
                throw UserFacingException("视频地址返回的是网页或错误内容，已取消保存")
            }
            val body = resp.body ?: throw IOException("响应没有正文")
            val serverEtag = resp.header("ETag")?.takeIf { it.isNotBlank() }
            val serverLastModified = resp.header("Last-Modified")?.takeIf { it.isNotBlank() }
            var append: Boolean
            var total: Long?
            var newEtag: String?
            var newLastModified: String?

            if (resp.code == 206) {
                if (!resuming) throw IOException("服务器返回了意外的分段响应")
                val range = parseContentRange(resp.header("Content-Range"))
                    ?: throw IOException("分段响应缺少有效的 Content-Range")
                if (range.start != existing) throw IOException("分段起点与本地文件不一致")
                val old = meta ?: throw IOException("缺少续传元数据")
                if (old.total != null && range.total != null && old.total != range.total) {
                    throw RestartDownloadException()
                }
                val validator = chooseValidator(old)
                val sameResource = if (validator.startsWith("\"")) {
                    serverEtag == validator
                } else {
                    serverLastModified == validator
                }
                if (!sameResource) throw RestartDownloadException()
                if (range.end != null && range.end < range.start) throw IOException("分段范围无效")
                if (body.contentLength() >= 0 && range.end != null) {
                    val expectedPart = range.end - range.start + 1
                    if (body.contentLength() != expectedPart) {
                        throw IOException("分段响应长度不一致")
                    }
                }
                append = true
                total = range.total ?: old.total
                newEtag = serverEtag ?: old.etag
                newLastModified = serverLastModified ?: old.lastModified
            } else {
                append = false
                total = body.contentLength().takeIf { it >= 0 }
                newEtag = serverEtag
                newLastModified = serverLastModified
                // A 200 can be the answer to an ignored Range/If-Range header. Never append it.
                // Remove the old bytes and metadata before creating new metadata.
                deletePair(part, metaFile)
                existing = 0
            }

            val newMeta = DownloadMeta(url, newEtag, newLastModified, total)
            writeMeta(metaFile, newMeta)
            var done = if (append) existing else 0L
            onProgress(done, total)
            var lastReport = System.nanoTime()
            FileOutputStream(part, append).use { output ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count == -1) break
                        output.write(buffer, 0, count)
                        done += count
                        val now = System.nanoTime()
                        if (now - lastReport >= 100_000_000L) {
                            onProgress(done, total)
                            lastReport = now
                        }
                    }
                }
                output.flush()
            }
            currentCoroutineContext().ensureActive()
            if (total != null && done != total) {
                throw IOException("下载不完整：已收到 $done / $total 字节")
            }
            // A server may omit both Content-Length and the total in Content-Range. Persist the
            // observed length so a complete partial file can still be finalized on retry.
            writeMeta(metaFile, newMeta.copy(total = done))
            onProgress(done, done)
        }
    }

    private fun metaFile(videoId: String): File = File(downloadDir, "$videoId.part.json")

    private fun deletePair(part: File, metaFile: File) {
        if (part.exists()) part.delete()
        if (metaFile.exists()) metaFile.delete()
    }

    private fun readMeta(file: File): DownloadMeta? {
        if (!file.exists()) return null
        return try {
            val json = JSONObject(file.readText())
            DownloadMeta(
                url = json.getString("url"),
                etag = if (json.has("etag") && !json.isNull("etag")) json.getString("etag") else null,
                lastModified = if (json.has("lastModified") && !json.isNull("lastModified")) {
                    json.getString("lastModified")
                } else {
                    null
                },
                total = if (json.has("total") && !json.isNull("total")) json.getLong("total") else null,
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun writeMeta(file: File, meta: DownloadMeta) {
        val json = JSONObject()
            .put("url", meta.url)
            .put("etag", meta.etag ?: JSONObject.NULL)
            .put("lastModified", meta.lastModified ?: JSONObject.NULL)
            .put("total", meta.total ?: JSONObject.NULL)
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeText(json.toString())
        if (file.exists()) file.delete()
        if (!temp.renameTo(file)) {
            file.writeText(json.toString())
            temp.delete()
        }
    }

    private fun downloadHttpMessage(code: Int): String = when (code) {
        401, 403, 410 -> "视频地址已失效或拒绝访问（HTTP $code），正在尝试其他地址"
        404 -> "视频地址不存在（HTTP 404），正在尝试其他地址"
        429 -> "视频服务器暂时限流（HTTP 429），请稍后重试"
        in 500..599 -> "视频服务器暂时不可用（HTTP $code），请稍后重试"
        else -> "视频下载请求失败（HTTP $code）"
    }

    companion object {
        private const val MAX_SOURCE_COUNT = 4
        private const val MAX_ATTEMPTS_PER_SOURCE = 3

        internal fun chooseValidator(meta: DownloadMeta): String {
            val etag = meta.etag
            if (!etag.isNullOrBlank() && !etag.startsWith("W/")) return etag
            return meta.lastModified.orEmpty()
        }

        internal fun parseContentRange(value: String?): ContentRange? {
            if (value == null) return null
            val match = Regex("""^\s*bytes\s+(?:(\d+)-(\d+)|\*)/(\d+|\*)\s*$""", RegexOption.IGNORE_CASE)
                .matchEntire(value) ?: return null
            val start = match.groupValues[1].toLongOrNull()
            val end = match.groupValues[2].toLongOrNull()
            val total = match.groupValues[3].toLongOrNull()
            if ((start == null) != (end == null)) return null
            if (start != null && end != null && end < start) return null
            return ContentRange(start, end, total)
        }

        internal fun isLikelyMp4Header(bytes: ByteArray, length: Int = bytes.size): Boolean {
            val limit = minOf(length, bytes.size, 64)
            if (limit < 8) return false
            for (i in 4 until limit - 3) {
                if (bytes[i] == 'f'.code.toByte() &&
                    bytes[i + 1] == 't'.code.toByte() &&
                    bytes[i + 2] == 'y'.code.toByte() &&
                    bytes[i + 3] == 'p'.code.toByte()
                ) {
                    return true
                }
            }
            return false
        }

        fun isLikelyMp4(file: File): Boolean {
            if (!file.exists() || file.length() < 12) return false
            return try {
                FileInputStream(file).use { input ->
                    val probe = ByteArray(64)
                    var read = 0
                    while (read < probe.size) {
                        val count = input.read(probe, read, probe.size - read)
                        if (count == -1) break
                        read += count
                    }
                    isLikelyMp4Header(probe, read)
                }
            } catch (_: IOException) {
                false
            }
        }
    }
}
