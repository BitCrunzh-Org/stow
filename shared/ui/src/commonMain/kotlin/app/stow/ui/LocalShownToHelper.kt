package app.stow.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.key
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier

/**
 * Whether Next, Today and Week are shown to the helper as "Brugerens visning" (spec 005 AC-25). Then what changes
 * something or opens a task is left out of them, and they do not scroll, as the page they are on does. False on the
 * user's phone.
 */
internal val LocalShownToHelper: ProvidableCompositionLocal<Boolean> = staticCompositionLocalOf { false }

/** Scrolls on the phone, from the top again when [page] changes; not when shown to the helper. */
@Composable
internal fun Modifier.scrollsForUser(page: Any? = null): Modifier =
    if (LocalShownToHelper.current) {
        this
    } else {
        verticalScroll(key(page) { rememberScrollState() })
    }

/** Takes the room that is left on the phone's screen; its own height on the helper's page, which has no end. */
@Composable
internal fun ColumnScope.restOfScreen(): Modifier = if (LocalShownToHelper.current) Modifier else Modifier.weight(1f)

/** Can be pressed on the phone; not when shown to the helper. */
@Composable
internal fun Modifier.clickableForUser(
    enabled: Boolean = true,
    onClick: () -> Unit,
): Modifier = if (LocalShownToHelper.current) this else clickable(enabled = enabled, onClick = onClick)
