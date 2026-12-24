@file:OptIn(ExperimentalWasmJsInterop::class, ExperimentalResourceApi::class)

package app.stow.helperweb

import kotlinx.coroutines.await
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.MissingResourceException
import org.jetbrains.compose.resources.ResourceReader
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.Promise
import kotlin.time.Duration.Companion.seconds

/**
 * Reads the page's texts and pictures from its own folder on the server and leaves nothing in the browser. Compose's
 * own reader puts each file in the browser's cache storage, where the names of the pictograms would tell what is in
 * the plan (spec 005 AC-5).
 */
internal object PageResources : ResourceReader {
    /** How long to wait before asking again for a file while the server cannot be reached. */
    private val RETRY_EVERY = 5.seconds

    /** The files read in parts, in memory: those of the texts, which are the same for everyone. */
    private val readInParts = mutableMapOf<String, ByteArray>()
    private val readingPart = Mutex()

    /** Waits while the server cannot be reached: a picture is then missing for a while, and the page goes on. */
    override suspend fun read(path: String): ByteArray {
        while (true) {
            val file = fetchFile("./$path").await<FetchedFile>()
            when {
                file.isRead -> return ByteArray(file.size) { file.byteAt(it) }
                file.isMissing -> throw MissingResourceException(path)
            }
            delay(RETRY_EVERY)
        }
    }

    /** Each text is a part of one file, which is fetched once. */
    override suspend fun readPart(
        path: String,
        offset: Long,
        size: Long,
    ): ByteArray {
        val file = readingPart.withLock { readInParts.getOrPut(path) { read(path) } }
        return file.copyOfRange(offset.toInt(), (offset + size).toInt())
    }

    override fun getUri(path: String): String = addressOf("./$path")
}

/** The answer for one file: read, missing on the server, or neither when the server did not answer as it should. */
private external interface FetchedFile : JsAny {
    val isRead: Boolean
    val isMissing: Boolean
    val size: Int

    fun byteAt(index: Int): Byte
}

/** `no-store` keeps the file out of the browser's own cache too. */
@Suppress("UnusedParameter") // used in js("…")
private fun fetchFile(address: String): Promise<FetchedFile> =
    js(
        """(async () => {
        const nothing = { isRead: false, isMissing: false, size: 0, byteAt: () => 0 };
        try {
            const answer = await fetch(address, { cache: 'no-store' });
            if (!answer.ok) return { ...nothing, isMissing: [404, 410].includes(answer.status) };
            const bytes = new Int8Array(await answer.arrayBuffer());
            return { ...nothing, isRead: true, size: bytes.length, byteAt: (index) => bytes[index] };
        } catch (e) {
            return nothing;
        }
    })()""",
    )

@Suppress("UnusedParameter") // used in js("…")
private fun addressOf(relative: String): String = js("new URL(relative, location.href).href")
