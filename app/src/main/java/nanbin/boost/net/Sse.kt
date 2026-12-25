package nanbin.boost.net

import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonObject
import nanbin.boost.protocol.BoostJson
import nanbin.boost.protocol.DurableEvent
import nanbin.boost.protocol.SessionRuntimeView
import okio.BufferedSource

/** One decoded SSE frame. */
sealed interface SseFrame {
    /** PROTOCOL 10.6: handshake frame, always the first frame of a stream. */
    data class Ready(
        val epoch: String,
        val headSeq: Long,
        val resuming: Boolean,
        val replayFromSeq: Long?,
        val state: SessionRuntimeView,
    ) : SseFrame

    /** PROTOCOL 10.4: replayable durable event. Only these carry an id. */
    data class Durable(val id: String, val event: DurableEvent) : SseFrame

    /** PROTOCOL 10.5: live only frame without an id. */
    data class Ephemeral(val type: String, val payload: JsonObject) : SseFrame

    /** PROTOCOL 10.6: the cursor can not be replayed. */
    data class ResyncRequired(
        val reason: String,
        val headSeq: Long,
        val earliestAvailableSeq: Long?,
    ) : SseFrame

    /** PROTOCOL 10.6: the plugin is about to close. */
    data class ServerDraining(val reason: String, val retryAfterMs: Long) : SseFrame

    /** PROTOCOL 10.6: the token of this device was revoked. */
    data class Revoked(val reason: String) : SseFrame
}

object SseParser {
    /**
     * PROTOCOL 10.2 wire format.
     *
     * Comments and the retry field are ignored, data lines are joined with a
     * newline, a frame is dispatched on the empty line and only frames with
     * an id are treated as durable.
     */
    fun parse(source: BufferedSource, onFrame: (SseFrame) -> Unit) {
        var eventName: String? = null
        var frameId: String? = null
        val data = StringBuilder()
        var firstLine = true

        fun dispatch() {
            if (data.isEmpty() && eventName == null) {
                eventName = null
                frameId = null
                return
            }
            val name = eventName ?: "message"
            val payload = data.toString()
            data.setLength(0)
            eventName = null
            val id = frameId
            frameId = null
            if (payload.isBlank() && name != "message") return
            onFrame(buildFrame(name, payload, id))
        }

        while (true) {
            var line = source.readUtf8Line() ?: break
            if (firstLine) {
                firstLine = false
                if (line.startsWith("\uFEFF")) line = line.substring(1)
            }
            if (line.isEmpty()) {
                dispatch()
                continue
            }
            if (line.startsWith(":")) continue
            val colon = line.indexOf(':')
            val field = if (colon < 0) line else line.substring(0, colon)
            var value = if (colon < 0) "" else line.substring(colon + 1)
            if (value.startsWith(" ")) value = value.substring(1)
            when (field) {
                "event" -> eventName = value
                "data" -> {
                    if (data.isNotEmpty()) data.append('\n')
                    data.append(value)
                }
                "id" -> frameId = value
                else -> Unit
            }
        }
    }

    private fun buildFrame(name: String, payload: String, id: String?): SseFrame {
        val json = try {
            BoostJson.instance.parseToJsonElement(payload)
        } catch (e: Exception) {
            null
        }
        val obj = json as? JsonObject
        return when (name) {
            "ready" -> {
                val state = decodeOrNull(obj, SessionRuntimeView.serializer())
                SseFrame.Ready(
                    epoch = obj?.stringField("epoch") ?: "",
                    headSeq = obj?.longField("headSeq") ?: 0,
                    resuming = obj?.boolField("resuming") ?: false,
                    replayFromSeq = obj?.longField("replayFromSeq"),
                    state = state ?: SessionRuntimeView(),
                )
            }
            "resync_required" -> SseFrame.ResyncRequired(
                reason = obj?.stringField("reason") ?: "",
                headSeq = obj?.longField("headSeq") ?: 0,
                earliestAvailableSeq = obj?.longField("earliestAvailableSeq"),
            )
            "server_draining" -> SseFrame.ServerDraining(
                reason = obj?.stringField("reason") ?: "",
                retryAfterMs = obj?.longField("retryAfterMs") ?: 0,
            )
            "revoked" -> SseFrame.Revoked(reason = obj?.stringField("reason") ?: "")
            else -> {
                val event = decodeOrNull(obj, DurableEvent.serializer()) ?: DurableEvent(
                    seq = 0,
                    sessionId = obj?.stringField("sessionId") ?: "",
                    type = obj?.stringField("type") ?: name,
                    ts = obj?.longField("ts") ?: 0,
                    data = obj?.get("data") as? JsonObject ?: JsonObject(emptyMap()),
                )
                if (id.isNullOrBlank()) SseFrame.Ephemeral(name, obj ?: JsonObject(emptyMap()))
                else SseFrame.Durable(id, event)
            }
        }
    }

    private fun <T> decodeOrNull(obj: JsonObject?, serializer: KSerializer<T>): T? {
        if (obj == null) return null
        return try {
            BoostJson.instance.decodeFromJsonElement(serializer, obj)
        } catch (e: Exception) {
            null
        }
    }
}

private fun JsonObject.stringField(key: String): String? =
    (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.content

private fun JsonObject.longField(key: String): Long? =
    (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toLongOrNull()

private fun JsonObject.boolField(key: String): Boolean? =
    (this[key] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toBooleanStrictOrNull()
