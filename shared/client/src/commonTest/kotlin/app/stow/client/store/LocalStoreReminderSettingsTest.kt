package app.stow.client.store

import app.stow.api.Action
import app.stow.api.EntityKind
import app.stow.api.ReminderSettingsDto
import app.stow.api.Tombstone
import app.stow.api.ViewSettingsDto
import app.stow.client.store.StoreFixtures.FIRST_PULL
import app.stow.client.store.StoreFixtures.SECOND_PULL
import app.stow.client.store.StoreFixtures.feed
import app.stow.client.store.StoreFixtures.mondaySnapshot
import app.stow.client.store.StoreFixtures.settings
import app.stow.client.store.StoreFixtures.task
import app.stow.domain.FollowUpLevel
import app.stow.domain.ReminderSound
import kotlinx.datetime.LocalTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * Slice 004 T-4 (spec 004 AC-3; plan 004 "The change feed carries reminder
 * settings ... like view settings"): the phone keeps the reminder settings
 * and follow-up level the change feed sends in its server copy, by the same
 * rules as the view settings (slice 003 T-36), so they follow the user to a
 * new phone.
 *
 * Required API (beyond slice 003's store):
 * - `ServerCopy.reminderSettings: ReminderSettingsDto? = null`, after
 *   `viewSettings`: null until a feed has carried reminder settings.
 * - `applyFeed`: a snapshot replaces the stored reminder settings with the
 *   feed's (none when the feed has none); changes keep them when the feed has
 *   none and replace them when it has some. No tombstone deletes them.
 * - `ActionKind.UPDATE_REMINDER_SETTINGS`, the kind of `Action.UpdateReminderSettings`.
 *
 * Slice 004 T-4a (spec 004 AC-3, AC-4a): the switch "remind me of tasks
 * without a time" (`ReminderSettingsDto.openTaskReminders`) is kept with the
 * other reminder settings. Reminder settings an older app stored (before the
 * switch existed) read with it off. That test writes such a row straight
 * into the T-4 `reminder_settings` table (`id`, `json`).
 *
 * Store tests run on the JVM target only (see `storeTest`).
 */
class LocalStoreReminderSettingsTest {
    private val evening =
        ReminderSettingsDto(
            bundleTime = LocalTime(18, 30),
            gentleRepeats = 3,
            showTitles = false,
            sound = ReminderSound.VIBRATE,
            anchoredThroughFocus = true,
            followUp = FollowUpLevel.DAILY,
            openTaskReminders = true,
        )

    private val quiet = ReminderSettingsDto(sound = ReminderSound.SILENT, followUp = FollowUpLevel.NONE)

    @Test
    fun `AC-3 a new store has no reminder settings`() =
        storeTest { harness ->
            assertNull(harness.openStore().serverCopy().reminderSettings)
        }

    @Test
    fun `AC-3 a snapshot stores every reminder setting it carries`() =
        storeTest { harness ->
            val store = harness.openStore()

            store.applyFeed(mondaySnapshot.copy(reminderSettings = evening), FeedKind.SNAPSHOT, FIRST_PULL)

            assertEquals(evening, store.serverCopy().reminderSettings)
        }

    @Test
    fun `AC-3 the default reminder settings are stored as sent`() =
        storeTest { harness ->
            val store = harness.openStore()
            val defaults = mondaySnapshot.copy(reminderSettings = ReminderSettingsDto())

            store.applyFeed(defaults, FeedKind.SNAPSHOT, FIRST_PULL)

            assertEquals(ReminderSettingsDto(), store.serverCopy().reminderSettings)
        }

    @Test
    fun `AC-3 a snapshot replaces the stored reminder settings`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot.copy(reminderSettings = evening), FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(mondaySnapshot.copy(cursor = 20, reminderSettings = quiet), FeedKind.SNAPSHOT, SECOND_PULL)

            assertEquals(quiet, store.serverCopy().reminderSettings)
        }

    @Test
    fun `AC-3 a snapshot without reminder settings leaves the copy without reminder settings`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot.copy(reminderSettings = evening), FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(feed(cursor = 20, tasks = listOf(task("task-laundry"))), FeedKind.SNAPSHOT, SECOND_PULL)

            assertNull(store.serverCopy().reminderSettings)
        }

    @Test
    fun `AC-3 changes without reminder settings keep the stored reminder settings`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot.copy(reminderSettings = evening), FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(
                feed(cursor = 12, tasks = listOf(task("task-shopping")), settings = settings(energyPerDay = 4)),
                FeedKind.CHANGES,
                SECOND_PULL,
            )

            assertEquals(evening, store.serverCopy().reminderSettings)
        }

    @Test
    fun `AC-3 changes with reminder settings replace them and keep the plan and view settings`() =
        storeTest { harness ->
            val store = harness.openStore()
            val first = mondaySnapshot.copy(reminderSettings = evening, viewSettings = ViewSettingsDto())
            store.applyFeed(first, FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(feed(cursor = 12, reminderSettings = quiet), FeedKind.CHANGES, SECOND_PULL)

            val copy = store.serverCopy()
            assertEquals(quiet, copy.reminderSettings)
            assertEquals(mondaySnapshot.settings, copy.settings)
            assertEquals(ViewSettingsDto(), copy.viewSettings)
        }

    @Test
    fun `AC-3 view settings arriving alone keep the stored reminder settings`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot.copy(reminderSettings = evening), FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(
                feed(cursor = 12, viewSettings = ViewSettingsDto(calendarOn = false)),
                FeedKind.CHANGES,
                SECOND_PULL,
            )

            assertEquals(evening, store.serverCopy().reminderSettings)
        }

    @Test
    fun `AC-3 the first reminder settings can arrive with changes`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot, FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(feed(cursor = 12, reminderSettings = evening), FeedKind.CHANGES, SECOND_PULL)

            assertEquals(evening, store.serverCopy().reminderSettings)
        }

    @Test
    fun `AC-3 a settings tombstone deletes the plan settings and keeps the reminder settings`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot.copy(reminderSettings = evening), FeedKind.SNAPSHOT, FIRST_PULL)

            store.applyFeed(
                feed(cursor = 12, tombstones = listOf(Tombstone(EntityKind.SETTINGS, "settings"))),
                FeedKind.CHANGES,
                SECOND_PULL,
            )

            assertNull(store.serverCopy().settings)
            assertEquals(evening, store.serverCopy().reminderSettings)
        }

    @Test
    fun `AC-3 the stored reminder settings are still there when the app starts again`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            SqlDelightStore(driver).applyFeed(
                mondaySnapshot.copy(reminderSettings = evening),
                FeedKind.SNAPSHOT,
                FIRST_PULL,
            )
            driver.close()

            assertEquals(evening, harness.openStore().serverCopy().reminderSettings)
        }

    @Test
    fun `AC-3 sign-out deletes the stored reminder settings`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot.copy(reminderSettings = evening), FeedKind.SNAPSHOT, FIRST_PULL)

            store.wipe()

            assertNull(store.serverCopy().reminderSettings)
        }

    @Test
    fun `AC-3 a reminder settings change that fails half-way leaves the earlier settings`() =
        storeTest { harness ->
            val driver = FailingDriver(harness.openDriver())
            val store = SqlDelightStore(driver)
            store.applyFeed(mondaySnapshot.copy(reminderSettings = evening), FeedKind.SNAPSHOT, FIRST_PULL)
            val changes = feed(cursor = 12, tasks = listOf(task("task-gym")), reminderSettings = quiet)

            driver.failFromWrite = 2
            assertFailsWith<InjectedFailure> { store.applyFeed(changes, FeedKind.CHANGES, SECOND_PULL) }
            driver.failFromWrite = null

            assertEquals(evening, store.serverCopy().reminderSettings)
            assertEquals(10, store.syncState().cursor)
        }

    @Test
    fun `AC-4a reminders for tasks without a time turned on are stored`() =
        storeTest { harness ->
            val store = harness.openStore()
            val on = ReminderSettingsDto(openTaskReminders = true)

            store.applyFeed(mondaySnapshot.copy(reminderSettings = on), FeedKind.SNAPSHOT, FIRST_PULL)

            assertEquals(true, store.serverCopy().reminderSettings?.openTaskReminders)
        }

    @Test
    fun `AC-4a changes turning reminders for tasks without a time off replace the stored switch`() =
        storeTest { harness ->
            val store = harness.openStore()
            store.applyFeed(mondaySnapshot.copy(reminderSettings = evening), FeedKind.SNAPSHOT, FIRST_PULL)

            val off = evening.copy(openTaskReminders = false)
            store.applyFeed(feed(cursor = 12, reminderSettings = off), FeedKind.CHANGES, SECOND_PULL)

            assertEquals(off, store.serverCopy().reminderSettings)
        }

    @Test
    fun `AC-4a reminders for tasks without a time are still on when the app starts again`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            val on = ReminderSettingsDto(openTaskReminders = true)
            SqlDelightStore(driver).applyFeed(mondaySnapshot.copy(reminderSettings = on), FeedKind.SNAPSHOT, FIRST_PULL)
            driver.close()

            assertEquals(on, harness.openStore().serverCopy().reminderSettings)
        }

    @Test
    fun `AC-4a reminder settings stored before the switch existed read with it off`() =
        storeTest { harness ->
            val driver = harness.openDriver()
            val older = """{"bundleTime":"18:30","gentleRepeats":3,"followUp":"DAILY"}"""
            driver.execute(null, "INSERT OR REPLACE INTO reminder_settings (id, json) VALUES (1, ?)", 1) {
                bindString(0, older)
            }
            driver.close()

            val read = harness.openStore().serverCopy().reminderSettings

            val expected = ReminderSettingsDto(LocalTime(18, 30), gentleRepeats = 3, followUp = FollowUpLevel.DAILY)
            assertEquals(expected, read)
        }

    @Test
    fun `AC-4a a queued UpdateReminderSettings keeps reminders for tasks without a time`() =
        storeTest { harness ->
            val store = harness.openStore()
            val change = Action.UpdateReminderSettings("action-open", ReminderSettingsDto(openTaskReminders = true))

            store.addPending(change, notBefore = FIRST_PULL)

            assertEquals(listOf<Action>(change), store.pendingActions().map { it.action })
        }

    @Test
    fun `AC-3 a stored UpdateReminderSettings comes back from the queue as sent`() =
        storeTest { harness ->
            val store = harness.openStore()
            val change = Action.UpdateReminderSettings("action-reminders", evening)

            store.addPending(change, notBefore = FIRST_PULL)

            assertEquals(listOf<Action>(change), store.pendingActions().map { it.action })
        }

    @Test
    fun `AC-3 UpdateReminderSettings has its own action kind`() {
        val kind = Action.UpdateReminderSettings("a", ReminderSettingsDto()).kind

        assertEquals(ActionKind.UPDATE_REMINDER_SETTINGS, kind)
    }
}
