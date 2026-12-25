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
import app.stow.client.helper.HelperSendResult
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

/** A task that will be marked as done, or else as skipped. */
internal class HeldMark(
    val taskId: String,
    val repeatDate: LocalDate,
    val title: String,
    val isDone: Boolean,
) {
    val action: Action
        get() {
            val skipped = Action.MarkSkipped("", taskId, repeatDate)
            return if (isDone) Action.MarkDone("", taskId, repeatDate) else skipped
        }
}

/**
 * Done and Skip (slice 005 AC-34), which the server cannot take back: each is [held] for [UNDO_HOLD], as on the phone,
 * and then sent. One is held at a time: a mark on another task sends the held one at once, as [sendNow] does, and one
 * on the same task replaces it, as the helper has thought again.
 */
@Stable
internal class HelperMarks(
    private val send: suspend (List<Action>) -> HelperSendResult,
    private val scope: CoroutineScope,
    private val problems: PageProblems,
) {
    var held by mutableStateOf<HeldMark?>(null)
        private set
    private val underway = mutableSetOf<Deferred<Boolean>>()

    fun hold(
        task: HelperOpenedTask,
        isDone: Boolean,
    ) {
        val repeatDate = task.repeatDate ?: return
        if (held?.let { it.taskId == task.task.id && it.repeatDate == repeatDate } != true) sendNow()
        val mark = HeldMark(task.task.id, repeatDate, task.title, isDone)
        held = mark
        scope.launch {
            delay(UNDO_HOLD)
            if (held === mark) sendNow()
        }
    }

    fun undo() {
        held = null
    }

    fun sendNow() {
        val mark = held ?: return
        held = null
        val actions = listOf(mark.action)
        val sending =
            scope.async {
                val result = send(actions)
                val isDone = result == HelperSendResult.Done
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
    mark: HeldMark,
    onUndo: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val words = if (mark.isDone) Res.string.helper_will_be_done else Res.string.helper_will_be_skipped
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
