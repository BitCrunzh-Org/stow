package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.AppViewDto
import app.stow.api.ReminderSettingsDto
import app.stow.api.ViewSettingsDto
import app.stow.domain.FollowUpLevel
import app.stow.domain.ReminderSound
import app.stow.server.testing.ActionTestSupport.actionJson
import app.stow.server.testing.ActionTestSupport.add
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.batchJson
import app.stow.server.testing.ActionTestSupport.postActions
import app.stow.server.testing.ActionTestSupport.postActionsBody
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ActionTestSupport.with
import app.stow.server.testing.ChangeFeedTestSupport.changesSince
import app.stow.server.testing.ChangeFeedTestSupport.isEmpty
import app.stow.server.testing.ChangeFeedTestSupport.snapshot
import app.stow.server.testing.PlanServerTest
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.planTask
import app.stow.server.testing.SessionTestSupport.json
import app.stow.server.testing.SessionTestSupport.signIn
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.comparables.shouldBeGreaterThan
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.ktor.http.HttpStatusCode
import kotlinx.datetime.LocalTime
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test

/**
 * Slice 004 T-2 (spec 004 AC-3; plan 004 "Server": "settings table like
 * `view_settings`", "Actions validated in `ActionBatch`"): reminder settings
 * and the follow-up level are stored per account on the server, changed by
 * `UpdateReminderSettings` and sent in the change feed, so they follow the
 * user to a new phone. A new account starts with the defaults. Mirrors slice
 * 003 T-36 (`ViewSettingsActionTest`).
 *
 * Stored reminder settings are read only through `GET /api/changes`, so the
 * store behind them is the implementer's choice (table `reminder_settings`,
 * one row per account, created by migration V7; see
 * `ReminderSettingsMigrationTest`).
 *
 * Contract assumed here (for the implementer):
 * - `ChangeFeed.reminderSettings`: in the full plan (no cursor) always the
 *   account's current reminder settings, `ReminderSettingsDto()` (the
 *   defaults) for an account that never sent `UpdateReminderSettings`. With a
 *   cursor: the current reminder settings when they changed after it, else
 *   null.
 * - `UpdateReminderSettings` replaces the account's reminder settings with
 *   exactly what was sent and is `Applied`; it does not need plan settings to
 *   exist and does not re-plan. It is recorded for idempotency like every
 *   action and moves the account's cursor.
 * - An `UpdateReminderSettings` that cannot be decoded (unknown sound or
 *   follow-up level, a bundle time that is not a time, no settings) or whose
 *   settings the domain refuses (gentle repeats outside 0 to 3) makes the
 *   whole request `400 {"result":"invalid_actions"}`, as any malformed action.
 * - Reminder settings and view settings are separate: changing one never
 *   sends or changes the other.
 *
 * Slice 004 T-4a (spec 004 AC-3, AC-4a; OQ-4 answered: one setting for all
 * tasks without a time): `ReminderSettingsDto.openTaskReminders` is stored,
 * changed and fed the same way; off for a new account and for an
 * `UpdateReminderSettings` that does not send it (an older app).
 */
class ReminderSettingsActionTest : PlanServerTest() {
    private val quiet =
        ReminderSettingsDto(
            bundleTime = LocalTime(8, 30),
            gentleRepeats = 0,
            showTitles = false,
            sound = ReminderSound.SILENT,
            anchoredThroughFocus = true,
            followUp = FollowUpLevel.NONE,
            openTaskReminders = true,
        )

    private val daily =
        ReminderSettingsDto(
            bundleTime = LocalTime(19, 0),
            gentleRepeats = 3,
            sound = ReminderSound.VIBRATE,
            followUp = FollowUpLevel.DAILY,
        )

    // ---- A new account starts with the defaults ----

    @Test
    fun `AC-3 a new account gets the default reminder settings in its full plan`() =
        withServer {
            val token = signIn("alice@example.test", clock)

            snapshot(token).feed.reminderSettings shouldBe ReminderSettingsDto()
        }

    @Test
    fun `AC-3 a new account has the Light follow-up level and a bundle at 10 00`() =
        withServer {
            val token = signIn("alice@example.test", clock)

            val settings = snapshot(token).feed.reminderSettings
            settings?.followUp shouldBe FollowUpLevel.LIGHT
            settings?.bundleTime shouldBe LocalTime(10, 0)
            settings?.gentleRepeats shouldBe 1
        }

