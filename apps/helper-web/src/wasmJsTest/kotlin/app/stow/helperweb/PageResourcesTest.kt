// detekt leaves its size and naming rules out of commonTest and jvmTest, but does not know wasmJsTest; nor
// does it see that a parameter is used inside js("…").
@file:Suppress("FunctionNaming", "MagicNumber", "UnusedParameter")
@file:OptIn(ExperimentalWasmJsInterop::class, ExperimentalResourceApi::class)

package app.stow.helperweb

import kotlinx.coroutines.await
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.MissingResourceException
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsString
import kotlin.js.Promise
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.milliseconds

/**
 * T-6 the pictures shown leave no trace in the browser (spec 005 AC-5), in a real browser with a stand-in for the
 * server. Compose's own reader (components-resources 1.13.0, `ResourceWebCache`) puts every file it loads in Cache
 * Storage, where the pictograms and type icons of the plan could be read afterwards. It has no switch, but the
 * reader can be replaced through the public `LocalResourceReader`.
 *
 * API (name chosen here): `internal object PageResources : ResourceReader` fetches `./<path>` from the page's own
 * folder with `cache: 'no-store'`, so neither Cache Storage nor the browser's HTTP cache keeps it. `Main` gives it
 * to the whole page with `LocalResourceReader` (checked in `HelperWebSourceTest`).
 */
class PageResourcesTest {
    private val path = "composeResources/app.stow.ui.resources/drawable/pict_dentist_1a.xml"

    @BeforeTest
    fun standIn() = answerFetch()

    @AfterTest
    fun putFetchBack() = restoreFetch()

    @Test
    fun `AC-5 a picture is read from the server and kept nowhere in the browser`() =
        inPage {
            assertEquals("0123456789", PageResources.read(path).decodeToString())

            assertEquals("./$path no-store", fetched())
            assertEquals("", keptFiles().await<JsString>().toString())
        }

    @Test
    fun `AC-5 a part of a file is read and kept nowhere either`() =
        inPage {
            assertEquals("345", PageResources.readPart(path, offset = 3, size = 3).decodeToString())

            assertEquals("./$path no-store", fetched())
            assertEquals("", keptFiles().await<JsString>().toString())
        }

    @Test
    fun `AC-5 a file the server does not have is a missing resource`() =
        inPage {
            listOf(404, 410).forEach { status ->
                assertFailsWith<MissingResourceException>("$status") { PageResources.read("status-$status") }
            }
        }

    /** That the file is then read is not waited for here: the next question comes after seconds. */
    @Test
    fun `AC-5 any other answer than a missing file is not taken for one`() =
        inPage {
            listOf(400, 403, 408, 429, 500, 503).forEach { status ->
                val read = withTimeoutOrNull(100.milliseconds) { runCatching { PageResources.read("status-$status") } }

                assertNull(read, "status $status did not make the reader wait and ask again")
            }
        }
}

/** Answers every fetch with ten digits, or with `<n>` for `status-<n>`, and notes what was asked for and how. */
private fun answerFetch(): Unit =
    js(
        """{
        globalThis.stowRealFetch = window.fetch;
        globalThis.stowFetched = [];
        window.fetch = async (url, options) => {
            globalThis.stowFetched.push(url + ' ' + (options && options.cache));
            return new Response('0123456789', { status: Number(String(url).split('status-')[1] || 200) });
        };
    }""",
    )

private fun restoreFetch(): Unit = js("{ window.fetch = globalThis.stowRealFetch; }")

private fun fetched(): String = js("globalThis.stowFetched.join('|')")

/** The addresses of all pictures in Cache Storage. */
private fun keptFiles(): Promise<JsString> =
    js(
        """(async () => {
        const kept = [];
        for (const name of await caches.keys()) {
            for (const request of await (await caches.open(name)).keys()) kept.push(request.url);
        }
        return kept.filter(url => url.includes('/drawable/')).join('|');
    })()""",
    )
