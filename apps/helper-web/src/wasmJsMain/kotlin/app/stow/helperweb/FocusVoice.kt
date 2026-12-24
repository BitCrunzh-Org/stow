@file:OptIn(ExperimentalWasmJsInterop::class)

package app.stow.helperweb

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusTargetModifierNode
import androidx.compose.ui.focus.Focusability
import androidx.compose.ui.focus.getFocusedRect
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.node.requireLayoutCoordinates
import app.stow.ui.LocalDialogModifier
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.JsAny
import kotlin.time.Duration.Companion.milliseconds

/**
 * [content], the whole page, with the control that Tab or Shift+Tab moves to said aloud by screen readers
 * (spec 005 AC-44). Compose for Web draws on a canvas and tells the browser nothing when the focus moves, so
 * the control is looked up by its place in Compose's hidden copy of the page. A dialog is a page of its own to
 * Compose, so each dialog gets the same through [LocalDialogModifier].
 */
@Composable
internal fun FocusVoice(content: @Composable () -> Unit) {
    Box(FocusVoiceElement) {
        CompositionLocalProvider(LocalDialogModifier provides FocusVoiceElement, content = content)
    }
}

private data object FocusVoiceElement : ModifierNodeElement<FocusVoiceNode>() {
    override fun create() = FocusVoiceNode()

    override fun update(node: FocusVoiceNode) = Unit
}

private class FocusVoiceNode : DelegatingNode() {
    /** Never has the focus itself; it knows where under it the focus is. */
    private val page = delegate(FocusTargetModifierNode(Focusability.Never))
    private var listener: JsAny? = null
    private var saying: Job? = null

    override fun onAttach() {
        prepareToSay()
        attached += this
        listener =
            onTabReleased {
                saying?.cancel()
                // The page behind a dialog keeps its own focus, which is not where the user is.
                if (attached.last() === this) saying = coroutineScope.launch { sayFocused() }
            }
    }

    override fun onDetach() {
        listener?.let(::removeTabListener)
        listener = null
        attached -= this
    }

    private suspend fun sayFocused() {
        val control = settledControl() ?: return
        spokenText(control, roleWord(control.role)?.let { getString(it) })?.let(::say)
    }

    /**
     * The focused control, looked up once its place has been still from one look to the next. The page may
     * scroll to the control, and the hidden copy follows a moment after; a look before that could find
     * another control at the same place.
     */
    private suspend fun settledControl(): PageControl? {
        var place = focusedRect()
        repeat(LOOKS) {
            delay(LOOK_EVERY)
            val before = place
            place = focusedRect()
            place?.takeIf { it == before }?.let { focusedControl(it, controlsOnPage()) }?.let { return it }
        }
        return null
    }

    private fun focusedRect(): PageRect? {
        val density = requireDensity().density.toDouble()
        // Compose gives the place from this node's corner, which in a dialog is not the page's.
        val corner = requireLayoutCoordinates().localToRoot(Offset.Zero)
        return page.getFocusedRect()?.translate(corner)?.let {
            PageRect(it.left / density, it.top / density, it.width / density, it.height / density)
        }
    }

    private companion object {
        /** The page and the open dialogs, the one on top last. */
        val attached = mutableListOf<FocusVoiceNode>()

        /** Well over the 100 ms Compose lets the page be still before it brings the hidden copy up to date. */
        val LOOK_EVERY = 200.milliseconds
        const val LOOKS = 8
    }
}

/** Calls [then] each time Tab is released, also with Shift; returns the listener for [removeTabListener]. */
@Suppress("UnusedParameter") // used in js("…")
private fun onTabReleased(then: () -> Unit): JsAny =
    js(
        """{
        const listener = (event) => { if (event.key === 'Tab') then(); };
        document.addEventListener('keyup', listener, true);
        return listener;
    }""",
    )

@Suppress("UnusedParameter") // used in js("…")
private fun removeTabListener(listener: JsAny): Unit = js("document.removeEventListener('keyup', listener, true)")
