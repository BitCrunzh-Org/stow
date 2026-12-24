package app.stow.helperweb

import app.stow.helperweb.resources.Res
import app.stow.helperweb.resources.role_button
import app.stow.helperweb.resources.role_checkbox
import app.stow.helperweb.resources.role_radio
import app.stow.helperweb.resources.role_switch
import app.stow.helperweb.resources.role_tab
import app.stow.helperweb.resources.role_textbox
import org.jetbrains.compose.resources.StringResource
import kotlin.math.abs

/** A place on the page, in CSS pixels. */
internal data class PageRect(
    val left: Double,
    val top: Double,
    val width: Double,
    val height: Double,
)

/** A control in Compose's hidden copy of the page for screen readers; [role] is its ARIA role. */
internal data class PageControl(
    val rect: PageRect,
    val role: String,
    val name: String,
)

/** The control at the [focused] place; of several, the last, as it lies on top. */
internal fun controlAt(
    focused: PageRect,
    controls: List<PageControl>,
): PageControl? = controls.lastOrNull { it.rect.isAt(focused) }

/**
 * The control that has the focus, whose place Compose gives as [focused]: for a text field that is only the
 * line being typed in, so where no control is just there it is the text field around it.
 */
internal fun focusedControl(
    focused: PageRect,
    controls: List<PageControl>,
): PageControl? =
    controlAt(focused, controls)
        ?: controls.lastOrNull { it.role == "textbox" && focused.isInside(it.rect) }

private fun PageRect.isInside(other: PageRect): Boolean =
    left >= other.left - 1 &&
        top >= other.top - 1 &&
        left + width <= other.left + other.width + 1 &&
        top + height <= other.top + other.height + 1

private fun PageRect.isAt(other: PageRect): Boolean =
    listOf(
        left - other.left,
        top - other.top,
        left + width - (other.left + other.width),
        top + height - (other.top + other.height),
    ).all { abs(it) < 1 }

/** The word for an ARIA role; null for a role without one. */
internal fun roleWord(role: String): StringResource? =
    when (role) {
        // Only a heading that can be pressed gets the focus by Tab, and Compose gives it the role of a heading.
        "button", "heading" -> Res.string.role_button

        "checkbox" -> Res.string.role_checkbox

        "switch" -> Res.string.role_switch

        "radio" -> Res.string.role_radio

        "tab" -> Res.string.role_tab

        "textbox" -> Res.string.role_textbox

        else -> null
    }

/** The name of [control] and then the [roleWord]; null when there is nothing to say. */
internal fun spokenText(
    control: PageControl?,
    roleWord: String?,
): String? =
    control
        ?.name
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
        ?.let { name -> listOfNotNull(name, roleWord).joinToString(", ") }
