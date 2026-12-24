@file:OptIn(ExperimentalResourceApi::class)

package app.stow.helperweb

import androidx.compose.runtime.Composable
import androidx.compose.runtime.InternalComposeApi
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalFontFamilyResolver
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.platform.Font
import androidx.compose.ui.text.platform.WebUnresolvedSymbolsRegistry
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.LocalResourceReader
import org.jetbrains.compose.resources.ResourceReader

private const val EMOJI_PARTS = 10

/**
 * Noto Color Emoji, which its makers hand out in ten parts; source and licence are in `NOTICE` and beside the
 * files in `resources/emoji`.
 */
private val EMOJI_FILES = List(EMOJI_PARTS) { "emoji/$it.woff2" }

/**
 * The emoji of the page's texts, from our own server (spec 005 AC-2). It draws nothing itself. The page is shown
 * first; text already on it is drawn again as the files come. All the files are always read, as reading only those a
 * text needs would tell the server which emoji are in the plan (AC-5).
 */
@Composable
internal fun EmojiFonts() {
    val reader = LocalResourceReader.current
    val fonts = LocalFontFamilyResolver.current
    LaunchedEffect(reader, fonts) {
        withFrameNanos { }
        EMOJI_FILES.forEach { file -> launch { addFont(file, reader, fonts) } }
    }
}

/** A [file] that is missing or broken is skipped in silence: its emoji stay empty boxes. */
@Suppress("TooGenericExceptionCaught", "SwallowedException") // Compose does not say what a broken font throws.
private suspend fun addFont(
    file: String,
    reader: ResourceReader,
    fonts: FontFamily.Resolver,
) {
    try {
        fonts.preload(FontFamily(Font(file, reader.read(file))))
    } catch (e: Exception) {
        currentCoroutineContext().ensureActive()
        return
    }
    drawTextsAgain()
}

/**
 * Compose has no public call that draws text again with a new fallback font. This is the one its own font download
 * uses, which we cannot use: it asks for the files by the emoji in the text and writes those to the console.
 */
@OptIn(InternalComposeApi::class)
private fun drawTextsAgain() = WebUnresolvedSymbolsRegistry.onNewFontInstalled()
