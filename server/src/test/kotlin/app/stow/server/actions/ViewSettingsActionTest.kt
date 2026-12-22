package app.stow.server.actions

import app.stow.api.Action
import app.stow.api.AppViewDto
import app.stow.api.NextDetailsDto
import app.stow.api.TodayDetailsDto
import app.stow.api.ViewSettingsDto
import app.stow.api.WeekDetailsDto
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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test

/**
 * T-36 (spec 003 AC-49, and the "kept on the server" part of AC-35; plan 003
 * "View settings (AC-49, OQ-7 b)"): view settings are stored per account on
 * the server, changed by `UpdateViewSettings` and sent in the change feed; a
 * new account starts with the *Views* defaults.
 *
 * Stored view settings are read only through `GET /api/changes`, so the
 * store behind them is the implementer's choice (table `view_settings`, one
 * JSON row per account, migration `V5__view_settings.sql`).
 *
 * Contract assumed here (for the implementer), beyond `ChangeFeedTest` and
 * `PlanServerTest`:
 * - `ChangeFeed.viewSettings`: in the full plan (no cursor) always the
 *   account's current view settings, `ViewSettingsDto()` (the defaults) for
 *   an account that never sent `UpdateViewSettings`. With a cursor: the
 *   current view settings when they changed after it, else null.
 * - `UpdateViewSettings` replaces the account's view settings with exactly
 *   what was sent and is `Applied`; it does not need plan settings to exist
 *   (view settings do not touch the plan). It is recorded for idempotency
 *   like every action, and it moves the account's cursor.
 * - An undecodable `UpdateViewSettings` (unknown start view, no settings)
 *   makes the whole request `400 {"result":"invalid_actions"}`, as any
 *   malformed action.
 * - No helper route exists in this slice, so only the account's own session
 *   reaches its view settings (helpers come in phase 6).
 * - T-27c: the `icons` ("Vis ikoner") switch of each view is stored and sent
 *   back like the others; an action that leaves it out reads it as off.
 */
class ViewSettingsActionTest : PlanServerTest() {
    private val weekFirst =
        ViewSettingsDto(
            startView = AppViewDto.WEEK,
            todayHidden = true,
            calendarOn = false,
            next = NextDetailsDto().copy(energy = true, thenLine = true),
            today = TodayDetailsDto().copy(dayLoad = true, busyTime = false),
            week = WeekDetailsDto().copy(time = true, tasksPerDay = false),
        )

    private val onlyNext = ViewSettingsDto(todayHidden = true, weekHidden = true)

    // ---- A new account starts with the defaults ----

    @Test
    fun `AC-49 a new account gets the default view settings in its full plan`() =
        withServer {
            val token = signIn("alice@example.test", clock)

            snapshot(token).feed.viewSettings shouldBe ViewSettingsDto()
        }

    @Test
    fun `AC-49 an account with plan settings and tasks but no view change gets the defaults`() =
        withServer {
            val alice = signedIn(plan, planTask("a"))

            snapshot(alice.token).feed.viewSettings shouldBe ViewSettingsDto()
        }

    // ---- UpdateViewSettings ----

    @Test
    fun `AC-49 UpdateViewSettings is applied and the full plan carries exactly what was sent`() =
        withServer {
            val alice = signedIn(plan)

            postActions(alice.token, Action.UpdateViewSettings("v1", weekFirst)).results() shouldContainExactly
                listOf(applied("v1"))

            snapshot(alice.token).feed.viewSettings shouldBe weekFirst
        }

    @Test
    fun `AC-49 a later UpdateViewSettings replaces the earlier one`() =
        withServer {
            val alice = signedIn(plan)

            postActions(
                alice.token,
                Action.UpdateViewSettings("v1", weekFirst),
                Action.UpdateViewSettings("v2", onlyNext),
            ).results() shouldContainExactly listOf(applied("v1"), applied("v2"))

            snapshot(alice.token).feed.viewSettings shouldBe onlyNext
        }

    @Test
    fun `AC-49 view settings can be changed before the account has plan settings`() =
        withServer {
            val token = signIn("alice@example.test", clock)

            postActions(token, Action.UpdateViewSettings("v1", weekFirst)).results() shouldContainExactly
                listOf(applied("v1"))

            snapshot(token).feed.viewSettings shouldBe weekFirst
        }

