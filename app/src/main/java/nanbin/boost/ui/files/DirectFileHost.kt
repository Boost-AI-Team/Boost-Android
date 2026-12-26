package nanbin.boost.ui.files

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import nanbin.boost.BoostApp
import nanbin.boost.MainActivity
import nanbin.boost.data.AppContainer
import nanbin.boost.data.TransferStore
import nanbin.boost.protocol.BoostException
import nanbin.boost.protocol.NotificationItem
import nanbin.boost.protocol.DownloadTicket
import nanbin.boost.protocol.FileOffer
import nanbin.boost.protocol.FileOfferUpload
import nanbin.boost.protocol.PendingQuestion
import nanbin.boost.protocol.QuestionAnswerItem
import nanbin.boost.security.HubRecord
import nanbin.boost.work.DownloadWorker
import nanbin.boost.work.TransferWorker
import nanbin.boost.work.UploadWorker
import java.io.File
import java.util.UUID

/** A running transfer shown in the app-level progress dialog after an offer was accepted. */
private data class ActiveTransfer(
    val localId: String,
    val name: String,
    val upload: Boolean,
    val total: Long,
    val done: Long = 0L,
    val state: String = TransferStore.STATE_QUEUED,
    val error: String? = null,
    val speedBytesPerSec: Double = 0.0,
    val terminal: Boolean = false,
)

/**
 * App-wide, topmost incoming/outgoing file-offer prompts and agent questions.
 *
 * - Incoming phone files land in the public Downloads collection; "keep
 *   directory" is an optional per-offer choice whose default comes from
 *   Settings.
 * - A file chosen on the phone always asks which paired computer to send it to
 *   (the target device is explicit, never "the first hub").
 * - Once a direct transfer is established (accepted), a progress dialog shows
 *   percentage, speed and bytes until it terminates.
 * - Agent `ask_user_question` questions are polled from every paired hub, so
 *   they appear on any screen, with options, free-text answers and "skip".
 */
