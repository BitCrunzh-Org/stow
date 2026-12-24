package app.stow.ui.helpers

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import app.stow.api.helper.EndedConnectionDto
import app.stow.api.helper.PermissionRequestDto
import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import app.stow.ui.helper.choose
import app.stow.ui.helper.isShown
import app.stow.ui.helper.pageSays
import app.stow.ui.helper.says
import app.stow.ui.helper.words
import app.stow.ui.helpers.HelpersPageServer.Companion.codeOf
import app.stow.ui.helpers.HelpersPageServer.Companion.linkOf
import app.stow.ui.resources.Res
import app.stow.ui.resources.helpers_about
import app.stow.ui.resources.helpers_decline_later
import app.stow.ui.resources.helpers_decline_waiting
import app.stow.ui.resources.helpers_no_contact
import app.stow.ui.resources.helpers_out_of_date
import app.stow.ui.resources.helpers_pause_about
import app.stow.ui.resources.helpers_remove_about
import app.stow.ui.resources.helpers_setup_about
import app.stow.ui.resources.task_form_pick_ok
import kotlinx.datetime.LocalDate
import java.util.TimeZone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * Slice 005 T-8 and T-10 (AC-6, AC-8, AC-11, AC-14 to AC-16, AC-44, AC-45): the phone's Helpers page, opened from
 * the settings over the app's own Koin modules and a fake server. The logic is tested in `HelpersTest`
 * (`shared/client`).
 *
 * API (names chosen here), package `app.stow.ui.helpers` unless named:
 * - `fun interface TextSharer { fun share(text: String) }`, which the app shell's Koin module provides. Without one,
 *   as `ExactAlarms` is optional too, there is no Share button.
 * - `stowModules` holds one `Helpers`; `SettingsPage.HELPERS` is the page before `ACCOUNT`. [SettingsRoot] shows it.
 *   What `SettingsScreen` gains needs a default, as other tests call it.
 * - The page calls `Helpers.load()` each time `LocalLifecycleOwner` starts or resumes. Times are in the plan's zone,
 *   else the phone's. Copying goes through `LocalClipboardManager`, the only one that common code can give a text.
 * - `internal fun Permission.userWords(): StringResource`, without arguments: what a helper can do, as the user would
 *   say it ("opgaver, hjælperen selv har tilføjet"). No permission's words are part of another's.
 *
 * `object HelpersTags`:
 * - `INVITE`; the choosing page: `preset(p: PermissionPreset)`, selected or not, `permission(p: Permission)`, on or
 *   off, `MAKE` and `BACK`
 * - the open invitation: `LINK`, `SHARE`, `COPY`, `CODE` (one text; its digits may be spaced), `UNTIL`,
 *   `NEW_INVITATION` (opens the choosing page), `CANCEL`
 * - a request: `ASKED_MORE` and `ASKED_LESS`, each shown when there is any, `APPROVE`, `ADJUST` (opens the switches,
 *   starting with what is asked for), `ADJUST_SEND`, `DECLINE`
 * - `HELPER`, around the nickname; `STATE`, the line about a pause or setup rights; `PROBLEM`; `RETRY`, when nothing
 *   is known yet. A connected helper's switches have the tags of `permission` too.
 * - a connected helper: `SETUP_GIVE`, or `SETUP_DONE` while the rights hold; `PAUSE`, which opens the phone's own
 *   `DateDialog`, or `RESUME` during a pause
 * - `REMOVE`, for a waiting helper too; it opens `REMOVE_DIALOG` (around the words and buttons), with
 *   `REMOVE_CONFIRM` and `REMOVE_CANCEL`
 * - `ended(id: Long)`, around the note that a connection has ended, and its button `endedOk(id: Long)`
 *
 * Danish strings, for the owner to read: without arguments `helpers_about` (what a helper is), `helpers_no_contact`,
 * `helpers_out_of_date`, `helpers_decline_waiting` (such as "Nej, forbind med det, jeg har tilbudt") and
 * `helpers_decline_later` (such as "Nej, behold det, som det er"). With %1$s for the helper's nickname:
 * `helpers_setup_about` (they can also add and edit tasks and change capacity, waking hours and busy time; it ends
 * by itself after 24 hours), `helpers_pause_about` (they see nothing but the day the pause ends, and are not told
 * why) and `helpers_remove_about` (access ends at once, and tasks they have added stay).
 *
 * Readings: a link that may have been replaced is neither shared nor copied, so both buttons are disabled until
 * there is contact. A request that is no longer the open one closes the page for adjusting it. A waiting helper has
 * no switches, as they have no access yet. Cancelling an invitation is not asked about twice. The app never asks why
 * there is a pause. It ends when the chosen day begins, so the first day to choose is tomorrow in the page's zone.
 * That a connection has ended is told above whatever else the page shows, until the user says OK and the server
 * knows it, as on the web. A removal that failed closes the dialog, so that the problem can be seen.
 */
