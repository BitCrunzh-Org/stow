package app.stow.server.routes

import app.stow.api.Action
import app.stow.api.BusyBlockDto
import app.stow.api.DayLimitDto
import app.stow.api.PauseDto
import app.stow.api.PlanSettingsDto
import app.stow.api.RejectReason.NOT_ALLOWED
import app.stow.api.ReminderSettingsDto
import app.stow.api.TimeRangeDto
import app.stow.api.ViewSettingsDto
import app.stow.api.helper.HelperActivityKind
import app.stow.domain.FollowUpLevel
import app.stow.domain.helper.Permission
import app.stow.domain.helper.PermissionPreset
import app.stow.server.testing.ActionTestSupport.applied
import app.stow.server.testing.ActionTestSupport.rejected
import app.stow.server.testing.ActionTestSupport.results
import app.stow.server.testing.ChangeFeedTestSupport.snapshot
import app.stow.server.testing.HelperServerTest
import app.stow.server.testing.PlanTestSupport.D
import app.stow.server.testing.PlanTestSupport.day
import app.stow.server.testing.PlanTestSupport.plans
import app.stow.server.testing.PlanTestSupport.time
import app.stow.server.testing.SessionTestSupport.count
import app.stow.server.testing.SubtaskTestSupport.shouldApply
import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.ktor.client.statement.bodyAsText
import io.ktor.server.testing.ApplicationTestBuilder
import kotlinx.datetime.DayOfWeek
import kotlin.test.Test

/**
 * Spec 005 T-12, first part: settings changed by a helper through
 * `POST /api/helper/actions` (AC-33; also AC-10, AC-14, AC-17, AC-40).
 *
 * Contract assumed here (for the implementer):
 * - What an `UpdatePlanSettings` by a helper changes is worked out against the
 *   stored settings, after the time zone is set to the stored one and the
 *   private busy blocks are put back. Day limits, waking hours and busy time
 *   need CHANGE_CAPACITY, every other field CHANGE_SETTINGS. One part that is
 *   not allowed refuses the whole action with `NOT_ALLOWED`. One that changes
 *   nothing needs either of the two.
 * - Private blocks are put back as follows. A block sent with `private = true`
 *   refuses the action (`NOT_ALLOWED`), also an exact copy of a stored one. Sent
 *   blocks that equal a stored shared one are that one. Of the rest, one block
 *   for each stored private one that is the same but for its title (days in any
 *   order) is taken as the private one and left out. The title sent never
 *   matters, so a helper cannot find out the title by guessing. Every other
 *   sent block is a shared one.
 * - `UpdateViewSettings` and `UpdateReminderSettings` need CHANGE_SETTINGS.
 * - Before the user has plan settings: `NOT_APPLICABLE`, as the time zone comes
 *   only from the user's phone.
 * - Activity has one entry for each kind that changed, without title and day:
 *   CAPACITY_CHANGED, WAKING_HOURS_CHANGED, BUSY_TIME_CHANGED,
 *   PLAN_SETTINGS_CHANGED, VIEW_SETTINGS_CHANGED, REMINDER_SETTINGS_CHANGED.
 *
 * T-14, second part: `HelperPlan` gains `planSettings: PlanSettingsDto?`, only while CHANGE_CAPACITY or setup rights
 * hold, and `HelperBusyDto` gains `mayChange`. Readings:
 * - The settings are the whole body of `UpdatePlanSettings`, the user's time zone included, so the page sends back
 *   what it was told and invents nothing. The zone sent is still ignored. A part left out would refuse the action.
 * - Their busy time is the shared blocks only; the server puts the private ones back.
 * - `mayChange` is false for every block without the right, and so tells nothing. With it, false means private. That
 *   is what AC-33 says of such a block, and what a try to change it would show.
 */
