package app.stow.ui.helper

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import app.stow.api.RepeatRuleDto
import app.stow.api.SmallerTaskDto
import app.stow.client.views.FormProblem
import app.stow.client.views.titleProblem
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import app.stow.ui.checkins.words
import app.stow.ui.resources.Res
import app.stow.ui.resources.checkin_smaller
import app.stow.ui.resources.helper_attention_handled
import app.stow.ui.resources.helper_attention_handled_name
import app.stow.ui.resources.helper_form_title
import app.stow.ui.resources.helper_sliding_answer_name
import app.stow.ui.resources.helper_smaller_once
import app.stow.ui.resources.task_form_save
import app.stow.ui.resources.week_cancel
import app.stow.ui.task.EnergyChoices
import app.stow.ui.task.OverPage
import app.stow.ui.task.Problems
import app.stow.ui.task.TitleInput
import org.jetbrains.compose.resources.stringResource

/** Marks [row], about the task [title], as Handled. */
@Composable
internal fun HandledButton(
    title: String,
    row: String,
    focus: HelperAttentionFocus,
    onHandled: () -> Unit,
) {
    val name = stringResource(Res.string.helper_attention_handled_name, title)
    val words = stringResource(Res.string.helper_attention_handled)
    AttentionButton(words, name, row, HelperTags.handled(row), focus, onHandled)
}

/** The answers to "This one keeps sliding" about the task [title] of [row] (slice 005 AC-39). */
@Composable
internal fun AnswerButtons(
    title: String,
    row: String,
    focus: HelperAttentionFocus,
    onAnswer: (CheckInAnswer) -> Unit,
) {
    CheckInKind.KEEPS_SLIDING.answers.forEach { answer ->
        val words = stringResource(answer.words())
        val name = stringResource(Res.string.helper_sliding_answer_name, words, title)
        AttentionButton(words, name, row, HelperTags.answer(row, answer), focus) { onAnswer(answer) }
    }
}

/** Not turned off while it is sent, so that the focus stays on it when that fails (AC-44). */
@Composable
private fun AttentionButton(
    words: String,
    name: String,
    row: String,
    tag: String,
    focus: HelperAttentionFocus,
    onClick: () -> Unit,
) {
    ChangeOutlinedButton(
        onClick = onClick,
        modifier =
            Modifier
                .focusRequester(focus.button(tag))
                .onFocusChanged { focus.onButton(row, tag, it.isFocused) }
                .testTag(tag)
                .semantics { contentDescription = name },
    ) {
        Text(words)
    }
}

/** What an answer needs before it is sent. */
@Composable
internal fun AnswerSheet(
    open: OpenAnswer,
    handling: HelperHandling,
    isWide: Boolean,
) {
    if (open.answer == CheckInAnswer.SMALLER) {
        SmallerForm(open, handling, isWide)
    } else {
        DeleteQuestion(
            title = open.task.title,
            repeats = false,
            problem = handling.problem(open.row),
            isWide = isWide,
            onDelete = { handling.send(open) },
            onCancel = handling::cancel,
        )
    }
}

/** The title and energy the task gets: first its title and one point less, and never more than it has. */
@Composable
private fun SmallerForm(
    open: OpenAnswer,
    handling: HelperHandling,
    isWide: Boolean,
) {
    val task = open.task
    var title by remember(open) { mutableStateOf(task.title) }
    var energy by remember(open) { mutableIntStateOf((task.energy - 1).coerceAtLeast(1)) }
    var problem by remember(open) { mutableStateOf<FormProblem?>(null) }
    OverPage(isWide, HelperTags.SMALLER, handling::cancel, isTyped = true) {
        Text(
            stringResource(Res.string.checkin_smaller),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge,
        )
        if (task.task.repeat != RepeatRuleDto.None) {
            Text(stringResource(Res.string.helper_smaller_once), style = MaterialTheme.typography.bodyLarge)
        }
        TitleInput(title, { title = it }, Res.string.helper_form_title)
        EnergyChoices(energy, most = task.energy) { energy = it }
        val titleProblem = problem
        if (titleProblem == null) SendProblem(handling.problem(open.row)) else Problems(setOf(titleProblem))
        Button(
            onClick = {
                val saved = title.trim()
                problem = titleProblem(saved)
                if (problem == null) handling.send(open, SmallerTaskDto(saved, energy))
            },
            modifier = Modifier.fillMaxWidth().testTag(HelperTags.SMALLER_SAVE),
        ) {
            Text(stringResource(Res.string.task_form_save))
        }
        OutlinedButton(
            onClick = handling::cancel,
            modifier = Modifier.fillMaxWidth().testTag(HelperTags.SMALLER_CANCEL),
        ) {
            Text(stringResource(Res.string.week_cancel))
        }
    }
}
