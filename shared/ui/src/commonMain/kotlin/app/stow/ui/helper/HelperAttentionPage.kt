package app.stow.ui.helper

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.api.helper.HelperAlertDto
import app.stow.api.helper.HelperPlan
import app.stow.client.helper.HelperAttentionRow
import app.stow.client.helper.HelperAttentionView
import app.stow.client.helper.HelperTasksView
import app.stow.domain.Now
import app.stow.domain.helper.AlertKind
import app.stow.ui.pictogram.rememberPictograms
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_alert_done
import app.stow.ui.resources.helper_alert_done_by_at_risk
import app.stow.ui.resources.helper_alert_done_day
import app.stow.ui.resources.helper_alert_late
import app.stow.ui.resources.helper_alert_late_day
import app.stow.ui.resources.helper_alert_not_done
import app.stow.ui.resources.helper_alert_sliding
import app.stow.ui.resources.helper_alert_waiting
import app.stow.ui.resources.helper_area_attention
import app.stow.ui.resources.helper_attention_handled
import app.stow.ui.resources.helper_attention_handled_name
import app.stow.ui.resources.helper_attention_none
import app.stow.ui.resources.helper_attention_not_allowed
import app.stow.ui.resources.helper_statistics_moved
import app.stow.ui.today.hourMinute
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.format
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

/** From the edge of a row to its words: the picture and the space after it. */
private val WORDS_START = 38.dp

/**
 * The Attention area (slice 005 AC-23): what needs the helper, in the order of [HelperAttentionView], each with a
 * button that marks it Handled. A calm line when there is nothing, and another while the helper may see none of it
 * (AC-20). [zone] is that of the time a task was marked done.
 */
@Composable
internal fun AttentionPage(
    plan: HelperPlan,
    now: Now,
    zone: TimeZone,
    isWide: Boolean,
    handling: HelperHandling,
    openTask: OpenTask?,
    onOpenTask: (OpenTask) -> Unit,
) {
    val rows = remember(plan) { HelperAttentionView.rows(plan) }
    val tasks = remember(plan) { plan.tasks.associateBy { it.id } }
    val tags = rows.map { it.tag() }
    val catalogue = rememberPictograms(wanted = true)
    val focus = remember { AttentionFocus() }
    // Found while the rows that go are still there, as their focus goes with them.
    val moveOn = remember(tags) { focus.whenOnly(tags) }
    LaunchedEffect(tags) {
        handling.keepOnly(tags)
        focus.show(tags)
        moveOn?.invoke()
    }

    PageHeading(stringResource(Res.string.helper_area_attention), Modifier.focusFromCode(focus.heading))
    if (rows.isEmpty()) {
        NoAttention(isAllowed = plan.alerts != null || plan.waiting != null || plan.sliding != null)
        return
    }
    Panel(title = null, below = null) {
        WithDividers(rows, { it.tag() }) { row ->
            val tag = row.tag()
            val open = OpenTask(row.taskId, row.repeatDate)
            val isInPlan =
                remember(plan, now, open) { HelperTasksView.opened(plan, open.taskId, open.repeatDate, now) != null }
            val line: @Composable (Modifier) -> Unit = { modifier ->
                AttentionLine(tag, open == openTask, { onOpenTask(open) }.takeIf { isInPlan }, modifier) {
                    tasks[row.taskId]?.let { TaskPicture(it.pictogram, it.type, catalogue) }
                    Column(Modifier.weight(1f)) { RowWords(row, now, zone) }
                }
            }
            val button: @Composable () -> Unit = {
                HandledButton(row.title, tag, focus) { handling.mark(tag, row.handled) }
            }
            if (isWide) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    line(Modifier.weight(1f))
                    button()
                }
            } else {
                line(Modifier)
                Box(Modifier.padding(start = WORDS_START, bottom = 12.dp)) { button() }
            }
            handling.problem(tag)?.let {
                Box(Modifier.padding(start = WORDS_START, bottom = 12.dp)) { SendProblem(it) }
            }
        }
    }
}

private fun HelperAttentionRow.tag(): String =
    when (this) {
        is HelperAttentionRow.Open -> HelperTags.alert(alert.id)
        is HelperAttentionRow.Waiting -> HelperTags.attentionWaiting(taskId, repeatDate)
        is HelperAttentionRow.Sliding -> HelperTags.attentionSliding(taskId, repeatDate)
        is HelperAttentionRow.Done -> HelperTags.alert(alert.id)
    }

/** The line in place of the rows, also when the helper may see only some of what could be there. */
@Composable
private fun NoAttention(isAllowed: Boolean) {
    val words = if (isAllowed) Res.string.helper_attention_none else Res.string.helper_attention_not_allowed
    val tag = if (isAllowed) HelperTags.ATTENTION_NONE else HelperTags.ATTENTION_NOT_ALLOWED
    Text(
        stringResource(words),
        Modifier.testTag(tag).semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodyLarge,
    )
}

/** What a row says, read as one; it opens its task with [onOpen], if there is anything to open. */
@Composable
private fun AttentionLine(
    tag: String,
    isOpen: Boolean,
    onOpen: (() -> Unit)?,
    modifier: Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Box(modifier) {
        if (onOpen != null) {
            OpeningRow(tag, isOpen, onOpen, content)
        } else {
            Row(
                Modifier
                    .fillMaxWidth()
                    .testTag(tag)
                    .semantics(mergeDescendants = true) {}
                    .heightIn(min = 48.dp)
                    .padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                content = content,
            )
        }
    }
}

