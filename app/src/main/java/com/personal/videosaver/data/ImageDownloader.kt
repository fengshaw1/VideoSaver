package com.personal.videosaver.data

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

data class ImageFormat(val mimeType: String, val extension: String)

data class DownloadedImage(
    val file: File,
    val mimeType: String,
    val extension: String,
)

/**
 * Downloads one selected gallery image to app-private storage. The response bytes are sniffed
 * instead of trusting a filename; the real format determines the MediaStore MIME type and suffix.
 */
class ImageDownloader(
    private val downloadDir: File,
    private val tracker: ActiveCallTracker,
    private val client: OkHttpClient,
) {
    suspend fun download(
        taskId: String,
        image: ImageItem,
        onProgress: (Long, Long?) -> Unit = { _, _ -> },
    ): DownloadedImage {
        currentCoroutineContext().ensureActive()
        if (!downloadDir.exists() && !downloadDir.mkdirs()) {
            throw UserFacingException("无法创建图片缓存目录")
        }
        var lastError: Exception? = null
        for (url in image.candidates.take(MAX_CANDIDATE_COUNT)) {
            var attempt = 0
            while (attempt < MAX_ATTEMPTS_PER_CANDIDATE) {
                attempt++
                currentCoroutineContext().ensureActive()
                try {
                    return downloadOnce(taskId, image.index, url, onProgress)
                } catch (e: UserFacingException) {
                    // HTTP rejection, HTML content or an invalid image is specific to this URL.
                    lastError = e
                    break
                } catch (e: IOException) {
                    lastError = e
                    cleanup(taskId, image.index)
                    if (attempt < MAX_ATTEMPTS_PER_CANDIDATE) {
                        delay(500L * attempt)
                    }
                }
            }
        }
        val friendly = lastError as? UserFacingException
        throw friendly ?: UserFacingException("图片下载失败，请检查网络后重试", lastError)
    }

    private suspend fun downloadOnce(
        taskId: String,
        imageIndex: Int,
        url: String,
        onProgress: (Long, Long?) -> Unit,
    ): DownloadedImage {
        val temp = tempFile(taskId, imageIndex)
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", DouyinRepository.USER_AGENT)
            .header("Referer", "https://www.douyin.com/")
            .header("Accept", "image/avif,image/webp,image/apng,image/*,*/*;q=0.8")
            .header("Accept-Encoding", "identity")
            .build()
        try {
            val response = tracker.execute(client, request)
            response.use { resp ->
                if (resp.code != 200) {
                    throw UserFacingException(imageHttpMessage(resp.code))
                }
                val contentType = resp.header("Content-Type").orEmpty().lowercase()
                if (contentType.startsWith("text/") ||
                    contentType.contains("html") ||
                    contentType.contains("json") ||
                    contentType.contains("xml") ||
                    contentType.startsWith("video/")
                ) {
                    throw UserFacingException("图片地址返回的不是图片内容")
                }
                val body = resp.body ?: throw IOException("图片响应没有正文")
                val declared = body.contentLength()
                if (declared > MAX_IMAGE_BYTES) {
                    throw UserFacingException("单张图片超过 96 MB，已停止下载")
                }
                var done = 0L
                var lastReport = System.nanoTime()
                onProgress(0L, declared.takeIf { it >= 0 })
                FileOutputStream(temp, false).use { output ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = input.read(buffer)
                            if (count == -1) break
                            done += count
                            if (done > MAX_IMAGE_BYTES) {
                                throw UserFacingException("单张图片超过 96 MB，已停止下载")
                            }
                            output.write(buffer, 0, count)
                            val now = System.nanoTime()
                            if (now - lastReport >= 120_000_000L) {
                                onProgress(done, declared.takeIf { it >= 0 })
                                lastReport = now
                            }
                        }
                    }
                    output.flush()
                }
                currentCoroutineContext().ensureActive()
                if (declared >= 0 && done != declared) {
                    throw IOException("图片下载不完整：已收到 $done / $declared 字节")
                }
                val format = sniffImageFile(temp)
                    ?: throw UserFacingException("下载到的内容不是可识别的图片")
                onProgress(done, declared.takeIf { it >= 0 })
                return DownloadedImage(temp, format.mimeType, format.extension)
            }
        } catch (e: Exception) {
            if (e !is kotlinx.coroutines.CancellationException) cleanup(taskId, imageIndex)
            throw e
        }
    }

    private fun imageHttpMessage(code: Int): String = when (code) {
        401, 403, 410 -> "图片地址已失效或拒绝访问（HTTP $code）"
        404 -> "图片地址不存在（HTTP 404）"
        429 -> "图片服务器暂时限流（HTTP 429）"
        in 500..599 -> "图片服务器暂时不可用（HTTP $code）"
        else -> "图片下载请求失败（HTTP $code）"
    }

    private fun tempFile(taskId: String, imageIndex: Int): File =
        File(downloadDir, "$taskId-$imageIndex.download")

    fun cleanup(taskId: String, imageIndex: Int) {
        val file = tempFile(taskId, imageIndex)
        if (file.exists()) file.delete()
    }

    fun cleanupTask(taskId: String) {
        if (!downloadDir.exists()) return
        downloadDir.listFiles()?.forEach { file ->
            if (file.isFile && file.name.startsWith("$taskId-")) file.delete()
        }
    }

    companion object {
        private const val MAX_CANDIDATE_COUNT = 10
        private const val MAX_ATTEMPTS_PER_CANDIDATE = 2
        private const val MAX_IMAGE_BYTES = 96L * 1024L * 1024L

        fun sniffImageFile(file: File): ImageFormat? {
            if (!file.exists() || file.length() < 4) return null
            return try {
                FileInputStream(file).use { input ->
                    val bytes = ByteArray(32)
                    var length = 0
                    while (length < bytes.size) {
                        val count = input.read(bytes, length, bytes.size - length)
                        if (count == -1) break
                        length += count
                    }
                    sniffImageFormat(bytes, length)
                }
            } catch (_: IOException) {
                null
            }
        }

        fun sniffImageFormat(bytes: ByteArray, length: Int): ImageFormat? {
            val n = minOf(length, bytes.size)
            fun at(index: Int): Int = if (index in 0 until n) bytes[index].toInt() and 0xFF else -1
            fun ascii(start: Int, text: String): Boolean {
                if (start + text.length > n) return false
                for (i in text.indices) {
                    if (at(start + i) != text[i].code) return false
                }
                return true
            }

            if (n >= 3 && at(0) == 0xFF && at(1) == 0xD8 && at(2) == 0xFF) {
                return ImageFormat("image/jpeg", "jpg")
            }
            if (n >= 8 &&
                at(0) == 0x89 && at(1) == 0x50 && at(2) == 0x4E && at(3) == 0x47 &&
                at(4) == 0x0D && at(5) == 0x0A && at(6) == 0x1A && at(7) == 0x0A
            ) {
                return ImageFormat("image/png", "png")
            }
            if (ascii(0, "GIF87a") || ascii(0, "GIF89a")) {
                return ImageFormat("image/gif", "gif")
            }
            if (n >= 12 && ascii(0, "RIFF") && ascii(8, "WEBP")) {
                return ImageFormat("image/webp", "webp")
            }
            if (n >= 2 && ascii(0, "BM")) {
                return ImageFormat("image/bmp", "bmp")
            }
            if (n >= 12 && ascii(4, "ftyp")) {
                val brand = buildString {
                    for (i in 8..11) {
                        val value = at(i)
                        if (value in 32..126) append(value.toChar())
                    }
                }.lowercase()
                return when (brand) {
                    "avif", "avis" -> ImageFormat("image/avif", "avif")
                    "heic", "heix", "hevc", "hevx", "heim", "heis", "hevm", "hevs" ->
                        ImageFormat("image/heic", "heic")
                    "mif1", "msf1" -> ImageFormat("image/heif", "heif")
                    else -> null
                }
            }
            return null
        }
    }
}
