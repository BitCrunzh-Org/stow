package app.stow.client.setup

import app.stow.api.Action
import app.stow.api.toBusyBlocks
import app.stow.api.toDayLimits
import app.stow.api.toUserSettings
import app.stow.client.store.FeedKind
import app.stow.client.store.LocalStore
import app.stow.client.store.StoreFixtures
import app.stow.client.store.openStore
import app.stow.client.store.storeTest
import app.stow.client.sync.ActionQueue
import app.stow.client.zoneTest
import app.stow.domain.BusyBlock
import app.stow.domain.DayLimit
import app.stow.domain.DayLimits
import app.stow.domain.UserSettings
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * T-10 first start (plan 003 `setup/FirstStart.kt`; AC-11). After the first
 * sign-in, when the plan has no plan settings yet, the app runs a short setup
 * before any other screen: the day limits (prefilled with 8 energy points and
 * 6 tasks, the same every weekday), then school or work (days and hours),
 * which can be skipped. It then sends one `UpdatePlanSettings` with those
 * answers, `UserSettings.DEFAULT` and the phone's IANA time zone, and no
 * other action before it.
 *
 * Whether the plan has settings is only known once the first pull is stored:
 * an account that already has settings (signed in on a new phone) must not
 * be set up again.
 *
 * Required API:
 * - `data class SetupAnswers(val dayLimit: DayLimit = DayLimit(8, 6), val schoolOrWork: List<BusyBlock> = emptyList())`
 * - `enum class SetupNeed { WAIT_FOR_PULL, RUN_SETUP, NOT_NEEDED }`
 * - `class FirstStart(store: LocalStore, enqueue: suspend (Action) -> Action)`
 *   - `suspend fun need(): SetupNeed` — from the stored plan with the unsent actions on top
 *   - `suspend fun finish(answers: SetupAnswers, phoneZone: TimeZone)` — enqueues the one
 *     `UpdatePlanSettings`; does nothing when setup is not needed
 *   - `companion object { fun planSettings(answers: SetupAnswers, phoneZone: TimeZone): PlanSettingsDto }`
 *
 * Store tests run on the JVM target only (see `storeTest`); tests with named
 * zones skip where there is no zone database (see `zoneTest`).
 */
class FirstStartTest {
    /** Made on first use: Wasm has no named zones (see `zoneTest`). */
    private val copenhagen: TimeZone by lazy { TimeZone.of(COPENHAGEN) }
    private val start: Instant = Instant.parse("2026-12-14T09:00:00Z")
    private val clock =
        object : Clock {
            override fun now(): Instant = start
        }

