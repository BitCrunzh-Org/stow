package app.stow.ui.text

import androidx.compose.runtime.Composable
import app.stow.client.views.MoveWhy
import kotlinx.datetime.format
import org.jetbrains.compose.resources.stringResource

/** Why a task moved in plain words (AC-34, AC-38), with the task room was made for and the next date. */
@Composable
internal fun MoveWhy.words(): String {
    val next = nextDate?.format(dayMonth)
    return stringResource(key.plainWords(), madeRoomFor.orEmpty(), next.orEmpty())
}
