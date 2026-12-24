package app.stow.ui.helpers

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.api.helper.HelperActivityDto
import app.stow.api.helper.SentAlertDto
import app.stow.client.helpers.PagedListState
import app.stow.domain.helper.AlertEnd
import app.stow.ui.helper.Problem
import app.stow.ui.helper.QuietText
import app.stow.ui.helper.alertWords
import app.stow.ui.helper.dateWords
import app.stow.ui.helper.doneWords
import app.stow.ui.helper.isReadOut
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_checking
import app.stow.ui.resources.helper_try_again
import app.stow.ui.resources.helpers_activity
import app.stow.ui.resources.helpers_activity_none
import app.stow.ui.resources.helpers_back
import app.stow.ui.resources.helpers_list_at
import app.stow.ui.resources.helpers_list_by
import app.stow.ui.resources.helpers_list_more
import app.stow.ui.resources.helpers_no_contact
import app.stow.ui.resources.helpers_sent_alerts
import app.stow.ui.resources.helpers_sent_alerts_none
import app.stow.ui.resources.helpers_yesterday
import app.stow.ui.resources.next_due_today
import app.stow.ui.today.hourMinute
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.format
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

/** Every change helpers made, newest first, with who made it and when (slice 005 AC-40). */
@Composable
internal fun HelperActivityPage(
    state: PagedListState<HelperActivityDto>,
    zone: TimeZone,
    today: () -> LocalDate,
    actions: HelperListActions,
) = ListPage(Res.string.helpers_activity, Res.string.helpers_activity_none, state, actions) { entries ->
    Days(entries, { it.madeAt }, zone, today()) { did ->
        Entry(HelpersTags.activityEntry(did.id)) {
            BodyText(did.words())
            QuietText(byWords(did.nickname, did.madeAt, zone))
        }
    }
}

/**
 * Every alert helpers were sent, newest first (slice 005 AC-40), in the words the helper saw on the day it was sent.
 * Of how it went, only that the task was marked done is told, as the helper was told.
 */
@Composable
internal fun SentAlertsPage(
    state: PagedListState<SentAlertDto>,
    zone: TimeZone,
    today: () -> LocalDate,
    actions: HelperListActions,
) = ListPage(Res.string.helpers_sent_alerts, Res.string.helpers_sent_alerts_none, state, actions) { entries ->
    Days(entries, { it.alert.madeAt }, zone, today()) { sent ->
        val alert = sent.alert
        val sentOn = alert.madeAt.toLocalDateTime(zone).date
        Entry(HelpersTags.sentAlert(alert.id)) {
            BodyText(alertWords(alert, sentOn))
            alert.closedAt?.takeIf { alert.end == AlertEnd.DONE }?.let { QuietText(doneWords(it, sentOn, zone)) }
            QuietText(byWords(sent.nickname, alert.madeAt, zone))
        }
    }
}

/**
 * The page of one list: [title], the entries as [content] shows them or [none], and the button for older ones. What
 * went wrong stays above the part that scrolls, as on the Helpers page.
 */
@Composable
private fun <T> ListPage(
    title: StringResource,
    none: StringResource,
    state: PagedListState<T>,
    actions: HelperListActions,
    content: @Composable ColumnScope.(List<T>) -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        if (state.noContact) {
            val place = Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp)
            Problem(Res.string.helpers_no_contact, place, HelpersTags.LIST_PROBLEM)
        }
        ScrollingPage {
            Text(
                stringResource(title),
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleLarge,
            )
            val entries = state.entries
            when {
                entries == null -> if (!state.noContact) BodyText(stringResource(Res.string.helper_checking))
                entries.isEmpty() -> BodyText(stringResource(none), Modifier.testTag(HelpersTags.LIST_NONE).isReadOut())
                else -> content(entries)
            }
            if (state.hasMore) {
                OtherButton(Res.string.helpers_list_more, HelpersTags.LIST_MORE, onClick = actions::more)
            } else if (state.noContact) {
                OtherButton(Res.string.helper_try_again, HelpersTags.LIST_RETRY, onClick = actions::retry)
            }
            QuietButton(Res.string.helpers_back, HelpersTags.BACK, actions::back)
        }
    }
}

/** The [entries], each as [content] shows it, under the day it was made. */
@Composable
private fun <T> Days(
    entries: List<T>,
    madeAt: (T) -> Instant,
    zone: TimeZone,
    today: LocalDate,
    content: @Composable (T) -> Unit,
) {
    entries.groupBy { madeAt(it).toLocalDateTime(zone).date }.forEach { (day, ofDay) ->
        Text(
            dayTitle(day, today),
            Modifier.padding(top = 16.dp).semantics { heading() },
            style = MaterialTheme.typography.titleMedium,
        )
        ofDay.forEach { content(it) }
    }
}

@Composable
private fun dayTitle(
    day: LocalDate,
    today: LocalDate,
): String =
    when (day) {
        today -> stringResource(Res.string.next_due_today)
        today.minus(1, DateTimeUnit.DAY) -> stringResource(Res.string.helpers_yesterday)
        else -> dateWords(day)
    }

/** Read as one by a screen reader (AC-44). */
@Composable
private fun Entry(
    tag: String,
    content: @Composable ColumnScope.() -> Unit,
) = Column(Modifier.padding(vertical = 4.dp).testTag(tag).semantics(mergeDescendants = true) {}, content = content)

/** Who did it or was told, and the time; only the time when the name is not known. */
@Composable
private fun byWords(
    nickname: String?,
    madeAt: Instant,
    zone: TimeZone,
): String {
    val time = madeAt.toLocalDateTime(zone).time.format(hourMinute)
    return if (nickname == null) {
        stringResource(Res.string.helpers_list_at, time)
    } else {
        stringResource(Res.string.helpers_list_by, nickname, time)
    }
}
