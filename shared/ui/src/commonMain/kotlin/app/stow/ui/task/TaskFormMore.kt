package app.stow.ui.task

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.stow.client.views.FormScope
import app.stow.client.views.HelperFields
import app.stow.client.views.TaskForm
import app.stow.domain.PreferredTime
import app.stow.domain.Priority
import app.stow.ui.resources.Res
import app.stow.ui.resources.task_form_anchored
import app.stow.ui.resources.task_form_auto_move
import app.stow.ui.resources.task_form_duration
import app.stow.ui.resources.task_form_energy
import app.stow.ui.resources.task_form_energy_heavy
import app.stow.ui.resources.task_form_energy_light
import app.stow.ui.resources.task_form_energy_medium
import app.stow.ui.resources.task_form_helper_private
import app.stow.ui.resources.task_form_note
import app.stow.ui.resources.task_form_preferred_afternoon
import app.stow.ui.resources.task_form_preferred_any
import app.stow.ui.resources.task_form_preferred_evening
import app.stow.ui.resources.task_form_preferred_morning
import app.stow.ui.resources.task_form_preferred_time
import app.stow.ui.resources.task_form_priority
import app.stow.ui.resources.task_form_private
import app.stow.ui.resources.task_form_rest_after
import app.stow.ui.text.plainWords
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The most minutes a duration or a rest can be set to here: a whole day. */
private const val MAX_MINUTES = 24 * 60
private const val NUMBER_DIGITS = 4

/** The energy choices by points 1, 2 and 3. */
private val ENERGY_WORDS =
    listOf(Res.string.task_form_energy_light, Res.string.task_form_energy_medium, Res.string.task_form_energy_heavy)

/**
 * The fields behind "More" (AC-36): every field of *Tasks* "Task fields", the two about the helper as
 * [helperFields] says (spec 005 AC-42). Each reports the whole form with its field changed. "Only this time"
 * shows only what it can change: energy, duration, note and the own reminder (OQ-4; spec 004 AC-2).
 */
@Composable
internal fun MoreFields(
    form: TaskForm,
    actions: TaskFormActions,
    look: TaskFormLook,
    helperFields: HelperFields,
) {
    val change = actions::change
    if (form.scope != FormScope.ONCE) {
        Choices(
            label = Res.string.task_form_preferred_time,
            tag = TaskFormTags.PREFERRED_TIME,
            options = PreferredTime.entries.associateWith { it.words() },
            chosen = form.preferredTime,
        ) { change(form.copy(preferredTime = it)) }
    }
    NumberField(form.durationMinutes, Res.string.task_form_duration, TaskFormTags.DURATION, 1..MAX_MINUTES) {
        change(form.copy(durationMinutes = it))
    }
    EnergyChoices(form.energy) { change(form.copy(energy = it)) }
    ReminderFields(form, change)
    if (form.scope != FormScope.ONCE) SeriesFields(form, change, look, helperFields.privateNote)
    if (!helperFields.suggested) AlertField(form, helperFields, look, change)
    IfNotDoneField(form, helperFields, look, change)
    OutlinedTextField(
        value = form.note,
        onValueChange = { change(form.copy(note = it)) },
        modifier = Modifier.fillMaxWidth().testTag(TaskFormTags.NOTE),
        label = { Text(stringResource(Res.string.task_form_note)) },
        minLines = 2,
    )
}

/** The energy of a task, of which no more than [most] can be chosen. */
@Composable
internal fun EnergyChoices(
    chosen: Int,
    most: Int = ENERGY_WORDS.size,
    onChoose: (Int) -> Unit,
) {
    Choices(
        label = Res.string.task_form_energy,
        tag = TaskFormTags.ENERGY,
        options = ENERGY_WORDS.take(most).withIndex().associate { (index, words) -> index + 1 to words },
        chosen = chosen,
        optionTag = TaskFormTags::energy,
        onChoose = onChoose,
    )
}

