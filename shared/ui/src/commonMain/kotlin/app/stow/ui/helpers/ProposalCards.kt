package app.stow.ui.helpers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.stow.api.TaskDto
import app.stow.api.helper.ProposalDto
import app.stow.client.helpers.ProposalProblem
import app.stow.domain.TimeMode
import app.stow.ui.helper.Problem
import app.stow.ui.helper.QuietText
import app.stow.ui.helper.TaskPicture
import app.stow.ui.helper.dateWords
import app.stow.ui.helper.isReadOut
import app.stow.ui.helper.repeatWords
import app.stow.ui.next.AnchorIcon
import app.stow.ui.pictogram.PictogramCatalogue
import app.stow.ui.pictogram.rememberPictograms
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_points
import app.stow.ui.resources.helpers_proposal_approve
import app.stow.ui.resources.helpers_proposal_approve_name
import app.stow.ui.resources.helpers_proposal_approved
import app.stow.ui.resources.helpers_proposal_decline
import app.stow.ui.resources.helpers_proposal_decline_name
import app.stow.ui.resources.helpers_proposal_declined
import app.stow.ui.resources.helpers_proposal_wants
import app.stow.ui.resources.helpers_proposals
import app.stow.ui.resources.task_form_subtasks
import app.stow.ui.settings.Heading
import app.stow.ui.text.plainWords
import app.stow.ui.today.MESSAGE_TIME
import app.stow.ui.today.hourMinute
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.format
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What came of the answer to the task [title]. */
internal class ProposalAnswer(
    val title: String,
    val isApproved: Boolean,
)

/**
 * The [last] answer given in one place, until it has been said for a while. It is held where the cards are shown from,
 * and the answers are waited for in [scope], as the last card goes before its answer is said.
 */
@Stable
internal class AnsweredProposal(
    private val scope: CoroutineScope,
) {
    var last by mutableStateOf<ProposalAnswer?>(null)
        private set

    /** Sends an answer with [send], which gives whether it was done. */
    fun answer(
        proposal: ProposalDto,
        approve: Boolean,
        send: suspend (ProposalDto, Boolean) -> Boolean,
    ) {
        scope.launch { if (send(proposal, approve)) last = ProposalAnswer(proposal.task.title, approve) }
    }

    fun forget() {
        last = null
    }
}

@Composable
internal fun rememberAnsweredProposal(): AnsweredProposal {
    val scope = rememberCoroutineScope()
    return remember { AnsweredProposal(scope) }
}

/**
 * The tasks that wait for the user's yes (slice 005 AC-13), in the order given, and above them for a while what came of
 * the last answer. [onAnswer] gives whether the answer was done; if it was not, [problem] says why.
 */
@Composable
internal fun ProposalCards(
    proposals: List<ProposalDto>,
    problem: ProposalProblem?,
    answered: AnsweredProposal = rememberAnsweredProposal(),
    onAnswer: suspend (ProposalDto, Boolean) -> Boolean,
) {
    val catalogue = rememberPictograms(wanted = proposals.isNotEmpty())
    answered.last?.let { AnsweredLine(it, answered::forget) }
    proposals.forEach { proposal ->
        key(proposal.id) {
            val reason = problem?.takeIf { it.proposalId == proposal.id }?.reason
            ProposalCard(proposal, reason, catalogue) { approve -> answered.answer(proposal, approve, onAnswer) }
        }
    }
}

/** The cards on the Helpers page under a heading of their own, while there are any. */
@Composable
internal fun ProposalsPart(
    proposals: List<ProposalDto>,
    problem: ProposalProblem?,
    onAnswer: suspend (ProposalDto, Boolean) -> Boolean,
) {
    val answered = rememberAnsweredProposal()
    if (proposals.isEmpty() && answered.last == null) return
    val section = if (proposals.isEmpty()) Modifier else Modifier.testTag(HelpersTags.PROPOSALS)
    Column(section, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (proposals.isNotEmpty()) Heading(Res.string.helpers_proposals)
        ProposalCards(proposals, problem, answered, onAnswer)
    }
}

/** It goes by itself, as nothing more is wanted of the user. */
@Composable
private fun AnsweredLine(
    answer: ProposalAnswer,
    onSaid: () -> Unit,
) {
    LaunchedEffect(answer) {
        delay(MESSAGE_TIME)
        onSaid()
    }
    val words =
        if (answer.isApproved) Res.string.helpers_proposal_approved else Res.string.helpers_proposal_declined
    BodyText(stringResource(words, answer.title), Modifier.testTag(HelpersTags.PROPOSAL_ANSWERED).isReadOut())
}

@Composable
private fun ProposalCard(
    proposal: ProposalDto,
    problem: ProposalProblem.Reason?,
    catalogue: PictogramCatalogue?,
    onAnswer: (Boolean) -> Unit,
) {
    val task = proposal.task
    OutlinedCard(Modifier.fillMaxWidth().testTag(HelpersTags.proposal(proposal.id))) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.semantics(mergeDescendants = true) {},
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                TaskPicture(task.pictogram, task.type, catalogue)
                ProposalWords(proposal.nickname, task, Modifier.weight(1f))
            }
            problem?.let { Problem(it.words(), tag = HelpersTags.proposalProblem(proposal.id)) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AnswerButton(
                    Res.string.helpers_proposal_approve,
                    stringResource(Res.string.helpers_proposal_approve_name, task.title),
                    HelpersTags.proposalApprove(proposal.id),
                ) { onAnswer(true) }
                AnswerButton(
                    Res.string.helpers_proposal_decline,
                    stringResource(Res.string.helpers_proposal_decline_name, task.title),
                    HelpersTags.proposalDecline(proposal.id),
                ) { onAnswer(false) }
            }
        }
    }
}

/** Who wants to add what, when and how often, type, points, note and subtasks. An Anchored one has its sign. */
@Composable
private fun ProposalWords(
    nickname: String,
    task: TaskDto,
    modifier: Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(Res.string.helpers_proposal_wants, nickname, task.title),
                Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.titleMedium,
            )
            if (task.anchored) AnchorIcon()
        }
        val time = task.time?.takeIf { task.timeMode == TimeMode.FIXED_TIME }?.format(hourMinute)
        BodyText(listOfNotNull(dateWords(task.date), time).joinToString(", "))
        repeatWords(task.repeat)?.let { QuietText(it) }
        QuietText(stringResource(task.type.plainWords()))
        QuietText(stringResource(Res.string.helper_points, task.energy))
        task.note?.let { BodyText(it) }
        if (task.subtasks.isNotEmpty()) {
            QuietText(stringResource(Res.string.task_form_subtasks))
            task.subtasks.forEach { BodyText(it.title) }
        }
    }
}

/** Says [words], and to a screen reader the [name], which tells the cards apart. */
@Composable
private fun AnswerButton(
    words: StringResource,
    name: String,
    tag: String,
    onClick: () -> Unit,
) {
    OutlinedButton(onClick, Modifier.testTag(tag).semantics { contentDescription = name }) {
        Text(stringResource(words))
    }
}
