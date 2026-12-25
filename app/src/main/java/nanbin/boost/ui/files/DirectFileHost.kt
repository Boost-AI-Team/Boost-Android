package nanbin.boost.ui.files

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import nanbin.boost.BoostApp
import nanbin.boost.data.AppContainer
import nanbin.boost.data.TransferStore
import nanbin.boost.protocol.DownloadTicket
import nanbin.boost.protocol.FileOffer
import nanbin.boost.protocol.FileOfferUpload
import nanbin.boost.work.DownloadWorker
import nanbin.boost.work.TransferWorker
import nanbin.boost.work.UploadWorker
import java.io.File
import java.util.UUID

/**
 * App-wide, topmost incoming/outgoing file-offer prompts. Incoming phone files
 * land in the public Downloads collection; "keep directory" is an optional
 * per-offer choice whose default comes from Settings.
 */
@Composable
fun DirectFileHost(phoneFileUri: Uri?, onPhoneFileConsumed: () -> Unit) {
    val context = LocalContext.current
    val container = (context.applicationContext as BoostApp).container
    val scope = rememberCoroutineScope()
    var incoming by remember { mutableStateOf<FileOffer?>(null) }
    var incomingHub by remember { mutableStateOf<String?>(null) }
    var outgoing by remember { mutableStateOf<FileOffer?>(null) }
    var outgoingHub by remember { mutableStateOf<String?>(null) }
    var outgoingUri by remember { mutableStateOf<Uri?>(null) }
    var keepDirectory by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    fun toast(message: String) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()

    LaunchedEffect(incoming?.offerId) {
        keepDirectory = runCatching { container.settingsStore.fileKeepDirectory() }.getOrDefault(false)
    }

    LaunchedEffect(Unit) {
        while (isActive) {
            try {
                for (hub in container.secureStore.hubs()) {
                    val client = container.clientFor(hub)
                    if (incoming == null) {
                        val first = client.fileOffers().incoming.firstOrNull()
                        if (first != null) {
                            incoming = first
                            incomingHub = hub.hubId
                        }
                    }
                    val current = outgoing
                    if (current != null && outgoingHub == hub.hubId) {
                        val status = client.fileOfferStatus(current.offerId).offer
                        val upload = status.upload
                        if (status.state == "accepted" && upload != null) {
                            val uri = outgoingUri
                            if (uri != null) {
                                enqueueUpload(container, hub.hubId, uri, status, upload)
                                toast("电脑已接收「" + status.name + "」，开始上传")
                            }
                            outgoing = null; outgoingUri = null; outgoingHub = null
                        } else if (status.state == "rejected" || status.state == "cancelled" || status.state == "expired") {
                            toast("电脑未接收「" + current.name + "」")
                            outgoing = null; outgoingUri = null; outgoingHub = null
                        }
                    }
                }
            } catch (_: Exception) {
                // Keep waiting; transient network failures retry on the next poll.
            }
            delay(1200)
        }
    }

    LaunchedEffect(phoneFileUri) {
        val uri = phoneFileUri ?: return@LaunchedEffect
        if (outgoing != null || busy) return@LaunchedEffect
        val hub = container.secureStore.hubs().firstOrNull()
        if (hub == null) {
            toast("还没有配对的电脑")
            onPhoneFileConsumed()
            return@LaunchedEffect
        }
        val info = fileInfo(context, uri)
        if (info == null) {
            toast("无法读取所选文件的大小")
            onPhoneFileConsumed()
            return@LaunchedEffect
        }
        busy = true
        try {
            val offer = container.clientFor(hub).fileOffer(UUID.randomUUID().toString(), info.first, info.second).offer
            outgoing = offer
            outgoingHub = hub.hubId
            outgoingUri = uri
            onPhoneFileConsumed()
        } catch (e: Exception) {
            toast("发送文件失败：" + (e.message ?: "网络错误"))
            onPhoneFileConsumed()
        } finally {
            busy = false
        }
    }

    incoming?.let { offer ->
        AlertDialog(
            onDismissRequest = { },
            title = { Text("接收文件？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(offer.fromDeviceName.ifBlank { "电脑" } + " 想发送文件到这台手机：")
                    Text(offer.name, style = MaterialTheme.typography.titleMedium)
                    Text(formatBytes(offer.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("默认保存到手机的下载文件夹", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (offer.relativeDir.isNotBlank()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = keepDirectory, onCheckedChange = { keepDirectory = it }, enabled = !busy)
                            Column {
                                Text("保持原目录")
                                Text("下载/" + offer.relativeDir, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(enabled = !busy, onClick = {
                    scope.launch {
                        busy = true
                        try {
                            val hubId = incomingHub
                            val hub = container.secureStore.hub(hubId.orEmpty())
                            if (hub == null) throw IllegalStateException("配对记录不存在")
                            val result = container.clientFor(hub).acceptFileOffer(offer.offerId)
                            val ticket = result.download
                            if (ticket != null) {
                                enqueueDownload(container, hubId!!, offer, ticket, keepDirectory)
                                incoming = null
                                toast("开始下载到下载文件夹")
                            } else {
                                toast("电脑未返回下载信息")
                            }
                        } catch (e: Exception) {
                            toast("接收失败：" + (e.message ?: "网络错误"))
                        } finally {
                            busy = false
                        }
                    }
                }) { Text("接收") }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = {
                    scope.launch {
                        busy = true
                        try {
                            val hub = container.secureStore.hub(incomingHub.orEmpty())
                            if (hub != null) container.clientFor(hub).rejectFileOffer(offer.offerId)
                            incoming = null
                        } catch (e: Exception) {
                            toast("拒绝失败：" + (e.message ?: "网络错误"))
                        } finally {
                            busy = false
                        }
                    }
                }) { Text("拒绝") }
            },
        )
    }

    outgoing?.let { offer ->
        AlertDialog(
            onDismissRequest = { },
            title = { Text("等待电脑接收") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("已向电脑发送文件接收申请：")
                    Text(offer.name, style = MaterialTheme.typography.titleMedium)
                    Text(formatBytes(offer.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("等待电脑端点击「接收」，接收后会自动上传并保存到电脑的下载文件夹。", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    scope.launch {
                        busy = true
                        try {
                            val hub = container.secureStore.hub(outgoingHub.orEmpty())
                            if (hub != null) container.clientFor(hub).cancelFileOffer(offer.offerId)
                            outgoing = null; outgoingUri = null; outgoingHub = null
                        } catch (e: Exception) {
                            toast("取消发送失败：" + (e.message ?: "网络错误"))
                        } finally {
                            busy = false
                        }
                    }
                }) { Text("取消发送") }
            },
        )
    }
}

private fun fileInfo(context: Context, uri: Uri): Pair<String, Long>? {
    val resolver = context.contentResolver
    var name = "file"
    var size = -1L
    runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val si = c.getColumnIndex(OpenableColumns.SIZE)
                if (ni >= 0 && !c.isNull(ni)) name = c.getString(ni) ?: name
                if (si >= 0 && !c.isNull(si)) size = c.getLong(si)
            }
        }
    }
    if (size < 0) runCatching { resolver.openAssetFileDescriptor(uri, "r")?.use { size = it.length } }
    if (size < 0) return null
    return name.take(240) to size
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1L shl 30 -> String.format("%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    bytes >= 1L shl 20 -> String.format("%.2f MB", bytes / (1024.0 * 1024.0))
    bytes >= 1L shl 10 -> String.format("%.1f KB", bytes / 1024.0)
    else -> bytes.toString() + " B"
}

private fun safeRelativeDir(value: String): String = value.replace('\\', '/').split('/')
    .filter { it.isNotBlank() && it != "." && it != ".." }.joinToString("/")

private fun enqueueDownload(
    container: AppContainer,
    hubId: String,
    offer: FileOffer,
    ticket: DownloadTicket,
    keepDirectory: Boolean,
) {
    val localId = UUID.randomUUID().toString()
    val now = System.currentTimeMillis()
    val relativeDir = if (keepDirectory) safeRelativeDir(offer.relativeDir) else ""
    val row = TransferStore.Download(
        localId = localId, hubId = hubId, rootId = ticket.rootId, path = ticket.path, name = offer.name,
        destUri = "downloads:" + relativeDir,
        partPath = File(container.appContext.filesDir, "transfers/$localId/${offer.name}.part").absolutePath,
        transferId = ticket.transferId, etag = ticket.etag, totalBytes = ticket.size, sha256 = ticket.sha256,
        expiresAt = ticket.expiresAt, bytesCommitted = 0, state = TransferStore.STATE_QUEUED, attempt = 0,
        lastErrorCode = null, createdAt = now, updatedAt = now,
    )
    container.transferStore.saveDownload(row)
    val request = OneTimeWorkRequestBuilder<DownloadWorker>()
        .setInputData(workDataOf(TransferWorker.KEY_LOCAL_ID to localId)).build()
    WorkManager.getInstance(container.appContext).enqueue(request)
}

private fun enqueueUpload(
    container: AppContainer,
    hubId: String,
    uri: Uri,
    offer: FileOffer,
    upload: FileOfferUpload,
) {
    val localId = UUID.randomUUID().toString()
    val now = System.currentTimeMillis()
    val row = TransferStore.Upload(
        localId = localId, hubId = hubId, clientUploadId = UUID.randomUUID().toString(), transferId = null,
        sourceUri = uri.toString(), rootId = upload.rootId, targetPath = upload.path, size = offer.size,
        sha256 = null, conflictPolicy = upload.conflictPolicy.ifBlank { "rename" }, chunkSize = 1_048_576,
        maxChunkBytes = 4_194_304, confirmedOffset = 0, state = TransferStore.UPLOAD_NEW, attempt = 0,
        lastErrorCode = null, createdAt = now, updatedAt = now,
    )
    container.transferStore.saveUpload(row)
    val request = OneTimeWorkRequestBuilder<UploadWorker>()
        .setInputData(workDataOf(TransferWorker.KEY_LOCAL_ID to localId)).build()
    WorkManager.getInstance(container.appContext).enqueue(request)
}
