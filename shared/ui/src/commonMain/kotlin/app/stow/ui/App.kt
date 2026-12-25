package app.stow.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.stow.api.AppViewDto
import app.stow.api.ViewSettingsDto
import app.stow.client.auth.SessionManager
import app.stow.client.auth.SessionState
import app.stow.client.helpers.Helpers
import app.stow.client.setup.FirstStart
import app.stow.client.setup.SetupNeed
import app.stow.client.store.LocalStore
import app.stow.client.store.Notice
import app.stow.client.sync.ShownPlan
import app.stow.client.sync.SyncEngine
import app.stow.client.sync.SyncStatus
import app.stow.ui.nav.RootScreen
import app.stow.ui.nav.ShellState
import app.stow.ui.nav.StowShell
import app.stow.ui.nav.rootScreen
import app.stow.ui.next.NextActions
import app.stow.ui.next.NextFlow
import app.stow.ui.next.NextScreen
import app.stow.ui.next.StoredSnoozes
import app.stow.ui.resources.Res
import app.stow.ui.resources.root_waiting
import app.stow.ui.setup.SetupFlow
import app.stow.ui.setup.SetupScreen
import app.stow.ui.signin.SignInFlow
import app.stow.ui.signin.SignInPlace
import app.stow.ui.signin.SignInScreen
import app.stow.ui.task.HistoryFlow
import app.stow.ui.task.TaskFormFlow
import app.stow.ui.task.TaskSheetFlow
import app.stow.ui.theme.StowTheme
import app.stow.ui.today.PushScreenFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.mp.KoinPlatform
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes

/**
 * The app shells call this with every link the phone opens in the app
 * (Android intent data, iOS `onOpenURL`; plan 003 `App.kt`, AC-7). Returns
 * whether it was a sign-in link. Koin must be started first.
 */
fun handleOpenedUrl(url: String): Boolean = KoinPlatform.getKoin().get<OpenedLinks>().open(url)

/**
 * The app shells call this with a tapped reminder (spec 004 AC-15): the main screen opens that task's sheet,
 * or Today. Koin must be started first.
 */
fun handleOpenRequest(request: OpenRequest) {
    KoinPlatform.getKoin().get<OpenRequests>().open(request)
}

/**
 * The whole app (plan 003 `App.kt`; AC-2, AC-11): restores the session, then
 * shows the root screen [rootScreen] picks. While signed in, the sync engine
 * runs, so the first pull arrives and setup or the plan can follow.
 */
@Composable
fun StowApp() {
    val session = koinInject<SessionManager>()
    val engine = koinInject<SyncEngine>()
    val store = koinInject<LocalStore>()
    val links = koinInject<OpenedLinks>()
    val helpers = koinInject<Helpers>()
    val sessionState by session.state.collectAsState()
    val plan by engine.plan.collectAsState()
    val openedToken by links.token.collectAsState()
    var restored by remember { mutableStateOf(false) }

    LaunchedEffect(session) {
        session.restore()
        restored = true
    }
    LaunchedEffect(helpers) {
        // An invitation's link and code go when the session ends, whichever page is open (slice 005 AC-45).
        val _ = helpers.start(this)
    }
    // A fresh flow after every sign-out, so the sign-in screen starts at the email step again.
    val signIn =
        remember(session, sessionState) {
            SignInFlow(
                requestLink = session::requestLink,
                redeem = { token, nickname -> session.redeem(token, nickname) },
                isSignedIn = { session.state.value == SessionState.SIGNED_IN },
            )
        }
    LaunchedEffect(openedToken, restored) {
        // Redeem only after restore, so restore cannot overwrite the redeemed session.
        if (!restored || openedToken == null) return@LaunchedEffect
        signIn.redeemOpened(links)
    }
    LaunchedEffect(sessionState) {
        // Runs in this effect's scope, so it stops when the session ends.
        if (sessionState != SessionState.SIGNED_IN) return@LaunchedEffect
        // The tasks that wait for a yes are not in the plan, so they are asked for at each sync (slice 005 AC-13).
        launch { engine.pullCount.drop(1).collect { helpers.refresh() } }
        engine.start(this)
    }
    val firstStart = remember(store, engine) { FirstStart(store, engine::enqueue) }
    val setup by produceState(SetupNeed.WAIT_FOR_PULL, sessionState, plan) {
        value = firstStart.need()
    }

    StowTheme {
        Surface(Modifier.fillMaxSize()) {
            when (if (restored) rootScreen(sessionState, setup) else RootScreen.WAITING) {
                RootScreen.SIGN_IN -> SignInRoot(signIn)
                RootScreen.WAITING -> QuietScreen(Res.string.root_waiting)
                RootScreen.SETUP -> SetupRoot(firstStart)
                RootScreen.MAIN -> MainScreen(engine, store, plan)
            }
        }
    }
}