    @Test
    fun `AC-49 changing view settings leaves the plan settings and tasks as they were`() =
        withServer {
            val alice = signedIn(plan, planTask("a"))
            val before = snapshot(alice.token).feed

            postActions(alice.token, Action.UpdateViewSettings("v1", weekFirst)).results() shouldContainExactly
                listOf(applied("v1"))

            val after = snapshot(alice.token).feed
            after.settings shouldBe before.settings
            after.tasks shouldBe before.tasks
        }

    @Test
    fun `AC-49 changing plan settings leaves the view settings as they were`() =
        withServer {
            val alice = signedIn(plan)
            postActions(alice.token, Action.UpdateViewSettings("v1", weekFirst))

            postActions(alice.token, Action.UpdatePlanSettings("p1", plan.copy(gracePeriodMinutes = 30)))
                .results() shouldContainExactly listOf(applied("p1"))

            snapshot(alice.token).feed.viewSettings shouldBe weekFirst
        }

    @Test
    fun `AC-49 UpdateViewSettings sent again with the same id is not applied again`() =
        withServer {
            val alice = signedIn(plan)
            postActions(alice.token, Action.UpdateViewSettings("v1", weekFirst))
            postActions(alice.token, Action.UpdateViewSettings("v2", onlyNext))

            postActions(alice.token, Action.UpdateViewSettings("v1", weekFirst)).results() shouldContainExactly
                listOf(applied("v1"))

            snapshot(alice.token).feed.viewSettings shouldBe onlyNext
        }

    @Test
    fun `AC-49 view settings are kept per account`() =
        withServer {
            val alice = signedIn(plan)
            val bob = signedIn(plan, email = "bob@example.test")

            postActions(alice.token, Action.UpdateViewSettings("v1", weekFirst))
            postActions(bob.token, Action.UpdateViewSettings("v1", onlyNext)).results() shouldContainExactly
                listOf(applied("v1"))

            snapshot(alice.token).feed.viewSettings shouldBe weekFirst
            snapshot(bob.token).feed.viewSettings shouldBe onlyNext
        }

    @Test
    fun `AC-35 view settings follow the user to a new phone`() =
        withServer {
            val firstPhone = signIn("alice@example.test", clock)
            postActions(firstPhone, Action.UpdateViewSettings("v1", weekFirst))

            val newPhone = signIn("alice@example.test", clock, nickname = null)

            snapshot(newPhone).feed.viewSettings shouldBe weekFirst
        }

    @Test
    fun `AC-49 an UpdateViewSettings that cannot be read gets 400 invalid_actions and changes nothing`() =
        withServer {
            val alice = signedIn(plan)
            postActions(alice.token, Action.UpdateViewSettings("v1", weekFirst))
            val valid = actionJson(Action.UpdateViewSettings("v2", onlyNext))
            val settings = valid.getValue("settings") as JsonObject
            val bad =
                listOf(
                    "unknown start view" to
                        valid.with("settings", settings.with("startView", JsonPrimitive("SETTINGS"))),
                    "no settings" to JsonObject(valid - "settings"),
                    "settings not an object" to valid.with("settings", JsonPrimitive(true)),
                    "a switch that is not on or off" to
                        valid.with("settings", settings.with("calendarOn", JsonPrimitive("maybe"))),
                )

            bad.forEach { (name, action) ->
                withClue(name) {
                    val response = postActionsBody(alice.token, batchJson(listOf(action)))
                    response.status shouldBe HttpStatusCode.BadRequest
                    response.json() shouldBe invalidActions
                }
            }
            snapshot(alice.token).feed.viewSettings shouldBe weekFirst
        }

    // ---- Vis ikoner (T-27c, AC-35 "Icons") ----

    @Test
    fun `AC-35 a new account has Vis ikoner off in every view`() =
        withServer {
            val token = signIn("alice@example.test", clock)

            val stored = snapshot(token).feed.viewSettings
            stored?.next?.icons shouldBe false
            stored?.today?.icons shouldBe false
            stored?.week?.icons shouldBe false
        }

