package nanbin.boost.ui.pair

import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import nanbin.boost.BoostApp
import nanbin.boost.data.AppContainer
import nanbin.boost.net.BoostClient
import nanbin.boost.net.BoostHttp
import nanbin.boost.net.DiscoveredHub
import nanbin.boost.net.HubDiscovery
import nanbin.boost.protocol.BoostException
import nanbin.boost.protocol.ErrorCodes
import nanbin.boost.protocol.PairDeviceRequest
import nanbin.boost.protocol.PairQr
import nanbin.boost.protocol.PairQrPayload
import nanbin.boost.protocol.PairStatusResult
import nanbin.boost.protocol.QrValidation
import nanbin.boost.protocol.ServerAddress
import nanbin.boost.protocol.ServerAddressParser
import nanbin.boost.protocol.TokenFormat
import nanbin.boost.security.HubRecord

/**
 * PROTOCOL v1.1: three ways to connect a phone to a desktop.
 *
 *  1. QR scan — QR carries address(es) + temporary pairing ticket; scanning
 *     starts the ticket exchange immediately (no separate desktop confirm).
 *  2. LAN discovery — mDNS/UDP provides hubId + address, the user types the
 *     six-digit code shown by the desktop; the phone redeems it via
 *     POST /remote/pair/code with Authorization: Bearer dshv1.<hubId>.<code>.
 *  3. Manual — user enters any reachable address (LAN or public reverse proxy)
 *     plus the temporary pairing ticket copied from the desktop.
 *
 * All three finish by writing the permanent token into SecureStore, verifying
 * health.hub.deviceId and (best-effort) acknowledging the pairing ticket.
 */
class PairViewModel(private val container: AppContainer) : ViewModel() {

    enum class Phase { IDLE, READY, CONNECTING, AWAITING_DESKTOP, DONE, ERROR }

    data class UiState(
        val method: String = METHOD_QR,
        val phase: Phase = Phase.IDLE,
        val hubName: String = "",
        val sas: String? = null,
        val host: String = "",
        val candidates: List<String> = emptyList(),
        val message: String = "",
        val error: String? = null,
        val discovered: List<DiscoveredHub> = emptyList(),
        val discovering: Boolean = false,
        val selectedHubKey: String? = null,
        val code: String = "",
        val manualAddress: String = "",
        val manualToken: String = "",
        val codeInitiated: Boolean = false,
        val initiating: Boolean = false,
        val initiatedPairId: String? = null,
    )

    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var payload: PairQrPayload? = null
    private var pollJob: Job? = null
    private var discoveryJob: Job? = null

    fun setMethod(method: String) {
        if (method != METHOD_QR && method != METHOD_CODE && method != METHOD_MANUAL) return
        if (_state.value.method == method && _state.value.phase != Phase.DONE) return
        pollJob?.cancel()
        payload = null
        _state.value = UiState(method = method)
        if (method == METHOD_CODE) refreshDiscovery()
    }

    fun refreshDiscovery() {
        discoveryJob?.cancel()
        discoveryJob = viewModelScope.launch {
            if (_state.value.phase == Phase.CONNECTING || _state.value.phase == Phase.AWAITING_DESKTOP) return@launch
            _state.value = _state.value.copy(discovering = true, error = null)
            val found = runCatching { HubDiscovery(container.appContext).discover() }.getOrDefault(emptyList())
            val currentKey = _state.value.selectedHubKey
            val selected = found.firstOrNull { it.key == currentKey } ?: found.firstOrNull { it.deviceId != null } ?: found.firstOrNull()
            _state.value = _state.value.copy(
                discovered = found,
                discovering = false,
                selectedHubKey = selected?.key,
                error = if (found.isEmpty()) "没有搜索到电脑，请确认手机与电脑在同一局域网" else null,
            )
        }
    }

    fun selectDiscovered(key: String) {
        _state.value = _state.value.copy(
            selectedHubKey = key, error = null,
            codeInitiated = false, initiatedPairId = null, code = "",
        )
    }

    fun setCode(value: String) {
        _state.value = _state.value.copy(code = value.filter { it.isDigit() }.take(6), error = null)
    }

