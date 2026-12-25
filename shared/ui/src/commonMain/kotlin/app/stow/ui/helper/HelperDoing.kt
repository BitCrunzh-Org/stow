package app.stow.ui.helper

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import app.stow.api.Action
import app.stow.api.helper.HandledRequest
import app.stow.client.helper.HelperPlanState
import app.stow.client.helper.HelperPreviewResult
import app.stow.client.helper.HelperSendResult
import app.stow.client.helper.HelperSettingsChange
import app.stow.domain.Now
import app.stow.ui.resources.Res
import app.stow.ui.resources.today_push
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource

/** Something that was not done, to say on the page as its sheet is closed: about the task [title], or else [about]. */
internal data class PageProblem(
    val title: String?,
    val words: StringResource,
    val about: StringResource = Res.string.today_push,
)

/** The [PageProblem]s until the helper has said OK. */
@Stable
internal class PageProblems {
    var all by mutableStateOf(emptyList<PageProblem>())
        private set

    fun add(problem: PageProblem) {
        all = all - problem + problem
    }

    fun clear() {
        all = emptyList()
    }
}

/** Everything the helper does in the plan (slice 005 AC-22), with the actions of [page]; [onDone] is for [changes]. */
@Stable
internal class HelperDoing(
    page: PageNow,
    private val scope: CoroutineScope,
    onDone: () -> Unit,
) {
    val problems = PageProblems()
    val marks = HelperMarks(page.send, scope, problems)

    /** A held mark goes before what is done after it. */
    private val afterMarks =
        PageNow(
            shown = page.shown,
            now = page.now,
            send = {
                marks.finish()
                page.send(it)
            },
            pushPreview = {
                marks.finish()
                page.pushPreview()
            },
            sendSettings = {
                marks.finish()
                page.sendSettings(it)
            },
            sendHandled = page.sendHandled,
        )
    val changes = HelperTaskChanges(afterMarks, scope, onDone)
    val moving = HelperMoving(afterMarks, scope, problems)
    val asking = HelperAsking(afterMarks, marks, moving)
    val ticks = HelperTicks(afterMarks, scope, problems)
    val pushing = HelperPushing(afterMarks, scope, problems)
    val settings = HelperSettings(afterMarks, scope, problems)
    val handling = HelperHandling(afterMarks, scope)
    val alerts = HelperAlertSettings(page, scope, problems)

    /** The button to give the focus, once. */
    fun takeReturnsTo(): TaskButton? {
        val button = if (moving.returnsFocus) TaskButton.Move else changes.returnsTo ?: asking.returnsTo
        moving.returnsFocus = false
        changes.returnsTo = null
        asking.returnsTo = null
        return button
    }

    /** Another task is open, or none. */
    fun leaveTask() {
        moving.leaveTask()
        ticks.leaveTask()
        // Its button is not one of the next task's.
        takeReturnsTo()
    }

    /** Calls [signOut] when the server has the marks. When it has not taken one, the page says so instead. */
    fun beforeSignOut(signOut: () -> Unit) {
        if (marks.areSent()) signOut() else scope.launch { if (marks.finish()) signOut() }
    }

    /** There is no plan any more (AC-5). */
    fun close() {
        marks.sendNow()
        changes.close()
        moving.close()
        asking.close()
        ticks.forget()
        pushing.close()
        settings.close()
        handling.close()
    }
}

/** What the helper does; closed when there is no plan any more. A held mark is sent when the page is [hidden]. */
@Composable
internal fun rememberDoing(
    shown: HelperPlanState.Shown?,
    now: Now,
    sendActions: suspend (List<Action>) -> HelperSendResult,
    loadPushPreview: suspend () -> HelperPreviewResult,
    sendSettings: suspend (HelperSettingsChange) -> HelperSendResult,
    sendHandled: suspend (HandledRequest) -> HelperSendResult,
    hidden: Flow<Unit>,
    onDone: () -> Unit,
): HelperDoing {
    val latestShown by rememberUpdatedState(shown)
    val latestNow by rememberUpdatedState(now)
    val latestSend by rememberUpdatedState(sendActions)
    val latestPreview by rememberUpdatedState(loadPushPreview)
    val latestSendSettings by rememberUpdatedState(sendSettings)
    val latestSendHandled by rememberUpdatedState(sendHandled)
    val scope = rememberCoroutineScope()
    val doing =
        remember {
            val page =
                PageNow(
                    shown = { latestShown },
                    now = { latestNow },
                    send = { latestSend(it) },
                    pushPreview = { latestPreview() },
                    sendSettings = { latestSendSettings(it) },
                    sendHandled = { latestSendHandled(it) },
                )
            HelperDoing(page, scope, onDone)
        }
    LaunchedEffect(shown == null) { if (shown == null) doing.close() }
    val settingsPages = shown?.settingsPages().orEmpty()
    LaunchedEffect(settingsPages) { doing.settings.keepOnly(settingsPages) }
    val hasAlertSettings = shown?.plan?.alertSettings != null
    LaunchedEffect(hasAlertSettings) { if (!hasAlertSettings) doing.alerts.changes.forget() }
    // What a push would do today says nothing of tomorrow.
    LaunchedEffect(now.date) { doing.pushing.close() }
    LaunchedEffect(hidden) { hidden.collect { doing.marks.sendNow() } }
    return doing
}
