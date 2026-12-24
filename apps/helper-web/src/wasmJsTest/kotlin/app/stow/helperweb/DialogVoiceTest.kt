// detekt leaves its size and naming rules out of commonTest and jvmTest, but does not know wasmJsTest.
@file:Suppress("FunctionNaming", "MagicNumber")
@file:OptIn(ExperimentalWasmJsInterop::class)

package app.stow.helperweb

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.roundToIntRect
import androidx.compose.ui.window.Dialog
import app.stow.ui.LocalDialogModifier
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test

/**
 * T-1a Tab inside a dialog (spec 005 AC-44), in a real browser, with Compose's real focus and a stand-in for
 * its hidden copy (as in [PageVoiceTest]). A dialog
 * is a page of its own to Compose, so a [FocusVoice] around the page does not know the focus in it.
 *
 * API: [FocusVoice] gives its content a `LocalDialogModifier` (`shared/ui`, see `DialogModifierTest` there) that
 * does for a dialog what `FocusVoice` does for the page. `Main` needs nothing more.
 */
class DialogVoiceTest {
    private val places = mutableMapOf<String, Rect>()

    @BeforeTest
    @AfterTest
    fun takeCopyAway() = removeCopy()

    @Composable
    private fun Button(name: String) =
        BasicText(
            name,
            Modifier.onGloballyPositioned { places[name] = it.boundsInRoot() }.clickable(onClick = {}).padding(8.dp),
        )

    /** [name] in the hidden copy, as a link: the word for a button is in a file that the test page does not have. */
    private fun copyOf(name: String): String {
        val place = places.getValue(name).roundToIntRect()
        return place(place.left, place.top, place.width, place.height, "role='link'", name)
    }

    @Test
    fun `AC-44 the control Tab moves to in a dialog is said`() =
        inPage {
            val page =
                PageScene(this) {
                    FocusVoice {
                        Button("Gem opgaven")
                        Dialog(onDismissRequest = {}) {
                            Column(LocalDialogModifier.current) {
                                Button("Annuller")
                                Button("Ryd")
                            }
                        }
                    }
                }
            page.awaitThat("the dialog") { places.size == 3 }
            val inDialog = copyOf("Annuller") + copyOf("Ryd")
            addCopy(copyOf("Gem opgaven") + place(0, 0, 200, 200, "aria-modal='true'", inDialog))
            say("")

            page.pressTab()

            page.awaitThat("Annuller said") { liveText().startsWith("Annuller") }
            page.close()
        }
}
