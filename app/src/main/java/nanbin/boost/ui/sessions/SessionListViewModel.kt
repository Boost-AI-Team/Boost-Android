package nanbin.boost.ui.sessions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import nanbin.boost.BoostApp
import nanbin.boost.data.AppContainer
import nanbin.boost.protocol.BoostException
import nanbin.boost.protocol.SessionSummary
import nanbin.boost.protocol.SessionWorkspaceOption
import nanbin.boost.protocol.WorkspaceRoot
import java.util.UUID

/** The session list of one computer. */
class SessionListViewModel(
    private val container: AppContainer,
    private val hubId: String,
) : ViewModel() {

    data class UiState(
        val hubName: String = "",
        val sessions: List<SessionSummary> = emptyList(),
        val roots: List<WorkspaceRoot> = emptyList(),
        val projects: List<SessionWorkspaceOption> = emptyList(),
        val loading: Boolean = false,
        val loadingProjects: Boolean = false,
        val creating: Boolean = false,
        val error: String? = null,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    fun refresh() {
        val record = container.secureStore.hub(hubId) ?: return
        _state.update { it.copy(loading = true, error = null, hubName = record.hubName) }
        viewModelScope.launch {
            try {
                val client = container.clientFor(record)
                val sessions = client.sessionList(null, 50)
                val health = client.health()
                health.hub.avatar?.dataUrl?.let { container.secureStore.updateHubAvatar(hubId, it) }
                val projects = runCatching { client.sessionWorkspaces().items }
                    .getOrElse { _state.value.projects }
                _state.update {
                    it.copy(
                        sessions = sessions.items,
                        roots = health.workspaceRoots,
                        projects = projects,
                        loading = false,
                    )
                }
            } catch (e: BoostException) {
                _state.update { it.copy(loading = false, error = e.message) }
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, error = "无法连接电脑：" + (e.message ?: "网络错误")) }
            }
        }
    }

    fun loadProjects() {
        if (_state.value.loadingProjects) return
        val record = container.secureStore.hub(hubId) ?: return
        _state.update { it.copy(loadingProjects = true, error = null) }
        viewModelScope.launch {
            try {
                val projects = container.clientFor(record).sessionWorkspaces().items
                _state.update { it.copy(projects = projects, loadingProjects = false) }
            } catch (e: BoostException) {
                _state.update { it.copy(loadingProjects = false, error = e.message) }
            } catch (e: Exception) {
                _state.update { it.copy(loadingProjects = false, error = "读取工作区失败：" + (e.message ?: "网络错误")) }
            }
        }
    }

    /** PROTOCOL 8.3: the idempotency key keeps a retry from creating two sessions. */
    fun createSession(
        rootId: String?,
        workspaceId: String?,
        onCreated: (String) -> Unit = {},
    ) {
        if (rootId == null && workspaceId == null) {
            _state.update { it.copy(error = "请先选择工作区") }
            return
        }
        if (_state.value.creating) return
        val record = container.secureStore.hub(hubId) ?: return
        _state.update { it.copy(creating = true, error = null) }
        viewModelScope.launch {
            try {
                val client = container.clientFor(record)
                val created = client.sessionCreate(UUID.randomUUID().toString(), rootId, null, workspaceId)
                _state.update { it.copy(creating = false) }
                if (created.sessionId.isNotBlank()) onCreated(created.sessionId)
                refresh()
            } catch (e: BoostException) {
                _state.update { it.copy(creating = false, error = e.message) }
            } catch (e: Exception) {
                _state.update { it.copy(creating = false, error = "新建会话失败：" + (e.message ?: "网络错误")) }
            }
        }
    }

    companion object {
        fun factory(hubId: String): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as BoostApp
                SessionListViewModel(app.container, hubId)
            }
        }
    }
}