    fun setManualAddress(value: String) {
        _state.value = _state.value.copy(manualAddress = value, error = null)
    }

    fun setManualToken(value: String) {
        _state.value = _state.value.copy(manualToken = value.trim(), error = null)
    }

    /**
     * QR: after a valid scan connect immediately using the host(s) in the QR.
     * The first reachable candidate wins; there is no extra "连接" tap.
     */
    fun onQrScanned(raw: String) {
        if (_state.value.method != METHOD_QR) return
        when (val validation = PairQr.validate(raw, System.currentTimeMillis())) {
            is QrValidation.Invalid -> _state.value = _state.value.copy(
                phase = Phase.ERROR, error = validation.reason, message = "",
            )
            is QrValidation.Valid -> {
                val parsed = validation.payload
                payload = parsed
                val sas = TokenFormat.sas(parsed.id, parsed.tok)
                _state.value = _state.value.copy(
                    phase = Phase.CONNECTING,
                    hubName = parsed.name,
                    sas = sas,
                    candidates = parsed.hosts,
                    host = parsed.hosts.firstOrNull() ?: "",
                    error = null,
                    message = "已扫描，正在直接连接 " + parsed.name,
                )
                startQr()
            }
        }
    }

    /** Kept for the view model's public "connect" action (QR host retry). */
    fun start() {
        when (_state.value.method) {
            METHOD_QR -> startQr()
            METHOD_CODE -> startCode()
            METHOD_MANUAL -> startManual()
        }
    }

    fun setHost(host: String) {
        _state.value = _state.value.copy(host = host)
    }

    private fun startQr() {
        val parsed = payload ?: return
        val hosts = _state.value.candidates.ifEmpty { parsed.hosts }
        if (hosts.isEmpty()) {
            _state.value = _state.value.copy(phase = Phase.ERROR, error = "二维码里没有可用地址，请使用「手动连接」填写地址")
            return
        }
        pollJob?.cancel()
        pollJob = viewModelScope.launch {
            var lastError: Exception? = null
            val preferred = _state.value.host.trim()
            val ordered = hosts.sortedByDescending { it == preferred }
            for (host in ordered) {
                val address = ServerAddressParser.parse(host) ?: continue
                try {
                    _state.value = _state.value.copy(phase = Phase.CONNECTING, error = null, message = "正在直接连接 " + parsed.name + "…")
                    val http = BoostHttp(address.baseUrl)
                    val ticketClient = BoostClient(http, parsed.tok)
                    val request = ticketClient.pairRequest(parsed.id, device(), parsed.tok)
                    if (request.sas.isNotBlank() && request.sas != _state.value.sas) {
                        throw BoostException(ErrorCodes.CLIENT_PROTOCOL_ERROR, "验证码与电脑端不一致，已中止配对")
                    }
                    _state.value = _state.value.copy(sas = request.sas.ifBlank { _state.value.sas })
                    val confirmed = awaitConfirmation(parsed, ticketClient)
                    val hubId = confirmed.hub?.deviceId ?: parsed.dev
                    if (hubId != parsed.dev) {
                        throw BoostException(ErrorCodes.CLIENT_PROTOCOL_ERROR, "该地址不是二维码里的电脑，请重新扫码")
                    }
                    finishPairing(
                        hubId = hubId,
                        hubName = confirmed.hub?.name?.takeIf { it.isNotBlank() } ?: parsed.name,
                        address = address,
                        token = confirmed.token ?: throw BoostException(ErrorCodes.CLIENT_PROTOCOL_ERROR, "电脑未返回访问令牌"),
                        pairId = parsed.id,
                        ticket = parsed.tok,
                        ticketHttp = http,
                    )
                    return@launch
                } catch (e: Exception) {
                    lastError = e
                }
            }
            fail(lastError ?: BoostException(ErrorCodes.CLIENT_PROTOCOL_ERROR, "无法连接二维码里的电脑地址"))
        }
    }