@Composable
fun DirectFileHost(phoneFileUri: Uri?, onPhoneFileConsumed: () -> Unit) {
    val context = LocalContext.current
    val container = (context.applicationContext as BoostApp).container
    val scope = rememberCoroutineScope()
    var hubs by remember { mutableStateOf<List<HubRecord>>(emptyList()) }
    var incoming by remember { mutableStateOf<FileOffer?>(null) }
    var incomingHub by remember { mutableStateOf<String?>(null) }
    var outgoing by remember { mutableStateOf<FileOffer?>(null) }
    var outgoingHub by remember { mutableStateOf<String?>(null) }
    var outgoingUri by remember { mutableStateOf<Uri?>(null) }
    var keepDirectory by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    // Waiting for the user to choose the target computer for a picked phone file.
    var pendingUri by remember { mutableStateOf<Uri?>(null) }
    var pendingName by remember { mutableStateOf("") }
    var pendingSize by remember { mutableStateOf(0L) }
    // Agent questions (ask_user_question) surface on every page while the app runs.
    var question by remember { mutableStateOf<PendingQuestion?>(null) }
    var questionHub by remember { mutableStateOf<String?>(null) }
    var questionBusy by remember { mutableStateOf(false) }
    // Direct transfer progress after acceptance.
    var activeTransfer by remember { mutableStateOf<ActiveTransfer?>(null) }
    // Last notification cursor per hub (persisted in SettingsStore).
    val notificationCursors = remember { mutableMapOf<String, Long>() }

    fun toast(message: String) = Toast.makeText(context, message, Toast.LENGTH_LONG).show()

    LaunchedEffect(incoming?.offerId) {
        keepDirectory = runCatching { container.settingsStore.fileKeepDirectory() }.getOrDefault(false)
    }

    LaunchedEffect(Unit) {
        while (isActive) {
            try {
                val allHubs = container.secureStore.hubs()
                hubs = allHubs
                for (hub in allHubs) {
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
                                val localId = enqueueUpload(container, hub.hubId, uri, status, upload)
                                activeTransfer = ActiveTransfer(localId, status.name, upload = true, total = status.size)
                                toast("电脑已接收「" + status.name + "」，开始上传")
                            }
                            outgoing = null; outgoingUri = null; outgoingHub = null
                        } else if (status.state == "rejected" || status.state == "cancelled" || status.state == "expired") {
                            toast("电脑未接收「" + current.name + "」")
                            outgoing = null; outgoingUri = null; outgoingHub = null
                        }
                    }
                    // Keep the visible question fresh, or discover the next pending one.
                    val pending = runCatching { client.pendingQuestions().items }.getOrDefault(emptyList())
                    val shown = question
                    if (shown != null && questionHub == hub.hubId) {
                        val still = pending.firstOrNull { it.questionId == shown.questionId }
                        if (still == null) question = null
                        else if (still != shown) question = still
                    } else if (shown == null) {
                        val first = pending.firstOrNull()
                        if (first != null) { question = first; questionHub = hub.hubId }
                    }
                    // Optional desktop-activity notifications (turn end summary, permissions, files, questions).
                    if (runCatching { container.settingsStore.notificationsEnabled() }.getOrDefault(true)) {
                        val saved = notificationCursors[hub.hubId] ?: run {
                            val v = runCatching { container.settingsStore.notificationCursor(hub.hubId) }.getOrDefault(-1L)
                            notificationCursors[hub.hubId] = v
                            v
                        }
                        val pulled = client.pullNotifications(if (saved < 0) null else saved)
                        if (pulled.cursor != saved) {
                            notificationCursors[hub.hubId] = pulled.cursor
                            runCatching { container.settingsStore.setNotificationCursor(hub.hubId, pulled.cursor) }
                        }
                        pulled.items.forEach { item -> postBoostNotification(context, hub, item) }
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
        onPhoneFileConsumed()
        if (outgoing != null || busy || pendingUri != null) return@LaunchedEffect
        val available = container.secureStore.hubs()
        hubs = available
        if (available.isEmpty()) {
            toast("还没有配对的电脑")
            return@LaunchedEffect
        }
        val info = fileInfo(context, uri)
        if (info == null) {
            toast("无法读取所选文件的大小")
            return@LaunchedEffect
        }
        pendingName = info.first
        pendingSize = info.second
        pendingUri = uri
    }

    // Progress: poll the transfer row every ~350 ms and derive percentage/speed.
    LaunchedEffect(activeTransfer?.localId) {
        val current = activeTransfer ?: return@LaunchedEffect
        if (current.terminal) return@LaunchedEffect
        val id = current.localId
        var lastDone = current.done
        var lastAt = System.nanoTime()
        var smoothed = 0.0
        while (isActive) {
            val store = container.transferStore
            val done: Long
            val total: Long
            val state: String
            val error: String?
            if (current.upload) {
                val row = store.upload(id) ?: break
                done = row.confirmedOffset; total = row.size; state = row.state; error = row.lastErrorCode
            } else {
                val row = store.download(id) ?: break
                done = row.bytesCommitted; total = row.totalBytes ?: current.total; state = row.state; error = row.lastErrorCode
            }
            val now = System.nanoTime()
            val dt = (now - lastAt) / 1_000_000_000.0
            if (dt > 0.05) {
                val delta = (done - lastDone).coerceAtLeast(0L)
                val instant = delta / dt
                smoothed = if (delta > 0) smoothed * 0.5 + instant * 0.5 else 0.0
                lastAt = now
                if (done > lastDone) lastDone = done
            }
            val terminal = isTerminalTransfer(state, current.upload)
            val failed = terminal && !isSuccessfulTransfer(state, current.upload)
            activeTransfer = activeTransfer?.takeIf { it.localId == id }?.copy(
                done = done,
                total = total,
                state = state,
                error = if (failed) (error ?: state) else null,
                speedBytesPerSec = if (terminal) 0.0 else smoothed,
                terminal = terminal,
            )
            if (terminal) break
            delay(350)
        }
    }

    fun submitQuestion(q: PendingQuestion, answers: List<QuestionAnswerItem>) {
        if (questionBusy) return
        val hubId = questionHub ?: return
        val client = container.clientForHub(hubId)
        if (client == null) { question = null; return }
        scope.launch {
            questionBusy = true
            try {
                client.answerQuestion(q.sessionId, q.questionId, answers)
                if (question?.questionId == q.questionId) question = null
            } catch (e: Exception) {
                if (e is BoostException && (e.code == "question/not_found" || e.code == "question/already_resolved")) {
                    if (question?.questionId == q.questionId) question = null
                }
                toast("回答提交失败：" + (e.message ?: "网络错误"))
            } finally {
                questionBusy = false
            }
        }
    }

    activeTransfer?.let { transfer ->
        TransferProgressDialog(transfer = transfer, onClose = { activeTransfer = null })
    }

    if (activeTransfer == null && pendingUri != null) {
        // Phone -> PC: the user must explicitly choose which computer receives the file.
        AlertDialog(
            onDismissRequest = { if (!busy) pendingUri = null },
            title = { Text("发送到哪台电脑？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(pendingName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(formatBytes(pendingSize), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (hubs.isEmpty()) {
                        Text("还没有配对的电脑", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    hubs.forEach { hub ->
                        OutlinedButton(
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                if (busy) return@OutlinedButton
                                val uri = pendingUri ?: return@OutlinedButton
                                scope.launch {
                                    busy = true
                                    try {
                                        val offer = container.clientFor(hub)
                                            .fileOffer(UUID.randomUUID().toString(), pendingName, pendingSize).offer
                                        outgoing = offer
                                        outgoingHub = hub.hubId
                                        outgoingUri = uri
                                        pendingUri = null
                                    } catch (e: Exception) {
                                        toast("发送文件失败：" + (e.message ?: "网络错误"))
                                    } finally {
                                        busy = false
                                    }
                                }
                            },
                        ) {
                            Text(
                                hub.hubName.ifBlank { hub.hubId } + " · " + hub.host + ":" + hub.port,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            },
            confirmButton = { },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { pendingUri = null }) { Text("取消") }
            },
        )
    }

    if (activeTransfer == null && pendingUri == null) {
        question?.let { q ->
            AgentQuestionDialog(
                question = q,
                busy = questionBusy,
                onSubmit = { answers -> submitQuestion(q, answers) },
                onSkip = { submitQuestion(q, q.questions.map { item -> QuestionAnswerItem(id = item.id, selected = emptyList()) }) },
            )
        }
    }

    if (activeTransfer == null && pendingUri == null && question == null) {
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
                                    val localId = enqueueDownload(container, hubId!!, offer, ticket, keepDirectory)
                                    incoming = null
                                    activeTransfer = ActiveTransfer(localId, offer.name, upload = false, total = ticket.size)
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
    }

    if (activeTransfer == null && pendingUri == null && question == null && incoming == null) {
        outgoing?.let { offer ->
            val targetName = hubs.firstOrNull { it.hubId == outgoingHub }?.let { h -> h.hubName.ifBlank { h.hubId } } ?: "电脑"
            AlertDialog(
                onDismissRequest = { },
                title = { Text("等待「" + targetName + "」接收") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("已向电脑「" + targetName + "」发送文件接收申请：")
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
}

/** Progress dialog for an accepted direct transfer: percentage, speed and bytes. */
@Composable
private fun TransferProgressDialog(transfer: ActiveTransfer, onClose: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val succeeded = !transfer.terminal || isSuccessfulTransfer(transfer.state, transfer.upload)
    val failed = transfer.terminal && !isSuccessfulTransfer(transfer.state, transfer.upload)
    val pct = when {
        transfer.total > 0 -> ((transfer.done.toDouble() / transfer.total.toDouble()) * 100.0).toInt().coerceIn(0, 100)
        succeeded && transfer.terminal -> 100
        else -> 0
    }
    AlertDialog(
        onDismissRequest = { if (transfer.terminal) onClose() },
        title = {
            Text(
                when {
                    transfer.terminal && failed -> "传输未完成"
                    transfer.terminal -> "传输完成"
                    transfer.upload -> "正在发送到电脑"
                    else -> "正在接收文件"
                },
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(transfer.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                LinearProgressIndicator(
                    progress = { pct / 100f },
                    modifier = Modifier.fillMaxWidth(),
                    color = if (failed) scheme.error else scheme.primary,
                )
                Text(
                    text = when {
                        failed -> "失败：" + (transfer.error ?: transfer.state) + " · 已完成 $pct%"
                        succeeded && transfer.terminal -> "已完成 · 100% · " + formatBytes(transfer.total)
                        else -> pct.toString() + "% · " + formatSpeed(transfer.speedBytesPerSec) + " · " +
                            formatBytes(transfer.done) + " / " + formatBytes(transfer.total)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (failed) scheme.error else scheme.onSurfaceVariant,
                )
                if (!transfer.terminal) {
                    Text(
                        "可切换到其他页面，传输会在后台继续",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            if (transfer.terminal) Button(onClick = onClose) { Text(if (failed) "关闭" else "完成") }
        },
    )
}

/** Agent ask_user_question prompt: option chips, custom text, multi-question batches and skip. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AgentQuestionDialog(
    question: PendingQuestion,
    busy: Boolean,
    onSubmit: (List<QuestionAnswerItem>) -> Unit,
    onSkip: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    var selections by remember(question.questionId) { mutableStateOf<Map<String, Set<String>>>(emptyMap()) }
    var customs by remember(question.questionId) { mutableStateOf<Map<String, String>>(emptyMap()) }
    val complete = question.questions.isNotEmpty() && question.questions.all { q ->
        !selections[q.id].isNullOrEmpty() || !customs[q.id].isNullOrBlank()
    }
    AlertDialog(
        onDismissRequest = { },
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("智能体提问")
            }
        },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    "会话 " + question.sessionId.takeLast(6) + " 正在等待你的回答",
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                )
                question.questions.forEach { q ->
                    val selected = selections[q.id].orEmpty()
                    Text(
                        q.header?.takeIf { it.isNotBlank() } ?: "需要你的回答",
                        style = MaterialTheme.typography.titleSmall,
                        color = scheme.onSurface,
                    )
                    Text(q.question, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurface)
                    if (q.options.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            q.options.forEach { option ->
                                val isSelected = option.label in selected
                                FilterChip(
                                    selected = isSelected,
                                    enabled = !busy,
                                    onClick = {
                                        val current = selections[q.id].orEmpty()
                                        val next = if (q.multiSelect) {
                                            if (isSelected) current - option.label else current + option.label
                                        } else {
                                            setOf(option.label)
                                        }
                                        selections = selections + (q.id to next)
                                    },
                                    label = { Text(option.label) },
                                )
                            }
                        }
                        q.options.forEach { option ->
                            option.description?.takeIf { it.isNotBlank() }?.let { description ->
                                Text(
                                    option.label + "：" + description,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = scheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        value = customs[q.id].orEmpty(),
                        onValueChange = { value -> customs = customs + (q.id to value) },
                        enabled = !busy,
                        singleLine = q.options.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text(if (q.options.isEmpty()) "输入回答" else "补充自定义回答（可选）") },
                        textStyle = MaterialTheme.typography.bodySmall,
                    )
                }
                if (busy) {
                    Text("正在提交回答…", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = complete && !busy,
                onClick = {
                    onSubmit(
                        question.questions.map { q ->
                            val selected = selections[q.id].orEmpty().toList()
                            val custom = customs[q.id]?.trim().orEmpty()
                            QuestionAnswerItem(
                                id = q.id,
                                selected = selected,
                                custom = if (custom.isBlank()) null else custom,
                            )
                        },
                    )
                },
            ) { Text("提交回答") }
        },
        dismissButton = {
            TextButton(enabled = !busy, onClick = onSkip) { Text("跳过") }
        },
    )
}

/** Post one desktop-activity notification to the system tray (respects the OS permission). */
private fun postBoostNotification(context: Context, hub: HubRecord, item: NotificationItem) {
    try {
        val manager = NotificationManagerCompat.from(context)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val channel = NotificationChannel(
                "boost_notifications",
                "Boost 通知",
                NotificationManager.IMPORTANCE_HIGH,
            )
            channel.description = "对话结束、权限申请、文件与提问通知"
            manager.createNotificationChannel(channel)
        }
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            context,
            (hub.hubId + ":" + item.seq).hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, "boost_notifications")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(item.title.ifBlank { hub.hubName.ifBlank { "Boost" } })
            .setContentText(item.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(item.body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pending)
            .setWhen(if (item.createdAt > 0) item.createdAt else System.currentTimeMillis())
            .build()
        manager.notify((hub.hubId + ":" + item.seq).hashCode(), notification)
    } catch (_: Exception) {
        // Missing notification permission or a vendor ROM restriction must never break polling.
    }
}

private fun isTerminalTransfer(state: String, upload: Boolean): Boolean =
    if (upload) {
        state == TransferStore.UPLOAD_COMPLETED || state == TransferStore.UPLOAD_FAILED ||
            state == TransferStore.UPLOAD_CANCELLED || state == TransferStore.UPLOAD_PAUSED_AUTH
    } else {
        state == TransferStore.STATE_COMPLETED || state == TransferStore.STATE_FAILED ||
            state == TransferStore.STATE_CANCELLED || state == TransferStore.STATE_PAUSED_AUTH
    }

private fun isSuccessfulTransfer(state: String, upload: Boolean): Boolean =
    if (upload) state == TransferStore.UPLOAD_COMPLETED else state == TransferStore.STATE_COMPLETED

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
    if (name == "file") runCatching { uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }?.let { name = it } }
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

private fun formatSpeed(bytesPerSecond: Double): String {
    val v = if (bytesPerSecond.isFinite() && bytesPerSecond > 0.0) bytesPerSecond else 0.0
    return when {
        v >= 1024.0 * 1024.0 * 1024.0 -> String.format("%.2f GB/s", v / (1024.0 * 1024.0 * 1024.0))
        v >= 1024.0 * 1024.0 -> String.format("%.1f MB/s", v / (1024.0 * 1024.0))
        v >= 1024.0 -> String.format("%.0f KB/s", v / 1024.0)
        else -> String.format("%.0f B/s", v)
    }
}

private fun safeRelativeDir(value: String): String = value.replace('\\', '/').split('/')
    .filter { it.isNotBlank() && it != "." && it != ".." }.joinToString("/")

private fun enqueueDownload(
    container: AppContainer,
    hubId: String,
    offer: FileOffer,
    ticket: DownloadTicket,
    keepDirectory: Boolean,
): String {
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
    return localId
}

private fun enqueueUpload(
    container: AppContainer,
    hubId: String,
    uri: Uri,
    offer: FileOffer,
    upload: FileOfferUpload,
): String {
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
    return localId
}