    /** School Monday to Thursday 08:00 to 14:00, as the user's answer gives it. */
    private val school =
        BusyBlock(
            days = setOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY),
            start = LocalTime(8, 0),
            end = LocalTime(14, 0),
            energy = 3,
            restAfter = 60.minutes,
        )

    private fun firstStart(store: LocalStore): FirstStart = FirstStart(store, ActionQueue(store, clock)::enqueue)

    /** The first pull of a new account: an empty plan without plan settings. */
    private suspend fun LocalStore.pullNewAccount() {
        applyFeed(StoreFixtures.feed(cursor = 1, settings = null), FeedKind.SNAPSHOT, start)
    }

    // ---- when setup runs ---------------------------------------------------------

    @Test
    fun `AC-11 waits for the first pull before deciding on setup`() =
        storeTest { harness ->
            val store = harness.openStore()

            assertEquals(SetupNeed.WAIT_FOR_PULL, firstStart(store).need())
        }

    @Test
    fun `AC-11 runs setup when the pulled plan has no plan settings`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.pullNewAccount()

            assertEquals(SetupNeed.RUN_SETUP, firstStart(store).need())
        }

    @Test
    fun `AC-11 skips setup when the pulled plan already has plan settings`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(StoreFixtures.mondaySnapshot, FeedKind.SNAPSHOT, start)

            assertEquals(SetupNeed.NOT_NEEDED, firstStart(store).need())
        }

    @Test
    fun `AC-11 does not run setup again after it was finished offline`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.pullNewAccount()
            val setup = firstStart(store)

            setup.finish(SetupAnswers(), copenhagen)

            assertEquals(SetupNeed.NOT_NEEDED, setup.need())
        }

    // ---- what setup sends --------------------------------------------------------

    @Test
    fun `AC-11 prefills the day limits with 8 energy points and 6 tasks and no school or work`() {
        val answers = SetupAnswers()

        assertEquals(DayLimit(energy = 8, tasks = 6), answers.dayLimit)
        assertTrue(answers.schoolOrWork.isEmpty())
    }

    @Test
    fun `AC-11 sends one UpdatePlanSettings and no other action`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.pullNewAccount()

            firstStart(store).finish(SetupAnswers(), copenhagen)

            val queued = store.pendingActions().map { it.action }
            assertEquals(1, queued.size)
            assertIs<Action.UpdatePlanSettings>(queued.single())
        }

    @Test
    fun `AC-11 sends the plan settings only once when setup is finished twice`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.pullNewAccount()
            val setup = firstStart(store)

            setup.finish(SetupAnswers(), copenhagen)
            setup.finish(SetupAnswers(dayLimit = DayLimit(energy = 5, tasks = 4)), copenhagen)

            assertEquals(1, store.pendingActions().size)
        }

    @Test
    fun `AC-11 sends the settings built from the answers and the phone zone`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.pullNewAccount()
            val answers = SetupAnswers(schoolOrWork = listOf(school))

            firstStart(store).finish(answers, copenhagen)

            val sent = assertIs<Action.UpdatePlanSettings>(store.pendingActions().single().action)
            assertEquals(FirstStart.planSettings(answers, copenhagen), sent.settings)
        }

    @Test
    fun `AC-11 first plan settings carry the phone IANA time zone`() =
        zoneTest(COPENHAGEN, NEW_YORK) {
            val settings = FirstStart.planSettings(SetupAnswers(), TimeZone.of(NEW_YORK))

            assertEquals("America/New_York", settings.timeZone)
        }

    @Test
    fun `AC-11 first plan settings use the domain defaults`() =
        zoneTest(COPENHAGEN) {
            val settings = FirstStart.planSettings(SetupAnswers(), copenhagen)

            assertEquals(UserSettings.DEFAULT, settings.toUserSettings())
        }

    @Test
    fun `AC-11 first plan settings give every weekday the prefilled day limits`() =
        zoneTest(COPENHAGEN) {
            val settings = FirstStart.planSettings(SetupAnswers(), copenhagen)

            assertEquals(DayLimits.everyDay(DayLimit(energy = 8, tasks = 6)), settings.toDayLimits())
        }

    @Test
    fun `AC-11 first plan settings give every weekday the day limits the user chose`() =
        zoneTest(COPENHAGEN) {
            val settings = FirstStart.planSettings(SetupAnswers(dayLimit = DayLimit(energy = 5, tasks = 4)), copenhagen)

            assertEquals(DayLimits.everyDay(DayLimit(energy = 5, tasks = 4)), settings.toDayLimits())
        }

    @Test
    fun `AC-11 first plan settings have no busy time when school or work is skipped`() =
        zoneTest(COPENHAGEN) {
            val settings = FirstStart.planSettings(SetupAnswers(), copenhagen)

            assertTrue(settings.busy.isEmpty())
        }

    @Test
    fun `AC-11 first plan settings hold the school or work days and hours`() =
        zoneTest(COPENHAGEN) {
            val settings = FirstStart.planSettings(SetupAnswers(schoolOrWork = listOf(school)), copenhagen)

            assertEquals(listOf(school), settings.toBusyBlocks())
        }

    // T-37 (AC-50): first start asks for no busy title, so school or work is sent untitled and not private.
    @Test
    fun `AC-50 first start sends school or work busy time without a title and not private`() =
        zoneTest(COPENHAGEN) {
            val settings = FirstStart.planSettings(SetupAnswers(schoolOrWork = listOf(school)), copenhagen)

            val busy = settings.busy.single()
            assertNull(busy.title)
            assertFalse(busy.private)
            assertNull(settings.toBusyBlocks().single().title)
            assertFalse(settings.toBusyBlocks().single().private)
        }

    private companion object {
        const val COPENHAGEN = "Europe/Copenhagen"
        const val NEW_YORK = "America/New_York"
    }
}
