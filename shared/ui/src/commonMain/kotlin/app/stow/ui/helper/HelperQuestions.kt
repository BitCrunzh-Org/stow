package app.stow.ui.helper

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import app.stow.ui.resources.Res
import app.stow.ui.resources.checkin_let_go_no
import app.stow.ui.resources.checkin_let_go_question
import app.stow.ui.resources.checkin_let_go_yes
import app.stow.ui.resources.helper_delete_all_times
import app.stow.ui.resources.helper_question_back
import app.stow.ui.resources.helper_skip_question
import app.stow.ui.resources.helper_skip_yes
import app.stow.ui.resources.helper_undo_move_question
import app.stow.ui.resources.helper_undo_move_yes
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** An answer in a question: its [word] and what it does. */
private class Answer(
    val word: StringResource,
    val tag: String,
    val onClick: () -> Unit,
)

/** Asks the open [question] of [asking] (slice 005 AC-48); [onMarked] when the task will be skipped. */
@Composable
internal fun TaskQuestionSheet(
    question: TaskQuestion,
    asking: HelperAsking,
    isWide: Boolean,
    onMarked: () -> Unit,
) {
    val title = question.task.title
    val onYes = { asking.confirm(onMarked) }
    val back = Res.string.helper_question_back
    when (question) {
        is TaskQuestion.Skip -> {
            Question(
                words = stringResource(Res.string.helper_skip_question, title),
                tag = HelperTags.SKIP_DIALOG,
                yes = Answer(Res.string.helper_skip_yes, HelperTags.SKIP_CONFIRM, onYes),
                no = Answer(back, HelperTags.SKIP_CANCEL, asking::close),
                problem = asking.problem,
                isWide = isWide,
            )
        }

        is TaskQuestion.UndoMove -> {
            Question(
                words = stringResource(Res.string.helper_undo_move_question, title),
                tag = HelperTags.UNDO_MOVE_DIALOG,
                yes = Answer(Res.string.helper_undo_move_yes, HelperTags.UNDO_MOVE_CONFIRM, onYes),
                no = Answer(back, HelperTags.UNDO_MOVE_CANCEL, asking::close),
                problem = asking.problem,
                isWide = isWide,
            )
        }
    }
}

/** Asks before the task called [title] is deleted; [problem] is why that did not happen. */
@Composable
internal fun DeleteQuestion(
    title: String,
    repeats: Boolean,
    problem: StringResource?,
    isWide: Boolean,
    onDelete: () -> Unit,
    onCancel: () -> Unit,
) {
    Question(
        words = stringResource(Res.string.checkin_let_go_question, title),
        tag = HelperTags.DELETE_DIALOG,
        yes = Answer(Res.string.checkin_let_go_yes, HelperTags.DELETE_CONFIRM, onDelete),
        no = Answer(Res.string.checkin_let_go_no, HelperTags.DELETE_CANCEL, onCancel),
        problem = problem,
        isWide = isWide,
        about = Res.string.helper_delete_all_times.takeIf { repeats },
    )
}

/**
 * A question before something is done at once, with [about] and the [problem] below it. [no], the way back, has the
 * focus when it opens, so that pressing Enter once more does nothing (AC-48).
 */
@Composable
private fun Question(
    words: String,
    tag: String,
    yes: Answer,
    no: Answer,
    problem: StringResource?,
    isWide: Boolean,
    about: StringResource? = null,
) {
    val wayBack = remember { FocusRequester() }
    OverPage(isWide, tag, no.onClick) {
        Text(words, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        about?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyLarge) }
        SendProblem(problem)
        Button(onClick = yes.onClick, modifier = Modifier.fillMaxWidth().testTag(yes.tag)) {
            Text(stringResource(yes.word))
        }
        OutlinedButton(
            onClick = no.onClick,
            modifier = Modifier.fillMaxWidth().focusRequester(wayBack).testTag(no.tag),
        ) {
            Text(stringResource(no.word))
        }
        LaunchedEffect(Unit) { wayBack.requestFocusInView() }
    }
}
