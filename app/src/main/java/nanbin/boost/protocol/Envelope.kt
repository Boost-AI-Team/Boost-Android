package nanbin.boost.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/** PROTOCOL 3.4: failure envelope. */
@Serializable
data class ApiError(
    val code: String,
    val message: String = "",
    val retryable: Boolean = false,
    val details: JsonObject? = null,
)

/** PROTOCOL 3.4: success envelope. */
@Serializable
data class OkEnvelope<T>(
    val ok: Boolean = true,
    val requestId: String? = null,
    val result: T,
)

/** PROTOCOL 3.4: failure envelope. */
@Serializable
data class ErrEnvelope(
    val ok: Boolean = false,
    val requestId: String? = null,
    val error: ApiError,
)
