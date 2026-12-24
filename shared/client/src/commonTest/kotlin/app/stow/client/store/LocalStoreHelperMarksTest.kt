package app.stow.client.store

import app.stow.api.Action
import app.stow.api.ActorDto
import app.stow.client.store.StoreFixtures.FIRST_PULL
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.feed
import app.stow.client.store.StoreFixtures.move
import app.stow.client.store.StoreFixtures.settings
import app.stow.client.store.StoreFixtures.task
import app.stow.client.sync.LocalApply
import app.stow.domain.Now
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Slice 005 T-19, second part (AC-41): the phone's copy keeps who added a task and who made a move
 * (`TaskDto.addedBy`, `MoveDto.movedBy`), also offline.
 * There is no upgrade of an older store: the trial app starts from a new one (`SubtaskSchemaTest`).
 *
 * Reading: who added a task is not something an edit changes. The server ignores the name in what a phone sends, so
 * an unsent edit does not change it on the phone either, such as one that was made before the phone knew the name.
 */
class LocalStoreHelperMarksTest {
    private val shopping = task("task-shopping", title = "Indkøb").copy(addedBy = "Bo")
    private val byBo = move(1, "task-shopping", actor = ActorDto.HELPER).copy(movedBy = "Bo")
    private val plan =
        feed(cursor = 10, tasks = listOf(shopping, task("task-own")), moves = listOf(byBo), settings = settings())

    @Test
    fun `AC-41 the names of the helper are still there when the app starts again`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            SqlDelightStore(driver).applyFeed(plan, FeedKind.SNAPSHOT, FIRST_PULL)
            driver.close()

            assertCopyEquals(plan, harness.openStore().serverCopy())
        }

    @Test
    fun `AC-41 an unsent edit changes the task but not who added it`() {
        val copy = ServerCopy(plan.tasks, plan.occurrences, plan.moves, plan.settings)
        val edits =
            listOf(
                Action.EditTask("a1", shopping.copy(title = "Storindkøb", addedBy = null)),
                Action.EditTask("a2", task("task-own", title = "Vask")),
            )

        val shown = LocalApply.shownPlan(copy, edits, Now(MONDAY, LocalTime(15, 0)))

        val expected = mapOf("Storindkøb" to "Bo", "Vask" to null)
        assertEquals(expected, shown.tasks.associate { it.title to it.addedBy })
    }
}