    @Test
    fun `AC-3 an account with plan settings and tasks but no reminder change gets the defaults`() =
        withServer {
            val alice = signedIn(plan, planTask("a"))

            snapshot(alice.token).feed.reminderSettings shouldBe ReminderSettingsDto()
        }

    // ---- UpdateReminderSettings ----

    @Test
    fun `AC-3 UpdateReminderSettings is applied and the full plan carries exactly what was sent`() =
        withServer {
            val alice = signedIn(plan)

            postActions(alice.token, Action.UpdateReminderSettings("r1", quiet)).results() shouldContainExactly
                listOf(applied("r1"))

            snapshot(alice.token).feed.reminderSettings shouldBe quiet
        }

    @Test
    fun `AC-3 each follow-up level can be stored`() =
        withServer {
            val alice = signedIn(plan)

            FollowUpLevel.entries.forEachIndexed { index, level ->
                val settings = ReminderSettingsDto(followUp = level)
                postActions(alice.token, Action.UpdateReminderSettings("f$index", settings))
                    .results() shouldContainExactly listOf(applied("f$index"))

                withClue(level) { snapshot(alice.token).feed.reminderSettings shouldBe settings }
            }
        }

    @Test
    fun `AC-3 each sound can be stored`() =
        withServer {
            val alice = signedIn(plan)

            ReminderSound.entries.forEachIndexed { index, sound ->
                val settings = ReminderSettingsDto(sound = sound)
                postActions(alice.token, Action.UpdateReminderSettings("s$index", settings))
                    .results() shouldContainExactly listOf(applied("s$index"))

                withClue(sound) { snapshot(alice.token).feed.reminderSettings shouldBe settings }
            }
        }

    @Test
    fun `AC-3 gentle repeats from 0 to 3 can be stored`() =
        withServer {
            val alice = signedIn(plan)

            (0..3).forEach { repeats ->
                val settings = ReminderSettingsDto(gentleRepeats = repeats)
                postActions(alice.token, Action.UpdateReminderSettings("g$repeats", settings))
                    .results() shouldContainExactly listOf(applied("g$repeats"))

                withClue(repeats) { snapshot(alice.token).feed.reminderSettings shouldBe settings }
            }
        }

    @Test
    fun `AC-3 a later UpdateReminderSettings replaces the earlier one`() =
        withServer {
            val alice = signedIn(plan)

            postActions(
                alice.token,
                Action.UpdateReminderSettings("r1", quiet),
                Action.UpdateReminderSettings("r2", daily),
            ).results() shouldContainExactly listOf(applied("r1"), applied("r2"))

            snapshot(alice.token).feed.reminderSettings shouldBe daily
        }

    @Test
    fun `AC-3 setting the defaults again after a change stores the defaults`() =
        withServer {
            val alice = signedIn(plan)
            postActions(alice.token, Action.UpdateReminderSettings("r1", quiet))

            postActions(alice.token, Action.UpdateReminderSettings("r2", ReminderSettingsDto()))
                .results() shouldContainExactly listOf(applied("r2"))

            snapshot(alice.token).feed.reminderSettings shouldBe ReminderSettingsDto()
        }

    @Test
    fun `AC-3 reminder settings can be changed before the account has plan settings`() =
        withServer {
            val token = signIn("alice@example.test", clock)

            postActions(token, Action.UpdateReminderSettings("r1", quiet)).results() shouldContainExactly
                listOf(applied("r1"))

            snapshot(token).feed.reminderSettings shouldBe quiet
        }

    @Test
    fun `AC-3 changing reminder settings leaves the plan settings tasks and occurrences as they were`() =
        withServer {
            val alice = signedIn(plan, planTask("a"))
            val before = snapshot(alice.token).feed

            postActions(alice.token, Action.UpdateReminderSettings("r1", daily)).results() shouldContainExactly
                listOf(applied("r1"))

            val after = snapshot(alice.token).feed
            after.settings shouldBe before.settings
            after.tasks shouldBe before.tasks
            after.occurrences shouldBe before.occurrences
            after.moves shouldBe before.moves
        }

    @Test
    fun `AC-3 changing reminder settings leaves the view settings as they were`() =
        withServer {
            val alice = signedIn(plan)
            val view = ViewSettingsDto(startView = AppViewDto.WEEK, calendarOn = false)
            postActions(alice.token, Action.UpdateViewSettings("v1", view))

            postActions(alice.token, Action.UpdateReminderSettings("r1", quiet)).results() shouldContainExactly
                listOf(applied("r1"))

            snapshot(alice.token).feed.viewSettings shouldBe view
        }

