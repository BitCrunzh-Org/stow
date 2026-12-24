package app.stow.client.net

import app.stow.api.StowJson
import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.request
import io.ktor.client.request.url
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpMethod
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.io.IOException

// What the phone's [StowApi] and the web app's `HelperApi` share: the client's set-up and one request.

internal const val REQUEST_TIMEOUT_MILLIS = 30_000L
private const val CONNECT_TIMEOUT_MILLIS = 10_000L

/** The Ktor client for the Stow server. No logging plugin is installed: it logs no bodies or headers (AC-45). */
internal fun stowHttpClient(
    engine: HttpClientEngine,
    requestTimeoutMillis: Long = REQUEST_TIMEOUT_MILLIS,
): HttpClient =
    HttpClient(engine) {
        expectSuccess = false
        install(ContentNegotiation) { json(StowJson) }
        // Without this a hung connection never returns and the send queue stalls (AC-14, AC-15).
        install(HttpTimeout) {
            this.requestTimeoutMillis = requestTimeoutMillis
            connectTimeoutMillis = CONNECT_TIMEOUT_MILLIS
            socketTimeoutMillis = requestTimeoutMillis
        }
    }

/**
 * Sends one request and reads its answer; a missing answer is a [ApiResult.NetworkError], never an exception.
 * [readFirst] may take an answer of any status that means something of its own on this route; null leaves it to
 * the usual reading.
 */
internal suspend fun <T> HttpClient.send(
    method: HttpMethod,
    address: String,
    read: BodyReader<T>,
    readFirst: suspend (HttpResponse) -> ApiResult<T>? = { null },
    configure: HttpRequestBuilder.() -> Unit,
): ApiResult<T> =
    try {
        val response =
            request {
                this.method = method
                url(address)
                configure()
            }
        readFirst(response) ?: answer(response, read)
    } catch (e: CancellationException) {
        throw e
    } catch (_: HttpRequestTimeoutException) {
        ApiResult.NetworkError
    } catch (_: IOException) {
        ApiResult.NetworkError
    }
