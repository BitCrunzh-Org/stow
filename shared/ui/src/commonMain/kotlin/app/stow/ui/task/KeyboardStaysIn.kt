package app.stow.ui.task

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusTarget
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager

/**
 * [content] over a page, with the keyboard (spec 005 AC-44): it takes the focus when it opens, Tab and
 * Shift+Tab go round in it, and Escape calls [onEscape].
 *
 * The focus starts on a box around [content] and not on a control, so no on-screen keyboard pops up on a
 * phone (spec 004 AC-18); a control in [content] may ask for it. It comes back there when the focused control
 * goes away, as "More" does when pressed, since Tab and Escape would otherwise go to the page.
 *
 * Tab is taken before the focused control sees it, as a text field of several lines would type it. While
 * another of these lies over [content] ([covered]), Tab is left to that one.
 */
@Composable
internal fun KeyboardStaysIn(
    onEscape: () -> Unit,
    covered: Boolean = false,
    content: @Composable () -> Unit,
) {
    val round = remember { FocusRound() }
    val focusManager = LocalFocusManager.current
    Box(
        Modifier
            .fillMaxSize()
            .onPreviewKeyEvent { event ->
                val tab = !covered && event.isPlainTab() && event.type == KeyEventType.KeyDown
                if (tab) round.step(event.isShiftPressed, focusManager)
                tab
            }.onKeyEvent { event ->
                val escape = event.key == Key.Escape && event.type == KeyEventType.KeyDown
                if (escape) onEscape()
                escape
            }.onFocusChanged { round.hasFocus = it.hasFocus }
            .focusProperties { onExit = { cancelFocusChange() } }
            .focusGroup(),
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .focusRequester(round.start)
                .onFocusChanged { round.onStart = it.isFocused }
                .focusTarget(),
        ) { content() }
        Box(
            Modifier
                .focusRequester(round.end)
                .onFocusChanged { round.onEnd = it.isFocused }
                .focusTarget(),
        )
    }
    LaunchedEffect(round.hasFocus) {
        if (!round.hasFocus) round.start.requestFocus()
    }
}

/**
 * Tab from the last control to the first and Shift+Tab the other way. [start] and [end] lie before and after
 * the controls, are not controls themselves, and are stepped over. Left to itself, the browser would take
 * Tab out of the page at the last control.
 */
private class FocusRound {
    val start = FocusRequester()
    val end = FocusRequester()
    var hasFocus by mutableStateOf(false)
    var onStart = false
    var onEnd = false

    fun step(
        back: Boolean,
        focusManager: FocusManager,
    ) {
        val direction = if (back) FocusDirection.Previous else FocusDirection.Next
        focusManager.moveFocus(direction)
        if (onStart || onEnd) {
            (if (back) end else start).requestFocus()
            focusManager.moveFocus(direction)
        }
    }
}

private fun KeyEvent.isPlainTab() = key == Key.Tab && !isCtrlPressed && !isAltPressed && !isMetaPressed
