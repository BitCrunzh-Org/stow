package app.stow.server.routes

import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.contentLength
import io.ktor.server.request.receiveChannel
import io.ktor.utils.io.readRemaining
import kotlinx.io.readByteArray
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private const val MAX_BODY_BYTES = 2_048L

/** The small JSON object in the request body, or null when the body is not one or is too big. */
internal suspend fun readJsonObject(call: ApplicationCall): JsonObject? {
    val text = readBoundedBody(call) ?: return null
    return try {
        Json.parseToJsonElement(text) as? JsonObject
    } catch (ignored: SerializationException) {
        null
    }
}

/** The text of the string field [key], or null when it is missing or not a string. */
internal fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

/**
 * The body as UTF-8 text, or null when it is over [MAX_BODY_BYTES].
 *
 * A declared `Content-Length` over the limit is rejected without reading the
 * body. Otherwise at most one byte more than the limit is read, so a huge or
 * endless body never fills the heap or holds the request open.
 */
private suspend fun readBoundedBody(call: ApplicationCall): String? {
    val declared = call.request.contentLength()
    if (declared != null && declared > MAX_BODY_BYTES) return null
    val bytes = call.receiveChannel().readRemaining(MAX_BODY_BYTES + 1).readByteArray()
    return if (bytes.size > MAX_BODY_BYTES) null else bytes.decodeToString()
}
