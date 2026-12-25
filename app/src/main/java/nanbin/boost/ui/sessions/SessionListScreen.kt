package nanbin.boost.ui.sessions

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import nanbin.boost.R
import nanbin.boost.protocol.SessionSummary
import nanbin.boost.protocol.SessionWorkspaceOption
import nanbin.boost.ui.components.BoostTopBar
import nanbin.boost.ui.components.ChipTone
import nanbin.boost.ui.components.EmptyState
import nanbin.boost.ui.components.MessageBanner
import nanbin.boost.ui.components.StatusChip

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class)
@Composable
fun SessionListScreen(
    hubId: String,
    onBack: () -> Unit,
    onOpenSession: (String, String) -> Unit,
    onOpenWorkspace: () -> Unit,
) {
    val viewModel: SessionListViewModel = viewModel(
        key = "sessions-" + hubId,
        factory = SessionListViewModel.factory(hubId),
    )
    val state by viewModel.state.collectAsStateWithLifecycle()
    val scheme = MaterialTheme.colorScheme
    val groups = remember(state.sessions) { groupSessions(state.sessions) }
    var showWorkspacePicker by remember { mutableStateOf(false) }

    LifecycleResumeEffect(Unit) {
        viewModel.refresh()
        onPauseOrDispose { }
    }

    Scaffold(
        topBar = {
            BoostTopBar(
                title = state.hubName.ifBlank { "会话" },
                subtitle = state.sessions.size.toString() + " 个会话 · " + groups.size + " 个项目（已隐藏归档）",
                onBack = onBack,
                actions = {
                    IconButton(onClick = onOpenWorkspace) {
                        Icon(
                            painter = painterResource(R.drawable.ic_folder),
                            contentDescription = "工作区",
                        )
                    }
                    IconButton(onClick = { viewModel.refresh() }) {
                        Icon(painter = painterResource(R.drawable.ic_refresh), contentDescription = "刷新")
                    }
                },
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = {
                    viewModel.loadProjects()
                    showWorkspacePicker = true
                },
                icon = { Icon(painter = painterResource(R.drawable.ic_add), contentDescription = null) },
                text = { Text("新建会话") },
                containerColor = scheme.primaryContainer,
                contentColor = scheme.onPrimaryContainer,
            )
        },
        containerColor = scheme.surface,
    ) { padding ->
        LazyColumn(
            Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (state.error != null) {
                item(key = "error") { MessageBanner(state.error!!, isError = true) }
            }

            if (state.sessions.isEmpty() && !state.loading) {
                item(key = "empty") {
                    EmptyState(
                        title = "电脑上还没有会话",
                        message = "点右下角新建一个会话，然后回到这里和它对话。",
                        icon = {
                            Icon(
                                painter = painterResource(R.drawable.ic_terminal),
                                contentDescription = null,
                                tint = scheme.onSurfaceVariant,
                                modifier = Modifier.size(26.dp),
                            )
                        },
                    )
                }
            }

            groups.forEach { group ->
                item(key = "project-" + group.projectId) {
                    ProjectHeader(group = group)
                }
                items(group.sessions, key = { it.sessionId }) { session ->
                    SessionRow(
                        session = session,
                        onClick = { onOpenSession(hubId, session.sessionId) },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
        }
    }
    if (showWorkspacePicker) {
        WorkspacePickerSheet(
            state = state,
            onDismiss = { showWorkspacePicker = false },
            onRetry = { viewModel.loadProjects() },
            onPick = { option ->
                viewModel.createSession(rootId = option.rootId, workspaceId = option.workspaceId) { sessionId ->
                    showWorkspacePicker = false
                    onOpenSession(hubId, sessionId)
                }
            },
        )
    }
}

/** Required workspace chooser for every new conversation. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WorkspacePickerSheet(
    state: SessionListViewModel.UiState,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onPick: (SessionWorkspaceOption) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("选择工作区", style = MaterialTheme.typography.titleLarge)
            Text(
                "新会话会创建在所选 DSH 项目下；同一工作区的空白新会话会被复用，不再重复生成。",
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
            )
            if (state.loadingProjects && state.projects.isEmpty()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("正在读取电脑上的工作区…", style = MaterialTheme.typography.bodyMedium)
                }
            }
            state.error?.let { error ->
                Text("读取工作区失败：" + error, style = MaterialTheme.typography.bodySmall, color = scheme.error)
                OutlinedButton(onClick = onRetry, enabled = !state.loadingProjects) { Text("重试") }
            }
            state.projects.forEach { option ->
                val label = option.label.ifBlank { "未命名项目" }
                OutlinedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(enabled = !state.creating, onClick = { onPick(option) }),
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_folder),
                            contentDescription = null,
                            tint = scheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = label,
                            style = MaterialTheme.typography.titleSmall,
                            color = scheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (state.creating) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(
                                painter = painterResource(R.drawable.ic_chevron_right),
                                contentDescription = "使用这个工作区新建会话",
                                tint = scheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
            if (state.projects.isEmpty() && !state.loadingProjects && state.error == null) {
                Text("电脑上没有可选的工作区，请先在 DSH 中创建项目。", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
            }
        }
    }
}

/** A DSH workspace/project section header on the session list. */
@Composable
private fun ProjectHeader(group: SessionGroup) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .padding(top = 10.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_folder),
            contentDescription = null,
            tint = scheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = group.label,
            style = MaterialTheme.typography.titleSmall,
            color = scheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        StatusChip(text = group.sessions.size.toString() + " 个会话", tone = ChipTone.Neutral)
    }
}

/** One session on the desktop, with its live state. */
@Composable
private fun SessionRow(
    session: SessionSummary,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val running = session.running
    val waiting = session.waitingForInput

    ElevatedCard(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.elevatedCardColors(containerColor = scheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = session.title.ifBlank { "新会话" },
                    style = MaterialTheme.typography.titleMedium,
                    color = scheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                StatusChip(
                    text = when {
                        running -> "运行中"
                        waiting -> "待处理"
                        else -> "空闲"
                    },
                    tone = when {
                        running -> ChipTone.Running
                        waiting -> ChipTone.Warning
                        else -> ChipTone.Neutral
                    },
                    pulsing = running,
                )
            }
            session.preview?.takeIf { it.isNotBlank() }?.let {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
