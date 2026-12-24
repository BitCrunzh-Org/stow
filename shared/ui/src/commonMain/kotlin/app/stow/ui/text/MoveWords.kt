package app.stow.ui.text

import androidx.compose.runtime.Composable
import app.stow.api.MoveTargetDto
import app.stow.client.views.MoveWhy
import app.stow.ui.resources.Res
import app.stow.ui.resources.history_cancelled
import app.stow.ui.resources.history_expired
import app.stow.ui.resources.history_moved
import app.stow.ui.resources.history_to_waiting
import kotlinx.datetime.LocalDate
import kotlinx.datetime.format
import org.jetbrains.compose.resources.stringResource

/** Why a task moved in plain words (AC-34, AC-38), with the task room was made for and the next date. */
@Composable
internal fun MoveWhy.words(): String {
    val next = nextDate?.format(dayMonth)
    return stringResource(key.plainWords(), madeRoomFor.orEmpty(), next.orEmpty())
}

/** From which day to where a task moved, by day/month (AC-38). */
@Composable
internal fun moveWhereWords(
    fromDate: LocalDate,
    to: MoveTargetDto,
): String {
    val from = fromDate.format(dayMonth)
    return when (to) {
        is MoveTargetDto.Slot -> stringResource(Res.string.history_moved, from, to.date.format(dayMonth))
        MoveTargetDto.Waiting -> stringResource(Res.string.history_to_waiting, from)
        MoveTargetDto.Cancelled -> stringResource(Res.string.history_cancelled, from)
        MoveTargetDto.Expired -> stringResource(Res.string.history_expired, from)
    }
}
