package app.stow.ui.task

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.client.views.FormProblem
import app.stow.client.views.FormSave
import app.stow.client.views.FormScope
import app.stow.client.views.TaskForm
import app.stow.client.views.helperFields
import app.stow.ui.next.SCRIM_ALPHA
import app.stow.ui.resources.Res
import app.stow.ui.resources.ic_close
import app.stow.ui.resources.task_form_all_later_times
import app.stow.ui.resources.task_form_close
import app.stow.ui.resources.task_form_day_missing
import app.stow.ui.resources.task_form_edit
import app.stow.ui.resources.task_form_edit_once
import app.stow.ui.resources.task_form_more
import app.stow.ui.resources.task_form_new
import app.stow.ui.resources.task_form_note_too_long
import app.stow.ui.resources.task_form_only_this_time
import app.stow.ui.resources.task_form_save
import app.stow.ui.resources.task_form_scope_question
import app.stow.ui.resources.task_form_title_missing
import app.stow.ui.resources.task_form_title_too_long
import app.stow.ui.resources.week_ask_unanchor
import app.stow.ui.resources.week_unanchor_no
import app.stow.ui.resources.week_unanchor_yes
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/**
 * The add and edit sheet (AC-36, AC-37 Edit, AC-48): nothing while no sheet is open, the Edit question while
 * it asks, else the form, with the unanchor question over it while that is asked. What is shown has the
 * keyboard, and Escape closes it (spec 005 AC-44). [notice] is above Save.
 */
@Composable
fun TaskFormScreen(
    state: TaskFormState,
    actions: TaskFormActions,
    look: TaskFormLook = TaskFormLook(),
    notice: @Composable () -> Unit = {},
) {
    val form = state.form
    when {
        state.askScopeFor != null -> {
            KeyboardStaysIn(actions::close) { ScopeQuestion(actions, look) }
        }

        form != null -> {
            KeyboardStaysIn(actions::close, covered = state.askUnanchor != null) {
                FormSheet(state, form, actions, look, notice)
                state.askUnanchor?.let { ask ->
                    KeyboardStaysIn(actions::close) { UnanchorQuestion(ask, actions) }
                }
            }
        }
    }
}

/** A sheet of the page's height or [inTheMiddle] of it; the heading row with Close and [bottom] always show. */
@Composable
private fun Sheet(
    inTheMiddle: Boolean,
    heading: StringResource,
    onClose: () -> Unit,
    bottom: @Composable ColumnScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = if (inTheMiddle) MaterialTheme.shapes.large else RectangleShape
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val size = if (inTheMiddle) Modifier.fillMaxWidth() else Modifier.fillMaxSize()
        Surface(size, shape = shape, tonalElevation = 2.dp) { SheetColumn(heading, onClose, bottom, content) }
    }
}

@Composable
private fun SheetColumn(
    heading: StringResource,
    onClose: () -> Unit,
    bottom: @Composable ColumnScope.() -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(heading),
                Modifier.weight(1f).testTag(TaskFormTags.HEADING).semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
            )
            IconButton(onClick = onClose, modifier = Modifier.testTag(TaskFormTags.CLOSE)) {
                Icon(
                    painterResource(Res.drawable.ic_close),
                    contentDescription = stringResource(Res.string.task_form_close),
                )
            }
        }
        Column(
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
        bottom()
    }
}

