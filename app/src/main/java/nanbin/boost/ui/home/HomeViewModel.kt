package nanbin.boost.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import nanbin.boost.BoostApp
import nanbin.boost.data.AppContainer
import nanbin.boost.protocol.BoostException
import nanbin.boost.security.HubRecord

/** Home only manages the list of paired computers; adding devices lives under the + button. */
class HomeViewModel(private val container: AppContainer) : ViewModel() {

    data class UiState(
        val hubs: List<HubRecord> = emptyList(),
        /** v2.4.0: hubId → reachable right now (last health probe). Absent = not connected yet. */
        val connected: Map<String, Boolean> = emptyMap(),
        val refreshing: Boolean = false,
        val error: String? = null,
        val notice: String? = null,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        refreshHubs()
        // v1.2: the other side (DSH) can revoke this pairing at any time. While
        // the app is open, probe paired hubs: drop revoked records and keep the
        // connected / disconnected badge (v2.4.0) up to date.
        viewModelScope.launch {
            while (isActive) {
                val probe = probeHubs()
                _state.update { s ->
                    s.copy(
                        hubs = container.secureStore.hubs(),
                        connected = probe.connected,
                        notice = if (probe.revoked > 0) "检测到电脑端已解除配对，本地记录已同步清除" else s.notice,
                    )
                }
                delay(4_000)
            }
        }
    }

    fun refreshHubs() {
        _state.update { it.copy(hubs = container.secureStore.hubs()) }
    }

    /** Top-right refresh: reload local records and re-check every paired hub. */
    fun refresh() {
        if (_state.value.refreshing) return
        _state.update { it.copy(refreshing = true, error = null, notice = null, hubs = container.secureStore.hubs()) }
        viewModelScope.launch {
            val probe = probeHubs()
            _state.update {
                val hubs = container.secureStore.hubs()
                val online = hubs.count { hub -> probe.connected[hub.hubId] == true }
                it.copy(
                    refreshing = false,
                    hubs = hubs,
                    connected = probe.connected,
                    notice = when {
                        probe.revoked > 0 -> "已刷新：发现 ${probe.revoked} 台电脑已解除配对并同步移除"
                        hubs.isEmpty() -> "已刷新：还没有配对的电脑"
                        online == hubs.size -> "已刷新：${hubs.size} 台电脑已连接"
                        online == 0 -> "已刷新：${hubs.size} 台电脑未连接"
                        else -> "已刷新：$online/${hubs.size} 台电脑已连接"
                    },
                )
            }
        }
    }

    fun removeHub(hubId: String) {
        container.secureStore.removeHub(hubId)
        container.eventsStore.clearHub(hubId)
        _state.update { it.copy(hubs = container.secureStore.hubs()) }
    }

    /** v1.2: phone-side cancellation must notify the desktop; the desktop removes the device immediately. */
    fun unpair(hubId: String) {
        viewModelScope.launch {
            val record = container.secureStore.hub(hubId)
            if (record == null) {
                _state.update { it.copy(hubs = container.secureStore.hubs()) }
                return@launch
            }
            try {
                container.clientFor(record).unpairSelf()
                container.secureStore.removeHub(hubId)
                container.eventsStore.clearHub(hubId)
                _state.update { it.copy(hubs = container.secureStore.hubs(), error = null, notice = "已解除配对，电脑端已同步移除") }
            } catch (e: BoostException) {
                if (e.authInvalid) {
                    // Already revoked on the PC (or token expired): the local record is stale.
                    container.secureStore.removeHub(hubId)
                    container.eventsStore.clearHub(hubId)
                    _state.update { it.copy(hubs = container.secureStore.hubs(), error = null, notice = "配对已解除（电脑端此前已失效）") }
                } else {
                    _state.update { it.copy(error = "解除配对失败：" + (e.message.ifBlank { e.code })) }
                }
            } catch (e: Exception) {
                _state.update { it.copy(error = "解除配对失败：无法通知电脑，请检查网络后重试") }
            }
        }
    }

    private data class ProbeResult(val connected: Map<String, Boolean>, val revoked: Int)

    /**
     * A hub that answers with a different identity is not the paired computer.
     * A temporary network problem never drops the pairing: only an invalid
     * token or a foreign identity does (PROTOCOL 9.2). v2.4.0 also picks up
     * the computer's system avatar from the health response and stores it.
     */
    private suspend fun probeHubs(): ProbeResult {
        var revoked = 0
        val connected = LinkedHashMap<String, Boolean>()
        for (record in container.secureStore.hubs()) {
            try {
                val health = container.clientFor(record).health()
                if (health.hub.deviceId != record.hubId) {
                    container.secureStore.removeHub(record.hubId)
                    container.eventsStore.clearHub(record.hubId)
                    revoked++
                } else {
                    connected[record.hubId] = true
                    health.hub.avatar?.dataUrl?.let { container.secureStore.updateHubAvatar(record.hubId, it) }
                }
            } catch (e: BoostException) {
                if (e.authInvalid) {
                    container.secureStore.removeHub(record.hubId)
                    container.eventsStore.clearHub(record.hubId)
                    revoked++
                } else {
                    connected[record.hubId] = false
                }
            } catch (_: Exception) {
                // Network unavailable: keep the pairing, show 未连接 and try again next tick.
                connected[record.hubId] = false
            }
        }
        return ProbeResult(connected, revoked)
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as BoostApp
                HomeViewModel(app.container)
            }
        }
    }
}
