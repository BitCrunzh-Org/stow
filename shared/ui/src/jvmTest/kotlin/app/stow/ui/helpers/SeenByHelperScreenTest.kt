package app.stow.ui.helpers

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import app.stow.api.AppViewDto
import app.stow.api.Routes
import app.stow.api.helper.HelperPlan
import app.stow.api.helper.HelpersResponse
import app.stow.client.helper.HelperArea
import app.stow.client.helper.HelperPlanState
import app.stow.domain.CheckInKind
import app.stow.domain.TaskType
import app.stow.domain.helper.Permission
import app.stow.ui.helper.HelperPage
import app.stow.ui.helper.HelperScreenFixtures
import app.stow.ui.helper.HelperScreenFixtures.TODAY
import app.stow.ui.helper.HelperScreenFixtures.TUESDAY
import app.stow.ui.helper.HelperScreenFixtures.dentist
import app.stow.ui.helper.HelperScreenFixtures.laundry
import app.stow.ui.helper.HelperScreenFixtures.medicine
import app.stow.ui.helper.HelperScreenFixtures.steps
import app.stow.ui.helper.HelperScreenFixtures.tidy
import app.stow.ui.helper.HelperScreenFixtures.withSteps
import app.stow.ui.helper.HelperTags
import app.stow.ui.helper.choose
import app.stow.ui.helper.isShown
import app.stow.ui.helper.pageSays
import app.stow.ui.helper.says
import app.stow.ui.helper.words
import app.stow.ui.resources.Res
import app.stow.ui.resources.helper_app_title
import app.stow.ui.resources.helper_try_again
import app.stow.ui.resources.helpers_no_contact
import app.stow.ui.resources.settings_sign_out
import app.stow.ui.task.SubtaskTags
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Slice 005 T-19, third part (AC-12, with AC-10, AC-15, AC-16, AC-22, AC-43, AC-44 and AC-45): "See what <helper>
 * sees" on the phone, opened from the Helpers page as in [HelpersScreenTest]. The logic is tested in `SeenByHelperTest`
 * (`shared/client`), and the helper's screens themselves in `app.stow.ui.helper`. It is half past midnight on Monday 14
 * December 2026.
 *
 * API (names chosen here), package `app.stow.ui.helpers`. [HelpersTags] gains:
 * - `SEEN`, the button on the Helpers page
 * - on the page `SEEN_ABOUT`, the line above the helper's screens, `SEEN_PAUSED`, the line in place of them during a
 *   pause, and `SEEN_ALERTS`, the line in place of the helper's alert settings; `BACK`, `LIST_PROBLEM` and
 *   `LIST_RETRY` as on the lists' pages
 *
 * The page, for [app.stow.ui.FontScaleTest]; its root passes the user's nickname from the account the settings have
 * loaded, and the time as it is when the answer comes:
 *
 *     internal interface SeenByHelperActions { fun retry(); fun back() }
 *     @Composable internal fun SeenByHelperPage(state: SeenByHelperState, helper: ConnectedHelperDto,
 *         userNickname: String, now: Now, zone: TimeZone, actions: SeenByHelperActions)
 *
 * It holds the web app's own frame, tagged [HelperTags.PAGE], in its narrow layout however wide the window is, and
 * without its header. The frame gets to know that it is read only, in a way the implementer chooses.
 *
 * Danish strings for the owner to read, `%1$s` is the helper's nickname:
 * - `helpers_seen` ("Se hvad %1$s ser"), on the button and as the heading of the page
 * - `helpers_seen_about` ("Sådan ser Stow ud for %1$s. Du kan ikke ændre noget her.")
 * - `helpers_seen_paused` ("%1$s ser ikke noget af din plan indtil %2$s, fordi adgangen er på pause.", a day as 21/12)
 * - `helpers_seen_alerts` ("%1$s vælger selv, hvordan beskeder skal komme. Det bliver ikke vist her.")
 *
 * Readings:
 * - What changes something is there and turned off, as the user is to see what the helper can do. So the words, rows
 *   and numbers are the same as on the web, and a button the helper does not have is not there (AC-22). What only looks
 *   works.
 * - The button to the user's settings is turned off too: all behind it is for changing.
 * - The web app's header is left out. Its "Log ud" could be taken for the phone's own.
 * - The Connection area shows what the helper may do, what waits for the user, and setup rights. "Ask for more" and
 *   "Leave" are turned off. How the helper gets alerts, with their quiet hours, is their own matter, and one line says
 *   that it is left out; the line is there when the answer has such settings. What the helper has not yet seen of a
 *   change of permissions is not known to the phone, so that note is not shown.
 * - The permissions, the open request and setup rights are those of the Helpers page; the rest is from the preview.
 * - It is asked for when the page opens and when the app comes back to it, never while it stays open.
 * - Without the user's nickname the words would not be the helper's, so that is no contact as well, and "Prøv igen"
 *   asks for the account too.
 * - When there is no helper any more the user is back on the Helpers page, which asks again.
 */
