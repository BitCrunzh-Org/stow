package app.stow.ui.helper

import androidx.compose.ui.focus.FocusRequester

/**
 * Where the keyboard goes in Attention when the button with the focus is gone, and after what a button opened over the
 * page is closed (AC-44). A button that is gone gives it to Handled of its row, else of the row that took its place,
 * else of the one before, else to the [heading]. Rows and buttons are named by their tags.
 */
internal class HelperAttentionFocus {
    val heading = FocusFromCode()
    private val buttons = mutableMapOf<String, FocusRequester>()

    /** The rows on the page, and whether each has the answers. */
    private var shown = emptyMap<String, Boolean>()

    /** The button with the focus and its row. While something is open over the page, where the focus comes back. */
    private var place: Place? = null
    private var isAway = false

    fun button(tag: String): FocusRequester = buttons.getOrPut(tag) { FocusRequester() }

    fun onButton(
        row: String,
        tag: String,
        isFocused: Boolean,
    ) {
        if (isAway) return
        if (isFocused) {
            place = Place(row, tag)
        } else if (place?.tag == tag) {
            place = null
        }
    }

    /** The button [tag] of [row] has opened something over the page. */
    fun leave(
        row: String,
        tag: String,
    ) {
        place = Place(row, tag)
        isAway = true
    }

    /** Nothing is open over the page any more. */
    fun comeBack() {
        if (!isAway) return
        isAway = false
        request()
    }

    /** What moves the focus on once only [rows] are left; null when it can stay where it is. */
    fun whenOnly(rows: Map<String, Boolean>): (() -> Unit)? {
        val from = place?.takeIf { it.row in shown && !it.isIn(rows) } ?: return null
        val order = shown.keys.toList()
        val index = order.indexOf(from.row)
        val next =
            order.drop(index).firstOrNull { it in rows } ?: order.take(index).lastOrNull { it in rows }
        return {
            place = next?.let { Place(it, HelperTags.handled(it)) }
            if (!isAway) request()
        }
    }

    /** Only [rows] are on the page now. */
    fun show(rows: Map<String, Boolean>) {
        shown = rows
        buttons.keys.retainAll { tag -> rows.keys.any { tag.startsWith(it) } }
        if (place?.isIn(rows) == false) place = null
    }

    private fun request() {
        val tag = place?.tag
        if (tag != null) button(tag).requestFocus() else heading.request()
    }

    private data class Place(
        val row: String,
        val tag: String,
    ) {
        fun isIn(rows: Map<String, Boolean>): Boolean = rows[row]?.let { it || tag == HelperTags.handled(row) } ?: false
    }
}
