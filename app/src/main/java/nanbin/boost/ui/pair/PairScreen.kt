package nanbin.boost.ui.pair

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import nanbin.boost.R
import nanbin.boost.net.DiscoveredHub
import nanbin.boost.ui.components.BoostTopBar
import nanbin.boost.ui.components.MessageBanner
import nanbin.boost.ui.scan.QrScannerView
import nanbin.boost.ui.theme.BoostMotion

/**
 * Three first-class connection methods, shown as tabs:
 *  1. 扫码  — scan the desktop QR, connect immediately.
 *  2. 局域网验证码 — pick a discovered LAN hub and type the 6-digit code.
 *  3. 手动  — type address + temporary token (LAN or public reverse proxy).
 */
@Composable
fun PairScreen(
    initialMethod: String = PairViewModel.METHOD_QR,
    onPaired: () -> Unit,
    onBack: () -> Unit,
    viewModel: PairViewModel = viewModel(factory = PairViewModel.Factory),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scheme = MaterialTheme.colorScheme
    LaunchedEffect(Unit) { viewModel.setMethod(initialMethod) }

    Scaffold(
        topBar = {
            BoostTopBar(
                title = "连接电脑",
                subtitle = "扫码 / 局域网验证码 / 手动 Token",
                onBack = onBack,
            )
        },
        containerColor = scheme.surface,
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            MethodTabs(
                method = state.method,
                enabled = state.phase != PairViewModel.Phase.CONNECTING &&
                    state.phase != PairViewModel.Phase.AWAITING_DESKTOP &&
                    state.phase != PairViewModel.Phase.DONE,
                onSelect = { viewModel.setMethod(it) },
            )
            when (state.phase) {
                PairViewModel.Phase.CONNECTING,
                PairViewModel.Phase.AWAITING_DESKTOP,
                -> ConnectingStep(message = state.message.ifBlank { "正在连接电脑…" })
                PairViewModel.Phase.DONE -> DoneStep(state.hubName, state.host, onPaired)
                PairViewModel.Phase.ERROR -> ErrorStep(
                    message = state.error ?: "连接失败",
                    onRetry = { viewModel.reset() },
                )
                else -> when (state.method) {
                    PairViewModel.METHOD_CODE -> CodeStep(
                        discovered = state.discovered,
                        discovering = state.discovering,
                        selectedKey = state.selectedHubKey,
                        code = state.code,
                        initiating = state.initiating,
                        codeInitiated = state.codeInitiated,
                        error = state.error,
                        onRefresh = { viewModel.refreshDiscovery() },
                        onSelect = { viewModel.selectDiscovered(it) },
                        onCode = { viewModel.setCode(it) },
                        onInitiate = { viewModel.initiateCode() },
                        onConnect = { viewModel.start() },
                    )
                    PairViewModel.METHOD_MANUAL -> ManualStep(
                        address = state.manualAddress,
                        token = state.manualToken,
                        error = state.error,
                        onAddress = { viewModel.setManualAddress(it) },
                        onToken = { viewModel.setManualToken(it) },
                        onConnect = { viewModel.start() },
                    )
                    else -> ScannerStep(onCode = { viewModel.onQrScanned(it) })
                }
            }
            if (state.method == PairViewModel.METHOD_QR && state.phase == PairViewModel.Phase.IDLE) {
                MessageBanner("二维码包含地址和临时凭据，扫码后会自动连接，无需再在电脑上确认。")
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MethodTabs(method: String, enabled: Boolean, onSelect: (String) -> Unit) {
    val items = listOf(
        PairViewModel.METHOD_QR to "扫码",
        PairViewModel.METHOD_CODE to "验证码",
        PairViewModel.METHOD_MANUAL to "手动",
    )
    val selectedIndex = items.indexOfFirst { it.first == method }.coerceAtLeast(0)
    PrimaryTabRow(
        selectedTabIndex = selectedIndex,
        modifier = Modifier.fillMaxWidth(),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        items.forEach { (key, label) ->
            Tab(
                selected = method == key,
                onClick = { onSelect(key) },
                enabled = enabled,
                text = { Text(label, maxLines = 1) },
            )
        }
    }
}

@Composable
private fun ScannerStep(onCode: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(340.dp)
                .background(Color(0xFF0B0D0F), MaterialTheme.shapes.extraLarge),
        ) {
            QrScannerView(onCode = onCode, modifier = Modifier.fillMaxSize())
            ScannerOverlay(Modifier.fillMaxSize())
        }
        Text(
            text = "在电脑端的 Boost 面板点击「添加设备」，用相机扫描二维码即可直接连接。",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun CodeStep(
    discovered: List<DiscoveredHub>,
    discovering: Boolean,
    selectedKey: String?,
    code: String,
    initiating: Boolean,
    codeInitiated: Boolean,
    error: String?,
    onRefresh: () -> Unit,
    onSelect: (String) -> Unit,
    onCode: (String) -> Unit,
    onInitiate: () -> Unit,
    onConnect: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = "手机与电脑连接同一 Wi-Fi，在电脑端的 Boost 面板点击「添加设备」，然后输入电脑上显示的 6 位验证码。",
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurfaceVariant,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("搜索到的电脑", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onRefresh, enabled = !discovering) {
                if (discovering) CircularProgressIndicator(modifier = Modifier.size(15.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(6.dp))
                Text(if (discovering) "搜索中…" else "重新搜索")
            }
        }
        if (discovered.isEmpty() && !discovering) {
            MessageBanner("没有搜索到电脑。确认与电脑在同一局域网，或在电脑防火墙允许 UDP 5353 / 18396。")
        }
        discovered.forEach { hub ->
            val selected = hub.key == selectedKey
            OutlinedCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelect(hub.key) },
                colors = androidx.compose.material3.CardDefaults.outlinedCardColors(
                    containerColor = if (selected) scheme.primaryContainer.copy(alpha = 0.45f) else scheme.surface,
                ),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_desktop),
                        contentDescription = null,
                        tint = if (selected) scheme.primary else scheme.onSurfaceVariant,
                        modifier = Modifier.size(22.dp),
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(hub.name.ifBlank { "未命名电脑" }, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            hub.host + ":" + hub.port + " · " + hub.source,
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant,
                        )
                    }
                    Text(if (selected) "已选择" else "选择", style = MaterialTheme.typography.labelMedium, color = if (selected) scheme.primary else scheme.onSurfaceVariant)
                }
            }
        }
        if (error != null) MessageBanner(error, isError = true)
        val selectedReady = discovered.any { it.key == selectedKey && it.deviceId != null }
        if (!codeInitiated) {
            Text(
                text = "点击后，电脑的 DSH 会直接弹出 6 位验证码窗口；手机不会自动获取验证码。",
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
            )
            Button(
                onClick = onInitiate,
                enabled = selectedReady && !initiating,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (initiating) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(6.dp))
                Text(if (initiating) "正在请求电脑弹出验证码…" else "连接并在电脑上显示验证码")
            }
        } else {
            MessageBanner("电脑 DSH 已弹出验证码窗口，请查看后输入下面的 6 位验证码。")
            OutlinedTextField(
                value = code,
                onValueChange = onCode,
                label = { Text("6 位验证码") },
                placeholder = { Text("000000") },
                supportingText = { Text("从电脑端弹出的验证码窗口读取，3 分钟内有效") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                modifier = Modifier.fillMaxWidth(),
            )
            Button(
                onClick = onConnect,
                enabled = code.length == 6 && selectedReady,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("验证并连接") }
        }
    }
}