@OptIn(ExperimentalTestApi::class)
class HelpersScreenTest {
    private val phoneZone = TimeZone.getDefault()
    private val server = HelpersPageServer()

    @BeforeTest
    fun inCopenhagen() = TimeZone.setDefault(TimeZone.getTimeZone("Europe/Copenhagen"))

    @AfterTest
    fun backHome() = TimeZone.setDefault(phoneZone)

    /** The page on a phone that has just started, once it shows [first]. */
    private fun page(
        first: String,
        test: HelpersPagePhone.() -> Unit,
    ) = runComposeUiTest {
        val phone = HelpersPagePhone(this, server)
        try {
            phone.open()
            phone.await(first)
            phone.test()
        } finally {
            phone.close()
        }
    }

    private fun HelpersPagePhone.switch(permission: Permission) = ui.onNodeWithTag(HelpersTags.permission(permission))

    private fun HelpersPagePhone.preset(preset: PermissionPreset) = ui.onNodeWithTag(HelpersTags.preset(preset))

    private fun HelpersPagePhone.awaitOn(permission: Permission) =
        awaitThat("$permission is on") {
            val tag = HelpersTags.permission(permission)
            val state = if (ui.isShown(tag)) switch(permission).fetchSemanticsNode().config else null
            state?.getOrNull(SemanticsProperties.ToggleableState) == ToggleableState.On
        }

    private fun HelpersPagePhone.awaitNoContact() = awaitProblem(words(Res.string.helpers_no_contact))

    private fun HelpersPagePhone.awaitProblem(expected: String) =
        awaitThat(expected) { ui.isShown(HelpersTags.PROBLEM) && ui.says(HelpersTags.PROBLEM).trim() == expected }

    private fun HelpersPagePhone.permissionsIn(tag: String): Set<Permission> {
        val said = if (ui.isShown(tag)) ui.says(tag) else ""
        return Permission.entries.filter { words(it.userWords()) in said }.toSet()
    }

    private fun HelpersPagePhone.digits() = ui.says(HelpersTags.CODE).filter { it.isDigit() }

    private fun HelpersPagePhone.makeInvitation() {
        ui.choose(HelpersTags.INVITE)
        ui.choose(HelpersTags.MAKE)
        await(HelpersTags.CODE)
    }

    private fun HelpersPagePhone.assertControlsHaveWords() {
        val controls = ui.onAllNodes(hasClickAction()).fetchSemanticsNodes()
        assertEquals(emptyList(), controls.filter { it.says().isBlank() }.map { it.config })
    }

    private fun HelpersPagePhone.assertUntil() {
        val until = ui.says(HelpersTags.UNTIL)
        assertTrue("16/12" in until && Regex("""\b14[.:]05\b""") in until, until)
    }

    /** [day] of December in the open date picker. */
    private fun HelpersPagePhone.december(day: Int) =
        ui.onNode(
            hasClickAction() and hasAnyAncestor(isDialog()) and
                SemanticsMatcher("$day December") { Regex("""\b$day\b.*2026""") in it.says() },
        )

