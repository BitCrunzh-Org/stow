package app.stow.ui.helpers

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.stow.api.helper.ConnectedHelperDto
import app.stow.api.helper.EndedConnectionDto
import app.stow.api.helper.PermissionRequestDto
import app.stow.api.helper.ProposalDto
import app.stow.client.helpers.Helpers
import app.stow.client.helpers.HelpersState
import app.stow.client.helpers.PagedList
import app.stow.client.helpers.PagedListState
import app.stow.client.helpers.SeenByHelperState
import app.stow.client.sync.SyncEngine
import app.stow.client.sync.planNow
import app.stow.domain.helper.Permission
import app.stow.ui.settings.AccountFlow
import app.stow.ui.viewZone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.todayIn
import org.koin.compose.getKoin
import org.koin.compose.koinInject
import kotlin.time.Clock

/**
 * The Helpers page (slice 005 AC-6, AC-8, AC-11 to AC-16) over the app's one [Helpers], and the pages of what helpers
 * did and were told (AC-40) and of what the helper sees (AC-12), where [account] has the user's nickname. Times are in
 * the plan's zone.
 */
@Composable
internal fun HelpersRoot(
    engine: SyncEngine,
    account: AccountFlow,
) {
    val helpers = koinInject<Helpers>()
    val clock = koinInject<Clock>()
    val koin = getKoin()
    val sharer = remember(koin) { koin.getOrNull<TextSharer>() }
    val scope = rememberCoroutineScope()
    val actions = remember(helpers, scope) { HelpersActions(helpers, scope) }
    val state by helpers.state.collectAsState()
    val plan by engine.plan.collectAsState()
    val zone = remember(plan) { viewZone(engine.plan)() }
    val today = { clock.todayIn(zone) }
    // Kept here, so that a list stays open when the helper leaves meanwhile.
    var opened by remember { mutableStateOf<HelperList?>(null) }
    val pages = rememberSaveableStateHolder()
    WhenShown(helpers) { load() }
    when (opened) {
        null -> {
            // So that the page is where it was when the user comes back from a list.
            pages.SaveableStateProvider("helpers") {
                HelpersPage(state, zone, today, actions, listRows(helpers, state) { opened = it }, sharer)
            }
        }

        HelperList.SEEN -> {
            val helper = state.now?.helper?.takeUnless { it.waiting }
            // Without a helper the user is back on the Helpers page.
            LaunchedEffect(helper == null) { if (helper == null) opened = null }
            if (helper != null) {
                OpenedSeen(helpers, helper, account, clock, zone) { isGone ->
                    opened = null
                    if (isGone) actions.retry()
                }
            }
        }

        HelperList.ACTIVITY -> {
            OpenedList(helpers.activity, scope, onBack = { opened = null }) { shown, listActions ->
                HelperActivityPage(shown, zone, today, listActions)
            }
        }

        HelperList.SENT_ALERTS -> {
            OpenedList(helpers.sentAlerts, scope, onBack = { opened = null }) { shown, listActions ->
                SentAlertsPage(shown, zone, today, listActions)
            }
        }
    }
}

/** Asks the server for [what] each time the page comes into view or in front again. */
@Composable
private fun WhenShown(
    helpers: Helpers,
    what: suspend Helpers.() -> Unit,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, helpers) {
        var before = Lifecycle.State.CREATED
        lifecycle.currentStateFlow.collectLatest { now ->
            val comesForward = now > before
            before = now
            if (comesForward && now.isAtLeast(Lifecycle.State.STARTED)) helpers.what()
        }
    }
}

/**
 * The rows of both lists with a connected helper. Otherwise only of those that have something, which is asked for
 * here, so that someone who never had a helper sees nothing of them (AC-40).
 */
@Composable
private fun listRows(
    helpers: Helpers,
    state: HelpersState,
    onOpen: (HelperList) -> Unit,
): HelperListRows {
    val now = state.now
    if (now?.helper?.waiting == false) return HelperListRows(HelperList.entries.toSet(), onOpen)
    if (now != null) {
        WhenShown(helpers) {
            activity.open()
            sentAlerts.open()
        }
    }
    val activity by helpers.activity.state.collectAsState()
    val sentAlerts by helpers.sentAlerts.state.collectAsState()
    val shown =
        buildSet {
            if (!activity.entries.isNullOrEmpty()) add(HelperList.ACTIVITY)
            if (!sentAlerts.entries.isNullOrEmpty()) add(HelperList.SENT_ALERTS)
        }
    return HelperListRows(shown, onOpen)
}