@OptIn(ExperimentalTestApi::class)
class SeenByHelperScreenTest : HelperListsPage() {
    private val everything = bo(ALL_PERMISSIONS)
    private val paused = NOBODY.copy(helper = bo().helper?.copy(pausedUntil = LocalDate(2026, 12, 21)))
    private val movable = with(HelperScreenFixtures) { listOf(shopping, evening, tidy, call) }

    /** The ticks and the Move buttons on the cards of Plan (AC-49). */
    private val onCards =
        movable.map { HelperTags.rowMove(it.id, TODAY) } +
            (movable + medicine + laundry).map { HelperTags.rowDone(it.id, TODAY) }
    private val alertRow = HelperTags.alert(4)
    private val slidingRow = HelperTags.attentionSliding(tidy.id, TODAY)

    /** What changes something, by where it is; all of it is there with [ALL_PERMISSIONS]. */
    private val changing =
        mapOf(
            HelperArea.ATTENTION to
                listOf(alertRow, slidingRow).map(HelperTags::handled) +
                CheckInKind.KEEPS_SLIDING.answers.map { HelperTags.answer(slidingRow, it) },
            HelperArea.PLAN to listOf(HelperTags.SETTINGS_OPEN, HelperTags.PUSH) + onCards,
            HelperArea.TASKS to listOf(HelperTags.TASK_ADD),
        )
    private val changingTask =
        with(HelperTags) { listOf(TASK_MOVE, TASK_DONE, TASK_SKIP, TASK_EDIT, TASK_DELETE, undoMove(2)) } +
            steps.map { SubtaskTags.tick(it.id) }

    /** The Connection area of [HelperPage] is not the real one. */
    private val comparedAreas = HelperArea.entries - HelperArea.CONNECTION

    /** All that a part of the page says, and its controls with whether each can be used. */
    private data class Look(
        val words: String,
        val controls: Map<String, Boolean>,
    )

    private fun ComposeUiTest.lookAt(tag: String): Look {
        val controls = onAllNodes(hasClickAction() and hasAnyAncestor(hasTestTag(tag))).fetchSemanticsNodes()
        val canBeUsed =
            controls.associate {
                val name = it.config.getOrNull(SemanticsProperties.TestTag) ?: it.says()
                name to (SemanticsProperties.Disabled !in it.config)
            }
        return Look(says(tag).replace(Regex("""\s+"""), " ").trim(), canBeUsed)
    }

    /** Each area as Bo has it on a phone with [plan], without the web app's header. */
    private fun onTheWeb(plan: HelperPlan): Map<HelperArea, Look> {
        val header = "${words(Res.string.helper_app_title)} ${words(Res.string.settings_sign_out)}"
        val looks = mutableMapOf<HelperArea, Look>()
        onWebPage(plan) {
            comparedAreas.forEach { area ->
                choose(HelperTags.area(area))
                val look = lookAt(HelperTags.PAGE)
                assertTrue(look.words.startsWith(header), look.words)
                val words = look.words.removePrefix(header).trim()
                looks[area] = Look(words, look.controls - HelperTags.SIGN_OUT)
            }
        }
        return looks
    }

    private fun onWebPage(
        plan: HelperPlan,
        test: ComposeUiTest.() -> Unit,
    ) = runComposeUiTest {
        val connection = HelperScreenFixtures.connection.copy(nickname = "Kim", permissions = plan.permissions)
        val state = HelperPlanState.Shown(connection, plan, HelperScreenFixtures.FETCHED, unreachable = false)
        val web = HelperPage(this, HelperPage.PHONE, state)
        web.now = HelperScreenFixtures.at(hour = 0, minute = 30)
        web.open()
        test()
    }

