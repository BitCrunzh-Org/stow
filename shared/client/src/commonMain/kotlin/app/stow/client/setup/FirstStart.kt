package app.stow.client.setup

import app.stow.api.Action
import app.stow.api.PlanSettingsDto
import app.stow.api.planSettingsDto
import app.stow.client.store.LocalStore
import app.stow.client.sync.shownSettings
import app.stow.domain.BusyBlock
import app.stow.domain.DayLimit
import app.stow.domain.DayLimits
import app.stow.domain.UserSettings
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.datetime.TimeZone

/** The *Tasks* example day limit: 8 energy points and 6 tasks. */
private const val PREFILLED_ENERGY = 8
private const val PREFILLED_TASKS = 6

/**
 * The first-start answers (AC-11): one day limit for every weekday, and the
 * school or work busy time, empty when skipped.
 */
data class SetupAnswers(
    val dayLimit: DayLimit = DayLimit(PREFILLED_ENERGY, PREFILLED_TASKS),
    val schoolOrWork: List<BusyBlock> = emptyList(),
)

/** Whether the app must run first start before any other screen (AC-11). */
enum class SetupNeed {
    /** The first pull is not stored yet, so it is not known whether the plan has settings. */
    WAIT_FOR_PULL,
    RUN_SETUP,
    NOT_NEEDED,
}

/**
 * First start (plan 003 `setup/FirstStart.kt`; AC-11). Setup runs when the
 * first pull is stored and neither the server copy nor an unsent action
 * holds plan settings, so an account set up on another phone is not set up
 * again and setup finished offline does not run twice.
 */
class FirstStart(
    private val store: LocalStore,
    private val enqueue: suspend (Action) -> Action,
) {
    private val lock = Mutex()

    suspend fun need(): SetupNeed =
        when {
            store.syncState().lastPullAt == null -> SetupNeed.WAIT_FOR_PULL
            store.shownSettings() == null -> SetupNeed.RUN_SETUP
            else -> SetupNeed.NOT_NEEDED
        }

    /** Enqueues the one `UpdatePlanSettings` from [answers] and [phoneZone]; does nothing when setup is not needed. */
    suspend fun finish(
        answers: SetupAnswers,
        phoneZone: TimeZone,
    ) {
        lock.withLock {
            if (need() != SetupNeed.RUN_SETUP) return
            // The id is replaced by the queue.
            enqueue(Action.UpdatePlanSettings(clientActionId = "", settings = planSettings(answers, phoneZone)))
        }
    }

    companion object {
        /** The first plan settings: [answers], `UserSettings.DEFAULT` and the phone's IANA zone. */
        fun planSettings(
            answers: SetupAnswers,
            phoneZone: TimeZone,
        ): PlanSettingsDto =
            planSettingsDto(
                timeZone = phoneZone.id,
                settings = UserSettings.DEFAULT,
                dayLimits = DayLimits.everyDay(answers.dayLimit),
                busy = answers.schoolOrWork,
            )
    }
}
