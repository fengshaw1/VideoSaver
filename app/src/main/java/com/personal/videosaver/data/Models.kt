package com.personal.videosaver.data

class UserFacingException(message: String, cause: Throwable? = null) : Exception(message, cause)

enum class TaskStatus {
    QUEUED,
    RESOLVING,
    DOWNLOADING,
    SAVING,
    AWAITING_SELECTION,
    COMPLETED,
    FAILED,
    CANCELED,
}

enum class MediaType {
    UNKNOWN,
    VIDEO,
    IMAGES,
}

/** An image in a gallery post. Index is the zero-based position in the original post. */
data class ImageItem(
    val index: Int,
    val candidates: List<String>,
    val width: Int? = null,
    val height: Int? = null,
) {
    val previewUrl: String get() = candidates.first()
}

data class DownloadTask(
    val id: String,
    val rawInput: String,
    val videoId: String? = null,
    val title: String? = null,
    val author: String? = null,
    val status: TaskStatus = TaskStatus.QUEUED,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long? = null,
    val message: String? = null,
    val savedName: String? = null,
    val retryable: Boolean = true,
    /** Time first added to the queue. Retrying or reopening selection keeps the original time. */
    val createdAt: Long = 0L,
    val mediaType: MediaType = MediaType.UNKNOWN,
    val images: List<ImageItem> = emptyList(),
    val selectedImageIndices: Set<Int> = emptySet(),
    val savedNames: List<String> = emptyList(),
    val completedItems: Int = 0,
    val totalItems: Int = 0,
) {
    val isActive: Boolean
        get() = status == TaskStatus.RESOLVING ||
            status == TaskStatus.DOWNLOADING ||
            status == TaskStatus.SAVING
}

data class VideoSource(
    val url: String,
    val field: String,
    val mayHaveWatermark: Boolean,
)

data class VideoInfo(
    override val videoId: String,
    override val title: String,
    override val author: String,
    val sources: List<VideoSource>,
) : PostInfo {
    val outputName: String
        get() {
            val cleanAuthor = DouyinParser.safeNamePart(author, "")
            return if (cleanAuthor.isBlank()) "$videoId.mp4" else "$cleanAuthor-$videoId.mp4"
        }

    override val baseName: String get() = outputName.removeSuffix(".mp4")
}

sealed interface PostInfo {
    val videoId: String
    val title: String
    val author: String
    val baseName: String
}

data class ImagePostInfo(
    override val videoId: String,
    override val title: String,
    override val author: String,
    val images: List<ImageItem>,
) : PostInfo {
    override val baseName: String
        get() {
            val cleanAuthor = DouyinParser.safeNamePart(author, "")
            return if (cleanAuthor.isBlank()) videoId else "$cleanAuthor-$videoId"
        }

    fun imageFileName(index: Int, extension: String): String {
        val cleanExtension = extension.trimStart('.').lowercase().ifBlank { "jpg" }
        return "$baseName-${index + 1}.$cleanExtension"
    }
}