    private fun Look.turnedOff(tags: List<String>): Look {
        assertTrue(controls.keys.containsAll(tags), "${controls.keys} has not all of $tags")
        return copy(controls = controls.mapValues { (tag, canBeUsed) -> canBeUsed && tag !in tags })
    }

    /** The page with what Bo sees, opened from the Helpers page. */
    private fun seen(
        overview: HelpersResponse = everything,
        isSmall: Boolean = false,
        test: HelpersPagePhone.() -> Unit,
    ) = page(overview, isSmall) {
        openList(HelpersTags.SEEN, HelperTags.PAGE)
        test()
    }

    private fun HelpersPagePhone.assertNoPlanShows() {
        assertFalse(ui.isShown(HelperTags.PAGE))
        val said = ui.pageSays()
        assertEquals(emptyList(), HelperScreenFixtures.titles.filter { it in said })
    }

    /** What was asked for besides what the settings and the Helpers page ask for themselves. */
    private fun requestsForThePage() =
        server.requests - setOf(Routes.ME, Routes.HELPERS, Routes.HELPERS_PROPOSALS).map { "GET $it" }.toSet()

    @Test
    fun `AC-12 AC-15 what a connected helper sees is a tap away also during a pause`() {
        listOf(bo(), paused).forEach { overview ->
            page(overview) {
                await(HelpersTags.SEEN)
                assertEquals("Se hvad Bo ser", ui.says(HelpersTags.SEEN).trim())
            }
        }
        page(bo(waiting = true, asks = CO_PLANNER)) {
            await(HelpersTags.APPROVE)
            assertFalse(ui.isShown(HelpersTags.SEEN), "Bo has no access yet")
        }
        page(NOBODY) { assertFalse(ui.isShown(HelpersTags.SEEN)) }
    }

    @Test
    fun `AC-12 AC-43 the page says whose view it is and that nothing can be changed`() =
        seen {
            assertEquals("Se hvad Bo ser", headings().first())
            val about = "Sådan ser Stow ud for Bo. Du kan ikke ændre noget her."
            assertEquals(about, ui.says(HelpersTags.SEEN_ABOUT).trim())
            assertFalse(ui.isShown(HelpersTags.HELPER), "a page of its own")
            listOf(HelperTags.TITLE, HelperTags.SIGN_OUT).forEach { assertFalse(ui.isShown(it), it) }
            assertFalse(ui.isShown(HelperTags.USER), "the wide layout is not for the phone")
            assertControlsHaveWords()
        }

    @Test
    fun `AC-10 AC-12 AC-22 each area is as on the helper's own page with what changes something turned off`() {
        val cases =
            listOf(
                SEEN_PLAN to changing,
                SEEN_BY_ONE_WHO_ONLY_SEES to emptyMap(),
            )
        cases.forEach { (plan, turnedOff) ->
            val web = onTheWeb(plan)
            server.preview.plan = plan
            // As wide as the web page: on a wider one the user's view can be shown as on a tablet (AC-25a).
            seen(bo(plan.permissions.toSet()), isSmall = true) {
                comparedAreas.forEach { area ->
                    ui.choose(HelperTags.area(area))
                    val expected = web.getValue(area).turnedOff(turnedOff[area].orEmpty())
                    assertEquals(expected, ui.lookAt(HelperTags.PAGE), "$area")
                }
            }
        }
    }

    @Test
    fun `AC-12 AC-25 the user's views are as on the helper's own page`() {
        val views = AppViewDto.entries.map { HelperTags.view(it) }
        val web = mutableMapOf<String, Look>()
        onWebPage(SEEN_PLAN) {
            choose(HelperTags.area(HelperArea.USER_VIEW))
            views.forEach {
                choose(it)
                web[it] = lookAt(HelperTags.PAGE)
            }
        }
        seen(isSmall = true) {
            ui.choose(HelperTags.area(HelperArea.USER_VIEW))
            views.forEach {
                ui.choose(it)
                val (words, controls) = ui.lookAt(HelperTags.PAGE)
                val expected = web.getValue(it)
                assertTrue(expected.words.endsWith(words), "$it: $words\n  and not ${expected.words}")
                assertEquals(expected.controls - HelperTags.SIGN_OUT, controls, it)
            }
            assertEquals(listOf("GET ${Routes.HELPERS_PREVIEW}"), requestsForThePage())
        }
    }

