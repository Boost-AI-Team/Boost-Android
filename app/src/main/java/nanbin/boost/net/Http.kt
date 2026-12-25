package nanbin.boost.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nanbin.boost.protocol.ApiError
import nanbin.boost.protocol.BoostException
import nanbin.boost.protocol.BoostJson
import nanbin.boost.protocol.ErrorCodes
import nanbin.boost.protocol.ErrEnvelope
import nanbin.boost.protocol.OkEnvelope
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.net.URLEncoder
import java.util.UUID
import java.util.concurrent.TimeUnit

/**
 * PROTOCOL 9.1 HTTP baseline.
 *
 * Redirects are never followed, the HTTP cache is disabled, OkHttp does not
 * retry on its own (the protocol owns the retry policy), and every request
 * carries the protocol header plus a request id.
 */
class BoostHttp(
    private val baseUrl: String,
    private val clientTag: String = "android/0.1.0",
) {
    val http: OkHttpClient = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .cache(null)
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private val rpcClient: OkHttpClient = http.newBuilder().readTimeout(30, TimeUnit.SECONDS).build()
    private val streamClient: OkHttpClient = http.newBuilder().readTimeout(45, TimeUnit.SECONDS).build()
    private val transferClient: OkHttpClient = http.newBuilder().readTimeout(60, TimeUnit.SECONDS).build()

    fun url(path: String): String = baseUrl.trimEnd('/') + path

    /**
     * Calls one whitelisted RPC method. There is no generic invoke path:
     * the method name is a compile time constant chosen by the typed client.
     */
    suspend fun <T> rpc(
        method: String,
        params: JsonObject,
        deserializer: KSerializer<T>,
        token: String?,
        requestId: String = UUID.randomUUID().toString(),
    ): T = withContext(Dispatchers.IO) {
        val payload = buildJsonObject { put("params", params) }.toString()
        val request = Request.Builder()
            .url(url("/remote/rpc/" + method))
            .post(payload.toRequestBody(JSON))
            .header("Authorization", bearer(token))
            .header("X-Boost-Protocol", PROTOCOL_VERSION)
            .header("X-Request-Id", requestId)
            .header("X-Boost-Client", clientTag)
            .header("Accept-Encoding", "identity")
            .build()
        val response = rpcClient.newCall(request).execute()
        response.use { res -> decodeRpc(res, deserializer) }
    }

    private fun <T> decodeRpc(response: Response, deserializer: KSerializer<T>): T {
        val status = response.code
        val text = response.body?.string().orEmpty()
        if (status in 200..299) {
            val envelope = try {
                BoostJson.instance.decodeFromString(OkEnvelope.serializer(deserializer), text)
            } catch (e: Exception) {
                throw BoostException(ErrorCodes.CLIENT_PROTOCOL_ERROR, "响应格式不符合协议", status)
            }
            if (!envelope.ok) {
                val failure = try {
                    BoostJson.instance.decodeFromString(ErrEnvelope.serializer(), text)
                } catch (e: Exception) {
                    throw BoostException(ErrorCodes.CLIENT_PROTOCOL_ERROR, "响应格式不符合协议", status)
                }
                throw failure.error.toException(status)
            }
            return envelope.result
        }
        if (status in 300..399) {
            throw BoostException(
                ErrorCodes.REQUEST_REDIRECT_NOT_SUPPORTED,
                "服务端返回重定向，客户端不跟随",
                status,
            )
        }
        throw parseError(text, status)
    }

    /** PROTOCOL 3.4 failure envelope, with a safe fallback for broken bodies. */
    fun parseError(text: String, status: Int): BoostException {
        val envelope = try {
            BoostJson.instance.decodeFromString(ErrEnvelope.serializer(), text)
        } catch (e: Exception) {
            return BoostException(
                ErrorCodes.CLIENT_PROTOCOL_ERROR,
                "服务端返回了无法解析的错误响应",
                status,
                retryable = status >= 500,
            )
        }
        return envelope.error.toException(status)
    }

    /**
     * A request outside the RPC whitelist but still inside the fixed route
     * table of the protocol: the upload session endpoints.
     */
    suspend fun <T> request(
        httpMethod: String,
        path: String,
        token: String?,
        deserializer: KSerializer<T>,
        body: String? = null,
        requestId: String = UUID.randomUUID().toString(),
    ): T = withContext(Dispatchers.IO) {
        val builder = Request.Builder()
            .url(url(path))
            .header("Authorization", bearer(token))
            .header("X-Boost-Protocol", PROTOCOL_VERSION)
            .header("X-Request-Id", requestId)
            .header("X-Boost-Client", clientTag)
            .header("Accept-Encoding", "identity")
        when (httpMethod) {
            "GET" -> builder.get()
            "POST" -> builder.post((body ?: "{}").toRequestBody(JSON))
            "PUT" -> builder.put((body ?: "{}").toRequestBody(JSON))
            "DELETE" -> builder.delete()
            else -> throw IllegalArgumentException("unsupported http method")
        }
        val response = rpcClient.newCall(builder.build()).execute()
        response.use { res -> decodeRpc(res, deserializer) }
    }

    /** PROTOCOL 10.1: the SSE subscription request for one session. */
    fun sseRequest(sessionId: String, lastEventId: String?, token: String?): Request {
        val builder = Request.Builder()
            .url(url("/remote/events") + "?sessionId=" + URLEncoder.encode(sessionId, "UTF-8"))
            .get()
            .header("Authorization", bearer(token))
            .header("X-Boost-Protocol", PROTOCOL_VERSION)
            .header("Accept", "text/event-stream")
            .header("Cache-Control", "no-cache")
            .header("Accept-Encoding", "identity")
        if (!lastEventId.isNullOrBlank()) builder.header("Last-Event-ID", lastEventId)
        return builder.build()
    }

    /** PROTOCOL 12.3.2: download content with an optional open ended range. */
    fun downloadRequest(
        contentUrl: String,
        token: String?,
        rangeStart: Long?,
        requestId: String = UUID.randomUUID().toString(),
    ): Request {
        val builder = Request.Builder()
            .url(url(contentUrl))
            .get()
            .header("Authorization", bearer(token))
            .header("X-Boost-Protocol", PROTOCOL_VERSION)
            .header("X-Request-Id", requestId)
            .header("Accept-Encoding", "identity")
        if (rangeStart != null) builder.header("Range", "bytes=" + rangeStart + "-")
        return builder.build()
    }

    /** PROTOCOL 12.4.2: one upload chunk. */
    fun uploadChunkRequest(
        transferId: String,
        start: Long,
        end: Long,
        total: Long,
        bytes: ByteArray,
        token: String?,
        chunkSha256: String? = null,
        requestId: String = UUID.randomUUID().toString(),
    ): Request {
        val builder = Request.Builder()
            .url(url("/remote/uploads/" + transferId))
            .put(bytes.toRequestBody(OCTET_STREAM))
            .header("Authorization", bearer(token))
            .header("X-Boost-Protocol", PROTOCOL_VERSION)
            .header("X-Request-Id", requestId)
            .header("Content-Range", "bytes " + start + "-" + end + "/" + total)
            .header("Content-Type", "application/octet-stream")
            .header("Accept-Encoding", "identity")
        if (!chunkSha256.isNullOrBlank()) builder.header("X-Boost-Chunk-Sha256", chunkSha256)
        return builder.build()
    }

    fun transferHttp(): OkHttpClient = transferClient

    fun streamHttp(): OkHttpClient = streamClient

    companion object {
        const val PROTOCOL_VERSION = "1"
        private val JSON = "application/json; charset=utf-8".toMediaType()
        private val OCTET_STREAM = "application/octet-stream".toMediaType()

        fun bearer(token: String?): String {
            if (token.isNullOrBlank()) {
                throw BoostException(ErrorCodes.AUTH_MISSING_TOKEN, "缺少访问令牌")
            }
            return "Bearer " + token
        }
    }
}

fun ApiError.toException(status: Int): BoostException = BoostException(
    code = code,
    message = message.ifBlank { code },
    httpStatus = status,
    retryable = retryable,
    details = details,
)
