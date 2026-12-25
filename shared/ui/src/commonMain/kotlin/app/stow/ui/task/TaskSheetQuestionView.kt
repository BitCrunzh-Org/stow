package app.stow.ui.task

import androidx.compose.runtime.Composable
import app.stow.ui.resources.Res
import app.stow.ui.resources.checkin_let_go_no
import app.stow.ui.resources.checkin_let_go_question
import app.stow.ui.resources.checkin_let_go_yes
import app.stow.ui.resources.helper_delete_all_times
import app.stow.ui.resources.helper_question_back
import app.stow.ui.resources.ic_anchor
import app.stow.ui.resources.ic_delete
import app.stow.ui.resources.ic_private
import app.stow.ui.resources.ic_shared
import app.stow.ui.resources.ic_unanchor
import app.stow.ui.resources.task_sheet_anchor
import app.stow.ui.resources.task_sheet_ask_anchor
import app.stow.ui.resources.task_sheet_ask_anchor_about
import app.stow.ui.resources.task_sheet_ask_anchor_yes
import app.stow.ui.resources.task_sheet_ask_private
import app.stow.ui.resources.task_sheet_ask_private_about
import app.stow.ui.resources.task_sheet_ask_private_yes
import app.stow.ui.resources.task_sheet_ask_shared
import app.stow.ui.resources.task_sheet_ask_shared_about
import app.stow.ui.resources.task_sheet_ask_shared_yes
import app.stow.ui.resources.task_sheet_ask_unanchor
import app.stow.ui.resources.task_sheet_ask_unanchor_about
import app.stow.ui.resources.task_sheet_ask_unanchor_yes
import app.stow.ui.resources.task_sheet_delete
import app.stow.ui.resources.task_sheet_make_private
import app.stow.ui.resources.task_sheet_make_shared
import app.stow.ui.resources.task_sheet_unanchor
import org.jetbrains.compose.resources.DrawableResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** The icon, word and tag of the button that asks this. */
internal fun SheetQuestion.button(): Triple<DrawableResource, StringResource, String> =
    when (this) {
        SheetQuestion.DELETE -> {
            Triple(Res.drawable.ic_delete, Res.string.task_sheet_delete, TaskSheetTags.DELETE)
        }

        SheetQuestion.ANCHOR -> {
            Triple(Res.drawable.ic_anchor, Res.string.task_sheet_anchor, TaskSheetTags.ANCHOR)
        }

        SheetQuestion.UNANCHOR -> {
            Triple(Res.drawable.ic_unanchor, Res.string.task_sheet_unanchor, TaskSheetTags.UNANCHOR)
        }

        SheetQuestion.MAKE_PRIVATE -> {
            Triple(Res.drawable.ic_private, Res.string.task_sheet_make_private, TaskSheetTags.MAKE_PRIVATE)
        }

        SheetQuestion.MAKE_SHARED -> {
            Triple(Res.drawable.ic_shared, Res.string.task_sheet_make_shared, TaskSheetTags.MAKE_SHARED)
        }
    }

/** What a question says: the [asks] with the task's title, what will happen, and the two answers. */
private class QuestionWords(
    val asks: StringResource,
    val about: StringResource?,
    val yes: StringResource,
    val no: StringResource = Res.string.helper_question_back,
)

private fun SheetQuestion.words(repeats: Boolean): QuestionWords =
    when (this) {
        SheetQuestion.DELETE -> {
            QuestionWords(
                Res.string.checkin_let_go_question,
                Res.string.helper_delete_all_times.takeIf { repeats },
                Res.string.checkin_let_go_yes,
                Res.string.checkin_let_go_no,
            )
        }

        SheetQuestion.ANCHOR -> {
            QuestionWords(
                Res.string.task_sheet_ask_anchor,
                Res.string.task_sheet_ask_anchor_about,
                Res.string.task_sheet_ask_anchor_yes,
            )
        }

        SheetQuestion.UNANCHOR -> {
            QuestionWords(
                Res.string.task_sheet_ask_unanchor,
                Res.string.task_sheet_ask_unanchor_about,
                Res.string.task_sheet_ask_unanchor_yes,
            )
        }

        SheetQuestion.MAKE_PRIVATE -> {
            QuestionWords(
                Res.string.task_sheet_ask_private,
                Res.string.task_sheet_ask_private_about,
                Res.string.task_sheet_ask_private_yes,
            )
        }

        SheetQuestion.MAKE_SHARED -> {
            QuestionWords(
                Res.string.task_sheet_ask_shared,
                Res.string.task_sheet_ask_shared_about,
                Res.string.task_sheet_ask_shared_yes,
            )
        }
    }

/** Asks [question] about the whole task of [sheet], whatever it is called this one time (AC-37a). */
@Composable
internal fun SheetQuestionView(
    question: SheetQuestion,
    sheet: TaskSheet,
    actions: SheetQuestionActions,
) {
    val words = question.words(sheet.repeats)
    Question(
        words = stringResource(words.asks, sheet.taskTitle),
        tag = TaskSheetTags.QUESTION,
        yes = Answer(words.yes, TaskSheetTags.QUESTION_CONFIRM, actions::confirmQuestion),
        no = Answer(words.no, TaskSheetTags.QUESTION_CANCEL, actions::closeQuestion),
        isWide = false,
        about = words.about,
        deletes = question == SheetQuestion.DELETE,
    )
}
