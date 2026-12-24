package app.stow.ui.helpers

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.stow.api.helper.EndedConnectionDto
import app.stow.api.helper.PermissionRequestDto
import app.stow.api.helper.ProposalDto
import app.stow.client.helpers.Helpers
import app.stow.client.sync.SyncEngine
import app.stow.domain.helper.Permission
import app.stow.ui.viewZone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDate
import kotlinx.datetime.todayIn
import org.koin.compose.getKoin
import org.koin.compose.koinInject
import kotlin.time.Clock

/**
 * The Helpers page (slice 005 AC-6, AC-8, AC-11, AC-13 to AC-16) over the app's one [Helpers]. Times are in the
 * plan's zone.
 */
@Composable
internal fun HelpersRoot(engine: SyncEngine) {
    val helpers = koinInject<Helpers>()
    val clock = koinInject<Clock>()
    val koin = getKoin()
    val sharer = remember(koin) { koin.getOrNull<TextSharer>() }
    val scope = rememberCoroutineScope()
    val actions = remember(helpers, scope) { HelpersActions(helpers, scope) }
    val state by helpers.state.collectAsState()
    val plan by engine.plan.collectAsState()
    val zone = remember(plan) { viewZone(engine.plan)() }
    LoadWhenShown(helpers)
    HelpersPage(state, zone, { clock.todayIn(zone) }, actions, sharer)
}

/** Asks the server how it is each time the page comes into view or in front again. */
@Composable
private fun LoadWhenShown(helpers: Helpers) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, helpers) {
        var before = Lifecycle.State.CREATED
        lifecycle.currentStateFlow.collectLatest { now ->
            val comesForward = now > before
            before = now
            if (comesForward && now.isAtLeast(Lifecycle.State.STARTED)) helpers.load()
        }
    }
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
