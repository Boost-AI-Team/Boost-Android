package nanbin.boost.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Single JSON codec for the whole app.
 *
 * PROTOCOL 3.1: unknown fields must be ignored (forward compatibility), optional
 * fields are omitted instead of written as null, and enum values are compared
 * literally. Every wire enum is therefore modelled as String, never as a
 * kotlinx enum, so an unknown value can never crash the client.
 */
object BoostJson {
    val instance: Json = Json {
        ignoreUnknownKeys = true
        isLenient = false
        explicitNulls = false
        encodeDefaults = false
        coerceInputValues = false
        prettyPrint = false
    }
}

fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull

fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.content
