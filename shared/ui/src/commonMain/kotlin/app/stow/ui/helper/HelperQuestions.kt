package app.stow.ui.helper

import androidx.compose.runtime.Composable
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
import app.stow.ui.task.Answer
import app.stow.ui.task.Question
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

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
                isWide = isWide,
            ) { SendProblem(asking.problem) }
        }

        is TaskQuestion.UndoMove -> {
            Question(
                words = stringResource(Res.string.helper_undo_move_question, title),
                tag = HelperTags.UNDO_MOVE_DIALOG,
                yes = Answer(Res.string.helper_undo_move_yes, HelperTags.UNDO_MOVE_CONFIRM, onYes),
                no = Answer(back, HelperTags.UNDO_MOVE_CANCEL, asking::close),
                isWide = isWide,
            ) { SendProblem(asking.problem) }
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
        isWide = isWide,
        about = Res.string.helper_delete_all_times.takeIf { repeats },
        deletes = true,
    ) { SendProblem(problem) }
}
