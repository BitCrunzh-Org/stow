package app.stow.ui.checkins

import app.stow.api.Action
import app.stow.api.RepeatRuleDto
import app.stow.api.TaskDto
import app.stow.client.checkins.CheckInQuestion
import app.stow.client.checkins.CheckIns
import app.stow.client.sync.ShownPlan
import app.stow.domain.CheckInAnswer
import app.stow.domain.IfNotDone
import app.stow.domain.PreferredTime
import app.stow.domain.TaskType
import app.stow.domain.TimeMode
import app.stow.ui.resources.Res
import app.stow.ui.resources.checkin_follow_up_title
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.getString
import kotlin.time.Instant

/** One question Today shows (spec 004 AC-17 … AC-19); [title] is its task's title, null for the day question. */
data class CheckInCard(
    val question: CheckInQuestion,
    val title: String?,
)

/** The ready follow-up task offered after No on a missed appointment (AC-17), titled "Ny tid: <titel>". */
data class FollowUpOffer(
    val title: String,
)

/**
 * What the check-in cards show: the questions due now ([cards]), the follow-up offer after No ([followUp]),
 * and the card whose Let it go on a one-off task waits for confirmation ([confirmLetGo]).
 */
data class CheckInState(
    val cards: List<CheckInCard> = emptyList(),
    val followUp: FollowUpOffer? = null,
    val confirmLetGo: CheckInCard? = null,
)

/**
 * The check-in cards' state holder (spec 004 AC-17 … AC-20): the questions come from [CheckIns.shown] over
 * [plan] at [now] in [zone] and are worked out again after every action. Answers and dismissals are sent to
 * [enqueue] under the question's key, so a question is never asked twice. A follow-up task gets its id from
 * [newTaskId]; Make smaller hands the occurrence to [makeSmaller] (the edit form).
 */
class CheckInFlow(
    private val plan: StateFlow<ShownPlan?>,
    private val now: () -> Instant,
    private val zone: () -> TimeZone,
    private val enqueue: suspend (Action) -> Action,
    private val newTaskId: () -> String,
    private val makeSmaller: (occurrenceId: String) -> Unit,
) {
    private val shown = MutableStateFlow(CheckInState())
    private var followUpTask: TaskDto? = null

    val state: StateFlow<CheckInState> = shown.asStateFlow()

    /** Works out the questions due now. */
    fun refresh() {
        val current = plan.value
        val cards =
            current
                ?.let { CheckIns.shown(it, zone(), now()) }
                .orEmpty()
                .map { question -> CheckInCard(question, question.taskId?.let { id -> current?.task(id)?.title }) }
        shown.update { it.copy(cards = cards) }
    }

    /**
     * One answer to [card]; Let it go on a one-off task first asks for confirmation. A card that is no longer
     * shown (a quick second tap) is ignored, so a question is answered once (AC-17, AC-18, AC-20).
     */
    suspend fun answer(
        card: CheckInCard,
        answer: CheckInAnswer,
    ) {
        if (card !in shown.value.cards) return
        val question = card.question
        val task = question.taskId?.let { plan.value?.task(it) }
        if (answer == CheckInAnswer.LET_GO && task != null && task.repeat == RepeatRuleDto.None) {
            shown.update { it.copy(confirmLetGo = card) }
            return
        }
        record(question, answer)
        follow(question, answer, task)
        refresh()
    }

    /** What [answer] to [question] on [task] does after it is recorded. */
    private suspend fun follow(
        question: CheckInQuestion,
        answer: CheckInAnswer,
        task: TaskDto?,
    ) {
        val occurrence = question.occurrenceId?.let { id -> plan.value?.occurrences?.firstOrNull { it.id == id } }
        when (answer) {
            CheckInAnswer.YES -> occurrence?.let { enqueue(Action.MarkDone("", it.taskId, it.repeatDate)) }
            CheckInAnswer.NO -> if (task?.ifNotDone == IfNotDone.SUGGEST_FOLLOW_UP) offerFollowUp(task)
            CheckInAnswer.SMALLER -> question.occurrenceId?.let(makeSmaller)
            CheckInAnswer.LET_GO -> occurrence?.let { enqueue(Action.MarkSkipped("", it.taskId, it.repeatDate)) }
            else -> Unit
        }
    }

    /** Closes [card] without an answer; the dismissal is kept so it is not asked again (AC-20). */
    suspend fun dismiss(card: CheckInCard) {
        shown.update { if (it.confirmLetGo == card) it.copy(confirmLetGo = null) else it }
        record(card.question, null)
        refresh()
    }

    /** One tap on the offer adds the follow-up task. */
    suspend fun addFollowUp() {
        val task = followUpTask ?: return
        closeFollowUp()
        enqueue(Action.AddTask("", task))
        refresh()
    }

    /** Closes the offer; nothing is added. */
    fun closeFollowUp() {
        followUpTask = null
        shown.update { it.copy(followUp = null) }
    }

    /** Yes to Let it go on a one-off task: the answer is kept first, then the task is deleted. */
    suspend fun confirmLetGo() {
        val card = shown.value.confirmLetGo ?: return
        val taskId = card.question.taskId ?: return
        cancelLetGo()
        record(card.question, CheckInAnswer.LET_GO)
        enqueue(Action.DeleteTask("", taskId))
        refresh()
    }

    /** No to Let it go on a one-off task: nothing is sent and the question stays. */
    fun cancelLetGo() {
        shown.update { it.copy(confirmLetGo = null) }
    }

    private suspend fun record(
        question: CheckInQuestion,
        answer: CheckInAnswer?,
    ) {
        enqueue(Action.AnswerCheckIn("", question.kind, question.taskId, question.date, answer))
    }

    private suspend fun offerFollowUp(appointment: TaskDto) {
        val title = getString(Res.string.checkin_follow_up_title, appointment.title)
        val today = now().toLocalDateTime(zone()).date
        followUpTask = followUpTask(appointment, title, newTaskId(), today)
        shown.update { it.copy(followUp = FollowUpOffer(title)) }
    }
}

private fun ShownPlan.task(id: String): TaskDto? = tasks.firstOrNull { it.id == id }

/**
 * A movable task to find a new time for [appointment] (AC-17): [title], open for the day on [today], not
 * Anchored, not repeating, and private when the appointment was (design §8.2).
 */
private fun followUpTask(
    appointment: TaskDto,
    title: String,
    id: String,
    today: LocalDate,
): TaskDto =
    appointment.copy(
        id = id,
        title = title,
        date = today,
        type = TaskType.OTHER,
        timeMode = TimeMode.OPEN_FOR_DAY,
        time = null,
        preferredTime = PreferredTime.ANY,
        anchored = false,
        repeat = RepeatRuleDto.None,
        doneBy = null,
        ifNotDone = IfNotDone.NOTHING,
        ownReminder = null,
    )
