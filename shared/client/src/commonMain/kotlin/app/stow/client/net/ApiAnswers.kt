package app.stow.client.net

import app.stow.api.ResultResponse
import app.stow.api.StowJson
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.io.IOException
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationException

// How [StowApi] turns a server answer into an [ApiResult] (plan 003 `net/StowApi.kt`).

private val CLIENT_ERROR = HttpStatusCode.BadRequest.value until HttpStatusCode.InternalServerError.value

/** Reads the answer of a 2xx response for one route. */
internal typealias BodyReader<T> = suspend (HttpResponse) -> ApiResult<T>

/** 2xx: [read]; 401: Unauthorized; 413: TooLarge; other 4xx: Rejected with the `result` value; else ServerError. */
internal suspend fun <T> answer(
    response: HttpResponse,
    read: BodyReader<T>,
): ApiResult<T> =
    when {
        response.status.isSuccess() -> read(response)
        response.status == HttpStatusCode.Unauthorized -> ApiResult.Unauthorized
        response.status == HttpStatusCode.PayloadTooLarge -> ApiResult.TooLarge
        response.status.value in CLIENT_ERROR -> ApiResult.Rejected(resultCode(response))
        else -> ApiResult.ServerError
    }

/** The fixed `result` value of a 4xx body, or [ApiResult.Rejected.UNREADABLE]. */
private suspend fun resultCode(response: HttpResponse): String =
    readBody(response, ResultResponse.serializer())?.result ?: ApiResult.Rejected.UNREADABLE

/** For routes whose 2xx body has nothing the app uses. */
internal val noBody: BodyReader<Unit> = { ApiResult.Ok(Unit) }

/** For routes whose 2xx body is read with [deserializer]; an unreadable body is a ServerError. */
internal fun <T> parse(deserializer: DeserializationStrategy<T>): BodyReader<T> =
    { response -> readBody(response, deserializer)?.let { ApiResult.Ok(it) } ?: ApiResult.ServerError }

/** The body as [deserializer] reads it with [StowJson], or null when it cannot be read. */
private suspend fun <T> readBody(
    response: HttpResponse,
    deserializer: DeserializationStrategy<T>,
): T? =
    try {
        StowJson.decodeFromString(deserializer, response.bodyAsText())
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: IOException) {
        null
    }

/** Sends [body] as JSON through the client's `StowJson` content negotiation. */
internal inline fun <reified B> HttpRequestBuilder.jsonBody(body: B) {
    contentType(ContentType.Application.Json)
    setBody(body)
}