/** The [list] on its page, asked for each time that is opened. */
@Composable
private fun <T> OpenedList(
    list: PagedList<T>,
    scope: CoroutineScope,
    onBack: () -> Unit,
    page: @Composable (PagedListState<T>, HelperListActions) -> Unit,
) {
    val state by list.state.collectAsState()
    LaunchedEffect(list) { list.open() }
    val actions =
        object : HelperListActions {
            override fun more() {
                scope.launch { list.more() }
            }

            override fun retry() {
                scope.launch { list.open() }
            }

            override fun back() = onBack()
        }
    page(state, actions)
}

/**
 * What [helper] sees, asked for each time the page comes into view (AC-12) and dropped when it closes. Without the
 * user's nickname from [account] the words would not be the helper's, so that is asked for too when it is missing.
 * [onBack] is told whether there is no helper any more.
 */
@Composable
private fun OpenedSeen(
    helpers: Helpers,
    helper: ConnectedHelperDto,
    account: AccountFlow,
    clock: Clock,
    zone: TimeZone,
    onBack: (isGone: Boolean) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val seen by helpers.seen.state.collectAsState()
    val user by account.state.collectAsState()
    var answeredAt by remember { mutableStateOf(clock.now()) }
    val ask: suspend () -> Unit = {
        if (account.state.value.account == null) account.load()
        helpers.seen.open()
        // Also when the answer is the same as before: the time shows which tasks stand unmarked.
        answeredAt = clock.now()
    }
    WhenShown(helpers) { ask() }
    DisposableEffect(helpers) { onDispose { helpers.seen.close() } }
    LaunchedEffect(seen) { if (seen == SeenByHelperState.NotConnected) onBack(true) }
    val nickname = user.account?.nickname
    val shown =
        when {
            nickname != null || seen !is SeenByHelperState.Shown -> seen
            user.problem != null -> SeenByHelperState.NoContact
            else -> SeenByHelperState.Asking
        }
    val actions =
        object : SeenByHelperActions {
            override fun retry() {
                scope.launch { ask() }
            }

            override fun back() = onBack(false)
        }
    SeenByHelperPage(shown, helper, nickname.orEmpty(), planNow(answeredAt, settings = null, zone), zone, actions)
}

/** Whether the server has added the task of [proposal] to the plan, or dropped it (AC-13). */
internal suspend fun Helpers.answer(
    proposal: ProposalDto,
    approve: Boolean,
): Boolean = if (approve) approve(proposal) else decline(proposal)

/** What the user does on the page, sent in [scope]. [Helpers] finishes what has begun when the page is left. */
@Suppress("TooManyFunctions") // one function per thing the user can do
internal class HelpersActions(
    private val helpers: Helpers,
    private val scope: CoroutineScope,
) {
    fun retry() = send { load() }

    /** [onDone] when the server has made the invitation. */
    fun invite(
        permissions: Set<Permission>,
        onDone: () -> Unit,
    ) = send { if (invite(permissions)) onDone() }

    fun cancelInvitation() = send { cancelInvitation() }

    fun change(
        permission: Permission,
        on: Boolean,
    ) = send { change(permission, on) }

    fun approve(
        request: PermissionRequestDto,
        permissions: Set<Permission> = request.permissions.toSet(),
    ) = send { approve(request, permissions) }

    fun decline(request: PermissionRequestDto) = send { decline(request) }

    /** [onDone] when the helper has the rights, or no longer has them. */
    fun setupRights(
        on: Boolean,
        onDone: suspend () -> Unit = {},
    ) = send { if (setupRights(on)) onDone() }

    /** [onDone] when the pause has begun. */
    fun pause(
        until: LocalDate,
        onDone: suspend () -> Unit,
    ) = send { if (pause(until)) onDone() }

    fun resume() = send { resume() }

    fun askFirst(on: Boolean) = send { askFirst(on) }

    /** The card with [proposal] says itself what came of it. */
    suspend fun answer(
        proposal: ProposalDto,
        approve: Boolean,
    ): Boolean = helpers.answer(proposal, approve)

    fun remove() = send { remove() }

    fun confirmEnded(note: EndedConnectionDto) = send { confirmEnded(note) }

    private fun send(what: suspend Helpers.() -> Unit) {
        scope.launch { helpers.what() }
    }
}
