package app.stow.ui.helpers

import androidx.compose.ui.test.ExperimentalTestApi
import app.stow.api.Routes
import app.stow.api.helper.EndedConnectionDto
import app.stow.api.helper.HelperActivityKind
import app.stow.ui.helper.choose
import app.stow.ui.helper.isShown
import app.stow.ui.helper.pageSays
import app.stow.ui.helper.says
import app.stow.ui.helper.words
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_try_again
import app.stow.ui.resources.helpers_no_contact
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Slice 005 T-19, second part (AC-12, AC-40, with AC-15, AC-16, AC-43, AC-44 and AC-45): when the helper was last
 * active, and how the user gets to Activity and Alerts sent, on the phone's Helpers page as in [HelpersScreenTest].
 * What the entries say is in [HelperActivityScreenTest] and [SentAlertsScreenTest], and the logic in
 * `HelpersListsTest` (`shared/client`). It is half past midnight on Monday 14 December 2026.
 *
 * API (names chosen here), package `app.stow.ui.helpers`. [HelpersTags] gains:
 * - `LAST_ACTIVE`, a line below the name of a connected helper
 * - `ACTIVITY` and `SENT_ALERTS`, the rows that open the two pages
 * - on both pages `LIST_NONE`, `LIST_PROBLEM`, `LIST_RETRY` and `LIST_MORE`, and `BACK` as on the page's other pages
 * - `activityEntry(id: Long)` and `sentAlert(id: Long)`, an entry read as one
 *
 * The pages themselves, for [app.stow.ui.FontScaleTest]; a plain scrolling column, as `ScrollingPage`, not a lazy one:
 *
 *     internal interface HelperListActions { fun more(); fun retry(); fun back() }
 *     @Composable internal fun HelperActivityPage(state: PagedListState<HelperActivityDto>, zone: TimeZone,
 *         today: () -> LocalDate, actions: HelperListActions)
 *     @Composable internal fun SentAlertsPage(state: PagedListState<SentAlertDto>, ...the same)
 *
 * Danish strings for the owner to read, all in resources:
 * - `helpers_last_active_today` ("Sidst aktiv i dag"), `helpers_last_active_yesterday` ("Sidst aktiv i går"),
 *   `helpers_last_active_day` ("Sidst aktiv %1$s", with a day as "fredag 11/12") and `helpers_not_active_yet` ("%1$s
 *   har ikke været aktiv endnu.")
 * - `helpers_activity` ("Aktivitet") and `helpers_sent_alerts` ("Sendte beskeder"), each on its row and as the heading
 *   of its page
 * - `helpers_activity_none` ("Ingen hjælper har ændret noget endnu."), `helpers_sent_alerts_none` ("Der er ikke sendt
 *   nogen beskeder endnu."), `helpers_list_more` ("Vis flere")
 * - `helpers_no_contact` and `helper_try_again` are there already
 *
 * Readings:
 * - Only the day is said, never a time (OQ-5 no. 5). Someone who still waits has had no access, so nothing is said.
 * - With a connected helper both rows are always there. Without one, or while one waits, each is there only when its
 *   list has something, so the page says nothing about it to someone who never had a helper. The page asks for that
 *   itself, and says nothing when it gets no answer.
 * - The older ones come with a button and not while scrolling, so that the page stays where it is and has an end.
 * - A page that is open stays open when the helper leaves meanwhile.
 * - "Try again" is there when there is no other button that asks again.
 */
@OptIn(ExperimentalTestApi::class)
class HelperListsScreenTest : HelperListsPage() {
    private val nextMonday = LocalDate(2026, 12, 21)
    private val rows = listOf(HelpersTags.ACTIVITY, HelpersTags.SENT_ALERTS)
    private val rowOf = mapOf(Routes.HELPERS_ACTIVITY to rows[0], Routes.HELPERS_ALERTS to rows[1])

    /** The rows are with the rest of the page or do not come. */
    private fun HelpersPagePhone.awaitListsAsked() {
        awaitThat("both lists are asked for") { server.lists.asked == rowOf.keys }
        ui.waitForIdle()
    }

    @Test
    fun `AC-12 the page says which day the helper was last active but no time`() {
        val helper = checkNotNull(bo().helper)
        val expected =
            listOf(
                null to "Bo har ikke været aktiv endnu.",
                MONDAY to "Sidst aktiv i dag",
                LocalDate(2026, 12, 13) to "Sidst aktiv i går",
                LocalDate(2026, 12, 11) to "Sidst aktiv fredag 11/12",
            )
        page(bo()) {
            expected.forEach { (day, words) ->
                comeBackTo(NOBODY.copy(helper = helper.copy(lastActive = day)))
                val tag = HelpersTags.LAST_ACTIVE
                awaitThat(words) { ui.hasPart(tag) && ui.partSays(tag) == words }
            }

            comeBackTo(NOBODY.copy(helper = helper.copy(lastActive = MONDAY, pausedUntil = nextMonday)))
            await(HelpersTags.STATE)
            assertEquals("Sidst aktiv i dag", ui.partSays(HelpersTags.LAST_ACTIVE))

            comeBackTo(bo(waiting = true, asks = CO_PLANNER))
            await(HelpersTags.APPROVE)
            assertFalse(ui.hasPart(HelpersTags.LAST_ACTIVE))
        }
    }

    @Test
    fun `AC-12 AC-15 AC-40 a connected helper's activity and alerts are a tap away also during a pause`() {
        server.lists.activity = listOf(did(3, HelperActivityKind.ADDED))
        server.lists.alerts = listOf(told(4))
        val paused = NOBODY.copy(helper = bo().helper?.copy(pausedUntil = nextMonday))
        listOf(bo(), paused).forEach { overview ->
            page(overview) {
                assertEquals("Aktivitet", ui.says(HelpersTags.ACTIVITY).trim())
                assertEquals("Sendte beskeder", ui.says(HelpersTags.SENT_ALERTS).trim())

                openList(HelpersTags.ACTIVITY, HelpersTags.activityEntry(3))
                assertEquals("Aktivitet", headings().first())
                assertFalse(ui.isShown(HelpersTags.HELPER), "a page of its own")
                assertControlsHaveWords()
                ui.choose(HelpersTags.BACK)

                openList(HelpersTags.SENT_ALERTS, HelpersTags.sentAlert(4))
                assertEquals("Sendte beskeder", headings().first())
                assertControlsHaveWords()
                ui.choose(HelpersTags.BACK)
                await(HelpersTags.HELPER)
            }
        }
    }

    @Test
    fun `AC-16 AC-40 what a former helper did can still be seen`() {
        val left = NOBODY.copy(ended = listOf(EndedConnectionDto(31, "Bo")))
        server.lists.activity = listOf(did(3, HelperActivityKind.ADDED))
        page(left) {
            openList(HelpersTags.ACTIVITY, HelpersTags.activityEntry(3))
            assertTrue("Bo" in entry(HelpersTags.activityEntry(3)))
            ui.choose(HelpersTags.BACK)
            await(HelpersTags.INVITE)
            assertFalse(ui.isShown(HelpersTags.SENT_ALERTS), "there are none")

            // The next one waits.
            comeBackTo(bo(waiting = true, asks = CO_PLANNER))
            await(HelpersTags.APPROVE)
            await(HelpersTags.ACTIVITY)
        }
    }

    @Test
    fun `AC-16 AC-40 a page stays open when the helper leaves meanwhile`() {
        server.lists.alerts = listOf(told(4))
        page(bo()) {
            openList(HelpersTags.SENT_ALERTS, HelpersTags.sentAlert(4))
            val before = server.asked
            comeBackTo(NOBODY)
            awaitThat("the app asks") { server.asked > before }
            ui.waitForIdle()
            assertTrue(ui.isShown(HelpersTags.sentAlert(4)))

            ui.choose(HelpersTags.BACK)
            await(HelpersTags.INVITE)
        }
    }

    @Test
    fun `AC-40 someone who never had a helper sees nothing of the two lists`() {
        page(NOBODY) {
            awaitListsAsked()
            rows.forEach { assertFalse(ui.isShown(it), it) }
            assertFalse(ui.isShown(HelpersTags.PROBLEM))
        }
    }

    @Test
    fun `AC-40 AC-43 a list with nothing in it says so calmly`() {
        page(bo()) {
            openList(HelpersTags.ACTIVITY, HelpersTags.LIST_NONE)
            assertEquals("Ingen hjælper har ændret noget endnu.", ui.says(HelpersTags.LIST_NONE).trim())
            ui.choose(HelpersTags.BACK)
            openList(HelpersTags.SENT_ALERTS, HelpersTags.LIST_NONE)
            assertEquals("Der er ikke sendt nogen beskeder endnu.", ui.says(HelpersTags.LIST_NONE).trim())
            listOf(HelpersTags.LIST_MORE, HelpersTags.LIST_RETRY).forEach { assertFalse(ui.isShown(it), it) }
        }
    }

    @Test
    fun `AC-40 without contact a list says so and can be asked for again`() {
        server.lists.activity = listOf(did(3, HelperActivityKind.ADDED))
        server.lists.alerts = listOf(told(4))
        val pages =
            mapOf(
                HelpersTags.ACTIVITY to HelpersTags.activityEntry(3),
                HelpersTags.SENT_ALERTS to HelpersTags.sentAlert(4),
            )
        pages.forEach { (row, entry) ->
            page(bo()) {
                server.failing = true
                openList(row, HelpersTags.LIST_RETRY)
                assertEquals(words(Res.string.helpers_no_contact), ui.says(HelpersTags.LIST_PROBLEM).trim())
                assertEquals(words(Res.string.helper_try_again), ui.says(HelpersTags.LIST_RETRY).trim())
                assertFalse(ui.isShown(HelpersTags.LIST_NONE), "whether there is anything is not known")

                server.failing = false
                ui.choose(HelpersTags.LIST_RETRY)
                await(entry)
                assertFalse(ui.isShown(HelpersTags.LIST_PROBLEM))
            }
        }
    }

    @Test
    fun `AC-40 the older ones come below the others when they are asked for`() {
        server.lists.pageSize = 2
        server.lists.activity = listOf<Long>(9, 7, 3).map { did(it, HelperActivityKind.ADDED) }
        server.lists.alerts = listOf<Long>(8, 6, 4).map { told(it) }
        val pages =
            mapOf(
                HelpersTags.ACTIVITY to listOf<Long>(9, 7, 3).map(HelpersTags::activityEntry),
                HelpersTags.SENT_ALERTS to listOf<Long>(8, 6, 4).map(HelpersTags::sentAlert),
            )
        pages.forEach { (row, entries) ->
            page(bo()) {
                openList(row, entries.first())
                assertEquals("Vis flere", ui.says(HelpersTags.LIST_MORE).trim())
                assertFalse(ui.isShown(entries.last()))

                server.failing = true
                ui.choose(HelpersTags.LIST_MORE)
                await(HelpersTags.LIST_PROBLEM)
                assertTrue(ui.isShown(entries.first()), "what is there stays")

                server.failing = false
                ui.choose(HelpersTags.LIST_MORE)
                await(entries.last())
                entries.forEach { assertTrue(ui.isShown(it), it) }
                assertFalse(ui.isShown(HelpersTags.LIST_MORE))
                assertFalse(ui.isShown(HelpersTags.LIST_PROBLEM))
                assertEquals(listOf("I dag"), headings().drop(1), "a day has one heading, also over two pages")
            }
        }
    }

    @Test
    fun `AC-45 nothing of the lists is kept by the phone or in a tag`() {
        server.lists.activity = listOf(did(3, HelperActivityKind.ADDED, "Gynækolog"))
        page(bo()) {
            openList(HelpersTags.ACTIVITY, HelpersTags.activityEntry(3))
            assertTrue("Gynækolog" in ui.pageSays())
            assertFalse("Gynækolog" in savedAndTags())
        }
    }
}
