package com.personal.videosaver

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.personal.videosaver.data.ActiveCallTracker
import com.personal.videosaver.data.DouyinParser
import com.personal.videosaver.data.DouyinRepository
import com.personal.videosaver.data.DownloadTask
import com.personal.videosaver.data.ImageDownloader
import com.personal.videosaver.data.ImagePostInfo
import com.personal.videosaver.data.MediaDownloader
import com.personal.videosaver.data.MediaStorePublisher
import com.personal.videosaver.data.MediaType
import com.personal.videosaver.data.PostInfo
import com.personal.videosaver.data.PublishResult
import com.personal.videosaver.data.QueueOrder
import com.personal.videosaver.data.TaskRecovery
import com.personal.videosaver.data.TaskStatus
import com.personal.videosaver.data.TaskStore
import com.personal.videosaver.data.UserFacingException
import com.personal.videosaver.data.VideoInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class AppViewModel(application: Application) : AndroidViewModel(application) {
    private val _input = MutableStateFlow("")
    val input: StateFlow<String> = _input.asStateFlow()

    private val _tasks = MutableStateFlow<List<DownloadTask>>(emptyList())
    val tasks: StateFlow<List<DownloadTask>> = _tasks.asStateFlow()

    private val _notice = MutableStateFlow("")
    val notice: StateFlow<String> = _notice.asStateFlow()

    private val tracker = ActiveCallTracker()
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .writeTimeout(35, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
    private val repository = DouyinRepository(client, tracker)
    private val downloadDir = File(application.filesDir, "douyin-downloads")
    private val downloader = MediaDownloader(downloadDir, tracker, client)
    private val imageDownloadDir = File(application.filesDir, "douyin-images")
    private val imageDownloader = ImageDownloader(imageDownloadDir, tracker, client)
    private val publisher = MediaStorePublisher(application)
    private val infoCache = ConcurrentHashMap<String, PostInfo>()

    private val store = TaskStore(File(application.filesDir, "queue.json"))
    private val persistence = Channel<List<DownloadTask>>(Channel.CONFLATED)
    // CONFLATED wake signal: enqueues send before checking the worker, so a worker about to
    // park on this channel still sees the request. This removes the old exit-then-restart race
    // where two workers could both claim the same task (one failed instantly while the other
    // finished, briefly flashing "失败" before "已完成").
    private val wake = Channel<Unit>(Channel.CONFLATED)

    private val workerLock = Any()
    private var worker: Job? = null

    @Volatile
    private var cancelRequested = false

    init {
        // Start the single writer before any snapshot is queued. CONFLATED keeps only the newest
        // queue while a previous snapshot is being written.
        viewModelScope.launch(Dispatchers.IO) {
            for (snapshot in persistence) {
                runCatching { store.save(snapshot) }.onFailure {
                    _notice.value = "队列记录未能保存，请检查可用存储空间"
                }
            }
        }
        val loaded = store.load()
        val restored = QueueOrder.sort(TaskRecovery.recover(loaded))
        if (restored.isNotEmpty()) _tasks.value = restored
        if (restored != loaded) requestPersist()
        if (restored.any { it.status == TaskStatus.QUEUED }) ensureWorker()
    }

    fun updateInput(value: String) {
        _input.value = value
    }

    fun receiveSharedText(text: String) {
        val shared = text.trim()
        if (shared.isEmpty()) return
        _input.update { current ->
            when {
                current.isBlank() -> shared
                current.contains(shared) -> current
                else -> current.trimEnd() + "\n" + shared
            }
        }
        _notice.value = "已收到分享内容，点击“开始下载”即可加入任务"
    }

    fun clearInput() {
        _input.value = ""
        _notice.value = ""
    }

    fun showNotice(message: String) {
        _notice.value = message
    }

    fun enqueueInput() {
        val parsed = DouyinParser.parseInputs(_input.value)
        if (parsed.isEmpty()) {
            _notice.value = "先把抖音分享文案、链接或视频 ID 粘贴到上面"
            return
        }
        val existingActiveKeys = _tasks.value
            .filter {
                it.status == TaskStatus.QUEUED ||
                    it.status == TaskStatus.AWAITING_SELECTION ||
                    it.isActive
            }
            .map { it.rawInput.trim().lowercase() }
            .toSet()
        val seenNow = existingActiveKeys.toMutableSet()
        val additions = mutableListOf<DownloadTask>()
        var invalidCount = 0
        var duplicateCount = 0
        // Keep newly added tasks strictly after everything already recorded, even if they are
        // added in the same millisecond or the wall clock moved backwards.
        val newlyAddedBaseTime = maxOf(
            System.currentTimeMillis(),
            (_tasks.value.maxOfOrNull { it.createdAt } ?: 0L) + 1L,
        )
        for (item in parsed) {
            when (item) {
                is DouyinParser.NormalizedUrl -> {
                    if (!seenNow.add(item.url.trim().lowercase())) {
                        duplicateCount++
                        continue
                    }
                    additions += DownloadTask(
                        id = UUID.randomUUID().toString(),
                        rawInput = item.url,
                        createdAt = newlyAddedBaseTime + additions.size,
                    )
                }
                is DouyinParser.NormalizedId -> {
                    if (!seenNow.add(item.id.trim().lowercase())) {
                        duplicateCount++
                        continue
                    }
                    additions += DownloadTask(
                        id = UUID.randomUUID().toString(),
                        rawInput = item.id,
                        videoId = item.id,
                        createdAt = newlyAddedBaseTime + additions.size,
                    )
                }
                is DouyinParser.Invalid -> {
                    invalidCount++
                    additions += DownloadTask(
                        id = UUID.randomUUID().toString(),
                        rawInput = item.raw,
                        status = TaskStatus.FAILED,
                        message = item.message,
                        retryable = false,
                        createdAt = newlyAddedBaseTime + additions.size,
                    )
                }
            }
        }
        if (additions.isNotEmpty()) {
            _tasks.update { QueueOrder.sort(it + additions) }
            requestPersist()
        }
        _input.value = ""
        _notice.value = buildString {
            append("已加入 ${additions.size - invalidCount} 条下载任务")
            if (invalidCount > 0) append("；$invalidCount 条无法识别")
            if (duplicateCount > 0) append("；$duplicateCount 条在队列中，已忽略重复")
        }
        if (additions.any { it.status == TaskStatus.QUEUED }) ensureWorker()
    }

    fun retryTask(taskId: String) {
        val task = _tasks.value.firstOrNull { it.id == taskId } ?: return
        if (!task.retryable || (task.status != TaskStatus.FAILED && task.status != TaskStatus.CANCELED)) {
            return
        }
        updateTask(taskId) {
            it.copy(
                status = TaskStatus.QUEUED,
                message = null,
            )
        }
        _notice.value = if (task.mediaType == MediaType.IMAGES) {
            "已重新加入图片保存队列，相册中已有的图片会自动跳过"
        } else {
            "已重新加入下载队列"
        }
        ensureWorker()
    }

    fun toggleImageSelection(taskId: String, imageIndex: Int) {
        val task = _tasks.value.firstOrNull { it.id == taskId } ?: return
        if (task.status != TaskStatus.AWAITING_SELECTION) return
        if (task.images.none { it.index == imageIndex }) return
        updateTask(taskId) {
            val selected = it.selectedImageIndices
            it.copy(
                selectedImageIndices = if (imageIndex in selected) selected - imageIndex else selected + imageIndex,
            )
        }
    }

    fun selectAllImages(taskId: String, selected: Boolean) {
        val task = _tasks.value.firstOrNull { it.id == taskId } ?: return
        if (task.status != TaskStatus.AWAITING_SELECTION) return
        updateTask(taskId) {
            it.copy(selectedImageIndices = if (selected) it.images.mapTo(mutableSetOf()) { image -> image.index } else emptySet())
        }
    }

    fun confirmImageSelection(taskId: String) {
        val task = _tasks.value.firstOrNull { it.id == taskId } ?: return
        if (task.status != TaskStatus.AWAITING_SELECTION) return
        if (task.selectedImageIndices.isEmpty()) {
            _notice.value = "至少选择一张要保存的图片"
            return
        }
        val (selectedIndices, total) = _tasks.updateAndGet { list ->
            list.map { current ->
                if (current.id == taskId) {
                    current.copy(
                        status = TaskStatus.QUEUED,
                        totalItems = current.selectedImageIndices.size,
                        completedItems = 0,
                        downloadedBytes = 0L,
                        totalBytes = null,
                        savedNames = emptyList(),
                        message = null,
                        retryable = true,
                    )
                } else {
                    current
                }
            }
        }.first { it.id == taskId }.let { it.selectedImageIndices to it.totalItems }
        requestPersist()
        _notice.value = "已确认 $total 张图片（原图序号：${selectedIndices.sorted().joinToString("、") { (it + 1).toString() }}），开始逐张保存"
        ensureWorker()
    }

    /** Lets a finished/failed image task go back to the picker without losing saved images. */
    fun reopenImageSelection(taskId: String) {
        val task = _tasks.value.firstOrNull { it.id == taskId } ?: return
        if (task.mediaType != MediaType.IMAGES || task.images.isEmpty()) return
        if (task.status != TaskStatus.COMPLETED &&
            task.status != TaskStatus.FAILED &&
            task.status != TaskStatus.CANCELED
        ) {
            return
        }
        imageDownloader.cleanupTask(taskId)
        updateTask(taskId) {
            it.copy(
                status = TaskStatus.AWAITING_SELECTION,
                message = null,
                savedNames = emptyList(),
                completedItems = 0,
                totalItems = it.selectedImageIndices.size,
                downloadedBytes = 0L,
                totalBytes = null,
                retryable = true,
            )
        }
        _notice.value = "重新选择图片；相册中已经保存的图片会自动跳过，不会重复保存"
    }

    fun cancelCurrentTask() {
        val active = _tasks.value.firstOrNull {
            it.status == TaskStatus.RESOLVING || it.status == TaskStatus.DOWNLOADING
        } ?: return
        cancelRequested = true
        _notice.value = "正在取消当前任务…"
        tracker.cancelActive()
        worker?.cancel()
    }

    fun removeTask(taskId: String) {
        val task = _tasks.value.firstOrNull { it.id == taskId } ?: return
        if (task.isActive) {
            _notice.value = "正在进行的任务请先取消，再删除记录"
            return
        }
        _tasks.update { list -> list.filterNot { it.id == taskId } }
        infoCache.remove(taskId)
        cleanupTaskTemps(task)
        requestPersist()
        _notice.value = "已删除这条记录；相册中已经保存的文件不会被删除"
    }

    fun clearFinished() {
        val finished = _tasks.value.filter {
            it.status == TaskStatus.COMPLETED ||
                it.status == TaskStatus.FAILED ||
                it.status == TaskStatus.CANCELED
        }
        if (finished.isEmpty()) {
            _notice.value = "当前没有已完成、失败或已取消的记录可清理"
            return
        }
        val finishedIds = finished.mapTo(HashSet()) { it.id }
        _tasks.update { list -> list.filterNot { it.id in finishedIds } }
        finished.forEach {
            infoCache.remove(it.id)
            cleanupTaskTemps(it)
        }
        requestPersist()
        _notice.value = "已清理 ${finished.size} 条结束记录；相册中已经保存的文件不会被删除"
    }

    private fun ensureWorker() {
        wake.trySend(Unit)
        synchronized(workerLock) {
            if (worker?.isActive == true) return
            worker = viewModelScope.launch(Dispatchers.IO) {
                try {
                    // The worker parks here while the queue is empty instead of exiting, so
                    // there is never a window where an enqueue can race with a restart.
                    for (tick in wake) drainQueue()
                } finally {
                    synchronized(workerLock) { worker = null }
                }
            }
        }
    }

    private suspend fun drainQueue() {
        while (currentCoroutineContext().isActive) {
            val next = _tasks.value.firstOrNull { it.status == TaskStatus.QUEUED } ?: break
            cancelRequested = false
            processTask(next.id)
        }
    }

    private suspend fun processTask(taskId: String) {
        // Atomically claim the task by moving QUEUED -> RESOLVING. If the state is anything
        // else, another worker already owns (or finished) it and this caller must not touch it.
        val task = _tasks.updateAndGet { list ->
            list.map {
                if (it.id == taskId && it.status == TaskStatus.QUEUED) {
                    it.copy(status = TaskStatus.RESOLVING, message = null)
                } else {
                    it
                }
            }
        }.firstOrNull { it.id == taskId } ?: return
        if (task.status != TaskStatus.RESOLVING) return
        try {
            val parsed = DouyinParser.parseInputs(task.rawInput).firstOrNull()
                ?: throw UserFacingException("无法识别这条输入")
            val info = infoCache[taskId] ?: (
                if (task.mediaType == MediaType.IMAGES && task.images.isNotEmpty() && task.videoId != null) {
                    ImagePostInfo(
                        videoId = task.videoId,
                        title = task.title ?: "图片作品",
                        author = task.author.orEmpty(),
                        images = task.images,
                    )
                } else {
                    repository.fetchPost(parsed)
                }
                ).also { infoCache[taskId] = it }

            when (info) {
                is ImagePostInfo -> {
                    val alreadyConfirmed = task.mediaType == MediaType.IMAGES && task.images.isNotEmpty()
                    if (alreadyConfirmed) {
                        processImageTask(taskId, info)
                    } else {
                        val allIndices = info.images.mapTo(mutableSetOf()) { it.index }
                        updateTask(taskId) {
                            it.copy(
                                videoId = info.videoId,
                                title = info.title,
                                author = info.author,
                                mediaType = MediaType.IMAGES,
                                images = info.images,
                                selectedImageIndices = allIndices,
                                status = TaskStatus.AWAITING_SELECTION,
                                downloadedBytes = 0L,
                                totalBytes = null,
                                savedName = null,
                                savedNames = emptyList(),
                                completedItems = 0,
                                totalItems = info.images.size,
                                message = null,
                                retryable = true,
                            )
                        }
                        _notice.value = "识别到图文作品，共 ${info.images.size} 张图片，请在任务里选择要保存的图片"
                    }
                }
                is VideoInfo -> runVideoWithRetry(taskId, info)
            }
        } catch (e: CancellationException) {
            markCanceled(taskId)
            throw e
        } catch (e: Exception) {
            if (cancelRequested) {
                markCanceled(taskId)
            } else {
                updateTask(taskId) {
                    it.copy(
                        status = TaskStatus.FAILED,
                        message = friendlyError(e),
                    )
                }
            }
        }
    }

    private suspend fun processVideoTask(taskId: String, info: VideoInfo) {
        val fileName = info.outputName
        updateTask(taskId) {
            it.copy(
                videoId = info.videoId,
                title = info.title,
                author = info.author,
                mediaType = MediaType.VIDEO,
                images = emptyList(),
                selectedImageIndices = emptySet(),
                savedNames = emptyList(),
                completedItems = 0,
                totalItems = 0,
            )
        }
        if (publisher.findExistingVideo(fileName)) {
            cleanupLocal(info.videoId)
            updateTask(taskId) {
                it.copy(
                    status = TaskStatus.COMPLETED,
                    savedName = fileName,
                    message = "相册中已存在同名视频，已跳过",
                )
            }
            return
        }

        currentCoroutineContext().ensureActive()
        updateTask(taskId) {
            it.copy(
                status = TaskStatus.DOWNLOADING,
                downloadedBytes = 0L,
                totalBytes = null,
                message = null,
            )
        }
        val file = downloader.download(info) { done, total ->
            updateTask(taskId, persist = false) {
                it.copy(
                    status = TaskStatus.DOWNLOADING,
                    downloadedBytes = done,
                    totalBytes = total ?: it.totalBytes,
                )
            }
        }

        currentCoroutineContext().ensureActive()
        updateTask(taskId) {
            it.copy(
                status = TaskStatus.SAVING,
                downloadedBytes = file.length(),
                totalBytes = file.length(),
                message = null,
            )
        }
        val result = publisher.publishVideoIfAbsent(file, fileName)
        cleanupLocal(info.videoId)
        updateTask(taskId) {
            when (result) {
                is PublishResult.Saved -> it.copy(
                    status = TaskStatus.COMPLETED,
                    savedName = fileName,
                    downloadedBytes = file.length(),
                    totalBytes = file.length(),
                    message = "已保存到相册 Movies/Douyin",
                )
                PublishResult.AlreadyExists -> it.copy(
                    status = TaskStatus.COMPLETED,
                    savedName = fileName,
                    message = "相册中已存在同名视频，已跳过",
                )
            }
        }
    }

    /**
     * Transient failures (network blips, CDN rate limits, a busy MediaStore) used to surface
     * as a short "失败" state and then succeed on the next manual retry. Retry them silently
     * a couple of times first so the task simply finishes instead of flashing an error.
     */
    private suspend fun runVideoWithRetry(taskId: String, info: VideoInfo) {
        var attempt = 0
        while (true) {
            try {
                processVideoTask(taskId, info)
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (cancelRequested || attempt >= MAX_VIDEO_AUTO_RETRIES || !isTransientVideoError(e)) {
                    throw e
                }
                attempt++
                updateTask(taskId, persist = false) {
                    it.copy(
                        status = TaskStatus.DOWNLOADING,
                        message = "下载中断，正在自动重试（$attempt/$MAX_VIDEO_AUTO_RETRIES）…",
                    )
                }
                currentCoroutineContext().ensureActive()
                delay(AUTO_RETRY_DELAY_MS * attempt)
            }
        }
    }

    private fun isTransientVideoError(error: Exception): Boolean = when {
        // Missing album permission will never succeed by retrying.
        error is UserFacingException && error.cause is SecurityException -> false
        error is UserFacingException -> true
        error is IOException -> true
        else -> false
    }

    private suspend fun processImageTask(taskId: String, info: ImagePostInfo) {
        val current = _tasks.value.firstOrNull { it.id == taskId } ?: return
        val selected = info.images
            .filter { it.index in current.selectedImageIndices }
            .sortedBy { it.index }
        if (selected.isEmpty()) throw UserFacingException("请选择至少一张要保存的图片")
        updateTask(taskId) {
            it.copy(
                status = TaskStatus.DOWNLOADING,
                videoId = info.videoId,
                title = info.title,
                author = info.author,
                mediaType = MediaType.IMAGES,
                images = info.images,
                savedName = null,
                savedNames = emptyList(),
                completedItems = 0,
                totalItems = selected.size,
                downloadedBytes = 0L,
                totalBytes = null,
                message = "准备保存 ${selected.size} 张图片…",
                retryable = true,
            )
        }
        val savedNames = mutableListOf<String>()
        val failures = mutableListOf<String>()
        var newlySaved = 0
        var alreadyInAlbum = 0

        for ((position, image) in selected.withIndex()) {
            currentCoroutineContext().ensureActive()
            if (cancelRequested) throw CancellationException("cancelled")
            updateTask(taskId, persist = false) {
                it.copy(
                    downloadedBytes = 0L,
                    totalBytes = null,
                    message = "正在处理第 ${position + 1}/${selected.size} 张（原图 ${image.index + 1}）",
                )
            }
            try {
                val downloaded = imageDownloader.download(taskId, image) { done, total ->
                    updateTask(taskId, persist = false) {
                        it.copy(
                            downloadedBytes = done,
                            totalBytes = total ?: it.totalBytes,
                        )
                    }
                }
                val fileName = info.imageFileName(image.index, downloaded.extension)
                val result = if (publisher.findExistingImage(fileName)) {
                    PublishResult.AlreadyExists
                } else {
                    publisher.publishImageIfAbsent(downloaded.file, fileName, downloaded.mimeType)
                }
                imageDownloader.cleanup(taskId, image.index)
                when (result) {
                    is PublishResult.Saved -> newlySaved++
                    PublishResult.AlreadyExists -> alreadyInAlbum++
                }
                savedNames += fileName
                updateTask(taskId) {
                    it.copy(
                        savedNames = savedNames.toList(),
                        completedItems = savedNames.size,
                        downloadedBytes = 0L,
                        totalBytes = null,
                    )
                }
            } catch (e: CancellationException) {
                imageDownloader.cleanup(taskId, image.index)
                throw e
            } catch (e: Exception) {
                imageDownloader.cleanup(taskId, image.index)
                currentCoroutineContext().ensureActive()
                if (cancelRequested) throw CancellationException("cancelled")
                failures += "第 ${image.index + 1} 张：${friendlyError(e)}"
                updateTask(taskId, persist = false) {
                    it.copy(message = "第 ${image.index + 1} 张保存失败，继续处理其余图片…")
                }
            }
        }
        imageDownloader.cleanupTask(taskId)

        if (failures.isEmpty()) {
            val message = when {
                newlySaved == 0 -> "这 ${savedNames.size} 张图片已经全部在相册中，已跳过"
                alreadyInAlbum == 0 -> "已保存 $newlySaved 张图片到相册 Pictures/Douyin"
                else -> "新保存 $newlySaved 张，$alreadyInAlbum 张相册中已存在"
            }
            updateTask(taskId) {
                it.copy(
                    status = TaskStatus.COMPLETED,
                    savedNames = savedNames.toList(),
                    completedItems = savedNames.size,
                    downloadedBytes = 0L,
                    totalBytes = null,
                    message = message,
                )
            }
        } else {
            val message = if (savedNames.isEmpty()) {
                "所选图片都没有保存成功：${failures.first()}"
            } else {
                "已保存或已存在 ${savedNames.size} 张，${failures.size} 张失败。${failures.first()}"
            }
            updateTask(taskId) {
                it.copy(
                    status = TaskStatus.FAILED,
                    savedNames = savedNames.toList(),
                    completedItems = savedNames.size,
                    downloadedBytes = 0L,
                    totalBytes = null,
                    message = message,
                    retryable = true,
                )
            }
        }
    }

    private fun markCanceled(taskId: String) {
        updateTask(taskId) { task ->
            val message = when {
                task.mediaType == MediaType.IMAGES && task.savedNames.isNotEmpty() ->
                    "已取消，已保存 ${task.savedNames.size} 张；点击重试可继续其余图片"
                task.mediaType == MediaType.IMAGES -> "已取消，可点击重试继续选择并保存"
                else -> "已取消，可点击重试继续"
            }
            task.copy(status = TaskStatus.CANCELED, message = message)
        }
    }

    private fun cleanupLocal(videoId: String) {
        if (!videoId.all(Char::isDigit)) return
        downloadDir.listFiles()?.forEach { file ->
            if (file.name == "$videoId.part" ||
                file.name == "$videoId.part.json" ||
                file.name == "$videoId.part.json.tmp"
            ) {
                file.delete()
            }
        }
    }

    private fun cleanupTaskTemps(task: DownloadTask) {
        if (task.mediaType == MediaType.IMAGES) {
            imageDownloader.cleanupTask(task.id)
        } else {
            task.videoId?.let(::cleanupLocal)
        }
    }

    private fun friendlyError(error: Exception): String = when (error) {
        is UserFacingException -> error.message ?: "处理失败，请重试"
        is IOException -> "下载或保存中断，请检查网络和剩余存储空间后重试"
        else -> "处理失败，请稍后重试（${error.javaClass.simpleName}）"
    }

    private fun updateTask(
        taskId: String,
        persist: Boolean = true,
        transform: (DownloadTask) -> DownloadTask,
    ) {
        _tasks.update { list ->
            list.map { if (it.id == taskId) transform(it) else it }
        }
        if (persist) requestPersist()
    }

    private fun requestPersist() {
        persistence.trySend(_tasks.value.toList())
    }

    private companion object {
        const val MAX_VIDEO_AUTO_RETRIES = 2
        const val AUTO_RETRY_DELAY_MS = 1500L
    }
}
