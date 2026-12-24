package com.personal.videosaver.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.HourglassEmpty
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.personal.videosaver.AppViewModel
import com.personal.videosaver.data.DownloadTask
import com.personal.videosaver.data.DouyinRepository
import com.personal.videosaver.data.MediaType
import com.personal.videosaver.data.TaskStatus
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun AppScreen(viewModel: AppViewModel) {
    val tasks by viewModel.tasks.collectAsStateWithLifecycle()
    val input by viewModel.input.collectAsStateWithLifecycle()
    val notice by viewModel.notice.collectAsStateWithLifecycle()
    val clipboard = LocalClipboardManager.current
    val focusManager = LocalFocusManager.current
    val view = LocalView.current
    val hasActiveTask = tasks.any { it.isActive }
    var pendingDelete by remember { mutableStateOf<DownloadTask?>(null) }

    // V1 keeps the display awake while a transfer is active so the process is less likely to be
    // frozen on aggressive OEM ROMs. Downloads continue in the ViewModel while the activity lives.
    DisposableEffect(hasActiveTask) {
        view.keepScreenOn = hasActiveTask
        onDispose { view.keepScreenOn = false }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        AppColors.Background,
                        AppColors.BackgroundSoft,
                        Color(0xFF091119),
                    ),
                ),
            ),
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "header") { Header() }
            item(key = "input") {
                InputCard(
                    input = input,
                    notice = notice,
                    onInputChange = viewModel::updateInput,
                    onPaste = {
                        val pasted = runCatching { clipboard.getText()?.text?.trim() }
                            .getOrNull().orEmpty()
                        if (pasted.isBlank()) {
                            viewModel.showNotice("剪贴板里没有可粘贴的文字")
                        } else {
                            viewModel.updateInput(
                                if (input.isBlank()) pasted else input.trimEnd() + "\n" + pasted,
                            )
                            viewModel.showNotice("已粘贴剪贴板内容，点击“开始下载”加入任务")
                        }
                    },
                    onClear = viewModel::clearInput,
                    onStart = {
                        focusManager.clearFocus()
                        viewModel.enqueueInput()
                    },
                )
            }
            item(key = "queue") {
                QueueHeader(
                    tasks = tasks,
                    onClearFinished = viewModel::clearFinished,
                )
            }
            if (tasks.isEmpty()) {
                item(key = "empty") { EmptyState() }
            } else {
                items(items = tasks, key = { it.id }) { task ->
                    TaskCard(
                        task = task,
                        onRetry = { viewModel.retryTask(task.id) },
                        onCancel = viewModel::cancelCurrentTask,
                        onToggleImage = { index -> viewModel.toggleImageSelection(task.id, index) },
                        onSelectAll = { selected -> viewModel.selectAllImages(task.id, selected) },
                        onConfirmImages = { viewModel.confirmImageSelection(task.id) },
                        onDelete = { pendingDelete = task },
                        onReopenImages = { viewModel.reopenImageSelection(task.id) },
                    )
                }
            }
            item(key = "footer") { Footer() }
        }
        pendingDelete?.let { task ->
            AlertDialog(
                onDismissRequest = { pendingDelete = null },
                containerColor = AppColors.Panel,
                title = {
                    Text(
                        "删除这条记录？",
                        color = AppColors.Text,
                        fontWeight = FontWeight.SemiBold,
                    )
                },
                text = {
                    Text(
                        if (task.mediaType == MediaType.IMAGES && task.status == TaskStatus.COMPLETED) {
                            "只会删除下载队列里的这条记录，相册 Pictures/Douyin 中已经保存的图片不会被删除。"
                        } else {
                            "只会删除下载队列里的这条记录及未完成的临时文件，相册中已经保存的文件不会被删除。"
                        },
                        color = AppColors.Muted,
                        fontSize = 14.sp,
                        lineHeight = 21.sp,
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            pendingDelete = null
                            viewModel.removeTask(task.id)
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = AppColors.Error),
                    ) {
                        Text("删除记录", fontWeight = FontWeight.SemiBold)
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = { pendingDelete = null },
                        colors = ButtonDefaults.textButtonColors(contentColor = AppColors.Muted),
                    ) {
                        Text("取消")
                    }
                },
            )
        }
    }
}