/** The sign-in screens (AC-5, AC-6) driven by [flow]. */
@Composable
internal fun SignInRoot(
    flow: SignInFlow,
    place: SignInPlace = SignInPlace.PHONE,
) {
    val scope = rememberCoroutineScope()
    val state by flow.state.collectAsState()
    SignInScreen(
        state = state,
        onSendLink = { email -> scope.launch { flow.sendLink(email) } },
        onHaveLink = flow::haveLink,
        onPaste = { text -> scope.launch { flow.paste(text) } },
        onNickname = { nickname -> scope.launch { flow.sendNickname(nickname) } },
        onNewLink = flow::askForNewLink,
        place = place,
    )
}

/** First-start setup (AC-11): its answers go to [firstStart] with the phone's time zone. */
@Composable
private fun SetupRoot(firstStart: FirstStart) {
    val scope = rememberCoroutineScope()
    val flow = remember(firstStart) { SetupFlow(TimeZone.currentSystemDefault(), firstStart::finish) }
    val state by flow.state.collectAsState()
    SetupScreen(
        state = state,
        onEnergy = flow::setEnergy,
        onTasks = flow::setTasks,
        onNext = flow::next,
        onToggleDay = flow::toggleDay,
        onHours = flow::setHours,
        onBusyEnergy = flow::setBusyEnergy,
        onRestAfter = flow::setRestAfter,
        onSkip = { scope.launch { flow.skip() } },
        onSave = { scope.launch { flow.save() } },
    )
}

/** A calm screen with one line of text, shown while the first pull is on its way. */
@Composable
internal fun QuietScreen(text: StringResource) {
    Box(Modifier.fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
        Text(stringResource(text), style = MaterialTheme.typography.bodyLarge)
    }
}

/**
 * The main screen: the shell around the views (AC-21), with the task sheet over the views (AC-37, AC-39) and
 * the add and edit sheet (AC-36), the move history (AC-38) and the settings (AC-21, AC-35) over it all.
 */
@Composable
private fun MainScreen(
    engine: SyncEngine,
    store: LocalStore,
    plan: ShownPlan?,
) {
    val scope = rememberCoroutineScope()
    val push = rememberPushScreenFlow(engine)
    val taskForm = rememberTaskFormFlow(engine)
    val history = koinInject<HistoryFlow>()
    val taskSheet = rememberTaskSheetFlow(engine, store, taskForm, history)
    var dismissed by remember { mutableIntStateOf(0) }
    var settingsOpen by remember { mutableStateOf(false) }
    // How often Today was asked for: each time it goes back to today (AC-40).
    var todayAsked by remember { mutableIntStateOf(0) }
    val status by produceState<SyncStatus>(SyncStatus.Quiet, plan) { value = engine.status() }
    val notices by produceState(emptyList<Notice>(), plan, dismissed) { value = store.notices() }
    val zone =
        plan
            ?.settings
            ?.timeZone
            ?.let { runCatching { TimeZone.of(it) }.getOrNull() }
            ?: TimeZone.currentSystemDefault()
    val state =
        ShellState(
            settings = plan?.viewSettings ?: ViewSettingsDto(),
            syncStatus = status,
            notices = notices,
            zone = zone,
        )
    Box(Modifier.fillMaxSize()) {
        StowShell(
            state = state,
            onAdd = taskForm::openAdd,
            onSettings = { settingsOpen = true },
            onDismissNotice = { id ->
                scope.launch {
                    store.dismissNotice(id)
                    dismissed++
                }
            },
            requests = koinInject<OpenRequests>(),
            onOpenTask = { taskSheet.openOccurrence(it) },
            onView = { view -> if (view == AppViewDto.TODAY) todayAsked++ },
            content = { view -> ViewContent(view, engine, store, push, taskForm, taskSheet, todayAsked) },
        )
        TaskFormRoot(taskForm)
        HistoryRoot(history)
        if (settingsOpen) SettingsRoot(engine, onClose = { settingsOpen = false })
    }
}

