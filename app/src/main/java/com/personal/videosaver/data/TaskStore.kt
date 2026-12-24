package com.personal.videosaver.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Durable, human-readable record of the download queue. No cookies or account data are stored. */
class TaskStore(private val file: File) {
    fun save(tasks: List<DownloadTask>) {
        val ordered = QueueOrder.sort(tasks)
        val root = JSONObject()
            .put("version", 1)
            .put("tasks", JSONArray().apply {
                ordered.forEach { put(encodeTask(it)) }
            })
        val parent = file.parentFile
        if (parent != null && !parent.exists()) parent.mkdirs()
        val temp = File(parent, file.name + ".tmp")
        temp.writeText(root.toString())
        if (file.exists()) file.delete()
        if (!temp.renameTo(file)) {
            file.writeText(root.toString())
            temp.delete()
        }
    }

    fun load(): List<DownloadTask> {
        if (!file.exists()) return emptyList()
        return try {
            val root = JSONObject(file.readText())
            val array = root.optJSONArray("tasks") ?: return emptyList()
            buildList {
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    runCatching { decodeTask(item) }.getOrNull()?.let(::add)
                }
            }.let(QueueOrder::sort)
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun encodeTask(task: DownloadTask): JSONObject = JSONObject().apply {
        put("id", task.id)
        put("rawInput", task.rawInput)
        put("videoId", task.videoId ?: JSONObject.NULL)
        put("title", task.title ?: JSONObject.NULL)
        put("author", task.author ?: JSONObject.NULL)
        put("status", task.status.name)
        put("downloadedBytes", task.downloadedBytes)
        put("totalBytes", task.totalBytes ?: JSONObject.NULL)
        put("message", task.message ?: JSONObject.NULL)
        put("savedName", task.savedName ?: JSONObject.NULL)
        put("retryable", task.retryable)
        put("createdAt", task.createdAt)
        put("mediaType", task.mediaType.name)
        put("images", JSONArray().apply {
            task.images.forEach { image ->
                put(JSONObject().apply {
                    put("index", image.index)
                    put("candidates", JSONArray(image.candidates))
                    put("width", image.width ?: JSONObject.NULL)
                    put("height", image.height ?: JSONObject.NULL)
                })
            }
        })
        put("selectedImageIndices", JSONArray(task.selectedImageIndices.sorted()))
        put("savedNames", JSONArray(task.savedNames))
        put("completedItems", task.completedItems)
        put("totalItems", task.totalItems)
    }

    private fun decodeTask(json: JSONObject): DownloadTask {
        val images = mutableListOf<ImageItem>()
        json.optJSONArray("images")?.let { array ->
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val candidates = mutableListOf<String>()
                item.optJSONArray("candidates")?.let { list ->
                    for (j in 0 until list.length()) {
                        val value = if (list.isNull(j)) "" else list.optString(j)
                        if (value.isNotBlank()) candidates += value
                    }
                }
                if (candidates.isNotEmpty()) {
                    images += ImageItem(
                        index = item.optInt("index", i),
                        candidates = candidates,
                        width = item.optionalInt("width"),
                        height = item.optionalInt("height"),
                    )
                }
            }
        }
        val selected = mutableSetOf<Int>()
        json.optJSONArray("selectedImageIndices")?.let { array ->
            for (i in 0 until array.length()) selected += array.optInt(i, -1)
        }
        selected.remove(-1)
        val savedNames = mutableListOf<String>()
        json.optJSONArray("savedNames")?.let { array ->
            for (i in 0 until array.length()) {
                val name = if (array.isNull(i)) "" else array.optString(i)
                if (name.isNotBlank()) savedNames += name
            }
        }
        return DownloadTask(
            id = json.getString("id"),
            rawInput = json.optString("rawInput"),
            videoId = json.optionalString("videoId"),
            title = json.optionalString("title"),
            author = json.optionalString("author"),
            status = runCatching { TaskStatus.valueOf(json.getString("status")) }
                .getOrDefault(TaskStatus.FAILED),
            downloadedBytes = json.optLong("downloadedBytes", 0L),
            totalBytes = json.optionalLong("totalBytes"),
            message = json.optionalString("message"),
            savedName = json.optionalString("savedName"),
            retryable = json.optBoolean("retryable", true),
            createdAt = json.optionalLong("createdAt") ?: 0L,
            mediaType = runCatching { MediaType.valueOf(json.optString("mediaType", "UNKNOWN")) }
                .getOrDefault(MediaType.UNKNOWN),
            images = images,
            selectedImageIndices = selected,
            savedNames = savedNames,
            completedItems = json.optInt("completedItems", 0),
            totalItems = json.optInt("totalItems", 0),
        )
    }

    private fun JSONObject.optionalString(key: String): String? =
        if (!has(key) || isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }

    private fun JSONObject.optionalLong(key: String): Long? =
        if (!has(key) || isNull(key)) null else optLong(key)

    private fun JSONObject.optionalInt(key: String): Int? =
        if (!has(key) || isNull(key)) null else optInt(key).takeIf { it > 0 }
}

/** Newest first; equal timestamps (including migrated legacy records) keep stored order. */
object QueueOrder {
    fun sort(tasks: List<DownloadTask>): List<DownloadTask> {
        return tasks.withIndex().sortedWith(Comparator { a, b ->
            val byTime = b.value.createdAt.compareTo(a.value.createdAt)
            if (byTime != 0) byTime else a.index.compareTo(b.index)
        }).map { it.value }
    }
}

/** Converts records left in an in-flight state by process death back into resumable tasks. */
object TaskRecovery {
    fun recover(tasks: List<DownloadTask>): List<DownloadTask> = tasks.map { task ->
        when (task.status) {
            TaskStatus.RESOLVING, TaskStatus.DOWNLOADING, TaskStatus.SAVING -> {
                val isImages = task.mediaType == MediaType.IMAGES
                task.copy(
                    status = TaskStatus.QUEUED,
                    downloadedBytes = 0L,
                    totalBytes = null,
                    message = "上次退出时未完成，已恢复排队",
                    savedName = null,
                    savedNames = emptyList(),
                    completedItems = 0,
                    totalItems = if (isImages) task.selectedImageIndices.size else 0,
                )
            }
            TaskStatus.QUEUED -> task.copy(
                downloadedBytes = 0L,
                totalBytes = null,
                message = null,
            )
            TaskStatus.AWAITING_SELECTION -> task.copy(
                downloadedBytes = 0L,
                totalBytes = null,
                message = null,
            )
            else -> task
        }
    }
}
