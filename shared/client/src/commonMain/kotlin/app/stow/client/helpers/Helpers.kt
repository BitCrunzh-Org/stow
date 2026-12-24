package app.stow.client.helpers

import app.stow.api.helper.ConnectedHelperDto
import app.stow.api.helper.EndedConnectionDto
import app.stow.api.helper.HelperActivityDto
import app.stow.api.helper.PermissionRequestDto
import app.stow.api.helper.PermissionsChanged
import app.stow.api.helper.ProposalDto
import app.stow.api.helper.SentAlertDto
import app.stow.client.auth.SessionManager
import app.stow.client.net.StowApi
import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import app.stow.domain.helper.withCovered
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.datetime.LocalDate

/**
 * The user's helper and invitation, for the phone's Helpers page, and the tasks that wait for the user's yes, also for
 * Today (slice 005 AC-6, AC-8, AC-11, AC-13 to AC-16), and what helpers did and were told (AC-40). One for the whole
 * app, used from one thread.
 *
 * Everything here needs the server: nothing is stored or sent later. Each action is true only when the server has
 * done it; otherwise [HelpersState.problem] says why, or [HelpersState.proposalProblem] for an answer to a proposal,
 * unless the session ended meanwhile. [onTaskAdded] is called when the server has added an approved task to the plan.
 *
 * Requests take turns. A change of permissions sends the whole set, so it must build on the answer to the one before
 * it. An action that has begun is finished also when its caller is cancelled, as when the page is left: the link and
 * the code of an invitation are sent only once. It goes out in the name of the account it began with, or not at all.
 */
@Suppress("TooManyFunctions") // one function per thing the user can do
class Helpers(
    api: StowApi,
    session: SessionManager,
    private val onTaskAdded: () -> Unit = {},
) {
    private val memory = HelpersMemory(session.sessionNumber)
    private val requests = HelpersRequests(api, session, memory)
    private val turn = Mutex()
    private var latest: Sending? = null

    val state: StateFlow<HelpersState> = memory.state

    /** What helpers changed in the plan, also those who have left (AC-40). */
    val activity: PagedList<HelperActivityDto> =
        PagedList(api, session) { before -> helperActivity(before).map { Page(it.entries, it.next) } }

    /** The alerts helpers were sent, also those who have left (AC-40). */
    val sentAlerts: PagedList<SentAlertDto> =
        PagedList(api, session) { before -> sentAlerts(before).map { Page(it.alerts, it.next) } }

    /** What the helper sees of the plan now (AC-12). */
    val seen: SeenByHelper = SeenByHelper(api, session)

    /** Drops everything when the session ends or another account signs in, until the returned job is cancelled. */
    fun start(scope: CoroutineScope): Job =
        scope.launch {
            launch { memory.followSession() }
            launch { activity.followSession() }
            launch { sentAlerts.followSession() }
            launch { seen.followSession() }
        }

    /** Asks the server how it is now: when the page is opened, and when the app comes back to it. */
    suspend fun load() = load(quietly = false)

    /** Asks as [load], for each time the app syncs; one that fails changes nothing and says nothing (AC-13). */
    suspend fun refresh() = load(quietly = true)

    private suspend fun load(quietly: Boolean) {
        val session = memory.session()
        turn.withLock { if (session == memory.session()) requests.load(session, quietly) }
    }

    /** Makes an invitation that offers [permissions], in place of an open one (AC-6). */
    suspend fun invite(permissions: Set<Permission> = PermissionPreset.SUPPORT.permissions): Boolean =
        once(HelpersAction.Invite(permissions + Permission.SEE_PLAN))

    suspend fun cancelInvitation(): Boolean = once(HelpersAction.CancelInvitation)

    /** Switches one [permission] of the helper [on] or off, from their next request on (AC-11). */
    suspend fun change(
        permission: Permission,
        on: Boolean,
    ): Boolean = once(HelpersAction.Switch(permission, on))

    /** Approves the [request] the user saw; the helper then has [permissions], as asked for or adjusted (AC-8). */
    suspend fun approve(
        request: PermissionRequestDto,
        permissions: Set<Permission> = request.permissions.toSet(),
    ): Boolean = once(HelpersAction.Settle(request.id, permissions + Permission.SEE_PLAN))

    /** Declines the [request] the user saw. A waiting helper then gets what the user offered (AC-8). */
    suspend fun decline(request: PermissionRequestDto): Boolean = once(HelpersAction.Settle(request.id, null))

    /** Gives the helper setup rights for 24 hours, or ends them, beside the chosen permissions (AC-14). */
    suspend fun setupRights(on: Boolean): Boolean = once(HelpersAction.Setup(on))

    /** Pauses the helper until the day [until] begins; it must be later than today (AC-15). */
    suspend fun pause(until: LocalDate): Boolean = once(HelpersAction.Pause(until))

    suspend fun resume(): Boolean = once(HelpersAction.Pause(until = null))

    /** Whether each task the helper adds waits for the user's yes (AC-13). */
    suspend fun askFirst(on: Boolean): Boolean = once(HelpersAction.AskFirst(on))

    /** Adds the task of [proposal] to the plan (AC-13). */
    suspend fun approve(proposal: ProposalDto): Boolean = once(HelpersAction.Answer(proposal.id, approve = true))

    /** Drops the task of [proposal] (AC-13). */
    suspend fun decline(proposal: ProposalDto): Boolean = once(HelpersAction.Answer(proposal.id, approve = false))

    /** Ends the helper's access at once, or turns a waiting helper away (AC-16). */
    suspend fun remove(): Boolean = once(HelpersAction.Remove)

    /** The user has seen that the connection in [note] has ended; it is not told again (AC-16). */
    suspend fun confirmEnded(note: EndedConnectionDto): Boolean = once(HelpersAction.ConfirmEnded(note.id))

    /**
     * Sends [action] when its turn comes. A double tap is sent once and both taps get its answer. Only the latest
     * action is joined: on, off and on again must end as on.
     */
    private suspend fun once(action: HelpersAction): Boolean {
        val session = memory.session()
        latest
            ?.takeIf { it.session == session && it.action == action && it.done.isActive }
            ?.let { return it.done.await() }
        val sending = Sending(session, action).also { latest = it }
        return withContext(NonCancellable) {
            var done = false
            try {
                done = turn.withLock { session == memory.session() && requests.send(session, action) }
            } finally {
                sending.done.complete(done)
            }
            if (done && action is HelpersAction.Answer && action.approve) onTaskAdded()
            done
        }
    }

    private class Sending(
        val session: Long,
        val action: HelpersAction,
    ) {
        val done = CompletableDeferred<Boolean>()
    }
}

/**
 * What the helper's open request adds to and takes from their permissions, or from the offer while they wait; null
 * without one. A permission that another one covers is not given up.
 */
val ConnectedHelperDto.asked: PermissionsChanged?
    get() {
        val wanted = request?.permissions?.toSet() ?: return null
        val current = permissions.toSet()
        return PermissionsChanged(
            added = (wanted - current.withCovered()).sorted(),
            removed = (current - wanted.withCovered()).sorted(),
        )
    }
