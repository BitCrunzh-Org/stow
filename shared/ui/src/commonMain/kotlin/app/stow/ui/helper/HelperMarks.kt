package app.stow.ui.helper

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.stow.api.Action
import app.stow.client.helper.HelperOpenedTask
import app.stow.client.helper.HelperPlanState
import app.stow.client.helper.HelperSendResult
import app.stow.client.helper.HelperTaskRow
import app.stow.client.helper.HelperTaskStatus
import app.stow.ui.next.UNDO_HOLD
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_note_ok
import app.stow.ui.resources.helper_proposed
import app.stow.ui.resources.helper_will_be_done
import app.stow.ui.resources.helper_will_be_skipped
import app.stow.ui.resources.undo
import app.stow.ui.task.SHEET_WIDTH
import app.stow.ui.today.MESSAGE_TIME
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

/** What the helper says of one time of a task. */
internal enum class MarkAs { DONE, SKIPPED, NOT_DONE }

/** The task called [title] will be marked as [mark], or is. */
internal class HelperMark(
    val taskId: String,
    val repeatDate: LocalDate,
    val title: String,
    val mark: MarkAs,
) {
    /** When the plan on the page is from as this is done; the next one has it, or what the user did since. */
    var doneAt by mutableStateOf<Instant?>(null)

    val action: Action
        get() =
            when (mark) {
                MarkAs.DONE -> Action.MarkDone("", taskId, repeatDate)
                MarkAs.SKIPPED -> Action.MarkSkipped("", taskId, repeatDate)
                MarkAs.NOT_DONE -> Action.UnmarkDone("", taskId, repeatDate)
            }

    fun isNewerThan(shown: HelperPlanState.Shown) = doneAt == null || doneAt == shown.fetchedAt

    fun isOn(
        taskId: String,
        repeatDate: LocalDate,
    ) = this.taskId == taskId && this.repeatDate == repeatDate
}

/**
 * Done and Skip (slice 005 AC-34): each is [held] for [UNDO_HOLD], as on the phone, and then sent. One is held at a
 * time: a mark on another task sends the held one at once, as [sendNow] does, and one on the same task replaces it, as
 * the helper has thought again. Done can also be taken back later (AC-49). They are sent one after the other.
 *
 * A task shows as the helper left it from the press until the next plan has come, as in [HelperTicks]. When it is not
 * done, it goes back to what the plan has, and the page says why.
 */
@Stable
internal class HelperMarks(
    private val page: PageNow,
    private val scope: CoroutineScope,
    private val problems: PageProblems,
) {
    var held by mutableStateOf<HelperMark?>(null)
        private set

    /** What the helper has marked, oldest first, with the [held] one; the plan may have the older ones by now. */
    private var marks by mutableStateOf<List<HelperMark>>(emptyList())
    private val underway = mutableSetOf<Deferred<Boolean>>()

    /** Whether the task of [row] is done, by what the helper has marked or else by the plan [shown]. */
    fun isDone(
        row: HelperTaskRow,
        shown: HelperPlanState.Shown,
    ): Boolean {
        val latest = marks.lastOrNull { it.isOn(row.taskId, row.repeatDate) && it.isNewerThan(shown) }
        return if (latest == null) row.status == HelperTaskStatus.DONE else latest.mark == MarkAs.DONE
    }

    fun hold(
        task: HelperOpenedTask,
        isDone: Boolean,
    ) {
        val repeatDate = task.repeatDate ?: return
        if (held?.isOn(task.task.id, repeatDate) == true) undo() else sendNow()
        val mark = HelperMark(task.task.id, repeatDate, task.title, if (isDone) MarkAs.DONE else MarkAs.SKIPPED)
        add(mark)
        held = mark
        scope.launch {
            delay(UNDO_HOLD)
            if (held === mark) sendNow()
        }
    }

    fun undo() {
        held?.let { marks -= it }
        held = null
    }

    /** [task] is not done after all: a mark that is held is dropped, and else the server is told at once. */
    fun takeBack(task: HelperOpenedTask) {
        val repeatDate = task.repeatDate ?: return
        if (held?.isOn(task.task.id, repeatDate) == true) {
            undo()
        } else {
            sendNow()
            val mark = HelperMark(task.task.id, repeatDate, task.title, MarkAs.NOT_DONE)
            add(mark)
            send(mark)
        }
    }

    fun sendNow() {
        val mark = held ?: return
        held = null
        send(mark)
    }

    private fun add(mark: HelperMark) {
        val shown = page.shown()
        marks = marks.filter { shown != null && it.isNewerThan(shown) } + mark
    }

    /** Sends [mark] when those before it have been answered, so that the last press on a task counts. */
    private fun send(mark: HelperMark) {
        val before = underway.toList()
        val sending =
            scope.async {
                before.awaitAll()
                val actions = listOf(mark.action)
                val result = page.send(actions)
                val isDone = result == HelperSendResult.Done
                val shownAt = page.shown()?.fetchedAt
                if (isDone && shownAt != null) mark.doneAt = shownAt else marks -= mark
                if (!isDone) problems.add(PageProblem(mark.title, result.words(actions)))
                isDone
            }
        underway += sending
        sending.invokeOnCompletion { underway -= sending }
    }

    fun areSent(): Boolean = held == null && underway.isEmpty()

    /** Sends what is held and waits for the answers; returns whether the server has done all of it. */
    suspend fun finish(): Boolean {
        sendNow()
        return underway.toList().awaitAll().all { it }
    }
}

