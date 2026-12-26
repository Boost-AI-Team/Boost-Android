package nanbin.boost.ui.workspace

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import nanbin.boost.R
import nanbin.boost.protocol.WorkspaceEntry
import nanbin.boost.ui.components.BoostTopBar
import nanbin.boost.ui.components.EmptyState
import nanbin.boost.ui.components.MessageBanner
import nanbin.boost.ui.components.SectionTitle
import nanbin.boost.ui.theme.BoostMotion

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun WorkspaceScreen(
    hubId: String,
    onBack: () -> Unit,
) {
    val viewModel: WorkspaceViewModel = viewModel(
        key = "workspace-" + hubId,
        factory = WorkspaceViewModel.factory(hubId),
    )
    val state by viewModel.state.collectAsStateWithLifecycle()
    var pendingDelete by remember { mutableStateOf<WorkspaceEntry?>(null) }
    val scheme = MaterialTheme.colorScheme

    // Keep the transfer cards live: percentage, speed and completion update while visible.
    LaunchedEffect(Unit) {
        while (isActive) {
            viewModel.refreshTransfers()
            delay(800)
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val name = queryName(uri) ?: "upload.bin"
            viewModel.upload(uri, name)
        }
    }

    Scaffold(
        topBar = {
            BoostTopBar(
                title = if (state.path.isEmpty()) "工作区" else state.path.substringAfterLast('/'),
                subtitle = state.path.ifEmpty { null },
                onBack = { if (state.path.isEmpty()) onBack() else viewModel.goUp() },
                actions = {
                    IconButton(onClick = { picker.launch(arrayOf("*/*")) }) {
                        Icon(
                            painter = painterResource(R.drawable.ic_upload),
                            contentDescription = "上传",
                        )
                    }
                    IconButton(onClick = { viewModel.refreshTransfers() }) {
                        Icon(painter = painterResource(R.drawable.ic_refresh), contentDescription = "刷新")
                    }
                },
            )
        },
        containerColor = scheme.surface,
    ) { padding ->
        LazyColumn(
            Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (state.error != null) {
                item(key = "error") { MessageBanner(state.error!!, isError = true) }
            }

            if (state.roots.size > 1) {
                item(key = "roots-title") { SectionTitle("工作区根") }
                items(state.roots, key = { it.rootId }) { root ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { viewModel.openRoot(root.rootId) },
                        colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainerLow),
                    ) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_folder),
                                contentDescription = null,
                                tint = scheme.primary,
                                modifier = Modifier.size(20.dp),
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(
                                text = root.label,
                                style = MaterialTheme.typography.bodyLarge,
                                color = scheme.onSurface,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }

            if (state.entries.isEmpty() && state.roots.isEmpty()) {
                item(key = "empty") {
                    EmptyState(
                        title = "工作区是空的",
                        message = "电脑上还没有可浏览的文件，可以先上传一个。",
                        icon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_folder),
                                contentDescription = null,
                                tint = scheme.onSurfaceVariant,
                                modifier = Modifier.size(26.dp),
                            )
                        },
                    )
                }
            }

            items(state.entries, key = { it.path }) { entry ->
                EntryRow(
                    entry = entry,
                    onOpen = { viewModel.openDir(entry) },
                    onDownload = { viewModel.download(entry) },
                    onDelete = { pendingDelete = entry },
                    modifier = Modifier.animateItem(),
                )
            }

            if (state.transfers.isNotEmpty()) {
                item(key = "transfers-title") { SectionTitle("传输任务") }
                items(state.transfers, key = { it.localId }) { transfer ->
                    TransferCard(
                        name = transfer.name,
                        upload = transfer.upload,
                        state = transfer.state,
                        done = transfer.done,
                        total = transfer.total,
                        error = transfer.error,
                        speedBytesPerSec = transfer.speedBytesPerSec,
                        onCancel = { viewModel.cancel(transfer.localId, transfer.upload) },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }

    pendingDelete?.let { entry ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("删除 " + entry.name + "？") },
            text = { Text("删除不可恢复，目录会连同内容一起删除。") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.delete(entry)
                    pendingDelete = null
                }) { Text("删除") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("取消") }
            },
            containerColor = scheme.surfaceContainerHigh,
        )
    }
}

