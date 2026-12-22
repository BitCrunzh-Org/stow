package app.stow.client.sync

import app.stow.api.ChangeFeed
import app.stow.api.CheckInDto
import app.stow.api.ReminderSettingsDto
import app.stow.api.SignalDto
import app.stow.api.SignalKindDto
import app.stow.api.StowJson
import app.stow.client.net.respondJson
import app.stow.client.store.FeedKind
import app.stow.client.store.LocalStore
import app.stow.client.store.StoreFixtures.FIRST_PULL
import app.stow.client.store.StoreFixtures.MONDAY
import app.stow.client.store.StoreFixtures.TUESDAY
import app.stow.client.store.StoreFixtures.feed
import app.stow.client.store.StoreFixtures.mondaySnapshot
import app.stow.client.store.openStore
import app.stow.client.store.storeTest
import app.stow.domain.CheckInAnswer
import app.stow.domain.CheckInKind
import app.stow.domain.FollowUpLevel
import app.stow.domain.Now
import app.stow.domain.ReminderSettings
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.TestScope
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Slice 004 T-4 (spec 004 AC-3, AC-20, AC-18): pulling the change feed brings
 * the reminder settings, the check-in answers and the keeps-sliding signals
 * into the phone's store, so settings made on one phone follow the user to a
 * new one and a question answered or dismissed on one phone is never asked on
 * another. A feed from a server without these fields still reads.
 *
 * API used: `SyncEngine.pull()` (slice 003 T-9), `ServerCopy.reminderSettings`,
 * `ServerCopy.checkIns`, `ServerCopy.signals`, `ShownPlan.reminders` and
 * `ShownPlan.wasAsked(kind, taskId, date)` (this task).
 *
 * Scenario: Monday 14 December 2026, 10:00 in Copenhagen; the user set up
 * Daily follow-up on her old phone and dismissed the appointment question for
 * the dentist there; the planner says laundry keeps sliding.
 */
class SyncEngineReminderDataPullTest {
    private val dailyAtNine = ReminderSettingsDto(bundleTime = LocalTime(9, 0), followUp = FollowUpLevel.DAILY)
    private val dentistDismissed = CheckInDto(CheckInKind.APPOINTMENT, "task-dentist", TUESDAY, answer = null)
    private val laundrySliding = SignalDto(SignalKindDto.KEEPS_SLIDING, "task-laundry", MONDAY)

    private val fullPlan =
        mondaySnapshot.copy(
            reminderSettings = dailyAtNine,
            checkIns = listOf(dentistDismissed),
            signals = listOf(laundrySliding),
        )

    private fun TestScope.phone(store: LocalStore): Phone {
        val server = FakeActionsServer(testScheduler)
        return Phone(store, server, testScheduler)
    }

    private suspend fun Phone.shown(): ShownPlan =
        LocalApply.shownPlan(
            store.serverCopy(),
            store.pendingActions().map { it.action },
            Now(MONDAY, LocalTime(10, 0)),
        )

    @Test
    fun `AC-3 a new phone gets the reminder settings with the full plan`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.server.thenPull(answerFeed(fullPlan))

            phone.engine.pull()

            assertEquals(dailyAtNine, phone.store.serverCopy().reminderSettings)
            assertEquals(FollowUpLevel.DAILY, phone.shown().reminders.followUp)
        }

    @Test
    fun `AC-20 a question dismissed on another phone is not asked on a new phone`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.server.thenPull(answerFeed(fullPlan))

            phone.engine.pull()

            assertTrue(phone.shown().wasAsked(CheckInKind.APPOINTMENT, "task-dentist", TUESDAY))
        }

    @Test
    fun `AC-20 an answer given on another phone arrives with the next changes`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)
            val phone = phone(store)
            val keep = CheckInDto(CheckInKind.KEEPS_SLIDING, "task-laundry", MONDAY, CheckInAnswer.KEEP)
            phone.server.thenPull(answerFeed(feed(cursor = 11, checkIns = listOf(keep))))

            phone.engine.pull()

            assertTrue(phone.shown().wasAsked(CheckInKind.KEEPS_SLIDING, "task-laundry", MONDAY))
        }

    @Test
    fun `AC-18 the keeps-sliding signals arrive with the pull`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            phone.server.thenPull(answerFeed(fullPlan))

            phone.engine.pull()

            assertEquals(listOf(laundrySliding), phone.shown().signals)
        }

    @Test
    fun `AC-3 a feed without reminder settings check-ins or signals still reads and the defaults are used`() =
        storeTest { harness ->
            val phone = phone(harness.openStore())
            val old = StowJson.encodeToString(ChangeFeed.serializer(), mondaySnapshot)
            val withoutNewFields = old.replace(Regex(""","(reminderSettings|checkIns|signals)":(null|\[\])"""), "")
            val oldServer: PullReply = { respondJson(HttpStatusCode.OK, withoutNewFields) }
            phone.server.thenPull(oldServer)

            phone.engine.pull()

            val copy = phone.store.serverCopy()
            assertNull(copy.reminderSettings)
            assertEquals(emptyList(), copy.checkIns)
            assertEquals(emptyList(), copy.signals)
            assertEquals(10, phone.store.syncState().cursor)
            assertEquals(ReminderSettings(), phone.shown().reminders)
        }
}