    @Test
    fun `AC-35 the Vis ikoner switches are kept on the server with the other switches`() =
        withServer {
            val alice = signedIn(plan)
            val icons =
                weekFirst.copy(
                    next = weekFirst.next.copy(icons = true),
                    today = weekFirst.today.copy(icons = false),
                    week = weekFirst.week.copy(icons = true),
                )

            postActions(alice.token, Action.UpdateViewSettings("v1", icons)).results() shouldContainExactly
                listOf(applied("v1"))

            snapshot(alice.token).feed.viewSettings shouldBe icons
        }

    @Test
    fun `AC-35 an UpdateViewSettings from an app without Vis ikoner reads it as off`() =
        withServer {
            val alice = signedIn(plan)
            val todayIcons = onlyNext.copy(today = TodayDetailsDto(icons = true))
            postActions(alice.token, Action.UpdateViewSettings("v1", todayIcons))
            val valid = actionJson(Action.UpdateViewSettings("v2", weekFirst))
            val settings = valid.getValue("settings") as JsonObject
            val withoutIcons =
                listOf("next", "today", "week").fold(settings) { acc, view ->
                    val details = acc.getValue(view) as JsonObject
                    acc.with(view, JsonObject(details - "icons"))
                }

            val response = postActionsBody(alice.token, batchJson(listOf(valid.with("settings", withoutIcons))))

            response.status shouldBe HttpStatusCode.OK
            snapshot(alice.token).feed.viewSettings shouldBe weekFirst
        }

    // ---- Change feed ----

    @Test
    fun `AC-49 a view settings change after the cursor comes in the feed with a higher cursor`() =
        withServer {
            val alice = signedIn(plan, planTask("a"))
            val before = snapshot(alice.token)

            postActions(alice.token, Action.UpdateViewSettings("v1", weekFirst))
            val next = changesSince(alice.token, before.cursor)

            next.feed.viewSettings shouldBe weekFirst
            next.feed.settings.shouldBeNull()
            next.feed.tasks.shouldBeEmpty()
            next.feed.tombstones.shouldBeEmpty()
            next.feed.cursor shouldBeGreaterThan before.feed.cursor
        }

    @Test
    fun `AC-49 nothing is new straight after a view settings change was pulled`() =
        withServer {
            val alice = signedIn(plan)
            val before = snapshot(alice.token)
            postActions(alice.token, Action.UpdateViewSettings("v1", weekFirst))
            val pulled = changesSince(alice.token, before.cursor)

            val next = changesSince(alice.token, pulled.cursor)

            withClue(next.feed) { next.feed.isEmpty() shouldBe true }
            next.feed.viewSettings.shouldBeNull()
        }

    @Test
    fun `AC-49 the feed after a cursor has no view settings when only tasks or plan settings changed`() =
        withServer {
            val alice = signedIn(plan, planTask("a"))
            postActions(alice.token, Action.UpdateViewSettings("v1", weekFirst))
            val before = snapshot(alice.token)

            postActions(
                alice.token,
                add("c1", planTask("c", date = day(2))),
                Action.UpdatePlanSettings("p1", plan.copy(gracePeriodMinutes = 30)),
            )
            val next = changesSince(alice.token, before.cursor)

            next.feed.viewSettings.shouldBeNull()
        }

    @Test
    fun `AC-49 only the newest view settings come when they changed twice after the cursor`() =
        withServer {
            val alice = signedIn(plan)
            val before = snapshot(alice.token)

            postActions(alice.token, Action.UpdateViewSettings("v1", weekFirst))
            postActions(alice.token, Action.UpdateViewSettings("v2", onlyNext))

            changesSince(alice.token, before.cursor).feed.viewSettings shouldBe onlyNext
        }

    @Test
    fun `AC-49 another account's view settings change never shows up and never moves this account's cursor`() =
        withServer {
            val alice = signedIn(plan)
            val bob = signedIn(plan, email = "bob@example.test")
            val aliceBefore = snapshot(alice.token)

            postActions(bob.token, Action.UpdateViewSettings("b1", onlyNext))
            val aliceAfter = changesSince(alice.token, aliceBefore.cursor)

            withClue(aliceAfter.feed) { aliceAfter.feed.isEmpty() shouldBe true }
            aliceAfter.cursor shouldBe aliceBefore.cursor
        }

    private val invalidActions = buildJsonObject { put("result", "invalid_actions") }
}