    /** LAN discovery + six-digit code: no QR ticket or extra tap is required. */
    /**
     * v1.2: phone asks the desktop to pop the verification-code window. The
     * response intentionally has no code; the user reads the code on the PC.
     */
    fun initiateCode() {
        val current = _state.value
        if (current.initiating) return
        val found = current.discovered.firstOrNull { it.key == current.selectedHubKey }
        if (found == null) {
            _state.value = current.copy(phase = Phase.ERROR, error = "请先选择局域网中搜索到的电脑")
            return
        }
        val hubId = found.deviceId
        if (hubId == null) {
            _state.value = current.copy(phase = Phase.ERROR, error = "该电脑未提供身份标识，请刷新搜索或使用扫码/手动连接")
            return
        }
        _state.value = current.copy(initiating = true, error = null)
        viewModelScope.launch {
            try {
                val address = ServerAddress("http", found.host, found.port)
                val http = BoostHttp(address.baseUrl)
                val result = BoostClient(http, TokenFormat.initiationToken(hubId)).pairInitiate(hubId, device())
                _state.value = _state.value.copy(
                    phase = Phase.IDLE,
                    initiating = false,
                    codeInitiated = true,
                    initiatedPairId = result.pairId,
                    hubName = found.name,
                    host = address.authority,
                    message = "电脑端已弹出验证码窗口，请查看后输入 6 位验证码",
                    error = null,
                )
            } catch (e: Exception) {
                _state.value = _state.value.copy(initiating = false)
                fail(e)
            }
        }
    }