    @Test
    fun `AC-3 changing view settings or plan settings leaves the reminder settings as they were`() =
        withServer {
            val alice = signedIn(plan)
            postActions(alice.token, Action.UpdateReminderSettings("r1", quiet))

            postActions(
                alice.token,
                Action.UpdateViewSettings("v1", ViewSettingsDto(weekHidden = true)),
                Action.UpdatePlanSettings("p1", plan.copy(gracePeriodMinutes = 30)),
            ).results() shouldContainExactly listOf(applied("v1"), applied("p1"))

            snapshot(alice.token).feed.reminderSettings shouldBe quiet
        }

    @Test
    fun `AC-3 UpdateReminderSettings sent again with the same id is not applied again`() =
        withServer {
            val alice = signedIn(plan)
            postActions(alice.token, Action.UpdateReminderSettings("r1", quiet))
            postActions(alice.token, Action.UpdateReminderSettings("r2", daily))

            postActions(alice.token, Action.UpdateReminderSettings("r1", quiet)).results() shouldContainExactly
                listOf(applied("r1"))

            snapshot(alice.token).feed.reminderSettings shouldBe daily
        }

    @Test
    fun `AC-3 reminder settings are kept per account`() =
        withServer {
            val alice = signedIn(plan)
            val bob = signedIn(plan, email = "bob@example.test")

            postActions(alice.token, Action.UpdateReminderSettings("r1", quiet))
            postActions(bob.token, Action.UpdateReminderSettings("r1", daily)).results() shouldContainExactly
                listOf(applied("r1"))

            snapshot(alice.token).feed.reminderSettings shouldBe quiet
            snapshot(bob.token).feed.reminderSettings shouldBe daily
        }

    @Test
    fun `AC-3 reminder settings and the follow-up level follow the user to a new phone`() =
        withServer {
            val firstPhone = signIn("alice@example.test", clock)
            postActions(firstPhone, Action.UpdateReminderSettings("r1", daily))

            val newPhone = signIn("alice@example.test", clock, nickname = null)

            snapshot(newPhone).feed.reminderSettings shouldBe daily
        }

    // ---- Reminders for tasks without a time (T-4a) ----

    @Test
    fun `AC-4a a new account has reminders for tasks without a time off`() =
        withServer {
            val token = signIn("alice@example.test", clock)

            snapshot(token).feed.reminderSettings?.openTaskReminders shouldBe false
        }

    @Test
    fun `AC-4a turning on reminders for tasks without a time is stored and sent in the full plan`() =
        withServer {
            val alice = signedIn(plan)
            val on = ReminderSettingsDto(openTaskReminders = true)

            postActions(alice.token, Action.UpdateReminderSettings("o1", on)).results() shouldContainExactly
                listOf(applied("o1"))

            snapshot(alice.token).feed.reminderSettings shouldBe on
        }

    @Test
    fun `AC-4a turning reminders for tasks without a time off again is stored`() =
        withServer {
            val alice = signedIn(plan)
            postActions(alice.token, Action.UpdateReminderSettings("o1", ReminderSettingsDto(openTaskReminders = true)))

            postActions(alice.token, Action.UpdateReminderSettings("o2", ReminderSettingsDto()))
                .results() shouldContainExactly listOf(applied("o2"))

            snapshot(alice.token).feed.reminderSettings?.openTaskReminders shouldBe false
        }

    @Test
    fun `AC-4a reminders for tasks without a time follow the user to a new phone`() =
        withServer {
            val firstPhone = signIn("alice@example.test", clock)
            postActions(firstPhone, Action.UpdateReminderSettings("o1", ReminderSettingsDto(openTaskReminders = true)))

            val newPhone = signIn("alice@example.test", clock, nickname = null)

            snapshot(newPhone).feed.reminderSettings?.openTaskReminders shouldBe true
        }

    @Test
    fun `AC-4a turning on reminders for tasks without a time comes in the feed after the cursor`() =
        withServer {
            val alice = signedIn(plan, planTask("a"))
            val before = snapshot(alice.token)
            val on = ReminderSettingsDto(openTaskReminders = true)

            postActions(alice.token, Action.UpdateReminderSettings("o1", on))
            val next = changesSince(alice.token, before.cursor)

            next.feed.reminderSettings shouldBe on
            next.feed.cursor shouldBeGreaterThan before.feed.cursor
        }