    @Test
    fun `AC-12 AC-22 AC-47 an open task is as on the helper's own page with its buttons and ticks turned off`() {
        val plan = SEEN_PLAN.withSteps(done = listOf("s1"))
        server.preview.plan = plan
        val task = HelperTags.task(tidy.id, TODAY)
        var onWeb: Look? = null
        onWebPage(plan) {
            choose(HelperTags.area(HelperArea.PLAN))
            choose(task)
            onWeb = lookAt(HelperTags.DETAILS)
        }
        seen {
            ui.choose(HelperTags.area(HelperArea.PLAN))
            ui.choose(task)
            assertTrue(ui.isShown(HelperTags.HISTORY))
            assertEquals(checkNotNull(onWeb).turnedOff(changingTask), ui.lookAt(HelperTags.DETAILS))
            steps.forEach { assertTrue(it.title in ui.says(SubtaskTags.tick(it.id)), it.title) }
        }
    }

    @Test
    fun `AC-12 days and filters and periods can be chosen and a task opened and closed`() =
        seen {
            ui.choose(HelperTags.area(HelperArea.PLAN))
            ui.choose(HelperTags.day(TUESDAY))
            ui.choose(HelperTags.task(dentist.id, TODAY))
            assertTrue(dentist.title in ui.says(HelperTags.DETAILS))
            ui.choose(HelperTags.DETAILS_CLOSE)
            assertFalse(ui.isShown(HelperTags.DETAILS))

            ui.choose(HelperTags.area(HelperArea.TASKS))
            ui.choose(HelperTags.filterType(TaskType.APPOINTMENT))
            assertTrue(ui.isShown(HelperTags.listed(dentist.id)))
            assertFalse(ui.isShown(HelperTags.listed(medicine.id)))

            ui.choose(HelperTags.area(HelperArea.STATISTICS))
            val week = ui.says(HelperTags.STATS_DAYS)
            ui.choose(HelperTags.STATS_LAST_30)
            assertFalse(week == ui.says(HelperTags.STATS_DAYS))
        }

    @Test
    fun `AC-12 whatever is pressed nothing is sent but the question for the page`() {
        server.preview.plan = SEEN_PLAN.withSteps(done = listOf("s1"))
        seen {
            changing.forEach { (area, tags) ->
                ui.choose(HelperTags.area(area))
                tags.forEach { ui.choose(it) }
            }
            ui.choose(HelperTags.area(HelperArea.PLAN))
            ui.choose(HelperTags.task(tidy.id, TODAY))
            changingTask.forEach { ui.choose(it) }
            assertTrue(ui.isShown(HelperTags.DETAILS), "no button did anything")
            ui.choose(HelperTags.DETAILS_CLOSE)
            assertFalse(ui.isShown(HelperTags.MARK_NOTE), "nothing waits to be sent")
            ui.choose(HelperTags.area(HelperArea.CONNECTION))
            listOf(HelperTags.ASK_MORE, HelperTags.LEAVE).forEach { ui.choose(it) }

            assertEquals(listOf("GET ${Routes.HELPERS_PREVIEW}"), requestsForThePage())
        }
    }

    @Test
    fun `AC-10 AC-12 the Connection area shows what the helper may do and leaves their alert settings out`() {
        val asking = checkNotNull(bo(asks = CO_PLANNER).helper)
        server.preview.plan = SEEN_PLAN.copy(permissions = SUPPORT.sorted())
        seen(NOBODY.copy(helper = asking.copy(setupUntil = HelpersPageServer.END))) {
            ui.choose(HelperTags.area(HelperArea.CONNECTION))

            fun permissionsIn(tag: String): Set<Permission> {
                val said = ui.says(tag)
                return Permission.entries.filterTo(mutableSetOf()) { words(it.words()) in said }
            }
            assertEquals(SUPPORT, permissionsIn(HelperTags.PERMISSIONS))
            assertEquals(CO_PLANNER, permissionsIn(HelperTags.ASKED))
            assertTrue("16/12" in ui.says(HelperTags.SETUP))
            listOf(HelperTags.ASK_MORE, HelperTags.LEAVE).forEach { ui.onNodeWithTag(it).assertIsNotEnabled() }

            assertFalse(ui.isShown(HelperTags.ALERT_SETTINGS))
            val leftOut = "Bo vælger selv, hvordan beskeder skal komme. Det bliver ikke vist her."
            assertEquals(leftOut, ui.says(HelpersTags.SEEN_ALERTS).trim())
        }
    }