@Composable
private fun FormSheet(
    state: TaskFormState,
    form: TaskForm,
    actions: TaskFormActions,
    look: TaskFormLook,
    notice: @Composable () -> Unit,
) {
    val heading =
        when (form.scope) {
            FormScope.ADD -> Res.string.task_form_new
            FormScope.SERIES -> Res.string.task_form_edit
            FormScope.ONCE -> Res.string.task_form_edit_once
        }
    Sheet(
        inTheMiddle = look.inTheMiddle,
        heading = heading,
        onClose = actions::close,
        bottom = {
            if (state.problems.isNotEmpty()) Problems(state.problems)
            notice()
            Button(onClick = actions::save, modifier = Modifier.fillMaxWidth().testTag(TaskFormTags.SAVE)) {
                Text(stringResource(Res.string.task_form_save))
            }
        },
    ) {
        TitleField(form, state.recentTitles, actions, state.focusTitle, look.titleLabel)
        if (look.dayAndTime) DayChips(form, state.dayChip, actions)
        // "Only this time" changes only the title, energy, duration, note, day and time (OQ-4).
        if (form.scope != FormScope.ONCE) TypeIcons(form.type, actions)
        if (look.dayAndTime) TimeRow(form, state.timeShown, actions)
        val helperFields = form.helperFields(look.helper)
        // Beside the time, so that it is seen without opening More (spec 005 AC-42).
        if (helperFields.suggested) AlertField(form, helperFields, look, actions::change)
        if (state.moreShown) {
            MoreFields(form, actions, look, helperFields)
            if (look.subtasks) SubtaskSection(form, state.newSubtaskText, actions)
        } else {
            OutlinedButton(onClick = actions::showMore, modifier = Modifier.testTag(TaskFormTags.MORE)) {
                Text(stringResource(Res.string.task_form_more))
            }
        }
    }
}

/** Why the form cannot be saved, read out when it shows. */
@Composable
internal fun Problems(problems: Set<FormProblem>) {
    Column(
        Modifier
            .testTag(TaskFormTags.PROBLEM)
            .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
    ) {
        FormProblem.entries.filter { it in problems }.forEach { problem ->
            Text(stringResource(problem.words()), color = MaterialTheme.colorScheme.error)
        }
    }
}

private fun FormProblem.words(): StringResource =
    when (this) {
        FormProblem.TITLE_MISSING -> Res.string.task_form_title_missing
        FormProblem.TITLE_TOO_LONG -> Res.string.task_form_title_too_long
        FormProblem.DAY_MISSING -> Res.string.task_form_day_missing
        FormProblem.NOTE_TOO_LONG -> Res.string.task_form_note_too_long
    }

/** Edit on a repeating task (AC-37): only this time, or this and all later times. */
@Composable
private fun ScopeQuestion(
    actions: TaskFormActions,
    look: TaskFormLook,
) {
    Sheet(look.inTheMiddle, heading = Res.string.task_form_edit, onClose = actions::close) {
        Text(
            stringResource(Res.string.task_form_scope_question),
            Modifier.testTag(TaskFormTags.SCOPE_QUESTION),
            style = MaterialTheme.typography.titleMedium,
        )
        OutlinedButton(
            onClick = { actions.chooseScope(FormScope.ONCE) },
            modifier = Modifier.fillMaxWidth().testTag(TaskFormTags.ONLY_THIS_TIME),
        ) {
            Text(stringResource(Res.string.task_form_only_this_time))
        }
        OutlinedButton(
            onClick = { actions.chooseScope(FormScope.SERIES) },
            modifier = Modifier.fillMaxWidth().testTag(TaskFormTags.ALL_LATER_TIMES),
        ) {
            Text(stringResource(Res.string.task_form_all_later_times))
        }
    }
}

/** "Only this time" moves an Anchored task (AC-37, as dragging in AC-31): unanchor and move it, or leave it. */
@Composable
private fun UnanchorQuestion(
    ask: FormSave.AskUnanchor,
    actions: TaskFormActions,
) {
    Box(Modifier.fillMaxSize()) {
        // The dimmed form behind the question takes no taps; the question must be answered.
        Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = SCRIM_ALPHA))
                .pointerInput(Unit) {},
        )
        Surface(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            tonalElevation = 2.dp,
        ) {
            Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(Res.string.week_ask_unanchor, ask.title),
                    Modifier.testTag(TaskFormTags.UNANCHOR_QUESTION),
                    style = MaterialTheme.typography.titleMedium,
                )
                Button(
                    onClick = { actions.answerUnanchor(true) },
                    modifier = Modifier.fillMaxWidth().testTag(TaskFormTags.UNANCHOR_YES),
                ) {
                    Text(stringResource(Res.string.week_unanchor_yes))
                }
                OutlinedButton(
                    onClick = { actions.answerUnanchor(false) },
                    modifier = Modifier.fillMaxWidth().testTag(TaskFormTags.UNANCHOR_NO),
                ) {
                    Text(stringResource(Res.string.week_unanchor_no))
                }
            }
        }
    }
}
