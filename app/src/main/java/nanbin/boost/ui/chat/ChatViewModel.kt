package nanbin.boost.ui.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nanbin.boost.BoostApp
import nanbin.boost.data.AppContainer
import nanbin.boost.net.BoostClient
import nanbin.boost.net.BoostHttp
import nanbin.boost.net.Retry
import nanbin.boost.net.SseFrame
import nanbin.boost.net.SseParser
import nanbin.boost.protocol.ApprovalRequested
import nanbin.boost.protocol.ApprovalOutcomeRecord
import nanbin.boost.protocol.BoostException
import nanbin.boost.protocol.DurableEvent
import nanbin.boost.protocol.ErrorCodes
import nanbin.boost.protocol.SessionRuntimeView
import nanbin.boost.protocol.SessionOptions
import nanbin.boost.protocol.ModelSelection
import nanbin.boost.protocol.QueueItem
import nanbin.boost.protocol.PendingQuestion
import nanbin.boost.protocol.QuestionAnswerItem
import nanbin.boost.protocol.BoostJson
import nanbin.boost.protocol.TokenFormat
import nanbin.boost.protocol.bool
import nanbin.boost.protocol.long
import nanbin.boost.protocol.string
import nanbin.boost.security.HubRecord
import okhttp3.Call
import java.io.IOException
import java.util.UUID
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement

/** One visible element of the conversation. */
sealed interface ChatItem {
    data class User(
        val messageId: String,
        val text: String,
        val clientMessageId: String?,
        val ts: Long,
        val pending: Boolean,
    ) : ChatItem

    data class Assistant(
        val messageId: String,
        val turn: Long,
        val step: Long,
        val text: String,
        val reasoning: String?,
        val ts: Long,
        val interrupted: Boolean,
    ) : ChatItem

    /** PROTOCOL 10.5: a live draft that has no durable message yet. */
    data class Draft(
        val turn: Long,
        val step: Long,
        val attemptId: String,
        val text: String,
        val reasoning: String,
        val interrupted: Boolean,
    ) : ChatItem

    data class ToolCall(
        val callId: String,
        val name: String,
        val arguments: String,
        val truncated: Boolean,
    ) : ChatItem

    data class ToolResult(
        val callId: String,
        val isError: Boolean,
        val text: String,
        val truncated: Boolean,
    ) : ChatItem
}

enum class ConnectionState { IDLE, SYNCING, REPLAYING, LIVE, RECONNECTING, INTERRUPTED, AUTH_INVALID }

/**
 * v2.4.1: running flag after a durable event. Only the two turn boundaries
 * change it; other durable events keep the current state.
 */
internal fun runningAfterDurableEvent(current: Boolean, type: String): Boolean = when (type) {
    "turn.started" -> true
    "turn.ended" -> false
    else -> current
}

/**
 * PROTOCOL 10: the event stream of one session.
 *
 * The durable events are the authority, the streaming deltas are a display
 * layer that may be dropped. A gap in the sequence, a resync frame or a
 * changed epoch rebuilds the visible window from the session history.
 */
