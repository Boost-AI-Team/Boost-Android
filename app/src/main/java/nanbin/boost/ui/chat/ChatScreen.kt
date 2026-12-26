package nanbin.boost.ui.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.IntOffset
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import nanbin.boost.R
import nanbin.boost.protocol.ApprovalRequested
import nanbin.boost.protocol.ModelOption
import nanbin.boost.protocol.SessionOptions
import nanbin.boost.protocol.QueueItem
import nanbin.boost.protocol.PendingQuestion
import nanbin.boost.protocol.QuestionAnswerItem
import nanbin.boost.protocol.QuestionItem
import nanbin.boost.ui.components.BoostLogo
import nanbin.boost.ui.components.BoostTopBar
import nanbin.boost.ui.components.ChipTone
import nanbin.boost.ui.components.PulseDot
import nanbin.boost.ui.components.StatusChip
import nanbin.boost.ui.theme.BoostMotion

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ChatScreen(
    hubId: String,
    sessionId: String,
    title: String,
    onBack: () -> Unit,
    onOpenSessions: () -> Unit,
    onOpenWorkspace: () -> Unit,
) {
    val viewModel: ChatViewModel = viewModel(
        key = "chat-" + hubId + "-" + sessionId,
        factory = ChatViewModel.factory(hubId, sessionId),
    )
    val state by viewModel.state.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val scheme = MaterialTheme.colorScheme
    var showModelSheet by remember { mutableStateOf(false) }
    val queuedClientIds = remember(state.runtime.queue) {
        state.runtime.queue.mapNotNull { it.clientMessageId }.toSet()
    }
    val displayItems = remember(state.items, state.collapseDetails, queuedClientIds) {
        val visibleItems = if (queuedClientIds.isEmpty()) state.items else state.items.filterNot { item ->
            item is ChatItem.User && item.pending && item.clientMessageId != null && item.clientMessageId in queuedClientIds
        }
        buildChatDisplayItems(visibleItems, state.collapseDetails)
    }
    val density = LocalDensity.current
    val imeVisible = WindowInsets.imeAnimationTarget.getBottom(density) >
        WindowInsets.navigationBars.getBottom(density)
    val imeOffset = animatedImeOffset()
    val swipeOffset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val maxSwipePx = with(density) { 150.dp.toPx() }
    val swipeThresholdPx = with(density) { 72.dp.toPx() }

    // ---------------------------------------------------------------------
    // v2.4.0: follow the tail of the conversation.
    //
    // "followTail" means "stay pinned to the newest content". New messages and
    // streaming deltas scroll the list down while it is true. As soon as the
    // user drags the list upward it becomes false and incoming text no longer
    // moves the viewport. Scrolling back to the bottom, sending a message or
    // tapping the bottom-right button turns it back on.
    // ---------------------------------------------------------------------
    var followTail by remember { mutableStateOf(true) }
    // True while one of our own scroll animations is running, so that our
    // programmatic movement is never mistaken for a user scroll.
    val autoScrolling = remember { mutableStateOf(false) }
    val tailSignals = remember {
        // replay = 1 so a screen that is composed with messages already present
        // (rotation, returning to a retained screen) still scrolls to the tail.
        MutableSharedFlow<Unit>(
            replay = 1,
            extraBufferCapacity = 1,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )
    }
    val isDragged by listState.interactionSource.collectIsDraggedAsState()
    val atBottom by remember { derivedStateOf { !listState.canScrollForward } }
    // A signature of the newest content only. Prepending older history changes
    // earlier items and must never move the user's reading position.
    val tailStamp = remember(displayItems, state.runtime.pendingQuestions, state.approvals, state.outcomes) {
        buildString {
            append(displayItems.lastOrNull()?.tailStamp().orEmpty())
            append('|').append(state.runtime.pendingQuestions.size)
            append('|').append(state.runtime.pendingQuestions.lastOrNull()?.questionId.orEmpty())
            append('|').append(state.approvals.size)
            append('|').append(state.approvals.lastOrNull()?.approvalId.orEmpty())
            append('|').append(state.outcomes.takeLast(3).joinToString(",") { it.approvalId })
        }
    }
    val expectedItemCount = (if (state.hasMoreOlder) 1 else 0) + displayItems.size +
        state.runtime.pendingQuestions.size + state.approvals.size + state.outcomes.takeLast(3).size
    val latestCount by rememberUpdatedState(expectedItemCount)

    // Every change of the newest content asks the single scroll consumer below
    // to pin the viewport to the bottom. The consumer is never cancelled by a
    // new delta (only conflated), so fast streaming cannot interrupt an
    // in-flight follow animation.
    LaunchedEffect(tailStamp) {
        tailSignals.tryEmit(Unit)
    }
    LaunchedEffect(Unit) {
        var sawItems = false
        tailSignals.collect {
            val count = latestCount
            if (count <= 0 || !followTail) return@collect
            val animate = sawItems
            autoScrolling.value = true
            try {
                if (animate) {
                    // The newest message is already on screen; just move to the
                    // true bottom. This keeps a tall streaming answer pinned.
                    var guard = 0
                    while (listState.canScrollForward && guard++ < 64) {
                        try {
                            listState.animateScrollBy(20_000f, animationSpec = tween(180))
                        } catch (e: CancellationException) {
                            // A user drag/fling takes priority over the follow animation.
                            // Only swallow that case: our own coroutine being cancelled
                            // (leaving the screen) must still propagate.
                            if (!currentCoroutineContext().isActive) throw e
                            break
                        }
                    }
                } else {
                    // First load (or first message): jump straight to the end.
                    listState.scrollToItem(count - 1)
                    var guard = 0
                    while (listState.canScrollForward && guard++ < 64) listState.scrollBy(100_000f)
                }
                sawItems = true
            } finally {
                autoScrolling.value = false
            }
        }
    }

    // A drag always means "I want to read here": stop following immediately.
    var userDragged by remember { mutableStateOf(false) }
    LaunchedEffect(isDragged) {
        if (isDragged) {
            userDragged = true
            followTail = false
        }
    }
    // When a user scroll settles at the bottom again, following resumes. Our
    // own animations never change followTail and never cancel it mid-stream.
    LaunchedEffect(listState) {
        snapshotFlow {
            Triple(listState.isScrollInProgress, listState.canScrollForward, autoScrolling.value)
        }.collect { (scrolling, canForward, auto) ->
            if (scrolling) {
                // Non-drag scrolling (mouse wheel, accessibility, ...) that moves
                // away from the bottom is the user reading history too.
                if (!auto && canForward) followTail = false
            } else if (!auto) {
                if (userDragged) {
                    followTail = !canForward
                    userDragged = false
                } else if (!canForward) {
                    followTail = true
                }
            }
        }
    }

    // Keyboard opening shrinks the viewport: keep the latest turn in view, but
    // only while the user is still following the conversation.
    LaunchedEffect(imeVisible) {
        if (imeVisible && followTail) {
            delay(180)
            tailSignals.tryEmit(Unit)
        }
    }
    LaunchedEffect(showModelSheet) {
        if (showModelSheet && state.options == null) viewModel.loadModelOptions()
    }
    LaunchedEffect(Unit) {
        if (state.options == null) viewModel.loadModelOptions()
    }

    Box(
        Modifier
            .fillMaxSize()
            .offset { IntOffset(swipeOffset.value.roundToInt(), 0) }
            .pointerInput(sessionId) {
                detectHorizontalDragGestures(
                    onDragStart = { scope.launch { swipeOffset.stop() } },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        scope.launch {
                            swipeOffset.snapTo((swipeOffset.value + dragAmount).coerceIn(-maxSwipePx, 0f))
                        }
                    },
                    onDragEnd = {
                        scope.launch {
                            if (-swipeOffset.value >= swipeThresholdPx) {
                                swipeOffset.animateTo(-maxSwipePx, tween(160))
                                onOpenSessions()
                                swipeOffset.snapTo(0f)
                            } else {
                                swipeOffset.animateTo(0f, BoostMotion.spatial())
                            }
                        }
                    },
                    onDragCancel = { scope.launch { swipeOffset.animateTo(0f, BoostMotion.spatial()) } },
                )
            },
    ) {
    Scaffold(
        topBar = {
            BoostTopBar(
                title = title,
                onBack = onBack,
                subtitleContent = { ConnectionIndicator(state.connection) },
                actions = {
                    IconButton(onClick = onOpenWorkspace) {
                        Icon(
                            painter = painterResource(R.drawable.ic_folder),
                            contentDescription = "工作区",
                        )
                    }
                },
            )
        },
        containerColor = scheme.surface,
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(bottom = imeOffset),
        ) {
            ChatModelBar(
                state = state,
                onClick = { showModelSheet = true },
            )
            QueuePanel(
                queue = state.runtime.queue,
                updatingId = state.queueUpdatingId,
                onSteer = { itemId -> viewModel.updateQueue(itemId, "steer") },
                onRemove = { itemId -> viewModel.updateQueue(itemId, "remove") },
            )
            state.banner?.let { banner ->
                Surface(
                    color = scheme.errorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = banner,
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onErrorContainer,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                }
            }

            Box(
                Modifier
                    .fillMaxWidth()
                    .weight(1f),
            ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (state.hasMoreOlder) {
                    item(key = "load-older") {
                        if (state.loadingOlder) {
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                                Text("正在加载更早消息…", style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                            }
                        } else {
                            OutlinedButton(onClick = { viewModel.loadOlder() }, modifier = Modifier.fillMaxWidth()) {
                                Text("加载更早消息")
                            }
                        }
                    }
                }
                items(displayItems, key = { it.key }) { entry ->
                    when (entry) {
                        is ChatDisplayItem.Single -> when (val item = entry.item) {
                            is ChatItem.User -> UserBubble(item, Modifier.animateItem())
                            is ChatItem.Assistant -> AssistantBubble(
                                item,
                                showReasoning = !state.collapseDetails,
                                modifier = Modifier.animateItem(),
                            )
                            is ChatItem.Draft -> DraftBubble(item, Modifier.animateItem())
                            is ChatItem.ToolCall -> ToolCallCard(item, Modifier.animateItem())
                            is ChatItem.ToolResult -> ToolResultCard(item, Modifier.animateItem())
                        }
                        is ChatDisplayItem.Details -> DetailGroup(entry, Modifier.animateItem())
                    }
                }
                items(state.runtime.pendingQuestions, key = { "question-" + it.questionId }) { question ->
                    QuestionCard(
                        pending = question,
                        answering = state.questionAnsweringId == question.questionId,
                        onAnswer = { answers -> viewModel.answerQuestion(question.questionId, answers) },
                        modifier = Modifier.animateItem(),
                    )
                }
                items(state.approvals, key = { it.approvalId }) { approval ->
                    ApprovalCard(
                        approval = approval,
                        onAllow = { viewModel.decide(approval.approvalId, true) },
                        onReject = { viewModel.decide(approval.approvalId, false) },
                        modifier = Modifier.animateItem(),
                    )
                }
                items(state.outcomes.takeLast(3), key = { it.approvalId }) { outcome ->
                    Text(
                        text = "审批已结束：" + outcome.outcome + "（" + outcome.resolvedBy + "）",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
            }

            // v2.4.0: bottom-right "jump to the bottom and follow" button. It is
            // only shown while there is newer content below the viewport.
            if (!atBottom && expectedItemCount > 0) {
                SmallFloatingActionButton(
                    onClick = {
                        followTail = true
                        scope.launch {
                            autoScrolling.value = true
                            try {
                                val count = latestCount
                                if (count > 0) {
                                    listState.animateScrollToItem(count - 1)
                                    var guard = 0
                                    while (listState.canScrollForward && guard++ < 64) {
                                        listState.animateScrollBy(20_000f, animationSpec = tween(180))
                                    }
                                }
                            } finally {
                                autoScrolling.value = false
                            }
                        }
                    },
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(end = 16.dp, bottom = 16.dp),
                    shape = CircleShape,
                    containerColor = scheme.surfaceContainerHigh,
                    contentColor = scheme.primary,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_arrow_down),
                        contentDescription = "回到底部并跟随对话",
                    )
                }
            }
            }

            Composer(
                value = state.input,
                sending = state.sending,
                // v2.4.0: the stop button lives next to Send and only exists
                // while a turn is actually running.
                running = state.runtime.running,
                onChange = { viewModel.setInput(it) },
                onSend = {
                    // Sending is an explicit request to look at the newest turn.
                    followTail = true
                    viewModel.send(state.input)
                },
                onStop = { viewModel.cancelTurn() },
            )
        }
    }
    }
    if (showModelSheet) {
        ModelSheet(
            state = state,
            onDismiss = { showModelSheet = false },
            onReload = { viewModel.loadModelOptions() },
            onSelect = { provider, model, effort -> viewModel.selectModel(provider, model, effort) },
        )
    }
}

