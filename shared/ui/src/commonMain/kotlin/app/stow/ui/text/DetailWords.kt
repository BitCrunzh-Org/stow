package app.stow.ui.text

import app.stow.ui.resources.Res
import app.stow.ui.resources.detail_anchor_icon
import app.stow.ui.resources.detail_busy_time
import app.stow.ui.resources.detail_day_load
import app.stow.ui.resources.detail_done_count
import app.stow.ui.resources.detail_energy
import app.stow.ui.resources.detail_icons
import app.stow.ui.resources.detail_moved_mark
import app.stow.ui.resources.detail_priority_mark
import app.stow.ui.resources.detail_task_note
import app.stow.ui.resources.detail_tasks_per_day
import app.stow.ui.resources.detail_then_line
import app.stow.ui.resources.detail_time
import app.stow.ui.settings.ViewDetail
import org.jetbrains.compose.resources.StringResource

/** The words of a detail switch in the view settings (AC-35). */
fun ViewDetail.label(): StringResource =
    when (this) {
        ViewDetail.TIME -> Res.string.detail_time
        ViewDetail.ANCHOR_ICON -> Res.string.detail_anchor_icon
        ViewDetail.ENERGY -> Res.string.detail_energy
        ViewDetail.PRIORITY_MARK -> Res.string.detail_priority_mark
        ViewDetail.THEN_LINE -> Res.string.detail_then_line
        ViewDetail.DONE_COUNT -> Res.string.detail_done_count
        ViewDetail.DAY_LOAD -> Res.string.detail_day_load
        ViewDetail.TASKS_PER_DAY -> Res.string.detail_tasks_per_day
        ViewDetail.BUSY_TIME -> Res.string.detail_busy_time
        ViewDetail.MOVED_MARK -> Res.string.detail_moved_mark
        ViewDetail.TASK_NOTE -> Res.string.detail_task_note
        ViewDetail.ICONS -> Res.string.detail_icons
    }
