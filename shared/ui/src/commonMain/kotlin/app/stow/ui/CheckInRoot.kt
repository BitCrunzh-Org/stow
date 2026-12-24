package app.stow.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import app.stow.client.helpers.Helpers
import app.stow.client.sync.ShownPlan
import app.stow.client.sync.SyncEngine
import app.stow.domain.CheckInAnswer
import app.stow.ui.checkins.CheckInActions
import app.stow.ui.checkins.CheckInCard
import app.stow.ui.checkins.CheckInCards
import app.stow.ui.checkins.CheckInFlow
import app.stow.ui.helpers.ProposalCards
import app.stow.ui.helpers.answer
import app.stow.ui.helpers.rememberAnsweredProposal
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import org.koin.compose.koinInject
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** How often the cards look again while Today shows, so the end-of-day question comes at its time (AC-19). */
private val CHECK_IN_TICK = 1.minutes

/** The plan's time zone, else the phone's. */
private fun planZone(plan: ShownPlan?): TimeZone =
    plan
        ?.settings
        ?.timeZone
        ?.let { runCatching { TimeZone.of(it) }.getOrNull() }
        ?: TimeZone.currentSystemDefault()

@OptIn(ExperimentalUuidApi::class)
private fun newFollowUpId(): String = Uuid.random().toString()

/**
 * The check-in cards at the top of Today (spec 004 AC-17 … AC-20) over the engine's plan; Make smaller goes
 * to [onSmaller] with the occurrence id (the edit form). Below them are the tasks of the helper that wait for a yes
 * (spec 005 AC-13).
 */
@Composable
internal fun CheckInRoot(
    engine: SyncEngine,
    onSmaller: (String) -> Unit,
) {
    val clock = koinInject<Clock>()
    val scope = rememberCoroutineScope()
    val smaller by rememberUpdatedState(onSmaller)
    val flow =
        remember(engine, clock) {
            CheckInFlow(engine.plan, clock::now, { planZone(engine.plan.value) }, engine::enqueue, ::newFollowUpId) {
                smaller(it)
            }
        }
    LaunchedEffect(flow) { engine.plan.collect { flow.refresh() } }
    LaunchedEffect(flow) {
        while (true) {
            delay(CHECK_IN_TICK)
            flow.refresh()
        }
    }
    val state by flow.state.collectAsState()
    val actions = remember(flow) { CheckInActionsOf(flow) { scope.launch { it() } } }
    val helpers = koinInject<Helpers>()
    val helpersState by helpers.state.collectAsState()
    val proposals = helpersState.proposals
    val answered = rememberAnsweredProposal()
    val proposalCards: @Composable () -> Unit = {
        ProposalCards(proposals, helpersState.proposalProblem, answered, helpers::answer)
    }
    val hasProposals = proposals.isNotEmpty() || answered.last != null
    CheckInCards(state, actions, proposalCards.takeIf { hasProposals })
}

/** [CheckInActions] onto [flow]; suspending work goes to [launch]. */
private class CheckInActionsOf(
    private val flow: CheckInFlow,
    private val launch: (suspend () -> Unit) -> Unit,
) : CheckInActions {
    override fun answer(
        card: CheckInCard,
        answer: CheckInAnswer,
    ) = launch { flow.answer(card, answer) }

    override fun dismiss(card: CheckInCard) = launch { flow.dismiss(card) }

    override fun addFollowUp() = launch { flow.addFollowUp() }

    override fun closeFollowUp() = flow.closeFollowUp()

    override fun confirmLetGo() = launch { flow.confirmLetGo() }

    override fun cancelLetGo() = flow.cancelLetGo()
}