/** The fields only a new task or the whole series has; the pictogram belongs to the whole task (AC-52). */
@Composable
private fun SeriesFields(
    form: TaskForm,
    change: (TaskForm) -> Unit,
    look: TaskFormLook,
    privateNote: Boolean,
) {
    PictogramRow(form, change)
    Choices(
        label = Res.string.task_form_priority,
        tag = TaskFormTags.PRIORITY,
        options = Priority.entries.associateWith { it.plainWords() },
        chosen = form.priority,
        optionTag = TaskFormTags::priority,
    ) { change(form.copy(priority = it)) }
    if (look.anchored) {
        SwitchRow(Res.string.task_form_anchored, TaskFormTags.ANCHORED, form.anchored) {
            change(form.copy(anchored = it))
        }
    }
    NumberField(form.restAfterMinutes, Res.string.task_form_rest_after, TaskFormTags.REST_AFTER, 0..MAX_MINUTES) {
        change(form.copy(restAfterMinutes = it))
    }
    RepeatFields(form, change, look.cancelNearFollow)
    DoneByField(form, change)
    SwitchRow(Res.string.task_form_auto_move, TaskFormTags.AUTO_MOVE, form.autoMoveOff) {
        change(form.copy(autoMoveOff = it))
    }
    if (look.private) {
        SwitchRow(Res.string.task_form_private, TaskFormTags.PRIVATE, form.private) { change(form.copy(private = it)) }
    }
    if (privateNote) FieldLine(Res.string.task_form_helper_private, TaskFormTags.HELPER_PRIVATE)
}

internal fun PreferredTime.words(): StringResource =
    when (this) {
        PreferredTime.MORNING -> Res.string.task_form_preferred_morning
        PreferredTime.AFTERNOON -> Res.string.task_form_preferred_afternoon
        PreferredTime.EVENING -> Res.string.task_form_preferred_evening
        PreferredTime.ANY -> Res.string.task_form_preferred_any
    }

/** A labelled group [tag] of one-of choices, each with its words; [optionTag] tags each choice that needs a tag. */
@Composable
internal fun <T> Choices(
    label: StringResource,
    tag: String?,
    options: Map<T, StringResource>,
    chosen: T?,
    optionTag: (T) -> String? = { null },
    onChoose: (T) -> Unit,
) = TextChoices(label, tag, options.mapValues { (_, words) -> stringResource(words) }, chosen, optionTag, onChoose)

/** [Choices] with words that are made already, such as counted ones. */
@Composable
internal fun <T> TextChoices(
    label: StringResource,
    tag: String?,
    options: Map<T, String>,
    chosen: T?,
    optionTag: (T) -> String?,
    onChoose: (T) -> Unit,
) {
    Column(Modifier.optionalTag(tag), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(label), style = MaterialTheme.typography.titleSmall)
        FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (option, words) ->
                FilterChip(
                    selected = option == chosen,
                    onClick = { if (option != chosen) onChoose(option) },
                    label = { Text(words) },
                    modifier = Modifier.optionalTag(optionTag(option)),
                )
            }
        }
    }
}

/** A switch with its label, tapped as one row. */
@Composable
internal fun SwitchRow(
    label: StringResource,
    tag: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .testTag(tag)
            .toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(label), Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null)
    }
}

/** A whole number typed with the number keyboard; only numbers in [range] are reported. */
@Composable
internal fun NumberField(
    value: Int,
    label: StringResource,
    tag: String?,
    range: IntRange,
    onValue: (Int) -> Unit,
) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    OutlinedTextField(
        value = text,
        onValueChange = { typed ->
            text = typed.filter(Char::isDigit).take(NUMBER_DIGITS)
            text.toIntOrNull()?.takeIf { it in range && it != value }?.let(onValue)
        },
        modifier = Modifier.fillMaxWidth().optionalTag(tag),
        label = { Text(stringResource(label)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}

private fun Modifier.optionalTag(tag: String?): Modifier = if (tag == null) this else testTag(tag)