    @Test
    fun `AC-6 without a helper the page says what one is and offers Support in the user's words`() {
        page(HelpersTags.INVITE) {
            assertTrue(words(Res.string.helpers_about) in ui.pageSays())

            ui.choose(HelpersTags.INVITE)

            preset(PermissionPreset.SUPPORT).assertIsSelected()
            Permission.entries.forEach {
                switch(it).run { if (it in SUPPORT) assertIsOn() else assertIsOff() }
                assertTrue(words(it.userWords()) in ui.says(HelpersTags.permission(it)), "$it")
            }
            switch(Permission.SEE_PLAN).assertIsNotEnabled()
            assertTrue("Hjælperen kan" in ui.pageSays())
            listOf("du selv har", "brugeren").forEach { assertFalse(it in ui.pageSays().lowercase(), it) }
            assertControlsHaveWords()

            ui.choose(HelpersTags.preset(PermissionPreset.CO_PLANNER))
            switch(Permission.MOVE_TASKS).assertIsOn()
            ui.choose(HelpersTags.permission(Permission.MARK))
            PermissionPreset.entries.forEach { preset(it).assertIsNotSelected() }
            ui.choose(HelpersTags.MAKE)
            await(HelpersTags.CODE)

            assertEquals(CO_PLANNER + Permission.MARK, server.offered())
        }
    }

    @Test
    fun `AC-6 the link is shared or copied alone and the code is set out large`() =
        page(HelpersTags.INVITE) {
            makeInvitation()

            assertEquals(SUPPORT, server.offered())
            assertTrue(linkOf(1) in ui.says(HelpersTags.LINK))
            assertEquals(codeOf(1), digits())
            val layouts = mutableListOf<TextLayoutResult>()
            val code = ui.onNodeWithTag(HelpersTags.CODE, useUnmergedTree = true).fetchSemanticsNode()
            val _ = code.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
            val size =
                layouts
                    .single()
                    .layoutInput.style.fontSize
            assertTrue(size.value >= LARGE, "$size")
            assertUntil()
            assertControlsHaveWords()

            ui.choose(HelpersTags.SHARE)
            ui.choose(HelpersTags.COPY)

            assertEquals(listOf(linkOf(1)), shared)
            assertEquals(listOf(linkOf(1)), copied)
        }

    @Test
    fun `AC-6 a new invitation takes the place of the open one and can be cancelled`() =
        page(HelpersTags.INVITE) {
            makeInvitation()
            ui.choose(HelpersTags.NEW_INVITATION)
            ui.choose(HelpersTags.BACK)
            assertEquals(codeOf(1), digits(), "nothing is replaced before the new one is made")

            ui.choose(HelpersTags.NEW_INVITATION)
            ui.choose(HelpersTags.MAKE)
            awaitThat("the new code") { ui.isShown(HelpersTags.CODE) && digits() == codeOf(2) }
            assertTrue(linkOf(2) in ui.says(HelpersTags.LINK))

            ui.choose(HelpersTags.CANCEL)
            await(HelpersTags.INVITE)
            assertEquals(NOBODY, server.overview)
            assertFalse(ui.isShown(HelpersTags.CODE))
        }

    @Test
    fun `AC-6 AC-45 after a restart only that an invitation is open and until when is left`() {
        page(HelpersTags.INVITE) {
            makeInvitation()
            val left = savedAndTags()
            assertTrue(HelpersTags.CODE in left, "the tags are read")
            listOf("ToKeN", codeOf(1)).forEach { assertFalse(it in left, "kept or in a tag") }
        }
        page(HelpersTags.UNTIL) {
            assertUntil()
            listOf(HelpersTags.LINK, HelpersTags.CODE, HelpersTags.SHARE, HelpersTags.COPY)
                .forEach { assertFalse(ui.isShown(it), it) }
            ui.choose(HelpersTags.CANCEL)
            await(HelpersTags.INVITE)
        }
    }

