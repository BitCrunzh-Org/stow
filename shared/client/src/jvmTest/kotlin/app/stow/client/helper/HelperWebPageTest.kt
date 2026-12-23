package app.stow.client.helper

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Slice 005 T-5 (AC-3; `spike.md` finding 4): a browser that cannot run the app gets a plain Danish page. The
 * page's own files are opened in headless Chrome under the server's content security policy, with a stand-in for
 * the built app (`helper-web.js`) that only notes that it was started.
 *
 * Contract: the page itself decides, with a script file beside `index.html`, before the app starts. When the
 * browser can run the app it starts `helper-web.js` and hides the plain page; else, or without JavaScript, the
 * plain page shows and the app is not started.
 *
 * Browser versions: the lowest that have all the built app uses, from MDN's browser-compat-data (read
 * 2026-12-23): Wasm garbage collection (Chrome 119, Firefox 120, Safari 18.2) and Wasm tail calls (Chrome 112,
 * Firefox 121, Safari 18.2). `wasm-dis` on the production build shows both in use; so Firefox 120 is too old.
 *
 * Needs Chrome, as the Wasm tests do: `CHROME_BIN`, else a usual place.
 */
class HelperWebPageTest {
    private var oldBrowser = ""
    private var frameAttributes = ""
    private val profile: File = Files.createTempDirectory("stow-chrome").toFile()
    private val server =
        HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0).apply {
            createContext("/", ::answer)
            start()
        }

    @AfterTest
    fun stop() {
        server.stop(0)
        profile.deleteRecursively()
    }

    @Test
    fun `AC-3 a browser that can run the app starts it and shows no plain page`() {
        val seen = open()

        assertTrue(seen.started, "the app was not started; found ${seen.found}; the page shows: ${seen.text}")
        assertFalse("Firefox" in seen.text, "the plain page still shows: ${seen.text}")
    }

    @Test
    fun `AC-3 a browser without WebAssembly gets the plain page`() {
        oldBrowser = "delete globalThis.WebAssembly;"

        assertPlainPage(open())
    }

    @Test
    fun `AC-3 a browser without Wasm garbage collection gets the plain page`() {
        oldBrowser = refusingWasm("true")

        assertPlainPage(open())
    }

    @Test
    fun `AC-3 a browser without Wasm tail calls gets the plain page`() {
        // Firefox 120: garbage collection, but no return_call (0x12), which the built app uses.
        oldBrowser = refusingWasm("new Uint8Array(bytes.buffer ?? bytes).includes(0x12)")

        assertPlainPage(open())
    }

    @Test
    fun `AC-3 a browser without WebGL gets the plain page`() {
        val seen = open("--disable-3d-apis")

        assertTrue("WebGL 2: none" in seen.found, "this browser has WebGL: ${seen.found}")
        assertPlainPage(seen)
    }

    @Test
    fun `AC-3 a browser with JavaScript off gets the plain page`() {
        frameAttributes = "sandbox='allow-same-origin'"

        assertPlainPage(open())
    }

    private fun assertPlainPage(seen: Seen) {
        assertFalse(seen.started, "the app was started")
        listOf("""Chrome\D{0,30}119\b""", """Firefox\D{0,30}121\b""", """Safari\D{0,30}18[.,]2\b""").forEach {
            assertTrue(Regex(it).containsMatchIn(seen.text), "no $it in: ${seen.text}")
        }
        assertTrue(Regex("""\b(kan|virker|browser(e|en)?)\b""").containsMatchIn(seen.text), "not Danish: ${seen.text}")
        assertEquals("da", seen.language)
    }

    // ---- The browser ----

    private class Seen(
        val started: Boolean,
        val language: String,
        /** What the browser has, to explain a failure. */
        val found: String,
        val text: String,
    )

    /**
     * Opens the page in a frame of `/outer.html`, which writes down what a person sees in it. Without a GPU, as on
     * CI, Chrome has WebGL only with `--enable-unsafe-swiftshader`; `--disable-3d-apis` still switches it off.
     */
    private fun open(vararg flags: String): Seen {
        val address = "http://127.0.0.1:${server.address.port}/outer.html"
        val command =
            listOf(chrome(), "--headless", "--no-sandbox", "--user-data-dir=$profile", "--virtual-time-budget=5000") +
                "--enable-unsafe-swiftshader" + flags + listOf("--dump-dom", address)
        val out = File(profile, "dom.html")
        val process =
            ProcessBuilder(command).redirectOutput(out).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        if (!process.waitFor(1, TimeUnit.MINUTES)) {
            process.destroyForcibly()
            error("Chrome did not finish")
        }
        val dom = out.readText()
        val seen =
            Regex("""<pre id="seen">(\w+)\|(\w*)\|([^|]*)\|([\s\S]*?)</pre>""").find(dom) ?: error("Not opened: $dom")
        val parts = seen.groupValues
        return Seen(started = parts[1].toBoolean(), language = parts[2], found = parts[3], text = parts[4])
    }

    private fun chrome(): String =
        System.getenv("CHROME_BIN")
            ?: listOf(
                "/usr/bin/google-chrome",
                "/usr/bin/chromium",
                "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
            ).firstOrNull { File(it).canExecute() }
            ?: error("Chrome not found: set CHROME_BIN")

    // ---- The server ----

    private fun answer(exchange: HttpExchange) {
        val name = exchange.requestURI.path.removePrefix("/helper/")
        val file = File(HelperWebFolder.resources, name.ifEmpty { "index.html" })
        val body =
            when {
                name == "/outer.html" -> outerPage()
                name == "old-browser.js" -> oldBrowser
                name == "helper-web.js" -> "document.documentElement.dataset.started = 'yes';"
                name.isEmpty() -> file.readText().replaceFirst("<head>", "<head><script src='old-browser.js'></script>")
                file.isFile -> file.readText()
                else -> null
            }
        val type = mapOf("js" to "text/javascript", "css" to "text/css")[name.substringAfterLast('.')] ?: "text/html"
        exchange.responseHeaders.add("Content-Type", "$type; charset=utf-8")
        if (name != "/outer.html") exchange.responseHeaders.add("Content-Security-Policy", POLICY)
        val bytes = body.orEmpty().toByteArray()
        exchange.sendResponseHeaders(if (body == null) 404 else 200, if (bytes.isEmpty()) -1 else bytes.size.toLong())
        exchange.responseBody.use { if (bytes.isNotEmpty()) it.write(bytes) }
    }

    /** Looks 3 s after the page and its scripts have loaded, so a slow machine does not look too early. */
    private fun outerPage() =
        """<!DOCTYPE html><iframe $frameAttributes src="/helper/" width="1000" height="800"></iframe>
        <pre id="seen"></pre><script>document.querySelector('iframe').onload = () => setTimeout(() => {
            const page = frames[0].document;
            const root = page.documentElement;
            const canvas = document.createElement('canvas');
            let webGl = 'none';
            canvas.addEventListener('webglcontextcreationerror', (event) => webGl += ', ' + event.statusMessage);
            if (canvas.getContext('webgl2')) webGl = 'yes';
            const found = 'Wasm: ' + typeof frames[0].WebAssembly + ', WebGL 2: ' + webGl +
                ', page class: "' + root.className + '", ' + navigator.userAgent;
            document.getElementById('seen').textContent =
                [root.dataset.started === 'yes', root.lang, found, page.body.innerText].join('|');
        }, 3000);</script>"""

    /** A browser whose WebAssembly does not know what the module [bytes] uses when [condition] holds. */
    private fun refusingWasm(condition: String) =
        """
        const refuses = (bytes) => $condition;
        const { validate, compile, instantiate, Module, CompileError } = WebAssembly;
        const check = (bytes) => { if (refuses(bytes)) throw new CompileError('unknown'); };
        WebAssembly.validate = (bytes) => !refuses(bytes) && validate(bytes);
        WebAssembly.compile = async (bytes) => { check(bytes); return compile(bytes); };
        WebAssembly.instantiate = async (bytes, ...more) => { check(bytes); return instantiate(bytes, ...more); };
        WebAssembly.Module = function (bytes) { check(bytes); return new Module(bytes); };
        """

    private companion object {
        /** As `HelperWebRoute` sends it, but without `frame-ancestors`, as the test looks through a frame. */
        const val POLICY =
            "default-src 'self'; script-src 'self' 'wasm-unsafe-eval'; style-src 'self' 'unsafe-inline'; " +
                "img-src 'self' data:; object-src 'none'; base-uri 'none'; form-action 'none'"
    }
}
