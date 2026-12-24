// detekt leaves its size and naming rules out of commonTest and jvmTest, but does not know wasmJsTest; nor
// does it see that a parameter is used inside js("…").
@file:Suppress("FunctionNaming", "MagicNumber", "TooManyFunctions", "UnusedParameter")
@file:OptIn(ExperimentalWasmJsInterop::class)

package app.stow.helperweb

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * T-1a emoji on the web (spec 005 AC-2, AC-5; `spike.md` finding 3), in a real browser with a stand-in for the
 * server. Compose's own way asks another host for fonts, and tells it and the console which signs are in a task.
 *
 * API (name chosen here): `@Composable internal fun EmojiFonts()` draws nothing. Once the page is shown it reads
 * the ten Noto Color Emoji files (`*.woff2`) with `LocalResourceReader`, always all ten, and gives them to
 * `LocalFontFamilyResolver`. Text already on the page is then drawn again with them, and the page keeps its state.
 * A file that is missing or broken is skipped without a word. `Main` has it inside `PageResources`
 * (`HelperWebSourceTest` in `shared/client`, with the files and their licence).
 */
class EmojiFontsTest {
    /** Pages started; stays 1 while the page keeps its state. */
    private var starts = 0
    private var page: PageScene? = null

    @BeforeTest
    fun standIn() = answerFonts(CIRCLE_FONT)

    @AfterTest
    fun putBack() {
        page?.close()
        restoreFetchAndConsole()
    }

    /** Opens a page that shows only [text]. */
    private fun CoroutineScope.open(text: String): PageScene {
        page?.close()
        return PageScene(this) {
            EmojiFonts()
            remember { starts++ }
            BasicText(text, style = TextStyle(fontSize = 40.sp))
        }.also { page = it }
    }

    @Test
    fun `AC-2 the page is shown before the emoji files come and then shows its emoji and keeps its state`() =
        inPage {
            holdFonts()
            val page = open(RED_CIRCLE)
            page.awaitThat("a page that asks for a font") { it.hasBlack() && fontsAsked().isNotEmpty() }
            assertFalse(page.pixels().hasRed(), "the emoji was there before its font")

            releaseFonts()

            page.awaitThat("the emoji") { it.hasRed() }
            assertEquals(1, starts, "the page was started again and lost its state")
        }

    @Test
    fun `AC-5 the same ten files are read from the page's own folder whatever the page says`() =
        inPage {
            open("Vask").awaitThat("ten files for a page without emoji") { fontsAsked().size == 10 }
            val withoutEmoji = fontsAsked()
            forgetAsked()

            open(RED_CIRCLE).awaitThat("the emoji and ten files") { fontsAsked().size == 10 && it.hasRed() }

            assertEquals(withoutEmoji, fontsAsked())
            assertEquals(10, withoutEmoji.toSet().size, "files: $withoutEmoji")
            assertTrue(withoutEmoji.all { it.startsWith("./") }, "files: $withoutEmoji")
        }

    @Test
    fun `AC-2 a missing and a broken emoji file are skipped in silence`() =
        inPage {
            spoilFirstFonts()
            listenToConsole()

            open(RED_CIRCLE).awaitThat("the emoji from the other files") { fontsAsked().size == 10 && it.hasRed() }

            assertEquals("", written())
        }
}

/** The emoji is a red circle; the box for a sign without a font is black. */
private fun PixelMap.hasRed() = has { it.alpha > 0.9f && it.red > 0.7f && it.green < 0.4f }

private fun PixelMap.hasBlack() = has { it.alpha > 0.5f && it.red < 0.2f }

private fun PixelMap.has(isIt: (Color) -> Boolean) = (0..<width).any { x -> (0..<height).any { y -> isIt(this[x, y]) } }

private const val RED_CIRCLE = "\uD83D\uDD34"

