package app.stow.ui.settings

import app.stow.api.Action
import app.stow.api.BusyBlockDto
import app.stow.api.PlanSettingsDto
import app.stow.client.store.ServerCopy
import app.stow.client.sync.LocalApply
import app.stow.client.sync.ShownPlan
import app.stow.ui.next.NextFixtures
import app.stow.ui.next.NextFixtures.at
import app.stow.ui.settings.PlanSettingsFixtures.CHOIR
import app.stow.ui.settings.PlanSettingsFixtures.SCHOOL
import app.stow.ui.settings.PlanSettingsFixtures.SETTINGS
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * T-28 busy time edited while a pull changes the busy list (spec 003 AC-41 "busy time (add, change, remove)").
 * Busy blocks have no id, so a place in the list alone can point at another block after a pull; the editor and
 * Remove must follow the block the user opened or saw, not its place:
 * - Saving puts the edited block where the opened block now is; when it is gone, the edited block is added at
 *   the end. Other blocks never change.
 * - Remove takes away the block the user opened (or, without an open draft, the block the settings showed at
 *   that place when Remove was pressed); when it is gone, nothing is sent.
 *
 * API used (plan 003 `settings`, unchanged): `editBusy(index)`, `changeDraft(block)`, `saveBusy()`,
 * `removeBusy(index)`, `refresh()`. The draft remembers the block it was opened on
 * (`BusyDraft(index, block, original: BusyBlockDto? = null)`), but these tests only look at what is sent.
 *
 * The plan is the real [LocalApply] over a server copy with the sent actions on top, as `SyncEngine.plan`
 * shows it; [pull] swaps the server copy, as a pull does. School is the first busy block, the choir the second.
 */
class BusyDraftPullTest {
    private var copy = NextFixtures.copyOf().copy(settings = SETTINGS)
    private val sentActions = mutableListOf<Action>()
    private val plan = MutableStateFlow<ShownPlan?>(shown())

    private val gym =
        BusyBlockDto(
            days = listOf(DayOfWeek.SATURDAY),
            start = LocalTime(10, 0),
            end = LocalTime(11, 0),
            energy = 2,
            restAfterMinutes = 30,
            pauses = emptyList(),
            title = "Fitness",
        )

    private val laterSchool = SCHOOL.copy(end = LocalTime(16, 0))

    private fun shown(): ShownPlan = LocalApply.shownPlan(copy, sentActions, at(12))

    private fun flow(): PlanSettingsFlow =
        PlanSettingsFlow(plan) { action ->
            sentActions += action
            plan.value = shown()
            action
        }

    /** A pull brings busy time changed on the server (another phone); the sent actions stay on top. */
    private fun pull(busy: List<BusyBlockDto>) {
        copy = ServerCopy(copy.tasks, copy.occurrences, copy.moves, SETTINGS.copy(busy = busy), copy.viewSettings)
        plan.value = shown()
    }

    private fun sent(): List<PlanSettingsDto> = sentActions.map { (it as Action.UpdatePlanSettings).settings }

    // Saving

    @Test
    fun `AC-41 saving school after a pull swapped school and choir changes school and leaves the choir`() =
        runBlocking<Unit> {
            val flow = flow()
            flow.editBusy(0)
            flow.changeDraft(laterSchool)

            pull(listOf(CHOIR, SCHOOL))
            flow.refresh()
            flow.saveBusy()

            assertEquals(listOf(SETTINGS.copy(busy = listOf(CHOIR, laterSchool))), sent())
        }

    @Test
    fun `AC-41 saving school after a pull swapped the blocks without a refresh still changes school only`() =
        runBlocking<Unit> {
            val flow = flow()
            flow.editBusy(0)
            flow.changeDraft(laterSchool)

            pull(listOf(CHOIR, SCHOOL))
            flow.saveBusy()

            assertEquals(listOf(SETTINGS.copy(busy = listOf(CHOIR, laterSchool))), sent())
        }

    @Test
    fun `AC-41 saving school after a pull put new busy time first changes school and keeps the new busy time`() =
        runBlocking<Unit> {
            val flow = flow()
            flow.editBusy(0)
            flow.changeDraft(laterSchool)

            pull(listOf(gym, SCHOOL, CHOIR))
            flow.refresh()
            flow.saveBusy()

            assertEquals(listOf(SETTINGS.copy(busy = listOf(gym, laterSchool, CHOIR))), sent())
        }

    @Test
    fun `AC-41 saving school after a pull removed school adds it at the end and leaves the choir`() =
        runBlocking<Unit> {
            val flow = flow()
            flow.editBusy(0)
            flow.changeDraft(laterSchool)

            pull(listOf(CHOIR))
            flow.refresh()
            flow.saveBusy()

            assertEquals(listOf(SETTINGS.copy(busy = listOf(CHOIR, laterSchool))), sent())
        }

    @Test
    fun `AC-41 saving the choir after a pull removed school changes the choir in its new place`() =
        runBlocking<Unit> {
            val flow = flow()
            val namedChoir = CHOIR.copy(title = "Kor")
            flow.editBusy(1)
            flow.changeDraft(namedChoir)

            pull(listOf(CHOIR))
            flow.refresh()
            flow.saveBusy()

            assertEquals(listOf(SETTINGS.copy(busy = listOf(namedChoir))), sent())
        }

    // Removing

    @Test
    fun `AC-41 removing open school after a pull swapped the blocks removes school and keeps the choir`() =
        runBlocking<Unit> {
            val flow = flow()
            flow.editBusy(0)

            pull(listOf(CHOIR, SCHOOL))
            flow.refresh()
            flow.removeBusy(0)

            assertEquals(listOf(SETTINGS.copy(busy = listOf(CHOIR))), sent())
        }

    @Test
    fun `AC-41 removing open school after a pull removed school sends nothing`() =
        runBlocking<Unit> {
            val flow = flow()
            flow.editBusy(0)

            pull(listOf(CHOIR))
            flow.refresh()
            flow.removeBusy(0)

            assertEquals(emptyList(), sentActions)
        }

    @Test
    fun `AC-41 removing the school shown first after an unseen pull swapped the blocks removes school only`() =
        runBlocking<Unit> {
            val flow = flow()

            pull(listOf(CHOIR, SCHOOL))
            flow.removeBusy(0)

            assertEquals(listOf(SETTINGS.copy(busy = listOf(CHOIR))), sent())
        }

    @Test
    fun `AC-41 removing the school shown first after an unseen pull removed school sends nothing`() =
        runBlocking<Unit> {
            val flow = flow()

            pull(listOf(CHOIR))
            flow.removeBusy(0)

            assertEquals(emptyList(), sentActions)
        }

    @Test
    fun `AC-41 removing the first busy time after a shown pull swapped the blocks removes the choir now shown`() =
        runBlocking<Unit> {
            val flow = flow()

            pull(listOf(CHOIR, SCHOOL))
            flow.refresh()
            flow.removeBusy(0)

            assertEquals(listOf(SETTINGS.copy(busy = listOf(SCHOOL))), sent())
        }
}