@Composable
private fun Header() {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(AppColors.Mint),
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = "ANDROID · 自用工具",
                color = AppColors.Mint,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 1.4.sp,
            )
        }
        Text(
            text = "把喜欢的视频和图片\n稳稳存进相册",
            color = AppColors.Text,
            style = MaterialTheme.typography.headlineMedium.copy(
                fontWeight = FontWeight.ExtraBold,
                lineHeight = 37.sp,
                letterSpacing = (-0.4).sp,
            ),
        )
        Text(
            text = "粘贴抖音分享链接；视频直接下载，图文作品可以逐张挑选图片。",
            color = AppColors.Muted,
            fontSize = 14.sp,
            lineHeight = 22.sp,
        )
    }
}

@Composable
private fun InputCard(
    input: String,
    notice: String,
    onInputChange: (String) -> Unit,
    onPaste: () -> Unit,
    onClear: () -> Unit,
    onStart: () -> Unit,
) {
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(AppColors.Panel)
            .border(1.dp, AppColors.Stroke, shape)
            .padding(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "分享链接",
                color = AppColors.Text,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            )
            Spacer(Modifier.weight(1f))
            Text("视频 · 图文 · 整段文案", color = AppColors.Dim, fontSize = 11.sp)
        }
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = input,
            onValueChange = onInputChange,
            modifier = Modifier.fillMaxWidth(),
            minLines = 3,
            maxLines = 7,
            placeholder = {
                Text(
                    "粘贴分享文案或链接，可一次粘贴多条…",
                    color = AppColors.Dim,
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                )
            },
            textStyle = TextStyle(color = AppColors.Text, fontSize = 15.sp, lineHeight = 22.sp),
            shape = RoundedCornerShape(16.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = AppColors.Text,
                unfocusedTextColor = AppColors.Text,
                focusedContainerColor = AppColors.Background.copy(alpha = 0.55f),
                unfocusedContainerColor = AppColors.Background.copy(alpha = 0.55f),
                focusedBorderColor = AppColors.Mint,
                unfocusedBorderColor = AppColors.Stroke,
                cursorColor = AppColors.Mint,
                focusedPlaceholderColor = AppColors.Dim,
                unfocusedPlaceholderColor = AppColors.Dim,
            ),
        )
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                onClick = onPaste,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = AppColors.Muted),
            ) {
                Icon(Icons.Rounded.ContentPaste, null, Modifier.size(17.dp))
                Spacer(Modifier.width(4.dp))
                Text("粘贴", fontSize = 13.sp)
            }
            TextButton(
                onClick = onClear,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = AppColors.Muted),
            ) {
                Icon(Icons.Rounded.DeleteSweep, null, Modifier.size(17.dp))
                Spacer(Modifier.width(4.dp))
                Text("清空", fontSize = 13.sp)
            }
            Spacer(Modifier.weight(1f))
            Button(
                onClick = onStart,
                shape = RoundedCornerShape(15.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 11.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AppColors.Mint,
                    contentColor = AppColors.Background,
                ),
            ) {
                Icon(Icons.Rounded.Download, null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("开始下载", fontWeight = FontWeight.Bold, fontSize = 14.sp)
            }
        }
        if (notice.isNotBlank()) {
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(AppColors.Mint.copy(alpha = 0.08f))
                    .padding(horizontal = 10.dp, vertical = 9.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Box(
                    modifier = Modifier
                        .padding(top = 5.dp)
                        .size(5.dp)
                        .clip(CircleShape)
                        .background(AppColors.Mint),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    notice,
                    color = AppColors.Mint,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                )
            }
        }
    }
}