/** The red circle alone, cut out of Noto Color Emoji (SIL Open Font License 1.1, Google Inc.), as woff2. */
private const val CIRCLE_FONT =
    "d09GMgABAAAAAAI8AA8AAAAABFQAAAHnAAEAAAAAAAAAAAAAAAAAAAAAAAAAAAAAIoE2IxocKgZgADAKgRiBHAE2AiQDCgsK" +
        "AAQgBUwHIBckGAobQwMgLgpjY9nkyWacpXdZCNPfzhdn44kRKjkPT/vjO3dmvlZUkhgaFBIdMhjqbmJ3pN7vr+1h3jia6PpV" +
        "spn/j3gjRAtVNJQb9RojFdYZnjKhZ6KNqoZv7zTNU1q9cmps7fCW7my2H2Q2tgG+tPURfmyBRRZ+WpZYmFhuY4TgaggWjihW" +
        "VgF/rhdG4SYAQqBRZEBGC0zC9iagjlaNQK2UmAwCAAGzPkIYQvmwPo1TToellCN6plBG6UkMhBA0CZOrHoXKQxYymjF69ONq" +
        "3LSv1Zr/SqCRfgZI083OIEj351AbFApUFQBK+RMn1JAupZ0AFth5sRPIIIkkmZ/MgKp6+W5VS5/qNwKS9AQ9NCChoI2sEdpo" +
        "AroAQnwbw00IUEA9EgZhMgAFQIg27Q4cW7QRn1FHn9PGernCPurT92zHK/GrthJVnnX3bO53IwrTh0v0KoTLWTdWaKVXYkSH" +
        "Lw011w81Tl074mHWPMMNZk7i9XzeI5lFMycABFLTZo3Hb6nPyEzf+LmAN08fHQa8X2qEvRpSrvkkaiUQPKkrfwKY82YFACDK" +
        "H6Mx11ugaCdAAAAg6SaL0iD0AMtJMz0s1IF0CNOgafapzND6aF2NX0kF1pTTxwKqWxhNLwjS4d9xyiscKiU4vnkFAAA="

/** The addresses of the font files asked for, in order of name. */
private fun fontsAsked(): List<String> = askedText().split('|').filter { it.isNotEmpty() }.sorted()

private fun askedText(): String = js("globalThis.stowFonts.asked.join('|')")

private fun forgetAsked(): Unit = js("{ globalThis.stowFonts.asked = []; }")

private fun written(): String = js("globalThis.stowFonts.written.join('|')")

/** Answers each question for a woff2 file with [font] and notes its address. */
private fun answerFonts(font: String): Unit =
    js(
        """{
        const real = window.fetch;
        const fonts = { asked: [], written: [], answers: [], ready: Promise.resolve() };
        fonts.putBack = [() => { window.fetch = real; }];
        globalThis.stowFonts = fonts;
        window.fetch = async (url, options) => {
            if (!String(url).endsWith('.woff2')) return real.call(window, url, options);
            fonts.asked.push(String(url));
            const special = fonts.answers.shift();
            await fonts.ready;
            return special || new Response(Uint8Array.from(atob(font), c => c.charCodeAt(0)));
        };
    }""",
    )

/** For [written]. Only inside [inPage]: before that, the test runner has its own console in place. */
private fun listenToConsole(): Unit =
    js(
        """{
        const fonts = globalThis.stowFonts;
        for (const name of ['log', 'info', 'warn', 'error', 'debug']) {
            const real = console[name];
            console[name] = (...words) => { fonts.written.push(words.join(' ')); };
            fonts.putBack.push(() => { console[name] = real; });
        }
    }""",
    )

private fun holdFonts(): Unit = js("{ const f = stowFonts; f.ready = new Promise(done => { f.release = done; }); }")

private fun releaseFonts(): Unit = js("globalThis.stowFonts.release()")

/** The first file asked for is not on the server and the second is not a font. */
private fun spoilFirstFonts(): Unit =
    js("{ globalThis.stowFonts.answers = [new Response('', { status: 404 }), new Response('not a font')]; }")

private fun restoreFetchAndConsole(): Unit = js("globalThis.stowFonts.putBack.forEach(putBack => putBack())")