class ChatViewModel(
    private val container: AppContainer,
    private val hubId: String,
    private val sessionId: String,
) : ViewModel() {

    data class UiState(
        val sessionId: String,
        val title: String = "",
        val items: List<ChatItem> = emptyList(),
        val runtime: SessionRuntimeView = SessionRuntimeView(),
        val approvals: List<ApprovalRequested> = emptyList(),
        val outcomes: List<ApprovalOutcomeRecord> = emptyList(),
        val connection: ConnectionState = ConnectionState.IDLE,
        val banner: String? = null,
        val input: String = "",
        val sending: Boolean = false,
        val error: String? = null,
        val serverOffsetMs: Long = 0,
        val collapseDetails: Boolean = true,
        val options: SessionOptions? = null,
        val optionsLoading: Boolean = false,
        val selectingModel: Boolean = false,
        val hasMoreOlder: Boolean = false,
        val loadingOlder: Boolean = false,
        val queueUpdatingId: String? = null,
        val questionAnsweringId: String? = null,
    )

    private val _state = MutableStateFlow(UiState(sessionId = sessionId))
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var record: HubRecord? = container.secureStore.hub(hubId)
    private var client: BoostClient? = record?.let { container.clientFor(it) }
    private var http: BoostHttp? = record?.let { container.httpFor(it) }

    private var epoch: String = ""
    private var lastSeq: Long = 0
    private var oldestSeq: Long = 0
    private var cursor: String? = null
    private var streamJob: Job? = null
    private var activeCall: Call? = null
    private var resyncCount = 0
    private var resyncing = false

    init {
        viewModelScope.launch {
            container.settingsStore.collapseDetailsFlow.collect { value ->
                _state.update { it.copy(collapseDetails = value) }
            }
        }
        open()
    }

    /** Load DSH's model and reasoning-effort catalog for this session. */
    fun loadModelOptions() {
        val api = client ?: return
        viewModelScope.launch {
            _state.update { it.copy(optionsLoading = true, error = null) }
            try {
                val options = api.sessionOptions(sessionId)
                _state.update { it.copy(options = options, optionsLoading = false) }
            } catch (e: BoostException) {
                if (e.authInvalid) onAuthInvalid() else _state.update { it.copy(optionsLoading = false, error = "读取模型列表失败：" + e.message) }
            } catch (e: Exception) {
                _state.update { it.copy(optionsLoading = false, error = "读取模型列表失败：网络不可用") }
            }
        }
    }

    fun selectModel(provider: String, model: String, reasoningEffort: String?) {
        val api = client ?: return
        if (_state.value.selectingModel) return
        viewModelScope.launch {
            _state.update { it.copy(selectingModel = true, error = null) }
            try {
                val result = api.selectModel(sessionId, provider, model, reasoningEffort)
                val selected = result.selected
                _state.update {
                    val updated = it.options?.copy(current = selected)
                    it.copy(
                        selectingModel = false,
                        options = updated,
                        banner = "已切换模型：" + selected.model + (selected.reasoningEffort?.let { effort -> " · 思考强度 " + effort } ?: ""),
                    )
                }
            } catch (e: BoostException) {
                if (e.authInvalid) onAuthInvalid() else _state.update { it.copy(selectingModel = false, error = "切换模型失败：" + e.message) }
            } catch (e: Exception) {
                _state.update { it.copy(selectingModel = false, error = "切换模型失败：网络不可用") }
            }
        }
    }

    fun open() {
        viewModelScope.launch {
            _state.update { it.copy(connection = ConnectionState.SYNCING, error = null) }
            val api = client
            if (api == null) {
                _state.update { it.copy(connection = ConnectionState.AUTH_INVALID, error = "配对已失效，请重新扫码") }
                return@launch
            }
            var attempt = 0
            while (isActive) {
                try {
                    val history = api.sessionHistory(sessionId, HISTORY_PAGE_SIZE, null, null, null)
                    epoch = history.epoch
                    lastSeq = history.headSeq
                    oldestSeq = history.events.firstOrNull()?.seq ?: 0
                    cursor = history.headCursor
                    val items = buildItems(history.events)
                    applyRuntime(history.state)
                    _state.update { it.copy(items = items, banner = null, hasMoreOlder = history.hasMoreOlder) }
                    container.eventsStore.commit(hubId, sessionId, epoch, lastSeq, history.headCursor, history.events)
                    startStream()
                    return@launch
                } catch (e: BoostException) {
                    if (e.authInvalid) {
                        onAuthInvalid()
                        return@launch
                    }
                    if (attempt >= MAX_HISTORY_ATTEMPTS) {
                        handleFailure(e)
                        return@launch
                    }
                } catch (e: IOException) {
                    if (attempt >= MAX_HISTORY_ATTEMPTS) {
                        _state.update {
                            it.copy(connection = ConnectionState.RECONNECTING, banner = "网络不可用，正在重试")
                        }
                        startStream()
                        return@launch
                    }
                }
                attempt++
                delay(Retry.delayMs(attempt))
            }
        }
    }

    /** PROTOCOL 10.8: subscribe with the stored cursor and keep it moving. */
    private fun startStream() {
        streamJob?.cancel()
        streamJob = viewModelScope.launch {
            var attempt = 0
            while (isActive) {
                val api = http
                val hub = record
                if (api == null || hub == null) {
                    _state.update { it.copy(connection = ConnectionState.AUTH_INVALID) }
                    return@launch
                }
                try {
                    val request = api.sseRequest(sessionId, cursor, hub.token)
                    val call = api.streamHttp().newCall(request)
                    activeCall = call
                    // NetworkOnMainThreadException would crash the app the moment
                    // a chat opens; the blocking SSE connect must run on IO.
                    val response = withContext(Dispatchers.IO) { call.execute() }
                    when {
                        response.code == 401 -> {
                            response.close()
                            onAuthInvalid()
                            return@launch
                        }
                        response.code == 404 -> {
                            response.close()
                            _state.update { it.copy(error = "会话不存在", connection = ConnectionState.IDLE) }
                            return@launch
                        }
                        response.code == 429 || response.code >= 500 -> {
                            response.close()
                            val wait = Retry.retryAfterMs(response.header("Retry-After")) ?: Retry.delayMs(attempt++)
                            _state.update { it.copy(connection = ConnectionState.RECONNECTING) }
                            delay(wait)
                            continue
                        }
                    }
                    _state.update {
                        it.copy(
                            connection = if (cursor == null) ConnectionState.SYNCING else ConnectionState.REPLAYING,
                        )
                    }
                    val body = response.body
                    if (body == null) {
                        response.close()
                        delay(Retry.delayMs(attempt++))
                        continue
                    }
                    withContext(Dispatchers.IO) {
                        SseParser.parse(body.source()) { frame -> handleFrame(frame) }
                    }
                    response.close()
                    attempt = 0
                } catch (e: IOException) {
                    // A broken stream is retried with the same cursor.
                } catch (e: BoostException) {
                    handleFailure(e)
                    return@launch
                }
                val wait = Retry.delayMs(attempt++)
                _state.update { it.copy(connection = ConnectionState.RECONNECTING, banner = "连接中断，正在重连") }
                delay(wait)
            }
        }
    }

    private fun handleFrame(frame: SseFrame) {
        when (frame) {
            is SseFrame.Ready -> {
                if (frame.epoch.isNotBlank() && epoch.isNotBlank() && frame.epoch != epoch) {
                    viewModelScope.launch { resync("epoch_mismatch") }
                    return
                }
                if (frame.epoch.isNotBlank()) epoch = frame.epoch
                applyRuntime(frame.state)
                _state.update { it.copy(connection = ConnectionState.LIVE, banner = null) }
                resyncCount = 0
            }
            is SseFrame.Durable -> applyDurable(frame)
            is SseFrame.Ephemeral -> applyEphemeral(frame)
            is SseFrame.ResyncRequired -> viewModelScope.launch { resync(frame.reason) }
            is SseFrame.ServerDraining -> _state.update {
                it.copy(
                    connection = ConnectionState.RECONNECTING,
                    banner = "电脑端正在重启，稍后自动重连",
                )
            }
            is SseFrame.Revoked -> onAuthInvalid()
        }
    }

    /** PROTOCOL 10.4 and 10.8: durable events are ordered and gap checked. */
    private fun applyDurable(frame: SseFrame.Durable) {
        val frameSeq = frame.id.substringAfter(':', "").toLongOrNull() ?: frame.event.seq
        if (frameSeq > 0 && frameSeq != lastSeq + 1) {
            viewModelScope.launch { resync("seq_gap") }
            return
        }
        val items = _state.value.items.toMutableList()
        applyEvent(items, frame.event)
        lastSeq = if (frameSeq > 0) frameSeq else lastSeq
        cursor = frame.id
        // v2.4.0: the live running flag (used to show/hide the stop button) is
        // derived from durable turn boundaries; ready/history snapshots cover
        // the state before the first frame arrives on this connection.
        val boundary = frame.event.type == "turn.started" || frame.event.type == "turn.ended"
        val running = runningAfterDurableEvent(_state.value.runtime.running, frame.event.type)
        _state.update { state ->
            state.copy(
                items = items,
                runtime = if (boundary) state.runtime.copy(running = running) else state.runtime,
            )
        }
        container.eventsStore.commit(hubId, sessionId, epoch, lastSeq, frame.id, listOf(frame.event))
    }

    private fun applyEphemeral(frame: SseFrame.Ephemeral) {
        val payload = frame.payload
        when (frame.type) {
            "assistant.delta" -> {
                val turn = payload.long("turn") ?: return
                val step = payload.long("step") ?: return
                val attemptId = payload.string("attemptId") ?: ""
                val channel = payload.string("channel") ?: "text"
                val delta = payload.string("delta") ?: return
                val items = _state.value.items.toMutableList()
                val index = items.indexOfFirst {
                    it is ChatItem.Draft && it.turn == turn && it.step == step && it.attemptId == attemptId
                }
                if (index >= 0) {
                    val draft = items[index] as ChatItem.Draft
                    items[index] = if (channel == "reasoning") {
                        draft.copy(reasoning = draft.reasoning + delta)
                    } else {
                        draft.copy(text = draft.text + delta)
                    }
                } else {
                    items.add(
                        ChatItem.Draft(
                            turn = turn,
                            step = step,
                            attemptId = attemptId,
                            text = if (channel == "reasoning") "" else delta,
                            reasoning = if (channel == "reasoning") delta else "",
                            interrupted = false,
                        ),
                    )
                }
                _state.update { it.copy(items = items) }
            }
            "question.requested" -> {
                val question = decodePendingQuestion(payload) ?: return
                _state.update { state ->
                    if (state.runtime.pendingQuestions.any { it.questionId == question.questionId }) state
                    else state.copy(runtime = state.runtime.copy(pendingQuestions = state.runtime.pendingQuestions + question))
                }
            }
            "question.resolved" -> {
                val questionId = payload.string("questionId") ?: return
                removeQuestion(questionId)
                _state.update { it.copy(questionAnsweringId = if (it.questionAnsweringId == questionId) null else it.questionAnsweringId) }
            }
            "queue.updated" -> {
                applyQueue(decodeQueue(payload["queue"]))
            }
            "approval.requested" -> {
                val approval = decodeApproval(payload) ?: return
                _state.update { state ->
                    if (state.approvals.any { it.approvalId == approval.approvalId }) state
                    else state.copy(approvals = state.approvals + approval)
                }
            }
            "approval.resolved" -> {
                val approvalId = payload.string("approvalId") ?: return
                val outcome = payload.string("outcome") ?: ""
                val resolvedBy = payload.string("resolvedBy") ?: ""
                val resolvedAt = payload.long("resolvedAt") ?: 0
                _state.update { state ->
                    state.copy(
                        approvals = state.approvals.filterNot { it.approvalId == approvalId },
                        outcomes = state.outcomes + ApprovalOutcomeRecord(
                            approvalId = approvalId,
                            sessionId = sessionId,
                            outcome = outcome,
                            resolvedBy = resolvedBy,
                            resolvedAt = resolvedAt,
                        ),
                    )
                }
            }
        }
    }

    /** PROTOCOL 11.4: the snapshot replaces the local pending list. */
    private fun applyRuntime(view: SessionRuntimeView) {
        val byId = view.recentApprovalOutcomes.associateBy { it.approvalId }
        val current = _state.value.approvals
        val pendingIds = view.pendingApprovals.map { it.approvalId }.toSet()
        val resolved = current.filterNot { pendingIds.contains(it.approvalId) }
            .mapNotNull { approval ->
                byId[approval.approvalId]?.let { outcome ->
                    ApprovalOutcomeRecord(
                        approvalId = approval.approvalId,
                        sessionId = sessionId,
                        outcome = outcome.outcome,
                        resolvedBy = outcome.resolvedBy,
                        resolvedAt = outcome.resolvedAt,
                    )
                }
            }
        _state.update { state ->
            state.copy(
                runtime = view,
                approvals = view.pendingApprovals,
                outcomes = (state.outcomes + resolved).distinctBy { it.approvalId },
            )
        }
    }

    private fun decodeQueue(value: Any?): List<QueueItem> {
        val array = value as? JsonArray ?: return emptyList()
        return array.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val itemId = obj.string("itemId").orEmpty()
            if (itemId.isBlank()) return@mapNotNull null
            QueueItem(
                itemId = itemId,
                placement = obj.string("placement") ?: "queued",
                clientMessageId = obj.string("clientMessageId"),
                text = obj.string("text").orEmpty(),
            )
        }
    }

    private fun applyQueue(queue: List<QueueItem>) {
        _state.update { state -> state.copy(runtime = state.runtime.copy(queue = queue)) }
    }

    private suspend fun refreshQueue(api: BoostClient) {
        try {
            applyQueue(api.sessionQueue(sessionId).queue)
        } catch (_: Exception) {
            // The next SSE queue.updated or session sync will reconcile.
        }
    }

    /** Queue action: "steer" sends now, "remove" withdraws the pending prompt. */
    fun updateQueue(itemId: String, action: String) {
        val api = client ?: return
        if (_state.value.queueUpdatingId != null) return
        _state.update { it.copy(queueUpdatingId = itemId, error = null) }
        viewModelScope.launch {
            try {
                val result = api.updateQueue(sessionId, itemId, action)
                val queue = result.queue ?: api.sessionQueue(sessionId).queue
                applyQueue(queue)
                _state.update { it.copy(queueUpdatingId = null) }
            } catch (e: BoostException) {
                if (e.authInvalid) onAuthInvalid() else _state.update {
                    it.copy(queueUpdatingId = null, error = "队列操作失败：" + e.message)
                }
                // Item may have already been consumed; fetch authoritative state.
                refreshQueue(api)
            } catch (e: Exception) {
                _state.update { it.copy(queueUpdatingId = null, error = "队列操作失败：网络不可用") }
            }
        }
    }

    private fun decodePendingQuestion(payload: JsonObject): PendingQuestion? {
        return try {
            BoostJson.instance.decodeFromJsonElement(PendingQuestion.serializer(), payload)
        } catch (_: Exception) {
            null
        }
    }

    private fun removeQuestion(questionId: String) {
        _state.update { state ->
            state.copy(runtime = state.runtime.copy(
                pendingQuestions = state.runtime.pendingQuestions.filterNot { it.questionId == questionId },
            ))
        }
    }

    /**
     * Answer a DSH user-question (computer-use consent, plan review, ask-user).
     * Answers carry the exact option labels DSH offered; approval cards send
     * the approve/reject labels from the question intent.
     */
    fun answerQuestion(questionId: String, answers: List<QuestionAnswerItem>) {
        val api = client ?: return
        if (_state.value.questionAnsweringId != null) return
        _state.update { it.copy(questionAnsweringId = questionId, error = null) }
        viewModelScope.launch {
            try {
                api.answerQuestion(sessionId, questionId, answers)
                removeQuestion(questionId)
                _state.update { it.copy(questionAnsweringId = null) }
            } catch (e: BoostException) {
                if (e.authInvalid) {
                    onAuthInvalid()
                } else {
                    if (e.code == "question/not_found" || e.code == "question/already_resolved") removeQuestion(questionId)
                    _state.update { it.copy(questionAnsweringId = null, error = "审批提交失败：" + e.message) }
                }
            } catch (e: Exception) {
                _state.update { it.copy(questionAnsweringId = null, error = "审批提交失败：网络不可用") }
            }
        }
    }

    private fun applyEvent(items: MutableList<ChatItem>, event: DurableEvent) {
        val data = event.data
        when (event.type) {
            "message.user" -> {
                val messageId = data.string("messageId").orEmpty()
                val clientMessageId = data.string("clientMessageId")
                val text = textOf(data["content"])
                val index = items.indexOfFirst {
                    it is ChatItem.User && it.pending && clientMessageId != null && it.clientMessageId == clientMessageId
                }
                val item = ChatItem.User(messageId, text, clientMessageId, event.ts, pending = false)
                if (index >= 0) items[index] = item else items.add(item)
            }
            "assistant.message" -> {
                val turn = data.long("turn") ?: 0
                val step = data.long("step") ?: 0
                val messageId = data.string("messageId").orEmpty()
                val parts = data["content"] as? JsonArray
                var text = ""
                var reasoning: String? = null
                parts?.forEach { element ->
                    val part = element as? JsonObject ?: return@forEach
                    when (part.string("type")) {
                        "text" -> text += part.string("text").orEmpty()
                        "reasoning" -> reasoning = (reasoning ?: "") + part.string("text").orEmpty()
                    }
                }
                val index = items.indexOfFirst { it is ChatItem.Draft && it.turn == turn && it.step == step }
                val assistant = ChatItem.Assistant(
                    messageId = messageId,
                    turn = turn,
                    step = step,
                    text = text,
                    reasoning = reasoning?.takeIf { it.isNotBlank() },
                    ts = event.ts,
                    interrupted = false,
                )
                if (index >= 0) items[index] = assistant else items.add(assistant)
            }
            "assistant.attempt_abandoned" -> {
                val turn = data.long("turn") ?: return
                val step = data.long("step") ?: return
                items.removeAll { it is ChatItem.Draft && it.turn == turn && it.step == step }
            }
            "tool.call" -> items.add(
                ChatItem.ToolCall(
                    callId = data.string("callId").orEmpty(),
                    name = data.string("name").orEmpty(),
                    arguments = data.string("arguments").orEmpty(),
                    truncated = data.bool("argumentsTruncated") ?: false,
                ),
            )
            "tool.result" -> items.add(
                ChatItem.ToolResult(
                    callId = data.string("callId").orEmpty(),
                    isError = data.bool("isError") ?: false,
                    text = textOf(data["content"]),
                    truncated = data.bool("truncated") ?: false,
                ),
            )
        }
    }

    /** PROTOCOL 10.9: rebuild the visible window from the session history. */
    private suspend fun resync(reason: String) {
        if (resyncing) return
        resyncing = true
        try {
            resyncCount++
            val api = client ?: return
            _state.update { state ->
                state.copy(
                    connection = ConnectionState.INTERRUPTED,
                    banner = "连接中断，正在从会话历史确认结果…",
                    items = state.items.map { item ->
                        if (item is ChatItem.Draft) item.copy(interrupted = true) else item
                    },
                )
            }
            val history = api.sessionHistory(sessionId, HISTORY_PAGE_SIZE, null, null, null)
            epoch = history.epoch
            lastSeq = history.headSeq
            oldestSeq = history.events.firstOrNull()?.seq ?: 0
            cursor = history.headCursor
            val rebuilt = buildItems(history.events)
            applyRuntime(history.state)
            container.eventsStore.replaceWindow(hubId, sessionId, epoch, lastSeq, history.headCursor, history.events)
            _state.update { it.copy(items = rebuilt, banner = null, hasMoreOlder = history.hasMoreOlder) }
            if (resyncCount > MAX_RESYNC) {
                _state.update { it.copy(banner = "同步失败，请手动刷新会话", connection = ConnectionState.INTERRUPTED) }
                return
            }
            activeCall?.cancel()
        } catch (e: Exception) {
            _state.update { it.copy(banner = "同步失败，正在重试") }
        } finally {
            resyncing = false
        }
    }

    private fun buildItems(events: List<DurableEvent>): List<ChatItem> {
        val items = ArrayList<ChatItem>()
        for (event in events) applyEvent(items, event)
        return items
    }

    /** Load the previous durable history page (before the oldest loaded seq). */
    fun loadOlder() {
        val api = client ?: return
        val current = _state.value
        if (current.loadingOlder || !current.hasMoreOlder || oldestSeq <= 1) return
        _state.update { it.copy(loadingOlder = true) }
        viewModelScope.launch {
            try {
                val before = oldestSeq
                val page = api.sessionHistory(sessionId, HISTORY_PAGE_SIZE, before, null, null)
                if (epoch.isNotBlank() && page.epoch.isNotBlank() && page.epoch != epoch) {
                    _state.update { it.copy(loadingOlder = false) }
                    resync("epoch_mismatch")
                    return@launch
                }
                val older = buildItems(page.events)
                if (page.events.isNotEmpty()) oldestSeq = page.events.first().seq
                _state.update {
                    it.copy(
                        items = older + it.items,
                        hasMoreOlder = page.hasMoreOlder,
                        loadingOlder = false,
                    )
                }
            } catch (e: BoostException) {
                if (e.authInvalid) onAuthInvalid() else _state.update {
                    it.copy(loadingOlder = false, banner = "加载更早消息失败：" + e.message)
                }
            } catch (e: Exception) {
                _state.update { it.copy(loadingOlder = false, banner = "加载更早消息失败：网络不可用") }
            }
        }
    }

    private fun textOf(content: Any?): String {
        val array = content as? JsonArray ?: return ""
        val out = StringBuilder()
        array.forEach { element ->
            val part = element as? JsonObject ?: return@forEach
            when (part.string("type")) {
                "text" -> out.append(part.string("text").orEmpty())
                "attachment" -> out.append("[")
                    .append(part.string("kind") ?: "file")
                    .append("] ")
                    .append(part.string("name").orEmpty())
            }
        }
        return out.toString()
    }

    private fun decodeApproval(payload: JsonObject): ApprovalRequested? {
        val approvalId = payload.string("approvalId") ?: return null
        val display = payload["displayReason"] as? JsonObject
        return ApprovalRequested(
            approvalId = approvalId,
            sessionId = payload.string("sessionId") ?: sessionId,
            toolName = payload.string("toolName").orEmpty(),
            callId = payload.string("callId"),
            reason = payload.string("reason"),
            displayReason = display?.entries?.associate { it.key to (it.value as? JsonPrimitive)?.content.orEmpty() },
            requestedAt = payload.long("requestedAt") ?: 0,
            expiresAt = payload.long("expiresAt") ?: 0,
        )
    }

    fun send(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty() || _state.value.sending) return
        val api = client ?: return
        val clientMessageId = UUID.randomUUID().toString()
        val items = _state.value.items.toMutableList()
        items.add(
            ChatItem.User(
                messageId = clientMessageId,
                text = trimmed,
                clientMessageId = clientMessageId,
                ts = System.currentTimeMillis(),
                pending = true,
            ),
        )
        _state.update { it.copy(items = items, input = "", sending = true) }
        viewModelScope.launch {
            try {
                api.sendMessage(sessionId, clientMessageId, trimmed, "queue")
                _state.update { it.copy(sending = false) }
                refreshQueue(api)
            } catch (e: BoostException) {
                _state.update { it.copy(sending = false, error = e.message) }
            }
        }
    }

    fun cancelTurn() {
        val api = client ?: return
        viewModelScope.launch {
            try {
                api.cancel(sessionId)
            } catch (e: BoostException) {
                _state.update { it.copy(error = e.message) }
            }
        }
    }

    /** PROTOCOL 8.6 and 11.3: the decision is only allow or reject, once. */
    fun decide(approvalId: String, allow: Boolean) {
        val api = client ?: return
        viewModelScope.launch {
            try {
                val result = api.approveToolCall(sessionId, approvalId, if (allow) "allow" else "reject")
                _state.update { state ->
                    state.copy(
                        approvals = state.approvals.filterNot { it.approvalId == approvalId },
                        outcomes = state.outcomes + ApprovalOutcomeRecord(
                            approvalId = approvalId,
                            sessionId = sessionId,
                            outcome = result.outcome,
                            resolvedBy = "device",
                            resolvedAt = System.currentTimeMillis(),
                        ),
                    )
                }
            } catch (e: BoostException) {
                _state.update { it.copy(error = describe(e)) }
            }
        }
    }

    private fun onAuthInvalid() {
        record?.let { container.secureStore.removeHub(it.hubId) }
        _state.update {
            it.copy(
                connection = ConnectionState.AUTH_INVALID,
                banner = "配对已失效，请重新扫码",
                error = "配对已失效，请重新扫码",
            )
        }
    }

    private fun handleFailure(e: BoostException) {
        if (e.authInvalid) {
            onAuthInvalid()
            return
        }
        _state.update { it.copy(error = describe(e)) }
    }

    private fun describe(e: BoostException): String = when (e.code) {
        ErrorCodes.SESSION_NOT_FOUND -> "会话不存在"
        ErrorCodes.SESSION_BUSY -> "电脑正忙，请稍后重试"
        ErrorCodes.APPROVAL_NOT_OWNED -> "该审批不归这台设备"
        ErrorCodes.APPROVAL_ALREADY_RESOLVED -> "该审批已结束"
        ErrorCodes.APPROVAL_NOT_FOUND -> "审批已失效"
        ErrorCodes.AUTH_INVALID_TOKEN -> "配对已失效，请重新扫码"
        else -> e.message
    }

    fun setInput(value: String) {
        _state.update { it.copy(input = value) }
    }

    override fun onCleared() {
        super.onCleared()
        activeCall?.cancel()
        streamJob?.cancel()
    }

    companion object {
        private const val MAX_RESYNC = 3
        private const val MAX_HISTORY_ATTEMPTS = 3
        private const val HISTORY_PAGE_SIZE = 200

        fun factory(hubId: String, sessionId: String): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as BoostApp
                ChatViewModel(app.container, hubId, sessionId)
            }
        }
    }
}
