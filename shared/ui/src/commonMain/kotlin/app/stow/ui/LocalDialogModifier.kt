package app.stow.ui

import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier

/**
 * What an app puts around the controls of every dialog; empty unless the app gives one. A dialog is a page of
 * its own to Compose, so what is around the page does not reach into it. The helper's web app follows the
 * keyboard focus with it (spec 005 AC-44). Every dialog here has it as its `modifier`, or first on its outermost
 * layout.
 */
val LocalDialogModifier: ProvidableCompositionLocal<Modifier> = staticCompositionLocalOf { Modifier }
