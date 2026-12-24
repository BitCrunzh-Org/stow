package app.stow.ui.checkins

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import app.stow.ui.resources.Res
import app.stow.ui.resources.checkin_appointment_question
import app.stow.ui.resources.checkin_as_planned
import app.stow.ui.resources.checkin_day_question
import app.stow.ui.resources.checkin_dismiss
import app.stow.ui.resources.checkin_follow_up_add
import app.stow.ui.resources.checkin_follow_up_close
import app.stow.ui.resources.checkin_follow_up_offer
import app.stow.ui.resources.checkin_heavier
import app.stow.ui.resources.checkin_keep
import app.stow.ui.resources.checkin_keeps_sliding_question
import app.stow.ui.resources.checkin_let_go
import app.stow.ui.resources.checkin_let_go_no
import app.stow.ui.resources.checkin_let_go_question
import app.stow.ui.resources.checkin_let_go_yes
import app.stow.ui.resources.checkin_lighter
import app.stow.ui.resources.checkin_no
import app.stow.ui.resources.checkin_smaller
import app.stow.ui.resources.checkin_yes
import app.stow.ui.resources.ic_close
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource

/** The most room the cards take at the top of Today; more scrolls. */
private val MAX_HEIGHT = 360.dp

/**
 * The check-in cards in Today (spec 004 AC-17 … AC-20, AC-23): the Let it go question while it is asked, the
 * follow-up offer while it shows, then one card per question with its answers and a dismiss control.
 * Below them in the same room is [more], when there is more to answer. Nothing at all while there is nothing to ask.
 * Stateless; shows [state] and reports taps to [actions].
 */
@Composable
fun CheckInCards(
    state: CheckInState,
    actions: CheckInActions,
    more: (@Composable () -> Unit)? = null,
) {
    val hasQuestions = state.cards.isNotEmpty() || state.followUp != null || state.confirmLetGo != null
    if (!hasQuestions && more == null) return
    Column(
        Modifier
            .testTag(CheckInTags.AREA)
            .fillMaxWidth()
            .heightIn(max = MAX_HEIGHT)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        state.confirmLetGo?.let { LetGoQuestion(it, actions) }
        state.followUp?.let { FollowUpCard(it, actions) }
        state.cards.forEach { QuestionCard(it, actions) }
        more?.invoke()
    }
}

/** One question with its title, its answers and a dismiss control. */
@Composable
private fun QuestionCard(
    card: CheckInCard,
    actions: CheckInActions,
) {
    val title = card.title.orEmpty()
    OutlinedCard(Modifier.fillMaxWidth().testTag(CheckInTags.card(card)).semantics(mergeDescendants = true) {}) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    when (card.question.kind) {
                        CheckInKind.APPOINTMENT -> {
                            Question(stringResource(Res.string.checkin_appointment_question, title))
                        }

                        CheckInKind.KEEPS_SLIDING -> {
                            Text(title, style = MaterialTheme.typography.titleMedium)
                            Question(stringResource(Res.string.checkin_keeps_sliding_question))
                        }

                        CheckInKind.DAY_FEELING -> {
                            Question(stringResource(Res.string.checkin_day_question))
                        }
                    }
                }
                IconButton(
                    onClick = { actions.dismiss(card) },
                    modifier = Modifier.testTag(CheckInTags.dismiss(card)),
                ) {
                    Icon(
                        painterResource(Res.drawable.ic_close),
                        contentDescription = stringResource(Res.string.checkin_dismiss),
                    )
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                card.question.kind.answers.forEach { answer ->
                    OutlinedButton(
                        onClick = { actions.answer(card, answer) },
                        modifier = Modifier.testTag(CheckInTags.answer(card, answer)),
                    ) {
                        Text(stringResource(answer.words()))
                    }
                }
            }
        }
    }
}

@Composable
private fun Question(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge)
}

/** The ready follow-up task after No (AC-17): one tap adds it, or close it. */
@Composable
private fun FollowUpCard(
    offer: FollowUpOffer,
    actions: CheckInActions,
) {
    OutlinedCard(Modifier.fillMaxWidth().testTag(CheckInTags.FOLLOW_UP).semantics(mergeDescendants = true) {}) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Question(stringResource(Res.string.checkin_follow_up_offer))
            Text(offer.title, style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = actions::addFollowUp, modifier = Modifier.testTag(CheckInTags.FOLLOW_UP_ADD)) {
                    Text(stringResource(Res.string.checkin_follow_up_add))
                }
                TextButton(onClick = actions::closeFollowUp, modifier = Modifier.testTag(CheckInTags.FOLLOW_UP_CLOSE)) {
                    Text(stringResource(Res.string.checkin_follow_up_close))
                }
            }
        }
    }
}

/** Let it go on a one-off task (AC-18): the task is deleted only after Yes. */
@Composable
private fun LetGoQuestion(
    card: CheckInCard,
    actions: CheckInActions,
) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(Res.string.checkin_let_go_question, card.title.orEmpty()),
                Modifier.testTag(CheckInTags.LET_GO_QUESTION),
                style = MaterialTheme.typography.titleMedium,
            )
            Button(
                onClick = actions::confirmLetGo,
                modifier = Modifier.fillMaxWidth().testTag(CheckInTags.LET_GO_YES),
            ) {
                Text(stringResource(Res.string.checkin_let_go_yes))
            }
            OutlinedButton(
                onClick = actions::cancelLetGo,
                modifier = Modifier.fillMaxWidth().testTag(CheckInTags.LET_GO_NO),
            ) {
                Text(stringResource(Res.string.checkin_let_go_no))
            }
        }
    }
}

/** What the button for this answer says. */
internal fun CheckInAnswer.words(): StringResource =
    when (this) {
        CheckInAnswer.YES -> Res.string.checkin_yes
        CheckInAnswer.NO -> Res.string.checkin_no
        CheckInAnswer.KEEP -> Res.string.checkin_keep
        CheckInAnswer.SMALLER -> Res.string.checkin_smaller
        CheckInAnswer.LET_GO -> Res.string.checkin_let_go
        CheckInAnswer.LIGHTER -> Res.string.checkin_lighter
        CheckInAnswer.AS_PLANNED -> Res.string.checkin_as_planned
        CheckInAnswer.HEAVIER -> Res.string.checkin_heavier
    }
