package com.personal.videosaver.data

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.Call
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** Tracks the one network call currently owned by a task so it can be cancelled. */
class ActiveCallTracker {
    @Volatile
    private var active: Call? = null

    fun execute(client: OkHttpClient, request: Request): Response {
        val call = client.newCall(request)
        active = call
        try {
            return call.execute()
        } finally {
            if (active === call) active = null
        }
    }

    fun cancelActive() {
        active?.cancel()
    }
}

data class ShareTarget(val id: String, val kindHint: String? = null)

class DouyinRepository(
    private val client: OkHttpClient,
    private val tracker: ActiveCallTracker,
) {
    private val noRedirectClient = client.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    suspend fun fetchPost(parsed: DouyinParser.ParsedInput): PostInfo {
        currentCoroutineContext().ensureActive()
        val target = resolveTarget(parsed)
        val endpoints = if (target.kindHint == "note") {
            listOf("note", "video")
        } else {
            listOf("video", "note")
        }
        var lastError: UserFacingException? = null
        for (kind in endpoints) {
            currentCoroutineContext().ensureActive()
            try {
                val html = fetchShareHtml(target.id, kind)
                val router = DouyinParser.extractRouterData(html)
                return DouyinParser.parsePostInfo(router, target.id)
            } catch (e: UserFacingException) {
                lastError = e
                // Do not retry the other page style when the site refused access or the network
                // itself failed. A missing/wrong page style or changed structure may still work
                // at the other public share path (video vs note).
                if (e.cause is IOException || e.message.orEmpty().contains("拒绝了访问")) throw e
            }
        }
        throw lastError ?: UserFacingException("没有找到可下载的内容")
    }

    private suspend fun fetchShareHtml(id: String, kind: String): String {
        currentCoroutineContext().ensureActive()
        val request = Request.Builder()
            .url("https://www.iesdouyin.com/share/$kind/$id")
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.6")
            .header("User-Agent", USER_AGENT)
            .build()
        val html = try {
            tracker.execute(client, request).use { response ->
                if (!response.isSuccessful) {
                    throw sharePageHttpError(response.code)
                }
                val body = response.body ?: throw UserFacingException("分享页返回了空内容")
                if (body.contentLength() > MAX_SHARE_PAGE_BYTES) {
                    throw UserFacingException("分享页内容异常，暂时无法解析")
                }
                body.string()
            }
        } catch (e: UserFacingException) {
            throw e
        } catch (e: IOException) {
            throw networkError(e)
        }
        if (html.isBlank()) throw UserFacingException("分享页返回了空内容")
        return html
    }

    suspend fun resolveTarget(parsed: DouyinParser.ParsedInput): ShareTarget {
        when (parsed) {
            is DouyinParser.NormalizedId -> return ShareTarget(parsed.id)
            is DouyinParser.NormalizedUrl -> {
                var current: HttpUrl = parsed.url.toHttpUrl()
                DouyinParser.videoIdFromUrl(current)?.let {
                    return ShareTarget(it, DouyinParser.shareKindFromUrl(current))
                }

                // Short links do not contain an ID. Follow only HTTPS Douyin redirects manually;
                // this keeps the allow-list effective for every hop.
                for (step in 0 until MAX_REDIRECTS) {
                    currentCoroutineContext().ensureActive()
                    val request = Request.Builder()
                        .url(current)
                        .header("Accept", "text/html,application/xhtml+xml,*/*;q=0.8")
                        .header("Accept-Language", "zh-CN,zh;q=0.9")
                        .header("User-Agent", USER_AGENT)
                        .build()
                    var next: HttpUrl? = null
                    var resolvedId: String? = null
                    var resolvedKind: String? = null
                    try {
                        tracker.execute(noRedirectClient, request).use { response ->
                            if (response.isRedirect) {
                                val location = response.header("Location")
                                    ?: throw UserFacingException("短链接跳转信息不完整")
                                val target = current.resolve(location)
                                    ?: throw UserFacingException("短链接跳转地址无效")
                                if (target.scheme != "https" ||
                                    !DouyinParser.isAllowedDouyinHost(target.host)
                                ) {
                                    throw UserFacingException("短链接跳转到了非抖音地址，已停止访问")
                                }
                                resolvedId = DouyinParser.videoIdFromUrl(target)
                                resolvedKind = DouyinParser.shareKindFromUrl(target)
                                next = target
                            } else {
                                if (!response.isSuccessful) {
                                    throw sharePageHttpError(response.code)
                                }
                                resolvedId = DouyinParser.videoIdFromUrl(response.request.url)
                                resolvedKind = DouyinParser.shareKindFromUrl(response.request.url)
                            }
                        }
                    } catch (e: UserFacingException) {
                        throw e
                    } catch (e: IOException) {
                        throw networkError(e)
                    }
                    resolvedId?.let { return ShareTarget(it, resolvedKind) }
                    current = next ?: break
                }
                throw UserFacingException("无法从这条链接识别作品，可能不是有效的作品链接")
            }
            is DouyinParser.Invalid -> throw UserFacingException(parsed.message)
        }
    }

    private fun sharePageHttpError(code: Int): UserFacingException = when (code) {
        403, 429 -> UserFacingException("分享页暂时拒绝了访问（HTTP $code），可能触发了访问限制，请稍后再试")
        404, 410 -> UserFacingException("作品不存在、已删除或暂时不可访问（HTTP $code）")
        else -> UserFacingException("获取分享页失败（HTTP $code），请稍后重试")
    }

    private fun networkError(error: IOException): UserFacingException = when (error) {
        is SocketTimeoutException -> UserFacingException("网络请求超时，请检查网络后重试", error)
        is UnknownHostException -> UserFacingException("网络不可用，或无法解析服务器地址", error)
        else -> UserFacingException("网络请求失败，请检查网络后重试", error)
    }

    companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private const val MAX_REDIRECTS = 6
        private const val MAX_SHARE_PAGE_BYTES = 8L * 1024L * 1024L
    }
}
