package nanbin.boost.ui.home

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import nanbin.boost.R
import nanbin.boost.security.HubRecord
import nanbin.boost.ui.components.BoostTopBar
import nanbin.boost.ui.components.ChipTone
import nanbin.boost.ui.components.EmptyState
import nanbin.boost.ui.components.HubAvatar
import nanbin.boost.ui.components.MessageBanner
import nanbin.boost.ui.components.SectionTitle
import nanbin.boost.ui.components.StatusChip
import nanbin.boost.ui.theme.BoostMotion

/**
 * Home intentionally shows only successfully paired computers. Every way to
 * add a device (scan / LAN code / manual token) lives in the top-right "+".
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen(
    onConnect: (String) -> Unit,
    onOpenHub: (String) -> Unit,
    onSettings: () -> Unit,
    onSendFile: () -> Unit,
    viewModel: HomeViewModel = viewModel(factory = HomeViewModel.Factory),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scheme = MaterialTheme.colorScheme
    val pendingUnpair = remember { mutableStateOf<HubRecord?>(null) }
    var addMenuExpanded by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { viewModel.refreshHubs() }

    Scaffold(
        topBar = {
            BoostTopBar(
                title = "Boost",
                brand = true,
                actions = {
                    IconButton(onClick = onSendFile) {
                        Icon(
                            painter = painterResource(R.drawable.ic_upload),
                            contentDescription = "发送文件到电脑",
                        )
                    }
                    RefreshAction(
                        refreshing = state.refreshing,
                        onClick = { viewModel.refresh() },
                    )
                    AddDeviceMenu(
                        expanded = addMenuExpanded,
                        onExpandedChange = { addMenuExpanded = it },
                        onConnect = { mode ->
                            addMenuExpanded = false
                            onConnect(mode)
                        },
                    )
                    IconButton(onClick = onSettings) {
                        Icon(
                            painter = painterResource(R.drawable.ic_settings),
                            contentDescription = "设置",
                        )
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
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "banner") {
                AnimatedVisibility(
                    visible = state.error != null || state.notice != null,
                    enter = fadeIn(BoostMotion.effects()) + expandVertically(BoostMotion.spatial()),
                    exit = fadeOut(BoostMotion.fastEffects()) + shrinkVertically(BoostMotion.spatial()),
                ) {
                    MessageBanner(
                        text = state.error ?: state.notice.orEmpty(),
                        isError = state.error != null,
                    )
                }
            }

            item(key = "hubs-title") {
                SectionTitle("已配对的电脑") {
                    Text(
                        text = state.hubs.size.toString(),
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onSurfaceVariant,
                    )
                }
            }

            if (state.hubs.isEmpty()) {
                item(key = "hubs-empty") {
                    EmptyState(
                        title = "还没有配对的电脑",
                        message = "点击右上角的 +，选择扫码直接连接、局域网验证码或手动 Token 添加电脑。",
                        icon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_desktop),
                                contentDescription = null,
                                tint = scheme.onSurfaceVariant,
                                modifier = Modifier.size(26.dp),
                            )
                        },
                    )
                }
            }

            items(state.hubs, key = { it.hubId }) { hub ->
                HubCard(
                    hub = hub,
                    connected = state.connected[hub.hubId] == true,
                    onOpen = { onOpenHub(hub.hubId) },
                    onRemove = { pendingUnpair.value = hub },
                    modifier = Modifier.animateItem(),
                )
            }
        }

        pendingUnpair.value?.let { hub ->
            AlertDialog(
                onDismissRequest = { pendingUnpair.value = null },
                title = { Text("解除配对？") },
                text = {
                    Text("将通知电脑立即解除与「" + hub.hubName.ifBlank { hub.hubId } + "」的配对。解除后这台电脑会从列表移除，电脑端也会自动同步失效。")
                },
                confirmButton = {
                    TextButton(onClick = {
                        pendingUnpair.value = null
                        viewModel.unpair(hub.hubId)
                    }) { Text("确认解除", color = scheme.error) }
                },
                dismissButton = {
                    TextButton(onClick = { pendingUnpair.value = null }) { Text("取消") }
                },
            )
        }
    }
}

/** Refresh paired computers; spins while the health check is running. */
@Composable
private fun RefreshAction(refreshing: Boolean, onClick: () -> Unit) {
    val angle = remember { Animatable(0f) }
    LaunchedEffect(refreshing) {
        if (!refreshing) {
            angle.snapTo(0f)
            return@LaunchedEffect
        }
        while (true) {
            angle.animateTo(
                targetValue = angle.value + 360f,
                animationSpec = tween(900, easing = LinearEasing),
            )
        }
    }
    IconButton(onClick = onClick, enabled = !refreshing) {
        Icon(
            painter = painterResource(R.drawable.ic_refresh),
            contentDescription = if (refreshing) "正在刷新" else "刷新",
            modifier = Modifier.graphicsLayer { rotationZ = angle.value },
        )
    }
}

/** The sole "add device" entry on Home: a + button that opens the three methods. */
@Composable
private fun AddDeviceMenu(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onConnect: (String) -> Unit,
) {
    Box {
        IconButton(onClick = { onExpandedChange(true) }) {
            Icon(
                painter = painterResource(R.drawable.ic_add),
                contentDescription = "添加设备",
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { onExpandedChange(false) },
        ) {
            DropdownMenuItem(
                text = {
                    Column {
                        Text("扫码直接连接")
                        Text(
                            "扫描电脑端二维码，自动连接",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                leadingIcon = { Icon(painterResource(R.drawable.ic_qr), contentDescription = null) },
                onClick = { onConnect("qr") },
            )
            DropdownMenuItem(
                text = {
                    Column {
                        Text("局域网验证码")
                        Text(
                            "搜索电脑，在电脑弹窗中查看验证码",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                leadingIcon = { Icon(painterResource(R.drawable.ic_link), contentDescription = null) },
                onClick = { onConnect("code") },
            )
            DropdownMenuItem(
                text = {
                    Column {
                        Text("手动 Token")
                        Text(
                            "填写地址与临时 Token，可用于公网反代",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                leadingIcon = { Icon(painterResource(R.drawable.ic_desktop), contentDescription = null) },
                onClick = { onConnect("manual") },
            )
        }
    }
}

/** A paired computer. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun HubCard(
    hub: HubRecord,
    connected: Boolean,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    ElevatedCard(modifier = modifier.fillMaxWidth()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HubAvatar(
                name = hub.hubName.ifBlank { hub.hubId },
                avatarDataUrl = hub.avatar,
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = hub.hubName.ifBlank { hub.hubId },
                    style = MaterialTheme.typography.titleMedium,
                    color = scheme.onSurface,
                )
                Text(
                    text = hub.host + ":" + hub.port,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
            }
            // v2.4.0: a paired computer only shows whether it is reachable now;
            // the old "已配对" chip and "检查连接" button are gone.
            StatusChip(
                text = if (connected) "已连接" else "未连接",
                tone = if (connected) ChipTone.Primary else ChipTone.Neutral,
                pulsing = connected,
            )
        }
        FlowRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Button(onClick = onOpen) { Text("打开") }
            TextButton(onClick = onRemove) { Text("解除配对") }
        }
    }
}
