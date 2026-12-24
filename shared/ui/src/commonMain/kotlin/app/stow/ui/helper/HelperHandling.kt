package app.stow.ui.helper

import androidx.compose.runtime.Stable
import app.stow.api.helper.HandledRequest
import kotlinx.coroutines.CoroutineScope
import org.jetbrains.compose.resources.StringResource

/**
 * Marks the rows of Attention as Handled (slice 005 AC-23), each by itself and once at a time. A row is named by its
 * tag. It stays until a plan without it comes; what went wrong is held until the same row is tried again.
 */
@Stable
internal class HelperHandling(
    private val page: PageNow,
    private val scope: CoroutineScope,
) {
    private val senders = mutableMapOf<String, SheetSender>()

    private fun sender(row: String) = senders.getOrPut(row) { SheetSender(page, scope) }

    fun problem(row: String): StringResource? = sender(row).problem

    fun mark(
        row: String,
        handled: HandledRequest,
    ) {
        sender(row).send({ page.sendHandled(handled) }, { it.words(isAlone = true) }, onLate = {}, onDone = {})
    }

    /** Forgets the rows that are gone, so that an old problem does not show if one comes back. */
    fun keepOnly(rows: List<String>) {
        senders.keys.retainAll(rows.toSet())
    }

    /** There is no plan any more (AC-5). */
    fun close() = senders.clear()
}
