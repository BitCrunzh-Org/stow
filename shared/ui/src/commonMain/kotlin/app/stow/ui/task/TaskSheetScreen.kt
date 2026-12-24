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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.ui.next.PostponeActions
import app.stow.ui.next.PostponeSheetView
import app.stow.ui.next.SCRIM_ALPHA
import app.stow.ui.next.UndoBar
import app.stow.ui.resources.Res
import app.stow.ui.resources.ic_close
import app.stow.ui.resources.next_done
import app.stow.ui.resources.next_postpone
import app.stow.ui.resources.task_sheet_added_by
import app.stow.ui.resources.task_sheet_anchor
import app.stow.ui.resources.task_sheet_close
import app.stow.ui.resources.task_sheet_delete
import app.stow.ui.resources.task_sheet_edit
import app.stow.ui.resources.task_sheet_history
import app.stow.ui.resources.task_sheet_make_private
import app.stow.ui.resources.task_sheet_make_shared
import app.stow.ui.resources.task_sheet_unanchor
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** What the task sheet's changes to the task report (AC-37). */
interface TaskChangeActions {
    fun anchor()

    fun unanchor()

    fun makePrivate()

    fun makeShared()

    fun delete()
}

/** What the task sheet, its Postpone sheet and its Undo bar report; [TaskSheetFlow] does the work. */
interface TaskSheetActions :
    PostponeActions,
    TaskChangeActions,
    SubtaskActions {
    fun done()

    fun postpone()

    fun edit()

    fun history()

    fun close()

    fun undo()

    fun undoGone()
}

/**
 * The task sheet over a view (AC-37, AC-39): the task's title, Done and Postpone as in the Next view, Edit,
 * Anchor or Unanchor, Make private or Make shared, History, and Delete at the bottom; the dimmed view behind
 * it and its close button close it. A task a helper added says so under the title (spec 005 AC-41). The
 * subtasks' ticks sit under that, and "Er hele opgaven færdig?" goes over the sheet while asked (spec 006
 * AC-9, AC-11). The Postpone sheet and the Undo bar go over it. Stateless; shows [state] and reports taps to
 * [actions].
 */
@Composable
fun TaskSheetView(
    state: TaskSheetState,
    actions: TaskSheetActions,
) {
    if (state.sheet == null && state.postpone == null && state.undo == null) return
    Box(Modifier.fillMaxSize()) {
        state.sheet?.let { sheet -> SheetPanel(sheet, actions) }
        if (state.sheet != null && state.askDone) DoneQuestion(actions, Modifier.align(Alignment.BottomCenter))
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
                SheetActions(sheet, actions)
            }
        }
    }
}

@Composable
private fun SheetActions(
    sheet: TaskSheet,
    actions: TaskSheetActions,
) {
    Button(onClick = actions::done, modifier = Modifier.fillMaxWidth().testTag(TaskSheetTags.DONE)) {
        Text(stringResource(Res.string.next_done))
    }
    SheetButton(Res.string.next_postpone, TaskSheetTags.POSTPONE, actions::postpone)
    SheetButton(Res.string.task_sheet_edit, TaskSheetTags.EDIT, actions::edit)
    if (sheet.anchored) {
        SheetButton(Res.string.task_sheet_unanchor, TaskSheetTags.UNANCHOR, actions::unanchor)
    } else {
        SheetButton(Res.string.task_sheet_anchor, TaskSheetTags.ANCHOR, actions::anchor)
    }
    if (sheet.private) {
        SheetButton(Res.string.task_sheet_make_shared, TaskSheetTags.MAKE_SHARED, actions::makeShared)
    } else {
        SheetButton(Res.string.task_sheet_make_private, TaskSheetTags.MAKE_PRIVATE, actions::makePrivate)
    }
    SheetButton(Res.string.task_sheet_history, TaskSheetTags.HISTORY, actions::history)
    // Delete sits apart at the bottom, in the error colour (Views "Actions on a task").
    OutlinedButton(
        onClick = actions::delete,
        modifier = Modifier.fillMaxWidth().padding(top = 16.dp).testTag(TaskSheetTags.DELETE),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
    ) {
        Text(stringResource(Res.string.task_sheet_delete))
    }
}

@Composable
private fun SheetButton(
    label: StringResource,
    tag: String,
    onClick: () -> Unit,
) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth().testTag(tag)) {
        Text(stringResource(label))
    }
}
