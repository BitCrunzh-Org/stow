package app.stow.ui.helpers

import androidx.compose.runtime.Composable
import app.stow.api.helper.HelperActivityDto
import app.stow.api.helper.HelperActivityKind
import app.stow.ui.helper.dateInSentence
import app.stow.ui.resources.Res
import app.stow.ui.resources.helpers_did_added
import app.stow.ui.resources.helpers_did_busy
import app.stow.ui.resources.helpers_did_capacity
import app.stow.ui.resources.helpers_did_deleted
import app.stow.ui.resources.helpers_did_dismissed
import app.stow.ui.resources.helpers_did_done
import app.stow.ui.resources.helpers_did_edited
import app.stow.ui.resources.helpers_did_edited_day
import app.stow.ui.resources.helpers_did_edited_once
import app.stow.ui.resources.helpers_did_keep
import app.stow.ui.resources.helpers_did_let_go
import app.stow.ui.resources.helpers_did_moved
import app.stow.ui.resources.helpers_did_moved_cancelled
import app.stow.ui.resources.helpers_did_moved_expired
import app.stow.ui.resources.helpers_did_moved_only
import app.stow.ui.resources.helpers_did_moved_waiting
import app.stow.ui.resources.helpers_did_planning
import app.stow.ui.resources.helpers_did_push_undone
import app.stow.ui.resources.helpers_did_push_undone_only
import app.stow.ui.resources.helpers_did_pushed
import app.stow.ui.resources.helpers_did_pushed_only
import app.stow.ui.resources.helpers_did_reminders
import app.stow.ui.resources.helpers_did_replanned
import app.stow.ui.resources.helpers_did_skipped
import app.stow.ui.resources.helpers_did_smaller
import app.stow.ui.resources.helpers_did_ticked
import app.stow.ui.resources.helpers_did_undone
import app.stow.ui.resources.helpers_did_undone_only
import app.stow.ui.resources.helpers_did_unknown
import app.stow.ui.resources.helpers_did_unmarked
import app.stow.ui.resources.helpers_did_unticked
import app.stow.ui.resources.helpers_did_views
import app.stow.ui.resources.helpers_did_waking
import org.jetbrains.compose.resources.PluralStringResource
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

// A map for each shape of sentence rather than one `when`: so many branches are over detekt's complexity limit.
// HelperActivityScreenTest checks that every kind has its words.

/** With the title of the task. Also for an entry that lacks what its longer sentence below names. */
private val aboutTask: Map<HelperActivityKind, StringResource> =
    mapOf(
        HelperActivityKind.ADDED to Res.string.helpers_did_added,
        HelperActivityKind.EDITED to Res.string.helpers_did_edited,
        HelperActivityKind.EDITED_ONCE to Res.string.helpers_did_edited,
        HelperActivityKind.DELETED to Res.string.helpers_did_deleted,
        HelperActivityKind.MOVED to Res.string.helpers_did_moved_only,
        HelperActivityKind.MOVED_TO_WAITING to Res.string.helpers_did_moved_waiting,
        HelperActivityKind.MOVED_CANCELLED to Res.string.helpers_did_moved_cancelled,
        HelperActivityKind.MOVED_EXPIRED to Res.string.helpers_did_moved_expired,
        HelperActivityKind.REPLANNED to Res.string.helpers_did_replanned,
        HelperActivityKind.MOVE_UNDONE to Res.string.helpers_did_undone_only,
        HelperActivityKind.DONE to Res.string.helpers_did_done,
        HelperActivityKind.UNMARKED to Res.string.helpers_did_unmarked,
        HelperActivityKind.SKIPPED to Res.string.helpers_did_skipped,
        HelperActivityKind.SUBTASK_TICKED to Res.string.helpers_did_edited,
        HelperActivityKind.SUBTASK_UNTICKED to Res.string.helpers_did_edited,
        HelperActivityKind.SLIDING_KEEP to Res.string.helpers_did_keep,
        HelperActivityKind.SLIDING_SMALLER to Res.string.helpers_did_smaller,
        HelperActivityKind.SLIDING_LET_GO to Res.string.helpers_did_let_go,
        HelperActivityKind.SLIDING_DISMISSED to Res.string.helpers_did_dismissed,
    )

/** With the title of the task and a day. */
private val withDay: Map<HelperActivityKind, StringResource> =
    mapOf(
        HelperActivityKind.EDITED to Res.string.helpers_did_edited_day,
        HelperActivityKind.EDITED_ONCE to Res.string.helpers_did_edited_once,
        HelperActivityKind.MOVED to Res.string.helpers_did_moved,
        HelperActivityKind.MOVE_UNDONE to Res.string.helpers_did_undone,
    )

/** With the title of the task and of the subtask. */
private val withSubtask: Map<HelperActivityKind, StringResource> =
    mapOf(
        HelperActivityKind.SUBTASK_TICKED to Res.string.helpers_did_ticked,
        HelperActivityKind.SUBTASK_UNTICKED to Res.string.helpers_did_unticked,
    )

/** With the number of tasks. */
private val withCount: Map<HelperActivityKind, PluralStringResource> =
    mapOf(
        HelperActivityKind.DAY_PUSHED to Res.plurals.helpers_did_pushed,
        HelperActivityKind.PUSH_UNDONE to Res.plurals.helpers_did_push_undone,
    )

/** Not about one task. */
private val withoutTask: Map<HelperActivityKind, StringResource> =
    mapOf(
        HelperActivityKind.DAY_PUSHED to Res.string.helpers_did_pushed_only,
        HelperActivityKind.PUSH_UNDONE to Res.string.helpers_did_push_undone_only,
        HelperActivityKind.CAPACITY_CHANGED to Res.string.helpers_did_capacity,
        HelperActivityKind.WAKING_HOURS_CHANGED to Res.string.helpers_did_waking,
        HelperActivityKind.BUSY_TIME_CHANGED to Res.string.helpers_did_busy,
        HelperActivityKind.PLAN_SETTINGS_CHANGED to Res.string.helpers_did_planning,
        HelperActivityKind.VIEW_SETTINGS_CHANGED to Res.string.helpers_did_views,
        HelperActivityKind.REMINDER_SETTINGS_CHANGED to Res.string.helpers_did_reminders,
    )

/** What the helper did (slice 005 AC-40); less when the entry lacks what its sentence names. */
@Composable
internal fun HelperActivityDto.words(): String {
    val counted = withCount[kind]
    val number = count
    val about = aboutTask[kind]
    val task = title
    return when {
        counted != null && number != null -> pluralStringResource(counted, number, number)
        about != null && task != null -> longerWords(task) ?: stringResource(about, task)
        else -> stringResource(withoutTask[kind] ?: Res.string.helpers_did_unknown)
    }
}

/** What was done to [task] with the day or the subtask; null when there is none to name. */
@Composable
private fun HelperActivityDto.longerWords(task: String): String? {
    val ofDay = withDay[kind]
    val date = day
    val ofSubtask = withSubtask[kind]
    val ticked = subtask
    return when {
        ofDay != null && date != null -> stringResource(ofDay, task, dateInSentence(date))
        ofSubtask != null && ticked != null -> stringResource(ofSubtask, task, ticked)
        else -> null
    }
}
