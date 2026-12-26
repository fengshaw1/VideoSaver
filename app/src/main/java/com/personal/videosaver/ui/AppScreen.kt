package com.personal.videosaver.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.personal.videosaver.AppViewModel
import com.personal.videosaver.R
import com.personal.videosaver.data.DouyinRepository
import com.personal.videosaver.data.DownloadTask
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

    Column(Modifier.fillMaxSize().background(palette.background)) {
        Spacer(
            Modifier
                .fillMaxWidth()
                .windowInsetsTopHeight(WindowInsets.statusBars)
                .background(colorResource(R.color.header_green)),
        )
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .navigationBarsPadding()
                .imePadding(),
            contentPadding = PaddingValues(bottom = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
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
                            viewModel.showNotice("已粘贴，点击“开始下载”加入队列")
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
                containerColor = palette.surface,
                title = {
                    Text(
                        "删除这条记录？",
                        color = palette.onSurface,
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
                        color = palette.onSurfaceVariant,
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
                        colors = ButtonDefaults.textButtonColors(contentColor = palette.error),
                    ) {
                        Text("删除记录", fontWeight = FontWeight.SemiBold)
                    }
                },
                dismissButton = {
                    TextButton(
                        onClick = { pendingDelete = null },
                        colors = ButtonDefaults.textButtonColors(contentColor = palette.onSurfaceVariant),
                    ) {
                        Text("取消")
                    }
                },
            )
        }
    }
}

private val palette
    @Composable get() = MaterialTheme.colorScheme