/**
 * The chosen [view] with the task sheet over it (AC-21, AC-37); Today's Make smaller opens [taskForm], and Today goes
 * back to today when [todayAsked] changes (AC-40).
 */
@Composable
private fun ViewContent(
    view: AppViewDto,
    engine: SyncEngine,
    store: LocalStore,
    push: PushScreenFlow,
    taskForm: TaskFormFlow,
    taskSheet: TaskSheetFlow,
    todayAsked: Int,
) {
    Box(Modifier.fillMaxSize()) {
        when (view) {
            AppViewDto.NEXT -> {
                NextRoot(engine, store)
            }

            AppViewDto.TODAY -> {
                TodayRoot(
                    engine,
                    store,
                    push,
                    onAddAt = taskForm::openAddAt,
                    onOpenTask = taskSheet::open,
                    onSmaller = { taskForm.openSmaller(it) },
                    todayAsked = todayAsked,
                )
            }

            AppViewDto.WEEK -> {
                WeekRoot(engine, store, push, onAddAt = taskForm::openAddAt, onOpenTask = taskSheet::open)
            }
        }
        TaskSheetRoot(taskSheet, engine)
    }
}

/** How often Next looks again while it shows, so a fixed-time task becomes Next when it is due (AC-22). */
private val NEXT_TICK = 1.minutes

/** The Next view (AC-22, AC-23, AC-24, AC-39) over the engine's plan and this phone's snoozes. */
@Composable
private fun NextRoot(
    engine: SyncEngine,
    store: LocalStore,
) {
    val clock = koinInject<Clock>()
    val scope = rememberCoroutineScope()
    val flow =
        remember(engine, store, clock) {
            val snoozes = StoredSnoozes(store, viewZone(engine.plan))
            NextFlow(engine.plan, viewNow(clock, engine.plan), engine::enqueue, engine::cancel, snoozes)
        }
    LaunchedEffect(flow) { engine.plan.collect { flow.refresh() } }
    LaunchedEffect(flow) {
        while (true) {
            delay(NEXT_TICK)
            flow.refresh()
        }
    }
    val state by flow.state.collectAsState()
    val actions =
        remember(flow) {
            object : NextActions {
                override fun done() {
                    scope.launch { flow.done() }
                }

                override fun postpone() = flow.openPostpone()

                override fun closePostpone() = flow.closePostpone()

                override fun later(minutes: Int) {
                    scope.launch { flow.later(minutes) }
                }

                override fun pickTime(time: LocalTime) {
                    scope.launch { flow.pickTime(time) }
                }

                override fun anotherDay() {
                    scope.launch { flow.anotherDay() }
                }

                override fun skip() {
                    scope.launch { flow.skip() }
                }

                override fun undo() {
                    scope.launch { flow.undo() }
                }

                override fun undoGone() = flow.undoGone()

                override fun tickSubtask(subtaskId: String) {
                    scope.launch { flow.tickSubtask(subtaskId) }
                }

                override fun answerDone(done: Boolean) {
                    scope.launch { flow.answerDone(done) }
                }
            }
        }
    NextScreen(state, actions)
}
