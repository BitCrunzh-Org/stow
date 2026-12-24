@file:OptIn(
    ExperimentalResourceApi::class,
    ExperimentalTime::class,
    ExperimentalWasmJsInterop::class,
    InternalComposeUiApi::class,
)

package app.stow.helperweb

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.promise
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.LocalResourceReader
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.js.Promise
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime

/**
 * [content] drawn by Compose without `ComposeViewport`, which needs WebGL and so more than a plain headless Chrome.
 * One pixel is one CSS pixel. The hidden copy for screen readers is not made here.
 */
internal class PageScene(
    scope: CoroutineScope,
    content: @Composable () -> Unit,
) {
    private var drawn = 0
    private val scene =
        ImageComposeScene(SIDE, SIDE, coroutineContext = scope.coroutineContext) {
            CompositionLocalProvider(LocalResourceReader provides PageResources, content = content)
        }

    /** The page as it looks now. */
    fun pixels(): PixelMap = scene.render(FRAME * drawn++).toComposeImageBitmap().toPixelMap()

    /** Tab pressed, as Compose hears it, and released, as the browser's page hears it. */
    fun pressTab() {
        scene.sendKeyEvent(KeyEvent(Key.Tab, KeyEventType.KeyDown))
        scene.sendKeyEvent(KeyEvent(Key.Tab, KeyEventType.KeyUp))
        releaseTab()
    }

    /** Draws the page again and again until [isSo]. */
    suspend fun awaitThat(
        what: String,
        isSo: (PixelMap) -> Boolean,
    ) {
        assertNotNull(withTimeoutOrNull(LONGEST_WAIT) { while (!isSo(pixels())) delay(LOOK_AGAIN) }, "not seen: $what")
    }

    fun close() = scene.close()

    private companion object {
        const val SIDE = 200
        val FRAME = 16.milliseconds
        val LONGEST_WAIT = 1.7.seconds // the browser's test runner gives up after 2 seconds
        val LOOK_AGAIN = 20.milliseconds
    }
}

/** Runs [test] in the browser; its test runner waits for the promise. */
internal fun inPage(test: suspend CoroutineScope.() -> Unit): Promise<JsAny?> =
    MainScope().promise {
        test()
        null
    }

private fun releaseTab(): Unit = js("document.dispatchEvent(new KeyboardEvent('keyup', { key: 'Tab' }))")