/**
 * Below the page and what lies over it, so that it hides nothing: the mark that is held, what was not done, and
 * that a task was sent for the user, [nickname], to approve.
 */
@Composable
internal fun PageNotes(
    doing: HelperDoing,
    nickname: String,
) {
    val problems = doing.problems.all
    if (problems.isNotEmpty()) ProblemsNote(problems, doing.problems::clear)
    doing.marks.held?.let { MarkNote(it, doing.marks::undo) }
    if (doing.changes.isProposed) ProposedNote(nickname) { doing.changes.isProposed = false }
}

/** The added task waits for approval (AC-13). It goes by itself, as the task's row says the same. */
@Composable
private fun ProposedNote(
    nickname: String,
    onSaid: () -> Unit,
) {
    LaunchedEffect(Unit) {
        delay(MESSAGE_TIME)
        onSaid()
    }
    val colors = MaterialTheme.colorScheme
    NoteBar(colors.inverseSurface, Modifier.testTag(HelperTags.PROPOSED).isReadOut()) {
        Text(
            stringResource(Res.string.helper_proposed, nickname),
            Modifier.weight(1f).padding(top = 12.dp, end = 12.dp, bottom = 12.dp),
            color = colors.inverseOnSurface,
            style = MaterialTheme.typography.bodyLarge,
        )
    }
}

@Composable
private fun MarkNote(
    mark: HelperMark,
    onUndo: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val words = if (mark.mark == MarkAs.DONE) Res.string.helper_will_be_done else Res.string.helper_will_be_skipped
    NoteBar(colors.inverseSurface, Modifier.testTag(HelperTags.MARK_NOTE).isReadOut()) {
        Text(
            stringResource(words, mark.title),
            Modifier.weight(1f),
            color = colors.inverseOnSurface,
            style = MaterialTheme.typography.bodyLarge,
        )
        TextButton(onClick = onUndo, modifier = Modifier.testTag(HelperTags.MARK_UNDO)) {
            Text(stringResource(Res.string.undo), color = colors.inversePrimary)
        }
    }
}

/** What went wrong, once for all tasks it is the same for. */
@Composable
private fun ProblemsNote(
    problems: List<PageProblem>,
    onOk: () -> Unit,
) {
    NoteBar(MaterialTheme.colorScheme.surfaceContainerLowest) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            problems.groupBy { it.words }.forEach { (words, same) ->
                Column {
                    same.forEach {
                        val title = it.title ?: stringResource(it.about)
                        Text(title, style = MaterialTheme.typography.titleSmall)
                    }
                    SendProblem(words)
                }
            }
        }
        TextButton(onClick = onOk, modifier = Modifier.testTag(HelperTags.SEND_PROBLEM_OK)) {
            Text(stringResource(Res.string.helper_note_ok))
        }
    }
}

@Composable
private fun NoteBar(
    color: Color,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        Surface(
            modifier.widthIn(max = SHEET_WIDTH).fillMaxWidth(),
            shape = MaterialTheme.shapes.medium,
            color = color,
        ) {
            Row(
                Modifier.padding(start = 16.dp, top = 4.dp, end = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }
    }
}