@Composable
private fun QueueHeader(
    tasks: List<DownloadTask>,
    onClearFinished: () -> Unit,
) {
    val activeCount = tasks.count {
        it.isActive || it.status == TaskStatus.QUEUED || it.status == TaskStatus.AWAITING_SELECTION
    }
    val completedCount = tasks.count { it.status == TaskStatus.COMPLETED }
    val hasFinished = tasks.any {
        it.status == TaskStatus.COMPLETED ||
            it.status == TaskStatus.FAILED ||
            it.status == TaskStatus.CANCELED
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                "下载队列",
                color = AppColors.Text,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
            )
            Spacer(Modifier.height(2.dp))
            Text(
                if (tasks.isEmpty()) {
                    "一次一条，最新加入的排在最上面"
                } else {
                    "共 ${tasks.size} 条 · 最新在前 · 进行中 $activeCount · 已完成 $completedCount"
                },
                color = AppColors.Muted,
                fontSize = 12.sp,
            )
        }
        if (hasFinished) {
            TextButton(
                onClick = onClearFinished,
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = AppColors.Muted),
            ) {
                Icon(Icons.Rounded.DeleteSweep, null, Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("清理记录", fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun EmptyState() {
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(AppColors.Panel.copy(alpha = 0.6f))
            .border(1.dp, AppColors.Stroke.copy(alpha = 0.75f), shape)
            .padding(horizontal = 24.dp, vertical = 28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(60.dp)
                .clip(RoundedCornerShape(19.dp))
                .background(AppColors.Mint.copy(alpha = 0.09f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                Icons.Rounded.Movie,
                contentDescription = null,
                tint = AppColors.Mint,
                modifier = Modifier.size(30.dp),
            )
        }
        Spacer(Modifier.height(15.dp))
        Text(
            "还没有下载记录",
            color = AppColors.Text,
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        )
        Spacer(Modifier.height(7.dp))
        Text(
            "在抖音复制公开视频或图文的分享链接后回到这里粘贴。视频会直接入队，图文会先让你挑选要保存的图片。",
            color = AppColors.Muted,
            fontSize = 13.sp,
            lineHeight = 20.sp,
            textAlign = TextAlign.Center,
        )
    }
}

private data class StatusVisual(
    val label: String,
    val color: Color,
    val icon: ImageVector,
)

private fun statusVisual(status: TaskStatus): StatusVisual = when (status) {
    TaskStatus.QUEUED -> StatusVisual("等待中", AppColors.Muted, Icons.Rounded.HourglassEmpty)
    TaskStatus.RESOLVING -> StatusVisual("解析中", AppColors.Mint, Icons.Rounded.Sync)
    TaskStatus.DOWNLOADING -> StatusVisual("下载中", AppColors.Mint, Icons.Rounded.Download)
    TaskStatus.SAVING -> StatusVisual("写入相册", AppColors.Coral, Icons.Rounded.Folder)
    TaskStatus.AWAITING_SELECTION -> StatusVisual("选择图片", AppColors.Warning, Icons.Rounded.PhotoLibrary)
    TaskStatus.COMPLETED -> StatusVisual("已完成", AppColors.Success, Icons.Rounded.CheckCircle)
    TaskStatus.FAILED -> StatusVisual("失败", AppColors.Error, Icons.Rounded.ErrorOutline)
    TaskStatus.CANCELED -> StatusVisual("已取消", AppColors.Muted, Icons.Rounded.Close)
}

@Composable
private fun TaskCard(
    task: DownloadTask,
    onRetry: () -> Unit,
    onCancel: () -> Unit,
    onToggleImage: (Int) -> Unit,
    onSelectAll: (Boolean) -> Unit,
    onConfirmImages: () -> Unit,
    onDelete: () -> Unit,
    onReopenImages: () -> Unit,
) {
    val visual = statusVisual(task.status)
    val shape = RoundedCornerShape(22.dp)
    val displayTitle = task.title ?: when (task.status) {
        TaskStatus.RESOLVING -> "正在读取作品信息…"
        TaskStatus.QUEUED -> "等待解析作品…"
        else -> task.rawInput.trim().take(80).ifBlank { "未命名任务" }
    }
    val meta = buildList {
        task.author?.takeIf { it.isNotBlank() }?.let { add("@$it") }
        task.videoId?.takeIf { it.isNotBlank() }?.let { add("ID $it") }
        if (task.createdAt > 0L) add(formatQueueTime(task.createdAt))
    }.joinToString(" · ")

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(AppColors.Panel)
            .border(1.dp, AppColors.Stroke.copy(alpha = 0.9f), shape)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(visual.color.copy(alpha = 0.11f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(visual.icon, null, tint = visual.color, modifier = Modifier.size(21.dp))
            }
            Spacer(Modifier.width(11.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    displayTitle,
                    color = AppColors.Text,
                    fontSize = 15.5.sp,
                    lineHeight = 21.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (meta.isNotBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        meta,
                        color = AppColors.Muted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Text(
                visual.label,
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(visual.color.copy(alpha = 0.12f))
                    .padding(horizontal = 9.dp, vertical = 5.dp),
                color = visual.color,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }

        if (task.status == TaskStatus.AWAITING_SELECTION && task.images.isNotEmpty()) {
            val selectedCount = task.selectedImageIndices.size
            val allSelected = selectedCount == task.images.size
            Spacer(Modifier.height(14.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "选择要保存的图片",
                    color = AppColors.Text,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.weight(1f))
                Text(
                    "已选 $selectedCount / ${task.images.size}",
                    color = AppColors.Mint,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
            Spacer(Modifier.height(9.dp))
            ImageSelectionGrid(
                task = task,
                onToggleImage = onToggleImage,
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = { onSelectAll(!allSelected) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    colors = ButtonDefaults.textButtonColors(contentColor = AppColors.Muted),
                ) {
                    Text(
                        if (allSelected) "取消全选" else "全选",
                        fontSize = 12.5.sp,
                    )
                }
                Spacer(Modifier.weight(1f))
                Button(
                    onClick = onConfirmImages,
                    enabled = selectedCount > 0,
                    shape = RoundedCornerShape(13.dp),
                    contentPadding = PaddingValues(horizontal = 13.dp, vertical = 9.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AppColors.Mint,
                        contentColor = AppColors.Background,
                        disabledContainerColor = AppColors.Stroke,
                        disabledContentColor = AppColors.Dim,
                    ),
                ) {
                    Icon(Icons.Rounded.PhotoLibrary, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("保存所选 ($selectedCount)", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
            Text(
                "图片将保存到相册 Pictures/Douyin。未勾选的图片不会下载。",
                color = AppColors.Dim,
                fontSize = 11.5.sp,
                lineHeight = 17.sp,
            )
        }

        if (task.status == TaskStatus.DOWNLOADING) {
            if (task.mediaType == MediaType.IMAGES) {
                val totalCount = task.totalItems.coerceAtLeast(1)
                val fraction = (task.completedItems.toFloat() / totalCount.toFloat()).coerceIn(0f, 1f)
                Spacer(Modifier.height(14.dp))
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(6.dp)
                        .clip(CircleShape),
                    color = AppColors.Coral,
                    trackColor = AppColors.Stroke,
                )
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "已处理 ${task.completedItems} / ${task.totalItems} 张",
                        color = AppColors.Muted,
                        fontSize = 12.sp,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        "${(fraction * 100).toInt()}%",
                        color = AppColors.Coral,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                task.message?.let { detail ->
                    Spacer(Modifier.height(5.dp))
                    Text(
                        detail,
                        color = AppColors.Muted,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                    )
                }
            } else {
                val total = task.totalBytes
                val fraction = if (total != null && total > 0) {
                    (task.downloadedBytes.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                } else {
                    null
                }
                Spacer(Modifier.height(14.dp))
                if (fraction != null) {
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape),
                        color = AppColors.Mint,
                        trackColor = AppColors.Stroke,
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape),
                        color = AppColors.Mint,
                        trackColor = AppColors.Stroke,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (total != null && total > 0) {
                            "${formatBytes(task.downloadedBytes)} / ${formatBytes(total)}"
                        } else {
                            "已下载 ${formatBytes(task.downloadedBytes)}"
                        },
                        color = AppColors.Muted,
                        fontSize = 12.sp,
                    )
                    if (fraction != null) {
                        Spacer(Modifier.weight(1f))
                        Text(
                            "${(fraction * 100).toInt()}%",
                            color = AppColors.Mint,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        if (task.status == TaskStatus.RESOLVING) {
            Spacer(Modifier.height(12.dp))
            LinearProgressIndicator(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(4.dp)
                    .clip(CircleShape),
                color = AppColors.Mint,
                trackColor = AppColors.Stroke,
            )
        }

        if (task.status == TaskStatus.SAVING) {
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(13.dp))
                    .background(AppColors.Coral.copy(alpha = 0.08f))
                    .padding(horizontal = 11.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Rounded.FolderOpen,
                    null,
                    tint = AppColors.Coral,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    "正在写入相册 Movies/Douyin，请稍候…",
                    color = AppColors.Coral,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                )
            }
        }

        if (task.status == TaskStatus.COMPLETED) {
            Spacer(Modifier.height(12.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(13.dp))
                    .background(AppColors.Success.copy(alpha = 0.08f))
                    .padding(horizontal = 11.dp, vertical = 9.dp),
            ) {
                Text(
                    task.message ?: "已完成",
                    color = AppColors.Success,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                )
                val savedSummary = when {
                    task.savedNames.isNotEmpty() -> {
                        val preview = task.savedNames.take(2).joinToString("、")
                        if (task.savedNames.size > 2) "$preview 等 ${task.savedNames.size} 张" else preview
                    }
                    else -> task.savedName.orEmpty()
                }
                if (savedSummary.isNotBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        savedSummary,
                        color = AppColors.Muted,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        if (task.status == TaskStatus.FAILED) {
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(13.dp))
                    .background(AppColors.Error.copy(alpha = 0.08f))
                    .padding(horizontal = 11.dp, vertical = 9.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(
                    Icons.Rounded.ErrorOutline,
                    null,
                    tint = AppColors.Error,
                    modifier = Modifier
                        .padding(top = 1.dp)
                        .size(16.dp),
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    task.message ?: "处理失败，请重试",
                    color = AppColors.Error,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                )
            }
        }

        if (task.status == TaskStatus.CANCELED) {
            Spacer(Modifier.height(10.dp))
            Text(
                task.message ?: "已取消，可点击重试继续",
                color = AppColors.Muted,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
        }

        val showCancel = task.status == TaskStatus.RESOLVING || task.status == TaskStatus.DOWNLOADING
        val showRetry = task.retryable &&
            (task.status == TaskStatus.FAILED || task.status == TaskStatus.CANCELED)
        val showReopen = task.mediaType == MediaType.IMAGES &&
            task.images.isNotEmpty() &&
            (task.status == TaskStatus.COMPLETED ||
                task.status == TaskStatus.FAILED ||
                task.status == TaskStatus.CANCELED)
        val canDelete = !task.isActive
        if (canDelete || showCancel || showRetry || showReopen) {
            Spacer(Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (canDelete) {
                    TextButton(
                        onClick = onDelete,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        colors = ButtonDefaults.textButtonColors(contentColor = AppColors.Muted),
                    ) {
                        Icon(Icons.Rounded.DeleteOutline, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(3.dp))
                        Text(
                            if (task.status == TaskStatus.COMPLETED ||
                                task.status == TaskStatus.FAILED ||
                                task.status == TaskStatus.CANCELED
                            ) {
                                "删除记录"
                            } else {
                                "移除"
                            },
                            fontSize = 12.5.sp,
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                if (showCancel) {
                    TextButton(
                        onClick = onCancel,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        colors = ButtonDefaults.textButtonColors(contentColor = AppColors.Error),
                    ) {
                        Icon(Icons.Rounded.Close, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("取消", fontSize = 12.5.sp)
                    }
                }
                if (showReopen) {
                    TextButton(
                        onClick = onReopenImages,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        colors = ButtonDefaults.textButtonColors(contentColor = AppColors.Warning),
                    ) {
                        Icon(Icons.Rounded.PhotoLibrary, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(3.dp))
                        Text(
                            if (task.status == TaskStatus.COMPLETED) "再选图片" else "重新选图",
                            fontSize = 12.5.sp,
                        )
                    }
                }
                if (showRetry) {
                    TextButton(
                        onClick = onRetry,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        colors = ButtonDefaults.textButtonColors(contentColor = AppColors.Mint),
                    ) {
                        Icon(Icons.Rounded.Refresh, null, Modifier.size(16.dp))
                        Spacer(Modifier.width(3.dp))
                        Text("重试", fontSize = 12.5.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun ImageSelectionGrid(
    task: DownloadTask,
    onToggleImage: (Int) -> Unit,
) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        task.images.chunked(3).forEach { rowImages ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowImages.forEach { image ->
                    val selected = image.index in task.selectedImageIndices
                    val tileShape = RoundedCornerShape(14.dp)
                    val previewRequest = remember(image.previewUrl) {
                        ImageRequest.Builder(context)
                            .data(image.previewUrl)
                            .addHeader("User-Agent", DouyinRepository.USER_AGENT)
                            .addHeader("Referer", "https://www.douyin.com/")
                            .build()
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .aspectRatio(0.82f)
                            .clip(tileShape)
                            .background(AppColors.PanelRaised)
                            .border(
                                width = if (selected) 2.dp else 1.dp,
                                color = if (selected) AppColors.Mint else AppColors.Stroke,
                                shape = tileShape,
                            )
                            .clickable { onToggleImage(image.index) },
                    ) {
                        AsyncImage(
                            model = previewRequest,
                            contentDescription = "第 ${image.index + 1} 张图片",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                        )
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .background(
                                    Brush.verticalGradient(
                                        listOf(
                                            Color.Transparent,
                                            Color.Black.copy(alpha = 0.55f),
                                        ),
                                    ),
                                ),
                        )
                        if (!selected) {
                            Box(
                                modifier = Modifier
                                    .matchParentSize()
                                    .background(Color.Black.copy(alpha = 0.32f)),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(6.dp)
                                .size(23.dp)
                                .clip(CircleShape)
                                .background(
                                    if (selected) AppColors.Mint else Color.Black.copy(alpha = 0.35f),
                                )
                                .border(
                                    1.dp,
                                    if (selected) AppColors.Mint else Color.White.copy(alpha = 0.7f),
                                    CircleShape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (selected) {
                                Icon(
                                    Icons.Rounded.Check,
                                    contentDescription = "已选择",
                                    tint = AppColors.Background,
                                    modifier = Modifier.size(15.dp),
                                )
                            }
                        }
                        Text(
                            "${image.index + 1}",
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            color = Color.White,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
                repeat(3 - rowImages.size) {
                    Spacer(Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun Footer() {
    Text(
        "made by ShawFrank",
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        color = AppColors.Dim,
        fontSize = 11.sp,
        lineHeight = 17.sp,
        textAlign = TextAlign.Center,
    )
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(Locale.US, "%.0f KB", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb)
    return String.format(Locale.US, "%.2f GB", mb / 1024.0)
}

private fun formatQueueTime(timestamp: Long): String =
    SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(Date(timestamp))