class HelperSettingsRouteTest : HelperServerTest() {
    private companion object {
        val ALL = Permission.entries.toSet()
        val CAPACITY = setOf(Permission.SEE_PLAN, Permission.CHANGE_CAPACITY)
        val SETTINGS = setOf(Permission.SEE_PLAN, Permission.CHANGE_SETTINGS)

        val WORK =
            BusyBlockDto(listOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY), time(9), time(12), 3, 0, emptyList(), "Arbejde")
        val CHOIR =
            BusyBlockDto(
                days = listOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY),
                start = time(14),
                end = time(15, 30),
                energy = 2,
                restAfterMinutes = 45,
                pauses = listOf(PauseDto(day(9), day(16))),
                title = "Kor",
            )

        /** Private, and at the same time as the shared [CHOIR]. */
        val THERAPY = CHOIR.copy(days = CHOIR.days.reversed(), title = "BusyMarker terapi", private = true)
        val WALK = BusyBlockDto(listOf(DayOfWeek.SUNDAY), time(10), time(11), 1, 0, emptyList(), "Gåtur")

        fun PlanSettingsDto.limits(energy: Int) = copy(dayLimits = dayLimits.mapValues { DayLimitDto(energy, 3) })
    }

    private val stored = plan.copy(busy = listOf(WORK, CHOIR, THERAPY))

    private var calls = 0

    private fun settingsOf(user: User): PlanSettingsDto = checkNotNull(plans.settings(user.id))

    /** The order of busy blocks is not part of the contract. */
    private fun PlanSettingsDto.inOrder() = copy(busy = busy.sortedBy { it.toString() })

    /** Busy time as the helper sees it, in the form it is sent in. */
    private suspend fun ApplicationTestBuilder.seenBusy(helper: String): List<BusyBlockDto> =
        helperPlan(helper).busy.map {
            BusyBlockDto(it.days, it.start, it.end, it.energy, it.restAfterMinutes, it.pauses, it.title)
        }

    /** Sends [settings] from a helper in another time zone; whether they are applied. Else they are not allowed. */
    private suspend fun ApplicationTestBuilder.send(
        helper: String,
        settings: PlanSettingsDto,
    ): Boolean {
        val id = "send-${++calls}"
        val sent = Action.UpdatePlanSettings(id, settings.copy(timeZone = "America/New_York"))
        val answer = postAsHelper(helper, sent)
        answer.bodyAsText() shouldNotContain "BusyMarker"
        val result = answer.results().single()
        if (result != applied(id)) result shouldBe rejected(id, NOT_ALLOWED)
        return result == applied(id)
    }

    /** Each part of the plan settings, with the permission it needs. */
    private val parts: List<Pair<Permission, (PlanSettingsDto) -> PlanSettingsDto>> =
        listOf(
            Permission.CHANGE_CAPACITY to { it.limits(5) },
            Permission.CHANGE_CAPACITY to
                { it.copy(wakingHours = it.wakingHours + (DayOfWeek.SATURDAY to TimeRangeDto(time(10), time(20)))) },
            Permission.CHANGE_CAPACITY to { it.copy(busy = it.busy + WALK) },
            Permission.CHANGE_SETTINGS to { it.copy(gracePeriodMinutes = 90) },
            Permission.CHANGE_SETTINGS to { it.copy(lookAheadDays = 10) },
            Permission.CHANGE_SETTINGS to { it.copy(autoMove = false) },
            Permission.CHANGE_SETTINGS to { it.copy(cancelNearNextRepeatDays = null) },
            Permission.CHANGE_SETTINGS to { it.copy(askAfterMoves = 4) },
            Permission.CHANGE_SETTINGS to { it.copy(lateMarkingDays = 3) },
            Permission.CHANGE_SETTINGS to
                { it.copy(timesOfDay = it.timesOfDay.copy(evening = TimeRangeDto(time(17), time(21)))) },
        )

    @Test
    fun `AC-33 what a helper changes in the plan settings decides which permission it needs`() =
        withServer {
            val user = signedIn(stored)
            val helper = helperOf(user)

            listOf(SEE_ONLY, CAPACITY, SETTINGS).forEach { permissions ->
                allow(permissions)
                shouldApply(user.token, Action.UpdatePlanSettings("as-at-first-${++calls}", stored))
                parts.forEachIndexed { index, (needs, change) ->
                    withClue("part no. $index with $permissions") {
                        val before = settingsOf(user)
                        val allowed = needs in permissions

                        send(helper, change(before.copy(busy = seenBusy(helper)))) shouldBe allowed

                        settingsOf(user).inOrder() shouldBe (if (allowed) change(before) else before).inOrder()
                    }
                }
                withClue("settings with no change and $permissions") {
                    send(helper, settingsOf(user).copy(busy = seenBusy(helper))) shouldBe (permissions != SEE_ONLY)
                }
            }

            val before = settingsOf(user)

            fun both(settings: PlanSettingsDto) = settings.limits(energy = 7).copy(gracePeriodMinutes = 45)
            listOf(CAPACITY, SETTINGS, CAPACITY + SETTINGS).forEach { permissions ->
                allow(permissions)
                val allowed = permissions == CAPACITY + SETTINGS
                withClue("both kinds at once with $permissions") {
                    send(helper, both(before.copy(busy = seenBusy(helper)))) shouldBe allowed
                    settingsOf(user).inOrder() shouldBe (if (allowed) both(before) else before).inOrder()
                }
            }
        }

    @Test
    fun `AC-33 the user's private busy time stays as it was whatever the helper sends about it`() =
        withServer {
            val user = signedIn(stored)
            val helper = helperOf(user, ALL)
            val seen = seenBusy(helper)
            val therapy = seen.single { it.title == null }
            val shared = seen - therapy
            // What the helper sends, and the shared busy time there is then.
            val rounds =
                listOf(
                    "as seen" to (seen to shared),
                    "left out" to (shared to shared),
                    "with the right title" to (shared + therapy.copy(title = THERAPY.title) to shared),
                    "with a wrong title" to (shared + therapy.copy(title = "Tandlæge") to shared),
                    "changed" to (shared + therapy.copy(energy = 1) to shared + therapy.copy(energy = 1)),
                    "no busy time at all" to (emptyList<BusyBlockDto>() to emptyList()),
                )

            rounds.forEach { (name, round) ->
                val (sent, expected) = round
                withClue(name) {
                    send(helper, settingsOf(user).copy(busy = sent)) shouldBe true
                    settingsOf(user).busy shouldContainExactlyInAnyOrder expected + THERAPY
                    getPlan(helper).bodyAsText() shouldNotContain "BusyMarker"
                }
            }
        }

    @Test
    fun `AC-33 a helper cannot make busy time private and never learns whether a title is right`() =
        withServer {
            val user = signedIn(stored)
            val helper = helperOf(user, ALL)
            val seen = seenBusy(helper)
            val before = count("change_log")

            val private = listOf(WALK.copy(private = true), THERAPY, THERAPY.copy(title = "Tandlæge"))
            private.forEach { withClue(it) { send(helper, stored.copy(busy = seen + it)) shouldBe false } }

            count("change_log") shouldBe before
            allow(SETTINGS)
            val shared = seen.filter { it.title != null }
            val (right, wrong) =
                listOf(THERAPY.title, "Tandlæge").map {
                    send(helper, stored.copy(busy = shared + THERAPY.copy(title = it, private = false)))
                }
            right shouldBe wrong
            settingsOf(user).inOrder() shouldBe stored.inOrder()
        }

    @Test
    fun `AC-33 busy time the user has just made private is not shared again by an older page`() =
        withServer {
            val user = signedIn(stored)
            val helper = helperOf(user, ALL)
            val olderPage = seenBusy(helper)
            val private = listOf(WORK.copy(private = true), CHOIR, THERAPY)
            shouldApply(user.token, Action.UpdatePlanSettings("hide", stored.copy(busy = private)))

            send(helper, stored.limits(energy = 5).copy(busy = olderPage)) shouldBe true

            settingsOf(user).inOrder() shouldBe stored.limits(energy = 5).copy(busy = private).inOrder()
        }

    @Test
    fun `AC-14 AC-17 AC-33 the plan has the settings to change only while the helper may change them`() =
        withServer {
            val untitled = WALK.copy(title = null)
            val user = signedIn(stored.copy(busy = stored.busy + untitled))
            val helper = helperOf(user)
            val may = Permission.CHANGE_CAPACITY
            val without = listOf(SEE_ONLY, ALL - may).map { "00:00" to it }

            (without + listOf("12:00" to SEE_ONLY, "00:00" to CAPACITY)).forEach { (setupUntil, permissions) ->
                allow(permissions)
                execute("UPDATE helper_connections SET setup_until = '2026-12-15 $setupUntil:00'")
                val answer = helperPlan(helper)
                val holds = may in permissions || setupUntil == "12:00"
                withClue("$permissions with setup rights until $setupUntil") {
                    val shared = stored.copy(busy = listOf(WORK, CHOIR, untitled))
                    answer.planSettings shouldBe if (holds) shared else null
                    answer.busy.map { it.title to it.mayChange } shouldContainExactly
                        listOf("Arbejde" to holds, "Kor" to holds, null to false, null to holds)
                }
            }
        }

    @Test
    fun `AC-33 the settings in the plan can be sent back as they are and with a change`() =
        withServer {
            val user = signedIn(stored)
            val helper = helperOf(user, CAPACITY)
            val told = checkNotNull(helperPlan(helper).planSettings)

            listOf(told to stored, told.limits(energy = 5) to stored.limits(energy = 5)).forEach { (sent, expected) ->
                val id = "told-${++calls}"
                val answer = postAsHelper(helper, Action.UpdatePlanSettings(id, sent))
                answer.results() shouldContainExactly listOf(applied(id))
                settingsOf(user).inOrder() shouldBe expected.inOrder()
            }
        }

    @Test
    fun `AC-10 AC-14 AC-33 AC-34 settings and push follow the presets and the setup rights`() =
        withServer {
            val user = signedIn(plan)
            val helper = helperOf(user)
            val view = ViewSettingsDto(calendarOn = false)
            val reminders = ReminderSettingsDto(gentleRepeats = 3, followUp = FollowUpLevel.NONE)
            val push = setOf(Permission.SEE_PLAN, Permission.PUSH_DAY)
            val full = PermissionPreset.FULL_SUPPORT
            val rounds =
                listOf("12:00" to SEE_ONLY to setOf("capacity")) +
                    (PermissionPreset.entries - full).map { "00:00" to it.permissions to emptySet() } +
                    ("00:00" to push to setOf("push")) +
                    ("00:00" to full.permissions to setOf("capacity", "other", "view", "reminders"))
            val actions: Map<String, (String) -> Action> =
                mapOf(
                    "capacity" to { Action.UpdatePlanSettings(it, settingsOf(user).limits(energy = calls)) },
                    "other" to { Action.UpdatePlanSettings(it, settingsOf(user).copy(gracePeriodMinutes = 5)) },
                    "view" to { Action.UpdateViewSettings(it, view) },
                    "reminders" to { Action.UpdateReminderSettings(it, reminders) },
                    "push" to { Action.PushRestOfToday(it, D) },
                )

            rounds.forEach { (given, allowed) ->
                val (setupUntil, permissions) = given
                val feed = snapshot(user.token).feed
                (feed.viewSettings to feed.reminderSettings) shouldBe (ViewSettingsDto() to ReminderSettingsDto())
                allow(permissions)
                execute("UPDATE helper_connections SET setup_until = '2026-12-15 $setupUntil:00'")
                actions.forEach { (name, action) ->
                    val id = "call-${++calls}"
                    withClue("$name with $permissions and setup rights until $setupUntil") {
                        postAsHelper(helper, action(id)).results() shouldContainExactly
                            listOf(if (name in allowed) applied(id) else rejected(id, NOT_ALLOWED))
                    }
                }
            }

            val feed = snapshot(user.token).feed
            (feed.viewSettings to feed.reminderSettings) shouldBe (view to reminders)
        }

    @Test
    fun `AC-40 changed settings are listed by kind and those that stay the same or are refused are not`() =
        withServer {
            val user = signedIn(stored)
            val helper = helperOf(user, SEE_ONLY)
            val seen = seenBusy(helper)
            val changed = parts.fold(stored.copy(busy = seen)) { settings, (_, change) -> change(settings) }
            send(helper, changed) shouldBe false
            allow(ALL)
            send(helper, stored.copy(busy = seen.filter { it.title != null })) shouldBe true
            postAsHelper(
                helper,
                Action.UpdateViewSettings("same-view", ViewSettingsDto()),
                Action.UpdateReminderSettings("same-reminders", ReminderSettingsDto()),
            ).results() shouldContainExactly listOf(applied("same-view"), applied("same-reminders"))
            activityOf(user).shouldBeEmpty()

            send(helper, changed) shouldBe true
            postAsHelper(
                helper,
                Action.UpdateViewSettings("view", ViewSettingsDto(calendarOn = false)),
                Action.UpdateReminderSettings("reminders", ReminderSettingsDto(gentleRepeats = 2)),
            ).results() shouldContainExactly listOf(applied("view"), applied("reminders"))

            val listed = activityOf(user)
            listed.map { it.kind } shouldContainExactlyInAnyOrder
                listOf(
                    HelperActivityKind.CAPACITY_CHANGED,
                    HelperActivityKind.WAKING_HOURS_CHANGED,
                    HelperActivityKind.BUSY_TIME_CHANGED,
                    HelperActivityKind.PLAN_SETTINGS_CHANGED,
                    HelperActivityKind.VIEW_SETTINGS_CHANGED,
                    HelperActivityKind.REMINDER_SETTINGS_CHANGED,
                )
            listed.map { listOf(it.title, it.day, it.count) }.distinct() shouldBe listOf(listOf(null, null, null))
        }
}