@Composable
private fun ManualStep(
    address: String,
    token: String,
    error: String?,
    onAddress: (String) -> Unit,
    onToken: (String) -> Unit,
    onConnect: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = "在电脑端的 Boost 面板「添加设备」页复制「连接地址」和「临时 Token」。电脑在局域网或公网转发后均可用这种方式。",
            style = MaterialTheme.typography.bodyMedium,
            color = scheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = address,
            onValueChange = onAddress,
            label = { Text("电脑地址") },
            placeholder = { Text("192.168.1.23:18396") },
            supportingText = { Text("可填 host:port；公网反代可填 https://你的域名") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = token,
            onValueChange = onToken,
            label = { Text("临时 Token") },
            placeholder = { Text("dshp1.…") },
            supportingText = { Text("从电脑端复制，仅本次配对有效（约 119 个字符）") },
            minLines = 2,
            maxLines = 4,
            modifier = Modifier.fillMaxWidth(),
        )
        if (error != null) MessageBanner(error, isError = true)
        Button(
            onClick = onConnect,
            enabled = address.isNotBlank() && token.isNotBlank(),
            modifier = Modifier.fillMaxWidth(),
        ) { Text("连接电脑") }
        Text(
            text = "提示：临时 Token 等同于一次性配对密码，请通过可信渠道传递，不要发到公开群聊。",
            style = MaterialTheme.typography.labelSmall,
            color = scheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun ConnectingStep(message: String) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                Modifier.fillMaxWidth().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                CircularProgressIndicator(modifier = Modifier.size(34.dp), strokeWidth = 3.dp)
                Text("正在连接", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun DoneStep(hubName: String, host: String, onPaired: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        MessageBanner("配对成功，已保存 " + hubName.ifBlank { host })
        Button(onClick = onPaired, modifier = Modifier.fillMaxWidth()) { Text("进入") }
    }
}

@Composable
private fun ErrorStep(message: String, onRetry: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        MessageBanner(message, isError = true)
        FilledTonalButton(onClick = onRetry) { Text("重新尝试") }
    }
}

/** The viewfinder overlay: dimmed frame, brackets and an animated sweep line. */
@Composable
private fun ScannerOverlay(modifier: Modifier = Modifier) {
    val accent = MaterialTheme.colorScheme.primary
    val transition = rememberInfiniteTransition(label = "scan")
    val progress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(2200, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "scanProgress",
    )

    Canvas(modifier) {
        val width = size.width
        val height = size.height
        val side = minOf(width, height) * 0.62f
        val left = (width - side) / 2f
        val top = (height - side) / 2f
        val right = left + side
        val bottom = top + side
        val scrim = Color.Black.copy(alpha = 0.55f)
        drawRect(scrim, topLeft = Offset(0f, 0f), size = Size(width, top))
        drawRect(scrim, topLeft = Offset(0f, bottom), size = Size(width, height - bottom))
        drawRect(scrim, topLeft = Offset(0f, 0f), size = Size(left, height))
        drawRect(scrim, topLeft = Offset(right, 0f), size = Size(width - right, height))
        val stroke = 3.dp.toPx()
        val corner = 20.dp.toPx()
        drawLine(accent, Offset(left, top + corner), Offset(left, top), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(accent, Offset(left, top), Offset(left + corner, top), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(accent, Offset(right - corner, top), Offset(right, top), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(accent, Offset(right, top), Offset(right, top + corner), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(accent, Offset(left, bottom - corner), Offset(left, bottom), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(accent, Offset(left, bottom), Offset(left + corner, bottom), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(accent, Offset(right - corner, bottom), Offset(right, bottom), strokeWidth = stroke, cap = StrokeCap.Round)
        drawLine(accent, Offset(right, bottom), Offset(right, bottom - corner), strokeWidth = stroke, cap = StrokeCap.Round)
        val y = top + side * progress
        drawLine(
            color = accent,
            start = Offset(left + 12.dp.toPx(), y),
            end = Offset(right - 12.dp.toPx(), y),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}
