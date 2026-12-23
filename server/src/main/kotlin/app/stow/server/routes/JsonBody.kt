package app.stow.server.routes

import app.stow.api.StowJson
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.contentLength
import io.ktor.server.request.receiveChannel
import io.ktor.utils.io.readRemaining
import kotlinx.io.readByteArray
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

private const val MAX_BODY_BYTES = 2_048L

/** The small JSON object in the request body, or null when the body is not one or is too big. */
internal suspend fun readJsonObject(call: ApplicationCall): JsonObject? {
    val text = readBoundedBody(call, MAX_BODY_BYTES) ?: return null
    return try {
        Json.parseToJsonElement(text) as? JsonObject
    } catch (ignored: SerializationException) {
        null
    }
}

/** The small request body read as [format] with the shared [StowJson], or null when it is not one or is too big. */
internal suspend fun <T> readBody(
    call: ApplicationCall,
    format: DeserializationStrategy<T>,
): T? {
    val text = readBoundedBody(call, MAX_BODY_BYTES) ?: return null
    return try {
        StowJson.decodeFromString(format, text)
    } catch (ignored: IllegalArgumentException) {
        // SerializationException is one too.
        null
    }
}

/** The text of the string field [key], or null when it is missing or not a string. */
internal fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

/** Whether the field [key] is true; false when it is missing or something else. */
internal fun JsonObject.flag(key: String): Boolean = (get(key) as? JsonPrimitive)?.booleanOrNull == true

/**
 * The body as UTF-8 text, or null when it is over [maxBytes].
 *
 * A declared `Content-Length` over the limit is rejected without reading the
 * body. Otherwise at most one byte more than the limit is read, so a huge or
 * endless body never fills the heap or holds the request open.
 */
internal suspend fun readBoundedBody(
    call: ApplicationCall,
    maxBytes: Long,
): String? {
    val declared = call.request.contentLength()
    if (declared != null && declared > maxBytes) return null
    val bytes = call.receiveChannel().readRemaining(maxBytes + 1).readByteArray()
    return if (bytes.size > maxBytes) null else bytes.decodeToString()
}
