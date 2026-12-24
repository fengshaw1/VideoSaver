package com.personal.videosaver.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TaskStoreTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val galleryId = "7412345678901234567"

    private fun imageTask(): DownloadTask = DownloadTask(
        id = "task-image",
        rawInput = "https://v.douyin.com/abc/",
        videoId = galleryId,
        title = "周末图集 \"测试\" }",
        author = "摄影:作者",
        status = TaskStatus.AWAITING_SELECTION,
        createdAt = 1_700_000_001_000L,
        mediaType = MediaType.IMAGES,
        images = listOf(
            ImageItem(0, listOf("https://cdn.example.com/a.webp", "https://cdn.example.com/a.jpg"), 1080, 1440),
            ImageItem(2, listOf("https://cdn.example.com/c.png"), 720, null),
        ),
        selectedImageIndices = setOf(0, 2),
        savedNames = listOf("摄影_作者-$galleryId-3.png"),
        completedItems = 1,
        totalItems = 2,
        message = "进行中",
        retryable = true,
    )

    private fun videoTask(): DownloadTask = DownloadTask(
        id = "task-video",
        rawInput = galleryId,
        videoId = galleryId,
        title = "普通视频",
        author = "作者",
        status = TaskStatus.COMPLETED,
        downloadedBytes = 2048,
        totalBytes = 2048,
        savedName = "作者-$galleryId.mp4",
        message = "已保存到相册 Movies/Douyin",
        retryable = true,
        createdAt = 1_700_000_002_000L,
        mediaType = MediaType.VIDEO,
    )

    @Test
    fun savesAndLoadsBothGalleryAndVideoRecordsExactly() {
        val store = TaskStore(temp.newFile("queue.json"))
        val tasks = listOf(videoTask(), imageTask()) // newest timestamp first

        store.save(tasks)
        val loaded = store.load()

        assertEquals(tasks, loaded)
        assertEquals(setOf(0, 2), loaded[1].selectedImageIndices)
    }

    @Test
    fun corruptOrMissingFileDoesNotCrashQueueRestore() {
        val file = temp.newFile("queue.json")
        file.writeText("{ definitely not json")
        assertTrue(TaskStore(file).load().isEmpty())
        file.delete()
        assertTrue(TaskStore(file).load().isEmpty())
    }

    @Test
    fun savingLaterSnapshotReplacesFileAndLeavesNoTempFile() {
        val file = temp.newFile("queue.json")
        val store = TaskStore(file)
        store.save(listOf(imageTask(), videoTask()))
        store.save(listOf(videoTask()))
        assertEquals(listOf(videoTask()), store.load())
        assertEquals(false, java.io.File(file.parentFile, file.name + ".tmp").exists())
    }

    @Test
    fun recoveryTurnsInFlightVideoIntoQueuedAndResetsTransientProgress() {
        val running = videoTask().copy(
            status = TaskStatus.DOWNLOADING,
            downloadedBytes = 100,
            totalBytes = 500,
            message = "正在下载",
            savedName = "partial.mp4",
        )
        val recovered = TaskRecovery.recover(listOf(running)).single()

        assertEquals(TaskStatus.QUEUED, recovered.status)
        assertEquals(0L, recovered.downloadedBytes)
        assertNull(recovered.totalBytes)
        assertNull(recovered.savedName)
        assertTrue(recovered.message.orEmpty().contains("已恢复排队"))
        assertEquals(running.title, recovered.title)
        assertEquals(MediaType.VIDEO, recovered.mediaType)
    }

    @Test
    fun recoveryKeepsGallerySelectionAndMetadataForResume() {
        val running = imageTask().copy(
            status = TaskStatus.DOWNLOADING,
            savedNames = listOf("already-saved.jpg"),
            completedItems = 1,
            downloadedBytes = 9,
            totalBytes = 20,
            message = "正在处理第 2 张",
        )
        val recovered = TaskRecovery.recover(listOf(running)).single()

        assertEquals(TaskStatus.QUEUED, recovered.status)
        assertEquals(MediaType.IMAGES, recovered.mediaType)
        assertEquals(running.images, recovered.images)
        assertEquals(running.selectedImageIndices, recovered.selectedImageIndices)
        assertEquals(0, recovered.completedItems)
        assertEquals(2, recovered.totalItems)
        assertTrue(recovered.savedNames.isEmpty())
        assertNull(recovered.totalBytes)
        assertTrue(recovered.message.orEmpty().contains("已恢复排队"))
    }

    @Test
    fun recoveryLeavesAwaitingSelectionAndFinishedRecordsUntouched() {
        val awaiting = imageTask().copy(status = TaskStatus.AWAITING_SELECTION, downloadedBytes = 0, totalBytes = null, message = null)
        val completed = videoTask()
        val failed = imageTask().copy(status = TaskStatus.FAILED, message = "失败信息", savedNames = listOf("ok.jpg"))
        val canceled = imageTask().copy(status = TaskStatus.CANCELED, message = "已取消")
        val result = TaskRecovery.recover(listOf(awaiting, completed, failed, canceled))

        assertEquals(listOf(awaiting, completed, failed, canceled), result)
    }

    @Test
    fun missingOptionalFieldsStillDecodeEmptyDefaults() {
        val file = temp.newFile("queue.json")
        file.writeText(
            """{"version":1,"tasks":[{"id":"minimal","rawInput":"1234567890123456789","status":"QUEUED","retryable":true}]}""",
        )
        val task = TaskStore(file).load().single()
        assertEquals("minimal", task.id)
        assertEquals(TaskStatus.QUEUED, task.status)
        assertEquals(MediaType.UNKNOWN, task.mediaType)
        assertEquals(0L, task.createdAt)
        assertTrue(task.images.isEmpty())
        assertTrue(task.selectedImageIndices.isEmpty())
    }

    @Test
    fun queueOrderPlacesMostRecentlyCreatedTaskAtTopRegardlessOfInputOrder() {
        val newest = videoTask().copy(id = "newest", createdAt = 3_000L)
        val oldest = videoTask().copy(id = "oldest", createdAt = 1_000L)
        val middle = videoTask().copy(id = "middle", createdAt = 2_000L)

        val sorted = QueueOrder.sort(listOf(newest, oldest, middle))

        assertEquals(listOf("newest", "middle", "oldest"), sorted.map { it.id })
    }

    @Test
    fun equalAndLegacyZeroTimestampsStayStableAndOldRecordsRemainLast() {
        val first = videoTask().copy(id = "first", createdAt = 0L)
        val second = videoTask().copy(id = "second", createdAt = 0L)
        val tiedA = videoTask().copy(id = "tied-a", createdAt = 5_000L)
        val tiedB = videoTask().copy(id = "tied-b", createdAt = 5_000L)

        val sorted = QueueOrder.sort(listOf(tiedA, second, tiedB, first))

        assertEquals(listOf("tied-a", "tied-b", "second", "first"), sorted.map { it.id })
    }

    @Test
    fun storePersistsCreatedAtAndLoadsNewestFirst() {
        val file = temp.newFile("queue-sorted.json")
        val store = TaskStore(file)
        val newest = videoTask().copy(id = "newest", createdAt = 9_000L)
        val oldest = imageTask().copy(id = "oldest", createdAt = 3_000L)
        val middle = videoTask().copy(id = "middle", createdAt = 5_000L)

        store.save(listOf(newest, oldest, middle))
        val loaded = store.load()

        assertEquals(listOf("newest", "middle", "oldest"), loaded.map { it.id })
        assertEquals(listOf(9_000L, 5_000L, 3_000L), loaded.map { it.createdAt })
        assertEquals(9_000L, loaded.first().createdAt)
    }
}
