package nanbin.boost.ui.settings

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import nanbin.boost.BoostApp
import nanbin.boost.ui.components.BoostTopBar
import nanbin.boost.ui.components.MessageBanner

/**
 * App settings: the phone name advertised while pairing, appearance mode
 * (system/light/dark) and read-only security/version information.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val app = LocalContext.current.applicationContext as BoostApp
    val store = app.container.settingsStore
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var themeMode by remember { mutableStateOf("system") }
    var accentMode by remember { mutableStateOf("mono") }
    var collapseDetails by remember { mutableStateOf(true) }
    var fileKeepDirectory by remember { mutableStateOf(false) }
    var notificationsEnabled by remember { mutableStateOf(true) }
    var notice by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme

    LaunchedEffect(Unit) {
        name = runCatching { store.deviceName() }.getOrDefault("")
        themeMode = runCatching { store.themeMode() }.getOrDefault("system")
        accentMode = runCatching { store.accentMode() }.getOrDefault("mono")
        collapseDetails = runCatching { store.collapseDetails() }.getOrDefault(true)
        fileKeepDirectory = runCatching { store.fileKeepDirectory() }.getOrDefault(false)
        notificationsEnabled = runCatching { store.notificationsEnabled() }.getOrDefault(true)
    }

    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notice = if (granted) "已允许 Boost 发送系统通知" else "系统通知权限未开启：可在系统设置中允许 Boost 的通知"
    }

    fun toggleNotifications(value: Boolean) {
        notificationsEnabled = value
        scope.launch {
            runCatching { store.setNotificationsEnabled(value) }
                .onSuccess {
                    notice = if (value) "已开启通知：对话结束、权限申请、文件传输和提问都会提醒" else "已关闭通知，不再提醒"
                    error = null
                }
                .onFailure { error = "通知设置保存失败" }
        }
        if (value && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            runCatching { notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }
        }
    }

    fun saveName() {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) {
            error = "手机名称不能为空"
            return
        }
        if (saving) return
        saving = true
        scope.launch {
            runCatching { store.setDeviceName(trimmed.take(32)) }
                .onSuccess {
                    name = trimmed.take(32)
                    error = null
                    notice = "手机名称已保存，下次配对时会显示在电脑上"
                }
                .onFailure {
                    error = "保存失败，请重试"
                }
            saving = false
        }
    }

    fun chooseTheme(value: String) {
        themeMode = value
        scope.launch {
            runCatching { store.setThemeMode(value) }
                .onSuccess { notice = "外观已切换为" + themeLabel(value); error = null }
                .onFailure { error = "外观保存失败" }
        }
    }

    fun chooseAccent(value: String) {
        accentMode = value
        scope.launch {
            runCatching { store.setAccentMode(value) }
                .onSuccess { notice = "主题色已切换为" + accentLabel(value); error = null }
                .onFailure { error = "主题色保存失败" }
        }
    }

    fun toggleCollapse(value: Boolean) {
        collapseDetails = value
        scope.launch {
            runCatching { store.setCollapseDetails(value) }
                .onSuccess { notice = if (value) "已开启：对话只保留最终回复，过程折叠显示" else "已关闭：对话显示完整思考和工具过程"; error = null }
                .onFailure { error = "对话设置保存失败" }
        }
    }

    fun toggleFileKeepDirectory(value: Boolean) {
        fileKeepDirectory = value
        scope.launch {
            runCatching { store.setFileKeepDirectory(value) }
                .onSuccess {
                    notice = if (value) "接收文件默认保持原目录（保存在下载文件夹内）" else "接收文件默认直接放到下载文件夹"
                    error = null
                }
                .onFailure { error = "文件保存设置保存失败" }
        }
    }

    Scaffold(
        topBar = { BoostTopBar(title = "设置", subtitle = "设备、外观与关于", onBack = onBack) },
        containerColor = scheme.surface,
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            notice?.let { MessageBanner(it) }
            error?.let { MessageBanner(it, isError = true) }

            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("设备名称", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "配对时电脑端显示这台手机的名称，方便在 DSH 设备列表中辨认。",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                    OutlinedTextField(
                        value = name,
                        onValueChange = { if (it.length <= 32) { name = it; error = null } },
                        label = { Text("这台手机的名称") },
                        placeholder = { Text("例如：我的 Pixel") },
                        supportingText = { Text("最多 32 个字符") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(onClick = { saveName() }, enabled = !saving && name.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                        Text(if (saving) "正在保存…" else "保存名称")
                    }
                }
            }

            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("外观", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "默认跟随系统深色/浅色设置，也可以固定一种外观。",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = themeMode == "system",
                            onClick = { chooseTheme("system") },
                            label = { Text("跟随系统") },
                        )
                        FilterChip(
                            selected = themeMode == "light",
                            onClick = { chooseTheme("light") },
                            label = { Text("浅色") },
                        )
                        FilterChip(
                            selected = themeMode == "dark",
                            onClick = { chooseTheme("dark") },
                            label = { Text("深色") },
                        )
                    }
                    Spacer(Modifier.height(2.dp))
                    Text("主题色", style = MaterialTheme.typography.titleSmall)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        listOf("mono" to "黑白（默认）", "amber" to "琥珀橙", "teal" to "青绿", "indigo" to "靛蓝").forEach { (key, label) ->
                            FilterChip(
                                selected = accentMode == key,
                                onClick = { chooseAccent(key) },
                                label = { Text(label) },
                            )
                        }
                    }
                }
            }

            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("对话", style = MaterialTheme.typography.titleMedium)
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("详细折叠", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "开启后，对话中只直接显示最终回复；推理过程、工具调用/结果、流式草稿和中间内容会折叠为可展开的“执行过程”。",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = collapseDetails, onCheckedChange = { toggleCollapse(it) })
                    }
                }
            }

            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("文件接收", style = MaterialTheme.typography.titleMedium)
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("默认直接放到下载文件夹", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "关闭时文件平铺保存在 Downloads；开启后默认保持电脑发来的相对目录结构（仍在 Downloads 内）。每次接收窗口也可以临时改选。",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = fileKeepDirectory, onCheckedChange = { toggleFileKeepDirectory(it) })
                    }
                }
            }

            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("通知", style = MaterialTheme.typography.titleMedium)
                    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("是否通知", style = MaterialTheme.typography.bodyLarge)
                            Text(
                                "开启后，电脑端的一轮对话结束（由电脑 AI 概括要点）、申请权限、发送文件、智能体提问都会发来通知。电脑需与手机保持配对；关闭后不再提醒。",
                                style = MaterialTheme.typography.bodySmall,
                                color = scheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = notificationsEnabled, onCheckedChange = { toggleNotifications(it) })
                    }
                }
            }

            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("关于", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(2.dp))
                    Text("Boost Connecter Android", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "版本 2.4.1 · 协议 v2.4.0",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "连接仅发生在手机与你配对的电脑之间。v1 使用明文 HTTP + 临时配对凭据，请只在可信私有局域网使用；公网访问请通过 HTTPS 反向代理或可信隧道。",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private fun themeLabel(mode: String): String = when (mode) {
    "light" -> "浅色"
    "dark" -> "深色"
    else -> "跟随系统"
}

private fun accentLabel(mode: String): String = when (mode) {
    "amber" -> "琥珀橙"
    "teal" -> "青绿"
    "indigo" -> "靛蓝"
    else -> "黑白"
}