    private fun startCode() {
        val current = _state.value
        val found = current.discovered.firstOrNull { it.key == current.selectedHubKey }
        if (found == null) {
            _state.value = current.copy(phase = Phase.ERROR, error = "请先选择局域网中搜索到的电脑")
            return
        }
        val hubId = found.deviceId
        if (hubId == null) {
            _state.value = current.copy(phase = Phase.ERROR, error = "该电脑未提供身份标识，请刷新搜索或使用扫码/手动连接")
            return
        }
        if (!current.codeInitiated) {
            initiateCode()
            return
        }
        if (current.code.length != 6) {
            _state.value = current.copy(phase = Phase.ERROR, error = "请输入电脑上显示的 6 位验证码")
            return
        }
        val address = ServerAddress("http", found.host, found.port)
        pollJob?.cancel()
        pollJob = viewModelScope.launch {
            try {
                _state.value = current.copy(phase = Phase.CONNECTING, error = null, hubName = found.name, message = "正在通过验证码连接 " + found.name + "…")
                val http = BoostHttp(address.baseUrl)
                val verifier = TokenFormat.verificationToken(hubId, current.code)
                val result = BoostClient(http, verifier).pairByCode(device(), verifier)
                if (result.sas != null && result.sas != current.code) {
                    throw BoostException(ErrorCodes.CLIENT_PROTOCOL_ERROR, "验证码与电脑端不一致，已中止配对")
                }
                val token = result.token ?: throw BoostException(ErrorCodes.CLIENT_PROTOCOL_ERROR, "电脑未返回访问令牌")
                if (!TokenFormat.isPermanentToken(token)) {
                    throw BoostException(ErrorCodes.CLIENT_PROTOCOL_ERROR, "电脑返回的令牌格式不正确")
                }
                val confirmedHubId = result.hub?.deviceId ?: hubId
                if (confirmedHubId != hubId) throw BoostException(ErrorCodes.CLIENT_PROTOCOL_ERROR, "该地址不是搜索到的电脑")
                finishPairing(
                    hubId = confirmedHubId,
                    hubName = result.hub?.name?.takeIf { it.isNotBlank() } ?: found.name,
                    address = address,
                    token = token,
                    pairId = result.pairId,
                    ticket = result.pairingToken,
                    ticketHttp = http,
                )
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    /** Manual address + temporary pairing token (works on LAN or a public relay/proxy). */
    private fun startManual() {
        val current = _state.value
        val parsedAddress = ServerAddressParser.parse(current.manualAddress)
        if (parsedAddress == null) {
            _state.value = current.copy(phase = Phase.ERROR, error = "地址格式不正确，填写例如 192.168.1.23:18396 或 https://example.com")
            return
        }
        val address: ServerAddress = parsedAddress
        val ticket = current.manualToken.trim()
        val parsedPairId = TokenFormat.pairId(ticket)
        if (!TokenFormat.isPairingTicket(ticket) || parsedPairId == null) {
            _state.value = current.copy(phase = Phase.ERROR, error = "临时 Token 格式不正确，请从电脑端完整复制 dshp1.…")
            return
        }
        val pairId: String = parsedPairId
        pollJob?.cancel()
        pollJob = viewModelScope.launch {
            try {
                _state.value = current.copy(phase = Phase.CONNECTING, error = null, hubName = "", host = address.authority, message = "正在连接 " + address.authority + "…")
                val http = BoostHttp(address.baseUrl)
                val ticketClient = BoostClient(http, ticket)
                val request = ticketClient.pairRequest(pairId, device(), ticket)
                if (request.sas.isNotBlank()) _state.value = _state.value.copy(sas = request.sas)
                val confirmed = awaitConfirmation(pairId, ticket, ticketClient)
                val hubId = confirmed.hub?.deviceId
                    ?: throw BoostException(ErrorCodes.CLIENT_PROTOCOL_ERROR, "电脑未返回主机标识")
                val token = confirmed.token ?: throw BoostException(ErrorCodes.CLIENT_PROTOCOL_ERROR, "电脑未返回访问令牌")
                finishPairing(
                    hubId = hubId,
                    hubName = confirmed.hub?.name.orEmpty(),
                    address = address,
                    token = token,
                    pairId = pairId,
                    ticket = ticket,
                    ticketHttp = http,
                )
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    /** Poll pair/status for legacy pending tickets or fetch the token of a direct confirmation. */
    private suspend fun awaitConfirmation(parsed: PairQrPayload, client: BoostClient): PairStatusResult =
        awaitConfirmation(parsed.id, parsed.tok, client)

    private suspend fun awaitConfirmation(pairId: String, ticket: String, client: BoostClient): PairStatusResult {
        val deadline = System.currentTimeMillis() + PAIR_TTL_MS
        while (System.currentTimeMillis() < deadline) {
            val status = client.pairStatus(pairId, ticket)
            when (status.state) {
                "confirmed" -> {
                    val token = status.token
                    if (token.isNullOrBlank() || !TokenFormat.isPermanentToken(token)) {
                        throw BoostException(ErrorCodes.CLIENT_PROTOCOL_ERROR, "电脑返回的令牌格式不正确")
                    }
                    _state.value = _state.value.copy(message = "已确认，正在保存访问凭据…")
                    return status
                }
                "rejected" -> throw BoostException(ErrorCodes.PAIR_REJECTED, "电脑拒绝了这次配对")
                "expired" -> throw BoostException(ErrorCodes.PAIR_EXPIRED, "配对凭据已过期，请重新生成")
                "cancelled" -> throw BoostException(ErrorCodes.PAIR_CANCELLED, "电脑取消了这次配对")
                "completed" -> throw BoostException(ErrorCodes.PAIR_ALREADY_COMPLETED, "这张配对凭据已完成，请重新生成")
                else -> {
                    // Legacy awaiting_scan / pending_confirmation states: wait for desktop action.
                    _state.value = _state.value.copy(message = "等待电脑端确认…")
                    delay(POLL_INTERVAL_MS)
                }
            }
        }
        throw BoostException(ErrorCodes.PAIR_EXPIRED, "配对超时，请重新生成凭据")
    }

    /** Save the hub, verify its identity over the permanent credential and ack the ticket. */
    private suspend fun finishPairing(
        hubId: String,
        hubName: String,
        address: ServerAddress,
        token: String,
        pairId: String,
        ticket: String?,
        ticketHttp: BoostHttp,
    ) {
        val record = HubRecord(
            hubId = hubId,
            hubName = hubName,
            host = address.host,
            port = address.port,
            scheme = address.scheme,
            token = token,
            pairedAt = System.currentTimeMillis(),
        )
        container.secureStore.saveHub(record)
        val health = container.clientFor(record).health()
        if (health.hub.deviceId != hubId) {
            container.secureStore.removeHub(hubId)
            throw BoostException(ErrorCodes.CLIENT_PROTOCOL_ERROR, "该地址不是刚才配对的电脑，请重新扫码或连接")
        }
        // v2.4.0: remember the computer's system avatar for the home card.
        health.hub.avatar?.dataUrl?.let { container.secureStore.updateHubAvatar(hubId, it) }
        // PROTOCOL 6.4.3: clear the pairing ticket's temporary token buffer. The
        // permanent token is already stored and identity-checked; an ack failure
        // must not turn a successful pairing into a failure.
        val tokenId = TokenFormat.tokenId(token)
        if (ticket != null && tokenId != null && pairId.isNotBlank()) {
            val ackClient = BoostClient(ticketHttp, ticket)
            if (TicketFormatGuard.canAck(ticket)) {
                runCatching { ackClient.pairAck(pairId, tokenId, ticket) }
            }
        }
        container.settingsStore.setLastHubId(hubId)
        _state.value = _state.value.copy(
            phase = Phase.DONE,
            hubName = hubName,
            host = address.authority,
            message = "配对成功",
            error = null,
        )
    }

    private suspend fun device(): PairDeviceRequest {
        val model = Build.MODEL?.take(64)?.takeIf { it.isNotBlank() }
        val configured = runCatching { container.settingsStore.deviceName() }.getOrDefault("").trim()
        return PairDeviceRequest(
            deviceId = container.secureStore.deviceId,
            name = configured.takeIf { it.isNotBlank() }?.take(64) ?: deviceName(),
            platform = "android",
            model = model,
            appVersion = APP_VERSION,
            protocolVersion = 1,
        )
    }

    private fun deviceName(): String {
        val model = Build.MODEL
        return (model ?: "Android").take(64).ifBlank { "Android" }
    }

    private fun fail(e: Exception) {
        val desc = if (e is BoostException) describe(e) else (e.message ?: "未知错误")
        _state.value = _state.value.copy(phase = Phase.ERROR, error = "连接失败：" + desc, message = "")
    }

    private fun describe(e: BoostException): String = when (e.code) {
        ErrorCodes.PAIR_INVALID_TICKET -> "临时 Token 无效，请从电脑端重新复制"
        ErrorCodes.PAIR_EXPIRED -> "配对凭据已过期，请在电脑端重新生成"
        ErrorCodes.PAIR_ALREADY_CLAIMED -> "这张配对凭据已被另一台设备认领"
        ErrorCodes.PAIR_REJECTED -> "电脑拒绝了这次配对"
        ErrorCodes.PAIR_CANCELLED -> "电脑取消了这次配对"
        ErrorCodes.PAIR_INVALID_CODE -> "验证码不正确或已过期，请核对电脑上显示的 6 位数字"
        ErrorCodes.AUTH_WRONG_SCOPE -> "当前凭据不能用于这个连接方式"
        ErrorCodes.AUTH_INVALID_TOKEN -> "访问凭据已失效，请重新连接"
        else -> e.message
    }

    fun reset() {
        pollJob?.cancel()
        payload = null
        _state.value = _state.value.copy(
            phase = Phase.IDLE,
            error = null,
            message = "",
            sas = null,
            host = "",
            codeInitiated = false,
            initiating = false,
            initiatedPairId = null,
            code = "",
        )
    }

    override fun onCleared() {
        super.onCleared()
        pollJob?.cancel()
        discoveryJob?.cancel()
    }

    companion object {
        const val METHOD_QR = "qr"
        const val METHOD_CODE = "code"
        const val METHOD_MANUAL = "manual"
        private const val POLL_INTERVAL_MS = 500L
        private const val PAIR_TTL_MS = 180_000L
        const val APP_VERSION = "2.0.0"

        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = this[ViewModelProvider.AndroidViewModelFactory.APPLICATION_KEY] as BoostApp
                PairViewModel(app.container)
            }
        }
    }
}

/** The ack endpoint authenticates with the pairing ticket, never a verification token. */
private object TicketFormatGuard {
    fun canAck(ticket: String): Boolean = TokenFormat.isPairingTicket(ticket)
}
