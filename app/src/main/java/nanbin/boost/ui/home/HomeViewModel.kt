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
        val refreshing: Boolean = false,
        val error: String? = null,
        val notice: String? = null,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        refreshHubs()
        // v1.2: the other side (DSH) can revoke this pairing at any time. While
        // the app is open, verify paired hubs and drop records revoked remotely.
        viewModelScope.launch {
            while (isActive) {
                delay(4_000)
                syncRemoteRevocations()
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
            val revoked = syncRemoteRevocations(updateState = false)
            _state.update {
                it.copy(
                    refreshing = false,
                    hubs = container.secureStore.hubs(),
                    notice = when {
                        revoked > 0 -> "已刷新：发现 $revoked 台电脑已解除配对并同步移除"
                        it.hubs.isEmpty() -> "已刷新：还没有配对的电脑"
                        else -> "已刷新：${it.hubs.size} 台已配对的电脑"
                    },
                )
            }
        }
    }

    /**
     * A hub that answers with a different identity is not the paired computer.
     * A temporary network problem never drops the pairing: only an invalid
     * token or a foreign identity does (PROTOCOL 9.2).
     */
    fun verify(hubId: String) {
        viewModelScope.launch {
            val record = container.secureStore.hub(hubId)
            if (record == null) {
                _state.update { it.copy(notice = "配对记录不存在") }
                return@launch
            }
            try {
                val health = container.clientFor(record).health()
                if (health.hub.deviceId != record.hubId) {
                    container.secureStore.removeHub(hubId)
                    _state.update {
                        it.copy(hubs = container.secureStore.hubs(), notice = "该地址不是已配对的电脑，配对已清除")
                    }
                } else {
                    _state.update { it.copy(notice = "连接正常：" + health.hub.name) }
                }
            } catch (e: BoostException) {
                if (e.authInvalid) {
                    container.secureStore.removeHub(hubId)
                    _state.update {
                        it.copy(hubs = container.secureStore.hubs(), notice = "配对已失效，请重新扫码")
                    }
                } else {
                    _state.update { it.copy(notice = "暂时连不上：" + e.message) }
                }
            } catch (e: Exception) {
                _state.update { it.copy(notice = "暂时连不上：" + (e.message ?: "网络错误")) }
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

    private suspend fun syncRemoteRevocations(updateState: Boolean = true): Int {
        var revoked = 0
        for (record in container.secureStore.hubs()) {
            try {
                val health = container.clientFor(record).health()
                if (health.hub.deviceId != record.hubId) {
                    container.secureStore.removeHub(record.hubId)
                    container.eventsStore.clearHub(record.hubId)
                    revoked++
                }
            } catch (e: BoostException) {
                if (e.authInvalid) {
                    container.secureStore.removeHub(record.hubId)
                    container.eventsStore.clearHub(record.hubId)
                    revoked++
                }
            } catch (_: Exception) {
                // Network unavailable: keep the pairing and try again next tick.
            }
        }
        if (revoked > 0 && updateState) {
            _state.update {
                it.copy(
                    hubs = container.secureStore.hubs(),
                    notice = "检测到电脑端已解除配对，本地记录已同步清除",
                )
            }
        }
        return revoked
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