    @Test
    fun `AC-6 without contact that is said and the link is not shared until there is contact again`() {
        server.failing = true
        page(HelpersTags.RETRY) {
            awaitNoContact()
            assertFalse(ui.isShown(HelpersTags.INVITE), "whether there is a helper is not known")
            server.failing = false
            ui.choose(HelpersTags.RETRY)
            await(HelpersTags.INVITE)
            assertFalse(ui.isShown(HelpersTags.PROBLEM))

            server.failing = true
            ui.choose(HelpersTags.INVITE)
            ui.choose(HelpersTags.permission(Permission.MARK))
            ui.choose(HelpersTags.MAKE)
            awaitNoContact()
            switch(Permission.MARK).assertIsOn()
            server.failing = false
            ui.choose(HelpersTags.MAKE)
            await(HelpersTags.CODE)

            server.failing = true
            comeBackTo()
            awaitNoContact()
            listOf(HelpersTags.SHARE, HelpersTags.COPY).forEach { ui.onNodeWithTag(it).assertIsNotEnabled() }

            server.failing = false
            comeBackTo()
            awaitGone(HelpersTags.PROBLEM)
            listOf(HelpersTags.SHARE, HelpersTags.COPY).forEach { ui.onNodeWithTag(it).assertIsEnabled() }
        }
    }

    @Test
    fun `AC-8 a waiting helper's wishes are shown and approved or declined in clear words`() {
        val waiting = bo(waiting = true, asks = SUPPORT + Permission.MOVE_TASKS - Permission.GET_ALERTS)
        val answers =
            mapOf(
                HelpersTags.APPROVE to SUPPORT + Permission.MOVE_TASKS - Permission.GET_ALERTS,
                HelpersTags.DECLINE to SUPPORT,
            )
        answers.forEach { (answer, expected) ->
            server.overview = NOBODY
            page(HelpersTags.INVITE) {
                comeBackTo(waiting)
                await(answer)
                assertTrue("Bo" in ui.pageSays())
                assertEquals(setOf(Permission.MOVE_TASKS), permissionsIn(HelpersTags.ASKED_MORE))
                assertEquals(setOf(Permission.GET_ALERTS), permissionsIn(HelpersTags.ASKED_LESS))
                assertFalse(ui.isShown(HelpersTags.permission(Permission.MARK)))
                val decline = words(Res.string.helpers_decline_waiting)
                assertEquals(decline, ui.says(HelpersTags.DECLINE).trim())
                assertTrue("forbind" in decline.lowercase() && Regex("tilb(ød|ud)") in decline, decline)
                assertControlsHaveWords()

                ui.choose(answer)

                await(HelpersTags.HELPER)
                awaitGone(answer)
                assertEquals(bo(expected), server.overview)
            }
        }
    }

    @Test
    fun `AC-8 the user adjusts what is asked for and never answers a request they have not seen`() {
        server.overview = bo(waiting = true, asks = CO_PLANNER)
        page(HelpersTags.ADJUST) {
            assertFalse(ui.isShown(HelpersTags.ASKED_LESS), "editing all tasks covers editing the helper's own")
            ui.choose(HelpersTags.ADJUST)
            switch(Permission.MOVE_TASKS).assertIsOn()
            switch(Permission.SEE_PLAN).assertIsNotEnabled()

            val other = PermissionRequestDto(6, (SUPPORT + Permission.PUSH_DAY).sorted())
            server.overview = NOBODY.copy(helper = server.overview.helper?.copy(request = other))
            ui.choose(HelpersTags.ADJUST_SEND)
            awaitProblem(words(Res.string.helpers_out_of_date))
            await(HelpersTags.ASKED_MORE)
            assertEquals(setOf(Permission.PUSH_DAY), permissionsIn(HelpersTags.ASKED_MORE))
            assertEquals(other, server.overview.helper?.request)

            ui.choose(HelpersTags.ADJUST)
            switch(Permission.PUSH_DAY).assertIsOn()
            ui.choose(HelpersTags.permission(Permission.PUSH_DAY))
            ui.choose(HelpersTags.permission(Permission.MARK))
            ui.choose(HelpersTags.ADJUST_SEND)
            await(HelpersTags.HELPER)
            awaitGone(HelpersTags.ADJUST_SEND)
            assertEquals(bo(SUPPORT + Permission.MARK), server.overview)
        }
    }

