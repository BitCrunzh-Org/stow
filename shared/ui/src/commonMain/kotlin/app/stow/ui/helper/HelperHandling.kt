package app.stow.ui.helper

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.stow.api.Action
import app.stow.api.RepeatRuleDto
import app.stow.api.SmallerTaskDto
import app.stow.api.helper.HandledRequest
import app.stow.api.helper.HelperSlidingQuestionDto
import app.stow.client.helper.HelperOpenedTask
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import kotlinx.coroutines.CoroutineScope
import org.jetbrains.compose.resources.StringResource

/** An [answer] to the [question] in [row] that needs more before it is sent, about [task] as it was then. */
internal data class OpenAnswer(
    val row: String,
    val question: HelperSlidingQuestionDto,
    val task: HelperOpenedTask,
    val answer: CheckInAnswer,
)

/**
 * Marks the rows of Attention as Handled (slice 005 AC-23) and answers those the helper is asked about (AC-39), one
 * thing at a time in each row. A row is named by its tag. It stays until a plan without it comes; what went wrong is
 * held until something is tried again in the same row.
 */
@Stable
internal class HelperHandling(
    private val page: PageNow,
    private val scope: CoroutineScope,
) {
    private val senders = mutableMapOf<String, SheetSender>()

    /** What lies over the page before an answer is sent: how to make the task smaller, or whether to delete it. */
    var open by mutableStateOf<OpenAnswer?>(null)
        private set

    private fun sender(row: String) = senders.getOrPut(row) { SheetSender(page, scope) }

    fun problem(row: String): StringResource? = sender(row).problem

    fun mark(
        row: String,
        handled: HandledRequest,
    ) {
        sender(row).send({ page.sendHandled(handled) }, { it.words(isAlone = true) }, onLate = {}, onDone = {})
    }

    /** Sends [answer], or first opens what it needs. Let go deletes a one-off [task] and only skips a repeating one. */
    fun answer(
        row: String,
        question: HelperSlidingQuestionDto,
        task: HelperOpenedTask,
        answer: CheckInAnswer,
    ) {
        val given = OpenAnswer(row, question, task, answer)
        val deletes = answer == CheckInAnswer.LET_GO && task.task.repeat == RepeatRuleDto.None
        if (deletes || answer == CheckInAnswer.SMALLER) {
            sender(row).problem = null
            open = given
        } else {
            send(given)
        }
    }

    /** Sends [given], with what the task becomes if that is [smaller]; if it is open, it closes when that is done. */
    fun send(
        given: OpenAnswer,
        smaller: SmallerTaskDto? = null,
    ) {
        val question = given.question
        val action =
            Action.AnswerCheckIn(
                clientActionId = "",
                kind = CheckInKind.KEEPS_SLIDING,
                taskId = question.taskId,
                date = question.date,
                answer = given.answer,
                smaller = smaller,
            )
        sender(given.row).send(listOf(action)) { if (open?.question == question) open = null }
    }

    /** Closes what is open without an answer. */
    fun cancel() {
        open = null
    }

    /**
     * Forgets the rows that are gone, so that an old problem does not show if one comes back. The one whose answer is
     * open is kept, as its problem shows there.
     */
    fun keepOnly(rows: Set<String>) {
        senders.keys.retainAll(rows + setOfNotNull(open?.row))
    }

    /** There is no plan any more (AC-5). */
    fun close() {
        senders.clear()
        open = null
    }
}