    @Test
    fun `AC-4a an UpdateReminderSettings without the switch from an older app is applied with it off`() =
        withServer {
            val alice = signedIn(plan)
            postActions(alice.token, Action.UpdateReminderSettings("o1", ReminderSettingsDto(openTaskReminders = true)))
            val valid = actionJson(Action.UpdateReminderSettings("o2", daily))
            val settings = valid.getValue("settings") as JsonObject
            val older = valid.with("settings", JsonObject(settings - "openTaskReminders"))

            val response = postActionsBody(alice.token, batchJson(listOf(older)))

            response.status shouldBe HttpStatusCode.OK
            snapshot(alice.token).feed.reminderSettings shouldBe daily.copy(openTaskReminders = false)
        }

    @Test
    fun `AC-4a a switch for tasks without a time that is not on or off gets 400 invalid_actions`() =
        withServer {
            val alice = signedIn(plan)
            postActions(alice.token, Action.UpdateReminderSettings("r1", quiet))
            val valid = actionJson(Action.UpdateReminderSettings("r2", daily))
            val settings = valid.getValue("settings") as JsonObject
            val bad = valid.with("settings", settings.with("openTaskReminders", JsonPrimitive("maybe")))

            val response = postActionsBody(alice.token, batchJson(listOf(bad)))

            response.status shouldBe HttpStatusCode.BadRequest
            response.json() shouldBe invalidActions
            snapshot(alice.token).feed.reminderSettings shouldBe quiet
        }

    // ---- Refused ----

    @Test
    fun `AC-3 an UpdateReminderSettings that cannot be read gets 400 invalid_actions and changes nothing`() =
        withServer {
            val alice = signedIn(plan)
            postActions(alice.token, Action.UpdateReminderSettings("r1", quiet))
            val valid = actionJson(Action.UpdateReminderSettings("r2", daily))
            val settings = valid.getValue("settings") as JsonObject
            val bad =
                listOf(
                    "unknown sound" to valid.with("settings", settings.with("sound", JsonPrimitive("LOUD"))),
                    "unknown follow-up level" to
                        valid.with("settings", settings.with("followUp", JsonPrimitive("WEEKLY"))),
                    "bundle time that is not a time" to
                        valid.with("settings", settings.with("bundleTime", JsonPrimitive("25:00"))),
                    "gentle repeats that are not a number" to
                        valid.with("settings", settings.with("gentleRepeats", JsonPrimitive("two"))),
                    "a switch that is not on or off" to
                        valid.with("settings", settings.with("showTitles", JsonPrimitive("maybe"))),
                    "no settings" to JsonObject(valid - "settings"),
                    "settings not an object" to valid.with("settings", JsonPrimitive(true)),
                )

            bad.forEach { (name, action) ->
                withClue(name) {
                    val response = postActionsBody(alice.token, batchJson(listOf(action)))
                    response.status shouldBe HttpStatusCode.BadRequest
                    response.json() shouldBe invalidActions
                }
            }
            snapshot(alice.token).feed.reminderSettings shouldBe quiet
        }

    @Test
    fun `AC-3 gentle repeats outside 0 to 3 get 400 invalid_actions and change nothing`() =
        withServer {
            val alice = signedIn(plan)
            postActions(alice.token, Action.UpdateReminderSettings("r1", quiet))
            val valid = actionJson(Action.UpdateReminderSettings("r2", daily))
            val settings = valid.getValue("settings") as JsonObject

            listOf(-1, 4, 100).forEach { repeats ->
                withClue("gentle repeats $repeats") {
                    val action = valid.with("settings", settings.with("gentleRepeats", JsonPrimitive(repeats)))
                    val response = postActionsBody(alice.token, batchJson(listOf(action)))
                    response.status shouldBe HttpStatusCode.BadRequest
                    response.json() shouldBe invalidActions
                }
            }
            snapshot(alice.token).feed.reminderSettings shouldBe quiet
        }

    @Test
    fun `AC-3 a batch with a refused reminder change applies none of its other actions`() =
        withServer {
            val alice = signedIn(plan)
            val good = actionJson(Action.UpdateReminderSettings("r1", quiet))
            val goodView = actionJson(Action.UpdateViewSettings("v1", ViewSettingsDto(weekHidden = true)))
            val valid = actionJson(Action.UpdateReminderSettings("r2", daily))
            val settings = valid.getValue("settings") as JsonObject
            val bad = valid.with("settings", settings.with("gentleRepeats", JsonPrimitive(4)))

            val response = postActionsBody(alice.token, batchJson(listOf(good, goodView, bad)))

            response.status shouldBe HttpStatusCode.BadRequest
            val feed = snapshot(alice.token).feed
            feed.reminderSettings shouldBe ReminderSettingsDto()
            feed.viewSettings shouldBe ViewSettingsDto()
        }