/**
 * IME offset above the navigation bar already padded by Scaffold. The keyboard
 * target inset is animated locally so the composer follows smoothly on every
 * supported Android version (including devices without WindowInsetsAnimation).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun animatedImeOffset(): androidx.compose.ui.unit.Dp {
    val density = LocalDensity.current
    val target = with(density) {
        (WindowInsets.imeAnimationTarget.getBottom(this) - WindowInsets.navigationBars.getBottom(this))
            .coerceAtLeast(0)
            .toDp()
    }
    val offset by animateDpAsState(
        targetValue = target,
        animationSpec = BoostMotion.effects(durationMillis = 240),
        label = "chatImeOffset",
    )
    return offset
}

/**
 * Model + reasoning selector lives in a compact bar under the app bar instead
 * of crowding the top-right actions. Tapping it opens the full model sheet.
 */
@Composable
private fun ChatModelBar(
    state: ChatViewModel.UiState,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val current = state.options?.current
    val modelText = current?.model?.takeIf { it.isNotBlank() } ?: when {
        state.optionsLoading -> "正在读取模型…"
        else -> "选择模型与思考强度"
    }
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = scheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .padding(top = 6.dp)
            .clickable(onClick = onClick),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_settings),
                contentDescription = null,
                tint = scheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
            Text("模型", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
            Text(
                text = modelText,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            current?.reasoningEffort?.takeIf { it.isNotBlank() }?.let { effort ->
                Surface(shape = RoundedCornerShape(8.dp), color = scheme.primaryContainer) {
                    Text(
                        text = "思考 " + effort,
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onPrimaryContainer,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
            }
            Icon(
                painter = painterResource(R.drawable.ic_chevron_right),
                contentDescription = "切换模型与思考强度",
                tint = scheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** Live DSH inbox queue with steer ("send now") and remove actions. */
@Composable
private fun QueuePanel(
    queue: List<QueueItem>,
    updatingId: String?,
    onSteer: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    if (queue.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = scheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .padding(top = 6.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_send),
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(16.dp),
                )
                Text("排队中", style = MaterialTheme.typography.titleSmall, color = scheme.onSurface)
                Text(queue.size.toString() + " 条", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                Text("立即发送会插入当前回合", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            queue.forEach { item ->
                val busy = updatingId == item.itemId
                val steering = item.placement == "steering"
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        StatusChip(
                            text = if (steering) "立即发送中" else "排队中",
                            tone = if (steering) ChipTone.Primary else ChipTone.Neutral,
                        )
                        Spacer(Modifier.weight(1f))
                        if (busy) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                            Spacer(Modifier.width(4.dp))
                        } else {
                            if (!steering) {
                                TextButton(
                                    onClick = { onSteer(item.itemId) },
                                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                                ) { Text("立即发送") }
                            }
                            TextButton(
                                onClick = { onRemove(item.itemId) },
                                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                            ) { Text("移除") }
                        }
                    }
                    Text(
                        text = item.text.ifBlank { "（无文本内容）" },
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurface,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** A message the user sent. */
@Composable
private fun UserBubble(item: ChatItem.User, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.End,
    ) {
        Surface(
            shape = RoundedCornerShape(
                topStart = 20.dp,
                topEnd = 20.dp,
                bottomStart = 20.dp,
                bottomEnd = 6.dp,
            ),
            color = scheme.primaryContainer,
            modifier = Modifier.fillMaxWidth(0.88f),
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Text(
                    text = item.text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = scheme.onPrimaryContainer,
                )
                if (item.pending) {
                    Spacer(Modifier.size(4.dp))
                    Text(
                        text = "发送中…",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onPrimaryContainer.copy(alpha = 0.7f),
                    )
                }
            }
        }
    }
}

/** A reply from the model on the desktop. */
@Composable
private fun AssistantBubble(
    item: ChatItem.Assistant,
    showReasoning: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            BoostLogo(size = 20.dp)
            Spacer(Modifier.width(6.dp))
            Text(
                text = "Boost",
                style = MaterialTheme.typography.labelMedium,
                color = scheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.size(6.dp))
        item.reasoning?.takeIf { showReasoning && it.isNotBlank() }?.let { reasoning ->
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = scheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = reasoning,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
            Spacer(Modifier.size(6.dp))
        }
        Surface(
            shape = RoundedCornerShape(
                topStart = 6.dp,
                topEnd = 20.dp,
                bottomStart = 20.dp,
                bottomEnd = 20.dp,
            ),
            color = scheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                MarkdownText(
                    markdown = item.text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = scheme.onSurface,
                )
                if (item.interrupted) {
                    Spacer(Modifier.size(4.dp))
                    Text(
                        text = "连接中断，结果待确认",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.error,
                    )
                }
            }
        }
    }
}

/** The streaming placeholder while the desktop is still writing. */
@Composable
private fun DraftBubble(item: ChatItem.Draft, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth()) {
        item.reasoning.takeIf { it.isNotBlank() }?.let { reasoning ->
            Text(
                text = reasoning,
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        Surface(
            shape = RoundedCornerShape(
                topStart = 6.dp,
                topEnd = 20.dp,
                bottomStart = 20.dp,
                bottomEnd = 20.dp,
            ),
            color = scheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                MarkdownText(
                    markdown = item.text,
                    style = MaterialTheme.typography.bodyLarge,
                    color = scheme.onSurface,
                )
                Spacer(Modifier.size(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(10.dp),
                        strokeWidth = 1.5.dp,
                        color = if (item.interrupted) scheme.error else scheme.primary,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = if (item.interrupted) "连接中断，等待结果确认…" else "正在输入…",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (item.interrupted) scheme.error else scheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** A tool the desktop is about to run. */
@Composable
private fun ToolCallCard(item: ChatItem.ToolCall, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    OutlinedCard(modifier = modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = painterResource(R.drawable.ic_terminal),
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "工具调用",
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleSmall,
                    color = scheme.onSurface,
                )
            }
            if (item.arguments.isNotBlank()) {
                Spacer(Modifier.size(8.dp))
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = scheme.surfaceContainerHighest,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = item.arguments,
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = FontFamily.Monospace,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                    )
                }
            }
            if (item.truncated) {
                Spacer(Modifier.size(6.dp))
                Text(
                    text = "参数已截断",
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.error,
                )
            }
        }
    }
}

/** What the tool returned. */
@Composable
private fun ToolResultCard(item: ChatItem.ToolResult, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (item.isError) scheme.errorContainer else scheme.surfaceContainerLow,
        ),
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(
                text = if (item.isError) "工具执行失败" else "工具结果",
                style = MaterialTheme.typography.labelLarge,
                color = if (item.isError) scheme.onErrorContainer else scheme.onSurface,
            )
            if (item.text.isNotBlank()) {
                Spacer(Modifier.size(6.dp))
                Text(
                    text = item.text,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (item.isError) scheme.onErrorContainer else scheme.onSurfaceVariant,
                )
            }
            if (item.truncated) {
                Spacer(Modifier.size(4.dp))
                Text(
                    text = "结果已截断",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (item.isError) scheme.onErrorContainer else scheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** A tool the desktop is waiting for the user to approve. */
/**
 * DSH user-questions prompt: computer-use consent, workspace/sandbox
 * permission questions and generic ask-user prompts. Approval intents get
 * clear 同意/拒绝 buttons; other questions render their offered options.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun QuestionCard(
    pending: PendingQuestion,
    answering: Boolean,
    onAnswer: (List<QuestionAnswerItem>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val approvalOnly = pending.questions.size == 1 && pending.questions.firstOrNull()?.intent?.kind == "approval"
    var selections by remember(pending.questionId) { mutableStateOf<Map<String, Set<String>>>(emptyMap()) }
    val allAnswered = pending.questions.isNotEmpty() && pending.questions.all { q -> !selections[q.id].isNullOrEmpty() }
    OutlinedCard(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.outlinedCardColors(containerColor = scheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            pending.questions.forEach { question ->
                val intent = question.intent
                if (approvalOnly && intent?.approve != null && intent.reject != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(
                            painter = painterResource(R.drawable.ic_desktop),
                            contentDescription = null,
                            tint = scheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Text("权限申请", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                    }
                    intent.subject?.name?.takeIf { it.isNotBlank() }?.let {
                        Text("对象：" + it, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
                    }
                    Text(
                        text = localizedText(intent.display?.question, question.question),
                        style = MaterialTheme.typography.bodyLarge,
                        color = scheme.onSurface,
                    )
                    val detail = localizedText(intent.display?.detail, question.detail.orEmpty())
                    if (detail.isNotBlank()) {
                        Text(detail, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Button(
                            onClick = { onAnswer(listOf(QuestionAnswerItem(id = question.id, selected = listOf(intent.approve)))) },
                            enabled = !answering,
                        ) { Text("同意") }
                        OutlinedButton(
                            onClick = { onAnswer(listOf(QuestionAnswerItem(id = question.id, selected = listOf(intent.reject)))) },
                            enabled = !answering,
                        ) { Text("拒绝") }
                    }
                    val remember = intent.remember
                    if (remember?.approve != null || remember?.reject != null) {
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("更多选择：", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                            remember?.approve?.let { label ->
                                TextButton(
                                    onClick = { onAnswer(listOf(QuestionAnswerItem(id = question.id, selected = listOf(label)))) },
                                    enabled = !answering,
                                ) { Text("始终允许") }
                            }
                            remember?.reject?.let { label ->
                                TextButton(
                                    onClick = { onAnswer(listOf(QuestionAnswerItem(id = question.id, selected = listOf(label)))) },
                                    enabled = !answering,
                                ) { Text("始终拒绝") }
                            }
                        }
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(
                            painter = painterResource(R.drawable.ic_account_box),
                            contentDescription = null,
                            tint = scheme.primary,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(question.header?.takeIf { it.isNotBlank() } ?: "需要你的回答", style = MaterialTheme.typography.titleMedium, color = scheme.onSurface)
                    }
                    Text(localizedText(intent?.display?.question, question.question), style = MaterialTheme.typography.bodyLarge, color = scheme.onSurface)
                    question.detail?.takeIf { it.isNotBlank() }?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        question.options.forEach { option ->
                            val selected = selections[question.id]?.contains(option.label) == true
                            FilterChip(
                                selected = selected,
                                enabled = !answering,
                                onClick = {
                                    val current = selections[question.id].orEmpty()
                                    val next = if (question.multiSelect) {
                                        if (selected) current - option.label else current + option.label
                                    } else setOf(option.label)
                                    selections = selections + (question.id to next)
                                },
                                label = { Text(option.label) },
                            )
                        }
                    }
                    question.options.forEach { option ->
                        option.description?.takeIf { it.isNotBlank() }?.let {
                            Text(option.label + "：" + it, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                        }
                    }
                }
            }
            if (!approvalOnly) {
                Button(
                    onClick = {
                        onAnswer(pending.questions.map { q ->
                            QuestionAnswerItem(id = q.id, selected = selections[q.id].orEmpty().toList())
                        })
                    },
                    enabled = allAnswered && !answering,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text(if (answering) "正在提交…" else "提交") }
            }
            if (answering) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text("正在提交审批…", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                }
            }
        }
    }
}

private fun localizedText(map: Map<String, String>?, fallback: String): String {
    if (map.isNullOrEmpty()) return fallback
    return map["zh"] ?: map["zh-CN"] ?: map["zh-Hans"] ?: map.entries.firstOrNull { it.key.startsWith("zh") }?.value
        ?: map["en"] ?: map.values.firstOrNull() ?: fallback
}

@Composable
private fun ApprovalCard(
    approval: ApprovalRequested,
    onAllow: () -> Unit,
    onReject: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    OutlinedCard(
        modifier = modifier
            .fillMaxWidth()
            .border(1.5.dp, scheme.primary, MaterialTheme.shapes.large),
        colors = CardDefaults.outlinedCardColors(containerColor = scheme.surfaceContainerLow),
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusChip("需要你批准", tone = ChipTone.Primary)
            }
            Spacer(Modifier.size(8.dp))
            Text(
                text = "工具：" + approval.toolName,
                style = MaterialTheme.typography.labelLarge,
                color = scheme.onSurface,
            )
            approval.reason?.takeIf { it.isNotBlank() }?.let {
                Spacer(Modifier.size(4.dp))
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.size(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onAllow) { Text("允许一次") }
                OutlinedButton(
                    onClick = onReject,
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = scheme.error),
                ) { Text("拒绝") }
            }
            Spacer(Modifier.size(6.dp))
            Text(
                text = "批准只对本次调用生效",
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
            )
        }
    }
}

/** The message composer. */
@Composable
private fun Composer(
    value: String,
    sending: Boolean,
    running: Boolean,
    onChange: (String) -> Unit,
    onSend: () -> Unit,
    onStop: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(color = scheme.surfaceContainerLow) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            OutlinedTextField(
                value = value,
                onValueChange = onChange,
                modifier = Modifier.weight(1f),
                placeholder = { Text("发送消息给电脑上的会话") },
                maxLines = 5,
                shape = MaterialTheme.shapes.extraLarge,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(
                    onSend = {
                        if (value.isNotBlank() && !sending) onSend()
                    },
                ),
            )
            Spacer(Modifier.width(10.dp))
            if (running) {
                // v2.4.1: stop the running turn from here, left of Send. It is
                // not rendered at all when no turn is in progress.
                FilledIconButton(
                    onClick = onStop,
                    modifier = Modifier.size(48.dp),
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = scheme.errorContainer,
                        contentColor = scheme.onErrorContainer,
                    ),
                ) {
                    Icon(painter = painterResource(R.drawable.ic_stop), contentDescription = "停止")
                }
                Spacer(Modifier.width(8.dp))
            }
            if (sending) {
                Box(
                    Modifier.size(48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                }
            } else {
                FilledIconButton(
                    onClick = onSend,
                    enabled = value.isNotBlank(),
                    modifier = Modifier.size(48.dp),
                ) {
                    Icon(painter = painterResource(R.drawable.ic_send), contentDescription = "发送")
                }
            }
        }
    }
}

/** A stable key per chat item so the list can animate items in place. */
private fun chatItemKey(item: ChatItem): String = when (item) {
    is ChatItem.User -> "user-" + item.messageId
    is ChatItem.Assistant -> "assistant-" + item.messageId
    is ChatItem.Draft -> "draft-" + item.attemptId
    is ChatItem.ToolCall -> "call-" + item.callId
    is ChatItem.ToolResult -> "result-" + item.callId
}

/**
 * v2.4.0: how much visible content an item has. Used only as a follow-tail
 * trigger so streaming text growth counts as "new content" even though the
 * item's LazyColumn key does not change.
 */
private fun ChatItem.contentLength(): Int = when (this) {
    is ChatItem.User -> text.length
    is ChatItem.Assistant -> text.length + (reasoning?.length ?: 0)
    is ChatItem.Draft -> text.length + reasoning.length
    is ChatItem.ToolCall -> arguments.length
    is ChatItem.ToolResult -> text.length
}

private fun ChatDisplayItem.tailStamp(): String = when (this) {
    is ChatDisplayItem.Single -> key + ":" + item.contentLength()
    is ChatDisplayItem.Details -> key + ":" + running + ":" +
        items.joinToString(",") { chatItemKey(it) + ":" + it.contentLength() }
}

/** PROTOCOL 10.10: the connection state indicator. */
@Composable
fun ConnectionIndicator(state: ConnectionState) {
    val scheme = MaterialTheme.colorScheme
    val (color, label) = when (state) {
        ConnectionState.LIVE -> scheme.primary to "已连接"
        ConnectionState.SYNCING -> scheme.secondary to "同步中"
        ConnectionState.REPLAYING -> scheme.secondary to "补放中"
        ConnectionState.RECONNECTING -> scheme.error to "重连中"
        ConnectionState.INTERRUPTED -> scheme.error to "连接中断"
        ConnectionState.AUTH_INVALID -> scheme.error to "需重新配对"
        ConnectionState.IDLE -> scheme.onSurfaceVariant to "未连接"
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (state == ConnectionState.LIVE || state == ConnectionState.SYNCING) {
            PulseDot(color = color)
        } else {
            Box(
                Modifier
                    .size(8.dp)
                    .background(color, RoundedCornerShape(4.dp)),
            )
        }
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = color)
    }
}

private sealed interface ChatDisplayItem {
    val key: String
    data class Single(val item: ChatItem) : ChatDisplayItem {
        override val key: String get() = chatItemKey(item)
    }
    data class Details(val id: String, val items: List<ChatItem>, val running: Boolean) : ChatDisplayItem {
        override val key: String get() = "details-" + id
    }
}

/**
 * "折叠非最终结果": keep the final assistant answer of each turn visible and
 * group reasoning, intermediate assistant messages, tool calls/results and
 * streaming drafts into an expandable "执行过程" block.
 */
private fun buildChatDisplayItems(items: List<ChatItem>, collapse: Boolean): List<ChatDisplayItem> {
    if (!collapse) return items.map { ChatDisplayItem.Single(it) }
    val lastAssistantByTurn = mutableMapOf<Long, Int>()
    items.forEachIndexed { index, item ->
        if (item is ChatItem.Assistant && item.text.isNotBlank()) lastAssistantByTurn[item.turn] = index
    }
    val finalAssistants = lastAssistantByTurn.values.toSet()
    val result = mutableListOf<ChatDisplayItem>()
    val pending = mutableListOf<ChatItem>()

    fun flush() {
        if (pending.isEmpty()) return
        val running = pending.any { it is ChatItem.Draft } || pending.any { call ->
            call is ChatItem.ToolCall && pending.none { done -> done is ChatItem.ToolResult && done.callId == call.callId }
        }
        result.add(ChatDisplayItem.Details(chatItemKey(pending.first()), pending.toList(), running))
        pending.clear()
    }

    items.forEachIndexed { index, item ->
        when {
            item is ChatItem.User -> {
                flush()
                result.add(ChatDisplayItem.Single(item))
            }
            item is ChatItem.Assistant && finalAssistants.contains(index) -> {
                flush()
                result.add(ChatDisplayItem.Single(item))
            }
            else -> pending.add(item)
        }
    }
    flush()
    return result
}

@Composable
private fun DetailGroup(group: ChatDisplayItem.Details, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    var expanded by remember(group.id) { mutableStateOf(false) }
    Column(modifier.fillMaxWidth()) {
        Surface(
            shape = RoundedCornerShape(12.dp),
            color = scheme.surfaceContainerLow,
            modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded },
        ) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (group.running) "正在执行…" else "执行过程",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (group.running) scheme.primary else scheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                Text(group.items.size.toString() + " 项", style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
                Spacer(Modifier.width(4.dp))
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_right),
                    contentDescription = if (expanded) "收起执行过程" else "展开执行过程",
                    tint = scheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp).rotate(if (expanded) 90f else 0f),
                )
            }
        }
        if (expanded) {
            Spacer(Modifier.size(8.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                group.items.forEach { item ->
                    when (item) {
                        is ChatItem.User -> UserBubble(item)
                        is ChatItem.Assistant -> AssistantBubble(item, showReasoning = true)
                        is ChatItem.Draft -> DraftBubble(item)
                        is ChatItem.ToolCall -> ToolCallCard(item)
                        is ChatItem.ToolResult -> ToolResultCard(item)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ModelSheet(
    state: ChatViewModel.UiState,
    onDismiss: () -> Unit,
    onReload: () -> Unit,
    onSelect: (String, String, String?) -> Unit,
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("模型与思考", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "选项来自电脑端 DSH，仅对当前会话生效；切换后下一条消息使用新模型。",
                        style = MaterialTheme.typography.bodySmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
                OutlinedButton(onClick = onReload, enabled = !state.optionsLoading) {
                    Text(if (state.optionsLoading) "读取中…" else "刷新")
                }
            }
            state.error?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.error)
            }
            val options: SessionOptions? = state.options
            if (state.optionsLoading && options == null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("正在读取 DSH 的模型目录…", style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (options != null) {
                val current = options.current
                if (current != null) {
                    Text(
                        "当前：" + current.model + (current.reasoningEffort?.let { " · 思考强度 " + it } ?: " · 默认思考强度"),
                        style = MaterialTheme.typography.labelLarge,
                        color = scheme.primary,
                    )
                }
                if (options.models.isEmpty()) {
                    Text("电脑端没有返回可用模型。", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                }
                options.models.forEach { model ->
                    val selected = current?.provider == model.provider && current.model == model.model
                    ModelRow(
                        option = model,
                        selected = selected,
                        enabled = !state.selectingModel,
                        onClick = {
                            val effort = if (selected) current?.reasoningEffort else model.defaultReasoningEffort
                            onSelect(model.provider, model.model, effort)
                        },
                    )
                }
                if (current != null) {
                    val currentModel = options.models.firstOrNull { it.provider == current.provider && it.model == current.model }
                    if (currentModel != null && currentModel.reasoningEfforts.isNotEmpty()) {
                        Spacer(Modifier.size(4.dp))
                        Text("思考强度", style = MaterialTheme.typography.titleSmall)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            FilterChip(
                                selected = current.reasoningEffort.isNullOrBlank(),
                                onClick = { onSelect(current.provider, current.model, null) },
                                enabled = !state.selectingModel,
                                label = { Text("默认") },
                            )
                            currentModel.reasoningEfforts.forEach { effort ->
                                FilterChip(
                                    selected = current.reasoningEffort == effort.id,
                                    onClick = { onSelect(current.provider, current.model, effort.id) },
                                    enabled = !state.selectingModel,
                                    label = { Text(effort.name.ifBlank { effort.id }) },
                                )
                            }
                        }
                    }
                }
                if (state.selectingModel) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                        Text("正在切换模型…", style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelRow(
    option: ModelOption,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    OutlinedCard(
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick),
        colors = CardDefaults.outlinedCardColors(
            containerColor = if (selected) scheme.primaryContainer.copy(alpha = 0.4f) else scheme.surface,
        ),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(option.name.ifBlank { option.model }, style = MaterialTheme.typography.titleSmall)
                Text(
                    option.provider + " / " + option.model,
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                )
                option.description?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                }
                if (option.reasoningEfforts.isNotEmpty()) {
                    Text(
                        "可选思考强度：" + option.reasoningEfforts.joinToString(" / ") { it.name.ifBlank { it.id } },
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                    )
                }
            }
            if (selected) {
                Text("已选", style = MaterialTheme.typography.labelMedium, color = scheme.primary)
            }
        }
    }
}