/** Not turned off while it is sent, so that the focus stays on it when that fails (AC-44). */
@Composable
private fun HandledButton(
    title: String,
    row: String,
    focus: AttentionFocus,
    onHandled: () -> Unit,
) {
    val name = stringResource(Res.string.helper_attention_handled_name, title)
    OutlinedButton(
        onClick = onHandled,
        modifier =
            Modifier
                .focusRequester(focus.button(row))
                .onFocusChanged { focus.onButton(row, it.isFocused) }
                .testTag(HelperTags.handled(row))
                .semantics { contentDescription = name },
    ) {
        Text(stringResource(Res.string.helper_attention_handled))
    }
}

@Composable
private fun RowWords(
    row: HelperAttentionRow,
    now: Now,
    zone: TimeZone,
) {
    when (row) {
        is HelperAttentionRow.Open -> {
            Sentence(alertWords(row.alert, now.date))
        }

        is HelperAttentionRow.Waiting -> {
            Sentence(stringResource(Res.string.helper_alert_waiting, row.title))
            row.waitingSince?.let { QuietText(waitingSinceWords(it)) }
        }

        is HelperAttentionRow.Sliding -> {
            Sentence(stringResource(Res.string.helper_alert_sliding, row.title))
            QuietText(pluralStringResource(Res.plurals.helper_statistics_moved, row.moves, row.moves))
        }

        is HelperAttentionRow.Done -> {
            Sentence(row.title)
            row.alert.closedAt?.let { QuietText(doneWords(it, now.date, zone)) }
        }
    }
}

@Composable
private fun Sentence(words: String) {
    Text(words, style = MaterialTheme.typography.bodyLarge)
}

/** What an alert says on [today] (AC-35). Only the title if it lacks the day or time its sentence names. */
@Composable
internal fun alertWords(
    alert: HelperAlertDto,
    today: LocalDate,
): String {
    val title = alert.title
    val day = alert.date?.let { dateInSentence(it) }
    val time = alert.time?.format(hourMinute)
    val doneBy = alert.doneBy?.let { dateInSentence(it) }
    return when {
        alert.kind == AlertKind.WAITING -> {
            stringResource(Res.string.helper_alert_waiting, title)
        }

        alert.kind == AlertKind.KEEPS_SLIDING -> {
            stringResource(Res.string.helper_alert_sliding, title)
        }

        day == null -> {
            title
        }

        alert.kind == AlertKind.NOT_DONE -> {
            stringResource(Res.string.helper_alert_not_done, title, day)
        }

        alert.kind == AlertKind.DONE_BY_AT_RISK && doneBy != null -> {
            stringResource(Res.string.helper_alert_done_by_at_risk, title, doneBy, day)
        }

        alert.kind == AlertKind.LATE && time != null -> {
            if (alert.date == today) {
                stringResource(Res.string.helper_alert_late, title, time)
            } else {
                stringResource(Res.string.helper_alert_late_day, title, day, time)
            }
        }

        else -> {
            title
        }
    }
}

/** A date inside a sentence, as "torsdag 17/12". */
@Composable
internal fun dateInSentence(date: LocalDate): String = dateWords(date).lowercase()

/** When the task was marked done (AC-36): the time, and the day too when that is not [today]. */
@Composable
internal fun doneWords(
    closedAt: Instant,
    today: LocalDate,
    zone: TimeZone,
): String {
    val done = closedAt.toLocalDateTime(zone)
    val time = done.time.format(hourMinute)
    return if (done.date == today) {
        stringResource(Res.string.helper_alert_done, time)
    } else {
        stringResource(Res.string.helper_alert_done_day, dateInSentence(done.date), time)
    }
}

/**
 * Where the keyboard goes when the row whose Handled button has the focus is gone (AC-44): to that button of the row
 * that took its place, else of the one before, else to the [heading]. Rows are named by their tags.
 */
private class AttentionFocus {
    val heading = FocusFromCode()
    private val buttons = mutableMapOf<String, FocusRequester>()
    private var shown = emptyList<String>()
    private var focused: String? = null

    fun button(row: String): FocusRequester = buttons.getOrPut(row) { FocusRequester() }

    fun onButton(
        row: String,
        isFocused: Boolean,
    ) {
        if (isFocused) {
            focused = row
        } else if (focused == row) {
            focused = null
        }
    }

    /** What moves the focus on once only [rows] are left; null when it can stay where it is. */
    fun whenOnly(rows: List<String>): (() -> Unit)? {
        val place = shown.indexOf(focused)
        if (place < 0 || focused in rows) return null
        val next =
            shown.drop(place + 1).firstOrNull { it in rows } ?: shown.take(place).lastOrNull { it in rows }
        return if (next != null) ({ button(next).requestFocus() }) else heading::request
    }

    /** Only [rows] are on the page now. */
    fun show(rows: List<String>) {
        shown = rows
        buttons.keys.retainAll(rows.toSet())
        if (focused !in rows) focused = null
    }
}