/** One file or folder in the workspace. */
@Composable
private fun EntryRow(
    entry: WorkspaceEntry,
    onOpen: () -> Unit,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val isDir = entry.type == "dir"
    OutlinedCard(
        modifier = modifier
            .fillMaxWidth()
            .clickable { if (isDir) onOpen() },
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(if (isDir) R.drawable.ic_folder else R.drawable.ic_file),
                contentDescription = null,
                tint = if (isDir) scheme.primary else scheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = entry.name,
                    style = MaterialTheme.typography.bodyLarge,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = (if (isDir) "目录" else formatSize(entry.size ?: 0)) + " · " + entry.mtimeMs,
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!isDir) {
                IconButton(onClick = onDownload) {
                    Icon(
                        painter = painterResource(R.drawable.ic_download),
                        contentDescription = "下载",
                        tint = scheme.onSurfaceVariant,
                    )
                }
            }
            IconButton(onClick = onDelete) {
                Icon(
                    painter = painterResource(R.drawable.ic_delete),
                    contentDescription = "删除",
                    tint = scheme.error,
                )
            }
        }
    }
}

/** One running upload or download. */
@Composable
private fun TransferCard(
    name: String,
    upload: Boolean,
    state: String,
    done: Long,
    total: Long,
    error: String?,
    speedBytesPerSec: Double,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val target = if (total > 0) (done.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
    val progress by animateFloatAsState(
        targetValue = target,
        animationSpec = BoostMotion.effects(BoostMotion.Medium4),
        label = "transferProgress",
    )
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = scheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(if (upload) R.drawable.ic_upload else R.drawable.ic_download),
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = state,
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                )
            }
            if (total > 0) {
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth(),
                    color = scheme.primary,
                    trackColor = scheme.surfaceContainerHighest,
                )
                Spacer(Modifier.height(4.dp))
                val active = state == "ACTIVE" || state == "QUEUED" || state == "COMPLETING" || state == "RETRY_WAIT" || state == "NEW"
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = "${(target * 100f).toInt()}% · ${formatSize(done)} / ${formatSize(total)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                    )
                    if (active) {
                        Text(
                            text = formatSpeed(speedBytesPerSec),
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.primary,
                        )
                    }
                }
            }
            error?.let {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = it,
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.error,
                )
            }
            Spacer(Modifier.height(4.dp))
            TextButton(onClick = onCancel) { Text("取消") }
        }
    }
}

private fun queryName(uri: android.net.Uri): String? {
    return try {
        uri.lastPathSegment
    } catch (e: Exception) {
        null
    }
}

private fun formatSize(bytes: Long): String = when {
    bytes >= 1024L * 1024L * 1024L -> String.format("%.1f GB", bytes / 1024.0 / 1024.0 / 1024.0)
    bytes >= 1024L * 1024L -> String.format("%.1f MB", bytes / 1024.0 / 1024.0)
    bytes >= 1024L -> String.format("%.1f KB", bytes / 1024.0)
    else -> "$bytes B"
}

private fun formatSpeed(bytesPerSecond: Double): String {
    val v = if (bytesPerSecond.isFinite() && bytesPerSecond > 0.0) bytesPerSecond else 0.0
    return when {
        v >= 1024.0 * 1024.0 * 1024.0 -> String.format("%.2f GB/s", v / (1024.0 * 1024.0 * 1024.0))
        v >= 1024.0 * 1024.0 -> String.format("%.1f MB/s", v / (1024.0 * 1024.0))
        v >= 1024.0 -> String.format("%.0f KB/s", v / 1024.0)
        else -> String.format("%.0f B/s", v)
    }
}
