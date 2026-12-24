package app.stow.client.views

import app.stow.client.helpers.HelpersState
import app.stow.client.helpers.hasSettledHelper
import app.stow.domain.IfNotDone
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import app.stow.domain.helper.Permission

/** The helper a task form is about (slice 005 AC-42): none, or one who may not or may get alerts. */
enum class FormHelper { NONE, NO_ALERTS, ALERTED }

/** A connected helper with these permissions, as the task form sees them. */
fun List<Permission>.formHelper(): FormHelper =
    when (Permission.GET_ALERTS) {
        in this -> FormHelper.ALERTED
        else -> FormHelper.NO_ALERTS
    }

/** The user's helper for the task form, also during a pause; one who waits for the user's answer is not yet one. */
val HelpersState.formHelper: FormHelper
    get() =
        now
            ?.helper
            ?.takeIf { hasSettledHelper }
            ?.permissions
            ?.formHelper() ?: FormHelper.NONE

/** What the task form shows about the helper (slice 005 AC-42); an empty list means that the field does not show. */
data class HelperFields(
    /** The waits in minutes to choose from beside off, shortest first. */
    val alertWaits: List<Int>,
    val ifNotDone: List<IfNotDone>,
    /** Say that the helper is told nothing of a private task (AC-19). */
    val privateNote: Boolean,
    /** The alert is suggested, as the title is medicine. */
    val suggested: Boolean,
    /** Say that the helper may not get alerts now. */
    val noAlertsNote: Boolean = false,
)

/**
 * The helper fields of this form. A private task offers nothing new, as without a helper, but what is set already
 * always shows, so that it can be turned off.
 */
fun TaskForm.helperFields(helper: FormHelper): HelperFields {
    if (scope == FormScope.ONCE) return HelperFields(emptyList(), emptyList(), privateNote = false, suggested = false)
    val isOffered = helper != FormHelper.NONE && !private
    val hasTime = timeMode == TimeMode.FIXED_TIME
    val alertWaits = alertWaits(isOffered)
    val ifNotDone = ifNotDoneChoices(isOffered)
    val tellsHelper = alertWaits.isNotEmpty() || IfNotDone.TELL_HELPER in ifNotDone
    return HelperFields(
        alertWaits = alertWaits,
        ifNotDone = ifNotDone,
        privateNote = private && helper != FormHelper.NONE && (hasTime || ifNotDone.isNotEmpty()),
        suggested = isOffered && hasTime && MEDICINE.containsMatchIn(title),
        noAlertsNote = isOffered && helper == FormHelper.NO_ALERTS && tellsHelper,
    )
}

/** A task open for the day has no time to be late for. */
private fun TaskForm.alertWaits(isOffered: Boolean): List<Int> =
    when {
        timeMode != TimeMode.FIXED_TIME -> emptyList()
        !isOffered && alertHelperAfterMinutes == null -> emptyList()
        else -> (WAITS + listOfNotNull(alertHelperAfterMinutes)).distinct().sorted()
    }

/** Stow asks afterwards about appointments only, so another task has choices only while something is set. */
private fun TaskForm.ifNotDoneChoices(isOffered: Boolean): List<IfNotDone> =
    when {
        type != TaskType.APPOINTMENT && ifNotDone == IfNotDone.NOTHING -> emptyList()
        isOffered || ifNotDone == IfNotDone.TELL_HELPER -> IfNotDone.entries
        else -> IfNotDone.entries - IfNotDone.TELL_HELPER
    }

/** The waits to choose from, in minutes. */
@Suppress("MagicNumber") // the list says what they are
private val WAITS = listOf(15, 30, 60, 120)

/** A word that is or ends with "medicin" or "medicinen". */
private val MEDICINE = Regex("medicin(en)?(?!\\p{L})", RegexOption.IGNORE_CASE)
