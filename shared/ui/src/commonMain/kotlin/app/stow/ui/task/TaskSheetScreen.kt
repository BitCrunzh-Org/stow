package app.stow.ui.task

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.ui.next.PostponeSheetView
import app.stow.ui.next.SCRIM_ALPHA
import app.stow.ui.next.UndoBar
import app.stow.ui.resources.Res
import app.stow.ui.resources.ic_close
import app.stow.ui.resources.ic_done
import app.stow.ui.resources.ic_edit
import app.stow.ui.resources.ic_history
import app.stow.ui.resources.ic_postpone
import app.stow.ui.resources.next_done
import app.stow.ui.resources.next_postpone
import app.stow.ui.resources.task_sheet_added_by
import app.stow.ui.resources.task_sheet_close
import app.stow.ui.resources.task_sheet_edit
import app.stow.ui.resources.task_sheet_history
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** The [button] whose question was open last, until it has the focus again. */
private class AskedFrom {
    var button: SheetQuestion? = null

    /** Whether [question] was the one asked; true once. */
    fun take(question: SheetQuestion): Boolean = (button == question).also { if (it) button = null }
}

/**
 * The task sheet over a view (AC-37, AC-39): the task's title, Done and Postpone as in the Next view, Edit,
 * Anchor or Unanchor, Make private or Make shared, History, and Delete at the bottom; the dimmed view behind
 * it and its close button close it. A task a helper added says so under the title (spec 005 AC-41). The
 * subtasks' ticks sit under that, and "Er hele opgaven færdig?" goes over the sheet while asked (spec 006
 * AC-9, AC-11). While a button asks first (AC-37a) the question is in place of the sheet, and the focus comes back to
 * that button. The Postpone sheet and the Undo bar go over it. Shows [state] and reports taps to [actions].
 */
@Composable
fun TaskSheetView(
    state: TaskSheetState,
    actions: TaskSheetActions,
) {
    if (state.sheet == null && state.postpone == null && state.undo == null) return
    Box(Modifier.fillMaxSize()) {
        state.sheet?.let { sheet ->
            val asked = remember(sheet.row.occurrenceId) { AskedFrom() }
            if (state.question == null) {
                SheetPanel(sheet, actions, asked)
                if (state.askDone) DoneQuestion(actions, Modifier.align(Alignment.BottomCenter))
            } else {
                SheetQuestionView(state.question, sheet, actions)
                SideEffect { asked.button = state.question }
            }
        }
        state.postpone?.let { sheet -> PostponeSheetView(sheet, state.problem, actions) }
        state.undo?.let { offer ->
            UndoBar(offer, TaskSheetTags.UNDO, actions::undo, actions::undoGone, Modifier.align(Alignment.BottomCenter))
        }
    }
}

@Composable
private fun SheetPanel(
    sheet: TaskSheet,
    actions: TaskSheetActions,
    asked: AskedFrom,
) {
    Box(Modifier.fillMaxSize()) {
        // The dimmed view behind the sheet closes it, like a bottom sheet; the close button says so in words.
        Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = SCRIM_ALPHA))
                // Hidden from screen readers: the sheet's own close control says the same in words.
                .clearAndSetSemantics {}
                .clickable(onClick = actions::close),
        )
        Surface(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().testTag(TaskSheetTags.SHEET),
            shape = MaterialTheme.shapes.large,
            tonalElevation = 2.dp,
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        sheet.row.title,
                        Modifier.weight(1f).testTag(TaskSheetTags.TITLE).semantics { heading() },
                        style = MaterialTheme.typography.titleLarge,
                    )
                    IconButton(onClick = actions::close, modifier = Modifier.testTag(TaskSheetTags.CLOSE)) {
                        Icon(
                            painterResource(Res.drawable.ic_close),
                            contentDescription = stringResource(Res.string.task_sheet_close),
                        )
                    }
                }
                sheet.addedBy?.let { name ->
                    Text(
                        stringResource(Res.string.task_sheet_added_by, name),
                        Modifier.testTag(TaskSheetTags.ADDED_BY),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                SubtaskList(sheet.subtasks, actions)
                SheetActions(sheet, actions, asked)
            }
        }
    }
}

@Composable
private fun SheetActions(
    sheet: TaskSheet,
    actions: TaskSheetActions,
    asked: AskedFrom,
) {
    Button(onClick = actions::done, modifier = Modifier.fillMaxWidth().testTag(TaskSheetTags.DONE)) {
        IconAndWord(Res.drawable.ic_done, Res.string.next_done, TaskSheetTags.BUTTON_ICON)
    }
    SheetButton(Res.drawable.ic_postpone, Res.string.next_postpone, TaskSheetTags.POSTPONE, actions::postpone)
    SheetButton(Res.drawable.ic_edit, Res.string.task_sheet_edit, TaskSheetTags.EDIT, actions::edit)
    val anchoring = if (sheet.anchored) SheetQuestion.UNANCHOR else SheetQuestion.ANCHOR
    AskingButton(anchoring, actions, asked)
    val sharing = if (sheet.private) SheetQuestion.MAKE_SHARED else SheetQuestion.MAKE_PRIVATE
    AskingButton(sharing, actions, asked)
    SheetButton(Res.drawable.ic_history, Res.string.task_sheet_history, TaskSheetTags.HISTORY, actions::history)
    // Delete sits apart at the bottom, in the error colour (Views "Actions on a task").
    AskingButton(
        SheetQuestion.DELETE,
        actions,
        asked,
        Modifier.padding(top = 16.dp),
        MaterialTheme.colorScheme.error,
    )
}

/** The button that asks [question] first; it gets the focus back after the question (AC-37a). */
@Composable
private fun AskingButton(
    question: SheetQuestion,
    actions: SheetQuestionActions,
    asked: AskedFrom,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    key(question) {
        val focus = remember { FocusRequester() }
        val (icon, word, tag) = question.button()
        SheetButton(icon, word, tag, { actions.ask(question) }, modifier.focusRequester(focus), color)
        LaunchedEffect(Unit) { if (asked.take(question)) focus.requestFocusInView() }
    }
}

@Composable
private fun SheetButton(
    icon: DrawableResource,
    word: StringResource,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().then(modifier).testTag(tag),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = color),
    ) {
        IconAndWord(icon, word, TaskSheetTags.BUTTON_ICON)
    }
}
