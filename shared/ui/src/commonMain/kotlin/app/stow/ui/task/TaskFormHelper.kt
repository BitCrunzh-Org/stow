package app.stow.ui.task

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.client.views.HelperFields
import app.stow.client.views.TaskForm
import app.stow.domain.IfNotDone
import app.stow.ui.resources.Res
import app.stow.ui.resources.task_form_alert_helper
import app.stow.ui.resources.task_form_alert_hours
import app.stow.ui.resources.task_form_alert_minutes
import app.stow.ui.resources.task_form_alert_off
import app.stow.ui.resources.task_form_alert_suggested
import app.stow.ui.resources.task_form_if_not_done
import app.stow.ui.resources.task_form_if_not_done_follow_up
import app.stow.ui.resources.task_form_if_not_done_nothing
import app.stow.ui.resources.task_form_if_not_done_tell_helper
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

private const val MINUTES_PER_HOUR = 60

/** "Alert helper if late" (spec 005 AC-42): off, or how long to wait after the task's time. */
@Composable
internal fun AlertField(
    form: TaskForm,
    fields: HelperFields,
    look: TaskFormLook,
    change: (TaskForm) -> Unit,
) {
    if (fields.alertWaits.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        HelperChoices(
            label = Res.string.task_form_alert_helper,
            tag = TaskFormTags.ALERT_HELPER,
            options = (listOf(null) + fields.alertWaits).associateWith { waitWords(it) },
            chosen = form.alertHelperAfterMinutes,
            optionTag = { TaskFormTags.alertAfter(it) },
        ) { change(form.copy(alertHelperAfterMinutes = it)) }
        if (fields.suggested) FieldLine(Res.string.task_form_alert_suggested, TaskFormTags.ALERT_SUGGESTED)
        if (fields.noAlertsNote) FieldLine(look.noAlerts, TaskFormTags.HELPER_NO_ALERTS)
    }
}

/** What happens when the task is not done, with "Tell the helper" (spec 005 AC-42). */
@Composable
internal fun IfNotDoneField(
    form: TaskForm,
    fields: HelperFields,
    look: TaskFormLook,
    change: (TaskForm) -> Unit,
) {
    if (fields.ifNotDone.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        HelperChoices(
            label = Res.string.task_form_if_not_done,
            tag = TaskFormTags.IF_NOT_DONE,
            options = fields.ifNotDone.associateWith { stringResource(it.words()) },
            chosen = form.ifNotDone,
            optionTag = { TaskFormTags.ifNotDone(it) },
        ) { change(form.copy(ifNotDone = it)) }
        // Said once: the alert has it when it shows.
        if (fields.noAlertsNote && fields.alertWaits.isEmpty()) {
            FieldLine(look.noAlerts, TaskFormTags.HELPER_NO_ALERTS)
        }
    }
}

/** The group reads as its heading; each choice stays its own control. */
@Composable
private fun <T> HelperChoices(
    label: StringResource,
    tag: String,
    options: Map<T, String>,
    chosen: T,
    optionTag: (T) -> String,
    onChoose: (T) -> Unit,
) {
    Box(Modifier.testTag(tag).semantics(mergeDescendants = true) {}) {
        TextChoices(label, tag = null, options, chosen, optionTag, onChoose)
    }
}

/** A quiet line that explains the field above it. */
@Composable
internal fun FieldLine(
    text: StringResource,
    tag: String,
) {
    Text(
        stringResource(text),
        Modifier.testTag(tag),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** The test tag of a wait in [minutes], null for off (kept beside the field, as `TaskFormTags` is full). */
internal fun TaskFormTags.alertAfter(minutes: Int?) = "task-form-alert-after-${minutes ?: "off"}"

/** The test tag of an If not done choice. */
internal fun TaskFormTags.ifNotDone(choice: IfNotDone) = "task-form-if-not-done-${choice.name}"

/** A wait of [minutes] in whole hours when it is that, else in minutes; null is off. */
@Composable
private fun waitWords(minutes: Int?): String {
    if (minutes == null) return stringResource(Res.string.task_form_alert_off)
    val hours = minutes / MINUTES_PER_HOUR
    return if (hours > 0 && minutes % MINUTES_PER_HOUR == 0) {
        pluralStringResource(Res.plurals.task_form_alert_hours, hours, hours)
    } else {
        pluralStringResource(Res.plurals.task_form_alert_minutes, minutes, minutes)
    }
}

private fun IfNotDone.words(): StringResource =
    when (this) {
        IfNotDone.NOTHING -> Res.string.task_form_if_not_done_nothing
        IfNotDone.SUGGEST_FOLLOW_UP -> Res.string.task_form_if_not_done_follow_up
        IfNotDone.TELL_HELPER -> Res.string.task_form_if_not_done_tell_helper
    }
