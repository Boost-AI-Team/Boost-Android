package nanbin.boost.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.util.UUID

/** PROTOCOL 4.1: token shapes and the pairing short code. */
object TokenFormat {
    private val PERMANENT_TOKEN = Regex("^dsh1\\.[A-Za-z0-9_-]{12}\\.[A-Za-z0-9_-]{96}$")
    private val PAIRING_TICKET = Regex("^dshp1\\.[A-Za-z0-9_-]{16}\\.[A-Za-z0-9_-]{96}$")
    private val CONTROL_TOKEN = Regex("^dshc1\\.[A-Za-z0-9_-]{96}$")
    private val VERIFICATION_TOKEN = Regex("^dshv1\\.[0-9a-f-]{36}\\.[0-9]{6}$")
    private val INITIATION_TOKEN = Regex("^dshinit\\.[0-9a-f-]{36}$")

    fun isPermanentToken(value: String): Boolean = PERMANENT_TOKEN.matches(value)

    fun isPairingTicket(value: String): Boolean = PAIRING_TICKET.matches(value)

    fun isControlToken(value: String): Boolean = CONTROL_TOKEN.matches(value)

    fun isVerificationToken(value: String): Boolean = VERIFICATION_TOKEN.matches(value)

    fun isInitiationToken(value: String): Boolean = INITIATION_TOKEN.matches(value)

    /** PROTOCOL 6.4.4: LAN discovery verification credential (hubId + 6-digit code). */
    fun verificationToken(hubId: String, code: String): String = "dshv1." + hubId + "." + code

    /** PROTOCOL 6.4.5: phone-initiated LAN pairing (desktop pops the code window). */
    fun initiationToken(hubId: String): String = "dshinit." + hubId

    /** Public lookup segment of a permanent token; never a secret. */
    fun tokenId(value: String): String? {
        val parts = value.split(".")
        return if (parts.size == 3) parts[1] else null
    }

    /** Pair id segment of a pairing ticket. */
    fun pairId(value: String): String? {
        val parts = value.split(".")
        return if (parts.size == 3) parts[1] else null
    }

    /**
     * PROTOCOL 6.2: SAS = SHA-256(prefix || 0x00 || pairId || 0x00 || ticket),
     * first four bytes as big endian mod 1_000_000, zero padded to six digits.
     */
    fun sas(pairId: String, pairingToken: String): String {
        val digest = MessageDigest.getInstance("SHA-256")
        digest.update("dsh-boost-pair-v1".toByteArray(Charsets.UTF_8))
        digest.update(0)
        digest.update(pairId.toByteArray(Charsets.UTF_8))
        digest.update(0)
        digest.update(pairingToken.toByteArray(Charsets.UTF_8))
        val hash = digest.digest()
        var value = 0L
        for (i in 0 until 4) {
            value = (value shl 8) or (hash[i].toLong() and 0xFF)
        }
        return (value % 1_000_000L).toString().padStart(6, '0')
    }

    fun newUuid(): String = UUID.randomUUID().toString()
}

/** PROTOCOL 6.1: the QR payload carried by the desktop pairing ticket. */
@Serializable
data class PairQrPayload(
    val v: Int = 1,
    val t: String = "",
    val dev: String = "",
    val name: String = "",
    val id: String = "",
    val hosts: List<String> = emptyList(),
    val exp: Long = 0L,
    val tok: String = "",
)

/** Result of validating a scanned QR payload. */
sealed interface QrValidation {
    data class Valid(val payload: PairQrPayload) : QrValidation
    data class Invalid(val reason: String) : QrValidation
}

object PairQr {
    /**
     * PROTOCOL 6.1: every field is checked before a single request is made.
     * A malformed code never reaches the network.
     */
    fun validate(raw: String, nowMs: Long): QrValidation {
        val payload = try {
            BoostJson.instance.decodeFromString(PairQrPayload.serializer(), raw)
        } catch (e: Exception) {
            return QrValidation.Invalid("二维码内容无法解析")
        }
        if (payload.t != "dsh.pair") return QrValidation.Invalid("二维码类型不正确")
        if (payload.v != 1) return QrValidation.Invalid("二维码协议版本不支持")
        if (!TokenFormat.isPairingTicket(payload.tok)) return QrValidation.Invalid("配对票据格式不正确")
        if (TokenFormat.pairId(payload.tok) != payload.id) return QrValidation.Invalid("配对票据与二维码不匹配")
        if (payload.dev.isBlank()) return QrValidation.Invalid("二维码缺少主机标识")
        if (payload.id.length != 16) return QrValidation.Invalid("配对标识长度不正确")
        if (payload.name.isBlank()) return QrValidation.Invalid("二维码缺少主机名称")
        if (payload.exp in 1..nowMs) return QrValidation.Invalid("二维码已过期")
        for (host in payload.hosts) {
            if (!isHostPort(host)) return QrValidation.Invalid("二维码包含无效的地址")
        }
        return QrValidation.Valid(payload)
    }

    /** IPv4:port with a usable port and no loopback or unusable address. */
    fun isHostPort(value: String): Boolean {
        val idx = value.lastIndexOf(':')
        if (idx <= 0 || idx == value.length - 1) return false
        val host = value.substring(0, idx)
        val port = value.substring(idx + 1).toIntOrNull() ?: return false
        if (port !in 1..65535) return false
        val octets = host.split(".")
        if (octets.size != 4) return false
        val numbers = octets.map { it.toIntOrNull() ?: return false }
        if (numbers.any { it !in 0..255 }) return false
        if (numbers[0] == 127) return false
        if (numbers[0] == 0) return false
        if (numbers[0] == 169 && numbers[1] == 254) return false
        return true
    }
}