    @Test
    fun `AC-12 AC-44 on a small phone the way back is in reach everywhere and most of it is the helper's view`() =
        seen(isSmall = true) {
            val back = ui.onNodeWithTag(HelpersTags.BACK)
            HelperArea.entries.forEach { area ->
                ui.choose(HelperTags.area(area))
                back.assertIsDisplayed()
            }
            val view = ui.onNodeWithTag(HelperTags.PAGE).getUnclippedBoundsInRoot()
            assertTrue(view.bottom - view.top >= 360.dp, "$view")

            ui.choose(HelperTags.area(HelperArea.PLAN))
            ui.choose(HelperTags.task(tidy.id, TODAY))
            back.assertIsDisplayed()
            ui.choose(HelpersTags.BACK)
            await(HelpersTags.HELPER)
            assertFalse(ui.isShown(HelperTags.PAGE))
        }

    @Test
    fun `AC-12 AC-15 during a pause the page says until which day the helper sees nothing`() =
        page(paused) {
            openList(HelpersTags.SEEN, HelpersTags.SEEN_PAUSED)
            val expected = "Bo ser ikke noget af din plan indtil 21/12, fordi adgangen er på pause."
            assertEquals(expected, ui.says(HelpersTags.SEEN_PAUSED).trim())
            assertNoPlanShows()
            assertFalse(ui.isShown(HelpersTags.SEEN_ABOUT), "there is nothing to see")
            assertFalse(ui.isShown(HelpersTags.LIST_RETRY), "nothing is wrong")

            ui.choose(HelpersTags.BACK)
            await(HelpersTags.RESUME)
        }

    @Test
    fun `AC-12 AC-15 it is asked for again when the app comes back to the page`() =
        seen {
            comeBackTo(paused)
            await(HelpersTags.SEEN_PAUSED)
            assertNoPlanShows()

            comeBackTo(everything)
            await(HelperTags.PAGE)
        }

    @Test
    fun `AC-12 AC-16 when the helper has left meanwhile the user is back on the Helpers page as it is now`() =
        page(everything) {
            await(HelpersTags.SEEN)
            server.overview = NOBODY
            ui.choose(HelpersTags.SEEN)
            await(HelpersTags.INVITE)
            assertNoPlanShows()
            assertFalse(ui.isShown(HelpersTags.SEEN_ABOUT))
        }

    @Test
    fun `AC-12 without contact the page says so and can be asked for again`() =
        page(everything) {
            await(HelpersTags.SEEN)
            server.failing = true
            openList(HelpersTags.SEEN, HelpersTags.LIST_RETRY)
            assertEquals(words(Res.string.helpers_no_contact), ui.says(HelpersTags.LIST_PROBLEM).trim())
            assertEquals(words(Res.string.helper_try_again), ui.says(HelpersTags.LIST_RETRY).trim())
            assertTrue(ui.isShown(HelpersTags.BACK))

            server.failing = false
            ui.choose(HelpersTags.LIST_RETRY)
            await(HelperTags.PAGE)
            assertFalse(ui.isShown(HelpersTags.LIST_PROBLEM))
        }

    @Test
    fun `AC-12 the screens name the user as the helper sees them and are not shown until the name is known`() {
        server.accountFails = true
        page(everything) {
            openList(HelpersTags.SEEN, HelpersTags.LIST_RETRY)
            assertNoPlanShows()

            server.accountFails = false
            ui.choose(HelpersTags.LIST_RETRY)
            await(HelperTags.PAGE)
            ui.choose(HelperTags.area(HelperArea.PLAN))
            assertTrue("Kim" in ui.says(HelperTags.HEADING))
        }
    }

    @Test
    fun `AC-45 what the helper sees is neither kept nor in a tag and is gone when the page closes`() {
        val title = "Gynækolog"
        server.preview.plan =
            SEEN_PLAN.copy(tasks = SEEN_PLAN.tasks.map { if (it.id == tidy.id) it.copy(title = title) else it })
        seen {
            ui.choose(HelperTags.area(HelperArea.PLAN))
            assertTrue(title in ui.pageSays())
            assertFalse(title in savedAndTags())

            ui.choose(HelpersTags.BACK)
            await(HelpersTags.SEEN)
            server.failing = true
            openList(HelpersTags.SEEN, HelpersTags.LIST_RETRY)
            assertNoPlanShows()
            assertFalse(title in ui.pageSays())
        }
    }
}