    @Test
    fun `AC-11 a switch changes the helper at once and stays as it was when that failed`() {
        server.overview = bo()
        page(HelpersTags.HELPER) {
            assertTrue("Bo" in ui.says(HelpersTags.HELPER) && "Bo kan" in ui.pageSays())
            assertFalse(ui.isShown(HelpersTags.INVITE))
            assertFalse(ui.isShown(HelpersTags.STATE))
            switch(Permission.SEE_PLAN).assertIsNotEnabled()
            assertControlsHaveWords()

            ui.choose(HelpersTags.permission(Permission.MARK))
            awaitOn(Permission.MARK)
            assertEquals(bo(SUPPORT + Permission.MARK), server.overview)

            server.failing = true
            ui.choose(HelpersTags.permission(Permission.MOVE_TASKS))
            awaitNoContact()
            switch(Permission.MOVE_TASKS).assertIsOff()
            switch(Permission.MARK).assertIsOn()
        }
    }

    @Test
    fun `AC-11 a connected helper's request changes nothing until it is answered`() {
        server.overview = bo(asks = CO_PLANNER)
        page(HelpersTags.ASKED_MORE) {
            assertEquals(setOf(Permission.EDIT_ALL, Permission.MOVE_TASKS), permissionsIn(HelpersTags.ASKED_MORE))
            switch(Permission.MOVE_TASKS).assertIsOff()
            assertEquals(words(Res.string.helpers_decline_later), ui.says(HelpersTags.DECLINE).trim())

            ui.choose(HelpersTags.DECLINE)
            awaitGone(HelpersTags.ASKED_MORE)
            assertEquals(bo(), server.overview)

            comeBackTo(bo(asks = CO_PLANNER))
            await(HelpersTags.APPROVE)
            ui.choose(HelpersTags.APPROVE)
            awaitOn(Permission.MOVE_TASKS)
            assertEquals(bo(CO_PLANNER), server.overview)
        }
    }

    @Test
    fun `AC-15 a pause and setup rights are said in a line`() {
        val helper = bo().helper
        server.overview = NOBODY.copy(helper = helper?.copy(pausedUntil = LocalDate(2026, 12, 21)))
        page(HelpersTags.STATE) {
            assertTrue("21/12" in ui.says(HelpersTags.STATE))

            comeBackTo(NOBODY.copy(helper = helper?.copy(setupUntil = Instant.parse("2026-12-15T13:05:00Z"))))

            awaitThat("the setup rights") { ui.isShown(HelpersTags.STATE) && "15/12" in ui.says(HelpersTags.STATE) }
            assertTrue(Regex("""\b14[.:]05\b""") in ui.says(HelpersTags.STATE))
        }
    }

    @Test
    fun `AC-14 setup rights are given in clear words until a time and end with Setup done`() {
        server.overview = bo()
        page(HelpersTags.SETUP_GIVE) {
            val about = words(Res.string.helpers_setup_about, "Bo")
            listOf("Bo", "24 timer", "opgaver").forEach { assertTrue(it in about, about) }
            assertTrue(about in ui.pageSays())
            assertFalse(ui.isShown(HelpersTags.SETUP_DONE))

            server.failing = true
            ui.choose(HelpersTags.SETUP_GIVE)
            awaitNoContact()
            assertFalse(ui.isShown(HelpersTags.STATE), "nothing is given")
            server.failing = false
            ui.choose(HelpersTags.SETUP_GIVE)
            await(HelpersTags.SETUP_DONE)

            val until = ui.says(HelpersTags.STATE)
            assertTrue("16/12" in until && Regex("""\b14[.:]05\b""") in until, until)
            assertFalse(ui.isShown(HelpersTags.SETUP_GIVE))
            assertEquals("Opsætning færdig", ui.says(HelpersTags.SETUP_DONE).trim())
            assertControlsHaveWords()

            ui.choose(HelpersTags.SETUP_DONE)
            await(HelpersTags.SETUP_GIVE)
            assertFalse(ui.isShown(HelpersTags.STATE))
            assertEquals(bo(), server.overview)
        }
    }