    @Test
    fun `AC-3 a refused reminder change uses up no action id`() =
        withServer {
            val alice = signedIn(plan)
            val valid = actionJson(Action.UpdateReminderSettings("r1", daily))
            val settings = valid.getValue("settings") as JsonObject
            val bad = valid.with("settings", settings.with("gentleRepeats", JsonPrimitive(4)))
            postActionsBody(alice.token, batchJson(listOf(bad))).status shouldBe HttpStatusCode.BadRequest

            postActions(alice.token, Action.UpdateReminderSettings("r1", daily)).results() shouldContainExactly
                listOf(applied("r1"))

            snapshot(alice.token).feed.reminderSettings shouldBe daily
        }

    // ---- Change feed ----

    @Test
    fun `AC-3 a reminder settings change after the cursor comes in the feed with a higher cursor`() =
        withServer {
            val alice = signedIn(plan, planTask("a"))
            val before = snapshot(alice.token)

            postActions(alice.token, Action.UpdateReminderSettings("r1", quiet))
            val next = changesSince(alice.token, before.cursor)

            next.feed.reminderSettings shouldBe quiet
            next.feed.viewSettings.shouldBeNull()
            next.feed.settings.shouldBeNull()
            next.feed.tasks.shouldBeEmpty()
            next.feed.occurrences.shouldBeEmpty()
            next.feed.tombstones.shouldBeEmpty()
            next.feed.cursor shouldBeGreaterThan before.feed.cursor
        }

    @Test
    fun `AC-3 nothing is new straight after a reminder settings change was pulled`() =
        withServer {
            val alice = signedIn(plan)
            val before = snapshot(alice.token)
            postActions(alice.token, Action.UpdateReminderSettings("r1", quiet))
            val pulled = changesSince(alice.token, before.cursor)

            val next = changesSince(alice.token, pulled.cursor)

            withClue(next.feed) { next.feed.isEmpty() shouldBe true }
            next.feed.reminderSettings.shouldBeNull()
        }

    @Test
    fun `AC-3 the feed after a cursor has no reminder settings when only tasks plan or view settings changed`() =
        withServer {
            val alice = signedIn(plan, planTask("a"))
            postActions(alice.token, Action.UpdateReminderSettings("r1", quiet))
            val before = snapshot(alice.token)

            postActions(
                alice.token,
                add("c1", planTask("c", date = day(2))),
                Action.UpdatePlanSettings("p1", plan.copy(gracePeriodMinutes = 30)),
                Action.UpdateViewSettings("v1", ViewSettingsDto(weekHidden = true)),
            )
            val next = changesSince(alice.token, before.cursor)

            next.feed.reminderSettings.shouldBeNull()
            next.feed.viewSettings shouldBe ViewSettingsDto(weekHidden = true)
        }

    @Test
    fun `AC-3 only the newest reminder settings come when they changed twice after the cursor`() =
        withServer {
            val alice = signedIn(plan)
            val before = snapshot(alice.token)

            postActions(alice.token, Action.UpdateReminderSettings("r1", quiet))
            postActions(alice.token, Action.UpdateReminderSettings("r2", daily))

            changesSince(alice.token, before.cursor).feed.reminderSettings shouldBe daily
        }

    @Test
    fun `AC-3 the full plan still carries the reminder settings after a later pull`() =
        withServer {
            val alice = signedIn(plan)
            postActions(alice.token, Action.UpdateReminderSettings("r1", quiet))
            val first = snapshot(alice.token)
            changesSince(alice.token, first.cursor)

            snapshot(alice.token).feed.reminderSettings shouldBe quiet
        }

    @Test
    fun `AC-3 another account's reminder settings change never shows up and never moves this account's cursor`() =
        withServer {
            val alice = signedIn(plan)
            val bob = signedIn(plan, email = "bob@example.test")
            val aliceBefore = snapshot(alice.token)

            postActions(bob.token, Action.UpdateReminderSettings("b1", daily))
            val aliceAfter = changesSince(alice.token, aliceBefore.cursor)

            withClue(aliceAfter.feed) { aliceAfter.feed.isEmpty() shouldBe true }
            aliceAfter.cursor shouldBe aliceBefore.cursor
        }

    private val invalidActions = buildJsonObject { put("result", "invalid_actions") }
}