// At high font scales give each action its own line instead of wrapping the label.
private val stackActions: Boolean
    @Composable get() = LocalConfiguration.current.screenWidthDp < 230 * LocalDensity.current.fontScale

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun InputCard(
    input: String,
    notice: String,
    onInputChange: (String) -> Unit,
    onPaste: () -> Unit,
    onClear: () -> Unit,
    onStart: () -> Unit,
) {
    val headerColor = colorResource(R.color.header_green)
    val dark = isSystemInDarkTheme()
    Box(Modifier.fillMaxWidth()) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(196.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(headerColor, if (dark) Color(0xFF087963) else Color(0xFF14AF87)),
                    ),
                    RoundedCornerShape(bottomStart = 42.dp, bottomEnd = 42.dp),
                ),
        ) {
            Image(
                painterResource(R.drawable.header_leaves),
                contentDescription = null,
                modifier = Modifier.align(Alignment.TopEnd),
                alpha = if (stackActions) 0.35f else 1f,
            )
        }
        Column(Modifier.panelWidth().align(Alignment.TopCenter)) {
            Row(
                modifier = Modifier.padding(top = 20.dp, bottom = 21.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(
                    painterResource(R.drawable.ic_sprout),
                    contentDescription = null,
                    modifier = Modifier
                        .size(52.dp)
                        .background(
                            Brush.verticalGradient(listOf(Color(0xFF1CBB8F), Color(0xFF00826C))),
                            RoundedCornerShape(15.dp),
                        )
                        .border(1.dp, Color.White.copy(alpha = 0.24f), RoundedCornerShape(15.dp)),
                )
                Spacer(Modifier.width(13.dp))
                Column {
                    Text(
                        stringResource(R.string.app_name),
                        style = LocalTextStyle.current.copy(lineBreak = LineBreak.Heading),
                        color = Color.White,
                        fontWeight = FontWeight.Bold,
                        fontSize = 22.sp,
                        lineHeight = 29.sp,
                        letterSpacing = 0.6.sp,
                    )
                    Text(
                        "VideoSaver",
                        color = Color(0xFFD4F6E8),
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        letterSpacing = 0.8.sp,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = palette.surface,
                shadowElevation = 5.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 18.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Link, null, Modifier.size(21.dp), tint = palette.primary)
                        Spacer(Modifier.width(7.dp))
                        Text(
                            "分享链接",
                            modifier = Modifier.weight(1f),
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp,
                        )
                        if (input.isNotEmpty()) {
                            TextButton(
                                onClick = onClear,
                                contentPadding = PaddingValues(horizontal = 6.dp),
                                colors = ButtonDefaults.textButtonColors(contentColor = palette.onSurfaceVariant),
                            ) {
                                Icon(Icons.Rounded.Close, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(3.dp))
                                Text("清空", fontSize = 13.sp)
                            }
                        } else if (!stackActions) {
                            Text("视频 / 图文", color = palette.outline, fontSize = 12.sp)
                        }
                    }
                    OutlinedTextField(
                        value = input,
                        onValueChange = onInputChange,
                        modifier = Modifier
                            .fillMaxWidth()
                            .semantics { contentDescription = "分享链接或文案" },
                        minLines = 3,
                        maxLines = 7,
                        placeholder = {
                            Text(
                                "粘贴抖音链接或分享文案，支持多条",
                                color = palette.outline,
                                fontSize = 14.sp,
                                lineHeight = 22.sp,
                            )
                        },
                        textStyle = TextStyle(color = palette.onSurface, fontSize = 15.sp, lineHeight = 24.sp),
                        shape = RoundedCornerShape(15.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = palette.surfaceVariant,
                            unfocusedContainerColor = palette.surfaceVariant,
                            focusedBorderColor = palette.primary,
                            unfocusedBorderColor = palette.outlineVariant,
                            cursorColor = palette.primary,
                        ),
                    )
                    Spacer(Modifier.height(16.dp))
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        maxItemsInEachRow = if (stackActions) 1 else 2,
                    ) {
                        Button(
                            onClick = onPaste,
                            modifier = Modifier.weight(1f).heightIn(min = 50.dp),
                            shape = RoundedCornerShape(15.dp),
                            contentPadding = PaddingValues(8.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = palette.primaryContainer,
                                contentColor = palette.onPrimaryContainer,
                            ),
                        ) {
                            Icon(Icons.Rounded.ContentPaste, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("粘贴", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Button(
                            onClick = onStart,
                            modifier = Modifier
                                .weight(1.65f)
                                .heightIn(min = 50.dp)
                                .background(
                                    Brush.horizontalGradient(listOf(Color(0xFF00846B), Color(0xFF006D5B))),
                                    RoundedCornerShape(15.dp),
                                ),
                            shape = RoundedCornerShape(15.dp),
                            contentPadding = PaddingValues(8.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = Color.Transparent,
                                contentColor = Color.White,
                            ),
                        ) {
                            Icon(Icons.Rounded.Download, null, Modifier.size(22.dp), tint = Leaf)
                            Spacer(Modifier.width(7.dp))
                            Text("开始下载", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        }
                    }
                    if (notice.isNotBlank()) {
                        Row(
                            modifier = Modifier
                                .padding(top = 14.dp)
                                .fillMaxWidth()
                                .semantics { liveRegion = LiveRegionMode.Polite },
                            verticalAlignment = Alignment.Top,
                        ) {
                            Icon(Icons.Rounded.Info, null, Modifier.padding(top = 2.dp).size(16.dp), tint = palette.primary)
                            Spacer(Modifier.width(7.dp))
                            Text(notice, color = palette.onSurfaceVariant, fontSize = 13.sp, lineHeight = 20.sp)
                        }
                    }
                }
            }
        }
    }
}

private fun Modifier.panelWidth(): Modifier =
    widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 18.dp)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QueueHeader(
    tasks: List<DownloadTask>,
    onClearFinished: () -> Unit,
) {
    val activeCount = tasks.count { it.isActive || it.status == TaskStatus.QUEUED }
    val choosing = tasks.count { it.status == TaskStatus.AWAITING_SELECTION }
    val completed = tasks.count { it.status == TaskStatus.COMPLETED }
    val failed = tasks.count { it.status == TaskStatus.FAILED }
    val canceled = tasks.count { it.status == TaskStatus.CANCELED }
    val canClear = completed + failed + canceled > 0
    FlowRow(
        modifier = Modifier.panelWidth().padding(top = 8.dp),
        maxItemsInEachRow = if (stackActions) 1 else 2,
    ) {
        Column(modifier = Modifier.weight(1f).align(Alignment.CenterVertically)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "下载队列",
                    color = palette.onBackground,
                    fontWeight = FontWeight.Bold,
                    fontSize = 19.sp,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    tasks.size.toString(),
                    modifier = Modifier
                        .background(palette.primaryContainer, CircleShape)
                        .padding(horizontal = 8.dp, vertical = 2.dp),
                    color = palette.onPrimaryContainer,
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }
            if (tasks.isNotEmpty()) {
                val summary = buildList {
                    if (activeCount > 0) add("进行中 $activeCount")
                    if (choosing > 0) add("待选图 $choosing")
                    if (failed > 0) add("失败 $failed")
                    if (canceled > 0) add("已取消 $canceled")
                    if (completed > 0) add("已完成 $completed")
                }
                Text(
                    summary.joinToString("  ·  "),
                    modifier = Modifier.padding(top = 4.dp),
                    color = palette.onSurfaceVariant,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                )
            }
        }
        if (canClear) {
            TextButton(
                onClick = onClearFinished,
                contentPadding = PaddingValues(horizontal = 6.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = palette.onSurfaceVariant),
            ) {
                Icon(Icons.Rounded.DeleteSweep, null, Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("清理记录", fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun EmptyState() {
    Column(
        modifier = Modifier
            .panelWidth()
            .background(palette.surface, RoundedCornerShape(24.dp))
            .padding(horizontal = 20.dp, vertical = 30.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(painterResource(R.drawable.empty_queue), contentDescription = null, modifier = Modifier.width(183.dp))
        Spacer(Modifier.height(12.dp))
        Text(
            "还没有下载任务",
            color = palette.onSurface,
            fontSize = 17.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            "视频会直接保存到相册\n图文可以先挑选喜欢的图片",
            color = palette.onSurfaceVariant,
            fontSize = 14.sp,
            lineHeight = 22.sp,
            textAlign = TextAlign.Center,
        )
    }
}

private data class StatusVisual(
    val label: String,
    val color: Color,
    val icon: ImageVector,
)

@Composable
private fun statusVisual(status: TaskStatus): StatusVisual = when (status) {
    TaskStatus.QUEUED -> StatusVisual("等待中", palette.onSurfaceVariant, Icons.Rounded.HourglassEmpty)
    TaskStatus.RESOLVING -> StatusVisual("解析中", palette.primary, Icons.Rounded.Sync)
    TaskStatus.DOWNLOADING -> StatusVisual("下载中", palette.primary, Icons.Rounded.Download)
    TaskStatus.SAVING -> StatusVisual("写入相册", palette.tertiary, Icons.Rounded.Folder)
    TaskStatus.AWAITING_SELECTION -> StatusVisual("选择图片", palette.primary, Icons.Rounded.PhotoLibrary)
    TaskStatus.COMPLETED -> StatusVisual("已完成", palette.secondary, Icons.Rounded.CheckCircle)
    TaskStatus.FAILED -> StatusVisual("失败", palette.error, Icons.Rounded.ErrorOutline)
    TaskStatus.CANCELED -> StatusVisual("已取消", palette.onSurfaceVariant, Icons.Rounded.Close)
}

@Composable
private fun TaskBadge(visual: StatusVisual) {
    Row(
        modifier = Modifier
            .background(visual.color.copy(alpha = 0.09f), CircleShape)
            .padding(horizontal = 8.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(visual.icon, null, Modifier.size(14.dp), tint = visual.color)
        Spacer(Modifier.width(4.dp))
        Text(
            visual.label,
            color = visual.color,
            fontSize = 12.sp,
            lineHeight = 16.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun TaskTime(task: DownloadTask) {
    if (task.createdAt > 0L) {
        Text(
            formatQueueTime(task.createdAt),
            color = palette.outline,
            fontSize = 11.sp,
            lineHeight = 15.sp,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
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
    val shape = RoundedCornerShape(20.dp)
    val displayTitle = task.title ?: when (task.status) {
        TaskStatus.RESOLVING -> "正在读取作品信息…"
        TaskStatus.QUEUED -> "等待解析作品…"
        else -> task.rawInput.trim().take(80).ifBlank { "未命名任务" }
    }
    val meta = buildList {
        task.author?.takeIf { it.isNotBlank() }?.let { add("@$it") }
        task.videoId?.takeIf { it.isNotBlank() }?.let { add("ID $it") }
    }.joinToString(" · ")

    Column(
        modifier = Modifier
            .panelWidth()
            .background(palette.surface, shape)
            .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 10.dp),
    ) {
        if (stackActions) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TaskBadge(visual)
                Spacer(Modifier.weight(1f))
                TaskTime(task)
            }
            Spacer(Modifier.height(10.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(visual.color.copy(alpha = 0.11f)),
                contentAlignment = Alignment.Center,
            ) {
                val mediaIcon = when (task.mediaType) {
                    MediaType.VIDEO -> Icons.Rounded.Movie
                    MediaType.IMAGES -> Icons.Rounded.PhotoLibrary
                    MediaType.UNKNOWN -> visual.icon
                }
                Icon(mediaIcon, null, tint = visual.color, modifier = Modifier.size(21.dp))
            }
            Spacer(Modifier.width(11.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    displayTitle,
                    color = palette.onSurface,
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
                        color = palette.onSurfaceVariant,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (!stackActions) {
                Spacer(Modifier.width(8.dp))
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    TaskBadge(visual)
                    TaskTime(task)
                }
            }
        }

        if (task.status == TaskStatus.AWAITING_SELECTION && task.images.isNotEmpty()) {
            val selectedCount = task.selectedImageIndices.size
            val allSelected = selectedCount == task.images.size
            Spacer(Modifier.height(14.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                maxItemsInEachRow = if (stackActions) 1 else 2,
            ) {
                Text(
                    "选择要保存的图片",
                    modifier = Modifier.weight(1f),
                    color = palette.onSurface,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "已选 $selectedCount / ${task.images.size}",
                    color = palette.primary,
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
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TextButton(
                    onClick = { onSelectAll(!allSelected) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    colors = ButtonDefaults.textButtonColors(contentColor = palette.onSurfaceVariant),
                ) {
                    Text(
                        if (allSelected) "取消全选" else "全选",
                        fontSize = 12.5.sp,
                    )
                }
                Button(
                    onClick = onConfirmImages,
                    enabled = selectedCount > 0,
                    shape = RoundedCornerShape(13.dp),
                    contentPadding = PaddingValues(horizontal = 13.dp, vertical = 9.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = palette.primary,
                        contentColor = palette.onPrimary,
                        disabledContainerColor = palette.outlineVariant,
                        disabledContentColor = palette.outline,
                    ),
                ) {
                    Icon(Icons.Rounded.PhotoLibrary, null, Modifier.size(16.dp))
                    Spacer(Modifier.width(5.dp))
                    Text("保存所选 ($selectedCount)", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
            }
            Text(
                "仅保存选中的图片到 Pictures/Douyin",
                color = palette.outline,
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
                    color = palette.primary,
                    trackColor = palette.outlineVariant,
                )
                Spacer(Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "已处理 ${task.completedItems} / ${task.totalItems} 张",
                        color = palette.onSurfaceVariant,
                        fontSize = 12.sp,
                    )
                    Spacer(Modifier.weight(1f))
                    Text(
                        "${(fraction * 100).toInt()}%",
                        color = palette.primary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                task.message?.let { detail ->
                    Spacer(Modifier.height(5.dp))
                    Text(
                        detail,
                        color = palette.onSurfaceVariant,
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
                        color = palette.primary,
                        trackColor = palette.outlineVariant,
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(CircleShape),
                        color = palette.primary,
                        trackColor = palette.outlineVariant,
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
                        color = palette.onSurfaceVariant,
                        fontSize = 12.sp,
                    )
                    if (fraction != null) {
                        Spacer(Modifier.weight(1f))
                        Text(
                            "${(fraction * 100).toInt()}%",
                            color = palette.primary,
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
                color = palette.primary,
                trackColor = palette.outlineVariant,
            )
        }

        if (task.status == TaskStatus.SAVING) {
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(13.dp))
                    .background(palette.tertiary.copy(alpha = 0.08f))
                    .padding(horizontal = 11.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    Icons.Rounded.FolderOpen,
                    null,
                    tint = palette.tertiary,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    "正在写入相册 Movies/Douyin…",
                    color = palette.tertiary,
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
                    .background(palette.secondary.copy(alpha = 0.08f))
                    .padding(horizontal = 11.dp, vertical = 9.dp),
            ) {
                Text(
                    task.message ?: "已完成",
                    color = palette.secondary,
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
                        color = palette.onSurfaceVariant,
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
                    .background(palette.error.copy(alpha = 0.08f))
                    .padding(horizontal = 11.dp, vertical = 9.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(
                    Icons.Rounded.ErrorOutline,
                    null,
                    tint = palette.error,
                    modifier = Modifier
                        .padding(top = 1.dp)
                        .size(16.dp),
                )
                Spacer(Modifier.width(7.dp))
                Text(
                    task.message ?: "处理失败，请重试",
                    color = palette.error,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                )
            }
        }

        if (task.status == TaskStatus.CANCELED) {
            Spacer(Modifier.height(10.dp))
            Text(
                task.message ?: "已取消，可点击重试继续",
                color = palette.onSurfaceVariant,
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
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = if (canDelete) Arrangement.SpaceBetween else Arrangement.End,
            ) {
                if (canDelete) {
                    TextButton(
                        onClick = onDelete,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        colors = ButtonDefaults.textButtonColors(contentColor = palette.onSurfaceVariant),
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
                if (showCancel) {
                    TextButton(
                        onClick = onCancel,
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                        colors = ButtonDefaults.textButtonColors(contentColor = palette.error),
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
                        colors = ButtonDefaults.textButtonColors(contentColor = palette.primary),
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
                        colors = ButtonDefaults.textButtonColors(contentColor = palette.primary),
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
                            .background(palette.surfaceVariant)
                            .border(
                                width = if (selected) 2.dp else 1.dp,
                                color = if (selected) palette.primary else palette.outlineVariant,
                                shape = tileShape,
                            )
                            .toggleable(
                                value = selected,
                                role = Role.Checkbox,
                                onValueChange = { onToggleImage(image.index) },
                            ),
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
                                    if (selected) Leaf else Color.Black.copy(alpha = 0.35f),
                                )
                                .border(
                                    1.dp,
                                    if (selected) Leaf else Color.White.copy(alpha = 0.7f),
                                    CircleShape,
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (selected) {
                                Icon(
                                    Icons.Rounded.Check,
                                    contentDescription = null,
                                    tint = Color(0xFF173F23),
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
        color = palette.outline,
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