    @Test
    fun `AC-15 the user pauses until a day to come and resumes early`() {
        server.overview = bo()
        page(HelpersTags.PAUSE) {
            val about = words(Res.string.helpers_pause_about, "Bo")
            assertTrue("Bo" in about && about in ui.pageSays(), about)
            assertFalse(ui.isShown(HelpersTags.RESUME))

            ui.choose(HelpersTags.PAUSE)
            december(14).assertIsNotEnabled()
            december(15).assertIsEnabled()
            december(18).performClick()
            ui.onNodeWithText(words(Res.string.task_form_pick_ok)).performClick()
            await(HelpersTags.RESUME)

            assertEquals(LocalDate(2026, 12, 18), server.overview.helper?.pausedUntil)
            assertTrue("18/12" in ui.says(HelpersTags.STATE))
            assertControlsHaveWords()

            ui.choose(HelpersTags.RESUME)
            await(HelpersTags.PAUSE)
            assertFalse(ui.isShown(HelpersTags.STATE))
            assertEquals(bo(), server.overview)
        }
    }

    @Test
    fun `AC-16 removing the helper is confirmed once and leaves the page as without one`() {
        server.overview = bo()
        page(HelpersTags.REMOVE) {
            val about = words(Res.string.helpers_remove_about, "Bo")
            listOf("Bo", "med det samme", "opgaver").forEach { assertTrue(it in about, about) }
            ui.choose(HelpersTags.REMOVE)
            assertTrue(about in ui.says(HelpersTags.REMOVE_DIALOG))
            assertControlsHaveWords()
            ui.choose(HelpersTags.REMOVE_CANCEL)
            awaitGone(HelpersTags.REMOVE_DIALOG)
            assertEquals(bo(), server.overview)

            server.failing = true
            ui.choose(HelpersTags.REMOVE)
            ui.choose(HelpersTags.REMOVE_CONFIRM)
            awaitNoContact()
            awaitGone(HelpersTags.REMOVE_DIALOG)
            assertTrue("Bo" in ui.says(HelpersTags.HELPER), "still the helper")

            server.failing = false
            ui.choose(HelpersTags.REMOVE)
            ui.choose(HelpersTags.REMOVE_CONFIRM)
            await(HelpersTags.INVITE)
            assertEquals(NOBODY, server.overview)
            assertFalse(ui.isShown(HelpersTags.REMOVE_DIALOG))
            assertFalse(Regex("""\bBo\b""") in ui.pageSays())
        }
    }

    @Test
    fun `AC-16 a waiting helper can be turned away and is given nothing meanwhile`() {
        server.overview = bo(waiting = true, asks = CO_PLANNER)
        page(HelpersTags.REMOVE) {
            // The server gives neither before the user has answered.
            listOf(HelpersTags.SETUP_GIVE, HelpersTags.PAUSE).forEach { assertFalse(ui.isShown(it), it) }

            ui.choose(HelpersTags.REMOVE)
            assertTrue("Bo" in ui.says(HelpersTags.REMOVE_DIALOG))
            ui.choose(HelpersTags.REMOVE_CONFIRM)

            await(HelpersTags.INVITE)
            assertEquals(NOBODY, server.overview)
        }
    }

    @Test
    fun `AC-16 an ended connection is told until the user says OK and then never again`() {
        val ida = EndedConnectionDto(32, "Ida")
        listOf(NOBODY to HelpersTags.INVITE, bo() to HelpersTags.HELPER).forEach { (now, page) ->
            server.overview = now.copy(ended = listOf(EndedConnectionDto(31, "Eva"), ida))
            page(page) {
                assertTrue("Din forbindelse med Eva er afsluttet." in ui.says(HelpersTags.ended(31)))
                assertControlsHaveWords()

                server.failing = true
                ui.choose(HelpersTags.endedOk(31))
                awaitNoContact()
                assertTrue(ui.isShown(HelpersTags.ended(31)))

                server.failing = false
                ui.choose(HelpersTags.endedOk(31))
                awaitGone(HelpersTags.ended(31))
                assertTrue(ui.isShown(HelpersTags.ended(32)) && ui.isShown(page))
                assertEquals(now.copy(ended = listOf(ida)), server.overview)
            }
        }
    }

    private companion object {
        /** In sp; body text is 16. */
        const val LARGE = 28f
    }
}
